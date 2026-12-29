package app.safeskip.player.cast

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipAction
import app.safeskip.player.model.SourceType
import app.safeskip.player.player.SourceResolver
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CastPlaybackState(
    val isConnected: Boolean = false,
    val deviceName: String? = null,
    val currentProfile: SafeSkipProfile? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isMuted: Boolean = false,
    val statusMessage: String? = null,
)

/**
 * App-wide Google Cast controller built directly on Google Cast's RemoteMediaClient.
 * Runs local HTTP server & network setup safely on Dispatchers.IO and dispatches
 * RemoteMediaClient.load() on Dispatchers.Main so both local phone videos and protected
 * web streams cast reliably without blocking or crashing the UI thread.
 */
class SafeSkipCastController(private val context: Context) {

    private val localServer = LocalCastMediaServer(context.applicationContext)
    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(CastPlaybackState())
    val state: StateFlow<CastPlaybackState> = _state.asStateFlow()

    private var pendingCast: Triple<SafeSkipProfile, String, Long>? = null
    private var lastSkipWallMs = 0L

    val castContext: CastContext? = runCatching {
        CastContext.getSharedInstance(context.applicationContext)
    }.getOrNull()

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            _state.value = _state.value.copy(statusMessage = "جارٍ الاتصال بالتلفاز...")
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            val name = session.castDevice?.friendlyName ?: "التلفاز"
            _state.value = _state.value.copy(
                isConnected = true,
                deviceName = name,
                isMuted = runCatching { session.isMute }.getOrDefault(false),
                statusMessage = null,
            )
            pendingCast?.let { (profile, baseUrl, startMs) ->
                pendingCast = null
                castProfile(profile, baseUrl, startMs)
            }
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _state.value = _state.value.copy(
                isConnected = false,
                statusMessage = "تعذّر الاتصال بالتلفاز (رمز: $error)",
            )
        }

        override fun onSessionEnding(session: CastSession) {}

        override fun onSessionEnded(session: CastSession, error: Int) {
            localServer.stop()
            _state.value = CastPlaybackState()
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {}

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            val name = session.castDevice?.friendlyName ?: "التلفاز"
            _state.value = _state.value.copy(isConnected = true, deviceName = name)
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {}
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    init {
        castContext?.sessionManager?.let { sm ->
            sm.addSessionManagerListener(sessionListener, CastSession::class.java)
            val existing = sm.currentCastSession
            if (existing != null && existing.isConnected) {
                _state.value = _state.value.copy(
                    isConnected = true,
                    deviceName = existing.castDevice?.friendlyName ?: "التلفاز",
                )
            }
        }
    }

    private fun currentRemoteClient(): RemoteMediaClient? =
        castContext?.sessionManager?.currentCastSession?.remoteMediaClient

    fun castOrQueueProfile(
        profile: SafeSkipProfile,
        serverBaseUrl: String = "",
        startPosMs: Long = 0L,
    ): Boolean {
        if (!_state.value.isConnected) {
            pendingCast = Triple(profile, serverBaseUrl, startPosMs)
            return false
        }
        castProfile(profile, serverBaseUrl, startPosMs)
        return true
    }

    fun castProfile(
        profile: SafeSkipProfile,
        serverBaseUrl: String = "",
        startPosMs: Long = 0L,
    ) {
        val remote = currentRemoteClient()
        if (remote == null) {
            pendingCast = Triple(profile, serverBaseUrl, startPosMs)
            _state.value = _state.value.copy(statusMessage = "اختر التلفاز من نافذة البث لبدء التشغيل")
            return
        }

        _state.value = _state.value.copy(
            currentProfile = profile,
            statusMessage = "جارٍ تجهيز البث للتلفاز...",
        )

        controllerScope.launch {
            val streamPair: Pair<String, String>? = withContext(Dispatchers.IO) {
                val resolved = SourceResolver.resolve(profile.sourceUrl, serverBaseUrl, profile.sourceType)
                val isLocal = resolved.sourceType == SourceType.LOCAL ||
                    resolved.playableUrl.startsWith("content://") ||
                    resolved.playableUrl.startsWith("file://")

                when {
                    app.safeskip.player.mega.MegaNzResolver.isMegaFileUrl(profile.sourceUrl) ->
                        localServer.startAndServeMega(profile.sourceUrl, loopbackOnly = false)
                    isLocal -> localServer.startAndServeLocal(Uri.parse(resolved.playableUrl))
                    profile.httpHeaders.isNotEmpty() -> localServer.startAndProxyWebStream(
                        targetUrl = resolved.playableUrl,
                        headers = profile.httpHeaders,
                        isHls = resolved.sourceType == SourceType.HLS,
                    )
                    else -> {
                        val mime = if (resolved.sourceType == SourceType.HLS || resolved.playableUrl.contains(".m3u8", true)) {
                            "application/x-mpegURL"
                        } else {
                            "video/mp4"
                        }
                        resolved.playableUrl to mime
                    }
                }
            }

            if (streamPair == null) {
                _state.value = _state.value.copy(
                    currentProfile = profile,
                    statusMessage = "تعذّر العثور على شبكة Wi-Fi محلية — تأكد أن الهاتف والتلفاز على نفس الشبكة",
                )
                return@launch
            }

            val activeRemote = currentRemoteClient() ?: return@launch
            val (finalUrl, mimeType) = streamPair
            val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
                putString(MediaMetadata.KEY_TITLE, profile.title.ifBlank { "SafeSkip Video" })
            }
            val mediaInfo = MediaInfo.Builder(finalUrl)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(mimeType)
                .setMetadata(metadata)
                .build()

            val loadRequest = MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .setCurrentTime(startPosMs.coerceAtLeast(0L))
                .build()

            _state.value = _state.value.copy(
                currentProfile = profile,
                positionMs = startPosMs,
                durationMs = (profile.durationSec * 1000.0).toLong().coerceAtLeast(_state.value.durationMs),
                statusMessage = null,
            )

            activeRemote.load(loadRequest)
        }
    }

    fun pollPlaybackAndAutoSkip(autoSkipEnabled: Boolean = true) {
        val remote = currentRemoteClient() ?: return
        val isPlaying = remote.isPlaying
        val posMs = remote.approximateStreamPosition.coerceAtLeast(0L)
        val durMs = remote.streamDuration.takeIf { it > 0L } ?: _state.value.durationMs

        _state.value = _state.value.copy(
            isPlaying = isPlaying,
            positionMs = posMs,
            durationMs = durMs,
        )

        val profile = _state.value.currentProfile ?: return
        if (autoSkipEnabled && isPlaying && profile.intervals.isNotEmpty()) {
            val active = profile.intervals.firstOrNull { iv ->
                iv.enabled && posMs >= iv.startMs && posMs < (iv.endMs - 150L)
            }
            if (active != null && active.action == SkipAction.SKIP) {
                val now = System.currentTimeMillis()
                if (now - lastSkipWallMs > 1200L) {
                    lastSkipWallMs = now
                    seekTo(active.endMs + 100L)
                }
            }
        }
    }

    fun togglePlayPause() {
        val remote = currentRemoteClient() ?: return
        if (remote.isPlaying) remote.pause() else remote.play()
    }

    fun seekTo(positionMs: Long) {
        val remote = currentRemoteClient() ?: return
        val opts = MediaSeekOptions.Builder()
            .setPosition(positionMs.coerceAtLeast(0L))
            .build()
        remote.seek(opts)
        _state.value = _state.value.copy(positionMs = positionMs.coerceAtLeast(0L))
    }

    fun seekBy(deltaMs: Long) {
        val cur = currentRemoteClient()?.approximateStreamPosition ?: _state.value.positionMs
        val maxDur = _state.value.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        seekTo((cur + deltaMs).coerceIn(0L, maxDur))
    }

    fun adjustVolume(delta: Double): Int? {
        val session = castContext?.sessionManager?.currentCastSession ?: return null
        return runCatching {
            val next = (session.volume + delta).coerceIn(0.0, 1.0)
            session.volume = next
            (next * 100.0).toInt()
        }.getOrNull()
    }

    fun toggleMute(): Boolean? {
        val session = castContext?.sessionManager?.currentCastSession ?: return null
        return runCatching {
            val next = !session.isMute
            session.isMute = next
            _state.value = _state.value.copy(isMuted = next)
            next
        }.getOrNull()
    }

    fun disconnect() {
        pendingCast = null
        runCatching { castContext?.sessionManager?.endCurrentSession(true) }
        localServer.stop()
        _state.value = CastPlaybackState()
    }

    fun release() {
        castContext?.sessionManager?.removeSessionManagerListener(sessionListener, CastSession::class.java)
        localServer.stop()
        controllerScope.cancel()
    }

    companion object {
        fun openSystemWirelessCastSettings(context: Context) {
            val intent = Intent(Settings.ACTION_CAST_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }.onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }
}
