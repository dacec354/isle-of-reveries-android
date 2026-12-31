package org.isleofreveries.android

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * The game keeps its saves as JSON files next to each other through Construct's
 * FileSystem plugin: settings.json, <Slot>_Manual.json, <Slot>_Auto.json,
 * SystemLoad.json and MultiplayerState.json. On the PC they live in
 * Documents/IsleOfReveries; here they live in private storage and can be imported from /
 * exported to a folder the user picks.
 */
object SaveManager {

    data class SaveInfo(val name: String, val size: Long, val lastModified: Long)

    /** Root of the virtual file system exposed to the game through the shim. */
    fun saveRoot(context: Context): File = File(context.filesDir, "saves")

    fun gameSaveDir(context: Context): File = File(saveRoot(context), "IsleOfReveries")

    fun list(context: Context): List<SaveInfo> {
        val dir = gameSaveDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json", ignoreCase = true) } ?: return emptyList()
        return files.sortedBy { it.name }.map { SaveInfo(it.name, it.length(), it.lastModified()) }
    }

    fun totalBytes(context: Context): Long = gameSaveDir(context).listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** Copies every .json save found in a picked folder into the game's save folder. */
    fun importFromTree(context: Context, treeUri: Uri): Int {
        val resolver = context.contentResolver
        val docs = Saf.findInTree(resolver, treeUri, 2) { it.endsWith(".json", ignoreCase = true) }
        if (docs.isEmpty()) throw IllegalArgumentException(context.getString(R.string.error_no_saves_in_folder))
        val dir = gameSaveDir(context)
        dir.mkdirs()
        var copied = 0
        for ((_, doc) in docs) {
            val safeName = doc.name.substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (!safeName.endsWith(".json", ignoreCase = true)) continue
            val target = File(dir, safeName)
            resolver.openInputStream(doc.uri)?.use { ins ->
                target.outputStream().use { out -> ins.copyTo(out, 256 * 1024) }
                copied++
            }
        }
        if (copied == 0) throw IllegalArgumentException(context.getString(R.string.error_read_save_failed))
        return copied
    }

    /** Writes the saves into a folder picked with ACTION_OPEN_DOCUMENT_TREE (ready to copy to PC). */
    fun exportToTree(context: Context, treeUri: Uri): Int {
        val resolver = context.contentResolver
        val files = gameSaveDir(context).listFiles { f -> f.isFile } ?: return 0
        if (files.isEmpty()) throw IllegalStateException(context.getString(R.string.error_no_saves_to_export))
        var written = 0
        for (f in files) {
            val out = Saf.openOrCreateForWrite(resolver, treeUri, "application/json", f.name) ?: continue
            out.use { o -> f.inputStream().use { i -> i.copyTo(o, 256 * 1024) } }
            written++
        }
        if (written == 0) throw IllegalStateException(context.getString(R.string.error_write_save_failed))
        return written
    }

    fun clear(context: Context) {
        gameSaveDir(context).deleteRecursively()
    }

    fun deleteSave(context: Context, name: String) {
        File(gameSaveDir(context), name).delete()
    }
}
