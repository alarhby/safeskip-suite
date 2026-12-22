package app.safeskip.player.cast

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.framework.CastContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages Google Cast (Chromecast / Google TV) session lifecycle via Media3 CastPlayer,
 * includes an embedded LocalCastMediaServer so local phone videos stream over Wi-Fi HTTP
 * to the TV, and exposes TV volume/mute/disconnect controls.
 */
@UnstableApi
class SafeSkipCastController(private val context: Context) {

    private val localServer = LocalCastMediaServer(context.applicationContext)

    private val _isCastAvailable = MutableStateFlow(false)
    val isCastAvailable: StateFlow<Boolean> = _isCastAvailable.asStateFlow()

    private val _castDeviceName = MutableStateFlow<String?>(null)
    val castDeviceName: StateFlow<String?> = _castDeviceName.asStateFlow()

    val castContext: CastContext? = runCatching {
        CastContext.getSharedInstance(context.applicationContext)
    }.getOrNull()

    val castPlayer: CastPlayer? = castContext?.let { ctx ->
        CastPlayer(ctx).apply {
            setSessionAvailabilityListener(object : SessionAvailabilityListener {
                override fun onCastSessionAvailable() {
                    _castDeviceName.value = ctx.sessionManager.currentCastSession?.castDevice?.friendlyName
                    _isCastAvailable.value = true
                }

                override fun onCastSessionUnavailable() {
                    _castDeviceName.value = null
                    _isCastAvailable.value = false
                    localServer.stop()
                }
            })
            _isCastAvailable.value = isCastSessionAvailable
            if (isCastSessionAvailable) {
                _castDeviceName.value = ctx.sessionManager.currentCastSession?.castDevice?.friendlyName
            }
        }
    }

    /**
     * Starts the local HTTP 206 Range server for a local phone video URI and returns
     * a Wi-Fi HTTP URL reachable by Chromecast / Smart TV.
     */
    fun serveLocalVideoForCast(localUri: Uri): String? = localServer.startAndServe(localUri)

    fun stopLocalServer() {
        localServer.stop()
    }

    fun buildCastMediaItem(url: String, title: String, isHls: Boolean, explicitMime: String? = null): MediaItem {
        val mime = explicitMime ?: when {
            isHls || url.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
            url.endsWith(".webm", ignoreCase = true) -> MimeTypes.VIDEO_WEBM
            url.endsWith(".mkv", ignoreCase = true) -> MimeTypes.VIDEO_MATROSKA
            else -> MimeTypes.VIDEO_MP4
        }
        return MediaItem.Builder()
            .setUri(url)
            .setMimeType(mime)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
    }

    fun adjustCastVolume(delta: Double): Int? {
        val session = castContext?.sessionManager?.currentCastSession ?: return null
        return runCatching {
            val next = (session.volume + delta).coerceIn(0.0, 1.0)
            session.volume = next
            (next * 100.0).toInt()
        }.getOrNull()
    }

    fun toggleCastMute(): Boolean? {
        val session = castContext?.sessionManager?.currentCastSession ?: return null
        return runCatching {
            val next = !session.isMute
            session.isMute = next
            next
        }.getOrNull()
    }

    fun disconnectCast() {
        runCatching {
            castContext?.sessionManager?.endCurrentSession(true)
        }
        localServer.stop()
    }

    fun release() {
        localServer.stop()
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.release()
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
