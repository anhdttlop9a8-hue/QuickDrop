package com.tuananh.quickdrop.engine

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Pure-Kotlin Streaming HTTP/1.1 LAN Server.
 * Handles multi-GB uploads & downloads via 64KB chunked streaming (constant ~15MB RAM).
 */
class LanHttpServer(private val context: Context, private val port: Int = TransferStore.PORT) {

    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile private var running = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val webHtml: ByteArray by lazy {
        context.assets.open("web/index.html").use { it.readBytes() }
    }

    fun start() {
        if (running) return
        running = true
        val ss = ServerSocket(port)
        ss.reuseAddress = true
        serverSocket = ss
        pool.execute {
            while (running) {
                try {
                    val client = ss.accept()
                    pool.execute { handleClient(client) }
                } catch (_: IOException) {
                    if (!running) break
                }
            }
        }
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        pool.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 60_000
            val input = BufferedInputStream(sock.getInputStream(), 65536)
            val output = sock.getOutputStream()

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullPath = parts[1]
            val path = fullPath.substringBefore('?')
            val query = parseQuery(fullPath.substringAfter('?', ""))

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }

            if (method == "OPTIONS") {
                sendText(output, 200, "text/plain", "OK")
                return
            }

            // Serve embedded Liquid Glass Web UI at "/"
            if (method == "GET" && (path == "/" || path == "/index.html")) {
                sendBytes(output, 200, "text/html; charset=utf-8", webHtml)
                return
            }

            // PIN Authentication Check for all /api/* endpoints
            val providedPin = query["pin"] ?: headers["x-pin"] ?: ""
            if (TransferStore.pinRequired && providedPin != TransferStore.sessionPin) {
                val err = JSONObject().put("error", "PIN_REQUIRED").put("pinRequired", true).toString()
                sendText(output, 401, "application/json; charset=utf-8", err)
                return
            }

