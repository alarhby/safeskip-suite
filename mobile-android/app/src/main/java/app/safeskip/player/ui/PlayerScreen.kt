package app.safeskip.player.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.view.ContextThemeWrapper
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.mediarouter.app.MediaRouteButton
import app.safeskip.player.cast.CastPlaybackState
import app.safeskip.player.cast.SafeSkipCastController
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipInterval
import app.safeskip.player.model.UserPlaylist
import app.safeskip.player.model.formatTimecodeMs
import app.safeskip.player.player.SkipEngine
import app.safeskip.player.player.SourceResolver
import com.google.android.gms.cast.framework.CastButtonFactory
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class ResizeOption(val mode: Int, val label: String)

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    profile: SafeSkipProfile,
    serverBaseUrl: String,
    castController: SafeSkipCastController,
    castState: CastPlaybackState,
    playlists: List<UserPlaylist>,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onBack: () -> Unit,
    onLoadXmlForCurrentVideo: () -> Unit,
    onToggleInterval: (String) -> Unit,
    onAddToPlaylist: (playlistId: String, item: SafeSkipProfile) -> Unit,
    onCreatePlaylist: (name: String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    val resolved = remember(profile.sourceUrl, serverBaseUrl, profile.sourceType) {
        SourceResolver.resolve(profile.sourceUrl, serverBaseUrl, profile.sourceType)
    }

    var autoSkipEnabled by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var controlsTouchSeq by remember { mutableIntStateOf(0) }
    var isLandscapeFullscreen by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var resizeIndex by remember { mutableIntStateOf(0) }
    var sleepTimerRemainingSec by remember { mutableIntStateOf(0) }
    var hudMessage by remember { mutableStateOf<String?>(null) }
    var hudSeq by remember { mutableIntStateOf(0) }
    var externalSubtitleUri by remember { mutableStateOf<Uri?>(null) }

    // Playback state & loading indicator state
    var isPlayingState by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var hasRenderedFirstFrame by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf((profile.durationSec * 1000.0).toLong().coerceAtLeast(0L)) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekDraftFraction by remember { mutableFloatStateOf(0f) }

    // Modals & bottom sheets
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }
    var showTracksDialog by remember { mutableStateOf(false) }
    var showCastOptionsDialog by remember { mutableStateOf(false) }
    var showSkipSheet by remember { mutableStateOf(false) }
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }

    val resizeOptions = remember {
        listOf(
            ResizeOption(AspectRatioFrameLayout.RESIZE_MODE_FIT, "ملاءمة"),
            ResizeOption(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, "تكبير"),
            ResizeOption(AspectRatioFrameLayout.RESIZE_MODE_FILL, "ملء الشاشة"),
        )
    }

    fun showHud(msg: String) {
        hudMessage = msg
        hudSeq++
    }

    fun bumpControlsTimer() {
        controlsTouchSeq++
    }

    LaunchedEffect(hudSeq) {
        if (hudMessage != null) {
            delay(1400L)
            hudMessage = null
        }
    }

    // Auto-hide MX-style overlay HUD after 4.5s while playing
    LaunchedEffect(showControls, isPlayingState, isSeeking, controlsTouchSeq, castState.isConnected) {
        if (showControls && isPlayingState && !isSeeking && !castState.isConnected) {
            delay(4500L)
            showControls = false
        }
    }

    val skipEngine = remember { SkipEngine() }
    val skipState by skipEngine.state.collectAsState()

    val isCastConnected = castState.isConnected
    val castDeviceName = castState.deviceName

    val isMegaSource = remember(profile.sourceUrl) {
        app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(profile.sourceUrl)
    }
    var isResolvingMega by remember(isMegaSource) { mutableStateOf(isMegaSource) }
    val megaLocalServer = remember(isMegaSource) {
        if (isMegaSource) app.safeskip.player.cast.LocalCastMediaServer(context.applicationContext) else null
    }
    var effectivePlayableUrl by remember(resolved.playableUrl, isMegaSource) {
        mutableStateOf(if (isMegaSource) "" else resolved.playableUrl)
    }

    LaunchedEffect(profile.sourceUrl, isMegaSource) {
        if (isMegaSource && megaLocalServer != null) {
            isResolvingMega = true
            playbackError = null
            val served = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                megaLocalServer.startAndServeMega(profile.sourceUrl, loopbackOnly = true)
            }
            isResolvingMega = false
            if (served != null) {
                effectivePlayableUrl = served.first
            } else {
                playbackError = "تعذّر فتح رابط MEGA — تأكد من الاتصال وصلاحية الرابط"
            }
        }
    }

    DisposableEffect(megaLocalServer) {
        onDispose { megaLocalServer?.stop() }
    }

    val exoPlayer = remember(effectivePlayableUrl, resolved.isWebEmbed, profile.httpHeaders) {
        if (resolved.isWebEmbed || effectivePlayableUrl.isBlank()) null
        else app.safeskip.player.player.ExoPlayerFactory.build(context, profile.httpHeaders).apply {
            setMediaItem(MediaItem.fromUri(effectivePlayableUrl))
            prepare()
            playWhenReady = !isCastConnected
        }
    }

    val activePlayer: Player? = if (isCastConnected) null else exoPlayer

    // Attach ExoPlayer listener for real-time loading/buffering, play state, and errors
    DisposableEffect(exoPlayer) {
        skipEngine.reset()
        isBuffering = exoPlayer != null
        hasRenderedFirstFrame = false
        playbackError = null

        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_IDLE
                if (playbackState == Player.STATE_READY) {
                    playbackError = null
                    val d = exoPlayer?.duration ?: 0L
                    if (d > 0L) durationMs = d
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                isPlayingState = isPlaying
            }

            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
                isBuffering = false
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                playbackError = error.localizedMessage ?: "تعذّر تشغيل الفيديو، تحقق من الرابط أو الاتصال"
            }
        }
        exoPlayer?.addListener(listener)

        onDispose {
            exoPlayer?.removeListener(listener)
            exoPlayer?.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Load external SRT / VTT subtitle file into ExoPlayer
    val pickSubtitleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null && exoPlayer != null) {
            externalSubtitleUri = uri
            val pos = exoPlayer.currentPosition
            val wasPlaying = exoPlayer.isPlaying
            val mime = if (uri.toString().endsWith(".vtt", ignoreCase = true)) {
                MimeTypes.TEXT_VTT
            } else {
                MimeTypes.APPLICATION_SUBRIP
            }
            val subtitleConfig = MediaItem.SubtitleConfiguration.Builder(uri)
                .setMimeType(mime)
                .setLanguage("ar")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            val item = MediaItem.Builder()
                .setUri(effectivePlayableUrl.ifBlank { resolved.playableUrl })
                .setSubtitleConfigurations(listOf(subtitleConfig))
                .build()
            exoPlayer.setMediaItem(item, pos)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = wasPlaying
            showHud("تم تحميل ملف الترجمة")
        }
    }

    // Seamless handoff to app-wide RemoteMediaClient
    LaunchedEffect(isCastConnected, profile.sourceUrl) {
        val ep = exoPlayer
        if (isCastConnected) {
            val resumePos = ep?.currentPosition?.coerceAtLeast(0L) ?: 0L
            ep?.pause()
            if (castState.currentProfile?.sourceUrl != profile.sourceUrl) {
                castController.castProfile(
                    profile = profile.copy(
                        durationSec = ep?.duration?.takeIf { it > 0L }?.div(1000.0) ?: profile.durationSec,
                    ),
                    serverBaseUrl = serverBaseUrl,
                    startPosMs = resumePos,
                )
                showHud("جارٍ بث الفيديو إلى ${castDeviceName ?: "التلفاز"}")
            }
        } else if (ep != null) {
            val resumePos = castState.positionMs
            if (resumePos > 0L) {
                ep.seekTo(resumePos)
            }
            ep.playWhenReady = true
        }
    }

    // Apply playback speed to active player
    LaunchedEffect(playbackSpeed, activePlayer) {
        activePlayer?.playbackParameters = PlaybackParameters(playbackSpeed)
    }

    // Sleep timer countdown
    LaunchedEffect(sleepTimerRemainingSec > 0) {
        while (sleepTimerRemainingSec > 0) {
            delay(1000L)
            sleepTimerRemainingSec--
            if (sleepTimerRemainingSec == 0) {
                activePlayer?.pause()
                showHud("تم إيقاف التشغيل تلقائياً (مؤقت النوم)")
            }
        }
    }

    // High-precision 60ms SafeSkip XML monitor + live seekbar position updater
    LaunchedEffect(activePlayer, profile.intervals, autoSkipEnabled) {
        val player = activePlayer ?: return@LaunchedEffect
        var tick = 0
        while (true) {
            if (player.isPlaying) {
                skipEngine.evaluate(player, profile.intervals, autoSkipEnabled)
            }
            if (tick % 4 == 0 && !isSeeking) {
                currentPosMs = player.currentPosition.coerceAtLeast(0L)
                val d = player.duration
                if (d > 0L) durationMs = d
            }
            tick++
            delay(60L)
        }
    }

    LaunchedEffect(skipState.lastSkipTimestampMs) {
        if (skipState.lastSkippedInterval != null) {
            delay(4000L)
            skipEngine.dismissToast()
        }
    }

    fun toggleFullscreen() {
        val next = !isLandscapeFullscreen
        isLandscapeFullscreen = next
        activity?.requestedOrientation = if (next) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        bumpControlsTimer()
    }

    // Clean video-only layout when in Picture-in-Picture mode
    if (isInPipMode) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            if (activePlayer != null && !resolved.isWebEmbed) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = activePlayer
                            useController = false
                            resizeMode = resizeOptions[resizeIndex].mode
                        }
                    },
                    update = { view ->
                        view.player = activePlayer
                        view.resizeMode = resizeOptions[resizeIndex].mode
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (skipState.isBlurred) Modifier.blur(26.dp) else Modifier),
                )
            }
        }
        return
    }

    // MX Player-Style Full-Screen Video Canvas with ALL Controls & Tools Overlaid Directly On Screen
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(isLocked, isCastConnected, activePlayer) {
                detectTapGestures(
                    onTap = {
                        if (isLocked) {
                            showHud("الشاشة مقفلة — اضغط أيقونة القفل للفتح")
                        } else if (!isCastConnected) {
                            showControls = !showControls
                            if (showControls) bumpControlsTimer()
                        }
                    },
                    onDoubleTap = { offset ->
                        if (isLocked || isCastConnected || activePlayer == null) return@detectTapGestures
                        val isRightHalf = offset.x > size.width / 2f
                        val deltaMs = if (isRightHalf) 10_000L else -10_000L
                        val target = (activePlayer.currentPosition + deltaMs).coerceAtLeast(0L)
                        activePlayer.seekTo(target)
                        currentPosMs = target
                        showHud(if (isRightHalf) "+10 ثوانٍ ⏩" else "⏪ -10 ثوانٍ")
                    },
                )
            }
            .pointerInput(isLocked, isCastConnected) {
                if (isLocked || isCastConnected) return@pointerInput
                detectVerticalDragGestures { change, dragAmount ->
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val isRightSide = change.position.x > width / 2f
                    if (isRightSide) {
                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val step = if (dragAmount < -18f) 1 else if (dragAmount > 18f) -1 else 0
                        if (step != 0) {
                            val nextVol = (curVol + step).coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                            val pct = ((nextVol.toFloat() / maxVol) * 100f).roundToInt()
                            showHud("الصوت: $pct%")
                        }
                    } else {
                        val win = activity?.window ?: return@detectVerticalDragGestures
                        val lp = win.attributes
                        val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                        val next = (cur - dragAmount / 550f).coerceIn(0.05f, 1.0f)
                        lp.screenBrightness = next
                        win.attributes = lp
                        showHud("السطوع: ${(next * 100f).roundToInt()}%")
                    }
                }
            },
    ) {
        // 1. Video Rendering Surface (or Cast Remote Panel)
        if (isCastConnected) {
            val safeDur = castState.durationMs.coerceAtLeast(1L)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0E1116))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top Cast bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = Color.White)
                        }
                        Icon(Icons.Default.CastConnected, contentDescription = null, tint = SafeSkipTeal, modifier = Modifier.size(22.dp))
                        Column {
                            Text(
                                text = profile.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = castState.statusMessage ?: "يُبث على: ${castDeviceName ?: "التلفاز"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (castState.statusMessage != null) SafeSkipDanger else SafeSkipTeal,
                                maxLines = 1,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showPlaylistSheet = true }) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "إضافة لقائمة التشغيل", tint = SafeSkipAmber)
                        }
                        IconButton(onClick = { showSkipSheet = true }) {
                            Icon(Icons.Default.Shield, contentDescription = "فترات التخطي", tint = if (autoSkipEnabled) SafeSkipTeal else Color.White)
                        }
                        TextButton(
                            onClick = {
                                castController.disconnect()
                                showHud("تم قطع البث عن التلفاز")
                            },
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = SafeSkipDanger, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("إنهاء", color = SafeSkipDanger)
                        }
                    }
                }

                // Center Cast transport & volume controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { castController.adjustVolume(-0.1)?.let { showHud("صوت التلفاز: $it%") } }) {
                        Icon(Icons.Default.VolumeDown, contentDescription = "خفض صوت التلفاز", tint = Color.White)
                    }
                    IconButton(onClick = { castController.seekBy(-10_000L); showHud("⏪ -10 ثوانٍ") }) {
                        Icon(Icons.Default.Replay10, contentDescription = "رجوع 10 ثوانٍ", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                    FilledIconButton(
                        onClick = { castController.togglePlayPause() },
                        modifier = Modifier.size(62.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = SafeSkipAmber,
                            contentColor = Color(0xFF111317),
                        ),
                    ) {
                        Icon(
                            imageVector = if (castState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "تشغيل / إيقاف على التلفاز",
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    IconButton(onClick = { castController.seekBy(10_000L); showHud("+10 ثوانٍ ⏩") }) {
                        Icon(Icons.Default.Forward10, contentDescription = "تقديم 10 ثوانٍ", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                    IconButton(onClick = { castController.adjustVolume(0.1)?.let { showHud("صوت التلفاز: $it%") } }) {
                        Icon(Icons.Default.VolumeUp, contentDescription = "رفع صوت التلفاز", tint = Color.White)
                    }
                    IconButton(onClick = {
                        castController.toggleMute()?.let { muted ->
                            showHud(if (muted) "تم كتم التلفاز" else "تم إلغاء كتم التلفاز")
                        }
                    }) {
                        Icon(
                            imageVector = if (castState.isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            contentDescription = "كتم التلفاز",
                            tint = if (castState.isMuted) SafeSkipDanger else SafeSkipTeal,
                        )
                    }
                }

                // Bottom Cast seek slider
                Column(modifier = Modifier.fillMaxWidth()) {
                    Slider(
                        value = (castState.positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac -> castController.seekTo((frac * safeDur).toLong()) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = SliderDefaults.colors(
                            thumbColor = SafeSkipAmber,
                            activeTrackColor = SafeSkipAmber,
                            inactiveTrackColor = SafeSkipElevated,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(formatTimecodeMs(castState.positionMs), style = MaterialTheme.typography.labelSmall, color = SafeSkipAmber)
                        Text(formatTimecodeMs(castState.durationMs), style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)
                    }
                }
            }
        } else if (resolved.isWebEmbed) {
            WebEmbedPlayer(url = resolved.playableUrl)
        } else if (exoPlayer != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false // Unified MX-style Compose HUD
                        resizeMode = resizeOptions[resizeIndex].mode
                    }
                },
                update = { view ->
                    view.player = exoPlayer
                    view.useController = false
                    view.resizeMode = resizeOptions[resizeIndex].mode
                },
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (skipState.isBlurred) Modifier.blur(26.dp) else Modifier),
            )
        }

        // 2. Loading / Buffering Progress Overlay (Requirement #2)
        val showLoadingOverlay = !isCastConnected && !resolved.isWebEmbed && playbackError == null &&
            (isResolvingMega || isBuffering || (!hasRenderedFirstFrame && (effectivePlayableUrl.isNotBlank() || isMegaSource)))

        if (showLoadingOverlay) {
            Surface(
                color = Color(0xCC101319),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .border(1.dp, SafeSkipAmber.copy(alpha = 0.35f), RoundedCornerShape(16.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = SafeSkipAmber,
                        trackColor = Color(0x33FFFFFF),
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(34.dp),
                    )
                    Text(
                        text = when {
                            isResolvingMega -> "جاري فك تشفير بث MEGA..."
                            !hasRenderedFirstFrame -> "جاري محاولة تشغيل الفيديو..."
                            else -> "جاري التحميل المؤقت..."
                        },
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(
                        color = SafeSkipAmber,
                        trackColor = Color(0x33FFFFFF),
                        modifier = Modifier
                            .width(190.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(50)),
                    )
                }
            }
        }

        // 3. Playback Error Card with Retry
        playbackError?.let { errMsg ->
            Surface(
                color = Color(0xEE181418),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .border(1.dp, SafeSkipDanger.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "تعذّر تشغيل الفيديو",
                        color = SafeSkipDanger,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = errMsg,
                        color = SafeSkipTextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = {
                            playbackError = null
                            isBuffering = true
                            exoPlayer?.prepare()
                            exoPlayer?.playWhenReady = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SafeSkipAmber, contentColor = Color(0xFF111317)),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("إعادة المحاولة", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 4. MX Player-Style Overlaid Controls HUD (Top Bar + Center Transport + Bottom Seekbar & All Tools)
        AnimatedVisibility(
            visible = !isCastConnected && showControls && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top Gradient Overlay Bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xD9000000), Color(0x66000000), Color.Transparent),
                            ),
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = profile.title,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (profile.intervals.isNotEmpty()) {
                            Text(
                                text = if (autoSkipEnabled) "التخطي التلقائي نشط (${profile.intervals.size})" else "التخطي التلقائي متوقف",
                                color = if (autoSkipEnabled) SafeSkipTeal else SafeSkipTextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                    }

                    // Requirement #3: Add Video to Playlist Tool
                    IconButton(
                        onClick = {
                            bumpControlsTimer()
                            showPlaylistSheet = true
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                            contentDescription = "إضافة إلى قائمة التشغيل",
                            tint = SafeSkipAmber,
                        )
                    }

                    // Auto-Skip & XML Intervals Drawer Button
                    IconButton(
                        onClick = {
                            bumpControlsTimer()
                            showSkipSheet = true
                        },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = "فترات التخطي XML",
                                tint = if (autoSkipEnabled) SafeSkipTeal else Color.White,
                            )
                            if (profile.intervals.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 4.dp, y = (-4).dp)
                                        .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                                        .clip(CircleShape)
                                        .background(SafeSkipAmber)
                                        .padding(horizontal = 3.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "${profile.intervals.size}",
                                        color = Color(0xFF111317),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                            }
                        }
                    }

                    // Google Cast MediaRouteButton
                    if (castController.castContext != null) {
                        AndroidView(
                            factory = { ctx ->
                                val themedCtx = ContextThemeWrapper(
                                    ctx,
                                    androidx.appcompat.R.style.Theme_AppCompat_DayNight,
                                )
                                MediaRouteButton(themedCtx).apply {
                                    CastButtonFactory.setUpMediaRouteButton(ctx.applicationContext, this)
                                }
                            },
                            modifier = Modifier.size(40.dp),
                        )
                    }

                    // Wireless Display / Cast Options
                    IconButton(
                        onClick = {
                            bumpControlsTimer()
                            showCastOptionsDialog = true
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenShare,
                            contentDescription = "خيارات البث للشاشة",
                            tint = Color.White,
                        )
                    }
                }

                // Center MX-Style Transport Cluster (hidden while loading spinner is active)
                if (!showLoadingOverlay && playbackError == null && activePlayer != null) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                val target = (activePlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                activePlayer.seekTo(target)
                                currentPosMs = target
                                showHud("⏪ -10 ثوانٍ")
                                bumpControlsTimer()
                            },
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(Color(0x88000000)),
                        ) {
                            Icon(Icons.Default.Replay10, contentDescription = "رجوع 10 ثوانٍ", tint = Color.White, modifier = Modifier.size(28.dp))
                        }

                        FilledIconButton(
                            onClick = {
                                if (activePlayer.isPlaying) {
                                    activePlayer.pause()
                                } else {
                                    activePlayer.play()
                                }
                                bumpControlsTimer()
                            },
                            modifier = Modifier.size(64.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = SafeSkipAmber,
                                contentColor = Color(0xFF111317),
                            ),
                        ) {
                            Icon(
                                imageVector = if (isPlayingState) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlayingState) "إيقاف مؤقت" else "تشغيل",
                                modifier = Modifier.size(36.dp),
                            )
                        }

                        IconButton(
                            onClick = {
                                val target = (activePlayer.currentPosition + 10_000L).coerceAtLeast(0L)
                                activePlayer.seekTo(target)
                                currentPosMs = target
                                showHud("+10 ثوانٍ ⏩")
                                bumpControlsTimer()
                            },
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(Color(0x88000000)),
                        ) {
                            Icon(Icons.Default.Forward10, contentDescription = "تقديم 10 ثوانٍ", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    }
                }

                // Bottom Gradient Overlay Bar (Seekbar + All MX-Style Tools Inside Screen)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0x99000000), Color(0xE6000000)),
                            ),
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Interactive Seekbar & Timecodes
                    val safeDuration = durationMs.coerceAtLeast(1L)
                    val displayPosMs = if (isSeeking) (seekDraftFraction * safeDuration).toLong() else currentPosMs
                    val sliderVal = if (isSeeking) seekDraftFraction else (currentPosMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = formatTimecodeMs(displayPosMs),
                            color = SafeSkipAmber,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        )
                        Slider(
                            value = sliderVal,
                            onValueChange = { frac ->
                                isSeeking = true
                                seekDraftFraction = frac
                                bumpControlsTimer()
                            },
                            onValueChangeFinished = {
                                val targetMs = (seekDraftFraction * safeDuration).toLong()
                                activePlayer?.seekTo(targetMs)
                                currentPosMs = targetMs
                                isSeeking = false
                                bumpControlsTimer()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(28.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = SafeSkipAmber,
                                activeTrackColor = SafeSkipAmber,
                                inactiveTrackColor = Color(0x44FFFFFF),
                            ),
                        )
                        Text(
                            text = formatTimecodeMs(durationMs),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }

                    // All Player Tools Embedded Right Inside The Video Overlay (MX Player Style)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OverlayToolButton(
                            icon = Icons.Default.LockOpen,
                            label = "قفل",
                            onClick = {
                                isLocked = true
                                showControls = false
                                showHud("تم قفل الشاشة")
                            },
                        )
                        OverlayToolButton(
                            icon = Icons.Default.Speed,
                            label = "${playbackSpeed}x",
                            highlighted = playbackSpeed != 1.0f,
                            onClick = {
                                bumpControlsTimer()
                                showSpeedDialog = true
                            },
                        )
                        OverlayToolButton(
                            icon = Icons.Default.ClosedCaption,
                            label = "الترجمة والجودة",
                            onClick = {
                                bumpControlsTimer()
                                showTracksDialog = true
                            },
                        )
                        OverlayToolButton(
                            icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                            label = "للقائمة",
                            onClick = {
                                bumpControlsTimer()
                                showPlaylistSheet = true
                            },
                        )
                        OverlayToolButton(
                            icon = Icons.Default.UploadFile,
                            label = "ملف XML",
                            onClick = {
                                bumpControlsTimer()
                                onLoadXmlForCurrentVideo()
                            },
                        )
                        OverlayToolButton(
                            icon = Icons.Default.Bedtime,
                            label = if (sleepTimerRemainingSec > 0) "${sleepTimerRemainingSec / 60}د" else "مؤقت",
                            highlighted = sleepTimerRemainingSec > 0,
                            onClick = {
                                bumpControlsTimer()
                                showSleepDialog = true
                            },
                        )
                        OverlayToolButton(
                            icon = Icons.Default.PictureInPictureAlt,
                            label = "مصغّرة",
                            onClick = onEnterPip,
                        )
                        OverlayToolButton(
                            icon = Icons.Default.AspectRatio,
                            label = resizeOptions[resizeIndex].label,
                            onClick = {
                                resizeIndex = (resizeIndex + 1) % resizeOptions.size
                                showHud("نسبة العرض: ${resizeOptions[resizeIndex].label}")
                                bumpControlsTimer()
                            },
                        )
                        OverlayToolButton(
                            icon = if (isLandscapeFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            label = if (isLandscapeFullscreen) "عمودي" else "تدوير",
                            highlighted = isLandscapeFullscreen,
                            onClick = { toggleFullscreen() },
                        )
                    }
                }
            }
        }

        // 5. Gesture / Action HUD Pill
        hudMessage?.let { msg ->
            Surface(
                color = Color(0xDD111317),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp),
            ) {
                Text(
                    text = msg,
                    color = SafeSkipAmber,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                )
            }
        }

        // 6. Screen Lock Unlock Floating Button
        if (isLocked) {
            IconButton(
                onClick = {
                    isLocked = false
                    showControls = true
                    bumpControlsTimer()
                    showHud("تم فتح قفل الشاشة")
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(14.dp)
                    .background(Color(0xBB111317), CircleShape),
            ) {
                Icon(Icons.Default.Lock, contentDescription = "فتح القفل", tint = SafeSkipAmber)
            }
        }

        // 7. Active Blur / Mute Guard Badge
        skipState.activeOverlayInterval?.let { activeIv ->
            Surface(
                color = Color(0xDD111317),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 56.dp, end = 12.dp),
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

        // 8. Auto-Skip Toast with Undo Button
        skipState.lastSkippedInterval?.let { skipped ->
            Surface(
                color = Color(0xEE14171D),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = if (showControls) 104.dp else 16.dp),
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
                            Text("تم التخطي تلقائياً", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = Color.White)
                            Text(
                                "${skipped.label} (${formatTimecodeMs(skipped.startMs)} → ${formatTimecodeMs(skipped.endMs)})",
                                style = MaterialTheme.typography.labelSmall,
                                color = SafeSkipTextSecondary,
                            )
                        }
                    }
                    if (activePlayer != null) {
                        TextButton(onClick = { skipEngine.bypassIntervalOnce(skipped, activePlayer) }) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("مشاهدة")
                        }
                    }
                }
            }
        }
    }

    // --- Modal Bottom Sheet: Add Current Video to Playlist (Requirement #3) ---
    if (showPlaylistSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPlaylistSheet = false },
            containerColor = SafeSkipSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "إضافة الفيديو إلى قائمة التشغيل",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = SafeSkipTextPrimary,
                )
                Text(
                    text = profile.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = SafeSkipTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // Quick Create New Playlist Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newPlaylistName,
                        onValueChange = { newPlaylistName = it },
                        placeholder = { Text("إنشاء قائمة جديدة...", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val clean = newPlaylistName.trim()
                            if (clean.isNotEmpty()) {
                                onCreatePlaylist(clean)
                                newPlaylistName = ""
                                showHud("تم إنشاء قائمة \"$clean\"")
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SafeSkipAmber, contentColor = Color(0xFF111317)),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إنشاء")
                    }
                }

                if (playlists.isEmpty()) {
                    Text(
                        text = "لا توجد قوائم تشغيل بعد — أنشئ قائمة جديدة بالأعلى ثم اضغط عليها للإضافة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafeSkipTextSecondary,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 260.dp),
                    ) {
                        items(playlists, key = { it.id }) { pl ->
                            Surface(
                                color = SafeSkipElevated,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onAddToPlaylist(pl.id, profile)
                                        showPlaylistSheet = false
                                        showHud("تمت الإضافة إلى \"${pl.name}\" ✓")
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(Icons.Default.PlaylistPlay, contentDescription = null, tint = SafeSkipAmber)
                                        Column {
                                            Text(pl.name, fontWeight = FontWeight.SemiBold, color = SafeSkipTextPrimary)
                                            Text("${pl.items.size} فيديو", style = MaterialTheme.typography.labelSmall, color = SafeSkipTextSecondary)
                                        }
                                    }
                                    Icon(Icons.Default.Add, contentDescription = "إضافة", tint = SafeSkipTeal)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // --- Modal Bottom Sheet: SafeSkip Auto-Skip & XML Intervals ---
    if (showSkipSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSkipSheet = false },
            containerColor = SafeSkipSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Switch(checked = autoSkipEnabled, onCheckedChange = { autoSkipEnabled = it })
                }

                OutlinedButton(
                    onClick = {
                        showSkipSheet = false
                        onLoadXmlForCurrentVideo()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, tint = SafeSkipAmber, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تحميل ملف فترات تخطي XML")
                }

                Text(
                    text = "فترات التخطي (${profile.intervals.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )

                if (profile.intervals.isEmpty()) {
                    Text(
                        text = "لا توجد فترات تخطي محمّلة لهذا الفيديو.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafeSkipTextSecondary,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .heightIn(max = 300.dp)
                            .padding(bottom = 16.dp),
                    ) {
                        items(profile.intervals, key = { it.id }) { iv ->
                            IntervalRowCard(
                                interval = iv,
                                onPreview = {
                                    activePlayer?.seekTo((iv.startMs - 2000L).coerceAtLeast(0L))
                                    showSkipSheet = false
                                },
                                onToggle = { onToggleInterval(iv.id) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Playback Speed Dialog
    if (showSpeedDialog) {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = { Text("سرعة التشغيل") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    speeds.forEach { spd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    playbackSpeed = spd
                                    showHud("سرعة التشغيل: ${spd}x")
                                    showSpeedDialog = false
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${spd}x", fontWeight = if (spd == playbackSpeed) FontWeight.Bold else FontWeight.Normal)
                            RadioButton(
                                selected = spd == playbackSpeed,
                                onClick = {
                                    playbackSpeed = spd
                                    showSpeedDialog = false
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSpeedDialog = false }) { Text("إغلاق") }
            },
        )
    }

    // Sleep Timer Dialog
    if (showSleepDialog) {
        val options = listOf(0 to "إيقاف المؤقت", 15 to "15 دقيقة", 30 to "30 دقيقة", 45 to "45 دقيقة", 60 to "60 دقيقة")
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("مؤقت النوم التلقائي") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { (mins, label) ->
                        TextButton(
                            onClick = {
                                sleepTimerRemainingSec = mins * 60
                                showHud(if (mins == 0) "تم إلغاء مؤقت النوم" else "سيُوقف الفيديو بعد $mins دقيقة")
                                showSleepDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(label, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepDialog = false }) { Text("إغلاق") }
            },
        )
    }

    // Cast & Wireless Display Dialog
    if (showCastOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showCastOptionsDialog = false },
            title = { Text("البث إلى الشاشات (Casting)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "• لبث الفيديو مباشرةً إلى Chromecast / Google TV / Android TV، اضغط أيقونة Google Cast في الشريط العلوي.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafeSkipTextSecondary,
                    )
                    Text(
                        "• لأجهزة التلفاز الذكية الأخرى (Miracast / Samsung Smart View / شاشات Wi-Fi)، افتح إعدادات البث اللاسلكي في النظام:",
                        style = MaterialTheme.typography.bodySmall,
                        color = SafeSkipTextSecondary,
                    )
                    Button(
                        onClick = {
                            showCastOptionsDialog = false
                            SafeSkipCastController.openSystemWirelessCastSettings(context)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Cast, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("فتح البث اللاسلكي (Miracast / Smart View)")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCastOptionsDialog = false }) { Text("إغلاق") }
            },
        )
    }

    // Audio / Subtitle / Quality Tracks Dialog
    if (showTracksDialog) {
        val currentTracks = exoPlayer?.currentTracks
        val videoGroups = currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_VIDEO } ?: emptyList()
        val audioGroups = currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO } ?: emptyList()
        val textGroups = currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT } ?: emptyList()

        AlertDialog(
            onDismissRequest = { showTracksDialog = false },
            title = { Text("الجودة والترجمة ومسارات الصوت") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            showTracksDialog = false
                            pickSubtitleLauncher.launch(arrayOf("application/x-subrip", "text/vtt", "text/*", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (externalSubtitleUri != null) "تغيير ملف الترجمة (SRT / VTT)" else "تحميل ملف ترجمة خارجي (SRT / VTT)")
                    }

                    if (videoGroups.isNotEmpty()) {
                        Text("جودة الفيديو", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                        videoGroups.forEach { group ->
                            for (i in 0 until group.length) {
                                val fmt = group.getTrackFormat(i)
                                val label = if (fmt.height > 0) "${fmt.height}p" else "تلقائي"
                                TextButton(
                                    onClick = {
                                        exoPlayer?.let { ep ->
                                            ep.trackSelectionParameters = ep.trackSelectionParameters
                                                .buildUpon()
                                                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                                                .build()
                                        }
                                        showHud("الجودة: $label")
                                        showTracksDialog = false
                                    },
                                ) { Text(label) }
                            }
                        }
                    }

                    if (audioGroups.isNotEmpty()) {
                        Text("مسارات الصوت (${audioGroups.size})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                        audioGroups.forEachIndexed { idx, group ->
                            val lang = group.getTrackFormat(0).language ?: "مسار ${idx + 1}"
                            TextButton(
                                onClick = {
                                    exoPlayer?.let { ep ->
                                        ep.trackSelectionParameters = ep.trackSelectionParameters
                                            .buildUpon()
                                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                                            .build()
                                    }
                                    showHud("الصوت: $lang")
                                    showTracksDialog = false
                                },
                            ) { Text(lang) }
                        }
                    }

                    if (textGroups.isNotEmpty()) {
                        Text("مسارات الترجمة المدمجة", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                        textGroups.forEachIndexed { idx, group ->
                            val lang = group.getTrackFormat(0).language ?: "ترجمة ${idx + 1}"
                            TextButton(
                                onClick = {
                                    exoPlayer?.let { ep ->
                                        ep.trackSelectionParameters = ep.trackSelectionParameters
                                            .buildUpon()
                                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
                                            .build()
                                    }
                                    showHud("الترجمة: $lang")
                                    showTracksDialog = false
                                },
                            ) { Text(lang) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTracksDialog = false }) { Text("إغلاق") }
            },
        )
    }
}

@Composable
private fun OverlayToolButton(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        color = if (highlighted) Color(0x4414B8A6) else Color(0x5514171D),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (highlighted) SafeSkipTeal else SafeSkipAmber,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 1,
            )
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
        color = SafeSkipElevated,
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
