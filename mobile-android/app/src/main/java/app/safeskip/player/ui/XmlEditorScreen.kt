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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipAction
import app.safeskip.player.model.SkipCategory
import app.safeskip.player.model.SkipInterval
import app.safeskip.player.model.SourceType
import app.safeskip.player.player.SkipEngine
import app.safeskip.player.player.SourceResolver
import app.safeskip.player.xml.SafeSkipXmlParser
import app.safeskip.player.xml.SafeSkipXmlSerializer
import kotlinx.coroutines.delay
import java.util.Locale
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

    // Pinch-to-Zoom Timeline state (1x = full video, up to 40x = sub-second 0.1s ruler)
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
    var showUrlDialog by remember { mutableStateOf(false) }
    var showXmlPreviewDialog by remember { mutableStateOf(false) }

    val skipEngine = remember { SkipEngine() }

    val resolved = remember(profile.sourceUrl, serverBaseUrl, profile.sourceType) {
        if (profile.sourceUrl.isBlank()) null
        else SourceResolver.resolve(profile.sourceUrl, serverBaseUrl, profile.sourceType)
    }

    val exoPlayer = remember(resolved?.playableUrl, profile.httpHeaders) {
        val url = resolved?.playableUrl
        if (url.isNullOrBlank() || resolved.isWebEmbed) null
        else app.safeskip.player.player.ExoPlayerFactory.build(context, profile.httpHeaders).apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = false
        }
    }

    DisposableEffect(exoPlayer) {
        skipEngine.reset()
        onDispose {
            exoPlayer?.release()
        }
    }

    // Track live playback position + keep zoomed window centered on playhead when playing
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

    // Max zoom scales dynamically so even long 2-hour movies can zoom down to a 4-second sub-second view!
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

    // Compute visible timeline window [windowStartMs, windowEndMs] safely (never empty range!)
    val safeDurationMs = durationMs.coerceAtLeast(2_000L)
    val minSpanMs = minOf(2_000L, safeDurationMs)
    val visibleSpanMs = (safeDurationMs.toFloat() / timelineZoom).toLong().coerceIn(minSpanMs, safeDurationMs)
    val windowStartMs = (zoomWindowCenterMs - visibleSpanMs / 2L)
        .coerceIn(0L, (safeDurationMs - visibleSpanMs).coerceAtLeast(0L))
    val windowEndMs = (windowStartMs + visibleSpanMs).coerceAtMost(safeDurationMs)

    // SAF: Pick local video file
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
            statusBanner = "تم تحميل الفيديو — اسحب بإصبعين على المشغّل أو الشريط لتكبير أجزاء الثانية."
        }
    }

    // SAF: Open existing XML to edit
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
                    statusBanner = "تم فتح ملف XML (${parsed.intervals.size} فترة) للتعديل."
                }
            } catch (e: Exception) {
                statusBanner = "تعذّر فتح ملف XML: ${e.localizedMessage}"
            }
        }
    }

    // SAF: Save generated XML file locally to device storage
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
                statusBanner = "تم حفظ ملف XML بنجاح في جهازك!"
            } catch (e: Exception) {
                statusBanner = "فشل حفظ ملف XML: ${e.localizedMessage}"
            }
        }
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
            statusBanner = "يرجى تحديد نقطة البداية والنهاية أولاً."
            return
        }
        if (end <= start + 50L) {
            statusBanner = "وقت النهاية يجب أن يكون أكبر من وقت البداية."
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
        statusBanner = if (editingIntervalId != null) "تم تحديث الفترة الزمنية." else "تمت إضافة الفترة إلى ملف XML."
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
        context.startActivity(Intent.createChooser(intent, "مشاركة ملف SafeSkip XML"))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("استوديو XML الدقيق", fontWeight = FontWeight.Bold)
                        Text(
                            "اسحب بإصبعين لتمديد الشريط وعرض أجزاء الثانية",
                            style = MaterialTheme.typography.labelSmall,
                            color = SafeSkipTextSecondary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SafeSkipSurface),
                actions = {
                    IconButton(onClick = { showXmlPreviewDialog = true }) {
                        Icon(Icons.Default.Code, contentDescription = "معاينة XML", tint = SafeSkipTextPrimary)
                    }
                    IconButton(onClick = { shareXmlText() }) {
                        Icon(Icons.Default.Share, contentDescription = "مشاركة XML", tint = SafeSkipTeal)
                    }
                    IconButton(
                        onClick = {
                            val safeName = profile.title
                                .ifBlank { "safeskip_${System.currentTimeMillis()}" }
                                .replace(Regex("""[^\w\u0600-\u06FF-]+"""), "_")
                                .take(40)
                            saveXmlLauncher.launch("$safeName.xml")
                        },
                    ) {
                        Icon(Icons.Default.Save, contentDescription = "حفظ XML", tint = SafeSkipAmber)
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
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top Source Action Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StudioSourcePill(
                        icon = Icons.Default.FolderOpen,
                        label = "فيديو محلي",
                        accent = SafeSkipAmber,
                        onClick = { pickVideoLauncher.launch(arrayOf("video/*")) },
                        modifier = Modifier.weight(1f),
                    )
                    StudioSourcePill(
                        icon = Icons.Default.Link,
                        label = "رابط بث",
                        accent = SafeSkipTeal,
                        onClick = { showUrlDialog = true },
                        modifier = Modifier.weight(1f),
                    )
                    StudioSourcePill(
                        icon = Icons.Default.UploadFile,
                        label = "فتح XML",
                        accent = SafeSkipTextPrimary,
                        onClick = { openXmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (statusBanner != null) {
                item {
                    Surface(
                        color = SafeSkipElevated,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = statusBanner!!,
                            color = SafeSkipTeal,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            // Cinema Video Viewport + Pinch-to-Zoom Sub-Second Timeline Deck
            item {
                Surface(
                    color = SafeSkipSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Video Player Viewport — supports TWO-FINGER PINCH to expand the timeline!
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black)
                                .pointerInput(maxZoom) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        if (zoom != 1f) {
                                            applyZoomFactor(zoom)
                                        }
                                        if (timelineZoom > 1.05f && kotlin.math.abs(pan.x) > 1.5f) {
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
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(16.dp),
                                ) {
                                    Icon(Icons.Default.ContentCut, contentDescription = null, tint = SafeSkipAmber, modifier = Modifier.size(36.dp))
                                    Text(
                                        "اختر فيديو محلياً أو رابط بث للبدء",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SafeSkipTextSecondary,
                                    )
                                }
                            }

                            // Floating Live Millisecond Timecode Badge on Player
                            Surface(
                                color = Color(0xCC0D0F12),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(8.dp),
                            ) {
                                Text(
                                    text = "${formatPreciseTimeMs(currentPosMs, hundredths = true)} / ${formatPreciseTimeMs(durationMs)}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SafeSkipAmber,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }

                            // Floating Zoom Indicator Badge
                            if (timelineZoom > 1.05f) {
                                Surface(
                                    color = Color(0xCC14B8A6),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(8.dp)
                                        .clickable { timelineZoom = 1f },
                                ) {
                                    Text(
                                        text = "تمديد ${String.format(Locale.US, "%.1f", timelineZoom)}x • نافذة ${String.format(Locale.US, "%.1f", visibleSpanMs / 1000f)}ث",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF0A1413),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }

                        // Zoom Control Bar + Sub-second Precision Indicator
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                FilledTonalIconButton(
                                    onClick = { applyZoomFactor(0.6f) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Default.ZoomOut, contentDescription = "تصغير الشريط", modifier = Modifier.size(16.dp))
                                }
                                Surface(
                                    color = if (timelineZoom > 1.05f) Color(0x3314B8A6) else SafeSkipElevated,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable {
                                        timelineZoom = if (timelineZoom > 1.05f) 1f else (maxZoom * 0.25f).coerceAtLeast(4f)
                                        zoomWindowCenterMs = currentPosMs
                                    },
                                ) {
                                    Text(
                                        text = if (timelineZoom <= 1.05f) "1x (كامل)" else "${String.format(Locale.US, "%.1f", timelineZoom)}x",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (timelineZoom > 1.05f) SafeSkipTeal else SafeSkipTextPrimary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    )
                                }
                                FilledTonalIconButton(
                                    onClick = { applyZoomFactor(1.75f) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Default.ZoomIn, contentDescription = "تمديد الشريط لأجزاء الثانية", modifier = Modifier.size(16.dp))
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (previewSkipEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text("معاينة التخطي", style = MaterialTheme.typography.labelSmall)
                                Switch(
                                    checked = previewSkipEnabled,
                                    onCheckedChange = { previewSkipEnabled = it },
                                )
                            }
                        }

                        // Pinch-to-Zoom Sub-Second Visual Timeline with Dynamic Time Ruler
                        ZoomableSubSecondTimeline(
                            currentPosMs = currentPosMs,
                            windowStartMs = windowStartMs,
                            windowEndMs = windowEndMs,
                            durationMs = safeDurationMs,
                            intervals = profile.intervals,
                            draftStartMs = draftStartMs,
                            draftEndMs = draftEndMs,
                            onSeek = { seekAbsolute(it) },
                            onPinchZoom = { factor -> applyZoomFactor(factor) },
                        )

                        // Ergonomic Transport & 0.1s Frame-Step Deck
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PrecisionStepButton("-1ث") { seekBy(-1000L) }
                            PrecisionStepButton("-0.1ث", highlighted = true) { seekBy(-100L) }
                            FilledIconButton(
                                onClick = {
                                    exoPlayer?.let { p ->
                                        if (p.isPlaying) p.pause() else p.play()
                                    }
                                },
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = SafeSkipAmber,
                                    contentColor = Color(0xFF111317),
                                ),
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "تشغيل/إيقاف",
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            PrecisionStepButton("+0.1ث", highlighted = true) { seekBy(100L) }
                            PrecisionStepButton("+1ث") { seekBy(1000L) }
                        }
                    }
                }
            }

            // Improved Interval Marking & Quick Selection Card
            item {
                Surface(
                    color = SafeSkipSurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (editingIntervalId != null) "تعديل الفترة المحددة" else "تحديد فترة غير مرغوبة",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            if (draftStartMs != null && draftEndMs != null && draftEndMs!! > draftStartMs!!) {
                                val spanSec = (draftEndMs!! - draftStartMs!!) / 1000.0
                                Surface(
                                    color = Color(0x28F59E0B),
                                    shape = RoundedCornerShape(50),
                                ) {
                                    Text(
                                        text = "المدة: ${String.format(Locale.US, "%.2f", spanSec)} ث",
                                        color = SafeSkipAmber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }

                        // Hero Mark IN & Mark OUT Cards with 0.1s micro-steppers
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MarkPointCard(
                                label = "نقطة البداية [In]",
                                timeMs = draftStartMs,
                                accentColor = SafeSkipTeal,
                                onCapture = { draftStartMs = currentPosMs },
                                onAdjust = { delta ->
                                    val base = draftStartMs ?: currentPosMs
                                    val next = (base + delta).coerceAtLeast(0L)
                                    draftStartMs = next
                                    seekAbsolute(next)
                                },
                                modifier = Modifier.weight(1f),
                            )
                            MarkPointCard(
                                label = "نقطة النهاية [Out]",
                                timeMs = draftEndMs,
                                accentColor = SafeSkipAmber,
                                onCapture = { draftEndMs = currentPosMs },
                                onAdjust = { delta ->
                                    val base = draftEndMs ?: currentPosMs
                                    val next = (base + delta).coerceAtLeast(0L)
                                    draftEndMs = next
                                    seekAbsolute(next)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        // Quick Duration Presets
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("مدة سريعة:", style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)
                            listOf(3, 5, 10, 15, 30, 60).forEach { sec ->
                                AssistChip(
                                    onClick = {
                                        val start = draftStartMs ?: currentPosMs
                                        draftStartMs = start
                                        draftEndMs = start + sec * 1000L
                                    },
                                    label = { Text("+${sec}ث", fontSize = 12.sp) },
                                )
                            }
                        }

                        // Category Chips
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SkipCategory.entries.forEach { cat ->
                                FilterChip(
                                    selected = draftCategory == cat,
                                    onClick = { draftCategory = cat },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(Color(cat.colorHex)),
                                        )
                                    },
                                    label = { Text(cat.labelAr, fontSize = 12.sp) },
                                )
                            }
                        }

                        // Action Selector (Skip / Blur / Mute)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SkipAction.entries.forEach { act ->
                                FilterChip(
                                    selected = draftAction == act,
                                    onClick = { draftAction = act },
                                    label = { Text(act.labelAr, fontSize = 12.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = draftLabel,
                                onValueChange = { draftLabel = it },
                                label = { Text("وصف الفترة (اختياري)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (editingIntervalId != null) {
                                OutlinedButton(
                                    onClick = {
                                        editingIntervalId = null
                                        draftStartMs = null
                                        draftEndMs = null
                                        draftLabel = ""
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                ) { Text("إلغاء") }
                            }
                            Button(
                                onClick = { commitDraftInterval() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(vertical = 12.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (editingIntervalId != null) "حفظ التعديل" else "إضافة الفترة إلى ملف XML",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // Video Title & Export Summary
            item {
                OutlinedTextField(
                    value = profile.title,
                    onValueChange = { profile = profile.copy(title = it) },
                    label = { Text("اسم الفيديو في ملف XML") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                )
            }

            // Marked Intervals Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "الفترات المسجّلة (${profile.intervals.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (profile.sourceUrl.isNotBlank()) {
                        FilledTonalButton(
                            onClick = {
                                onSaveToLocalLibrary(profile)
                                onTestInPlayer(profile)
                            },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("تشغيل بالمشغّل")
                        }
                    }
                }
            }

            if (profile.intervals.isEmpty()) {
                item {
                    Surface(
                        color = SafeSkipSurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "اسحب بإصبعين على المشغّل أو الشريط الزمني لعرض أجزاء الثانية، ثم اضغط «نقطة البداية» و«نقطة النهاية».",
                            style = MaterialTheme.typography.bodySmall,
                            color = SafeSkipTextSecondary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(profile.intervals, key = { it.id }) { iv ->
                    Surface(
                        color = SafeSkipSurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                previewSkipEnabled = true
                                seekAbsolute((iv.startMs - 2000L).coerceAtLeast(0L))
                                exoPlayer?.play()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(42.dp)
                                    .background(Color(iv.category.colorHex), RoundedCornerShape(4.dp)),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    iv.label,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${formatPreciseTimeMs(iv.startMs, hundredths = true)} → ${formatPreciseTimeMs(iv.endMs, hundredths = true)} • ${iv.action.labelAr}",
                                    style = MaterialTheme.typography.labelSmall,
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
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "تعديل", tint = SafeSkipAmber, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    profile = profile.copy(
                                        intervals = profile.intervals.filterNot { it.id == iv.id },
                                    )
                                },
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف", tint = SafeSkipDanger, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // Bottom Save XML CTA
            item {
                Button(
                    onClick = {
                        val safeName = profile.title
                            .ifBlank { "safeskip_${System.currentTimeMillis()}" }
                            .replace(Regex("""[^\w\u0600-\u06FF-]+"""), "_")
                            .take(40)
                        saveXmlLauncher.launch("$safeName.xml")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 14.dp),
                ) {
                    Icon(Icons.Default.Save, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("تصدير وحفظ ملف XML على الجهاز", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // URL Dialog
    if (showUrlDialog) {
        var inputUrl by remember { mutableStateOf(profile.sourceUrl) }
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("إدخال رابط فيديو مباشر / بث") },
            text = {
                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = { inputUrl = it },
                    label = { Text("رابط MP4 / HLS (.m3u8) / Google Drive") },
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
                            profile = profile.copy(
                                sourceType = res.sourceType,
                                sourceUrl = url,
                            )
                            timelineZoom = 1f
                            showUrlDialog = false
                            statusBanner = "تم تحميل الرابط — اسحب بإصبعين لتكبير الشريط الزمني."
                        }
                    },
                ) { Text("تحميل") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("إلغاء") }
            },
        )
    }

    // XML Live Code Preview Dialog
    if (showXmlPreviewDialog) {
        val xmlText = remember(profile) { SafeSkipXmlSerializer.serialize(profile) }
        AlertDialog(
            onDismissRequest = { showXmlPreviewDialog = false },
            title = { Text("معاينة ملف SafeSkip XML v1.0") },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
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
                        statusBanner = "تم نسخ كود XML إلى الحافظة."
                        showXmlPreviewDialog = false
                    },
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("نسخ")
                }
            },
            dismissButton = {
                TextButton(onClick = { showXmlPreviewDialog = false }) { Text("إغلاق") }
            },
        )
    }
}

/**
 * Pinch-to-Zoom Timeline with Dynamic Sub-Second Ruler (0.1s / 0.5s / 1s / 5s / 10s / 30s).
 * Supports both two-finger pinch zoom directly on the track and single-finger tap/drag scrubbing.
 */
@Composable
private fun ZoomableSubSecondTimeline(
    currentPosMs: Long,
    windowStartMs: Long,
    windowEndMs: Long,
    durationMs: Long,
    intervals: List<SkipInterval>,
    draftStartMs: Long?,
    draftEndMs: Long?,
    onSeek: (Long) -> Unit,
    onPinchZoom: (Float) -> Unit,
) {
    val spanMs = (windowEndMs - windowStartMs).coerceAtLeast(500L)

    // Choose crisp ruler step dynamically based on visible window span
    val majorStepMs: Long = when {
        spanMs <= 4_500L -> 500L      // 0.5s major, 0.1s sub-ticks!
        spanMs <= 12_000L -> 1_000L   // 1s major, 0.2s sub-ticks!
        spanMs <= 35_000L -> 5_000L   // 5s major, 1s sub-ticks
        spanMs <= 120_000L -> 15_000L // 15s major
        spanMs <= 400_000L -> 30_000L // 30s major
        else -> 60_000L               // 1m major
    }
    val subDivisions = when (majorStepMs) {
        500L -> 5   // 100ms (0.1s) sub-ticks!
        1_000L -> 5 // 200ms (0.2s) sub-ticks!
        5_000L -> 5 // 1s sub-ticks
        else -> 4
    }
    val minorStepMs = (majorStepMs / subDivisions).coerceAtLeast(100L)

    val labelPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.parseColor("#A1A8B5")
            textSize = 26f
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SafeSkipBg)
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(10.dp))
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
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val rulerBottomY = h * 0.44f
            val trackTopY = h * 0.52f
            val trackHeight = h * 0.36f

            fun msToX(ms: Long): Float = ((ms - windowStartMs).toFloat() / spanMs.toFloat()) * w

            // Draw minor & major sub-second ruler ticks
            val firstMinor = (floor(windowStartMs.toDouble() / minorStepMs).toLong()) * minorStepMs
            val lastMinor = (ceil(windowEndMs.toDouble() / minorStepMs).toLong()) * minorStepMs
            var tick = firstMinor
            while (tick <= lastMinor) {
                if (tick in windowStartMs..windowEndMs) {
                    val x = msToX(tick)
                    val isMajor = tick % majorStepMs == 0L
                    drawLine(
                        color = if (isMajor) Color(0xAAFFFFFF) else Color(0x44FFFFFF),
                        start = Offset(x, if (isMajor) rulerBottomY - 12f else rulerBottomY - 6f),
                        end = Offset(x, rulerBottomY),
                        strokeWidth = if (isMajor) 2f else 1.2f,
                    )
                    if (isMajor && x in 28f..(w - 28f)) {
                        val showTenths = majorStepMs < 1_000L
                        drawContext.canvas.nativeCanvas.drawText(
                            formatPreciseTimeMs(tick, hundredths = false).let {
                                if (showTenths) it else it.substringBefore('.')
                            },
                            x,
                            rulerBottomY - 16f,
                            labelPaint,
                        )
                    }
                }
                tick += minorStepMs
            }

            // Track background
            drawRoundRect(
                color = Color(0xFF232833),
                topLeft = Offset(0f, trackTopY),
                size = Size(w, trackHeight),
                cornerRadius = CornerRadius(8f, 8f),
            )

            // Playback progress within visible window
            val progX = msToX(currentPosMs).coerceIn(0f, w)
            drawRoundRect(
                color = Color(0x44FFFFFF),
                topLeft = Offset(0f, trackTopY),
                size = Size(progX, trackHeight),
                cornerRadius = CornerRadius(8f, 8f),
            )

            // Saved intervals clipped to visible window
            for (iv in intervals) {
                if (iv.endMs < windowStartMs || iv.startMs > windowEndMs) continue
                val maxStart = (w - 4f).coerceAtLeast(0f)
                val sx = msToX(iv.startMs).coerceIn(0f, maxStart)
                val ex = msToX(iv.endMs).coerceIn(sx, w).coerceAtLeast((sx + 4f).coerceAtMost(w))
                drawRoundRect(
                    color = Color(iv.category.colorHex).copy(alpha = if (iv.enabled) 0.9f else 0.3f),
                    topLeft = Offset(sx, trackTopY - 2f),
                    size = Size((ex - sx).coerceAtLeast(2f), trackHeight + 4f),
                    cornerRadius = CornerRadius(5f, 5f),
                )
            }

            // Active Draft In → Out highlight
            if (draftStartMs != null) {
                val endVal = draftEndMs?.takeIf { it > draftStartMs } ?: (draftStartMs + minorStepMs)
                if (endVal >= windowStartMs && draftStartMs <= windowEndMs) {
                    val maxStart = (w - 5f).coerceAtLeast(0f)
                    val sx = msToX(draftStartMs).coerceIn(0f, maxStart)
                    val ex = msToX(endVal).coerceIn(sx, w).coerceAtLeast((sx + 5f).coerceAtMost(w))
                    drawRoundRect(
                        color = SafeSkipAmber.copy(alpha = 0.55f),
                        topLeft = Offset(sx, trackTopY - 4f),
                        size = Size((ex - sx).coerceAtLeast(2f), trackHeight + 8f),
                        cornerRadius = CornerRadius(5f, 5f),
                    )
                    // Start & End vertical pins
                    drawLine(SafeSkipTeal, Offset(sx, rulerBottomY), Offset(sx, h), strokeWidth = 3f)
                    if (draftEndMs != null && draftEndMs > draftStartMs) {
                        drawLine(SafeSkipAmber, Offset(ex, rulerBottomY), Offset(ex, h), strokeWidth = 3f)
                    }
                }
            }

            // Playhead vertical needle across ruler and track
            if (currentPosMs in windowStartMs..windowEndMs) {
                drawLine(
                    color = SafeSkipAmber,
                    start = Offset(progX, 0f),
                    end = Offset(progX, h),
                    strokeWidth = 3f,
                )
                drawCircle(
                    color = SafeSkipAmber,
                    radius = 7f,
                    center = Offset(progX, trackTopY + trackHeight / 2f),
                )
            }
        }
    }
}

@Composable
private fun StudioSourcePill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = SafeSkipSurface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, Color(0x18FFFFFF), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun PrecisionStepButton(
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        color = if (highlighted) Color(0x24F59E0B) else SafeSkipElevated,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = if (highlighted) SafeSkipAmber else SafeSkipTextPrimary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun MarkPointCard(
    label: String,
    timeMs: Long?,
    accentColor: Color,
    onCapture: () -> Unit,
    onAdjust: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SafeSkipElevated)
            .border(1.dp, accentColor.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = accentColor, fontWeight = FontWeight.Bold)
        Text(
            text = if (timeMs != null) formatPreciseTimeMs(timeMs, hundredths = true) else "--:--.--",
            fontFamily = FontFamily.Monospace,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = SafeSkipTextPrimary,
        )
        Button(
            onClick = onCapture,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color(0xFF111317)),
        ) {
            Text("التقاط الآن", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedButton(
                onClick = { onAdjust(-100L) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp),
                shape = RoundedCornerShape(6.dp),
            ) { Text("-0.1ث", fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
            OutlinedButton(
                onClick = { onAdjust(100L) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp),
                shape = RoundedCornerShape(6.dp),
            ) { Text("+0.1ث", fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
        }
    }
}
