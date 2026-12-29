package melox.ui.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.kyant.capsule.ContinuousRoundedRectangle
import kotlinx.coroutines.delay
import melox.layout.MeloXDesktopPlayerGeometry
import melox.music.model.MusicTrack
import melox.playback.PlaybackCommands
import melox.settings.MeloXSettingsPreferences
import melox.settings.MeloXSettingsRuntime
import melox.ui.foundation.MeloXSymbol
import melox.ui.foundation.MeloXSymbolIcon
import melox.ui.glass.meloXGlassSurface
import melox.ui.screens.MeloXPlaybackArtworkImage
import melox.ui.screens.nativeCoverId
import melox.ui.theme.MeloXDesktopDisplayFontFamily
import melox.ui.theme.MeloXDesktopTextFontFamily
import melox.ui.navigation.meloXPlayerPullDown

private enum class DesktopPlayerPage { Artwork, Lyrics, Queue }

/** macOS 27 Apple Music Now Playing scene with unified Liquid Glass controls over dynamic flowing light. */
@Composable
internal fun MeloXDesktopNowPlaying(
    track: MusicTrack,
    onDismiss: () -> Unit,
    onActions: () -> Unit,
    actionsVisible: Boolean = false,
    onActionsAnchor: ((Rect) -> Unit)? = null,
    onSing: () -> Unit = {},
    singVisible: Boolean = false,
    onSingAnchor: ((Rect) -> Unit)? = null,
    onSoundProfile: () -> Unit = {},
    soundProfileVisible: Boolean = false,
    onSoundProfileAnchor: ((Rect) -> Unit)? = null,
    immersiveFullscreen: Boolean = false,
    onEnterImmersive: (() -> Unit)? = null,
    immersiveHintDurationMs: Long = 3400L,
) {
    val state by melox.playback.MeloXPlaybackOutput.state.collectAsState()
    val volume by melox.playback.MeloXPlaybackOutput.volumeLevel.collectAsState()
    val vocalLevel by melox.playback.MeloXSingModeState.vocalLevel.collectAsState()
    val singAttenuating = vocalLevel < 0.995f
    val soundProfile by melox.playback.MeloXSoundProfileState.current.collectAsState()
    val soundProfileActive = soundProfile != melox.playback.MeloXSoundProfile.Off
    val density = LocalDensity.current
    val rememberPage = MeloXSettingsPreferences.boolean("playback_remember_page", true)
    var page by remember(rememberPage) {
        mutableStateOf(if (rememberPage) DesktopPlayerPage.entries.firstOrNull {
            it.name == MeloXSettingsPreferences.string("desktop_playback_last_page", "Lyrics")
        } ?: DesktopPlayerPage.Lyrics else DesktopPlayerPage.Lyrics)
    }
    var showImmersiveHint by remember { mutableStateOf(false) }
    LaunchedEffect(immersiveFullscreen) {
        if (immersiveFullscreen) {
            showImmersiveHint = true
            delay(immersiveHintDurationMs)
            showImmersiveHint = false
        } else {
            showImmersiveHint = false
        }
    }
    fun select(destination: DesktopPlayerPage) {
        page = if (page == destination) DesktopPlayerPage.Artwork else destination
        if (rememberPage) MeloXSettingsPreferences.setString("desktop_playback_last_page", page.name)
    }
    val motionMs = if (MeloXSettingsRuntime.reduceMotion) 0 else 300
    var sceneTopPx by remember { mutableFloatStateOf(0f) }
    var sceneHeightPx by remember { mutableIntStateOf(0) }
    var transportBottomPx by remember { mutableStateOf<Float?>(null) }
    CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = MeloXDesktopTextFontFamily, color = Color.White)) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                sceneTopPx = it.positionInRoot().y
                sceneHeightPx = it.size.height
            }
            .testTag("now-playing")
            .meloXPlayerPullDown(page == DesktopPlayerPage.Artwork, onDismiss),
    ) {
        val geometry = MeloXDesktopPlayerGeometry(maxWidth.value, maxHeight.value)
        val scale = geometry.scale
        val playerX by animateFloatAsState(if (page == DesktopPlayerPage.Artwork) (maxWidth.value - geometry.playerWidth) / 2 else geometry.playerLeading,
            tween(motionMs), label = "desktop-player-column-x")
        Column(Modifier.offset(x = playerX.dp, y = geometry.chromeHeight.dp)
            .width(geometry.playerWidth.dp).height((maxHeight.value - geometry.chromeHeight).coerceAtLeast(0f).dp)
            .testTag("desktop-player-column")) {
            // artworkSize is the PAUSED layout slot; SwiftUI expands it around
            // its centre by 1/.74 during playback without moving the metadata.
            val expanded = state.isPlaying || !MeloXSettingsRuntime.artworkMotionEnabled
            val artworkScale by animateFloatAsState(if (expanded) 1f / .74f else 1f,
                tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 480), label = "desktop-artwork-playing")
            val shape = remember { ContinuousRoundedRectangle(14.dp) }
            Box(Modifier.fillMaxWidth().padding(top = geometry.artworkTop.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(geometry.artworkSize.dp)
                        .graphicsLayer { scaleX = artworkScale; scaleY = artworkScale }
                        .shadow(
                            if (state.isPlaying) 32.dp else 16.dp,
                            shape,
                            ambientColor = Color.Black.copy(alpha = if (state.isPlaying) .40f else .22f),
                            spotColor = Color.Black.copy(alpha = if (state.isPlaying) .40f else .22f),
                        )
                        .clip(shape)
                        .border(0.6.dp, Color.White.copy(alpha = 0.16f), shape),
                ) {
                    MeloXPlaybackArtworkImage(
                        track.nativeCoverId(),
                        track.artworkUrl,
                        Color(0xFF2B2C34),
                        Modifier.fillMaxSize().testTag("desktop-player-artwork"),
                        contentDescription = track.title,
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = geometry.metadataTop.dp).testTag("desktop-player-metadata"),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy((7 * scale).dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((4 * scale).dp)) {
                    Text(
                        track.title,
                        fontFamily = MeloXDesktopDisplayFontFamily,
                        fontSize = (19 * scale).sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(listOf(track.artistText, track.album?.name.orEmpty()).filter(String::isNotBlank)
                        .joinToString(desktopString("ui.common.title_detail_separator")),
                        color = Color.White.copy(alpha = .66f), fontSize = (14 * scale).sp,
                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DesktopPlayerCircleButton(
                    symbol = MeloXSymbol.Waveform,
                    tag = "player-sound-profile",
                    label = collectionUiText("音效模式", "Sound Profile"),
                    scale = scale,
                    accentTint = if (soundProfileActive) melox.ui.theme.MeloXColors.AppleMusicAccentDark else null,
                    iconTint = if (soundProfileActive) Color.White else null,
                    active = soundProfileVisible,
                    state = "profile=${soundProfile.storageKey}",
                    modifier = if (onSoundProfileAnchor != null) {
                        Modifier.onGloballyPositioned { onSoundProfileAnchor(it.boundsInRoot()) }
                    } else Modifier,
                    onClick = onSoundProfile,
                )
                DesktopPlayerCircleButton(
                    symbol = MeloXSymbol.MusicMic,
                    tag = "player-sing",
                    label = collectionUiText("沉浸式唱歌", "Sing"),
                    scale = scale,
                    accentTint = if (singAttenuating) melox.ui.theme.MeloXColors.AppleMusicAccentDark else null,
                    iconTint = if (singAttenuating) Color.White else null,
                    active = singVisible,
                    state = "vocal=${(vocalLevel * 100f).roundToInt()}%",
                    modifier = if (onSingAnchor != null) {
                        Modifier.onGloballyPositioned { onSingAnchor(it.boundsInRoot()) }
                    } else Modifier,
                    onClick = onSing,
                )
                DesktopPlayerFavorite(track, scale, actionsVisible)
                DesktopPlayerCircleButton(
                    symbol = MeloXSymbol.Ellipsis,
                    tag = "player-actions",
                    label = desktopString("ui.common.more"),
                    scale = scale,
                    active = actionsVisible,
                    modifier = if (onActionsAnchor != null) {
                        Modifier.onGloballyPositioned { onActionsAnchor(it.boundsInRoot()) }
                    } else Modifier,
                    onClick = onActions,
                )
            }
            Box(Modifier.fillMaxWidth().padding(top = (22 * scale).dp)) { DesktopPlayerProgress(scale) }
            DesktopTransport(
                Modifier
                    .fillMaxWidth()
                    .padding(top = (22 * scale).dp)
                    .onGloballyPositioned { transportBottomPx = it.boundsInRoot().bottom }
                    .testTag("desktop-player-transport"),
                Color.White,
                prominent = true,
                scale = scale,
            )
        }
        Box(Modifier.offset(x = geometry.panelLeading.dp, y = geometry.chromeHeight.dp)
            .width((maxWidth.value - geometry.panelLeading - geometry.panelTrailing).coerceAtLeast(1f).dp)
            .height((maxHeight.value - geometry.chromeHeight).coerceAtLeast(1f).dp).testTag("desktop-player-panel")) {
            AnimatedContent(page, transitionSpec = { fadeIn(tween(motionMs)) togetherWith fadeOut(tween(motionMs)) }, label = "desktop-player-page") { destination ->
                when (destination) {
                    DesktopPlayerPage.Queue -> DesktopQueueInspector(true, prominent = true)
                    DesktopPlayerPage.Lyrics -> Box(Modifier.padding(top = 40.dp)) {
                        DesktopLyrics(track, Color.White, focusOffset = geometry.lyricsFocusOffset)
                    }
                    DesktopPlayerPage.Artwork -> Unit
                }
            }
        }
        // macOS 27 Liquid Glass window accessories above expanded artwork and content hit targets.
        Row(
            Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!immersiveFullscreen) {
                Box(
                    Modifier
                        .size(36.dp)
                        .meloXGlassSurface(
                            shape = CircleShape,
                            tint = Color.White.copy(alpha = 0.06f),
                            surfaceColor = Color.White.copy(alpha = 0.08f),
                            blurRadius = 6.dp,
                            lensRadius = 14.dp,
                            refractionHeight = 8.dp,
                            dark = true,
                        )
                        .border(0.6.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    DesktopIconButton(MeloXSymbol.XMark, "player-collapse", desktopString("ui.common.close"), Color.White, onClick = onDismiss)
                }
            }
            Spacer(Modifier.weight(1f))
            DesktopPluginEntries(melox.plugin.PluginUiSlot.PlayerPage, resource = track.id)
            if (!immersiveFullscreen && onEnterImmersive != null) {
                DesktopImmersiveExpandButton(onClick = onEnterImmersive)
            }
            Row(
                Modifier
                    .height(38.dp)
                    .meloXGlassSurface(
                        shape = CircleShape,
                        tint = Color.White.copy(alpha = 0.06f),
                        surfaceColor = Color.White.copy(alpha = 0.08f),
                        blurRadius = 8.dp,
                        lensRadius = 18.dp,
                        refractionHeight = 10.dp,
                        dark = true,
                    )
                    .border(0.6.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                    .padding(start = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (melox.settings.MeloXSettingsRuntime.showVolumeSlider) DesktopPlayerVolume(volume)
                DesktopVolumeMute(volume)
            }
        }
        // Immersive fullscreen Liquid Glass Esc hint pill.
        AnimatedVisibility(
            visible = showImmersiveHint,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
            enter = fadeIn(tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 260)) +
                slideInVertically(
                    animationSpec = if (MeloXSettingsRuntime.reduceMotion) tween(0) else spring(dampingRatio = 0.84f, stiffness = 420f),
                ) { -it / 2 } +
                scaleIn(tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 260), initialScale = 0.92f),
            exit = fadeOut(tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 320)) +
                slideOutVertically(tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 320)) { -it / 3 } +
                scaleOut(tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 320), targetScale = 0.95f),
        ) {
            val rimBrush = remember {
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.16f)))
            }
            Row(
                Modifier
                    .testTag("desktop-player-immersive-hint")
                    .shadow(18.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.32f), spotColor = Color.Black.copy(alpha = 0.36f))
                    .meloXGlassSurface(
                        shape = CircleShape,
                        tint = Color.White.copy(alpha = 0.06f),
                        surfaceColor = Color(0xFF0E1016).copy(alpha = 0.34f),
                        blurRadius = 16.dp,
                        lensRadius = 18.dp,
                        refractionHeight = 10.dp,
                        dark = true,
                    )
                    .border(0.7.dp, rimBrush, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    collectionUiText("按", "Press"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.90f),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.36f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 1.5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Esc",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
                Text(
                    collectionUiText("退出沉浸模式", "to exit immersive mode"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.90f),
                )
            }
        }
        val measuredTransportBottom = transportBottomPx
        val pageSwitcherModifier = if (measuredTransportBottom != null && sceneHeightPx > 0) {
            val pillHeightPx = with(density) { 38.dp.toPx() }
            val verticalHitPadPx = with(density) { 9.dp.toPx() }
            val minPillTopPx = with(density) { 64.dp.toPx() }
            val maxPillTopPx = (sceneHeightPx - pillHeightPx - with(density) { 10.dp.toPx() }).coerceAtLeast(minPillTopPx)
            val alignedPillTopPx = ((measuredTransportBottom - sceneTopPx) - pillHeightPx).coerceIn(minPillTopPx, maxPillTopPx)
            val containerTopPx = (alignedPillTopPx - verticalHitPadPx).roundToInt()
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = 10.dp)
                .offset { IntOffset(0, containerTopPx) }
        } else {
            Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 10.dp)
        }
        Box(pageSwitcherModifier.size(92.dp, 56.dp).testTag("desktop-player-page-switcher"), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(76.dp, 38.dp)
                    .testTag("desktop-player-page-switcher-pill")
                    .meloXGlassSurface(
                        shape = CircleShape,
                        tint = Color.White.copy(alpha = 0.06f),
                        surfaceColor = Color.White.copy(alpha = 0.09f),
                        blurRadius = 8.dp,
                        lensRadius = 16.dp,
                        refractionHeight = 10.dp,
                        dark = true,
                    )
                    .border(0.6.dp, Color.White.copy(alpha = 0.24f), CircleShape),
            )
            val selectionX by animateFloatAsState(if (page == DesktopPlayerPage.Queue) 18f else -18f, tween(motionMs), label = "desktop-page-selection")
            if (page != DesktopPlayerPage.Artwork) Box(Modifier.offset(x = selectionX.dp).size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = .90f)))
            for ((destination, symbol, tag, label, x) in listOf(
                PageButton(DesktopPlayerPage.Lyrics, MeloXSymbol.Quote, "desktop-full-lyrics", "ui.desktop.commands.show_lyrics", -18),
                PageButton(DesktopPlayerPage.Queue, MeloXSymbol.ListBullet, "desktop-full-queue", "ui.desktop.commands.show_queue", 18))) {
                Box(Modifier.offset(x = x.dp).size(36.dp, 56.dp).testTag(tag).semantics {
                    selected = page == destination; contentDescription = desktopString(label)
                }.clickable(interactionSource = null, indication = null, role = Role.Button) { select(destination) }, contentAlignment = Alignment.Center) {
                    MeloXSymbolIcon(symbol, size = 15, weight = FontWeight.SemiBold,
                        color = if (page == destination) Color.Black.copy(alpha = .82f) else Color.White)
                }
            }
        }
    }
    }
}

