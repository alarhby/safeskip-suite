package app.safeskip.player.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.ui.PlayerView
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipAction
import app.safeskip.player.model.SkipCategory
import app.safeskip.player.model.SkipInterval
import app.safeskip.player.model.SourceType
import app.safeskip.player.player.ExoPlayerFactory
import app.safeskip.player.player.SkipEngine
import app.safeskip.player.player.SourceResolver
import app.safeskip.player.xml.SafeSkipXmlParser
import app.safeskip.player.xml.SafeSkipXmlSerializer
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private fun formatPreciseTimeMs(ms: Long, hundredths: Boolean = false): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val frac = if (hundredths) (safe % 1000L) / 10L else (safe % 1000L) / 100L
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0) {
        if (hundredths) String.format(Locale.US, "%02d:%02d:%02d.%02d", hrs, mins, secs, frac)
        else String.format(Locale.US, "%02d:%02d:%02d.%d", hrs, mins, secs, frac)
    } else {
        if (hundredths) String.format(Locale.US, "%02d:%02d.%02d", mins, secs, frac)
        else String.format(Locale.US, "%02d:%02d.%d", mins, secs, frac)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XmlEditorScreen(
    initialProfile: SafeSkipProfile?,
    serverBaseUrl: String,
    onTestInPlayer: (SafeSkipProfile) -> Unit,
    onSaveToLocalLibrary: (SafeSkipProfile) -> Unit,
) {
    val context = LocalContext.current

    var profile by remember(initialProfile?.id) {
        mutableStateOf(
            initialProfile ?: SafeSkipProfile(
                id = "vid_${System.currentTimeMillis()}",
                title = "",
                sourceType = SourceType.LOCAL,
                sourceUrl = "",
                durationSec = 0.0,
                intervals = emptyList(),
            )
        )
    }

    var isPlaying by remember { mutableStateOf(false) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf((profile.durationSec * 1000).toLong()) }
    var previewSkipEnabled by remember { mutableStateOf(false) }

    // Pinch-to-Zoom Timeline state
    var timelineZoom by remember { mutableFloatStateOf(1f) }
    var zoomWindowCenterMs by remember { mutableLongStateOf(0L) }

    // Draft interval state
    var editingIntervalId by remember { mutableStateOf<String?>(null) }
    var draftStartMs by remember { mutableStateOf<Long?>(null) }
    var draftEndMs by remember { mutableStateOf<Long?>(null) }
    var draftCategory by remember { mutableStateOf(SkipCategory.SENSITIVE) }
    var draftAction by remember { mutableStateOf(SkipAction.SKIP) }
    var draftLabel by remember { mutableStateOf("") }

    var statusBanner by remember { mutableStateOf<String?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var showTitleDialog by remember { mutableStateOf(false) }
    var showXmlPreviewDialog by remember { mutableStateOf(false) }

    val skipEngine = remember { SkipEngine() }

    val resolved = remember(profile.sourceUrl, serverBaseUrl, profile.sourceType) {
        if (profile.sourceUrl.isBlank()) null
        else SourceResolver.resolve(profile.sourceUrl, serverBaseUrl, profile.sourceType)
    }

    val isMegaSource = remember(profile.sourceUrl) {
        app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(profile.sourceUrl)
    }
    val megaLocalServer = remember(isMegaSource) {
        if (isMegaSource) app.safeskip.player.cast.LocalCastMediaServer(context.applicationContext) else null
    }
    var effectiveStudioUrl by remember(resolved?.playableUrl, isMegaSource) {
        mutableStateOf(if (isMegaSource) "" else resolved?.playableUrl.orEmpty())
    }

    LaunchedEffect(profile.sourceUrl, isMegaSource) {
        if (isMegaSource && megaLocalServer != null) {
            statusBanner = "جارٍ تجهيز بث MEGA للاستوديو..."
            val served = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                megaLocalServer.startAndServeMega(profile.sourceUrl, loopbackOnly = true)
            }
            if (served != null) {
                effectiveStudioUrl = served.first
                statusBanner = "بث MEGA جاهز لتحديد الفترات ✓"
            } else {
                statusBanner = "تعذّر فتح رابط MEGA"
            }
        }
    }

    DisposableEffect(megaLocalServer) {
        onDispose { megaLocalServer?.stop() }
    }

    val exoPlayer = remember(effectiveStudioUrl, profile.httpHeaders) {
        val url = effectiveStudioUrl
        if (url.isBlank() || resolved?.isWebEmbed == true) null
        else ExoPlayerFactory.build(context, profile.httpHeaders).apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = false
        }
    }

    DisposableEffect(exoPlayer) {
        skipEngine.reset()
        onDispose { exoPlayer?.release() }
    }

    LaunchedEffect(exoPlayer, profile.intervals, previewSkipEnabled) {
        val player = exoPlayer ?: return@LaunchedEffect
        while (true) {
            isPlaying = player.isPlaying
            currentPosMs = player.currentPosition.coerceAtLeast(0L)
            if (player.isPlaying) {
                zoomWindowCenterMs = currentPosMs
            }
            val dur = player.duration
            if (dur > 0L && dur != durationMs) {
                durationMs = dur
                profile = profile.copy(durationSec = dur / 1000.0)
            }
            if (player.isPlaying && previewSkipEnabled) {
                skipEngine.evaluate(player, profile.intervals, true)
            }
            delay(50L)
        }
    }

    val maxZoom = remember(durationMs) {
        if (durationMs <= 4_000L) 8f
        else (durationMs.toFloat() / 4_000f).coerceIn(10f, 180f)
    }

    fun applyZoomFactor(factor: Float) {
        val next = (timelineZoom * factor).coerceIn(1f, maxZoom)
        if (timelineZoom <= 1.02f && next > 1.02f) {
            zoomWindowCenterMs = currentPosMs
        }
        timelineZoom = next
    }

    val safeDurationMs = durationMs.coerceAtLeast(2_000L)
    val minSpanMs = minOf(2_000L, safeDurationMs)
    val visibleSpanMs = (safeDurationMs.toFloat() / timelineZoom).toLong().coerceIn(minSpanMs, safeDurationMs)
    val windowStartMs = (zoomWindowCenterMs - visibleSpanMs / 2L)
        .coerceIn(0L, (safeDurationMs - visibleSpanMs).coerceAtLeast(0L))
    val windowEndMs = (windowStartMs + visibleSpanMs).coerceAtMost(safeDurationMs)

    val pickVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val guessedTitle = uri.lastPathSegment
                ?.substringAfterLast('/')
                ?.substringBeforeLast('.')
                ?: "فيديو محلي"
            profile = profile.copy(
                id = "vid_${System.currentTimeMillis()}",
                title = profile.title.ifBlank { guessedTitle },
                sourceType = SourceType.LOCAL,
                sourceUrl = uri.toString(),
            )
            currentPosMs = 0L
            durationMs = 0L
            timelineZoom = 1f
            zoomWindowCenterMs = 0L
            statusBanner = "تم تحميل الفيديو — اسحب بإصبعين للتكبير الدقيق"
        }
    }

    val openXmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val parsed = SafeSkipXmlParser.parse(stream)
                    profile = if (parsed.sourceUrl.isBlank() && profile.sourceUrl.isNotBlank()) {
                        profile.copy(settings = parsed.settings, intervals = parsed.intervals)
                    } else {
                        parsed
                    }
                    statusBanner = "تم فتح ملف XML (${parsed.intervals.size} فترة)"
                }
            } catch (e: Exception) {
                statusBanner = "تعذّر فتح XML: ${e.localizedMessage}"
            }
        }
    }

    val saveXmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/xml"),
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val xml = SafeSkipXmlSerializer.serialize(profile)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(xml.toByteArray(Charsets.UTF_8))
                }
                onSaveToLocalLibrary(profile)
                statusBanner = "تم حفظ ملف XML بنجاح ✓"
            } catch (e: Exception) {
                statusBanner = "فشل الحفظ: ${e.localizedMessage}"
            }
        }
    }

    fun triggerSaveXml() {
        val safeName = profile.title
            .ifBlank { "safeskip_${System.currentTimeMillis()}" }
            .replace(Regex("""[^\w\u0600-\u06FF-]+"""), "_")
            .take(40)
        saveXmlLauncher.launch("$safeName.xml")
    }

    fun seekBy(deltaMs: Long) {
        val player = exoPlayer ?: return
        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val target = (player.currentPosition + deltaMs).coerceIn(0L, maxDur)
        player.seekTo(target)
        currentPosMs = target
        zoomWindowCenterMs = target
    }

    fun seekAbsolute(targetMs: Long) {
        val player = exoPlayer ?: return
        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val target = targetMs.coerceIn(0L, maxDur)
        player.seekTo(target)
        currentPosMs = target
        if (target < windowStartMs || target > windowEndMs) {
            zoomWindowCenterMs = target
        }
    }

    fun commitDraftInterval() {
        val start = draftStartMs
        val end = draftEndMs
        if (start == null || end == null) {
            statusBanner = "حدّد البداية والنهاية أولاً"
            return
        }
        if (end <= start + 50L) {
            statusBanner = "النهاية يجب أن تكون بعد البداية"
            return
        }
        val newInterval = SkipInterval(
            id = editingIntervalId ?: "int_${System.currentTimeMillis()}",
            startSec = start / 1000.0,
            endSec = end / 1000.0,
            category = draftCategory,
            action = draftAction,
            label = draftLabel.trim().ifBlank { draftCategory.labelAr },
            severity = if (draftCategory == SkipCategory.SENSITIVE || draftCategory == SkipCategory.VIOLENCE) "high" else "medium",
            enabled = true,
        )
        val updated = if (editingIntervalId != null) {
            profile.intervals.map { if (it.id == editingIntervalId) newInterval else it }
        } else {
            profile.intervals + newInterval
        }.sortedBy { it.startSec }

        profile = profile.copy(intervals = updated)
        statusBanner = if (editingIntervalId != null) "تم تحديث الفترة" else "تمت إضافة الفترة ✓"
        editingIntervalId = null
        draftStartMs = null
        draftEndMs = null
        draftLabel = ""
    }

    fun shareXmlText() {
        val xml = SafeSkipXmlSerializer.serialize(profile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/xml"
            putExtra(Intent.EXTRA_SUBJECT, "${profile.title.ifBlank { "safeskip" }}.xml")
            putExtra(Intent.EXTRA_TEXT, xml)
        }
        context.startActivity(Intent.createChooser(intent, "مشاركة ملف XML"))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = profile.title.ifBlank { "استوديو XML" },
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SafeSkipSurface),
                actions = {
                    IconButton(onClick = { pickVideoLauncher.launch(arrayOf("video/*")) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "فيديو محلي", tint = SafeSkipTextPrimary)
                    }
                    if (profile.sourceUrl.isNotBlank()) {
                        IconButton(
                            onClick = {
                                onSaveToLocalLibrary(profile)
                                onTestInPlayer(profile)
                            },
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "تشغيل بالمشغّل", tint = SafeSkipTeal)
                        }
                    }
                    IconButton(onClick = { triggerSaveXml() }) {
                        Icon(Icons.Default.Save, contentDescription = "حفظ XML", tint = SafeSkipAmber)
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "المزيد")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            containerColor = SafeSkipElevated,
                        ) {
                            DropdownMenuItem(
                                text = { Text("رابط بث مباشر") },
                                leadingIcon = { Icon(Icons.Default.Link, null, tint = SafeSkipTeal) },
                                onClick = {
                                    showOverflowMenu = false
                                    showUrlDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("فتح ملف XML للتعديل") },
                                leadingIcon = { Icon(Icons.Default.UploadFile, null, tint = SafeSkipAmber) },
                                onClick = {
                                    showOverflowMenu = false
                                    openXmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*"))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("تعديل عنوان الفيديو") },
                                leadingIcon = { Icon(Icons.Default.Title, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showTitleDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("معاينة كود XML") },
                                leadingIcon = { Icon(Icons.Default.Code, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showXmlPreviewDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("مشاركة ملف XML") },
                                leadingIcon = { Icon(Icons.Default.Share, null, tint = SafeSkipTeal) },
                                onClick = {
                                    showOverflowMenu = false
                                    shareXmlText()
                                },
                            )
                        }
                    }
                },
            )
        },
        containerColor = SafeSkipBg,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (statusBanner != null) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SafeSkipElevated)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = statusBanner!!,
                            color = SafeSkipTeal,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            tint = SafeSkipTextSecondary,
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { statusBanner = null },
                        )
                    }
                }
            }

            // Compact Player + Pinch-to-Zoom Timeline + Transport Deck
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SafeSkipSurface)
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 16:9 Video Viewport (Pinch-to-Zoom enabled!)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black)
                            .pointerInput(maxZoom) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    if (zoom != 1f) applyZoomFactor(zoom)
                                    if (timelineZoom > 1.05f && abs(pan.x) > 1.5f) {
                                        val msPerPx = visibleSpanMs.toFloat() / size.width.toFloat().coerceAtLeast(1f)
                                        val deltaMs = (-pan.x * msPerPx).toLong()
                                        zoomWindowCenterMs = (zoomWindowCenterMs + deltaMs).coerceIn(0L, safeDurationMs)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (exoPlayer != null) {
                            AndroidView(
                                factory = { ctx ->
                                    PlayerView(ctx).apply {
                                        player = exoPlayer
                                        useController = false
                                    }
                                },
                                update = { it.player = exoPlayer },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    },
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SafeSkipElevated)
                                    .clickable { pickVideoLauncher.launch(arrayOf("video/*")) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = SafeSkipAmber, modifier = Modifier.size(20.dp))
                                Text("اختر فيديو للبدء", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        // Floating Timecode Pill
                        Text(
                            text = "${formatPreciseTimeMs(currentPosMs, hundredths = true)} / ${formatPreciseTimeMs(durationMs)}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = SafeSkipAmber,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xCC0D0F12))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )

                        // Floating Zoom Level Pill (tap to reset 1x)
                        if (timelineZoom > 1.05f) {
                            Text(
                                text = "${String.format(Locale.US, "%.1f", timelineZoom)}x",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0A1413),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(SafeSkipTeal)
                                    .clickable { timelineZoom = 1f }
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }

                    // Pinch-to-Zoom Sub-Second Visual Timeline
                    ZoomableSubSecondTimeline(
                        currentPosMs = currentPosMs,
                        windowStartMs = windowStartMs,
                        windowEndMs = windowEndMs,
                        intervals = profile.intervals,
                        draftStartMs = draftStartMs,
                        draftEndMs = draftEndMs,
                        onSeek = { seekAbsolute(it) },
                        onPinchZoom = { applyZoomFactor(it) },
                    )

                    // Single Unified Compact Control Strip (Transport + Zoom + Auto-Skip Preview)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CompactStepChip("-1ث") { seekBy(-1000L) }
                            CompactStepChip("-0.1", highlighted = true) { seekBy(-100L) }
                            FilledIconButton(
                                onClick = {
                                    exoPlayer?.let { p -> if (p.isPlaying) p.pause() else p.play() }
                                },
                                modifier = Modifier.size(38.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = SafeSkipAmber,
                                    contentColor = Color(0xFF111317),
                                ),
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "تشغيل/إيقاف",
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            CompactStepChip("+0.1", highlighted = true) { seekBy(100L) }
                            CompactStepChip("+1ث") { seekBy(1000L) }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            IconButton(onClick = { applyZoomFactor(0.6f) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.ZoomOut, contentDescription = "تصغير", modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { applyZoomFactor(1.75f) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.ZoomIn, contentDescription = "تكبير", modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = {
                                    previewSkipEnabled = !previewSkipEnabled
                                    statusBanner = if (previewSkipEnabled) "معاينة التخطي مفعّلة" else "معاينة التخطي متوقفة"
                                },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    Icons.Default.Shield,
                                    contentDescription = "معاينة التخطي",
                                    tint = if (previewSkipEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Ultra-Compact Marking & Quick-Add Card
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SafeSkipSurface)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Compact Dual In / Out Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompactMarkBox(
                            label = "البداية",
                            timeMs = draftStartMs,
                            accent = SafeSkipTeal,
                            onCapture = { draftStartMs = currentPosMs },
                            onNudge = { d ->
                                val next = ((draftStartMs ?: currentPosMs) + d).coerceAtLeast(0L)
                                draftStartMs = next
                                seekAbsolute(next)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        CompactMarkBox(
                            label = "النهاية",
                            timeMs = draftEndMs,
                            accent = SafeSkipAmber,
                            onCapture = { draftEndMs = currentPosMs },
                            onNudge = { d ->
                                val next = ((draftEndMs ?: currentPosMs) + d).coerceAtLeast(0L)
                                draftEndMs = next
                                seekAbsolute(next)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Compact Category Chips (horizontal)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        SkipCategory.entries.forEach { cat ->
                            val selected = draftCategory == cat
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Color(cat.colorHex).copy(alpha = 0.25f) else SafeSkipElevated)
                                    .border(
                                        1.dp,
                                        if (selected) Color(cat.colorHex) else Color.Transparent,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable { draftCategory = cat }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Color(cat.colorHex)),
                                )
                                Text(cat.labelAr, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }

                    // Action Pills (Skip / Blur / Mute)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SkipAction.entries.forEach { act ->
                            val selected = draftAction == act
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) SafeSkipAmber else SafeSkipElevated)
                                    .clickable { draftAction = act }
                                    .padding(vertical = 6.dp),
                            ) {
                                Text(
                                    text = act.labelAr,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color(0xFF111317) else SafeSkipTextPrimary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Inline Optional Label + Add / Save Button in ONE compact row!
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(SafeSkipBg)
                                .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (draftLabel.isEmpty()) {
                                Text("وصف مختصر (اختياري)", fontSize = 12.sp, color = SafeSkipTextSecondary)
                            }
                            BasicTextField(
                                value = draftLabel,
                                onValueChange = { draftLabel = it },
                                singleLine = true,
                                textStyle = TextStyle(color = SafeSkipTextPrimary, fontSize = 12.sp),
                                cursorBrush = SolidColor(SafeSkipAmber),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (editingIntervalId != null) {
                            IconButton(
                                onClick = {
                                    editingIntervalId = null
                                    draftStartMs = null
                                    draftEndMs = null
                                    draftLabel = ""
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "إلغاء", tint = SafeSkipTextSecondary)
                            }
                        }

                        Button(
                            onClick = { commitDraftInterval() },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (editingIntervalId != null) "حفظ" else "إضافة",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            // Intervals List (compact & scannable)
            if (profile.intervals.isNotEmpty()) {
                item {
                    Text(
                        text = "الفترات (${profile.intervals.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = SafeSkipTextSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                items(profile.intervals, key = { it.id }) { iv ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SafeSkipSurface)
                            .clickable {
                                previewSkipEnabled = true
                                seekAbsolute((iv.startMs - 2000L).coerceAtLeast(0L))
                                exoPlayer?.play()
                            }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(32.dp)
                                .background(Color(iv.category.colorHex), RoundedCornerShape(4.dp)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                iv.label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${formatPreciseTimeMs(iv.startMs, true)} → ${formatPreciseTimeMs(iv.endMs, true)} • ${iv.action.labelAr}",
                                fontSize = 11.sp,
                                color = SafeSkipTextSecondary,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        IconButton(
                            onClick = {
                                editingIntervalId = iv.id
                                draftStartMs = iv.startMs
                                draftEndMs = iv.endMs
                                draftCategory = iv.category
                                draftAction = iv.action
                                draftLabel = iv.label
                                zoomWindowCenterMs = iv.startMs
                                seekAbsolute(iv.startMs)
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "تعديل", tint = SafeSkipAmber, modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = {
                                profile = profile.copy(intervals = profile.intervals.filterNot { it.id == iv.id })
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "حذف", tint = SafeSkipDanger, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showUrlDialog) {
        var inputUrl by remember { mutableStateOf(profile.sourceUrl) }
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("رابط فيديو مباشر") },
            text = {
                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = { inputUrl = it },
                    label = { Text("MP4 / HLS (.m3u8)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val url = inputUrl.trim()
                        if (url.isNotEmpty()) {
                            val res = SourceResolver.resolve(url, serverBaseUrl)
                            profile = profile.copy(sourceType = res.sourceType, sourceUrl = url)
                            timelineZoom = 1f
                            showUrlDialog = false
                        }
                    },
                ) { Text("تحميل") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("إلغاء") }
            },
        )
    }

    if (showTitleDialog) {
        var draftTitle by remember { mutableStateOf(profile.title) }
        AlertDialog(
            onDismissRequest = { showTitleDialog = false },
            title = { Text("عنوان الفيديو") },
            text = {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        profile = profile.copy(title = draftTitle.trim())
                        showTitleDialog = false
                    },
                ) { Text("حفظ") }
            },
            dismissButton = {
                TextButton(onClick = { showTitleDialog = false }) { Text("إلغاء") }
            },
        )
    }

    if (showXmlPreviewDialog) {
        val xmlText = remember(profile) { SafeSkipXmlSerializer.serialize(profile) }
        AlertDialog(
            onDismissRequest = { showXmlPreviewDialog = false },
            title = { Text("كود SafeSkip XML v1.0") },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .background(SafeSkipBg, RoundedCornerShape(8.dp))
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        text = xmlText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = SafeSkipTextPrimary,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("SafeSkip XML", xmlText))
                        statusBanner = "تم نسخ XML ✓"
                        showXmlPreviewDialog = false
                    },
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("نسخ")
                }
            },
            dismissButton = {
                TextButton(onClick = { showXmlPreviewDialog = false }) { Text("إغلاق") }
            },
        )
    }
}

@Composable
private fun ZoomableSubSecondTimeline(
    currentPosMs: Long,
    windowStartMs: Long,
    windowEndMs: Long,
    intervals: List<SkipInterval>,
    draftStartMs: Long?,
    draftEndMs: Long?,
    onSeek: (Long) -> Unit,
    onPinchZoom: (Float) -> Unit,
) {
    val spanMs = (windowEndMs - windowStartMs).coerceAtLeast(500L)

    val majorStepMs: Long = when {
        spanMs <= 4_500L -> 500L
        spanMs <= 12_000L -> 1_000L
        spanMs <= 35_000L -> 5_000L
        spanMs <= 120_000L -> 15_000L
        spanMs <= 400_000L -> 30_000L
        else -> 60_000L
    }
    val subDivisions = when (majorStepMs) {
        500L -> 5
        1_000L -> 5
        5_000L -> 5
        else -> 4
    }
    val minorStepMs = (majorStepMs / subDivisions).coerceAtLeast(100L)

    val labelPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.parseColor("#A1A8B5")
            textSize = 24f
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(SafeSkipBg)
            .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(8.dp))
            .pointerInput(windowStartMs, spanMs) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) onPinchZoom(zoom)
                }
            }
            .pointerInput(windowStartMs, spanMs) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeek(windowStartMs + (frac * spanMs).toLong())
                }
            }
            .pointerInput(windowStartMs, spanMs) {
                detectHorizontalDragGestures { change, _ ->
                    val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeek(windowStartMs + (frac * spanMs).toLong())
                }
            }
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val rulerBottomY = h * 0.44f
            val trackTopY = h * 0.52f
            val trackHeight = h * 0.36f

            fun msToX(ms: Long): Float = ((ms - windowStartMs).toFloat() / spanMs.toFloat()) * w

            val firstMinor = (floor(windowStartMs.toDouble() / minorStepMs).toLong()) * minorStepMs
            val lastMinor = (ceil(windowEndMs.toDouble() / minorStepMs).toLong()) * minorStepMs
            var tick = firstMinor
            while (tick <= lastMinor) {
                if (tick in windowStartMs..windowEndMs) {
                    val x = msToX(tick)
                    val isMajor = tick % majorStepMs == 0L
                    drawLine(
                        color = if (isMajor) Color(0xAAFFFFFF) else Color(0x44FFFFFF),
                        start = Offset(x, if (isMajor) rulerBottomY - 10f else rulerBottomY - 5f),
                        end = Offset(x, rulerBottomY),
                        strokeWidth = if (isMajor) 1.8f else 1.1f,
                    )
                    if (isMajor && x in 26f..(w - 26f)) {
                        val showTenths = majorStepMs < 1_000L
                        drawContext.canvas.nativeCanvas.drawText(
                            formatPreciseTimeMs(tick, hundredths = false).let {
                                if (showTenths) it else it.substringBefore('.')
                            },
                            x,
                            rulerBottomY - 14f,
                            labelPaint,
                        )
                    }
                }
                tick += minorStepMs
            }

            drawRoundRect(
                color = Color(0xFF232833),
                topLeft = Offset(0f, trackTopY),
                size = Size(w, trackHeight),
                cornerRadius = CornerRadius(6f, 6f),
            )

            val progX = msToX(currentPosMs).coerceIn(0f, w)
            drawRoundRect(
                color = Color(0x44FFFFFF),
                topLeft = Offset(0f, trackTopY),
                size = Size(progX, trackHeight),
                cornerRadius = CornerRadius(6f, 6f),
            )

            for (iv in intervals) {
                if (iv.endMs < windowStartMs || iv.startMs > windowEndMs) continue
                val maxStart = (w - 4f).coerceAtLeast(0f)
                val sx = msToX(iv.startMs).coerceIn(0f, maxStart)
                val ex = msToX(iv.endMs).coerceIn(sx, w).coerceAtLeast((sx + 4f).coerceAtMost(w))
                drawRoundRect(
                    color = Color(iv.category.colorHex).copy(alpha = if (iv.enabled) 0.9f else 0.3f),
                    topLeft = Offset(sx, trackTopY - 2f),
                    size = Size((ex - sx).coerceAtLeast(2f), trackHeight + 4f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }

            if (draftStartMs != null) {
                val endVal = draftEndMs?.takeIf { it > draftStartMs } ?: (draftStartMs + minorStepMs)
                if (endVal >= windowStartMs && draftStartMs <= windowEndMs) {
                    val maxStart = (w - 5f).coerceAtLeast(0f)
                    val sx = msToX(draftStartMs).coerceIn(0f, maxStart)
                    val ex = msToX(endVal).coerceIn(sx, w).coerceAtLeast((sx + 5f).coerceAtMost(w))
                    drawRoundRect(
                        color = SafeSkipAmber.copy(alpha = 0.55f),
                        topLeft = Offset(sx, trackTopY - 3f),
                        size = Size((ex - sx).coerceAtLeast(2f), trackHeight + 6f),
                        cornerRadius = CornerRadius(4f, 4f),
                    )
                    drawLine(SafeSkipTeal, Offset(sx, rulerBottomY), Offset(sx, h), strokeWidth = 2.5f)
                    if (draftEndMs != null && draftEndMs > draftStartMs) {
                        drawLine(SafeSkipAmber, Offset(ex, rulerBottomY), Offset(ex, h), strokeWidth = 2.5f)
                    }
                }
            }

            if (currentPosMs in windowStartMs..windowEndMs) {
                drawLine(SafeSkipAmber, Offset(progX, 0f), Offset(progX, h), strokeWidth = 2.5f)
                drawCircle(SafeSkipAmber, radius = 6f, center = Offset(progX, trackTopY + trackHeight / 2f))
            }
        }
    }
}

@Composable
private fun CompactStepChip(
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        color = if (highlighted) SafeSkipAmber else SafeSkipTextPrimary,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (highlighted) Color(0x22F59E0B) else SafeSkipElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 7.dp),
    )
}

@Composable
private fun CompactMarkBox(
    label: String,
    timeMs: Long?,
    accent: Color,
    onCapture: () -> Unit,
    onNudge: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(SafeSkipElevated)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 11.sp, color = accent, fontWeight = FontWeight.Bold)
            Text(
                text = if (timeMs != null) formatPreciseTimeMs(timeMs, hundredths = true) else "--:--.--",
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = SafeSkipTextPrimary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(accent)
                    .clickable(onClick = onCapture)
                    .padding(vertical = 5.dp),
            ) {
                Text("التقاط", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111317))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(SafeSkipSurface)
                    .clickable { onNudge(-100L) }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
            ) {
                Text("-", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(SafeSkipSurface)
                    .clickable { onNudge(100L) }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
            ) {
                Text("+", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
