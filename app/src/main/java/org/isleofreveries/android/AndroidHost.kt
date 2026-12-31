package org.isleofreveries.android

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The only bridge between the game page and Android. Exposed as window.AndroidHost.
 *
 * The JS shim (web-shim/) emulates the Construct 3 desktop wrapper extension and calls
 * these synchronous JSON methods. Save files live in private storage (filesDir/saves);
 * the game's "<documents>" picker tag maps onto that root, so no system file pickers
 * ever appear while playing. Import/export to the PC is handled by the launcher.
 *
 * Contract (see web-shim/fs.js):
 *   fsRead(tag, path, binary)            -> {"ok":true,"content":string}
 *   fsWrite(tag, path, data, bin, append)-> {"ok":true}
 *   fsCreateFolder(tag, path)            -> {"ok":true}
 *   fsDelete(tag, path, recursive)       -> {"ok":true}
 *   fsList(tag, path, recursive)         -> {"ok":true,"files":[...],"folders":[...]}
 *   fsMove(tag, src, dest)               -> {"ok":true}
 *   fsCopy(tag, src, dest)               -> {"ok":true}
 *   inputState()                         -> {"b":bitmask,"ax":x,"ay":y}
 */
class AndroidHost(private val context: Context, private val input: InputState) {

    private val root: File = SaveManager.saveRoot(context).also { it.mkdirs() }
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun resolve(path: String?): File? {
        val cleaned = (path ?: "").replace('\\', '/').trim().trim('/')
        if (cleaned.split('/').any { it == ".." }) return null
        return try {
            val canonRoot = root.canonicalFile
            val f = if (cleaned.isEmpty()) canonRoot else File(canonRoot, cleaned).canonicalFile
            if (f == canonRoot || f.path.startsWith(canonRoot.path + File.separator)) f else null
        } catch (_: Exception) {
            null
        }
    }

    private fun ok(): String = "{\"ok\":true}"

    private fun fail(message: String): String = JSONObject().put("ok", false).put("error", message).toString()

    @JavascriptInterface
    fun fsRead(tag: String, path: String, binary: Boolean): String {
        val f = resolve(path) ?: return fail("invalid path")
        if (!f.isFile) return fail("not found")
        return try {
            val content = if (binary) Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) else f.readText(Charsets.UTF_8)
            JSONObject().put("ok", true).put("content", content).toString()
        } catch (e: Exception) {
            Log.w(TAG, "read failed: $path", e)
            fail("read failed")
        }
    }

    @JavascriptInterface
    fun fsWrite(tag: String, path: String, data: String, binary: Boolean, append: Boolean): String {
        val f = resolve(path) ?: return fail("invalid path")
        return try {
            f.parentFile?.mkdirs()
            if (binary) {
                val bytes = Base64.decode(data, Base64.DEFAULT)
                if (append) f.appendBytes(bytes) else f.writeBytes(bytes)
            } else {
                if (append) f.appendText(data, Charsets.UTF_8) else f.writeText(data, Charsets.UTF_8)
            }
            ok()
        } catch (e: Exception) {
            Log.w(TAG, "write failed: $path", e)
            fail("write failed")
        }
    }

    @JavascriptInterface
    fun fsCreateFolder(tag: String, path: String): String {
        val f = resolve(path) ?: return fail("invalid path")
        return try {
            if (f.isDirectory || f.mkdirs() || f.isDirectory) ok() else fail("mkdir failed")
        } catch (e: Exception) {
            fail("mkdir failed")
        }
    }

    @JavascriptInterface
    fun fsDelete(tag: String, path: String, recursive: Boolean): String {
        val f = resolve(path) ?: return fail("invalid path")
        if (f == root.canonicalFile) return fail("refusing to delete the save root")
        return try {
            if (!f.exists()) return ok()
            val deleted = if (recursive) f.deleteRecursively() else f.delete()
            if (deleted) ok() else fail("delete failed")
        } catch (e: Exception) {
            fail("delete failed")
        }
    }

    @JavascriptInterface
    fun fsList(tag: String, path: String, recursive: Boolean): String {
        val f = resolve(path) ?: return fail("invalid path")
        if (!f.isDirectory) return fail("not a directory")
        val files = ArrayList<String>()
        val folders = ArrayList<String>()
        try {
            if (recursive) {
                f.walkTopDown().forEach { child ->
                    if (child != f) {
                        val rel = child.relativeTo(f).path.replace(File.separatorChar, '/')
                        if (child.isDirectory) folders.add(rel) else files.add(rel)
                    }
                }
            } else {
                f.listFiles()?.forEach { child ->
                    if (child.isDirectory) folders.add(child.name) else files.add(child.name)
                }
            }
        } catch (e: Exception) {
            return fail("list failed")
        }
        files.sort()
        folders.sort()
        return JSONObject().apply {
            put("ok", true)
            put("files", JSONArray(files))
            put("folders", JSONArray(folders))
        }.toString()
    }

    @JavascriptInterface
    fun fsMove(tag: String, src: String, dest: String): String {
        val a = resolve(src) ?: return fail("invalid source")
        val b = resolve(dest) ?: return fail("invalid destination")
        if (!a.exists()) return fail("source missing")
        return try {
            b.parentFile?.mkdirs()
            if (b.exists()) b.deleteRecursively()
            val moved = a.renameTo(b)
            if (moved) return ok()
            a.copyRecursively(b, overwrite = true)
            a.deleteRecursively()
            ok()
        } catch (e: Exception) {
            fail("move failed")
        }
    }

    @JavascriptInterface
    fun fsCopy(tag: String, src: String, dest: String): String {
        val a = resolve(src) ?: return fail("invalid source")
        val b = resolve(dest) ?: return fail("invalid destination")
        if (!a.exists()) return fail("source missing")
        return try {
            b.parentFile?.mkdirs()
            if (a.isDirectory) a.copyRecursively(b, overwrite = true) else {
                b.writeBytes(a.readBytes())
            }
            ok()
        } catch (e: Exception) {
            fail("copy failed")
        }
    }

    /** Raw virtual gamepad state: {"b":bitmask,"ax":-1..1,"ay":-1..1}. Polled by the shim. */
    @JavascriptInterface
    fun inputState(): String = input.snapshotJson()

    @JavascriptInterface
    fun version(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
    } catch (_: Exception) {
        "1.0"
    }

    @JavascriptInterface
    fun log(message: String) {
        Log.i(TAG, message)
    }

    @JavascriptInterface
    fun toast(message: String) {
        mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    /**
     * The game's own Quit/Exit menu item (Construct Browser plugin "Close" action) ends in
     * window.close() in scripts/main.js. The shim routes that here so the whole app closes like
     * the desktop window would.
     */
    @JavascriptInterface
    fun exitApp() {
        Log.i(TAG, "exitApp requested by the game")
        mainHandler.post {
            val activity = context as? Activity ?: return@post
            // The game can be started from MainActivity (Settings shortcut -> PLAY), so the
            // launcher may sit below GameActivity in the same task. Activity.finishAndRemoveTask()
            // only removes the task when called on its root, which would just reveal the launcher
            // page; AppTask.finishAndRemoveTask() closes the whole task from any of its activities.
            val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            // TaskInfo.id is the task id on all supported API levels (taskId needs API 29).
            @Suppress("DEPRECATION")
            val appTask = am?.appTasks?.firstOrNull { it.taskInfo.id == activity.taskId }
            if (appTask != null) {
                appTask.finishAndRemoveTask()
            } else {
                activity.finishAffinity()
                activity.finishAndRemoveTask()
            }
        }
    }

    companion object {
        private const val TAG = "IORHost"
    }
}
