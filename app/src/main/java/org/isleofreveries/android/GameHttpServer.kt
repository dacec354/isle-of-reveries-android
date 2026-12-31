package org.isleofreveries.android

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Tiny loopback HTTP server that serves the extracted Construct 3 web export to the
 * WebView, exactly like a hosted HTML5 game would be served, plus our injected shim
 * assets under __ior/. Loopback http://127.0.0.1 is a secure context, so ES modules,
 * module workers, WebAudio and crypto.subtle all behave like on a normal web server.
 *
 * The server only listens on 127.0.0.1 and requires an unguessable per-session token
 * in the path, so other apps on the device cannot reach the game files or saves.
 */
class GameHttpServer(
    private val wwwDir: File,
    private val assetProvider: (String) -> ByteArray?,
    private val indexScripts: List<String> = listOf(
        "__ior/wrapper.js",
        "__ior/fs.js",
        "__ior/steam.js",
        "__ior/input.js",
        "__ior/android-bridge.js",
    ),
) {
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(6)
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    private val token = randomToken()

    var port: Int = 0
        private set

    val pageUrl: String
        get() = "http://127.0.0.1:$port/$token/index.html"

    fun start(): Int {
        val address = InetAddress.getByName("127.0.0.1")
        val socket = try {
            // Prefer a stable port so localStorage / IndexedDB keep the same origin.
            ServerSocket(39361, 8, address)
        } catch (e: IOException) {
            ServerSocket(0, 8, address)
        }
        serverSocket = socket
        port = socket.localPort
        running.set(true)
        val thread = Thread({
            while (running.get()) {
                try {
                    val client = socket.accept()
                    pool.execute { handle(client) }
                } catch (e: IOException) {
                    if (!running.get()) break
                }
            }
        }, "ior-http")
        thread.isDaemon = true
        thread.start()
        return port
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        serverSocket = null
        pool.shutdownNow()
    }

    private fun handle(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 20000
                val input = BufferedInputStream(s.getInputStream())
                val out = BufferedOutputStream(s.getOutputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    sendStatus(out, 400, "Bad Request")
                    return
                }
                val method = parts[0]
                val rawTarget = parts[1]
                val headers = HashMap<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
                if (method != "GET" && method != "HEAD") {
                    sendStatus(out, 405, "Method Not Allowed")
                    return
                }
                val target = decodePath(rawTarget.substringBefore('?').substringBefore('#'))
                val prefix = "/$token/"
                if (!target.startsWith(prefix)) {
                    sendStatus(out, 403, "Forbidden")
                    return
                }
                var rel = target.substring(prefix.length)
                if (rel.isEmpty()) rel = "index.html"
                val head = method == "HEAD"

                if (rel.startsWith("__ior/")) {
                    val asset = assetProvider(rel.removePrefix("__ior/"))
                    if (asset == null) {
                        sendStatus(out, 404, "Not Found")
                        return
                    }
                    sendBytes(out, 200, "OK", mimeType(rel), asset, null, head, null)
                    return
                }

                if (rel == "index.html") {
                    val indexFile = File(wwwDir, "index.html")
                    if (!indexFile.isFile) {
                        sendStatus(out, 404, "Not Found")
                        return
                    }
                    var html = indexFile.readText(Charsets.UTF_8)
                    val inject = indexScripts.joinToString("") { "<script src=\"$it\"></script>\n" }
                    html = if (html.contains("</head>")) html.replaceFirst("</head>", inject + "</head>") else inject + html
                    val bytes = html.toByteArray(Charsets.UTF_8)
                    sendBytes(out, 200, "OK", "text/html; charset=utf-8", bytes, null, head, null)
                    return
                }

                val root = wwwDir.canonicalFile
                val file = File(root, rel).canonicalFile
                if (!file.path.startsWith(root.path + File.separator) || !file.isFile) {
                    sendStatus(out, 404, "Not Found")
                    return
                }

                // The Windows Steam export is a "windows-webview2" Construct build; the Linux
                // build is "linux-cef". Apart from that one string in scripts/main.js the web
                // export is identical, and our shim implements the linux-cef wrapper protocol,
                // so rewrite the export type on the fly. This also makes Windows-built asset
                // bundles (including the community Chinese patch, which is based on the
                // Windows build) run in our WebView wrapper without touching any game file.
                if (rel == "scripts/main.js") {
                    val js = file.readText(Charsets.UTF_8)
                    val windows = "exportType:\"windows-webview2\""
                    if (js.contains(windows)) {
                        val rewritten = js.replace(windows, "exportType:\"linux-cef\"")
                        sendBytes(out, 200, "OK", "text/javascript; charset=utf-8", rewritten.toByteArray(Charsets.UTF_8), null, head, null)
                        return
                    }
                }
                val size = file.length()
                val range = headers["range"]
                if (range != null && range.startsWith("bytes=")) {
                    val spec = range.removePrefix("bytes=").substringBefore(',')
                    val dash = spec.indexOf('-')
                    if (dash >= 0) {
                        val startStr = spec.substring(0, dash).trim()
                        val endStr = spec.substring(dash + 1).trim()
                        var start = if (startStr.isEmpty()) -1L else startStr.toLongOrNull() ?: -1L
                        var end = if (endStr.isEmpty()) -1L else endStr.toLongOrNull() ?: -1L
                        if (start < 0 && end > 0) {
                            start = (size - end).coerceAtLeast(0)
                            end = size - 1
                        } else if (end < 0 || end >= size) {
                            end = size - 1
                        }
                        if (start < 0 || start >= size || start > end) {
                            sendStatus(out, 416, "Range Not Satisfiable")
                            return
                        }
                        val length = end - start + 1
                        sendFileRange(out, file, start, length, "bytes $start-$end/$size", head)
                        return
                    }
                }
                sendFileRange(out, file, 0, size, null, head)
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        }
    }

    private fun sendFileRange(out: BufferedOutputStream, file: File, start: Long, length: Long, contentRange: String?, head: Boolean) {
        val response = StringBuilder()
        response.append(if (contentRange != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
        response.append("Content-Type: ").append(mimeType(file.name)).append("\r\n")
        response.append("Content-Length: ").append(length).append("\r\n")
        response.append("Accept-Ranges: bytes\r\n")
        if (contentRange != null) response.append("Content-Range: ").append(contentRange).append("\r\n")
        appendCommonHeaders(response)
        response.append("\r\n")
        out.write(response.toString().toByteArray(Charsets.US_ASCII))
        if (!head) {
            FileInputStream(file).use { fis ->
                fis.channel.position(start)
                val buf = ByteArray(256 * 1024)
                var left = length
                while (left > 0) {
                    val n = fis.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n)
                    left -= n
                }
            }
        }
        out.flush()
    }

    private fun sendBytes(out: BufferedOutputStream, status: Int, reason: String, type: String, bytes: ByteArray, extra: Map<String, String>?, head: Boolean, contentRange: String?) {
        val response = StringBuilder()
        response.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
        response.append("Content-Type: ").append(type).append("\r\n")
        response.append("Content-Length: ").append(bytes.size).append("\r\n")
        appendCommonHeaders(response)
        extra?.forEach { (k, v) -> response.append(k).append(": ").append(v).append("\r\n") }
        response.append("\r\n")
        out.write(response.toString().toByteArray(Charsets.US_ASCII))
        if (!head) out.write(bytes)
        out.flush()
    }

    private fun appendCommonHeaders(sb: StringBuilder) {
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Cross-Origin-Resource-Policy: cross-origin\r\n")
        sb.append("Connection: close\r\n")
    }

    private fun sendStatus(out: BufferedOutputStream, code: Int, reason: String) {
        val body = (code.toString() + " " + reason).toByteArray(Charsets.UTF_8)
        try {
            sendBytes(out, code, reason, "text/plain; charset=utf-8", body, null, false, null)
        } catch (_: IOException) {
        }
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                buf.write(b)
                if (buf.size() > 16384) return null
            }
        }
        return buf.toString("ISO-8859-1")
    }

    private fun decodePath(path: String): String = try {
        URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        path
    }

    private fun mimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "text/html; charset=utf-8"
            "js", "mjs" -> "text/javascript; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "webp" -> "image/webp"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "mp4" -> "video/mp4"
            "wasm" -> "application/wasm"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            "txt" -> "text/plain; charset=utf-8"
            else -> "application/octet-stream"
        }
    }

    private fun randomToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        val sb = StringBuilder()
        for (b in bytes) sb.append(alphabet[(b.toInt() and 0xFF) % alphabet.length])
        return sb.toString()
    }
}
