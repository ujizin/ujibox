package io.ujibox.app

import androidx.compose.ui.window.ComposeUIViewController
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import dev.zacsweers.metro.createGraphFactory
import io.ujibox.app.data.BuildItem
import io.ujibox.app.data.Install
import io.ujibox.app.data.SyncFolder
import io.ujibox.app.db.UjiboxDatabase
import io.ujibox.app.di.AppGraph
import io.ujibox.app.install.InstallResult
import io.ujibox.app.install.Installer
import io.ujibox.app.ui.App
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileModificationDate
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController

private val graph: AppGraph by lazy {
    createGraphFactory<AppGraph.Factory>().create(
        driver = NativeSqliteDriver(UjiboxDatabase.Schema, "ujibox.db"),
        folder = IosSyncFolder(),
        installer = IosInstaller(),
    )
}

/** The entry point for the Swift app. */
@Suppress("unused", "FunctionName")
fun MainViewController(): UIViewController = ComposeUIViewController { App(graph) }

/** <data container>/Documents/ujibox. `uji sync` writes there on a simulator. */
private class IosSyncFolder : SyncFolder {
    override val path: String by lazy {
        val documents = NSFileManager.defaultManager
            .URLsForDirectory(NSDocumentDirectory, NSUserDomainMask)
            .firstOrNull() as? NSURL
        (documents?.path ?: NSHomeDirectoryPath()) + "/ujibox"
    }

    override fun readIndex(): String? = readText("index.json")

    @OptIn(ExperimentalForeignApi::class)
    override fun readText(name: String): String? {
        val file = "$path/$name"
        if (!NSFileManager.defaultManager.fileExistsAtPath(file)) return null
        return NSString.stringWithContentsOfFile(file, NSUTF8StringEncoding, null)
            ?: throw IllegalStateException("cannot read $file")
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    override fun writeText(name: String, text: String) {
        NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        val file = "$path/$name"
        @Suppress("CAST_NEVER_SUCCEEDS")
        val ok = (text as NSString).writeToFile(file, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        if (!ok) throw IllegalStateException("cannot write $file")
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun delete(relative: String) {
        val file = "$path/$relative"
        if (!NSFileManager.defaultManager.fileExistsAtPath(file)) return
        if (!NSFileManager.defaultManager.removeItemAtPath(file, null)) throw IllegalStateException("cannot delete $file")
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun indexModified(): Long? {
        val attributes = NSFileManager.defaultManager.attributesOfItemAtPath("$path/index.json", null) ?: return null
        val date = attributes[NSFileModificationDate] as? NSDate ?: return null
        return (date.timeIntervalSince1970 * 1000).toLong()
    }
}

private fun NSHomeDirectoryPath(): String = platform.Foundation.NSHomeDirectory() + "/Documents"

/** iOS apps cannot install other apps, so the app copies the simctl command. */
private class IosInstaller : Installer {
    override suspend fun install(build: BuildItem): InstallResult {
        val command = (build.install as? Install.Command)?.command
            ?: return InstallResult.Failed("unsupported install kind")
        UIPasteboard.generalPasteboard.string = command
        return InstallResult.Copied
    }
}
