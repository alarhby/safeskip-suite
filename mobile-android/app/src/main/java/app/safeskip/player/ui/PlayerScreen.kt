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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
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
import app.safeskip.player.model.SourceType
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
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onBack: () -> Unit,
    onLoadXmlForCurrentVideo: () -> Unit,
    onToggleInterval: (String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    val resolved = remember(profile.sourceUrl, serverBaseUrl, profile.sourceType) {
        SourceResolver.resolve(profile.sourceUrl, serverBaseUrl, profile.sourceType)
    }

    var autoSkipEnabled by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var isLandscapeFullscreen by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var resizeIndex by remember { mutableIntStateOf(0) }
    var sleepTimerRemainingSec by remember { mutableIntStateOf(0) }
    var hudMessage by remember { mutableStateOf<String?>(null) }
    var hudSeq by remember { mutableIntStateOf(0) }
    var externalSubtitleUri by remember { mutableStateOf<Uri?>(null) }

    var showSpeedDialog by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }
    var showTracksDialog by remember { mutableStateOf(false) }
    var showCastOptionsDialog by remember { mutableStateOf(false) }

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

    LaunchedEffect(hudSeq) {
        if (hudMessage != null) {
            delay(1300L)
            hudMessage = null
        }
    }

    val skipEngine = remember { SkipEngine() }
    val skipState by skipEngine.state.collectAsState()

    val isCastConnected = castState.isConnected
    val castDeviceName = castState.deviceName

    val isMegaSource = remember(profile.sourceUrl) {
        app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(profile.sourceUrl)
    }
    val megaLocalServer = remember(isMegaSource) {
        if (isMegaSource) app.safeskip.player.cast.LocalCastMediaServer(context.applicationContext) else null
    }
    var effectivePlayableUrl by remember(resolved.playableUrl, isMegaSource) {
        mutableStateOf(if (isMegaSource) "" else resolved.playableUrl)
    }

    LaunchedEffect(profile.sourceUrl, isMegaSource) {
        if (isMegaSource && megaLocalServer != null) {
            showHud("جارٍ فك تشفير بث MEGA...")
            val served = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                megaLocalServer.startAndServeMega(profile.sourceUrl, loopbackOnly = true)
            }
            if (served != null) {
                effectivePlayableUrl = served.first
            } else {
                showHud("تعذّر فتح رابط MEGA — تأكد من الاتصال وصلاحية الرابط")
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
                .setUri(resolved.playableUrl)
                .setSubtitleConfigurations(listOf(subtitleConfig))
                .build()
            exoPlayer.setMediaItem(item, pos)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = wasPlaying
            showHud("تم تحميل ملف الترجمة")
        }
    }

    // Seamless handoff to app-wide RemoteMediaClient (supports local phone videos & protected web streams!)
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

    DisposableEffect(exoPlayer) {
        skipEngine.reset()
        onDispose {
            exoPlayer?.release()
            // Never release castController here — casting continues uninterrupted!
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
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

    // High-precision 60ms SafeSkip XML monitor (works on BOTH ExoPlayer and Google Cast!)
    LaunchedEffect(activePlayer, profile.intervals, autoSkipEnabled) {
        val player = activePlayer ?: return@LaunchedEffect
        while (true) {
            if (player.isPlaying) {
                skipEngine.evaluate(player, profile.intervals, autoSkipEnabled)
            }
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

    Scaffold(
        topBar = {
            if (!isLandscapeFullscreen) {
                TopAppBar(
                    title = {
                        Column {
                            Text(profile.title, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                            if (isCastConnected) {
                                Text(
                                    text = "متصل بالبث: ${castDeviceName ?: "Google Cast"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SafeSkipTeal,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    },
                    actions = {
                        // Official Google Cast MediaRouteButton (Chromecast / Google TV / Android TV)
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
                                modifier = Modifier.size(42.dp),
                            )
                        }
                        IconButton(onClick = { showCastOptionsDialog = true }) {
                            Icon(
                                imageVector = if (isCastConnected) Icons.Default.CastConnected else Icons.Default.ScreenShare,
                                contentDescription = "خيارات البث للشاشة",
                                tint = if (isCastConnected) SafeSkipTeal else SafeSkipTextPrimary,
                            )
                        }
                        IconButton(onClick = onLoadXmlForCurrentVideo) {
                            Icon(Icons.Default.UploadFile, contentDescription = "تحميل ملف XML", tint = SafeSkipAmber)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = SafeSkipSurface),
                )
            }
        },
        containerColor = SafeSkipBg,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Video Viewport with Touch Gestures (Double-tap seek, Volume & Brightness drag)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isLandscapeFullscreen) Modifier.fillMaxSize()
                        else Modifier.aspectRatio(16f / 9f),
                    )
                    .background(Color.Black)
                    .pointerInput(isLocked, isCastConnected, activePlayer) {
                        if (isLocked || isCastConnected || activePlayer == null) return@pointerInput
                        detectTapGestures(
                            onDoubleTap = { offset ->
                                val isRightHalf = offset.x > size.width / 2f
                                val deltaMs = if (isRightHalf) 10_000L else -10_000L
                                val target = (activePlayer.currentPosition + deltaMs).coerceAtLeast(0L)
                                activePlayer.seekTo(target)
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
                if (isCastConnected) {
                    // Always-visible Cast Remote Control Panel for controlling the TV directly
                    val safeDur = castState.durationMs.coerceAtLeast(1L)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF101318))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Top status row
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
                                Icon(Icons.Default.CastConnected, contentDescription = null, tint = SafeSkipTeal, modifier = Modifier.size(20.dp))
                                Column {
                                    Text(
                                        text = "يُبث على: ${castDeviceName ?: "التلفاز"}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = castState.statusMessage ?: if (autoSkipEnabled) "التخطي التلقائي نشط على التلفاز" else "التخطي التلقائي متوقف",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (castState.statusMessage != null) SafeSkipDanger else SafeSkipTeal,
                                        maxLines = 1,
                                    )
                                }
                            }
                            TextButton(
                                onClick = {
                                    castController.disconnect()
                                    showHud("تم قطع البث عن التلفاز")
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = null, tint = SafeSkipDanger, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("إنهاء البث", color = SafeSkipDanger, style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        // Center tactile transport & TV volume controls (always visible!)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    val vol = castController.adjustVolume(-0.1)
                                    if (vol != null) showHud("صوت التلفاز: $vol%")
                                },
                            ) {
                                Icon(Icons.Default.VolumeDown, contentDescription = "خفض صوت التلفاز", tint = SafeSkipTextPrimary)
                            }
                            IconButton(
                                onClick = {
                                    castController.seekBy(-10_000L)
                                    showHud("⏪ -10 ثوانٍ")
                                },
                            ) {
                                Icon(Icons.Default.Replay10, contentDescription = "رجوع 10 ثوانٍ", tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                            FilledIconButton(
                                onClick = { castController.togglePlayPause() },
                                modifier = Modifier.size(50.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = SafeSkipAmber,
                                    contentColor = Color(0xFF111317),
                                ),
                            ) {
                                Icon(
                                    imageVector = if (castState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "تشغيل / إيقاف على التلفاز",
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    castController.seekBy(10_000L)
                                    showHud("+10 ثوانٍ ⏩")
                                },
                            ) {
                                Icon(Icons.Default.Forward10, contentDescription = "تقديم 10 ثوانٍ", tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                            IconButton(
                                onClick = {
                                    val vol = castController.adjustVolume(0.1)
                                    if (vol != null) showHud("صوت التلفاز: $vol%")
                                },
                            ) {
                                Icon(Icons.Default.VolumeUp, contentDescription = "رفع صوت التلفاز", tint = SafeSkipTextPrimary)
                            }
                            IconButton(
                                onClick = {
                                    val muted = castController.toggleMute()
                                    if (muted != null) {
                                        showHud(if (muted) "تم كتم التلفاز" else "تم إلغاء كتم التلفاز")
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = if (castState.isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                    contentDescription = "كتم التلفاز",
                                    tint = if (castState.isMuted) SafeSkipDanger else SafeSkipTeal,
                                )
                            }
                        }

                        // Bottom interactive TV seek slider + live timecodes
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Slider(
                                value = (castState.positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f),
                                onValueChange = { frac ->
                                    castController.seekTo((frac * safeDur).toLong())
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(26.dp),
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
                                Text(
                                    text = formatTimecodeMs(castState.positionMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SafeSkipAmber,
                                )
                                Text(
                                    text = formatTimecodeMs(castState.durationMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SafeSkipTextSecondary,
                                )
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
                                useController = !isLocked
                                resizeMode = resizeOptions[resizeIndex].mode
                            }
                        },
                        update = { view ->
                            view.player = exoPlayer
                            view.useController = !isLocked
                            view.resizeMode = resizeOptions[resizeIndex].mode
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (skipState.isBlurred) Modifier.blur(26.dp) else Modifier),
                    )
                }

                // Gesture / Action HUD indicator
                hudMessage?.let { msg ->
                    Surface(
                        color = Color(0xDD111317),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                    ) {
                        Text(
                            text = msg,
                            color = SafeSkipAmber,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }

                // Screen Lock unlock button overlay
                if (isLocked) {
                    IconButton(
                        onClick = {
                            isLocked = false
                            showHud("تم فتح قفل الشاشة")
                        },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                            .background(Color(0xBB111317), RoundedCornerShape(50)),
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = "فتح القفل", tint = SafeSkipAmber)
                    }
                }

                // Fullscreen exit button when in landscape
                if (isLandscapeFullscreen && !isLocked) {
                    IconButton(
                        onClick = { toggleFullscreen() },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                            .background(Color(0x99111317), RoundedCornerShape(50)),
                    ) {
                        Icon(Icons.Default.FullscreenExit, contentDescription = "خروج من ملء الشاشة", tint = Color.White)
                    }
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

            if (!isLandscapeFullscreen) {
                // Pro Android Video Player Feature Bar (Horizontal Scrollable)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SafeSkipElevated)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProActionChip(
                        icon = Icons.Default.Fullscreen,
                        label = "ملء الشاشة",
                        onClick = { toggleFullscreen() },
                    )
                    ProActionChip(
                        icon = Icons.Default.PictureInPictureAlt,
                        label = "صورة داخل صورة",
                        onClick = onEnterPip,
                    )
                    ProActionChip(
                        icon = Icons.Default.Speed,
                        label = "${playbackSpeed}x",
                        onClick = { showSpeedDialog = true },
                    )
                    ProActionChip(
                        icon = Icons.Default.AspectRatio,
                        label = resizeOptions[resizeIndex].label,
                        onClick = {
                            resizeIndex = (resizeIndex + 1) % resizeOptions.size
                            showHud("نسبة العرض: ${resizeOptions[resizeIndex].label}")
                        },
                    )
                    ProActionChip(
                        icon = Icons.Default.ClosedCaption,
                        label = "الترجمة والجودة",
                        onClick = { showTracksDialog = true },
                    )
                    ProActionChip(
                        icon = Icons.Default.Bedtime,
                        label = if (sleepTimerRemainingSec > 0) {
                            "${sleepTimerRemainingSec / 60}د"
                        } else "مؤقت النوم",
                        highlighted = sleepTimerRemainingSec > 0,
                        onClick = { showSleepDialog = true },
                    )
                    ProActionChip(
                        icon = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                        label = if (isLocked) "مقفل" else "قفل اللمس",
                        highlighted = isLocked,
                        onClick = {
                            isLocked = !isLocked
                            showHud(if (isLocked) "تم قفل الشاشة" else "تم فتح القفل")
                        },
                    )
                }

                // Auto-skip master toggle strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SafeSkipSurface)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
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
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
                                activePlayer?.seekTo((iv.startMs - 2000L).coerceAtLeast(0L))
                            },
                            onToggle = { onToggleInterval(iv.id) },
                        )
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
                            RadioButton(selected = spd == playbackSpeed, onClick = {
                                playbackSpeed = spd
                                showSpeedDialog = false
                            })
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

    // Cast & Wireless Display Dialog (Google Cast + Miracast / Smart View)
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
private fun ProActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        color = if (highlighted) Color(0x3314B8A6) else SafeSkipSurface,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (highlighted) SafeSkipTeal else SafeSkipAmber,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = SafeSkipTextPrimary,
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
