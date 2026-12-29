package app.safeskip.player.cast

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Embedded HTTP 1.1 Media Server with full Byte-Range (206 Partial Content) support:
 * 1. Serves local phone videos (content:// or file://) reliably to Chromecast / Smart TVs
 *    with exact Content-Length resolution (ParcelFileDescriptor channel size / OpenableColumns).
 * 2. Proxies protected web streams (MP4 / HLS .m3u8) with their captured Referer/Cookie/User-Agent
 *    headers so Chromecast can play streams from hosts like DoodStream, Mp4upload, megamax, etc.
 */
class LocalCastMediaServer(private val context: Context) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private var acceptJob: Job? = null

    @Volatile
    private var currentLocalUri: Uri? = null

    @Volatile
    private var currentLocalMime: String = "video/mp4"

    @Volatile
    private var currentProxyHeaders: Map<String, String> = emptyMap()

    @Volatile
    private var currentBaseHostPort: String = ""

    @Volatile
    private var currentMegaFile: app.safeskip.player.mega.MegaResolvedFile? = null

    private fun ensureStarted(loopbackOnly: Boolean = false): String? {
        val ip = if (loopbackOnly) "127.0.0.1" else (findLocalWifiIpv4() ?: return null)
        if (serverSocket == null || serverSocket?.isClosed == true) {
            val socket = ServerSocket(0)
            socket.reuseAddress = true
            serverSocket = socket
            val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = serverScope
            acceptJob = serverScope.launch {
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch { handleClient(client) }
                }
            }
        }
        val port = serverSocket?.localPort ?: return null
        val hostPort = "http://$ip:$port"
        if (!loopbackOnly) currentBaseHostPort = hostPort
        return hostPort
    }

    fun startAndServeLocal(uri: Uri): Pair<String, String>? {
        val base = ensureStarted() ?: return null
        currentLocalUri = uri
        currentLocalMime = resolveMimeType(uri)
        val ext = when {
            currentLocalMime.contains("webm", true) -> "webm"
            currentLocalMime.contains("matroska", true) -> "mkv"
            currentLocalMime.contains("quicktime", true) -> "mov"
            else -> "mp4"
        }
        val url = "$base/local/${System.currentTimeMillis()}.$ext"
        return url to currentLocalMime
    }

    fun startAndServeMega(megaUrl: String, loopbackOnly: Boolean = false): Pair<String, String>? {
        val resolved = app.safeskip.player.mega.MegaNzResolver.resolve(megaUrl) ?: return null
        val base = ensureStarted(loopbackOnly = loopbackOnly) ?: return null
        currentMegaFile = resolved
        val lower = resolved.fileName.lowercase()
        val mime = when {
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }
        val ext = lower.substringAfterLast('.', "mp4").take(5)
        return "$base/mega/${resolved.fileId}.$ext" to mime
    }

    fun startAndProxyWebStream(
        targetUrl: String,
        headers: Map<String, String>,
        isHls: Boolean,
    ): Pair<String, String>? {
        val base = ensureStarted() ?: return null
        currentProxyHeaders = headers
        val encoded = URLEncoder.encode(targetUrl, "UTF-8")
        val mime = if (isHls || targetUrl.contains(".m3u8", true)) {
            "application/x-mpegURL"
        } else {
            "video/mp4"
        }
        val path = if (mime == "application/x-mpegURL") "/proxy.m3u8" else "/proxy.mp4"
        return "$base$path?url=$encoded" to mime
    }

    fun stop() {
        acceptJob?.cancel()
        scope?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope = null
        acceptJob = null
        currentLocalUri = null
        currentMegaFile = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 25_000
            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
            val out = client.getOutputStream()

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawPath = parts[1]

            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(":").trim()
                }
            }

            if (method == "OPTIONS") {
                val headers = buildString {
                    append("HTTP/1.1 204 No Content\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                    append("Access-Control-Allow-Headers: Range, Content-Type, Origin, Accept\r\n")
                    append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.UTF_8))
                out.flush()
                return
            }

            if (rawPath.startsWith("/mega/")) {
                handleMegaRequest(method, rangeHeader, out)
            } else if (rawPath.startsWith("/proxy")) {
                val query = rawPath.substringAfter("?", "")
                val encodedUrl = query.split("&")
                    .firstOrNull { it.startsWith("url=") }
                    ?.removePrefix("url=")
                val targetUrl = encodedUrl?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                if (targetUrl.isNullOrBlank()) {
                    writeSimpleResponse(out, "400 Bad Request", "Missing url")
                    return
                }
                handleProxyRequest(method, targetUrl, rangeHeader, out)
            } else {
                handleLocalFileRequest(method, rangeHeader, out)
            }
        }
    }

    private fun handleMegaRequest(method: String, rangeHeader: String?, out: OutputStream) {
        val mega = currentMegaFile
        if (mega == null) {
            writeSimpleResponse(out, "404 Not Found", "No MEGA media loaded")
            return
        }

        val fileSize = mega.fileSize
        var start = 0L
        var end = fileSize - 1L
        var isPartial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(",").trim()
            val bounds = spec.split("-")
            val s = bounds.getOrNull(0)?.toLongOrNull()
            val e = bounds.getOrNull(1)?.toLongOrNull()
            if (s != null) {
                start = s.coerceIn(0L, fileSize - 1L)
                end = (e ?: (fileSize - 1L)).coerceIn(start, fileSize - 1L)
                isPartial = true
            } else if (e != null) {
                start = (fileSize - e).coerceAtLeast(0L)
                end = fileSize - 1L
                isPartial = true
            }
        }

        val contentLength = (end - start) + 1L
        val lowerName = mega.fileName.lowercase()
        val mime = when {
            lowerName.endsWith(".webm") -> "video/webm"
            lowerName.endsWith(".mkv") -> "video/x-matroska"
            lowerName.endsWith(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }

        val headers = buildString {
            if (isPartial) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$fileSize\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: $mime\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
            append("Connection: close\r\n\r\n")
        }

        out.write(headers.toByteArray(Charsets.UTF_8))
        out.flush()
        if (method == "HEAD") return

        // Align to 16-byte AES-128-CTR block boundary for exact random-access decryption
        val blockIndex = start / 16L
        val alignedStart = blockIndex * 16L
        var skipRemaining = (start - alignedStart).toInt()

        val upstreamReq = Request.Builder()
            .url(mega.cdnUrl)
            .header("Range", "bytes=$alignedStart-$end")
            .build()

        val response = runCatching { httpClient.newCall(upstreamReq).execute() }.getOrNull() ?: return
        response.use { res ->
            if (!res.isSuccessful && res.code != 206) return
            val cipher = app.safeskip.player.mega.MegaNzResolver.createCtrCipher(mega.aesKey, mega.nonce, blockIndex)
            val buf = ByteArray(64 * 1024)
            var bytesLeftToWrite = contentLength
            try {
                res.body?.byteStream()?.use { input ->
                    while (bytesLeftToWrite > 0L) {
                        val read = input.read(buf)
                        if (read == -1) break
                        val dec = cipher.update(buf, 0, read) ?: continue
                        val offset = if (skipRemaining > 0) {
                            val drop = minOf(skipRemaining, dec.size)
                            skipRemaining -= drop
                            drop
                        } else {
                            0
                        }
                        val avail = dec.size - offset
                        if (avail > 0) {
                            val toWrite = minOf(avail.toLong(), bytesLeftToWrite).toInt()
                            out.write(dec, offset, toWrite)
                            bytesLeftToWrite -= toWrite
                        }
                    }
                    out.flush()
                }
            } catch (_: Exception) {
                // Normal disconnect during seeking
            }
        }
    }

    private fun handleLocalFileRequest(method: String, rangeHeader: String?, out: OutputStream) {
        val uri = currentLocalUri
        if (uri == null) {
            writeSimpleResponse(out, "404 Not Found", "No local media loaded")
            return
        }

        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd == null) {
            writeSimpleResponse(out, "404 Not Found", "Cannot open local file descriptor")
            return
        }

        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { fis ->
                val fileSize = resolveLocalFileSize(uri, fis, descriptor.statSize)
                val mime = currentLocalMime

                if (fileSize <= 0L) {
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $mime\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.UTF_8))
                    out.flush()
                    if (method != "HEAD") {
                        streamBytes(fis, out, Long.MAX_VALUE)
                    }
                    return
                }

                var start = 0L
                var end = fileSize - 1L
                var isPartial = false

                if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
                    val spec = rangeHeader.removePrefix("bytes=").substringBefore(",").trim()
                    val bounds = spec.split("-")
                    val s = bounds.getOrNull(0)?.toLongOrNull()
                    val e = bounds.getOrNull(1)?.toLongOrNull()
                    if (s != null) {
                        start = s.coerceIn(0L, fileSize - 1L)
                        end = (e ?: (fileSize - 1L)).coerceIn(start, fileSize - 1L)
                        isPartial = true
                    } else if (e != null) {
                        start = (fileSize - e).coerceAtLeast(0L)
                        end = fileSize - 1L
                        isPartial = true
                    }
                }

                val contentLength = (end - start) + 1L
                val headers = buildString {
                    if (isPartial) {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Range: bytes $start-$end/$fileSize\r\n")
                    } else {
                        append("HTTP/1.1 200 OK\r\n")
                    }
                    append("Content-Type: $mime\r\n")
                    append("Content-Length: $contentLength\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
                    append("Connection: close\r\n\r\n")
                }

                out.write(headers.toByteArray(Charsets.UTF_8))
                out.flush()
                if (method == "HEAD") return

                if (start > 0L) {
                    seekStream(fis, start)
                }
                streamBytes(fis, out, contentLength)
            }
        }
    }

    private fun handleProxyRequest(
        method: String,
        targetUrl: String,
        rangeHeader: String?,
        out: OutputStream,
    ) {
        val reqBuilder = Request.Builder().url(targetUrl)
        if (method == "HEAD") reqBuilder.head() else reqBuilder.get()

        currentProxyHeaders.forEach { (k, v) ->
            if (v.isNotBlank()) reqBuilder.header(k, v)
        }
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }

        val response = runCatching { httpClient.newCall(reqBuilder.build()).execute() }.getOrNull()
        if (response == null) {
            writeSimpleResponse(out, "502 Bad Gateway", "Upstream stream unreachable")
            return
        }

        response.use { res ->
            val contentType = res.header("Content-Type") ?: "video/mp4"
            val isM3u8 = targetUrl.contains(".m3u8", true) ||
                contentType.contains("mpegurl", true)

            if (isM3u8 && method != "HEAD") {
                val bodyText = res.body?.string().orEmpty()
                val rewritten = rewriteM3u8(bodyText, targetUrl)
                val bytes = rewritten.toByteArray(Charsets.UTF_8)
                val headers = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/x-mpegURL\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.flush()
                return
            }

            val statusLine = "HTTP/1.1 ${res.code} ${res.message.ifBlank { "OK" }}"
            val headers = buildString {
                append("$statusLine\r\n")
                append("Content-Type: $contentType\r\n")
                res.header("Content-Length")?.let { append("Content-Length: $it\r\n") }
                res.header("Content-Range")?.let { append("Content-Range: $it\r\n") }
                append("Accept-Ranges: bytes\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray(Charsets.UTF_8))
            out.flush()

            if (method != "HEAD") {
                res.body?.byteStream()?.use { upstream ->
                    streamBytes(upstream, out, Long.MAX_VALUE)
                }
            }
        }
    }

    private fun rewriteM3u8(playlist: String, baseUrlStr: String): String {
        val baseUrl = runCatching { URL(baseUrlStr) }.getOrNull() ?: return playlist
        val proxyRoot = currentBaseHostPort
        return playlist.lines().joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                // Rewrite URI="..." inside #EXT-X-KEY or #EXT-X-MEDIA tags
                if (trimmed.contains("URI=\"")) {
                    Regex("""URI="([^"]+)"""").replace(line) { m ->
                        val resolved = runCatching { URL(baseUrl, m.groupValues[1]).toString() }.getOrDefault(m.groupValues[1])
                        val enc = URLEncoder.encode(resolved, "UTF-8")
                        "URI=\"$proxyRoot/proxy?url=$enc\""
                    }
                } else {
                    line
                }
            } else {
                val resolved = runCatching { URL(baseUrl, trimmed).toString() }.getOrDefault(trimmed)
                val enc = URLEncoder.encode(resolved, "UTF-8")
                val suffix = if (resolved.contains(".m3u8", true)) ".m3u8" else ".ts"
                "$proxyRoot/proxy$suffix?url=$enc"
            }
        }
    }

    private fun resolveLocalFileSize(uri: Uri, fis: FileInputStream, statSize: Long): Long {
        if (statSize > 0L) return statSize
        val chanSize = runCatching { fis.channel.size() }.getOrDefault(-1L)
        if (chanSize > 0L) return chanSize
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun seekStream(fis: FileInputStream, offset: Long) {
        try {
            fis.channel.position(offset)
        } catch (_: Exception) {
            var remaining = offset
            while (remaining > 0L) {
                val skipped = fis.skip(remaining)
                if (skipped <= 0L) break
                remaining -= skipped
            }
        }
    }

    private fun streamBytes(input: InputStream, out: OutputStream, bytesToCopy: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = bytesToCopy
        try {
            while (remaining > 0L) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read == -1) break
                out.write(buffer, 0, read)
                remaining -= read
            }
            out.flush()
        } catch (_: Exception) {
            // Normal disconnect during seeking
        }
    }

    private fun writeSimpleResponse(out: OutputStream, status: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val response = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            out.write(response.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        }
    }

    private fun resolveMimeType(uri: Uri): String {
        val detected = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (!detected.isNullOrBlank() && detected != "application/octet-stream") return detected
        val lower = uri.toString().lowercase()
        return when {
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }
    }

    private fun findLocalWifiIpv4(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull()
            ?: return null

        var fallback: String? = null
        for (intf in interfaces) {
            if (!intf.isUp || intf.isLoopback) continue
            val name = intf.name.lowercase()
            val isWifiOrLan = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap")
            for (addr in intf.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    if (isWifiOrLan) return host
                    if (addr.isSiteLocalAddress && fallback == null) fallback = host
                }
            }
        }
        return fallback
    }
}
