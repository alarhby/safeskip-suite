package app.safeskip.player.cast

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/**
 * Lightweight embedded HTTP 1.1 media server with Byte-Range (206 Partial Content) support.
 * Allows Chromecast / Google TV / Android TV devices on the same Wi-Fi network to stream
 * local videos stored on the user's phone (content:// or file:// URIs) with full seeking.
 */
class LocalCastMediaServer(private val context: Context) {

    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private var acceptJob: Job? = null

    @Volatile
    private var currentUri: Uri? = null

    @Volatile
    private var currentMimeType: String = "video/mp4"

    fun startAndServe(uri: Uri): String? {
        val ip = findLocalWifiIpv4() ?: return null
        currentUri = uri
        currentMimeType = resolveMimeType(uri)

        if (serverSocket == null || serverSocket?.isClosed == true) {
            val socket = ServerSocket(0)
            serverSocket = socket
            val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = serverScope

            acceptJob = serverScope.launch {
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    launch {
                        handleClient(client)
                    }
                }
            }
        }

        val port = serverSocket?.localPort ?: return null
        val ext = when {
            currentMimeType.contains("webm", ignoreCase = true) -> "webm"
            currentMimeType.contains("matroska", ignoreCase = true) -> "mkv"
            currentMimeType.contains("quicktime", ignoreCase = true) -> "mov"
            else -> "mp4"
        }
        return "http://$ip:$port/safeskip_local_${System.currentTimeMillis()}.$ext"
    }

    fun stop() {
        acceptJob?.cancel()
        scope?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope = null
        acceptJob = null
        currentUri = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 15_000
            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
            val out = client.getOutputStream()

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()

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
                    append("Access-Control-Allow-Headers: Range, Content-Type\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.UTF_8))
                out.flush()
                return
            }

            val uri = currentUri
            if (uri == null) {
                writeSimpleResponse(out, "404 Not Found", "No media loaded")
                return
            }

            val afd = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull()
            if (afd == null) {
                writeSimpleResponse(out, "404 Not Found", "Cannot open local media")
                return
            }

            afd.use { descriptor ->
                val fileSize = descriptor.length
                val mime = currentMimeType

                if (fileSize == AssetFileDescriptor.UNKNOWN_LENGTH || fileSize <= 0L) {
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $mime\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.UTF_8))
                    out.flush()
                    if (method != "HEAD") {
                        descriptor.createInputStream().use { input ->
                            streamBytes(input, out, Long.MAX_VALUE)
                        }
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
                        // Suffix range: bytes=-500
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
                    append("Connection: close\r\n\r\n")
                }

                out.write(headers.toByteArray(Charsets.UTF_8))
                out.flush()

                if (method == "HEAD") return

                descriptor.createInputStream().use { fis ->
                    if (start > 0L) {
                        skipExactly(fis, start)
                    }
                    streamBytes(fis, out, contentLength)
                }
            }
        }
    }

    private fun skipExactly(fis: FileInputStream, offset: Long) {
        try {
            fis.channel.position(fis.channel.position() + offset)
        } catch (_: Exception) {
            var remaining = offset
            while (remaining > 0L) {
                val skipped = fis.skip(remaining)
                if (skipped <= 0L) break
                remaining -= skipped
            }
        }
    }

    private fun streamBytes(input: java.io.InputStream, out: OutputStream, bytesToCopy: Long) {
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
            // Client closed connection (normal during seeking)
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
            lower.endsWith(".m3u8") -> "application/x-mpegURL"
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