            when {
                method == "GET" && path == "/api/state" -> handleState(output)
                method == "GET" && path == "/api/download" -> handleDownload(query["id"], output)
                method == "POST" && path == "/api/upload" -> handleUpload(headers, input, output)
                method == "POST" && path == "/api/clipboard" -> handleClipboardPost(headers, input, output)
                else -> sendText(output, 404, "text/plain", "Not Found")
            }
        }
    }

    private fun handleState(output: OutputStream) {
        val json = JSONObject().apply {
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            put("pinRequired", TransferStore.pinRequired)
            put("files", JSONArray().apply {
                TransferStore.sharedFiles.forEach { f ->
                    put(JSONObject().apply {
                        put("id", f.id)
                        put("name", f.name)
                        put("size", f.sizeBytes)
                        put("sizeText", NetworkUtils.formatBytes(f.sizeBytes))
                        put("mime", f.mimeType)
                    })
                }
            })
            put("clipboard", JSONArray().apply {
                TransferStore.clipboardItems.take(20).forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("text", c.text)
                        put("fromRemote", c.fromRemote)
                        put("time", c.timestampMs)
                    })
                }
            })
            put("history", JSONArray().apply {
                TransferStore.history.take(20).forEach { h ->
                    put(JSONObject().apply {
                        put("name", h.name)
                        put("sizeText", NetworkUtils.formatBytes(h.sizeBytes))
                        put("incoming", h.incoming)
                        put("time", h.timestampMs)
                    })
                }
            })
        }
        sendText(output, 200, "application/json; charset=utf-8", json.toString())
    }

    private fun handleDownload(id: String?, output: OutputStream) {
        val item = TransferStore.sharedFiles.firstOrNull { it.id == id }
        if (item == null) {
            sendText(output, 404, "text/plain", "File not found")
            return
        }
        try {
            val stream = context.contentResolver.openInputStream(item.uri)
            if (stream == null) {
                sendText(output, 404, "text/plain", "Cannot open file")
                return
            }
            TransferStore.liveStatusText = "Đang gửi: ${item.name}"
            TransferStore.notifyChanged()

            val safeName = item.name.replace("\"", "_")
            val hdr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${item.mimeType.ifBlank { "application/octet-stream" }}\r\n")
                if (item.sizeBytes > 0) append("Content-Length: ${item.sizeBytes}\r\n")
                append("Content-Disposition: attachment; filename=\"$safeName\"\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(hdr.toByteArray(Charsets.ISO_8859_1))

            stream.use { ins ->
                val buf = ByteArray(65536)
                var total = 0L
                while (true) {
                    val read = ins.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    total += read
                }
                output.flush()
                TransferStore.addHistory(TransferRecord(name = item.name, sizeBytes = total, incoming = false, savedUri = item.uri))
            }
            TransferStore.liveStatusText = "Đã gửi xong: ${item.name}"
            TransferStore.notifyChanged()
        } catch (e: Exception) {
            TransferStore.liveStatusText = "Lỗi gửi: ${e.message}"
            TransferStore.notifyChanged()
        }
    }

    private fun handleUpload(headers: Map<String, String>, input: InputStream, output: OutputStream) {
        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLength <= 0L) {
            sendText(output, 400, "application/json", """{"error":"Empty upload"}""")
            return
        }
        val rawName = headers["x-file-name"]?.let {
            try { URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it }
        } ?: "QuickDrop_${System.currentTimeMillis()}.bin"
        val mime = headers["x-file-mime"] ?: "application/octet-stream"

        TransferStore.liveStatusText = "Đang nhận: $rawName"
        TransferStore.notifyChanged()

        val savedUri = saveIncomingStream(rawName, mime, contentLength, input)
        if (savedUri != null) {
            TransferStore.addHistory(TransferRecord(name = rawName, sizeBytes = contentLength, incoming = true, savedUri = savedUri))
            TransferStore.liveStatusText = "Đã nhận: $rawName (${NetworkUtils.formatBytes(contentLength)})"
            TransferStore.notifyChanged()
            sendText(output, 200, "application/json; charset=utf-8", JSONObject().put("ok", true).put("name", rawName).toString())
        } else {
            TransferStore.liveStatusText = "Lỗi lưu tệp nhận"
            TransferStore.notifyChanged()
            sendText(output, 500, "application/json", """{"error":"Save failed"}""")
        }
    }

    private fun saveIncomingStream(name: String, mime: String, contentLength: Long, input: InputStream): Uri? {
        return try {
            val isImage = mime.startsWith("image/")
            val isVideo = mime.startsWith("video/")
            val collection = when {
                isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
                else -> MediaStore.Files.getContentUri("external")
            }
            val relDir = when {
                isImage -> Environment.DIRECTORY_PICTURES + "/QuickDrop"
                isVideo -> Environment.DIRECTORY_MOVIES + "/QuickDrop"
                else -> Environment.DIRECTORY_DOWNLOADS + "/QuickDrop"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(collection, values) ?: return null
            context.contentResolver.openOutputStream(uri)?.use { os ->
                val buf = ByteArray(65536)
                var remaining = contentLength
                while (remaining > 0) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val r = input.read(buf, 0, toRead)
                    if (r <= 0) break
                    os.write(buf, 0, r)
                    remaining -= r
                }
                os.flush()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            null
        }
    }

    private fun handleClipboardPost(headers: Map<String, String>, input: InputStream, output: OutputStream) {
        val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 256_000) ?: 0
        val bodyBytes = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = input.read(bodyBytes, off, len - off)
            if (r <= 0) break
            off += r
        }
        val text = try {
            val raw = bodyBytes.toString(Charsets.UTF_8)
            if (raw.trimStart().startsWith("{")) JSONObject(raw).optString("text", "") else raw
        } catch (_: Exception) {
            ""
        }

        if (text.isNotBlank()) {
            TransferStore.addClipboard(text, fromRemote = true)
            mainHandler.post {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("QuickDrop", text))
            }
        }
        sendText(output, 200, "application/json; charset=utf-8", """{"ok":true}""")
    }

    private fun sendText(output: OutputStream, code: Int, contentType: String, body: String) {
        sendBytes(output, code, contentType, body.toByteArray(Charsets.UTF_8))
    }

    private fun sendBytes(output: OutputStream, code: Int, contentType: String, bytes: ByteArray) {
        val status = when (code) {
            200 -> "200 OK"
            400 -> "400 Bad Request"
            401 -> "401 Unauthorized"
            404 -> "404 Not Found"
            else -> "500 Internal Server Error"
        }
        val header = "HTTP/1.1 $status\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Headers: X-Pin, X-File-Name, X-File-Mime, Content-Type\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        output.write(bytes)
        output.flush()
    }

    private fun readLineAscii(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1 && b != '\n'.code) {
            if (b != '\r'.code) out.write(b)
            b = input.read()
        }
        return out.toString("ISO-8859-1")
    }

    private fun parseQuery(q: String): Map<String, String> {
        if (q.isEmpty()) return emptyMap()
        val map = HashMap<String, String>()
        q.split("&").forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }
}
