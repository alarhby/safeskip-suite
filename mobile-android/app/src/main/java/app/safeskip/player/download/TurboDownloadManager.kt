package app.safeskip.player.download

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URL
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

data class DownloadTaskItem(
    val id: String,
    val title: String,
    val sourceUrl: String,
    val sourceType: SourceType,
    val qualityLabel: String = "",
    val headers: Map<String, String> = emptyMap(),
    val localFilePath: String = "",
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val activeConnections: Int = 0,
    val completedSegments: Int = 0,
    val totalSegments: Int = 0,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    val progressFraction: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            totalSegments > 0 -> (completedSegments.toFloat() / totalSegments.toFloat()).coerceIn(0f, 1f)
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    fun toLocalProfile(): SafeSkipProfile = SafeSkipProfile(
        id = "dl_$id",
        title = title,
        sourceType = SourceType.LOCAL,
        sourceUrl = Uri.fromFile(File(localFilePath)).toString(),
        description = "محمّل محلياً${if (qualityLabel.isNotBlank()) " • $qualityLabel" else ""}",
        intervals = emptyList(),
    )
}

/**
 * Innovative 3-Tier Accelerated Video & Multi-Segment Stream Download Engine:
 * - Tier 1 (Direct MP4/WebM/MKV): Safe zero-waste Range probe -> 4x/8x/12x parallel FileChannel
 *   byte-range downloading with 128 KB buffers + automatic single-stream fallback on rate limits.
 * - Tier 2 (Multi-Segment HLS / fMP4 / Disguised Segments):
 *   * Detects #EXTM3U even on extension-less / text/plain URLs.
 *   * Supports Master -> highest quality variant selection.
 *   * Supports fMP4 HLS (#EXT-X-MAP init.mp4 + .m4s segments -> valid .mp4 output).
 *   * Strips disguised PNG/JPG/GIF garbage headers before MPEG-TS 0x47 sync bytes.
 *   * Decrypts AES-128-CBC encrypted HLS streams natively.
 * - Tier 3 (Android System DownloadManager Fallback): If a CDN blocks OkHttp with HTTP 403,
 *   hands off to Android's native DownloadManager with full Referer/Cookie/User-Agent headers.
 */
class TurboDownloadManager(private val context: Context) {

    private val downloadsDir: File = File(
        context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
        "SafeSkipDownloads",
    ).apply { mkdirs() }

    private val metaFile = File(context.filesDir, "safeskip_downloads_v1.json")
    private val httpClient: OkHttpClient = buildHighSpeedClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningJobs = ConcurrentHashMap<String, Job>()

    private val _maxConnections = MutableStateFlow(12)
    val maxConnections: StateFlow<Int> = _maxConnections.asStateFlow()

    private val _tasks = MutableStateFlow<List<DownloadTaskItem>>(emptyList())
    val tasks: StateFlow<List<DownloadTaskItem>> = _tasks.asStateFlow()

