package melox.ui.desktop

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import melox.playback.PlaybackCommands
import melox.ui.glass.MeloXLiquidSlider

/** Full-screen Now Playing volume slider using the app's unified compact Liquid Glass optics. */
@Composable
internal fun DesktopPlayerVolume(volume: Float) {
    val dlna by melox.dlna.DlnaSession.state.collectAsState()
    val enabled = dlna.device == null || dlna.device?.rendering != null
    fun applyVolume(raw: Float, persist: Boolean) {
        val clamped = raw.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 1f
        val controller = PlaybackCommands.playerController()
        if (controller != null) {
            controller.setVolume(clamped, persist = persist)
        } else {
            melox.player.AudioPlayer.setVolume(clamped)
            if (persist) melox.playback.MeloXPlaybackModePreferences.setVolume(clamped)
        }
    }
    MeloXLiquidSlider(
        value = volume.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 1f,
        onValueChange = { applyVolume(it, persist = true) },
        onTransientValueChange = { applyVolume(it, persist = false) },
        valueRange = 0f..1f,
        modifier = Modifier.width(118.dp).height(28.dp).testTag("desktop-full-volume"),
        contentDescription = desktopString("ui.player.volume"),
        enabled = enabled,
        compact = true,
        activeTrackColor = Color.White.copy(alpha = 0.92f),
        inactiveTrackColor = Color.White.copy(alpha = 0.22f),
    )
}
