package app.safeskip.player.player

import androidx.media3.common.Player
import app.safeskip.player.model.SkipAction
import app.safeskip.player.model.SkipInterval
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SkipEngineState(
    val isBlurred: Boolean = false,
    val activeOverlayInterval: SkipInterval? = null,
    val lastSkippedInterval: SkipInterval? = null,
    val lastSkipTimestampMs: Long = 0L,
)

/**
 * Smooth frame-accurate interval engine for Media3 ExoPlayer.
 * Handles SKIP (seamless seek past interval), MUTE (temporary volume mute),
 * and BLUR (visual veil overlay), with anti-loop guard and undo bypass.
 */
class SkipEngine {
    private val _state = MutableStateFlow(SkipEngineState())
    val state: StateFlow<SkipEngineState> = _state.asStateFlow()

    private val bypassedIds = mutableSetOf<String>()
    private var autoMuted = false
    private var previousVolume = 1f
    private var lastSkipWallMs = 0L

    fun reset() {
        bypassedIds.clear()
        autoMuted = false
        _state.value = SkipEngineState()
    }

    fun bypassIntervalOnce(interval: SkipInterval, player: Player) {
        bypassedIds.add(interval.id)
        player.seekTo(interval.startMs)
        _state.value = _state.value.copy(lastSkippedInterval = null)
    }

    fun dismissToast() {
        _state.value = _state.value.copy(lastSkippedInterval = null)
    }

    fun evaluate(
        player: Player,
        intervals: List<SkipInterval>,
        autoSkipEnabled: Boolean,
    ) {
        if (!autoSkipEnabled) {
            restoreAudioIfNeeded(player)
            if (_state.value.isBlurred || _state.value.activeOverlayInterval != null) {
                _state.value = _state.value.copy(isBlurred = false, activeOverlayInterval = null)
            }
            return
        }

        val posMs = player.currentPosition
        val active = intervals.firstOrNull { iv ->
            iv.enabled &&
                !bypassedIds.contains(iv.id) &&
                posMs >= iv.startMs &&
                posMs < (iv.endMs - 80L)
        }

        if (active == null) {
            restoreAudioIfNeeded(player)
            if (_state.value.isBlurred || _state.value.activeOverlayInterval != null) {
                _state.value = _state.value.copy(isBlurred = false, activeOverlayInterval = null)
            }
            return
        }

        when (active.action) {
            SkipAction.SKIP -> {
                val now = System.currentTimeMillis()
                if (now - lastSkipWallMs < 350L) return
                lastSkipWallMs = now

                player.seekTo(active.endMs + 50L)
                _state.value = _state.value.copy(
                    isBlurred = false,
                    activeOverlayInterval = null,
                    lastSkippedInterval = active,
                    lastSkipTimestampMs = now,
                )
            }
            SkipAction.BLUR -> {
                restoreAudioIfNeeded(player)
                _state.value = _state.value.copy(
                    isBlurred = true,
                    activeOverlayInterval = active,
                )
            }
            SkipAction.MUTE -> {
                if (!autoMuted) {
                    previousVolume = player.volume
                    player.volume = 0f
                    autoMuted = true
                }
                _state.value = _state.value.copy(
                    isBlurred = false,
                    activeOverlayInterval = active,
                )
            }
        }
    }

    private fun restoreAudioIfNeeded(player: Player) {
        if (autoMuted) {
            player.volume = previousVolume
            autoMuted = false
        }
    }
}
