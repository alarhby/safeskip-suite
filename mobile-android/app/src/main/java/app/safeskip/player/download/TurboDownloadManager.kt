package app.safeskip.player.download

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
import java.io.RandomAccessFile
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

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
 * High-speed Multi-Connection Accelerated Download Engine (IDM / 1DM style):
 * - Direct MP4/WebM/MKV: Splits into N parallel HTTP Byte-Range connections (default 8, up to 12)
 *   writing directly via FileChannel with 128 KB buffers to saturate full Wi-Fi / 5G bandwidth.
 * - HLS (.m3u8): Parses playlist (auto-picking highest resolution variant) and downloads N segments
 *   concurrently in parallel, assembling into a clean local playable video file.
 * - Preserves captured Referer / Cookie / User-Agent headers for protected streaming hosts.
 */
class TurboDownloadManager(private val context: Context) {

    private val downloadsDir: File = File(
        context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
        "SafeSkipDownloads",
    ).apply { mkdirs() }

    private val metaFile = File(context.filesDir, "safeskip_downloads_v1.json")

    // High-concurrency OkHttpClient tuned to saturate full network bandwidth
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            }
        )
        .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningJobs = ConcurrentHashMap<String, Job>()

    private val _maxConnections = MutableStateFlow(8)
    val maxConnections: StateFlow<Int> = _maxConnections.asStateFlow()

    private val _tasks = MutableStateFlow<List<DownloadTaskItem>>(emptyList())
    val tasks: StateFlow<List<DownloadTaskItem>> = _tasks.asStateFlow()

    init {
        _tasks.value = loadPersistedTasks()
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
                val isHls = item.sourceType == SourceType.HLS || item.sourceUrl.contains(".m3u8", true)
                if (isHls) {
                    downloadHlsParallel(item)
                } else {
                    downloadDirectParallel(item)
                }
            } catch (_: CancellationException) {
                // Handled by pauseTask / deleteTask
            } catch (e: Exception) {
                updateTask(taskId) {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        speedBytesPerSec = 0L,
                        activeConnections = 0,
                        errorMessage = e.localizedMessage ?: "فشل التحميل",
                    )
                }
                persistTasks()
            } finally {
                runningJobs.remove(taskId)
            }
        }
        runningJobs[taskId] = job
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

    /**
     * Exports a completed downloaded video to Android's public Downloads/SafeSkip folder via MediaStore
     * so it appears in the user's phone Gallery & Files app.
     */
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

    private suspend fun downloadDirectParallel(item: DownloadTaskItem) = coroutineScope {
        val outFile = File(item.localFilePath)
        outFile.parentFile?.mkdirs()

        // 1. Probe file size & Byte-Range support
        val probeReq = buildRequest(item.sourceUrl, item.headers)
            .header("Range", "bytes=0-0")
            .build()

        var totalBytes = -1L
        var supportsRange = false

        httpClient.newCall(probeReq).execute().use { res ->
            if (!res.isSuccessful && res.code != 206) {
                error("الخادم رفض الطلب (HTTP ${res.code})")
            }
            val contentRange = res.header("Content-Range")
            if (res.code == 206 && !contentRange.isNullOrBlank()) {
                totalBytes = contentRange.substringAfter("/", "").toLongOrNull() ?: -1L
                supportsRange = totalBytes > 0L
            } else {
                totalBytes = res.header("Content-Length")?.toLongOrNull() ?: -1L
                supportsRange = res.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true && totalBytes > 0L
            }
        }

        val connections = if (supportsRange && totalBytes >= 2L * 1024L * 1024L) {
            _maxConnections.value
        } else {
            1
        }

        updateTask(item.id) {
            it.copy(totalBytes = totalBytes.coerceAtLeast(0L), activeConnections = connections)
        }

        val downloadedCounter = AtomicLong(0L)
        val telemetryJob = launch {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                kotlinx.coroutines.delay(450L)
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
            if (connections > 1) {
                // Pre-allocate file and download N chunks simultaneously via FileChannel.write(buf, offset)
                RandomAccessFile(outFile, "rw").use { raf ->
                    raf.setLength(totalBytes)
                    val channel = raf.channel
                    val chunkSize = totalBytes / connections

                    val jobs = (0 until connections).map { index ->
                        val start = index * chunkSize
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
            } else {
                // High-buffer 128 KB single stream fallback
                val req = buildRequest(item.sourceUrl, item.headers).build()
                httpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("فشل التحميل (HTTP ${res.code})")
                    val body = res.body ?: error("استجابة فارغة من الخادم")
                    val buf = ByteArray(128 * 1024)
                    FileOutputStream(outFile).use { fos ->
                        body.byteStream().use { input ->
                            while (isActive) {
                                val read = input.read(buf)
                                if (read == -1) break
                                fos.write(buf, 0, read)
                                downloadedCounter.addAndGet(read.toLong())
                            }
                        }
                    }
                }
            }
        } finally {
            telemetryJob.cancel()
        }

        val finalSize = outFile.length()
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
                    if (res.code != 206 && res.code != 200) {
                        error("خطأ في الجزء (HTTP ${res.code})")
                    }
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
                if (attempts >= 3) throw e
                kotlinx.coroutines.delay(600L * attempts)
            }
        }
    }

    private suspend fun downloadHlsParallel(item: DownloadTaskItem) = coroutineScope {
        val outFile = File(item.localFilePath)
        outFile.parentFile?.mkdirs()

        // 1. Fetch playlist (resolve master -> highest resolution media playlist if needed)
        val (mediaPlaylistUrl, playlistText) = resolveHlsMediaPlaylist(item.sourceUrl, item.headers)
        val baseUrl = URL(mediaPlaylistUrl)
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
                totalSegments = segments.size,
                completedSegments = 0,
                activeConnections = parallelism,
            )
        }

        val telemetryJob = launch {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                kotlinx.coroutines.delay(450L)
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
            val semaphore = Semaphore(parallelism)
            val segJobs = segments.mapIndexed { idx, segUrl ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val segFile = File(tempDir, String.format("%06d.ts", idx))
                        var attempts = 0
                        while (true) {
                            try {
                                val req = buildRequest(segUrl, item.headers).build()
                                httpClient.newCall(req).execute().use { res ->
                                    if (!res.isSuccessful) error("HTTP ${res.code}")
                                    val bytes = res.body?.bytes() ?: ByteArray(0)
                                    segFile.writeBytes(bytes)
                                    downloadedBytes.addAndGet(bytes.size.toLong())
                                }
                                break
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                attempts++
                                if (attempts >= 3) throw e
                                kotlinx.coroutines.delay(500L)
                            }
                        }
                        completedSegs.incrementAndGet()
                    }
                }
            }
            segJobs.awaitAll()

            // Merge segments in exact order into a single local playable video file
            FileOutputStream(outFile).use { fos ->
                val buf = ByteArray(128 * 1024)
                for (idx in segments.indices) {
                    val segFile = File(tempDir, String.format("%06d.ts", idx))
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

    private fun resolveHlsMediaPlaylist(url: String, headers: Map<String, String>): Pair<String, String> {
        val text = fetchText(url, headers)
        if (!text.contains("#EXT-X-STREAM-INF")) return url to text

        // Master playlist -> pick highest bandwidth / resolution variant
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

    private fun buildRequest(url: String, headers: Map<String, String>): Request.Builder {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) ->
            if (v.isNotBlank()) builder.header(k, v)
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
                    // Drop completed entries whose file was manually deleted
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
