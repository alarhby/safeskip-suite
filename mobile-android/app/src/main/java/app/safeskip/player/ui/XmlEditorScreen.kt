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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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

private fun formatPreciseTimeMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val tenths = (safe % 1000L) / 100L
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0) {
        String.format(Locale.US, "%02d:%02d:%02d.%d", hrs, mins, secs, tenths)
    } else {
        String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths)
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

    val exoPlayer = remember(resolved?.playableUrl) {
        val url = resolved?.playableUrl
        if (url.isNullOrBlank() || resolved.isWebEmbed) null
        else ExoPlayer.Builder(context).build().apply {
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

    // Track live playback position + optional preview auto-skip
    LaunchedEffect(exoPlayer, profile.intervals, previewSkipEnabled) {
        val player = exoPlayer ?: return@LaunchedEffect
        while (true) {
            isPlaying = player.isPlaying
            currentPosMs = player.currentPosition.coerceAtLeast(0L)
            val dur = player.duration
            if (dur > 0L && dur != durationMs) {
                durationMs = dur
                profile = profile.copy(durationSec = dur / 1000.0)
            }
            if (player.isPlaying && previewSkipEnabled) {
                skipEngine.evaluate(player, profile.intervals, true)
            }
            delay(60L)
        }
    }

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
            statusBanner = "تم تحميل الفيديو المحلي — يمكنك البدء بتحديد الفترات."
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
    }

    fun seekAbsolute(targetMs: Long) {
        val player = exoPlayer ?: return
        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val target = targetMs.coerceIn(0L, maxDur)
        player.seekTo(target)
        currentPosMs = target
    }

    fun commitDraftInterval() {
        val start = draftStartMs
        val end = draftEndMs
        if (start == null || end == null) {
            statusBanner = "يرجى تحديد وقت البداية والنهاية أولاً."
            return
        }
        if (end <= start + 100L) {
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
                        Text("استوديو إنشاء ملفات XML", fontWeight = FontWeight.Bold)
                        Text(
                            "تحديد فترات التخطي وتصدير XML محلياً",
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
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Source picker strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = { pickVideoLauncher.launch(arrayOf("video/*")) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("فيديو محلي", maxLines = 1, fontSize = 12.sp)
                    }
                    FilledTonalButton(
                        onClick = { showUrlDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("رابط بث", maxLines = 1, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { openXmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*")) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تعديل XML", maxLines = 1, fontSize = 12.sp)
                    }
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

            // Video Title input
            item {
                OutlinedTextField(
                    value = profile.title,
                    onValueChange = { profile = profile.copy(title = it) },
                    label = { Text("عنوان الفيديو في ملف XML") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                )
            }

            // Video Preview Viewport + Interactive Visual Timeline + Frame Steppers
            item {
                Surface(
                    color = SafeSkipSurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black),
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
                                    Icon(Icons.Default.ContentCut, contentDescription = null, tint = SafeSkipAmber, modifier = Modifier.size(34.dp))
                                    Text(
                                        "اختر فيديو محلياً أو رابط بث للبدء بتحديد الفترات",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SafeSkipTextSecondary,
                                    )
                                }
                            }
                        }

                        // Visual Colored Interval Timeline Scrubber
                        VisualIntervalTimeline(
                            currentPosMs = currentPosMs,
                            durationMs = durationMs,
                            intervals = profile.intervals,
                            draftStartMs = draftStartMs,
                            draftEndMs = draftEndMs,
                            onSeek = { seekAbsolute(it) },
                        )

                        // Timecode + Preview Auto-Skip toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${formatPreciseTimeMs(currentPosMs)} / ${formatPreciseTimeMs(durationMs)}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                color = SafeSkipAmber,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (previewSkipEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text("معاينة التخطي", style = MaterialTheme.typography.labelSmall)
                                Switch(
                                    checked = previewSkipEnabled,
                                    onCheckedChange = { previewSkipEnabled = it },
                                )
                            }
                        }

                        // Precision Frame-Nudge & Play Controls
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            NudgeChip("-5ث") { seekBy(-5000L) }
                            NudgeChip("-1ث") { seekBy(-1000L) }
                            NudgeChip("-0.2ث") { seekBy(-200L) }
                            FilledIconButton(
                                onClick = {
                                    exoPlayer?.let { p ->
                                        if (p.isPlaying) p.pause() else p.play()
                                    }
                                },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = SafeSkipAmber,
                                    contentColor = Color(0xFF111317),
                                ),
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "تشغيل/إيقاف",
                                )
                            }
                            NudgeChip("+0.2ث") { seekBy(200L) }
                            NudgeChip("+1ث") { seekBy(1000L) }
                            NudgeChip("+5ث") { seekBy(5000L) }
                        }
                    }
                }
            }

            // Fast Interval Marking & Fine-Tuning Card
            item {
                Surface(
                    color = SafeSkipSurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = if (editingIntervalId != null) "تعديل الفترة الزمنية" else "تحديد فترة غير مرغوبة جديدة",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )

                        // Mark IN / Mark OUT Big Tactile Buttons + Fine-tune +/- 0.5s
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MarkPointCard(
                                label = "بداية المشهد [In]",
                                timeMs = draftStartMs,
                                accentColor = SafeSkipTeal,
                                onCapture = { draftStartMs = currentPosMs },
                                onAdjust = { delta ->
                                    val base = draftStartMs ?: currentPosMs
                                    draftStartMs = (base + delta).coerceAtLeast(0L)
                                },
                                modifier = Modifier.weight(1f),
                            )
                            MarkPointCard(
                                label = "نهاية المشهد [Out]",
                                timeMs = draftEndMs,
                                accentColor = SafeSkipAmber,
                                onCapture = { draftEndMs = currentPosMs },
                                onAdjust = { delta ->
                                    val base = draftEndMs ?: currentPosMs
                                    draftEndMs = (base + delta).coerceAtLeast(0L)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        // Quick Duration Presets from Start
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("مدة سريعة:", style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)
                            listOf(5, 10, 15, 30, 60).forEach { sec ->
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
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("التصنيف:", style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SkipCategory.entries.forEach { cat ->
                                    val selected = draftCategory == cat
                                    FilterChip(
                                        selected = selected,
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
                        }

                        // Action Selector (Skip / Blur / Mute)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("الإجراء عند التشغيل:", style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SkipAction.entries.forEach { act ->
                                    val selected = draftAction == act
                                    FilterChip(
                                        selected = selected,
                                        onClick = { draftAction = act },
                                        label = { Text(act.labelAr, fontSize = 12.sp, maxLines = 1) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = draftLabel,
                            onValueChange = { draftLabel = it },
                            label = { Text("وصف مختصر (اختياري)") },
                            placeholder = { Text("مثال: إعلان منتصف الحلقة") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                        )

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
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (editingIntervalId != null) "حفظ تعديل الفترة" else "إضافة الفترة إلى XML")
                            }
                        }
                    }
                }
            }

            // Intervals Header + Export/Test Buttons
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
                            text = "لم تُضف أي فترات بعد. شغّل الفيديو واضغط «بداية المشهد» ثم «نهاية المشهد» لتكوين ملف XML بسهولة.",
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
                        shape = RoundedCornerShape(10.dp),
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
                                    .height(40.dp)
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
                                    "${formatPreciseTimeMs(iv.startMs)} → ${formatPreciseTimeMs(iv.endMs)} • ${iv.action.labelAr}",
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
                            showUrlDialog = false
                            statusBanner = "تم تحميل الرابط — جاهز لتحديد الفترات."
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

@Composable
private fun VisualIntervalTimeline(
    currentPosMs: Long,
    durationMs: Long,
    intervals: List<SkipInterval>,
    draftStartMs: Long?,
    draftEndMs: Long?,
    onSeek: (Long) -> Unit,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .pointerInput(safeDuration) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeek((frac * safeDuration).toLong())
                }
            }
            .pointerInput(safeDuration) {
                detectHorizontalDragGestures { change, _ ->
                    val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeek((frac * safeDuration).toLong())
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp),
        ) {
            val w = size.width
            val h = size.height

            // Background track
            drawRoundRect(
                color = Color(0xFF232833),
                topLeft = Offset(0f, h * 0.2f),
                size = Size(w, h * 0.6f),
                cornerRadius = CornerRadius(8f, 8f),
            )

            // Playback progress
            val progX = ((currentPosMs.toFloat() / safeDuration) * w).coerceIn(0f, w)
            drawRoundRect(
                color = Color(0xCCFFFFFF),
                topLeft = Offset(0f, h * 0.25f),
                size = Size(progX, h * 0.5f),
                cornerRadius = CornerRadius(8f, 8f),
            )

            // Saved skip intervals
            for (iv in intervals) {
                val startX = ((iv.startMs.toFloat() / safeDuration) * w).coerceIn(0f, w)
                val endX = ((iv.endMs.toFloat() / safeDuration) * w).coerceIn(startX + 4f, w)
                drawRoundRect(
                    color = Color(iv.category.colorHex).copy(alpha = if (iv.enabled) 0.88f else 0.28f),
                    topLeft = Offset(startX, 0f),
                    size = Size(endX - startX, h),
                    cornerRadius = CornerRadius(5f, 5f),
                )
            }

            // Active Draft In/Out region
            if (draftStartMs != null) {
                val sX = ((draftStartMs.toFloat() / safeDuration) * w).coerceIn(0f, w)
                val eX = if (draftEndMs != null && draftEndMs > draftStartMs) {
                    ((draftEndMs.toFloat() / safeDuration) * w).coerceIn(sX + 4f, w)
                } else {
                    (sX + 6f).coerceAtMost(w)
                }
                drawRoundRect(
                    color = SafeSkipAmber.copy(alpha = 0.55f),
                    topLeft = Offset(sX, -2f),
                    size = Size(eX - sX, h + 4f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }

            // Playhead thumb
            drawCircle(
                color = SafeSkipAmber,
                radius = h * 0.65f,
                center = Offset(progX, h / 2f),
            )
        }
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
            .clip(RoundedCornerShape(10.dp))
            .background(SafeSkipElevated)
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = accentColor, fontWeight = FontWeight.Bold)
        Text(
            text = if (timeMs != null) formatPreciseTimeMs(timeMs) else "--:--.-",
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = SafeSkipTextPrimary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(
                onClick = onCapture,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 4.dp, horizontal = 6.dp),
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color(0xFF111317)),
            ) {
                Text("الآن", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { onAdjust(-500L) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(32.dp),
                shape = RoundedCornerShape(6.dp),
            ) { Text("-", fontWeight = FontWeight.Bold) }
            OutlinedButton(
                onClick = { onAdjust(500L) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(32.dp),
                shape = RoundedCornerShape(6.dp),
            ) { Text("+", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun NudgeChip(label: String, onClick: () -> Unit) {
    Surface(
        color = SafeSkipElevated,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = SafeSkipTextPrimary,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
        )
    }
}
