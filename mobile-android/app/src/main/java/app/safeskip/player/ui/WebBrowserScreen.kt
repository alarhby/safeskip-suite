package app.safeskip.player.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.mediarouter.app.MediaRouteButton
import app.safeskip.player.cast.CastPlaybackState
import app.safeskip.player.cast.SafeSkipCastController
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import app.safeskip.player.model.UserPlaylist
import app.safeskip.player.model.formatTimecodeMs
import com.google.android.gms.cast.framework.CastButtonFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DetectedWebVideo(
    val url: String,
    val sourceType: SourceType,
    val host: String,
    val pageTitle: String,
    val pageUrl: String,
    val headers: Map<String, String>,
    val qualityLabel: String = "",
    val fileSizeBytes: Long? = null,
    val detectedAtMs: Long = System.currentTimeMillis(),
)

private fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return ""
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        "${bytes / 1024L} KB"
    }
}

private object MediaSnifferRules {
    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val adDomainKeywords = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com",
        "adsterra.com", "juicyads.com", "mgid.com", "taboola.com",
        "outbrain.com", "hilltopads.net", "onclickalgo.com", "acscdn.com",
        "adnxs.com", "rubiconproject.com", "criteo.com", "syndication.realsrv",
        "bet365", "1xbet", "highperformanceformat", "profitablegate",
    )

    private val ignoredExtensions = listOf(
        ".ts", ".m4s", ".vtt", ".srt", ".ass", ".jpg", ".jpeg", ".png", ".gif", ".webp",
        ".svg", ".ico", ".css", ".js", ".woff", ".woff2", ".ttf", ".json", ".xml", ".html", ".php",
    )

    fun isBlockedAdHost(url: String): Boolean {
        val lower = url.lowercase()
        return adDomainKeywords.any { lower.contains(it) }
    }

    fun inferQualityFromUrl(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("2160") || lower.contains("4k") -> "4K"
            lower.contains("1080") || lower.contains("fhd") -> "1080p FHD"
            lower.contains("720") || lower.contains("_hd") || lower.contains("/hd/") -> "720p HD"
            lower.contains("480") || lower.contains("_sd") -> "480p SD"
            lower.contains("360") -> "360p"
            lower.contains("240") -> "240p"
            else -> ""
        }
    }

    fun detectVideoTypeByUrl(url: String): SourceType? {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (isBlockedAdHost(lower)) return null

        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (ignoredExtensions.any { pathOnly.endsWith(it) }) return null

        if (pathOnly.endsWith(".m3u8") ||
            lower.contains(".m3u8?") ||
            lower.contains("master.txt") ||
            lower.contains("index.m3u8") ||
            lower.contains("playlist.m3u8") ||
            lower.contains("type=m3u8") ||
            lower.contains("mpegurl")
        ) {
            return SourceType.HLS
        }

        if (pathOnly.endsWith(".mp4") ||
            pathOnly.endsWith(".webm") ||
            pathOnly.endsWith(".mkv") ||
            pathOnly.endsWith(".mov") ||
            lower.contains(".mp4?") ||
            lower.contains("mime=video") ||
            lower.contains("videoplayback")
        ) {
            return SourceType.MP4
        }

        if (pathOnly.endsWith(".mpd") || lower.contains(".mpd?")) {
            return SourceType.HLS
        }

        return null
    }

    /**
     * Heuristic for extension-less video streams (e.g. DoodStream, Mp4upload, StreamWish,
     * Google Drive, custom PHP/CDN video endpoints) that send Range headers or video Accept headers.
     */
    fun shouldProbeAsPotentialVideo(url: String, headers: Map<String, String>): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (isBlockedAdHost(lower)) return false
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (ignoredExtensions.any { pathOnly.endsWith(it) }) return false

        val hasRange = headers.keys.any { it.equals("Range", ignoreCase = true) }
        val accept = headers.entries.firstOrNull { it.key.equals("Accept", ignoreCase = true) }?.value.orEmpty().lowercase()
        if (hasRange || accept.contains("video/")) return true

        return lower.contains("/hls/") ||
            lower.contains("/stream/") ||
            lower.contains("/get_video") ||
            lower.contains("master.m3u8") ||
            lower.contains("googlevideo.com")
    }

    data class ProbeResult(
        val confirmedType: SourceType?,
        val fileSizeBytes: Long?,
        val qualityLabel: String,
    )

    fun probeMetadata(url: String, headers: Map<String, String>, knownType: SourceType?): ProbeResult {
        return runCatching {
            val reqBuilder = Request.Builder().url(url).get()
            headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
            if (knownType != SourceType.HLS && !url.contains(".m3u8", true)) {
                reqBuilder.header("Range", "bytes=0-1023")
            }

            probeClient.newCall(reqBuilder.build()).execute().use { res ->
                if (!res.isSuccessful && res.code != 206) {
                    return ProbeResult(knownType, null, inferQualityFromUrl(url))
                }
                val ct = res.header("Content-Type").orEmpty().lowercase()
                val detectedType: SourceType? = when {
                    ct.contains("mpegurl") || ct.contains("dash+xml") || url.contains(".m3u8", true) -> SourceType.HLS
                    ct.startsWith("video/") -> SourceType.MP4
                    knownType != null -> knownType
                    else -> null
                }

                // Extract total file size from Content-Range ("bytes 0-1023/254800123") or Content-Length
                val contentRange = res.header("Content-Range")
                val totalFromRange = contentRange?.substringAfter("/", "")?.toLongOrNull()
                val totalSize = totalFromRange ?: res.header("Content-Length")?.toLongOrNull()?.takeIf { it > 4096L }

                var quality = inferQualityFromUrl(url)
                if (detectedType == SourceType.HLS) {
                    val bodySnippet = runCatching { res.body?.string()?.take(8192).orEmpty() }.getOrDefault("")
                    val heights = Regex("""RESOLUTION=\d+x(\d+)""")
                        .findAll(bodySnippet)
                        .mapNotNull { it.groupValues[1].toIntOrNull() }
                        .toList()
                    if (heights.isNotEmpty()) {
                        val maxH = heights.max()
                        quality = if (heights.distinct().size > 1) "${maxH}p (متعدد)" else "${maxH}p"
                    } else if (quality.isBlank()) {
                        quality = "HLS متكيف"
                    }
                }
                ProbeResult(detectedType, totalSize, quality)
            }
        }.getOrElse {
            ProbeResult(knownType, null, inferQualityFromUrl(url))
        }
    }

    const val JS_SNIFFER_SCRIPT = """
        (function() {
          if (window.__safeskipHookedV2) return;
          window.__safeskipHookedV2 = true;
          function report(u) {
            if (!u || typeof u !== 'string') return;
            if (u.startsWith('http://') || u.startsWith('https://')) {
              try { SafeSkipSniffer.onMediaUrl(u, document.title || ''); } catch (e) {}
            }
          }
          function scanDom() {
            document.querySelectorAll('video, source').forEach(function(el) {
              if (el.currentSrc) report(el.currentSrc);
              if (el.src) report(el.src);
            });
          }
          scanDom();
          setInterval(scanDom, 2000);
          var origPlay = HTMLMediaElement.prototype.play;
          HTMLMediaElement.prototype.play = function() {
            if (this.currentSrc) report(this.currentSrc);
            if (this.src) report(this.src);
            return origPlay.apply(this, arguments);
          };
          var origOpen = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(method, url) {
            report(url);
            return origOpen.apply(this, arguments);
          };
          if (window.fetch) {
            var origFetch = window.fetch;
            window.fetch = function(input) {
              try {
                var u = (typeof input === 'string') ? input : (input && input.url);
                report(u);
              } catch (e) {}
              return origFetch.apply(this, arguments);
            };
          }
        })();
    """
}

