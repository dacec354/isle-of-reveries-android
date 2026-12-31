package org.isleofreveries.android

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Imports the user's own copy of Isle of Reveries. Nothing from the game ships in the APK:
 * the user picks their Steam install folder, the www/assets.dat file or a .zip of the game,
 * we validate the Construct 3 bundle and unpack it into private storage.
 *
 * The old install is only replaced after a complete, validated extraction succeeds.
 */
object GameInstaller {

    private val REQUIRED_FILES = listOf("index.html", "data.json", "scripts/main.js", "scripts/c3runtime.js")

    class ImportResult(val files: Int, val bytes: Long, val source: String)

    fun gameDir(context: Context): File = File(context.filesDir, "game")

    fun wwwDir(context: Context): File = File(gameDir(context), "www")

    private fun stagingDir(context: Context): File = File(gameDir(context), "www.new")

    private fun importDir(context: Context): File = File(context.filesDir, "import")

    /** Imports from a folder picked with ACTION_OPEN_DOCUMENT_TREE; looks for www/assets.dat. */
    fun installFromTree(context: Context, treeUri: Uri, onProgress: (Int, String) -> Unit): ImportResult {
        onProgress(0, context.getString(R.string.progress_looking_for_assets))
        val resolver = context.contentResolver
        val found = Saf.findInTree(resolver, treeUri, 3) { it.equals("assets.dat", ignoreCase = true) }
        if (found.isEmpty()) {
            throw IllegalArgumentException(context.getString(R.string.error_no_assets_in_folder))
        }
        val preferred = found.firstOrNull { it.first.contains("/www/", ignoreCase = true) || it.first.equals("www/assets.dat", ignoreCase = true) }
            ?: found.first()
        val input = resolver.openInputStream(preferred.second.uri)
            ?: throw IllegalArgumentException(context.getString(R.string.error_open_assets))
        return installFromInputStream(context, input, "folder:" + preferred.first, onProgress)
    }

    /** Imports a single picked file: either www/assets.dat itself or a .zip of the game folder. */
    fun installFromDocument(context: Context, uri: Uri, onProgress: (Int, String) -> Unit): ImportResult {
        val resolver = context.contentResolver
        val name = Saf.displayName(resolver, uri)
        val input = resolver.openInputStream(uri) ?: throw IllegalArgumentException(context.getString(R.string.error_open_selected_file))
        return if (name.endsWith(".zip", ignoreCase = true)) {
            installFromZip(context, input, "zip:" + name, onProgress)
        } else {
            if (!name.equals("assets.dat", ignoreCase = true) && !name.endsWith(".dat", ignoreCase = true)) {
                input.close()
                throw IllegalArgumentException(context.getString(R.string.error_pick_valid_file))
            }
            installFromInputStream(context, input, "file:" + name, onProgress)
        }
    }

    private fun installFromZip(context: Context, input: InputStream, source: String, onProgress: (Int, String) -> Unit): ImportResult {
        onProgress(0, context.getString(R.string.progress_reading_zip))
        importDir(context).mkdirs()
        val tmp = File(importDir(context), "assets.from.zip")
        var found = false
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && (entry.name.equals("assets.dat", ignoreCase = true) || entry.name.endsWith("/assets.dat", ignoreCase = true))) {
                    FileOutputStream(tmp).use { out -> zip.copyTo(out, 512 * 1024) }
                    found = true
                    break
                }
            }
        }
        if (!found) {
            tmp.delete()
            throw IllegalArgumentException(context.getString(R.string.error_zip_no_assets))
        }
        return installFromAssetsDat(context, tmp, source, onProgress, deleteSource = true)
    }

    private fun installFromInputStream(context: Context, input: InputStream, source: String, onProgress: (Int, String) -> Unit): ImportResult {
        onProgress(0, context.getString(R.string.progress_copying_assets))
        importDir(context).mkdirs()
        val tmp = File(importDir(context), "assets.dat")
        try {
            input.use { ins ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(512 * 1024)
                    var copied = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n
                        if (copied > 600L * 1024 * 1024) throw IllegalArgumentException(context.getString(R.string.error_assets_too_large))
                        onProgress((copied / (512 * 1024)).toInt().coerceAtMost(150), context.getString(R.string.progress_copying_assets))
                    }
                }
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
        return installFromAssetsDat(context, tmp, source, onProgress, deleteSource = true)
    }

    private fun installFromAssetsDat(context: Context, bundleFile: File, source: String, onProgress: (Int, String) -> Unit, deleteSource: Boolean): ImportResult {
        val stage = stagingDir(context)
        var ok = false
        try {
            val bundle = C3abBundle.open(bundleFile)
            try {
                val names = bundle.entries.map { it.name }.toHashSet()
                val missing = REQUIRED_FILES.filter { !names.contains(it) }
                if (missing.isNotEmpty()) {
                    throw IllegalArgumentException(context.getString(R.string.error_not_assets_dat, missing.joinToString()))
                }
                // Peak usage while swapping: the extracted copy + the old install + headroom
                // (the temporary copy of assets.dat was already written before this point).
                val needed = bundle.blobSize * 2 + 16L * 1024 * 1024
                val usable = context.filesDir.usableSpace
                if (usable in 1..needed) {
                    throw IllegalStateException(context.getString(R.string.error_not_enough_space, (needed / (1024 * 1024)).toInt(), (usable / (1024 * 1024)).toInt()))
                }
                if (stage.exists()) stage.deleteRecursively()
                stage.mkdirs()
                bundle.extractAll(stage) { pct ->
                    onProgress(150 + (pct * 850) / 1000, context.getString(R.string.progress_unpacking))
                }
            } finally {
                bundle.close()
            }
            val target = wwwDir(context)
            if (target.exists() && !target.deleteRecursively()) {
                throw IllegalStateException(context.getString(R.string.error_replace_failed))
            }
            target.parentFile?.mkdirs()
            if (!stage.renameTo(target)) {
                stage.copyRecursively(target, overwrite = true)
                stage.deleteRecursively()
            }
            val result = ImportResult(
                files = REQUIRED_FILES.size,
                bytes = target.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                source = source,
            )
            ok = true
            onProgress(1000, context.getString(R.string.progress_done))
            return result
        } finally {
            if (!ok) stage.deleteRecursively()
            if (deleteSource) bundleFile.delete()
        }
    }

    /** Removes the imported game files (saves are kept). */
    fun uninstall(context: Context) {
        gameDir(context).deleteRecursively()
        importDir(context).deleteRecursively()
    }
}