    init {
        _tasks.value = loadPersistedTasks()
    }

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun buildHighSpeedClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 16
                }
            )
            .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)

        runCatching {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    fun setMaxConnections(count: Int) {
        _maxConnections.value = count.coerceIn(2, 12)
    }

    fun enqueueDownload(
        title: String,
        url: String,
        sourceType: SourceType,
        headers: Map<String, String>,
        qualityLabel: String = "",
    ): DownloadTaskItem {
        val existing = _tasks.value.firstOrNull {
            it.sourceUrl == url && (it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED)
        }
        if (existing != null) return existing

        val id = "dl_${System.currentTimeMillis()}"
        val safeTitle = title.ifBlank { "SafeSkip_Video" }
            .replace(Regex("""[^\w\u0600-\u06FF\s-]+"""), "_")
            .trim()
            .take(48)
            .ifBlank { "video" }
        val ext = if (sourceType == SourceType.HLS || url.contains(".m3u8", true)) "ts" else "mp4"
        val outFile = File(downloadsDir, "${safeTitle}_${id.takeLast(5)}.$ext")

        val item = DownloadTaskItem(
            id = id,
            title = title.ifBlank { safeTitle },
            sourceUrl = url,
            sourceType = sourceType,
            qualityLabel = qualityLabel,
            headers = headers,
            localFilePath = outFile.absolutePath,
            status = DownloadStatus.QUEUED,
        )

        _tasks.value = listOf(item) + _tasks.value
        persistTasks()
        startTask(item.id)
        return item
    }

    fun startTask(taskId: String) {
        if (runningJobs[taskId]?.isActive == true) return
        val item = _tasks.value.firstOrNull { it.id == taskId } ?: return

        val job = scope.launch {
            updateTask(taskId) {
                it.copy(
                    status = DownloadStatus.DOWNLOADING,
                    errorMessage = null,
                    speedBytesPerSec = 0L,
                )
            }
            try {
                if (app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(item.sourceUrl)) {
                    downloadMegaParallel(item)
                } else {
                    val isHls = item.sourceType == SourceType.HLS ||
                        item.sourceUrl.contains(".m3u8", true) ||
                        item.sourceUrl.contains("master.txt", true)
                    if (isHls) {
                        downloadHlsParallel(item)
                    } else {
                        downloadDirectSmart(item)
                    }
                }
            } catch (_: CancellationException) {
                // Handled by pauseTask / deleteTask
            } catch (e: Exception) {
                // Tier 3: If direct MP4 got HTTP 403/503, hand off to Android System DownloadManager
                val msg = e.localizedMessage ?: "تعذّر إكمال التحميل"
                val isDirect = item.sourceType != SourceType.HLS && !item.sourceUrl.contains(".m3u8", true)
                val handedOff = if (isDirect && (msg.contains("403") || msg.contains("503"))) {
                    enqueueSystemDownloadManager(item)
                } else {
                    false
                }

                if (handedOff) {
                    updateTask(taskId) {
                        it.copy(
                            status = DownloadStatus.COMPLETED,
                            speedBytesPerSec = 0L,
                            activeConnections = 0,
                            errorMessage = "تم تحويل التحميل لمدير تنزيلات النظام (Downloads/SafeSkip)",
                        )
                    }
                } else {
                    updateTask(taskId) {
                        it.copy(
                            status = DownloadStatus.FAILED,
                            speedBytesPerSec = 0L,
                            activeConnections = 0,
                            errorMessage = msg,
                        )
                    }
                }
                persistTasks()
            } finally {
                runningJobs.remove(taskId)
            }
        }
        runningJobs[taskId] = job
    }

    private fun enqueueSystemDownloadManager(item: DownloadTaskItem): Boolean {
        return runCatching {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return false
            val fileName = File(item.localFilePath).name.ifBlank { "safeskip_video.mp4" }
            val req = DownloadManager.Request(Uri.parse(item.sourceUrl))
                .setTitle(item.title)
                .setDescription("تحميل عبر SafeSkip")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "SafeSkip/$fileName")
            item.headers.forEach { (k, v) ->
                if (v.isNotBlank() && !k.equals("Range", true)) {
                    req.addRequestHeader(k, v)
                }
            }
            dm.enqueue(req)
            true
        }.getOrDefault(false)
    }

    fun pauseTask(taskId: String) {
        runningJobs.remove(taskId)?.cancel()
        updateTask(taskId) {
            if (it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED) {
                it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L, activeConnections = 0)
            } else it
        }
        persistTasks()
    }

    fun deleteTask(taskId: String, deleteFile: Boolean = true) {
        runningJobs.remove(taskId)?.cancel()
        val item = _tasks.value.firstOrNull { it.id == taskId }
        if (deleteFile && item != null && item.localFilePath.isNotBlank()) {
            runCatching { File(item.localFilePath).delete() }
        }
        _tasks.value = _tasks.value.filterNot { it.id == taskId }
        persistTasks()
    }

    suspend fun exportToPublicDownloads(item: DownloadTaskItem): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(item.localFilePath)
            if (!src.exists()) error("الملف غير موجود على الجهاز")
            val mime = if (src.extension.equals("ts", true)) "video/mp2t" else "video/mp4"
            val displayName = src.name

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SafeSkip")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("تعذّر إنشاء الملف في مجلد التنزيلات")
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { input -> input.copyTo(out, 128 * 1024) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Downloads/SafeSkip/$displayName"
            } else {
                @Suppress("DEPRECATION")
                val pubDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "SafeSkip",
                ).apply { mkdirs() }
                val dest = File(pubDir, displayName)
                src.copyTo(dest, overwrite = true)
                dest.absolutePath
            }
        }
    }

    private suspend fun downloadMegaParallel(item: DownloadTaskItem) = coroutineScope {
        val mega = app.safeskip.player.mega.MegaNzResolver.resolve(item.sourceUrl)
            ?: error("تعذّر قراءة بيانات ملف MEGA (تأكد من صلاحية الرابط والمفتاح)")

        val ext = mega.fileName.substringAfterLast('.', "mp4").lowercase().take(5)
        val outFile = File(item.localFilePath.substringBeforeLast('.') + ".$ext")
        outFile.parentFile?.mkdirs()

        val totalBytes = mega.fileSize
        val connections = if (totalBytes >= 2L * 1024L * 1024L) _maxConnections.value else 1

        updateTask(item.id) {
            it.copy(
                title = mega.fileName.substringBeforeLast('.').ifBlank { it.title },
                localFilePath = outFile.absolutePath,
                totalBytes = totalBytes,
                activeConnections = connections,
            )
        }

        val downloadedCounter = AtomicLong(0L)
        val telemetryJob = launch {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(400L)
                val now = System.currentTimeMillis()
                val cur = downloadedCounter.get()
                val dtMs = (now - lastTime).coerceAtLeast(1L)
                val speed = ((cur - lastBytes) * 1000L) / dtMs
                lastBytes = cur
                lastTime = now
                updateTask(item.id) {
                    it.copy(downloadedBytes = cur, speedBytesPerSec = speed.coerceAtLeast(0L))
                }
            }
        }

        try {
            RandomAccessFile(outFile, "rw").use { raf ->
                raf.setLength(totalBytes)
                val channel = raf.channel
                // Align every parallel chunk boundary to 16-byte AES-CTR block boundaries!
                val rawChunk = totalBytes / connections
                val alignedChunk = ((rawChunk / 16L).coerceAtLeast(1L)) * 16L

                val jobs = (0 until connections).map { idx ->
                    val start = idx * alignedChunk
                    val end = if (idx == connections - 1) totalBytes - 1L else ((idx + 1) * alignedChunk - 1L).coerceAtMost(totalBytes - 1L)
                    async(Dispatchers.IO) {
                        if (start > end) return@async
                        var curPos = start
                        var attempts = 0
                        val buf = ByteArray(128 * 1024)
                        while (curPos <= end) {
                            try {
                                val blockIndex = curPos / 16L
                                val alignedCur = blockIndex * 16L
                                var skipRem = (curPos - alignedCur).toInt()
                                val cipher = app.safeskip.player.mega.MegaNzResolver.createCtrCipher(mega.aesKey, mega.nonce, blockIndex)
                                val req = Request.Builder()
                                    .url(mega.cdnUrl)
                                    .header("Range", "bytes=$alignedCur-$end")
                                    .build()
                                httpClient.newCall(req).execute().use { res ->
                                    if (res.code != 206 && res.code != 200) error("MEGA HTTP ${res.code}")
                                    val input = res.body?.byteStream() ?: error("استجابة MEGA فارغة")
                                    while (curPos <= end) {
                                        val read = input.read(buf)
                                        if (read == -1) break
                                        val dec = cipher.update(buf, 0, read) ?: continue
                                        val off = if (skipRem > 0) {
                                            val d = minOf(skipRem, dec.size)
                                            skipRem -= d
                                            d
                                        } else 0
                                        val avail = dec.size - off
                                        if (avail > 0) {
                                            val toWrite = minOf(avail.toLong(), end - curPos + 1L).toInt()
                                            val bb = ByteBuffer.wrap(dec, off, toWrite)
                                            var writeOff = curPos
                                            while (bb.hasRemaining()) {
                                                writeOff += channel.write(bb, writeOff)
                                            }
                                            curPos += toWrite
                                            downloadedCounter.addAndGet(toWrite.toLong())
                                        }
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                attempts++
                                if (attempts >= 3) throw e
                                delay(600L * attempts)
                            }
                        }
                    }
                }
                jobs.awaitAll()
            }
        } finally {
            telemetryJob.cancel()
        }

        val finalSize = outFile.length()
        updateTask(item.id) {
            it.copy(
                status = DownloadStatus.COMPLETED,
                localFilePath = outFile.absolutePath,
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                speedBytesPerSec = 0L,
                activeConnections = 0,
            )
        }
        persistTasks()
    }

    private suspend fun downloadDirectSmart(item: DownloadTaskItem) = coroutineScope {
        val outFile = File(item.localFilePath)
        outFile.parentFile?.mkdirs()

        val downloadedCounter = AtomicLong(0L)
        val telemetryJob = launch {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(400L)
                val now = System.currentTimeMillis()
                val cur = downloadedCounter.get()
                val dtMs = (now - lastTime).coerceAtLeast(1L)
                val speed = ((cur - lastBytes) * 1000L) / dtMs
                lastBytes = cur
                lastTime = now
                updateTask(item.id) {
                    it.copy(
                        downloadedBytes = cur,
                        speedBytesPerSec = speed.coerceAtLeast(0L),
                    )
                }
            }
        }

        try {
            val probeReq = buildRequest(item.sourceUrl, item.headers)
                .header("Range", "bytes=0-65535")
                .build()

            var handledDirectly = false
            var totalBytes = -1L
            var firstChunkBytes: ByteArray? = null
            var detectedAsHls = false

            httpClient.newCall(probeReq).execute().use { res ->
                val ct = res.header("Content-Type").orEmpty().lowercase()
                if (ct.contains("mpegurl")) {
                    detectedAsHls = true
                } else if (res.code == 206) {
                    val contentRange = res.header("Content-Range").orEmpty()
                    totalBytes = contentRange.substringAfter("/", "").toLongOrNull() ?: -1L
                    val bytes = res.body?.bytes()
                    if (bytes != null && looksLikeM3u8(bytes)) {
                        detectedAsHls = true
                    } else {
                        firstChunkBytes = bytes
                    }
                } else if (res.code == 200) {
                    val len = res.header("Content-Length")?.toLongOrNull() ?: -1L
                    if (len in 1L..256_000L) {
                        val bytes = res.body?.bytes()
                        if (bytes != null && looksLikeM3u8(bytes)) {
                            detectedAsHls = true
                        } else if (bytes != null && bytes.isNotEmpty()) {
                            outFile.writeBytes(bytes)
                            downloadedCounter.set(bytes.size.toLong())
                            handledDirectly = true
                        }
                    } else {
                        updateTask(item.id) { it.copy(totalBytes = len.coerceAtLeast(0L), activeConnections = 1) }
                        val bodyStream = res.body?.byteStream() ?: error("استجابة فارغة من الخادم")
                        streamToFile(bodyStream, outFile, downloadedCounter)
                        handledDirectly = true
                    }
                }
            }

            if (detectedAsHls) {
                telemetryJob.cancel()
                downloadHlsParallel(item)
                return@coroutineScope
            }

            if (!handledDirectly) {
                val firstData = firstChunkBytes
                val canParallel = totalBytes >= 2L * 1024L * 1024L && firstData != null && firstData.isNotEmpty()

                if (canParallel) {
                    val connections = _maxConnections.value
                    updateTask(item.id) {
                        it.copy(totalBytes = totalBytes, activeConnections = connections)
                    }
                    try {
                        RandomAccessFile(outFile, "rw").use { raf ->
                            raf.setLength(totalBytes)
                            val channel = raf.channel
                            channel.write(ByteBuffer.wrap(firstData!!), 0L)
                            downloadedCounter.addAndGet(firstData.size.toLong())

                            val remainingStart = firstData.size.toLong()
                            val remainingTotal = totalBytes - remainingStart
                            val chunkSize = remainingTotal / connections

                            val jobs = (0 until connections).map { index ->
                                val start = remainingStart + index * chunkSize
                                val end = if (index == connections - 1) totalBytes - 1L else (start + chunkSize - 1L)
                                async(Dispatchers.IO) {
                                    downloadChunkWithRetry(
                                        url = item.sourceUrl,
                                        headers = item.headers,
                                        startByte = start,
                                        endByte = end,
                                        channel = channel,
                                        counter = downloadedCounter,
                                    )
                                }
                            }
                            jobs.awaitAll()
                        }
                        handledDirectly = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        downloadedCounter.set(0L)
                        runCatching { outFile.delete() }
                    }
                }

                if (!handledDirectly) {
                    updateTask(item.id) { it.copy(activeConnections = 1) }
                    val plainReq = buildRequest(item.sourceUrl, item.headers).build()
                    httpClient.newCall(plainReq).execute().use { res ->
                        if (!res.isSuccessful) error("الخادم رفض التحميل (HTTP ${res.code})")
                        val len = res.header("Content-Length")?.toLongOrNull() ?: totalBytes
                        if (len > 0L) updateTask(item.id) { it.copy(totalBytes = len) }
                        val input = res.body?.byteStream() ?: error("استجابة فارغة من الخادم")
                        streamToFile(input, outFile, downloadedCounter)
                    }
                }
            }
        } finally {
            telemetryJob.cancel()
        }

        val finalSize = outFile.length()
        if (finalSize <= 0L) error("الملف المحمّل فارغ")
        updateTask(item.id) {
            it.copy(
                status = DownloadStatus.COMPLETED,
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                speedBytesPerSec = 0L,
                activeConnections = 0,
            )
        }
        persistTasks()
    }

    private fun looksLikeM3u8(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 64), Charsets.UTF_8).trimStart()
        return head.startsWith("#EXTM3U")
    }

    private suspend fun streamToFile(input: InputStream, outFile: File, counter: AtomicLong) = coroutineScope {
        val buf = ByteArray(128 * 1024)
        FileOutputStream(outFile).use { fos ->
            input.use { stream ->
                while (isActive) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    fos.write(buf, 0, read)
                    counter.addAndGet(read.toLong())
                }
            }
        }
    }

    private suspend fun downloadChunkWithRetry(
        url: String,
        headers: Map<String, String>,
        startByte: Long,
        endByte: Long,
        channel: java.nio.channels.FileChannel,
        counter: AtomicLong,
    ) {
        var currentPos = startByte
        var attempts = 0
        val buf = ByteArray(128 * 1024)

        while (currentPos <= endByte) {
            try {
                val req = buildRequest(url, headers)
                    .header("Range", "bytes=$currentPos-$endByte")
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    if (res.code != 206) error("HTTP ${res.code}")
                    val input = res.body?.byteStream() ?: error("محتوى فارغ")
                    while (currentPos <= endByte) {
                        val remaining = (endByte - currentPos + 1L).coerceAtMost(buf.size.toLong()).toInt()
                        val read = input.read(buf, 0, remaining)
                        if (read == -1) break
                        val bb = ByteBuffer.wrap(buf, 0, read)
                        var writeOffset = currentPos
                        while (bb.hasRemaining()) {
                            writeOffset += channel.write(bb, writeOffset)
                        }
                        currentPos += read
                        counter.addAndGet(read.toLong())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                attempts++
                if (attempts >= 2) throw e
                delay(500L * attempts)
            }
        }
    }

    private suspend fun downloadHlsParallel(item: DownloadTaskItem) = coroutineScope {
        val (mediaPlaylistUrl, playlistText) = resolveHlsMediaPlaylist(item.sourceUrl, item.headers)
        val baseUrl = URL(mediaPlaylistUrl)

        // Check for fMP4 initialization segment (#EXT-X-MAP:URI="init.mp4")
        val mapLine = playlistText.lines().firstOrNull { it.trim().startsWith("#EXT-X-MAP") }
        val initMapUri = mapLine?.let { Regex("""URI="([^"]+)"""").find(it)?.groupValues?.getOrNull(1) }
        val isFmp4 = !initMapUri.isNullOrBlank()

        val outFile = if (isFmp4 && item.localFilePath.endsWith(".ts", true)) {
            File(item.localFilePath.dropLast(3) + ".mp4")
        } else {
            File(item.localFilePath)
        }
        outFile.parentFile?.mkdirs()

        // Optional AES-128 decryption key
        var aesKeyBytes: ByteArray? = null
        var explicitIv: ByteArray? = null
        val keyLine = playlistText.lines().firstOrNull { it.trim().startsWith("#EXT-X-KEY") && it.contains("AES-128", true) }
        if (keyLine != null) {
            val keyUri = Regex("""URI="([^"]+)"""").find(keyLine)?.groupValues?.getOrNull(1)
            if (!keyUri.isNullOrBlank()) {
                aesKeyBytes = fetchBytes(URL(baseUrl, keyUri).toString(), item.headers)
            }
            val ivHex = Regex("""IV=0x([0-9a-fA-F]+)""").find(keyLine)?.groupValues?.getOrNull(1)
            if (!ivHex.isNullOrBlank()) {
                explicitIv = hexTo16Bytes(ivHex)
            }
        }

        val mediaSeq = Regex("""#EXT-X-MEDIA-SEQUENCE:(\d+)""")
            .find(playlistText)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L

        val segments = playlistText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line -> URL(baseUrl, line).toString() }

        if (segments.isEmpty()) error("لم يتم العثور على مقاطع فيديو داخل بث HLS")

        val parallelism = _maxConnections.value
        val tempDir = File(downloadsDir, "tmp_${item.id}").apply { mkdirs() }
        val downloadedBytes = AtomicLong(0L)
        val completedSegs = AtomicLong(0L)

        updateTask(item.id) {
            it.copy(
                localFilePath = outFile.absolutePath,
                totalSegments = segments.size,
                completedSegments = 0,
                activeConnections = parallelism,
            )
        }

        val telemetryJob = launch {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(400L)
                val now = System.currentTimeMillis()
                val cur = downloadedBytes.get()
                val dtMs = (now - lastTime).coerceAtLeast(1L)
                val speed = ((cur - lastBytes) * 1000L) / dtMs
                lastBytes = cur
                lastTime = now
                updateTask(item.id) {
                    it.copy(
                        downloadedBytes = cur,
                        completedSegments = completedSegs.get().toInt(),
                        speedBytesPerSec = speed.coerceAtLeast(0L),
                    )
                }
            }
        }

        try {
            val initBytes = if (isFmp4 && initMapUri != null) {
                fetchBytes(URL(baseUrl, initMapUri).toString(), item.headers).also {
                    downloadedBytes.addAndGet(it.size.toLong())
                }
            } else {
                null
            }

            val semaphore = Semaphore(parallelism)
            val segJobs = segments.mapIndexed { idx, segUrl ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val segFile = File(tempDir, String.format("%06d.seg", idx))
                        var attempts = 0
                        while (true) {
                            try {
                                val rawBytes = fetchBytes(segUrl, item.headers)
                                val decrypted = if (aesKeyBytes != null) {
                                    val iv = explicitIv ?: sequenceToIv(mediaSeq + idx)
                                    decryptAes128(rawBytes, aesKeyBytes, iv)
                                } else {
                                    rawBytes
                                }
                                // Strip fake PNG/JPG/GIF obfuscation header before MPEG-TS 0x47 sync byte
                                val cleanBytes = if (!isFmp4) stripDisguisedTsHeader(decrypted) else decrypted
                                segFile.writeBytes(cleanBytes)
                                downloadedBytes.addAndGet(cleanBytes.size.toLong())
                                break
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                attempts++
                                if (attempts >= 3) throw e
                                delay(600L * attempts)
                            }
                        }
                        completedSegs.incrementAndGet()
                    }
                }
            }
            segJobs.awaitAll()

            FileOutputStream(outFile).use { fos ->
                if (initBytes != null) fos.write(initBytes)
                val buf = ByteArray(128 * 1024)
                for (idx in segments.indices) {
                    val segFile = File(tempDir, String.format("%06d.seg", idx))
                    if (segFile.exists()) {
                        segFile.inputStream().use { input ->
                            while (true) {
                                val r = input.read(buf)
                                if (r == -1) break
                                fos.write(buf, 0, r)
                            }
                        }
                    }
                }
            }
        } finally {
            telemetryJob.cancel()
            runCatching { tempDir.deleteRecursively() }
        }

        val finalSize = outFile.length()
        updateTask(item.id) {
            it.copy(
                status = DownloadStatus.COMPLETED,
                localFilePath = outFile.absolutePath,
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                completedSegments = segments.size,
                totalSegments = segments.size,
                speedBytesPerSec = 0L,
                activeConnections = 0,
            )
        }
        persistTasks()
    }

    /**
     * Streaming hosts frequently disguise .ts HLS segments by prepending a fake PNG/JPG/GIF
     * header before the MPEG-TS 0x47 sync byte (188-byte packet stride). Strip it cleanly!
     */
    internal fun stripDisguisedTsHeader(bytes: ByteArray): ByteArray {
        if (bytes.size < 376 || bytes[0] == 0x47.toByte()) return bytes
        val limit = minOf(bytes.size - 189, 512)
        for (i in 1..limit) {
            if (bytes[i] == 0x47.toByte() && bytes[i + 188] == 0x47.toByte()) {
                return bytes.copyOfRange(i, bytes.size)
            }
        }
        return bytes
    }

    private fun decryptAes128(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        return runCatching {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            cipher.doFinal(data)
        }.getOrDefault(data)
    }

    private fun sequenceToIv(seq: Long): ByteArray {
        val iv = ByteArray(16)
        for (i in 0 until 8) {
            iv[15 - i] = ((seq ushr (i * 8)) and 0xFF).toByte()
        }
        return iv
    }

    private fun hexTo16Bytes(hex: String): ByteArray {
        val clean = hex.padStart(32, '0').takeLast(32)
        return ByteArray(16) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun resolveHlsMediaPlaylist(url: String, headers: Map<String, String>): Pair<String, String> {
        val text = fetchText(url, headers)
        if (!text.contains("#EXT-X-STREAM-INF")) return url to text

        val base = URL(url)
        val lines = text.lines()
        var bestBandwidth = -1L
        var bestUrl: String? = null
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val nextLine = lines.getOrNull(i + 1)?.trim()
                if (!nextLine.isNullOrBlank() && !nextLine.startsWith("#") && bw >= bestBandwidth) {
                    bestBandwidth = bw
                    bestUrl = URL(base, nextLine).toString()
                }
            }
        }
        val chosen = bestUrl ?: return url to text
        return chosen to fetchText(chosen, headers)
    }

    private fun fetchText(url: String, headers: Map<String, String>): String {
        val req = buildRequest(url, headers).build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("تعذّر تحميل قائمة البث (HTTP ${res.code})")
            return res.body?.string().orEmpty()
        }
    }

    private fun fetchBytes(url: String, headers: Map<String, String>): ByteArray {
        val req = buildRequest(url, headers).build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) error("HTTP ${res.code}")
            return res.body?.bytes() ?: ByteArray(0)
        }
    }

    private fun buildRequest(url: String, headers: Map<String, String>): Request.Builder {
        val builder = Request.Builder().url(url).header("Accept", "*/*")
        headers.forEach { (k, v) ->
            if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                builder.header(k, v)
            }
        }
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
        }
        return builder
    }

    private fun updateTask(taskId: String, transform: (DownloadTaskItem) -> DownloadTaskItem) {
        _tasks.value = _tasks.value.map { if (it.id == taskId) transform(it) else it }
    }

    private fun persistTasks() {
        val arr = JSONArray()
        _tasks.value.forEach { t ->
            val headersObj = JSONObject()
            t.headers.forEach { (k, v) -> headersObj.put(k, v) }
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("sourceUrl", t.sourceUrl)
                    put("sourceType", t.sourceType.wireName)
                    put("qualityLabel", t.qualityLabel)
                    put("headers", headersObj)
                    put("localFilePath", t.localFilePath)
                    put("status", if (t.status == DownloadStatus.DOWNLOADING) DownloadStatus.PAUSED.name else t.status.name)
                    put("downloadedBytes", t.downloadedBytes)
                    put("totalBytes", t.totalBytes)
                    put("completedSegments", t.completedSegments)
                    put("totalSegments", t.totalSegments)
                    put("createdAtMs", t.createdAtMs)
                }
            )
        }
        runCatching { metaFile.writeText(arr.toString(2), Charsets.UTF_8) }
    }

    private fun loadPersistedTasks(): List<DownloadTaskItem> {
        if (!metaFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(metaFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val hObj = o.optJSONObject("headers")
                    val headers = buildMap {
                        if (hObj != null) {
                            val keys = hObj.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                put(k, hObj.optString(k))
                            }
                        }
                    }
                    val status = runCatching { DownloadStatus.valueOf(o.optString("status")) }
                        .getOrDefault(DownloadStatus.PAUSED)
                    val path = o.optString("localFilePath")
                    if (status == DownloadStatus.COMPLETED && !File(path).exists()) continue
                    add(
                        DownloadTaskItem(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            sourceUrl = o.optString("sourceUrl"),
                            sourceType = SourceType.fromWire(o.optString("sourceType")),
                            qualityLabel = o.optString("qualityLabel"),
                            headers = headers,
                            localFilePath = path,
                            status = status,
                            downloadedBytes = o.optLong("downloadedBytes", 0L),
                            totalBytes = o.optLong("totalBytes", 0L),
                            completedSegments = o.optInt("completedSegments", 0),
                            totalSegments = o.optInt("totalSegments", 0),
                            createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
