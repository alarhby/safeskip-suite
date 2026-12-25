package app.safeskip.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.safeskip.player.download.DownloadStatus
import app.safeskip.player.download.DownloadTaskItem
import app.safeskip.player.download.TurboDownloadManager
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import kotlinx.coroutines.launch
import java.util.Locale

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}

private fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    val mb = bytesPerSec / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.2f MB/s", mb)
    } else {
        String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
    }
}

private fun formatEta(remainingBytes: Long, speedBytesPerSec: Long): String {
    if (remainingBytes <= 0L || speedBytesPerSec <= 0L) return "--:--"
    val secs = remainingBytes / speedBytesPerSec
    val m = secs / 60L
    val s = secs % 60L
    return String.format(Locale.US, "%02d:%02d", m, s)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    downloadManager: TurboDownloadManager,
    onBack: () -> Unit,
    onPlayDownloaded: (SafeSkipProfile) -> Unit,
    onEditXmlDownloaded: (SafeSkipProfile) -> Unit,
    onCastDownloaded: (SafeSkipProfile) -> Unit,
) {
    BackHandler { onBack() }

    val scope = rememberCoroutineScope()
    val tasks by downloadManager.tasks.collectAsState()
    val maxConnections by downloadManager.maxConnections.collectAsState()

    var filterIndex by remember { mutableIntStateOf(0) } // 0 = All, 1 = Active, 2 = Completed
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var showAddUrlDialog by remember { mutableStateOf(false) }

    val activeTasks = tasks.filter {
        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
    }
    val completedTasks = tasks.filter { it.status == DownloadStatus.COMPLETED }
    val totalLiveSpeed = activeTasks.sumOf { it.speedBytesPerSec }
    val totalStoredBytes = completedTasks.sumOf { it.totalBytes }

    val filteredTasks = when (filterIndex) {
        1 -> tasks.filter { it.status != DownloadStatus.COMPLETED }
        2 -> completedTasks
        else -> tasks
    }

    Scaffold(
        containerColor = SafeSkipBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("إدارة التحميلات السريعة", fontWeight = FontWeight.Bold)
                        Text(
                            text = if (activeTasks.isNotEmpty()) {
                                "نشط: ${activeTasks.size} • السرعة: ${formatSpeed(totalLiveSpeed)}"
                            } else {
                                "المكتمل: ${completedTasks.size} • المساحة: ${formatBytes(totalStoredBytes)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (activeTasks.isNotEmpty()) SafeSkipTeal else SafeSkipTextSecondary,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddUrlDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "تحميل رابط مباشر", tint = SafeSkipAmber)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SafeSkipSurface),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Turbo Multi-Connection Speed Selector Bar
            Surface(
                color = SafeSkipSurface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(12.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = SafeSkipAmber, modifier = Modifier.size(18.dp))
                        Column {
                            Text("تسريع التحميل المتوازي", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text("عدد الاتصالات المتزامنة لكل ملف", style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(4, 8, 12).forEach { count ->
                            val selected = maxConnections == count
                            Surface(
                                color = if (selected) SafeSkipAmber else SafeSkipElevated,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable {
                                    downloadManager.setMaxConnections(count)
                                    statusBanner = "تم ضبط المحرك على $count اتصالات متوازية لأقصى سرعة"
                                },
                            ) {
                                Text(
                                    text = "${count}x",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = if (selected) Color(0xFF111317) else SafeSkipTextPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Filter Pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = filterIndex == 0,
                    onClick = { filterIndex = 0 },
                    label = { Text("الكل (${tasks.size})") },
                )
                FilterChip(
                    selected = filterIndex == 1,
                    onClick = { filterIndex = 1 },
                    label = { Text("قيد التحميل (${tasks.size - completedTasks.size})") },
                )
                FilterChip(
                    selected = filterIndex == 2,
                    onClick = { filterIndex = 2 },
                    label = { Text("مكتملة (${completedTasks.size})") },
                )
            }

            if (statusBanner != null) {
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

            if (filteredTasks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, tint = SafeSkipAmber, modifier = Modifier.size(44.dp))
                        Text("لا توجد تحميلات في هذا القسم", fontWeight = FontWeight.Bold)
                        Text(
                            "تصفح أي موقع فيديو واضغط «تحميل» من القائمة المنبثقة لتسريع التحميل بـ $maxConnections اتصالات متوازية.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SafeSkipTextSecondary,
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(filteredTasks, key = { it.id }) { item ->
                        DownloadTaskCard(
                            item = item,
                            onPause = { downloadManager.pauseTask(item.id) },
                            onResume = { downloadManager.startTask(item.id) },
                            onDelete = { downloadManager.deleteTask(item.id, deleteFile = true) },
                            onPlay = { onPlayDownloaded(item.toLocalProfile()) },
                            onEditXml = { onEditXmlDownloaded(item.toLocalProfile()) },
                            onCast = { onCastDownloaded(item.toLocalProfile()) },
                            onExportPublic = {
                                scope.launch {
                                    val res = downloadManager.exportToPublicDownloads(item)
                                    statusBanner = res.fold(
                                        onSuccess = { path -> "تم حفظ نسخة في مجلد التنزيلات: $path" },
                                        onFailure = { e -> "تعذّر التصدير: ${e.localizedMessage}" },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showAddUrlDialog) {
        var urlInput by remember { mutableStateOf("") }
        var titleInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddUrlDialog = false },
            title = { Text("تحميل سريع من رابط مباشر") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("رابط MP4 أو HLS (.m3u8)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        label = { Text("اسم الملف (اختياري)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val u = urlInput.trim()
                        if (u.startsWith("http")) {
                            val type = if (u.contains(".m3u8", true)) SourceType.HLS else SourceType.MP4
                            downloadManager.enqueueDownload(
                                title = titleInput.trim().ifBlank { "فيديو_${System.currentTimeMillis() % 10000}" },
                                url = u,
                                sourceType = type,
                                headers = emptyMap(),
                            )
                            showAddUrlDialog = false
                            statusBanner = "بدأ التحميل السريع بـ $maxConnections اتصالات متوازية!"
                        }
                    },
                ) { Text("بدء التحميل") }
            },
            dismissButton = {
                TextButton(onClick = { showAddUrlDialog = false }) { Text("إلغاء") }
            },
        )
    }
}

@Composable
private fun DownloadTaskCard(
    item: DownloadTaskItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    onPlay: () -> Unit,
    onEditXml: () -> Unit,
    onCast: () -> Unit,
    onExportPublic: () -> Unit,
) {
    val pct = (item.progressFraction * 100f).toInt()

    Surface(
        color = SafeSkipSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                when (item.status) {
                    DownloadStatus.DOWNLOADING -> SafeSkipAmber.copy(alpha = 0.45f)
                    DownloadStatus.COMPLETED -> SafeSkipTeal.copy(alpha = 0.35f)
                    DownloadStatus.FAILED -> SafeSkipDanger.copy(alpha = 0.45f)
                    else -> Color(0x1EFFFFFF)
                },
                RoundedCornerShape(14.dp),
            ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Header: Title + Status / Connections Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.title,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                when (item.status) {
                    DownloadStatus.DOWNLOADING -> {
                        Surface(color = Color(0x28F59E0B), shape = RoundedCornerShape(6.dp)) {
                            Text(
                                text = "⚡ ${item.activeConnections}x • ${formatSpeed(item.speedBytesPerSec)}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = SafeSkipAmber,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.CheckCircle, null, tint = SafeSkipTeal, modifier = Modifier.size(16.dp))
                            Text(formatBytes(item.totalBytes), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = SafeSkipTeal)
                        }
                    }
                    DownloadStatus.FAILED -> {
                        Icon(Icons.Default.ErrorOutline, null, tint = SafeSkipDanger, modifier = Modifier.size(18.dp))
                    }
                    else -> {
                        Text(
                            text = if (item.status == DownloadStatus.PAUSED) "متوقف مؤقتاً" else "في الانتظار",
                            fontSize = 11.sp,
                            color = SafeSkipTextSecondary,
                        )
                    }
                }
            }

            // Progress Bar & Telemetry for active/paused/failed items
            if (item.status != DownloadStatus.COMPLETED) {
                LinearProgressIndicator(
                    progress = { item.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    color = if (item.status == DownloadStatus.FAILED) SafeSkipDanger else SafeSkipAmber,
                    trackColor = SafeSkipElevated,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val detailText = if (item.totalSegments > 0) {
                        "${item.completedSegments}/${item.totalSegments} مقطع • ${formatBytes(item.downloadedBytes)}"
                    } else if (item.totalBytes > 0L) {
                        "${formatBytes(item.downloadedBytes)} / ${formatBytes(item.totalBytes)}"
                    } else {
                        formatBytes(item.downloadedBytes)
                    }
                    Text(
                        text = "$pct% • $detailText",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = SafeSkipTextSecondary,
                    )
                    if (item.status == DownloadStatus.DOWNLOADING && item.totalBytes > item.downloadedBytes) {
                        Text(
                            text = "متبقي: ${formatEta(item.totalBytes - item.downloadedBytes, item.speedBytesPerSec)}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = SafeSkipTeal,
                        )
                    }
                }

                if (!item.errorMessage.isNullOrBlank()) {
                    Text(
                        text = item.errorMessage,
                        fontSize = 11.sp,
                        color = SafeSkipDanger,
                        maxLines = 2,
                    )
                }

                // Active / Paused / Failed Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (item.status == DownloadStatus.DOWNLOADING) {
                        FilledTonalButton(
                            onClick = onPause,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(vertical = 6.dp),
                        ) {
                            Icon(Icons.Default.Pause, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("إيقاف مؤقت", fontSize = 12.sp)
                        }
                    } else {
                        Button(
                            onClick = onResume,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(vertical = 6.dp),
                        ) {
                            Icon(
                                if (item.status == DownloadStatus.FAILED) Icons.Default.Refresh else Icons.Default.PlayArrow,
                                null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (item.status == DownloadStatus.FAILED) "إعادة المحاولة" else "استئناف", fontSize = 12.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(vertical = 6.dp, horizontal = 12.dp),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "حذف", tint = SafeSkipDanger, modifier = Modifier.size(16.dp))
                    }
                }
            } else {
                // Completed File Management Toolbar (Play, XML Studio, Cast, Export to Downloads, Delete)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = onPlay,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(vertical = 6.dp, horizontal = 6.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("تشغيل", fontSize = 12.sp)
                    }
                    FilledTonalButton(
                        onClick = onEditXml,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(vertical = 6.dp, horizontal = 6.dp),
                    ) {
                        Icon(Icons.Default.ContentCut, null, tint = SafeSkipAmber, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("ملف XML", fontSize = 12.sp)
                    }
                    IconButton(onClick = onCast, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Cast, contentDescription = "بث للتلفاز", tint = SafeSkipTeal, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = onExportPublic, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.SaveAlt, contentDescription = "حفظ في مجلد التنزيلات", tint = SafeSkipTextPrimary, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "حذف الملف", tint = SafeSkipDanger, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
    }
}
