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
        onProgress(0, "Looking for assets.dat")
        val resolver = context.contentResolver
        val found = Saf.findInTree(resolver, treeUri, 3) { it.equals("assets.dat", ignoreCase = true) }
        if (found.isEmpty()) {
            throw IllegalArgumentException("No www/assets.dat found in the selected folder.\nPick the \"Isle of Reveries\" game folder or its \"www\" folder.")
        }
        val preferred = found.firstOrNull { it.first.contains("/www/", ignoreCase = true) || it.first.equals("www/assets.dat", ignoreCase = true) }
            ?: found.first()
        val input = resolver.openInputStream(preferred.second.uri)
            ?: throw IllegalArgumentException("Could not open assets.dat")
        return installFromInputStream(context, input, "folder:" + preferred.first, onProgress)
    }

    /** Imports a single picked file: either www/assets.dat itself or a .zip of the game folder. */
    fun installFromDocument(context: Context, uri: Uri, onProgress: (Int, String) -> Unit): ImportResult {
        val resolver = context.contentResolver
        val name = Saf.displayName(resolver, uri)
        val input = resolver.openInputStream(uri) ?: throw IllegalArgumentException("Could not open the selected file")
        return if (name.endsWith(".zip", ignoreCase = true)) {
            installFromZip(context, input, "zip:" + name, onProgress)
        } else {
            if (!name.equals("assets.dat", ignoreCase = true) && !name.endsWith(".dat", ignoreCase = true)) {
                input.close()
                throw IllegalArgumentException("Please pick the game's www/assets.dat, a .zip of the game, or the game folder.")
            }
            installFromInputStream(context, input, "file:" + name, onProgress)
        }
    }

    private fun installFromZip(context: Context, input: InputStream, source: String, onProgress: (Int, String) -> Unit): ImportResult {
        onProgress(0, "Reading zip")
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
            throw IllegalArgumentException("The zip does not contain www/assets.dat")
        }
        return installFromAssetsDat(context, tmp, source, onProgress, deleteSource = true)
    }

    private fun installFromInputStream(context: Context, input: InputStream, source: String, onProgress: (Int, String) -> Unit): ImportResult {
        onProgress(0, "Copying assets.dat")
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
                        if (copied > 600L * 1024 * 1024) throw IllegalArgumentException("assets.dat is unexpectedly large")
                        onProgress((copied / (512 * 1024)).toInt().coerceAtMost(150), "Copying assets.dat")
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
                    throw IllegalArgumentException("This file is not an Isle of Reveries assets.dat (missing ${missing.joinToString()})")
                }
                // Peak usage while swapping: the extracted copy + the old install + headroom
                // (the temporary copy of assets.dat was already written before this point).
                val needed = bundle.blobSize * 2 + 16L * 1024 * 1024
                val usable = context.filesDir.usableSpace
                if (usable in 1..needed) {
                    throw IllegalStateException("Not enough free space: need about ${needed / (1024 * 1024)} MB, ${usable / (1024 * 1024)} MB available")
                }
                if (stage.exists()) stage.deleteRecursively()
                stage.mkdirs()
                bundle.extractAll(stage) { pct ->
                    onProgress(150 + (pct * 850) / 1000, "Unpacking game files")
                }
            } finally {
                bundle.close()
            }
            val target = wwwDir(context)
            if (target.exists() && !target.deleteRecursively()) {
                throw IllegalStateException("Could not replace the existing game files")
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
            onProgress(1000, "Done")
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