private data class PageButton(val page: DesktopPlayerPage, val symbol: MeloXSymbol, val tag: String, val label: String, val x: Int)

@Composable
private fun DesktopImmersiveExpandButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val label = collectionUiText("进入沉浸全屏", "Enter Immersive Fullscreen")
    Box(
        Modifier
            .size(36.dp)
            .meloXGlassSurface(
                shape = CircleShape,
                tint = Color.White.copy(alpha = 0.06f),
                surfaceColor = Color.White.copy(alpha = if (hovered) 0.16f else 0.08f),
                blurRadius = 6.dp,
                lensRadius = 14.dp,
                refractionHeight = 8.dp,
                dark = true,
            )
            .border(0.6.dp, Color.White.copy(alpha = if (hovered) 0.30f else 0.18f), CircleShape)
            .hoverable(interaction)
            .testTag("desktop-player-immersive-enter")
            .semantics { contentDescription = label }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(14.dp)) {
            val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val pad = 1.4.dp.toPx()
            val arm = 4.6.dp.toPx()
            val topRight = Path().apply {
                moveTo(size.width - pad - arm, pad)
                lineTo(size.width - pad, pad)
                lineTo(size.width - pad, pad + arm)
            }
            val bottomLeft = Path().apply {
                moveTo(pad + arm, size.height - pad)
                lineTo(pad, size.height - pad)
                lineTo(pad, size.height - pad - arm)
            }
            drawPath(topRight, Color.White.copy(alpha = 0.94f), style = stroke)
            drawPath(bottomLeft, Color.White.copy(alpha = 0.94f), style = stroke)
            drawLine(
                Color.White.copy(alpha = 0.94f),
                start = Offset(size.width - pad - 0.5f, pad + 0.5f),
                end = Offset(size.width * 0.56f, size.height * 0.44f),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                Color.White.copy(alpha = 0.94f),
                start = Offset(pad + 0.5f, size.height - pad - 0.5f),
                end = Offset(size.width * 0.44f, size.height * 0.56f),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun DesktopPlayerCircleButton(
    symbol: MeloXSymbol,
    tag: String,
    label: String,
    scale: Float,
    enabled: Boolean = true,
    accentTint: Color? = null,
    iconTint: Color? = null,
    active: Boolean = false,
    state: String? = null,
    loading: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val size = (30 * scale).dp
    Box(
        modifier
            .size(size)
            .meloXGlassSurface(
                shape = CircleShape,
                enabled = enabled,
                tint = accentTint?.copy(alpha = 0.22f) ?: Color.White.copy(alpha = if (active) 0.12f else 0.05f),
                surfaceColor = accentTint?.copy(alpha = if (active && enabled) 0.34f else if (hovered && enabled) 0.28f else 0.22f)
                    ?: Color.White.copy(alpha = if (active && enabled) 0.24f else if (hovered && enabled) 0.18f else 0.11f),
                blurRadius = 6.dp,
                lensRadius = 12.dp,
                refractionHeight = 6.dp,
                dark = true,
            )
            .border(
                0.6.dp,
                (accentTint ?: Color.White).copy(alpha = if (accentTint != null) 0.55f else if (active) 0.38f else 0.16f),
                CircleShape,
            )
            .hoverable(interaction)
            .testTag(tag)
            .semantics {
                contentDescription = label
                state?.let { stateDescription = it }
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) androidx.compose.material3.CircularProgressIndicator(
            modifier = Modifier.size((14 * scale).dp), color = Color.White, strokeWidth = (1.5f * scale).dp,
        ) else MeloXSymbolIcon(
            symbol,
            size = (13 * scale).toInt(),
            weight = FontWeight.SemiBold,
            color = (iconTint ?: accentTint ?: Color.White).copy(alpha = if (enabled) 1f else .35f),
        )
    }
}

@Composable
private fun DesktopVolumeMute(volume: Float) {
    val dlna by melox.dlna.DlnaSession.state.collectAsState()
    val enabled = dlna.device == null || dlna.device?.rendering != null
    var unmuted by remember { mutableFloatStateOf(volume.takeIf { it > .001f } ?: 1f) }
    LaunchedEffect(volume) { if (volume > .001f) unmuted = volume }
    Box(Modifier.size(30.dp).clip(CircleShape).testTag("desktop-full-mute").semantics { contentDescription = desktopString("ui.desktop.player.toggle_mute") }
        .clickable(enabled = enabled, role = Role.Button) {
            PlaybackCommands.playerController()?.setVolume(if (volume <= .001f) unmuted.coerceAtLeast(.2f) else 0f, persist = true)
        }, contentAlignment = Alignment.Center) {
        val symbol = when { volume <= .001f -> MeloXSymbol.VolumeMuted; volume < .35f -> MeloXSymbol.VolumeLow
            volume < .7f -> MeloXSymbol.Volume; else -> MeloXSymbol.VolumeHigh }
        MeloXSymbolIcon(symbol, size = 15, weight = FontWeight.SemiBold, color = Color.White.copy(alpha = if (enabled) 0.94f else .35f))
    }
}
