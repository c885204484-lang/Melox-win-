package melox.ui.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.capsule.ContinuousRoundedRectangle
import melox.playback.MeloXSingModeState
import melox.settings.MeloXSettingsRuntime
import melox.ui.foundation.MeloXSymbol
import melox.ui.foundation.MeloXSymbolIcon
import melox.ui.glass.meloXGlassSurface
import melox.ui.navigation.MeloXBackHandler
import melox.ui.theme.MeloXColors
import kotlin.math.roundToInt

/**
 * In-window Liquid Glass vertical vocal volume slider popover for Immersive Sing.
 * Blooms directly out of the Sing microphone button and shrinks smoothly back into it on dismiss.
 * Lowering the slider attenuates lead vocals while accompaniment stays governed by master volume.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun MeloXDesktopPlayerSingPopover(
    visible: Boolean,
    anchorRectInOverlay: Rect?,
    onDismiss: () -> Unit,
    onMountedChanged: (Boolean) -> Unit = {},
) {
    val density = LocalDensity.current
    val vocalLevel by MeloXSingModeState.vocalLevel.collectAsState()
    val morphProgress = remember { Animatable(if (visible) 1f else 0f) }
    var mounted by remember { mutableStateOf(visible) }
    LaunchedEffect(mounted) { onMountedChanged(mounted) }
    LaunchedEffect(visible) {
        if (visible) {
            mounted = true
            if (MeloXSettingsRuntime.reduceMotion) {
                morphProgress.snapTo(1f)
            } else {
                morphProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f, visibilityThreshold = 0.002f),
                )
            }
        } else if (mounted) {
            if (MeloXSettingsRuntime.reduceMotion) {
                morphProgress.snapTo(0f)
            } else {
                morphProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 220, easing = CubicBezierEasing(0.32f, 0f, 0.67f, 1f)),
                )
            }
            mounted = false
        }
    }

    MeloXBackHandler(enabled = visible, priority = 100, onBack = onDismiss)

    if (!mounted) return

    val p = morphProgress.value
    val clamped = p.coerceIn(0f, 1.06f)
    val scale = (0.12f + 0.88f * clamped).coerceAtLeast(0.08f)
    val alpha = (p * 1.45f).coerceIn(0f, 1f)
    val marginPx = with(density) { 16.dp.roundToPx() }
    val gapPx = with(density) { 10.dp.roundToPx() }
    val capsuleShape = remember { ContinuousRoundedRectangle(28.dp) }
    val rimBrush = remember {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.40f),
                Color.White.copy(alpha = 0.16f),
                Color.White.copy(alpha = 0.26f),
            )
        )
    }
    val pivotRef = remember { arrayOf(TransformOrigin(0.5f, 1.0f)) }

    Box(Modifier.fillMaxSize().testTag("desktop-player-sing-host")) {
        if (visible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("desktop-player-sing-scrim")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                var dragging by remember { mutableStateOf(false) }
                val trackWidth by animateDpAsState(
                    targetValue = if (dragging) 13.dp else 10.dp,
                    animationSpec = tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 140),
                    label = "sing-track-width",
                )
                val thumbRadius by animateDpAsState(
                    targetValue = if (dragging) 8.5.dp else 7.dp,
                    animationSpec = tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 140),
                    label = "sing-thumb-radius",
                )
                val attenuating = vocalLevel < 0.995f
                val accent = MeloXColors.AppleMusicAccentDark
                val percent = (vocalLevel * 100f).roundToInt().coerceIn(0, 100)

                Column(
                    Modifier
                        .width(56.dp)
                        .height(210.dp)
                        .graphicsLayer {
                            transformOrigin = pivotRef[0]
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                        }
                        .shadow(
                            elevation = 24.dp,
                            shape = capsuleShape,
                            ambientColor = Color.Black.copy(alpha = 0.40f),
                            spotColor = Color.Black.copy(alpha = 0.46f),
                        )
                        .meloXGlassSurface(
                            shape = capsuleShape,
                            tint = if (attenuating) accent.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.06f),
                            surfaceColor = Color(0xFF0E1016).copy(alpha = 0.36f),
                            blurRadius = 20.dp,
                            lensRadius = 20.dp,
                            refractionHeight = 14.dp,
                            dark = true,
                        )
                        .border(0.8.dp, rimBrush, capsuleShape)
                        .onPointerEvent(PointerEventType.Scroll) { event ->
                            val deltaY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (deltaY != 0f) {
                                val step = if (deltaY < 0f) 0.06f else -0.06f
                                MeloXSingModeState.setVocalLevel(vocalLevel + step)
                            }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .testTag("desktop-player-sing-popover")
                        .semantics {
                            stateDescription = "morph=${"%.2f".format(java.util.Locale.ROOT, p.coerceIn(0f, 1f))};vocal=$percent"
                        }
                        .padding(vertical = 11.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "$percent%",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.5.sp,
                        color = if (attenuating) Color.White else Color.White.copy(alpha = 0.84f),
                        maxLines = 1,
                    )

                    // Vertical Liquid Glass vocal level slider (top = 100% original vocal, bottom = 0% reduced vocal).
                    Box(
                        Modifier
                            .width(38.dp)
                            .height(132.dp)
                            .testTag("desktop-player-sing-slider")
                            .semantics {
                                contentDescription = collectionUiText("人声音量", "Vocal Volume")
                                progressBarRangeInfo = ProgressBarRangeInfo(vocalLevel, 0f..1f)
                                setProgress { target ->
                                    MeloXSingModeState.setVocalLevel(target)
                                    true
                                }
                            }
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val pad = 9.dp.toPx()
                                    val usable = (size.height - pad * 2f).coerceAtLeast(1f)
                                    val level = (1f - ((offset.y - pad) / usable)).coerceIn(0f, 1f)
                                    MeloXSingModeState.setVocalLevel(level)
                                }
                            }
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragStart = { offset ->
                                        dragging = true
                                        val pad = 9.dp.toPx()
                                        val usable = (size.height - pad * 2f).coerceAtLeast(1f)
                                        val level = (1f - ((offset.y - pad) / usable)).coerceIn(0f, 1f)
                                        MeloXSingModeState.setVocalLevel(level)
                                    },
                                    onDragEnd = { dragging = false },
                                    onDragCancel = { dragging = false },
                                ) { change, _ ->
                                    change.consume()
                                    val pad = 9.dp.toPx()
                                    val usable = (size.height - pad * 2f).coerceAtLeast(1f)
                                    val level = (1f - ((change.position.y - pad) / usable)).coerceIn(0f, 1f)
                                    MeloXSingModeState.setVocalLevel(level)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val pad = 9.dp.toPx()
                            val tw = trackWidth.toPx()
                            val trackLeft = (size.width - tw) / 2f
                            val trackTop = pad
                            val trackBottom = size.height - pad
                            val trackHeight = (trackBottom - trackTop).coerceAtLeast(1f)
                            val corner = CornerRadius(tw / 2f)
                            val trackPath = Path().apply {
                                addRoundRect(RoundRect(trackLeft, trackTop, trackLeft + tw, trackBottom, corner))
                            }
                            val fillTop = trackBottom - trackHeight * vocalLevel.coerceIn(0f, 1f)
                            clipPath(trackPath) {
                                drawRect(
                                    color = Color.White.copy(alpha = 0.20f),
                                    topLeft = Offset(trackLeft, trackTop),
                                    size = Size(tw, trackHeight),
                                )
                                if (vocalLevel > 0.002f) {
                                    val fillBrush = if (attenuating) {
                                        Brush.verticalGradient(
                                            colors = listOf(Color.White.copy(alpha = 0.96f), accent.copy(alpha = 0.92f)),
                                            startY = fillTop,
                                            endY = trackBottom,
                                        )
                                    } else {
                                        Brush.verticalGradient(
                                            colors = listOf(Color.White.copy(alpha = 0.96f), Color.White.copy(alpha = 0.86f)),
                                            startY = fillTop,
                                            endY = trackBottom,
                                        )
                                    }
                                    drawRect(
                                        brush = fillBrush,
                                        topLeft = Offset(trackLeft, fillTop),
                                        size = Size(tw, (trackBottom - fillTop).coerceAtLeast(0f)),
                                    )
                                }
                            }
                            // Subtle crisp circular liquid thumb on the current vocal level.
                            val r = thumbRadius.toPx()
                            val thumbCenter = Offset(size.width / 2f, fillTop.coerceIn(trackTop, trackBottom))
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.28f),
                                radius = r + 1.5.dp.toPx(),
                                center = thumbCenter + Offset(0f, 1.dp.toPx()),
                            )
                            drawCircle(
                                color = Color.White.copy(alpha = 0.96f),
                                radius = r,
                                center = thumbCenter,
                            )
                            drawCircle(
                                color = if (attenuating) accent.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.16f),
                                radius = r * 0.34f,
                                center = thumbCenter,
                            )
                        }
                    }

                    // Bottom mic toggle: one click toggles quick karaoke reduction (15%) <-> original vocal (100%).
                    val resetInteraction = remember { MutableInteractionSource() }
                    val resetHovered by resetInteraction.collectIsHoveredAsState()
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    attenuating -> accent.copy(alpha = if (resetHovered) 0.36f else 0.24f)
                                    resetHovered -> Color.White.copy(alpha = 0.18f)
                                    else -> Color.White.copy(alpha = 0.08f)
                                }
                            )
                            .border(
                                0.6.dp,
                                if (attenuating) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.22f),
                                CircleShape,
                            )
                            .hoverable(resetInteraction)
                            .testTag("desktop-player-sing-reset")
                            .semantics {
                                contentDescription = collectionUiText(
                                    if (attenuating) "恢复原唱人声" else "快速降低人声",
                                    if (attenuating) "Restore Original Vocals" else "Quick Reduce Vocals",
                                )
                            }
                            .clickable(role = Role.Button) {
                                MeloXSingModeState.toggleQuickKaraoke()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        MeloXSymbolIcon(
                            MeloXSymbol.MusicMic,
                            size = 13,
                            weight = FontWeight.SemiBold,
                            color = if (attenuating) Color.White else Color.White.copy(alpha = 0.88f),
                        )
                    }
                }
            },
            measurePolicy = { measurables, constraints ->
                val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
                val placeable = measurables.first().measure(childConstraints)
                val layoutW = constraints.maxWidth
                val layoutH = constraints.maxHeight
                val w = placeable.width
                val h = placeable.height
                val anchorCenter = anchorRectInOverlay?.center ?: Offset(layoutW * 0.34f, layoutH * 0.74f)
                val anchorTop = anchorRectInOverlay?.top ?: (anchorCenter.y - 16.dp.toPx())
                val maxX = (layoutW - w - marginPx).coerceAtLeast(marginPx)
                val maxY = (layoutH - h - marginPx).coerceAtLeast(marginPx)
                val menuX = (anchorCenter.x - w / 2f).roundToInt().coerceIn(marginPx, maxX)
                val menuY = (anchorTop - h - gapPx).roundToInt().coerceIn(marginPx, maxY)
                pivotRef[0] = TransformOrigin(
                    pivotFractionX = if (w > 0) (anchorCenter.x - menuX) / w.toFloat() else 0.5f,
                    pivotFractionY = if (h > 0) (anchorCenter.y - menuY) / h.toFloat() else 1.0f,
                )
                layout(layoutW, layoutH) {
                    placeable.place(menuX, menuY)
                }
            },
        )
    }
}