private class JsSnifferBridge(
    private val onUrl: (String, String) -> Unit,
) {
    @JavascriptInterface
    fun onMediaUrl(url: String, pageTitle: String) {
        onUrl(url, pageTitle)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebBrowserScreen(
    playlists: List<UserPlaylist>,
    castController: SafeSkipCastController,
    castState: CastPlaybackState,
    onPlayExtracted: (SafeSkipProfile) -> Unit,
    onOpenInXmlStudio: (SafeSkipProfile) -> Unit,
    onAddToPlaylist: (playlistId: String, item: SafeSkipProfile) -> Unit,
    onCreatePlaylist: (name: String) -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val probeScope = remember { CoroutineScope(Dispatchers.IO) }
    val probedUrls = remember { ConcurrentHashMap.newKeySet<String>() }
    val browserPrefs = remember { context.getSharedPreferences("safeskip_browser_prefs", Context.MODE_PRIVATE) }
    val initialUrl = remember {
        browserPrefs.getString("last_url", null)?.takeIf { it.startsWith("http") } ?: "https://animee4up.com"
    }

    var addressInput by remember { mutableStateOf(initialUrl) }
    var currentPageUrl by remember { mutableStateOf(initialUrl) }
    var currentPageTitle by remember { mutableStateOf("") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var adBlockerEnabled by remember { mutableStateOf(true) }
    var blockedPopupsCount by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var castButtonRef by remember { mutableStateOf<MediaRouteButton?>(null) }

    val detectedVideos = remember { mutableStateListOf<DetectedWebVideo>() }
    var showDetectedSheet by remember { mutableStateOf(false) }
    var pendingSaveProfile by remember { mutableStateOf<SafeSkipProfile?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun persistLastUrl(url: String) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            browserPrefs.edit().putString("last_url", url).apply()
        }
    }

    fun clearDetectedForNewPage() {
        detectedVideos.clear()
        probedUrls.clear()
    }

    BackHandler(enabled = webViewRef?.canGoBack() == true) {
        clearDetectedForNewPage()
        webViewRef?.goBack()
    }

    fun buildHeaders(rawUrl: String, requestHeaders: Map<String, String>): Map<String, String> {
        val cookie = runCatching { CookieManager.getInstance().getCookie(rawUrl) }.getOrNull()
        return buildMap {
            requestHeaders.forEach { (k, v) ->
                if (k.equals("Referer", true) ||
                    k.equals("Origin", true) ||
                    k.equals("User-Agent", true) ||
                    k.equals("Authorization", true)
                ) {
                    put(k, v)
                }
            }
            if (!containsKey("Referer") && currentPageUrl.startsWith("http")) {
                put("Referer", currentPageUrl)
            }
            if (!cookie.isNullOrBlank()) {
                put("Cookie", cookie)
            }
        }
    }

    fun addOrUpdateDetected(
        rawUrl: String,
        type: SourceType,
        headers: Map<String, String>,
        fallbackTitle: String,
        quality: String,
        sizeBytes: Long?,
    ) {
        mainHandler.post {
            val existingIdx = detectedVideos.indexOfFirst { it.url == rawUrl }
            val host = runCatching { Uri.parse(rawUrl).host.orEmpty() }.getOrDefault("")
            if (existingIdx >= 0) {
                val cur = detectedVideos[existingIdx]
                detectedVideos[existingIdx] = cur.copy(
                    qualityLabel = quality.ifBlank { cur.qualityLabel },
                    fileSizeBytes = sizeBytes ?: cur.fileSizeBytes,
                )
            } else {
                detectedVideos.add(
                    0,
                    DetectedWebVideo(
                        url = rawUrl,
                        sourceType = type,
                        host = host,
                        pageTitle = fallbackTitle.ifBlank { currentPageTitle }.ifBlank { host },
                        pageUrl = currentPageUrl,
                        headers = headers,
                        qualityLabel = quality,
                        fileSizeBytes = sizeBytes,
                    ),
                )
            }
        }
    }

    fun inspectCandidateUrl(
        rawUrl: String,
        requestHeaders: Map<String, String>,
        fallbackTitle: String = "",
    ) {
        val directType = MediaSnifferRules.detectVideoTypeByUrl(rawUrl)
        val shouldProbe = directType != null || MediaSnifferRules.shouldProbeAsPotentialVideo(rawUrl, requestHeaders)
        if (!shouldProbe) return
        if (!probedUrls.add(rawUrl)) return

        val headers = buildHeaders(rawUrl, requestHeaders)
        if (directType != null) {
            // Immediately show in floating badge, then enrich quality & file size in background!
            addOrUpdateDetected(
                rawUrl = rawUrl,
                type = directType,
                headers = headers,
                fallbackTitle = fallbackTitle,
                quality = MediaSnifferRules.inferQualityFromUrl(rawUrl),
                sizeBytes = null,
            )
        }

        probeScope.launch {
            val probe = MediaSnifferRules.probeMetadata(rawUrl, headers, directType)
            val confirmed = probe.confirmedType ?: return@launch
            addOrUpdateDetected(
                rawUrl = rawUrl,
                type = confirmed,
                headers = headers,
                fallbackTitle = fallbackTitle,
                quality = probe.qualityLabel,
                sizeBytes = probe.fileSizeBytes,
            )
        }
    }

    fun navigateTo(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) return
        val target = when {
            clean.startsWith("http://") || clean.startsWith("https://") -> clean
            clean.contains(".") && !clean.contains(" ") -> "https://$clean"
            else -> "https://www.google.com/search?q=${Uri.encode(clean)}"
        }
        clearDetectedForNewPage()
        addressInput = target
        webViewRef?.loadUrl(target)
        focusManager.clearFocus()
    }

    fun toProfile(vid: DetectedWebVideo, customTitle: String = vid.pageTitle): SafeSkipProfile {
        val metaSummary = listOfNotNull(
            vid.qualityLabel.takeIf { it.isNotBlank() },
            formatFileSize(vid.fileSizeBytes).takeIf { it.isNotBlank() },
            vid.host.takeIf { it.isNotBlank() },
        ).joinToString(" • ")
        return SafeSkipProfile(
            id = "web_${System.currentTimeMillis()}",
            title = customTitle.ifBlank { vid.host.ifBlank { "فيديو مستخرج" } },
            sourceType = vid.sourceType,
            sourceUrl = vid.url,
            description = metaSummary,
            httpHeaders = vid.headers,
            sourcePageUrl = vid.pageUrl,
        )
    }

    Scaffold(
        containerColor = SafeSkipBg,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SafeSkipSurface)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = {
                            webViewRef?.let {
                                if (it.canGoBack()) {
                                    clearDetectedForNewPage()
                                    it.goBack()
                                }
                            }
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            webViewRef?.let {
                                if (it.canGoForward()) {
                                    clearDetectedForNewPage()
                                    it.goForward()
                                }
                            }
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "تقدم", modifier = Modifier.size(18.dp))
                    }

                    OutlinedTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        singleLine = true,
                        placeholder = { Text("أدخل رابط موقع البث...", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                        shape = RoundedCornerShape(10.dp),
                    )

                    IconButton(
                        onClick = {
                            clearDetectedForNewPage()
                            webViewRef?.reload()
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث", modifier = Modifier.size(18.dp))
                    }

                    // Google Cast button right inside Browser TopBar!
                    if (castController.castContext != null) {
                        AndroidView(
                            factory = { ctx ->
                                val themedCtx = ContextThemeWrapper(
                                    ctx,
                                    androidx.appcompat.R.style.Theme_AppCompat_DayNight,
                                )
                                MediaRouteButton(themedCtx).apply {
                                    CastButtonFactory.setUpMediaRouteButton(ctx.applicationContext, this)
                                    castButtonRef = this
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        )
                    }

                    IconButton(
                        onClick = {
                            adBlockerEnabled = !adBlockerEnabled
                            statusMessage = if (adBlockerEnabled) "مانع النوافذ المنبثقة مفعّل" else "مانع النوافذ المنبثقة متوقف"
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Default.Shield,
                            contentDescription = "مانع الإعلانات",
                            tint = if (adBlockerEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .height(2.dp),
                        color = SafeSkipAmber,
                    )
                }
            }
        },
        floatingActionButton = {
            if (detectedVideos.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { showDetectedSheet = true },
                    containerColor = SafeSkipAmber,
                    contentColor = Color(0xFF111317),
                    icon = { Icon(Icons.Default.VideoFile, contentDescription = null) },
                    text = {
                        Text(
                            text = "تم التقاط ${detectedVideos.size} فيديو",
                            fontWeight = FontWeight.Bold,
                        )
                    },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Helper hint & status bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SafeSkipElevated)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusMessage ?: "اضغط السيرفر ثم زر التشغيل لالتقاط الفيديو (يُفرّغ الزر تلقائياً عند تغيير الصفحة)",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusMessage != null) SafeSkipTeal else SafeSkipTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (blockedPopupsCount > 0) {
                    Text(
                        text = "حظر $blockedPopupsCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = SafeSkipAmber,
                    )
                }
            }

            // Embedded Android WebView
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.allowContentAccess = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.setSupportMultipleWindows(true)
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.userAgentString =
                            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        addJavascriptInterface(
                            JsSnifferBridge { url, title ->
                                inspectCandidateUrl(
                                    rawUrl = url,
                                    requestHeaders = mapOf("User-Agent" to settings.userAgentString),
                                    fallbackTitle = title,
                                )
                            },
                            "SafeSkipSniffer",
                        )

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) currentPageTitle = title
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message?,
                            ): Boolean {
                                if (adBlockerEnabled) {
                                    blockedPopupsCount++
                                    return false
                                }
                                return super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    // Clear floating detected list whenever page changes or reloads!
                                    mainHandler.post { clearDetectedForNewPage() }
                                    currentPageUrl = url
                                    addressInput = url
                                    persistLastUrl(url)
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript(MediaSnifferRules.JS_SNIFFER_SCRIPT, null)
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val target = request?.url?.toString() ?: return false
                                if (!target.startsWith("http://") && !target.startsWith("https://")) {
                                    return true
                                }
                                if (adBlockerEnabled && MediaSnifferRules.isBlockedAdHost(target)) {
                                    blockedPopupsCount++
                                    return true
                                }
                                return false
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString() ?: return null
                                if (adBlockerEnabled && MediaSnifferRules.isBlockedAdHost(reqUrl)) {
                                    mainHandler.post { blockedPopupsCount++ }
                                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                }
                                inspectCandidateUrl(
                                    rawUrl = reqUrl,
                                    requestHeaders = request.requestHeaders ?: emptyMap(),
                                )
                                return super.shouldInterceptRequest(view, request)
                            }
                        }

                        loadUrl(currentPageUrl)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )

            // Persistent Bottom Cast Mini-Control Bar (NEVER affected by browser navigation/back!)
            if (castState.isConnected && castState.currentProfile != null) {
                BrowserCastMiniBar(
                    castState = castState,
                    onTogglePlayPause = { castController.togglePlayPause() },
                    onSeekBy = { castController.seekBy(it) },
                    onSeekTo = { castController.seekTo(it) },
                    onAddCastingVideoToPlaylist = {
                        pendingSaveProfile = castState.currentProfile
                    },
                    onDisconnect = {
                        castController.disconnect()
                        statusMessage = "تم إنهاء البث على التلفاز"
                    },
                )
            }
        }
    }

    // Detected Videos Sheet
    if (showDetectedSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDetectedSheet = false },
            containerColor = SafeSkipSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "الفيديوهات المكتشفة (${detectedVideos.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = { clearDetectedForNewPage() }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تفريغ")
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.heightIn(max = 440.dp),
                ) {
                    items(detectedVideos, key = { it.url }) { vid ->
                        DetectedVideoCard(
                            video = vid,
                            isCastConnected = castState.isConnected,
                            onPlay = {
                                showDetectedSheet = false
                                onPlayExtracted(toProfile(vid))
                            },
                            onCastDirect = {
                                val prof = toProfile(vid)
                                val started = castController.castOrQueueProfile(prof)
                                showDetectedSheet = false
                                if (started) {
                                    statusMessage = "جارٍ البث مباشرة إلى ${castState.deviceName ?: "التلفاز"} — يمكنك متابعة التصفح بحرية"
                                } else {
                                    statusMessage = "اختر التلفاز لبدء البث تلقائياً..."
                                    mainHandler.postDelayed({
                                        val opened = runCatching { castButtonRef?.showDialog() == true }.getOrDefault(false)
                                        if (!opened) {
                                            SafeSkipCastController.openSystemWirelessCastSettings(context)
                                        }
                                    }, 180L)
                                }
                            },
                            onAddToPlaylist = {
                                pendingSaveProfile = toProfile(vid)
                            },
                            onOpenStudio = {
                                showDetectedSheet = false
                                onOpenInXmlStudio(toProfile(vid))
                            },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Simplified, Clean Add-to-Playlist Bottom Sheet
    pendingSaveProfile?.let { prof ->
        var customTitle by remember(prof.sourceUrl) { mutableStateOf(prof.title) }
        var newPlaylistName by remember { mutableStateOf("") }

        ModalBottomSheet(
            onDismissRequest = { pendingSaveProfile = null },
            containerColor = SafeSkipSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("حفظ في قائمة تشغيل", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                OutlinedTextField(
                    value = customTitle,
                    onValueChange = { customTitle = it },
                    label = { Text("عنوان الفيديو") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                )

                Text("اضغط على القائمة للحفظ فوراً:", style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    playlists.forEach { pl ->
                        Surface(
                            color = SafeSkipElevated,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onAddToPlaylist(pl.id, prof.copy(title = customTitle.ifBlank { prof.title }))
                                    statusMessage = "تم الحفظ في «${pl.name}» بنجاح"
                                    pendingSaveProfile = null
                                    showDetectedSheet = false
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(pl.name, fontWeight = FontWeight.SemiBold)
                                Text("${pl.items.size} فيديو", style = MaterialTheme.typography.labelSmall, color = SafeSkipTeal)
                            }
                        }
                    }
                }

                // Inline quick create new playlist
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = { newPlaylistName = it },
                        placeholder = { Text("اسم قائمة جديدة...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    )
                    Button(
                        onClick = {
                            if (newPlaylistName.isNotBlank()) {
                                onCreatePlaylist(newPlaylistName.trim())
                                newPlaylistName = ""
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إنشاء")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/**
 * Persistent Cast Mini-Control Bar pinned below the WebView while casting.
 * Completely independent of WebView navigation, Back/Forward, or page reloads!
 */
@Composable
private fun BrowserCastMiniBar(
    castState: CastPlaybackState,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onAddCastingVideoToPlaylist: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val safeDur = castState.durationMs.coerceAtLeast(1L)
    Surface(
        color = SafeSkipSurface,
        tonalElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SafeSkipTeal.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.CastConnected, contentDescription = null, tint = SafeSkipTeal, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = castState.currentProfile?.title ?: "فيديو قيد البث",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${castState.deviceName ?: "التلفاز"} • ${formatTimecodeMs(castState.positionMs)} / ${formatTimecodeMs(castState.durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SafeSkipTeal,
                            maxLines = 1,
                        )
                    }
                }

                // Compact remote transport + Save to Playlist + Disconnect
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onSeekBy(-10_000L) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Replay10, contentDescription = "-10ث", modifier = Modifier.size(20.dp))
                    }
                    FilledIconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier.size(36.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = SafeSkipAmber,
                            contentColor = Color(0xFF111317),
                        ),
                    ) {
                        Icon(
                            imageVector = if (castState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "تشغيل/إيقاف",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = { onSeekBy(10_000L) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Forward10, contentDescription = "+10ث", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onAddCastingVideoToPlaylist, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = "إضافة لقائمة التشغيل",
                            tint = SafeSkipAmber,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onDisconnect, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "إنهاء البث", tint = SafeSkipDanger, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Slider(
                value = (castState.positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f),
                onValueChange = { frac -> onSeekTo((frac * safeDur).toLong()) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp),
                colors = SliderDefaults.colors(
                    thumbColor = SafeSkipAmber,
                    activeTrackColor = SafeSkipAmber,
                    inactiveTrackColor = SafeSkipElevated,
                ),
            )
        }
    }
}

@Composable
private fun DetectedVideoCard(
    video: DetectedWebVideo,
    isCastConnected: Boolean,
    onPlay: () -> Unit,
    onCastDirect: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenStudio: () -> Unit,
) {
    val sizeText = formatFileSize(video.fileSizeBytes)

    Surface(
        color = SafeSkipElevated,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0x20FFFFFF), RoundedCornerShape(12.dp)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        color = if (video.sourceType == SourceType.HLS) Color(0x3314B8A6) else Color(0x33F59E0B),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = if (video.sourceType == SourceType.HLS) "HLS" else "MP4",
                            color = if (video.sourceType == SourceType.HLS) SafeSkipTeal else SafeSkipAmber,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (video.qualityLabel.isNotBlank()) {
                        Surface(
                            color = Color(0x26FFFFFF),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = video.qualityLabel,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    if (sizeText.isNotBlank()) {
                        Surface(
                            color = Color(0x2214B8A6),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = sizeText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = SafeSkipTeal,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (video.headers.containsKey("Referer")) {
                    Icon(Icons.Default.CheckCircle, contentDescription = "ترويسات محمية", tint = SafeSkipTeal, modifier = Modifier.size(15.dp))
                }
            }

            Text(
                text = video.host.ifBlank { "مصدر فيديو" },
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = video.url,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = SafeSkipTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 6.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("تشغيل", fontSize = 11.sp, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onCastDirect,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 6.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isCastConnected) Color(0x3314B8A6) else SafeSkipSurface,
                    ),
                ) {
                    Icon(
                        imageVector = if (isCastConnected) Icons.Default.CastConnected else Icons.Default.Cast,
                        contentDescription = null,
                        tint = SafeSkipTeal,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("للتلفاز", fontSize = 11.sp, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onAddToPlaylist,
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "للقائمة", modifier = Modifier.size(16.dp))
                }
                OutlinedButton(
                    onClick = onOpenStudio,
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = "XML", modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}
