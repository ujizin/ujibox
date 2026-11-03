package io.ujibox.app.data

/** The ujibox folder in the storage of the app. `uji sync` writes into it. */
interface SyncFolder {
    /** The absolute path of the folder. */
    val path: String

    /** Returns the text of index.json, or null if the file does not exist. */
    fun readIndex(): String?

    /** Returns the modification time of index.json in milliseconds, or null if the file does not exist. */
    fun indexModified(): Long?

    /** Returns the text of [name], or null if the file does not exist. */
    fun readText(name: String): String?

    /** Replaces [name] with [text] in one step, so a reader never sees half a file. */
    fun writeText(name: String, text: String)

    /** Deletes [relative], a file or a folder with all its content. */
    fun delete(relative: String)

    /** Returns the absolute path of [relative], a path from index.json. */
    fun resolve(relative: String): String = path.trimEnd('/') + "/" + relative
}
