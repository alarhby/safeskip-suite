package app.safeskip.player.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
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
import app.safeskip.player.data.BrowserStorageRepository
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import app.safeskip.player.model.UserPlaylist
import app.safeskip.player.model.formatTimecodeMs
import com.google.android.gms.cast.framework.CastButtonFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private const val MOBILE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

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

private class BrowserTabModel(
    val id: String,
    initialUrl: String,
    val isIncognito: Boolean = false,
) {
    var url by mutableStateOf(initialUrl)
    var title by mutableStateOf(if (isIncognito) "تبويب خاص" else "تبويب جديد")
    var progress by mutableIntStateOf(0)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var webView: WebView? = null
    val detectedVideos: SnapshotStateList<DetectedWebVideo> = mutableStateListOf()
    val probedUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun clearDetected() {
        detectedVideos.clear()
        probedUrls.clear()
    }
}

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

    fun isBlockedAdHost(url: String): Boolean =
        app.safeskip.player.browser.AdBlockerShield.isBlockedAdUrl(url)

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

/**
 * Custom WebView supporting smooth horizontal swipe-left / swipe-right navigation
 * (Go Back / Go Forward) without interfering with vertical scrolling or page carousels.
 */
@SuppressLint("ViewConstructor")
private class SwipeNavWebView(
    context: Context,
    private val onSwipeState: (direction: Int, progress: Float) -> Unit, // -1 = back, +1 = forward, 0 = none
    private val onTriggerBack: () -> Unit,
    private val onTriggerForward: () -> Unit,
) : WebView(context) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var trackingSwipe = false
    private var swipeDir = 0 // -1 = back, +1 = forward

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                trackingSwipe = false
                swipeDir = 0
                onSwipeState(0, 0f)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - startX
                val dy = ev.y - startY
                if (!trackingSwipe && abs(dx) > touchSlop * 2.2f && abs(dx) > abs(dy) * 1.9f) {
                    // Only intercept if the WebView cannot horizontally scroll in that direction
                    val canWebScroll = canScrollHorizontally(if (dx > 0) -1 else 1)
                    if (!canWebScroll) {
                        // In RTL Arabic feel: swipe right -> Back, swipe left -> Forward
                        if (dx > 0 && canGoBack()) {
                            trackingSwipe = true
                            swipeDir = -1
                        } else if (dx < 0 && canGoForward()) {
                            trackingSwipe = true
                            swipeDir = 1
                        }
                    }
                }
                if (trackingSwipe) {
                    val threshold = (width * 0.28f).coerceIn(130f, 260f)
                    val progress = (abs(dx) / threshold).coerceIn(0f, 1f)
                    onSwipeState(swipeDir, progress)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (trackingSwipe) {
                    val dx = ev.x - startX
                    val threshold = (width * 0.28f).coerceIn(130f, 260f)
                    val completed = ev.actionMasked == MotionEvent.ACTION_UP && abs(dx) >= threshold
                    val dir = swipeDir
                    trackingSwipe = false
                    swipeDir = 0
                    onSwipeState(0, 0f)
                    if (completed) {
                        if (dir == -1) onTriggerBack()
                        else if (dir == 1) onTriggerForward()
                    }
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebBrowserScreen(
    playlists: List<UserPlaylist>,
    castController: SafeSkipCastController,
    castState: CastPlaybackState,
    activeDownloadsCount: Int,
    onPlayExtracted: (SafeSkipProfile) -> Unit,
    onOpenInXmlStudio: (SafeSkipProfile) -> Unit,
    onAddToPlaylist: (playlistId: String, item: SafeSkipProfile) -> Unit,
    onCreatePlaylist: (name: String) -> Unit,
    onDownloadVideo: (DetectedWebVideo) -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val probeScope = remember { CoroutineScope(Dispatchers.IO) }
    val browserRepo = remember { BrowserStorageRepository(context.applicationContext) }

    var bookmarks by remember { mutableStateOf(browserRepo.loadBookmarks()) }
    var history by remember { mutableStateOf(browserRepo.loadHistory()) }
    var adBlockerEnabled by remember { mutableStateOf(true) }
    var desktopMode by remember { mutableStateOf(false) }
    var blockedPopupsCount by remember { mutableIntStateOf(0) }
    var castButtonRef by remember { mutableStateOf<MediaRouteButton?>(null) }

    // Multi-Tab state
    val tabs = remember {
        mutableStateListOf(
            BrowserTabModel(
                id = "tab_initial",
                initialUrl = browserRepo.getLastUrl(),
            )
        )
    }
    var activeTabId by remember { mutableStateOf("tab_initial") }
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()

    var addressInput by remember(activeTab.id) { mutableStateOf(activeTab.url) }
    LaunchedEffect(activeTab.url) {
        addressInput = activeTab.url
    }

    // Dynamic non-blocking Download Started animation state
    var downloadAnimTrigger by remember { mutableIntStateOf(0) }
    val downloadAnimScale = remember { Animatable(0.3f) }
    val downloadAnimAlpha = remember { Animatable(0f) }

    LaunchedEffect(downloadAnimTrigger) {
        if (downloadAnimTrigger > 0) {
            downloadAnimScale.snapTo(0.25f)
            downloadAnimAlpha.snapTo(0f)
            launch { downloadAnimAlpha.animateTo(1f, tween(180)) }
            downloadAnimScale.animateTo(
                targetValue = 1.18f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
            )
            delay(750L)
            launch { downloadAnimScale.animateTo(1.55f, tween(340)) }
            downloadAnimAlpha.animateTo(0f, tween(340))
        }
    }

    // Horizontal swipe navigation HUD indicator
    var swipeDir by remember { mutableIntStateOf(0) } // -1 back, +1 forward
    var swipeProgress by remember { mutableFloatStateOf(0f) }

    // Sheets & Menus
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var bookmarksTabIndex by remember { mutableIntStateOf(0) } // 0 = Bookmarks, 1 = History
    var showFindInPage by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var showDetectedSheet by remember { mutableStateOf(false) }
    var pendingSaveProfile by remember { mutableStateOf<SafeSkipProfile?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var blockedRedirectUrl by remember { mutableStateOf<String?>(null) }
    var allowedExternalUrlOnce by remember { mutableStateOf<String?>(null) }

    val isCurrentBookmarked = remember(bookmarks, activeTab.url) {
        bookmarks.any { it.url.equals(activeTab.url, ignoreCase = true) }
    }

    fun buildHeaders(tab: BrowserTabModel, rawUrl: String, requestHeaders: Map<String, String>): Map<String, String> {
        val cm = CookieManager.getInstance()
        val refHeader = requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
        val mergedCookies = listOfNotNull(
            runCatching { cm.getCookie(rawUrl) }.getOrNull(),
            refHeader?.let { runCatching { cm.getCookie(it) }.getOrNull() },
            tab.url.takeIf { it.startsWith("http") }?.let { runCatching { cm.getCookie(it) }.getOrNull() },
        )
            .flatMap { it.split(";") }
            .map { it.trim() }
            .filter { it.contains("=") }
            .distinctBy { it.substringBefore("=") }
            .joinToString("; ")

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
            if (!containsKey("Referer") && tab.url.startsWith("http")) {
                put("Referer", tab.url)
            }
            if (mergedCookies.isNotBlank()) {
                put("Cookie", mergedCookies)
            }
        }
    }

    fun addOrUpdateDetected(
        tab: BrowserTabModel,
        rawUrl: String,
        type: SourceType,
        headers: Map<String, String>,
        fallbackTitle: String,
        quality: String,
        sizeBytes: Long?,
    ) {
        mainHandler.post {
            val existingIdx = tab.detectedVideos.indexOfFirst { it.url == rawUrl }
            val host = runCatching { Uri.parse(rawUrl).host.orEmpty() }.getOrDefault("")
            if (existingIdx >= 0) {
                val cur = tab.detectedVideos[existingIdx]
                tab.detectedVideos[existingIdx] = cur.copy(
                    qualityLabel = quality.ifBlank { cur.qualityLabel },
                    fileSizeBytes = sizeBytes ?: cur.fileSizeBytes,
                )
            } else {
                tab.detectedVideos.add(
                    0,
                    DetectedWebVideo(
                        url = rawUrl,
                        sourceType = type,
                        host = host,
                        pageTitle = fallbackTitle.ifBlank { tab.title }.ifBlank { host },
                        pageUrl = tab.url,
                        headers = headers,
                        qualityLabel = quality,
                        fileSizeBytes = sizeBytes,
                    ),
                )
            }
        }
    }

    fun inspectCandidateUrl(
        tab: BrowserTabModel,
        rawUrl: String,
        requestHeaders: Map<String, String>,
        fallbackTitle: String = "",
    ) {
        // Native MEGA.nz public file detection (resolves real filename & exact size via MEGA API)
        if (app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(rawUrl)) {
            if (!tab.probedUrls.add(rawUrl)) return
            probeScope.launch {
                val mega = app.safeskip.player.mega.MegaNzResolver.resolve(rawUrl) ?: return@launch
                addOrUpdateDetected(
                    tab = tab,
                    rawUrl = rawUrl,
                    type = SourceType.MP4,
                    headers = emptyMap(),
                    fallbackTitle = mega.fileName.substringBeforeLast('.').ifBlank { mega.fileName },
                    quality = "MEGA",
                    sizeBytes = mega.fileSize,
                )
            }
            return
        }

        val directType = MediaSnifferRules.detectVideoTypeByUrl(rawUrl)
        val shouldProbe = directType != null || MediaSnifferRules.shouldProbeAsPotentialVideo(rawUrl, requestHeaders)
        if (!shouldProbe) return
        if (!tab.probedUrls.add(rawUrl)) return

        val headers = buildHeaders(tab, rawUrl, requestHeaders)
        if (directType != null) {
            addOrUpdateDetected(
                tab = tab,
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
                tab = tab,
                rawUrl = rawUrl,
                type = confirmed,
                headers = headers,
                fallbackTitle = fallbackTitle,
                quality = probe.qualityLabel,
                sizeBytes = probe.fileSizeBytes,
            )
        }
    }

    fun ensureWebView(tab: BrowserTabModel, ctx: Context): WebView {
        tab.webView?.let { return it }
        val wv = SwipeNavWebView(
            context = ctx,
            onSwipeState = { dir, prog ->
                swipeDir = dir
                swipeProgress = prog
            },
            onTriggerBack = {
                if (tab.webView?.canGoBack() == true) {
                    tab.clearDetected()
                    tab.webView?.goBack()
                }
            },
            onTriggerForward = {
                if (tab.webView?.canGoForward() == true) {
                    tab.clearDetected()
                    tab.webView?.goForward()
                }
            },
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowContentAccess = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.setSupportMultipleWindows(true)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.userAgentString = if (desktopMode) DESKTOP_USER_AGENT else MOBILE_USER_AGENT

            CookieManager.getInstance().setAcceptCookie(!tab.isIncognito)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, !tab.isIncognito)

            addJavascriptInterface(
                JsSnifferBridge { url, title ->
                    inspectCandidateUrl(
                        tab = tab,
                        rawUrl = url,
                        requestHeaders = mapOf("User-Agent" to settings.userAgentString),
                        fallbackTitle = title,
                    )
                },
                "SafeSkipSniffer",
            )

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    tab.progress = newProgress
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) tab.title = title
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
                        mainHandler.post {
                            tab.clearDetected()
                            blockedRedirectUrl = null
                            tab.url = url
                            tab.canGoBack = view?.canGoBack() == true
                            tab.canGoForward = view?.canGoForward() == true
                            if (!tab.isIncognito) {
                                browserRepo.saveLastUrl(url)
                            }
                            if (app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(url)) {
                                inspectCandidateUrl(tab, url, emptyMap())
                            }
                        }
                        if (adBlockerEnabled) {
                            view?.evaluateJavascript(app.safeskip.player.browser.AdBlockerShield.STRICT_AD_SHIELD_JS, null)
                        }
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    mainHandler.post {
                        tab.canGoBack = view?.canGoBack() == true
                        tab.canGoForward = view?.canGoForward() == true
                        if (!tab.isIncognito && !url.isNullOrBlank()) {
                            history = browserRepo.recordHistory(history, url, tab.title)
                        }
                    }
                    if (adBlockerEnabled) {
                        view?.evaluateJavascript(app.safeskip.player.browser.AdBlockerShield.STRICT_AD_SHIELD_JS, null)
                    }
                    view?.evaluateJavascript(MediaSnifferRules.JS_SNIFFER_SCRIPT, null)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val target = request?.url?.toString() ?: return false
                    if (!target.startsWith("http://") && !target.startsWith("https://")) return true
                    if (!adBlockerEnabled) return false

                    if (allowedExternalUrlOnce == target) {
                        allowedExternalUrlOnce = null
                        return false
                    }

                    // 1. Always silently block known ad / popunder / explicit domains
                    if (app.safeskip.player.browser.AdBlockerShield.isBlockedAdUrl(target)) {
                        mainHandler.post { blockedPopupsCount++ }
                        return true
                    }

                    // 2. Block suspicious same-tab cross-origin redirect hijacks on streaming sites
                    if (request.isForMainFrame &&
                        app.safeskip.player.browser.AdBlockerShield.isSuspiciousCrossOriginRedirect(tab.url, target)
                    ) {
                        mainHandler.post {
                            blockedPopupsCount++
                            blockedRedirectUrl = target
                        }
                        return true
                    }
                    return false
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return null
                    if (adBlockerEnabled && app.safeskip.player.browser.AdBlockerShield.isBlockedAdUrl(reqUrl)) {
                        mainHandler.post { blockedPopupsCount++ }
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    inspectCandidateUrl(
                        tab = tab,
                        rawUrl = reqUrl,
                        requestHeaders = request.requestHeaders ?: emptyMap(),
                    )
                    return super.shouldInterceptRequest(view, request)
                }
            }

            loadUrl(tab.url)
        }
        tab.webView = wv
        return wv
    }

    // Cleanly destroy all tab WebViews when BrowserScreen leaves composition
    DisposableEffect(Unit) {
        onDispose {
            tabs.forEach { t ->
                runCatching { t.webView?.destroy() }
                t.webView = null
            }
        }
    }

    fun navigateActiveTab(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) return
        val target = when {
            clean.startsWith("http://") || clean.startsWith("https://") -> clean
            clean.contains(".") && !clean.contains(" ") -> "https://$clean"
            else -> "https://www.google.com/search?q=${Uri.encode(clean)}"
        }
        activeTab.clearDetected()
        activeTab.url = target
        addressInput = target
        if (app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(target)) {
            inspectCandidateUrl(activeTab, target, emptyMap())
        }
        activeTab.webView?.loadUrl(target)
        if (!activeTab.isIncognito) browserRepo.saveLastUrl(target)
        focusManager.clearFocus()
    }

    fun openNewTab(url: String = "https://www.google.com", incognito: Boolean = false) {
        val newTab = BrowserTabModel(
            id = "tab_${System.currentTimeMillis()}",
            initialUrl = url,
            isIncognito = incognito,
        )
        tabs.add(newTab)
        activeTabId = newTab.id
        showTabsSheet = false
    }

    fun closeTab(tabId: String) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val removed = tabs.removeAt(idx)
        runCatching { removed.webView?.destroy() }
        removed.webView = null
        if (tabs.isEmpty()) {
            val fresh = BrowserTabModel(id = "tab_${System.currentTimeMillis()}", initialUrl = "https://www.google.com")
            tabs.add(fresh)
            activeTabId = fresh.id
        } else if (activeTabId == tabId) {
            activeTabId = tabs[idx.coerceAtMost(tabs.lastIndex)].id
        }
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

    BackHandler(enabled = activeTab.webView?.canGoBack() == true) {
        activeTab.clearDetected()
        activeTab.webView?.goBack()
    }

    Scaffold(
        containerColor = SafeSkipBg,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SafeSkipSurface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // Sleek Modern Pill Omnibar Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // Pill Address Bar
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (activeTab.isIncognito) Color(0xFF231F2D) else SafeSkipBg)
                            .border(
                                1.dp,
                                if (activeTab.isIncognito) SafeSkipAmber.copy(alpha = 0.55f) else Color(0x28FFFFFF),
                                RoundedCornerShape(22.dp),
                            )
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = when {
                                activeTab.isIncognito -> Icons.Default.VisibilityOff
                                activeTab.url.startsWith("https://") -> Icons.Default.Lock
                                else -> Icons.Default.Public
                            },
                            contentDescription = when {
                                activeTab.isIncognito -> "تصفح متخفي"
                                activeTab.url.startsWith("https://") -> "اتصال آمن"
                                else -> "اتصال غير مشفر"
                            },
                            tint = when {
                                activeTab.isIncognito -> SafeSkipAmber
                                activeTab.url.startsWith("https://") -> SafeSkipTeal
                                else -> SafeSkipTextSecondary
                            },
                            modifier = Modifier.size(16.dp),
                        )

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "شريط العنوان والبحث" },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (addressInput.isEmpty()) {
                                Text("ابحث أو أدخل رابط موقع...", fontSize = 13.sp, color = SafeSkipTextSecondary)
                            }
                            BasicTextField(
                                value = addressInput,
                                onValueChange = { addressInput = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = SafeSkipTextPrimary,
                                    fontSize = 13.5.sp,
                                ),
                                cursorBrush = SolidColor(SafeSkipAmber),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { navigateActiveTab(addressInput) }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (addressInput.isNotEmpty() && addressInput != activeTab.url) {
                            IconButton(
                                onClick = { addressInput = "" },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "مسح العنوان",
                                    tint = SafeSkipTextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            // 1-Tap Star Bookmark Toggle
                            IconButton(
                                onClick = {
                                    val (updated, added) = browserRepo.toggleBookmark(bookmarks, activeTab.title, activeTab.url)
                                    bookmarks = updated
                                    statusMessage = if (added) "تمت الإضافة إلى المفضلة ★" else "تمت الإزالة من المفضلة"
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = if (isCurrentBookmarked) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = if (isCurrentBookmarked) "إزالة من المفضلة" else "إضافة للمفضلة",
                                    tint = if (isCurrentBookmarked) SafeSkipAmber else SafeSkipTextSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            // Reload / Stop
                            IconButton(
                                onClick = {
                                    if (activeTab.progress in 1..99) {
                                        activeTab.webView?.stopLoading()
                                    } else {
                                        activeTab.clearDetected()
                                        activeTab.webView?.reload()
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = if (activeTab.progress in 1..99) Icons.Default.Close else Icons.Default.Refresh,
                                    contentDescription = if (activeTab.progress in 1..99) "إيقاف التحميل" else "تحديث الصفحة",
                                    tint = SafeSkipTextPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // Multi-Tab Counter Badge Button [ 1 ]
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { showTabsSheet = true }
                            .semantics { contentDescription = "التبويبات المفتوحة: ${tabs.size}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .border(1.8.dp, SafeSkipTextPrimary, RoundedCornerShape(7.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${tabs.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = SafeSkipTextPrimary,
                            )
                        }
                    }

                    // Google Cast button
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
                            modifier = Modifier.size(38.dp),
                        )
                    }

                    // Overflow Pro Menu (Bookmarks, History, Downloads, Desktop Mode, Find in Page, AdBlock, Share)
                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.MoreVert, contentDescription = "قائمة المتصفح", modifier = Modifier.size(22.dp))
                                if (activeDownloadsCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(SafeSkipTeal),
                                    )
                                }
                            }
                        }

                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            containerColor = SafeSkipElevated,
                        ) {
                            DropdownMenuItem(
                                text = { Text("تبويب جديد") },
                                leadingIcon = { Icon(Icons.Default.Add, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    openNewTab()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("تبويب خاص (متخفي)") },
                                leadingIcon = { Icon(Icons.Default.VisibilityOff, null, tint = SafeSkipAmber) },
                                onClick = {
                                    showOverflowMenu = false
                                    openNewTab(incognito = true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("المفضلة والسجل") },
                                leadingIcon = { Icon(Icons.Default.Bookmark, null, tint = SafeSkipAmber) },
                                onClick = {
                                    showOverflowMenu = false
                                    bookmarksTabIndex = 0
                                    showBookmarksSheet = true
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (activeDownloadsCount > 0) "التحميلات ($activeDownloadsCount نشط)" else "التحميلات",
                                        fontWeight = if (activeDownloadsCount > 0) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.Download, null, tint = SafeSkipTeal) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenDownloads()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("البحث في الصفحة") },
                                leadingIcon = { Icon(Icons.Default.Search, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showFindInPage = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (desktopMode) "وضع سطح المكتب ✓" else "وضع سطح المكتب") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.DesktopWindows,
                                        null,
                                        tint = if (desktopMode) SafeSkipTeal else SafeSkipTextPrimary,
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    desktopMode = !desktopMode
                                    activeTab.webView?.settings?.userAgentString =
                                        if (desktopMode) DESKTOP_USER_AGENT else MOBILE_USER_AGENT
                                    activeTab.clearDetected()
                                    activeTab.webView?.reload()
                                    statusMessage = if (desktopMode) "تم تفعيل وضع سطح المكتب" else "تم الرجوع لوضع الجوال"
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (adBlockerEnabled) "مانع الإعلانات ✓ ($blockedPopupsCount)" else "مانع الإعلانات (متوقف)") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Shield,
                                        null,
                                        tint = if (adBlockerEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    adBlockerEnabled = !adBlockerEnabled
                                    statusMessage = if (adBlockerEnabled) "مانع الإعلانات مفعّل" else "مانع الإعلانات متوقف"
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("مشاركة رابط الصفحة") },
                                leadingIcon = { Icon(Icons.Default.Share, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, activeTab.title)
                                        putExtra(Intent.EXTRA_TEXT, activeTab.url)
                                    }
                                    context.startActivity(Intent.createChooser(share, "مشاركة الرابط"))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("نسخ الرابط") },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("URL", activeTab.url))
                                    statusMessage = "تم نسخ الرابط"
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("مسح الكاش والكوكيز") },
                                leadingIcon = { Icon(Icons.Default.DeleteSweep, null, tint = SafeSkipDanger) },
                                onClick = {
                                    showOverflowMenu = false
                                    activeTab.webView?.clearCache(true)
                                    CookieManager.getInstance().removeAllCookies(null)
                                    statusMessage = "تم مسح الكاش والكوكيز"
                                },
                            )
                        }
                    }
                }

                // Quick Bookmarks Strip (1-tap access to favorite sites)
                if (bookmarks.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        bookmarks.take(10).forEach { bm ->
                            Surface(
                                color = SafeSkipElevated,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.clickable { navigateActiveTab(bm.url) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Default.Star, null, tint = SafeSkipAmber, modifier = Modifier.size(12.dp))
                                    Text(
                                        text = bm.title,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = SafeSkipTextPrimary,
                                    )
                                }
                            }
                        }
                    }
                }

                // Optional Find-in-Page Bar
                if (showFindInPage) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SafeSkipBg)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Default.Search, null, tint = SafeSkipTextSecondary, modifier = Modifier.size(16.dp))
                        BasicTextField(
                            value = findQuery,
                            onValueChange = {
                                findQuery = it
                                activeTab.webView?.findAllAsync(it)
                            },
                            singleLine = true,
                            textStyle = TextStyle(color = SafeSkipTextPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(SafeSkipAmber),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { activeTab.webView?.findNext(false) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, "السابق", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { activeTab.webView?.findNext(true) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown, "التالي", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                activeTab.webView?.clearMatches()
                                findQuery = ""
                                showFindInPage = false
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Default.Close, "إغلاق", modifier = Modifier.size(16.dp))
                        }
                    }
                }

                if (activeTab.progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { activeTab.progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = SafeSkipAmber,
                    )
                }
            }
        },
        floatingActionButton = {
            if (activeTab.detectedVideos.isNotEmpty()) {
                val videoCount = activeTab.detectedVideos.size
                Box(
                    modifier = Modifier.padding(bottom = 54.dp),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    FloatingActionButton(
                        onClick = { showDetectedSheet = true },
                        containerColor = SafeSkipAmber,
                        contentColor = Color(0xFF111317),
                        shape = CircleShape,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics {
                                contentDescription = "تم التقاط $videoCount فيديو، اضغط لعرض القائمة"
                            },
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideoFile,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    // Compact numeric count badge
                    Box(
                        modifier = Modifier
                            .offset(x = 4.dp, y = (-4).dp)
                            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF111317))
                            .border(1.5.dp, SafeSkipAmber, CircleShape)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$videoCount",
                            color = SafeSkipAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (blockedRedirectUrl != null) {
                val blockedHost = app.safeskip.player.browser.AdBlockerShield.baseDomain(blockedRedirectUrl!!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF231819))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Shield, null, tint = SafeSkipAmber, modifier = Modifier.size(15.dp))
                        Text(
                            text = "تم حظر تحويل خارجي مشبوه: $blockedHost",
                            style = MaterialTheme.typography.labelSmall,
                            color = SafeSkipTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "السماح",
                            style = MaterialTheme.typography.labelSmall,
                            color = SafeSkipAmber,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                val target = blockedRedirectUrl
                                blockedRedirectUrl = null
                                if (target != null) {
                                    allowedExternalUrlOnce = target
                                    activeTab.webView?.loadUrl(target)
                                }
                            },
                        )
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "إخفاء",
                            tint = SafeSkipTextSecondary,
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { blockedRedirectUrl = null },
                        )
                    }
                }
            }

            if (statusMessage != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SafeSkipElevated)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = statusMessage!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = SafeSkipTeal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "إخفاء",
                        tint = SafeSkipTextSecondary,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { statusMessage = null },
                    )
                }
            }

            // Multi-Tab WebView Host Container + Swipe Back/Forward Visual Indicator
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            val wv = ensureWebView(activeTab, ctx)
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            addView(wv)
                        }
                    },
                    update = { container ->
                        val wv = ensureWebView(activeTab, container.context)
                        if (container.childCount != 1 || container.getChildAt(0) !== wv) {
                            container.removeAllViews()
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            container.addView(wv)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                // Floating Swipe Navigation Indicator Pill
                if (swipeDir != 0 && swipeProgress > 0.1f) {
                    Surface(
                        color = if (swipeProgress >= 0.95f) SafeSkipAmber else Color(0xDD14171D),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .align(if (swipeDir == -1) Alignment.CenterStart else Alignment.CenterEnd)
                            .padding(horizontal = 14.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (swipeDir == -1) Icons.AutoMirrored.Filled.ArrowBack else Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = if (swipeProgress >= 0.95f) Color(0xFF111317) else SafeSkipAmber,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = if (swipeDir == -1) "رجوع" else "تقدم",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (swipeProgress >= 0.95f) Color(0xFF111317) else Color.White,
                            )
                        }
                    }
                }

                // Dynamic non-blocking Download Started Icon Overlay (scales up & fades out cleanly)
                if (downloadAnimAlpha.value > 0.01f) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                scaleX = downloadAnimScale.value
                                scaleY = downloadAnimScale.value
                                alpha = downloadAnimAlpha.value
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(Color(0xEE14171D))
                                .border(2.5.dp, SafeSkipAmber, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                tint = SafeSkipAmber,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                        Surface(
                            color = Color(0xEE14171D),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.border(1.dp, SafeSkipTeal.copy(alpha = 0.6f), RoundedCornerShape(50)),
                        ) {
                            Text(
                                text = "بدأ التحميل السريع ⚡",
                                color = SafeSkipTeal,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            // Persistent Bottom Cast Mini-Control Bar (NEVER affected by tabs or navigation!)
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

            // Ergonomic One-Handed Bottom Browser Toolbar (Accessible 48dp touch targets)
            HorizontalDivider(thickness = 0.7.dp, color = Color(0x1FFFFFFF))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(SafeSkipSurface)
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Back
                IconButton(
                    onClick = {
                        if (activeTab.canGoBack) {
                            activeTab.clearDetected()
                            activeTab.webView?.goBack()
                        }
                    },
                    enabled = activeTab.canGoBack,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "رجوع للصفحة السابقة",
                        tint = if (activeTab.canGoBack) SafeSkipTextPrimary else SafeSkipTextSecondary.copy(alpha = 0.38f),
                        modifier = Modifier.size(22.dp),
                    )
                }

                // Forward
                IconButton(
                    onClick = {
                        if (activeTab.canGoForward) {
                            activeTab.clearDetected()
                            activeTab.webView?.goForward()
                        }
                    },
                    enabled = activeTab.canGoForward,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "تقدم للصفحة التالية",
                        tint = if (activeTab.canGoForward) SafeSkipTextPrimary else SafeSkipTextSecondary.copy(alpha = 0.38f),
                        modifier = Modifier.size(22.dp),
                    )
                }

                // Home
                IconButton(
                    onClick = { navigateActiveTab("https://www.google.com") },
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Home,
                        contentDescription = "الصفحة الرئيسية",
                        tint = SafeSkipTextPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }

                // Bookmarks & History
                IconButton(
                    onClick = {
                        bookmarksTabIndex = 0
                        showBookmarksSheet = true
                    },
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Bookmark,
                        contentDescription = "المفضلة والسجل",
                        tint = SafeSkipAmber,
                        modifier = Modifier.size(21.dp),
                    )
                }

                // Tabs Switcher [N]
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { showTabsSheet = true }
                        .semantics { contentDescription = "إدارة التبويبات: ${tabs.size} مفتوحة" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.8.dp, SafeSkipTextPrimary, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${tabs.size}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = SafeSkipTextPrimary,
                        )
                    }
                }

                // Turbo Downloads (1-tap access with live active badge)
                IconButton(
                    onClick = onOpenDownloads,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = if (activeDownloadsCount > 0) "التحميلات ($activeDownloadsCount نشط)" else "التحميلات",
                            tint = if (activeDownloadsCount > 0) SafeSkipTeal else SafeSkipTextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                        if (activeDownloadsCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 5.dp, y = (-4).dp)
                                    .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                    .clip(CircleShape)
                                    .background(SafeSkipTeal)
                                    .padding(horizontal = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "$activeDownloadsCount",
                                    color = Color(0xFF0E1116),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Multi-Tab Switcher Sheet
    if (showTabsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTabsSheet = false },
            containerColor = SafeSkipSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("التبويبات المفتوحة (${tabs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(
                            onClick = { openNewTab(incognito = true) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(Icons.Default.VisibilityOff, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("خاص", fontSize = 12.sp)
                        }
                        Button(
                            onClick = { openNewTab() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("تبويب جديد", fontSize = 12.sp)
                        }
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(max = 380.dp),
                ) {
                    items(tabs, key = { it.id }) { tab ->
                        val isActive = tab.id == activeTab.id
                        Surface(
                            color = if (isActive) Color(0x28F59E0B) else SafeSkipElevated,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    if (isActive) SafeSkipAmber else Color(0x18FFFFFF),
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    activeTabId = tab.id
                                    showTabsSheet = false
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = if (tab.isIncognito) Icons.Default.VisibilityOff else Icons.Default.Public,
                                    contentDescription = null,
                                    tint = if (tab.isIncognito) SafeSkipAmber else SafeSkipTeal,
                                    modifier = Modifier.size(20.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tab.title.ifBlank { tab.url },
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = tab.url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SafeSkipTextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (tab.detectedVideos.isNotEmpty()) {
                                    Surface(color = SafeSkipAmber, shape = RoundedCornerShape(50)) {
                                        Text(
                                            text = "${tab.detectedVideos.size}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF111317),
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                IconButton(onClick = { closeTab(tab.id) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "إغلاق التبويب", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    // Bookmarks & History Sheet
    if (showBookmarksSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBookmarksSheet = false },
            containerColor = SafeSkipSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = bookmarksTabIndex == 0,
                        onClick = { bookmarksTabIndex = 0 },
                        leadingIcon = { Icon(Icons.Default.Bookmark, null, modifier = Modifier.size(16.dp)) },
                        label = { Text("المفضلة (${bookmarks.size})") },
                    )
                    FilterChip(
                        selected = bookmarksTabIndex == 1,
                        onClick = { bookmarksTabIndex = 1 },
                        leadingIcon = { Icon(Icons.Default.History, null, modifier = Modifier.size(16.dp)) },
                        label = { Text("السجل (${history.size})") },
                    )
                    Spacer(Modifier.weight(1f))
                    if (bookmarksTabIndex == 1 && history.isNotEmpty()) {
                        TextButton(onClick = { history = browserRepo.clearHistory() }) {
                            Text("مسح السجل", color = SafeSkipDanger, fontSize = 12.sp)
                        }
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(max = 400.dp),
                ) {
                    if (bookmarksTabIndex == 0) {
                        if (bookmarks.isEmpty()) {
                            item {
                                Text(
                                    "لا توجد مواقع في المفضلة بعد. اضغط أيقونة النجمة ★ في شريط العنوان لحفظ أي موقع.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SafeSkipTextSecondary,
                                    modifier = Modifier.padding(vertical = 16.dp),
                                )
                            }
                        } else {
                            items(bookmarks, key = { it.id }) { bm ->
                                Surface(
                                    color = SafeSkipElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showBookmarksSheet = false
                                            navigateActiveTab(bm.url)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(Icons.Default.Star, null, tint = SafeSkipAmber, modifier = Modifier.size(18.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(bm.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(bm.url, style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        IconButton(
                                            onClick = { bookmarks = browserRepo.deleteBookmark(bookmarks, bm.id) },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(Icons.Default.Delete, null, tint = SafeSkipDanger, modifier = Modifier.size(17.dp))
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (history.isEmpty()) {
                            item {
                                Text(
                                    "سجل التصفح فارغ حالياً.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SafeSkipTextSecondary,
                                    modifier = Modifier.padding(vertical = 16.dp),
                                )
                            }
                        } else {
                            items(history, key = { "${it.url}_${it.visitedAtMs}" }) { h ->
                                Surface(
                                    color = SafeSkipElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showBookmarksSheet = false
                                            navigateActiveTab(h.url)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(Icons.Default.History, null, tint = SafeSkipTeal, modifier = Modifier.size(18.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(h.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(h.url, style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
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
                        text = "الفيديوهات المكتشفة (${activeTab.detectedVideos.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = { activeTab.clearDetected() }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تفريغ")
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.heightIn(max = 440.dp),
                ) {
                    items(activeTab.detectedVideos, key = { it.url }) { vid ->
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
                            onDownload = {
                                onDownloadVideo(vid)
                                showDetectedSheet = false
                                downloadAnimTrigger++
                                statusMessage = "بدأ التحميل السريع! افتح «التحميلات» من قائمة ⋮ لمتابعة السرعة والتقدم"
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

    // Simplified Add-to-Playlist Bottom Sheet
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
    onDownload: () -> Unit,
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
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Button(
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("تشغيل", fontSize = 11.sp, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onCastDirect,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isCastConnected) Color(0x3314B8A6) else SafeSkipSurface,
                    ),
                ) {
                    Icon(
                        imageVector = if (isCastConnected) Icons.Default.CastConnected else Icons.Default.Cast,
                        contentDescription = null,
                        tint = SafeSkipTeal,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(2.dp))
                    Text("للتلفاز", fontSize = 11.sp, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onDownload,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color(0x28F59E0B)),
                ) {
                    Icon(Icons.Default.Download, contentDescription = "تحميل", tint = SafeSkipAmber, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("تحميل", fontSize = 11.sp, color = SafeSkipAmber, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onAddToPlaylist,
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 7.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "للقائمة", modifier = Modifier.size(16.dp))
                }
                OutlinedButton(
                    onClick = onOpenStudio,
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 7.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = "XML", modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}
