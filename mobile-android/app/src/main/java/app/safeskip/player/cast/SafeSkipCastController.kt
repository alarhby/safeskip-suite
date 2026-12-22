package app.safeskip.player.cast

import android.content.Context
import android.content.Intent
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
 * safely degrading when Google Play Services is unavailable on a device.
 */
@UnstableApi
class SafeSkipCastController(context: Context) {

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
                }
            })
            _isCastAvailable.value = isCastSessionAvailable
            if (isCastSessionAvailable) {
                _castDeviceName.value = ctx.sessionManager.currentCastSession?.castDevice?.friendlyName
            }
        }
    }

    fun buildCastMediaItem(url: String, title: String, isHls: Boolean): MediaItem {
        val mime = if (isHls || url.contains(".m3u8", ignoreCase = true)) {
            MimeTypes.APPLICATION_M3U8
        } else {
            MimeTypes.VIDEO_MP4
        }
        return MediaItem.Builder()
            .setUri(url)
            .setMimeType(mime)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
    }

    fun release() {
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.release()
    }

    companion object {
        /**
         * Opens Android system Wireless Display / Miracast / Smart View settings
         * for non-Chromecast TVs and external receivers.
         */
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
