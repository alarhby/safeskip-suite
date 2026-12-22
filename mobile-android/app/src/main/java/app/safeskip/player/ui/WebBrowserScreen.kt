package app.safeskip.player.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import app.safeskip.player.model.UserPlaylist
import java.io.ByteArrayInputStream

data class DetectedWebVideo(
    val url: String,
    val sourceType: SourceType,
    val host: String,
    val pageTitle: String,
    val pageUrl: String,
    val headers: Map<String, String>,
    val detectedAtMs: Long = System.currentTimeMillis(),
)

private object MediaSnifferRules {
    private val adDomainKeywords = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com",
        "adsterra.com", "juicyads.com", "mgid.com", "taboola.com",
        "outbrain.com", "hilltopads.net", "onclickalgo.com", "acscdn.com",
        "adnxs.com", "rubiconproject.com", "criteo.com", "syndication.realsrv",
        "bet365", "1xbet", "highperformanceformat", "profitablegate",
    )

    private val ignoredExtensions = listOf(
        ".ts", ".m4s", ".vtt", ".srt", ".jpg", ".jpeg", ".png", ".gif", ".webp",
        ".svg", ".ico", ".css", ".js", ".woff", ".woff2", ".ttf", ".json", ".xml",
    )

    fun isBlockedAdHost(url: String): Boolean {
        val lower = url.lowercase()
        return adDomainKeywords.any { lower.contains(it) }
    }

    fun detectVideoType(url: String): SourceType? {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (isBlockedAdHost(lower)) return null

        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (ignoredExtensions.any { pathOnly.endsWith(it) }) return null

        // HLS playlists (most streaming hosts: megamax, voe.sx, streamruby, doodstream, anime4up2, etc.)
        if (pathOnly.endsWith(".m3u8") ||
            lower.contains(".m3u8?") ||
            lower.contains("master.txt") ||
            lower.contains("playlist.m3u8") ||
            lower.contains("type=m3u8") ||
            lower.contains("mpegurl")
        ) {
            return SourceType.HLS
        }

        // Direct MP4 / WebM / MKV / MOV (mp4upload, uqload, doodstream, videa, vk, etc.)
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

        // DASH manifests
        if (pathOnly.endsWith(".mpd") || lower.contains(".mpd?")) {
            return SourceType.HLS
        }

        return null
    }

    const val JS_SNIFFER_SCRIPT = """
        (function() {
          if (window.__safeskipHooked) return;
          window.__safeskipHooked = true;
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
          setInterval(scanDom, 2500);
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
    onPlayExtracted: (SafeSkipProfile) -> Unit,
    onOpenInXmlStudio: (SafeSkipProfile) -> Unit,
    onAddToPlaylist: (playlistId: String, item: SafeSkipProfile) -> Unit,
    onCreatePlaylist: (name: String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var addressInput by remember { mutableStateOf("https://animee4up.com") }
    var currentPageUrl by remember { mutableStateOf("https://animee4up.com") }
    var currentPageTitle by remember { mutableStateOf("") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var adBlockerEnabled by remember { mutableStateOf(true) }
    var blockedPopupsCount by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val detectedVideos = remember { mutableStateListOf<DetectedWebVideo>() }
    var showDetectedSheet by remember { mutableStateOf(false) }
    var pendingSaveVideo by remember { mutableStateOf<DetectedWebVideo?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun recordDetectedVideo(
        rawUrl: String,
        requestHeaders: Map<String, String>,
        fallbackTitle: String = "",
    ) {
        val type = MediaSnifferRules.detectVideoType(rawUrl) ?: return
        mainHandler.post {
            if (detectedVideos.any { it.url == rawUrl }) return@post
            val host = runCatching { Uri.parse(rawUrl).host.orEmpty() }.getOrDefault("")
            val cookie = runCatching { CookieManager.getInstance().getCookie(rawUrl) }.getOrNull()
            val mergedHeaders = buildMap {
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
            detectedVideos.add(
                0,
                DetectedWebVideo(
                    url = rawUrl,
                    sourceType = type,
                    host = host,
                    pageTitle = fallbackTitle.ifBlank { currentPageTitle }.ifBlank { host },
                    pageUrl = currentPageUrl,
                    headers = mergedHeaders,
                ),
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
        addressInput = target
        webViewRef?.loadUrl(target)
        focusManager.clearFocus()
    }

    fun toProfile(vid: DetectedWebVideo, customTitle: String = vid.pageTitle): SafeSkipProfile {
        return SafeSkipProfile(
            id = "web_${System.currentTimeMillis()}",
            title = customTitle.ifBlank { vid.host.ifBlank { "فيديو مستخرج" } },
            sourceType = vid.sourceType,
            sourceUrl = vid.url,
            description = "مستخرج من: ${vid.host}",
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
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { webViewRef?.let { if (it.canGoBack()) it.goBack() } },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { webViewRef?.let { if (it.canGoForward()) it.goForward() } },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "تقدم", modifier = Modifier.size(18.dp))
                    }

                    OutlinedTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        singleLine = true,
                        placeholder = { Text("أدخل رابط موقع البث أو ابحث...", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                        shape = RoundedCornerShape(10.dp),
                    )

                    IconButton(
                        onClick = { webViewRef?.reload() },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            adBlockerEnabled = !adBlockerEnabled
                            statusMessage = if (adBlockerEnabled) "مانع النوافذ المنبثقة مفعّل" else "مانع النوافذ المنبثقة متوقف"
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Shield,
                            contentDescription = "مانع الإعلانات",
                            tint = if (adBlockerEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                            modifier = Modifier.size(19.dp),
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
            ExtendedFloatingActionButton(
                onClick = { showDetectedSheet = true },
                containerColor = if (detectedVideos.isNotEmpty()) SafeSkipAmber else SafeSkipElevated,
                contentColor = if (detectedVideos.isNotEmpty()) Color(0xFF111317) else SafeSkipTextPrimary,
                icon = {
                    Icon(
                        imageVector = Icons.Default.VideoFile,
                        contentDescription = null,
                    )
                },
                text = {
                    Text(
                        text = if (detectedVideos.isEmpty()) "لم يُلتقط فيديو بعد" else "تم التقاط ${detectedVideos.size} فيديو",
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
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
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusMessage ?: "اضغط على سيرفر المشاهدة ثم زر التشغيل ليتم استخراج رابط الفيديو تلقائياً",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusMessage != null) SafeSkipTeal else SafeSkipTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (blockedPopupsCount > 0) {
                    Text(
                        text = "حظر $blockedPopupsCount إعلان",
                        style = MaterialTheme.typography.labelSmall,
                        color = SafeSkipAmber,
                    )
                }
            }

            // Embedded Android WebView with Network + JS Media Sniffer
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
                                recordDetectedVideo(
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

                            // Block pop-up ad tabs on streaming sites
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
                                    currentPageUrl = url
                                    addressInput = url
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
                                    return true // Block intent:// or ad app redirects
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

                                // Real-time media sniffer across main page & all nested iframes!
                                if (MediaSnifferRules.detectVideoType(reqUrl) != null) {
                                    recordDetectedVideo(
                                        rawUrl = reqUrl,
                                        requestHeaders = request.requestHeaders ?: emptyMap(),
                                    )
                                }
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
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
                    if (detectedVideos.isNotEmpty()) {
                        TextButton(onClick = { detectedVideos.clear() }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("مسح القائمة")
                        }
                    }
                }

                if (detectedVideos.isEmpty()) {
                    Text(
                        text = "لم يتم اكتشاف رابط فيديو مباشر بعد. داخل الصفحة اضغط على أحد السيرفرات (مثل Mp4upload أو DoodStream أو megamax) ثم اضغط زر التشغيل داخل المشغّل وسيظهر الرابط هنا فوراً.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafeSkipTextSecondary,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 420.dp),
                    ) {
                        items(detectedVideos, key = { it.url }) { vid ->
                            DetectedVideoCard(
                                video = vid,
                                onPlay = {
                                    showDetectedSheet = false
                                    onPlayExtracted(toProfile(vid))
                                },
                                onAddToPlaylist = {
                                    pendingSaveVideo = vid
                                },
                                onOpenStudio = {
                                    showDetectedSheet = false
                                    onOpenInXmlStudio(toProfile(vid))
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Save to Playlist Dialog (with Create New Playlist inline!)
    pendingSaveVideo?.let { vid ->
        var customTitle by remember(vid.url) { mutableStateOf(vid.pageTitle) }
        var newPlaylistName by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { pendingSaveVideo = null },
            title = { Text("حفظ الفيديو في قائمة تشغيل") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = customTitle,
                        onValueChange = { customTitle = it },
                        label = { Text("اسم الحلقة / الفيديو") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("اختر قائمة تشغيل:", style = MaterialTheme.typography.labelMedium, color = SafeSkipTextSecondary)
                    playlists.forEach { pl ->
                        Surface(
                            color = SafeSkipElevated,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onAddToPlaylist(pl.id, toProfile(vid, customTitle))
                                    statusMessage = "تم الحفظ في قائمة «${pl.name}» بنجاح!"
                                    pendingSaveVideo = null
                                    showDetectedSheet = false
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(pl.name, fontWeight = FontWeight.SemiBold)
                                Text("${pl.items.size} فيديو", style = MaterialTheme.typography.labelSmall, color = SafeSkipTeal)
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0x22FFFFFF))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = newPlaylistName,
                            onValueChange = { newPlaylistName = it },
                            label = { Text("إنشاء قائمة جديدة") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalIconButton(
                            onClick = {
                                if (newPlaylistName.isNotBlank()) {
                                    onCreatePlaylist(newPlaylistName.trim())
                                    newPlaylistName = ""
                                }
                            },
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "إنشاء")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingSaveVideo = null }) { Text("إغلاق") }
            },
        )
    }
}

@Composable
private fun DetectedVideoCard(
    video: DetectedWebVideo,
    onPlay: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenStudio: () -> Unit,
) {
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
                    Text(
                        text = video.host.ifBlank { "مصدر فيديو" },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (video.headers.containsKey("Referer")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SafeSkipTeal, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("ترويسات محمية", fontSize = 10.sp, color = SafeSkipTeal)
                    }
                }
            }

            Text(
                text = video.url,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = SafeSkipTextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("تشغيل", fontSize = 12.sp)
                }
                FilledTonalButton(
                    onClick = onAddToPlaylist,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.PlaylistAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("للقائمة", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onOpenStudio,
                    contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = "XML", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}
