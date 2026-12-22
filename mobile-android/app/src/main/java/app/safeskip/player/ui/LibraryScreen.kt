package app.safeskip.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.safeskip.player.cast.CastPlaybackState
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.UserPlaylist
import app.safeskip.player.model.formatTimecodeMs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    profiles: List<SafeSkipProfile>,
    playlists: List<UserPlaylist>,
    castState: CastPlaybackState,
    serverUrl: String,
    isLoading: Boolean,
    statusMessage: String?,
    onServerUrlChange: (String) -> Unit,
    onSyncLibrary: () -> Unit,
    onOpenProfile: (SafeSkipProfile) -> Unit,
    onEditXml: (SafeSkipProfile) -> Unit,
    onPickLocalVideo: () -> Unit,
    onPickXmlFile: () -> Unit,
    onOpenDirectUrl: (String, String) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onRemoveFromPlaylist: (playlistId: String, itemId: String) -> Unit,
) {
    var showUrlDialog by remember { mutableStateOf(false) }
    var showServerDialog by remember { mutableStateOf(false) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }

    // null = show Web/Demo library; non-null = show selected UserPlaylist
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    val activePlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("SafeSkip Mobile", fontWeight = FontWeight.Bold)
                        Text(
                            "المكتبة وقوائم التشغيل — تخطي تلقائي عبر XML",
                            style = MaterialTheme.typography.labelSmall,
                            color = SafeSkipTextSecondary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SafeSkipSurface),
                actions = {
                    IconButton(onClick = { showServerDialog = true }) {
                        Icon(Icons.Default.CloudSync, contentDescription = "مزامنة خادم المكتبة", tint = SafeSkipTeal)
                    }
                },
            )
        },
        containerColor = SafeSkipBg,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Quick Source Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onPickLocalVideo,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ملف محلي", maxLines = 1)
                }

                FilledTonalButton(
                    onClick = { showUrlDialog = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("رابط بث", maxLines = 1)
                }

                Button(
                    onClick = onPickXmlFile,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ملف XML", maxLines = 1)
                }
            }

            // User Playlists Horizontal Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = selectedPlaylistId == null,
                    onClick = { selectedPlaylistId = null },
                    label = { Text("المكتبة العامة (${profiles.size})") },
                )
                playlists.forEach { pl ->
                    FilterChip(
                        selected = selectedPlaylistId == pl.id,
                        onClick = { selectedPlaylistId = pl.id },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("${pl.name} (${pl.items.size})") },
                    )
                }
                AssistChip(
                    onClick = { showNewPlaylistDialog = true },
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("قائمة جديدة") },
                )
            }

            if (castState.isConnected && castState.currentProfile != null) {
                Surface(
                    color = SafeSkipElevated,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenProfile(castState.currentProfile) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.CastConnected, contentDescription = null, tint = SafeSkipTeal, modifier = Modifier.size(18.dp))
                        Text(
                            text = "قيد البث على ${castState.deviceName ?: "التلفاز"}: ${castState.currentProfile.title}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SafeSkipTeal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("تحكم", style = MaterialTheme.typography.labelSmall, color = SafeSkipAmber, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (statusMessage != null) {
                Surface(
                    color = SafeSkipElevated,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = statusMessage,
                        color = SafeSkipTeal,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            if (activePlaylist != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "قائمة «${activePlaylist.name}» (${activePlaylist.items.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (playlists.size > 1) {
                        TextButton(
                            onClick = {
                                val idToDelete = activePlaylist.id
                                selectedPlaylistId = null
                                onDeletePlaylist(idToDelete)
                            },
                        ) {
                            Text("حذف القائمة", color = SafeSkipDanger)
                        }
                    }
                }

                if (activePlaylist.items.isEmpty()) {
                    Surface(
                        color = SafeSkipSurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "هذه القائمة فارغة حالياً. افتح تبويب «متصفح الويب» بالأسفل لاستخراج الفيديوهات من أي موقع وحفظها هنا لتشغيلها مباشرة لاحقاً.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SafeSkipTextSecondary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        items(activePlaylist.items, key = { it.id }) { item ->
                            LibraryItemCard(
                                profile = item,
                                onClick = { onOpenProfile(item) },
                                onEditXml = { onEditXml(item) },
                                onDelete = { onRemoveFromPlaylist(activePlaylist.id, item.id) },
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "مكتبة الفيديو (${profiles.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(onClick = onSyncLibrary) {
                            Text("تحديث المكتبة")
                        }
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(profiles, key = { it.id }) { profile ->
                        LibraryItemCard(
                            profile = profile,
                            onClick = { onOpenProfile(profile) },
                            onEditXml = { onEditXml(profile) },
                        )
                    }
                }
            }
        }
    }

    if (showNewPlaylistDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false },
            title = { Text("إنشاء قائمة تشغيل جديدة") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم القائمة (مثال: أنمي، مسلسلاتي)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreatePlaylist(name.trim())
                            showNewPlaylistDialog = false
                        }
                    },
                ) { Text("إنشاء") }
            },
            dismissButton = {
                TextButton(onClick = { showNewPlaylistDialog = false }) { Text("إلغاء") }
            },
        )
    }

    if (showUrlDialog) {
        var inputUrl by remember { mutableStateOf("") }
        var inputTitle by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("تشغيل رابط فيديو أو بث سحابي") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = inputUrl,
                        onValueChange = { inputUrl = it },
                        label = { Text("رابط MP4 / HLS / Google Drive / YouTube") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = inputTitle,
                        onValueChange = { inputTitle = it },
                        label = { Text("عنوان الفيديو (اختياري)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (inputUrl.isNotBlank()) {
                            onOpenDirectUrl(inputUrl.trim(), inputTitle.trim())
                            showUrlDialog = false
                        }
                    },
                ) { Text("تشغيل") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("إلغاء") }
            },
        )
    }

    if (showServerDialog) {
        var draftServer by remember { mutableStateOf(serverUrl) }
        AlertDialog(
            onDismissRequest = { showServerDialog = false },
            title = { Text("إعداد خادم مكتبة الويب") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "أدخل عنوان خادم SafeSkip Web Library (مثال: http://10.0.2.2:4100 للمحاكي أو عنوان IP الشبكة المحلية).",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafeSkipTextSecondary,
                    )
                    OutlinedTextField(
                        value = draftServer,
                        onValueChange = { draftServer = it },
                        label = { Text("رابط الخادم") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onServerUrlChange(draftServer.trim())
                        showServerDialog = false
                        onSyncLibrary()
                    },
                ) { Text("حفظ ومزامنة") }
            },
            dismissButton = {
                TextButton(onClick = { showServerDialog = false }) { Text("إلغاء") }
            },
        )
    }
}

@Composable
private fun LibraryItemCard(
    profile: SafeSkipProfile,
    onClick: () -> Unit,
    onEditXml: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val activeIntervals = profile.intervals.count { it.enabled }

    Surface(
        color = SafeSkipSurface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SafeSkipElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = SafeSkipAmber, modifier = Modifier.size(28.dp))
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = profile.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (profile.description.isNotBlank()) {
                    Text(
                        text = profile.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = SafeSkipTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = profile.sourceType.labelAr,
                        style = MaterialTheme.typography.labelSmall,
                        color = SafeSkipAmber,
                    )
                    if (profile.durationSec > 0) {
                        Text(
                            text = formatTimecodeMs((profile.durationSec * 1000).toLong()),
                            style = MaterialTheme.typography.labelSmall,
                            color = SafeSkipTextSecondary,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = SafeSkipTeal, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "$activeIntervals فترة",
                            style = MaterialTheme.typography.labelSmall,
                            color = SafeSkipTeal,
                        )
                    }
                }
            }

            IconButton(onClick = onEditXml) {
                Icon(Icons.Default.ContentCut, contentDescription = "تحرير XML", tint = SafeSkipAmber)
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "حذف من القائمة", tint = SafeSkipDanger)
                }
            }
        }
    }
}
