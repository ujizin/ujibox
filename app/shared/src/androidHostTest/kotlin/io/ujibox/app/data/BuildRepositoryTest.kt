package io.ujibox.app.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ujibox.app.db.UjiboxDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class BuildRepositoryTest {
    private class FakeFolder(var index: String?) : SyncFolder {
        var modified = 1L
        var reads = 0
        val files = mutableMapOf<String, String>()
        val deletedPaths = mutableListOf<String>()

        override val path = "/sync/ujibox"

        override fun readIndex(): String? {
            reads++
            return index
        }

        override fun indexModified() = index?.let { modified }

        override fun readText(name: String) = if (name == "index.json") index else files[name]

        override fun writeText(name: String, text: String) {
            if (name == "index.json") index = text else files[name] = text
        }

        override fun delete(relative: String) {
            deletedPaths += relative
        }
    }

    private val folder = FakeFolder(null)
    private val repository = BuildRepository(
        UjiboxDatabase(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { UjiboxDatabase.Schema.create(it) }),
        folder,
    )

    // The shape that `uji sync` writes; see internal/syncer in the uji repo.
    private val index = """
        {
          "schema": 1,
          "updated_at": "2026-10-22T17:18:25.123456Z",
          "host": "my-mac",
          "platform": "android",
          "some_future_field": true,
          "apps": [
            {
              "id": "shop",
              "name": "Shop",
              "branches": [
                {
                  "name": "feature/login",
                  "detached": false,
                  "builds": [
                    {
                      "id": "B2", "package_id": "com.example.shop.dev",
                      "version": { "name": "1.4.0", "code": "140" },
                      "sha": "3f9a01c2aa", "dirty": true, "pinned": false,
                      "commit_url": "https://github.com/example/shop/commit/3f9a01c2aa",
                      "created_at": "2026-10-22T14:30:12Z", "size": 84123456,
                      "manifest": "builds/B2/manifest.json",
                      "install": { "kind": "apk", "file": "builds/B2/app.apk" }
                    },
                    {
                      "id": "B1", "package_id": "com.example.shop.dev",
                      "version": { "name": "1.4.0", "code": "139" },
                      "sha": "77d0e4b1", "commit_url": "javascript:alert(1)", "created_at": "2026-10-21T14:30:12Z", "size": 1,
                      "install": { "kind": "apk", "file": "../outside.apk" }
                    }
                  ]
                },
                {
                  "name": "@wt", "detached": true,
                  "builds": [
                    {
                      "id": "B0", "package_id": "com.example.shop",
                      "version": { "name": "1.3.2", "code": "132" },
                      "created_at": "not a time",
                      "install": { "kind": "command", "command": "xcrun simctl install X '/a b.app'" }
                    }
                  ]
                }
              ]
            },
            { "id": "notes", "name": "", "branches": [ { "name": "main", "builds": [ { "id": "N1", "install": { "kind": "zip" } } ] } ] }
          ]
        }
    """.trimIndent()

    @Test
    fun importsTheIndexInOrder() = runTest {
        folder.index = index
        repository.refresh()

        assertEquals(SyncState.Ready, repository.state.value)
        val apps = repository.apps().first()
        assertEquals(listOf("shop", "notes"), apps.map { it.id })
        assertEquals("notes", apps[1].name, "an empty name falls back to the id")
        assertEquals(2, apps[0].branches)
        assertEquals(3, apps[0].builds)

        val shop = repository.app("shop").first()!!
        assertEquals(listOf("feature/login", "@wt"), shop.branches.map { it.name })
        assertEquals(listOf("B2", "B1"), shop.branches[0].builds.map { it.id })
        assertEquals(true, shop.branches[1].detached)

        val b2 = shop.branches[0].builds[0]
        assertEquals(Install.Apk("builds/B2/app.apk"), b2.install)
        assertEquals(true, b2.dirty)
        assertEquals("3f9a01c2", b2.shortSha)
        assertEquals("https://github.com/example/shop/commit/3f9a01c2aa", b2.commitUrl)
        assertNull(shop.branches[0].builds[1].commitUrl, "only an https link is kept")
        assertEquals(Install.Unsupported, shop.branches[0].builds[1].install, "a path out of the folder is refused")
        assertIs<Install.Command>(shop.branches[1].builds[0].install)
        assertNull(shop.branches[1].builds[0].createdAt, "a bad time has no value")
        assertEquals(Install.Unsupported, repository.build("N1").first()!!.install)

        val sync = repository.sync().first()!!
        assertEquals("my-mac", sync.host)
    }

    @Test
    fun recordsTheInstalledBuild() = runTest {
        folder.index = index
        repository.refresh()
        val b2 = repository.build("B2").first()!!
        repository.recordInstall(b2)
        assertEquals(true, repository.build("B2").first()!!.installed)
        assertEquals(false, repository.build("B1").first()!!.installed)
    }

    @Test
    fun noIndexClearsTheBuilds() = runTest {
        folder.index = index
        repository.refresh()
        folder.index = null
        repository.refresh()
        assertEquals(SyncState.NoIndex, repository.state.value)
        assertEquals(emptyList(), repository.apps().first())
        assertNull(repository.sync().first())
    }

    @Test
    fun aBadIndexKeepsTheLastBuilds() = runTest {
        folder.index = index
        repository.refresh()
        folder.index = "{ not json"
        repository.refresh()
        assertIs<SyncState.Failed>(repository.state.value)
        assertEquals(2, repository.apps().first().size)

        folder.index = """{ "schema": 2, "apps": [] }"""
        repository.refresh()
        assertEquals(SyncState.NewerSchema(2), repository.state.value)
        assertEquals(2, repository.apps().first().size)
    }

    @Test
    fun refreshIfChangedReadsOnlyANewIndex() = runTest {
        folder.index = index
        repository.refreshIfChanged()
        assertEquals(1, folder.reads)
        repository.refreshIfChanged()
        assertEquals(1, folder.reads, "the same file is not read again")
        folder.modified = 2L
        repository.refreshIfChanged()
        assertEquals(2, folder.reads)
    }

    @Test
    fun deleteRemovesTheBuildsAndRemembersThem() = runTest {
        folder.index = index
        folder.files["deleted.json"] = """{"builds":["OLD"]}"""
        repository.refresh()

        repository.delete(setOf("B2", "B1"))

        assertEquals(SyncState.Ready, repository.state.value)
        val shop = repository.app("shop").first()!!
        assertEquals(listOf("@wt"), shop.branches.map { it.name }, "an empty branch goes")
        assertEquals(listOf("builds/B2", "builds/B1"), folder.deletedPaths)
        assertEquals("""{"builds":["OLD","B2","B1"]}""", folder.files["deleted.json"])
        assertEquals(true, folder.index!!.contains("some_future_field"), "unknown keys stay")

        repository.delete(setOf("B0", "../x"))
        assertEquals(listOf("notes"), repository.apps().first().map { it.id }, "an empty app goes")
        assertEquals(listOf("builds/B2", "builds/B1", "builds/B0"), folder.deletedPaths, "a path out of the folder is not deleted")
    }

    @Test
    fun deleteAllRemovesEveryBuild() = runTest {
        folder.index = index
        repository.refresh()

        assertEquals(4, repository.deleteAll())

        assertEquals(emptyList(), repository.apps().first())
        assertEquals(listOf("B0", "B1", "B2", "N1"), folder.deletedPaths.map { it.removePrefix("builds/") }.sorted())
        assertEquals(0, repository.deleteAll(), "nothing left to delete")
    }
}
