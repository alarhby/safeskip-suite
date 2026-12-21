package app.safeskip.player.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipInterval
import app.safeskip.player.model.formatTimecodeMs
import app.safeskip.player.player.SkipEngine
import app.safeskip.player.player.SourceResolver
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    profile: SafeSkipProfile,
    serverBaseUrl: String,
    onBack: () -> Unit,
    onLoadXmlForCurrentVideo: () -> Unit,
    onToggleInterval: (String) -> Unit,
) {
    val context = LocalContext.current
    val resolved = remember(profile.sourceUrl, serverBaseUrl, profile.sourceType) {
        SourceResolver.resolve(profile.sourceUrl, serverBaseUrl, profile.sourceType)
    }

    var autoSkipEnabled by remember { mutableStateOf(true) }
    val skipEngine = remember { SkipEngine() }
    val skipState by skipEngine.state.collectAsState()

    val exoPlayer = remember(resolved.playableUrl, resolved.isWebEmbed) {
        if (resolved.isWebEmbed) null
        else ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(resolved.playableUrl))
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        skipEngine.reset()
        onDispose {
            exoPlayer?.release()
        }
    }

    // High-precision 60ms monitor loop for smooth frame-accurate auto-skipping
    LaunchedEffect(exoPlayer, profile.intervals, autoSkipEnabled) {
        val player = exoPlayer ?: return@LaunchedEffect
        while (true) {
            if (player.isPlaying) {
                skipEngine.evaluate(player, profile.intervals, autoSkipEnabled)
            }
            delay(60L)
        }
    }

    // Auto-dismiss skip toast after 4 seconds
    LaunchedEffect(skipState.lastSkipTimestampMs) {
        if (skipState.lastSkippedInterval != null) {
            delay(4000L)
            skipEngine.dismissToast()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(profile.title, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(onClick = onLoadXmlForCurrentVideo) {
                        Icon(Icons.Default.UploadFile, contentDescription = "تحميل ملف XML", tint = SafeSkipAmber)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SafeSkipSurface),
            )
        },
        containerColor = SafeSkipBg,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Video Viewport
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
            ) {
                if (resolved.isWebEmbed) {
                    WebEmbedPlayer(url = resolved.playableUrl)
                } else if (exoPlayer != null) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                player = exoPlayer
                                useController = true
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (skipState.isBlurred) Modifier.blur(26.dp) else Modifier),
                    )
                }

                // Active Blur / Mute guard badge
                skipState.activeOverlayInterval?.let { activeIv ->
                    Surface(
                        color = Color(0xDD111317),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = SafeSkipDanger, modifier = Modifier.size(16.dp))
                            Text(
                                text = "${activeIv.action.labelAr}: ${activeIv.label}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                            )
                        }
                    }
                }

                // Auto-Skip Toast with Undo button
                skipState.lastSkippedInterval?.let { skipped ->
                    Surface(
                        color = Color(0xEE14171D),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Shield, contentDescription = null, tint = SafeSkipTeal)
                                Column {
                                    Text("تم التخطي تلقائياً", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        "${skipped.label} (${formatTimecodeMs(skipped.startMs)} → ${formatTimecodeMs(skipped.endMs)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SafeSkipTextSecondary,
                                    )
                                }
                            }
                            if (exoPlayer != null) {
                                TextButton(onClick = { skipEngine.bypassIntervalOnce(skipped, exoPlayer) }) {
                                    Icon(Icons.Default.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("مشاهدة")
                                }
                            }
                        }
                    }
                }
            }

            // Auto-skip control strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SafeSkipSurface)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Default.Shield,
                        contentDescription = null,
                        tint = if (autoSkipEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                    )
                    Text(
                        text = if (autoSkipEnabled) "التخطي التلقائي مفعّل" else "التخطي التلقائي متوقف",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Switch(
                    checked = autoSkipEnabled,
                    onCheckedChange = { autoSkipEnabled = it },
                )
            }

            // Intervals list loaded from XML
            Text(
                text = "فترات التخطي من ملف XML (${profile.intervals.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )

            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(profile.intervals, key = { it.id }) { iv ->
                    IntervalRowCard(
                        interval = iv,
                        onPreview = {
                            exoPlayer?.seekTo((iv.startMs - 2000L).coerceAtLeast(0L))
                        },
                        onToggle = { onToggleInterval(iv.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun IntervalRowCard(
    interval: SkipInterval,
    onPreview: () -> Unit,
    onToggle: () -> Unit,
) {
    Surface(
        color = SafeSkipSurface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPreview),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(36.dp)
                    .background(Color(interval.category.colorHex), RoundedCornerShape(4.dp)),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(interval.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${formatTimecodeMs(interval.startMs)} → ${formatTimecodeMs(interval.endMs)} • ${interval.action.labelAr}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SafeSkipTextSecondary,
                )
            }
            Checkbox(checked = interval.enabled, onCheckedChange = { onToggle() })
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebEmbedPlayer(url: String) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                webViewClient = WebViewClient()
                loadUrl(url)
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}
