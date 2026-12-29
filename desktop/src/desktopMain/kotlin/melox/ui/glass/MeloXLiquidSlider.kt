package melox.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import melox.ui.glass.publicdemo.PublicDampedDragAnimation
import kotlin.math.roundToInt

/** Read-only optical state for assertions; gestures still enter through pointer input. */
internal val MeloXSliderOpticalStateKey = SemanticsPropertyKey<List<Float>>("MeloXSliderOpticalState")

@Composable
fun MeloXLiquidSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onTransientValueChange: (Float) -> Unit = {},
    valueRange: ClosedFloatingPointRange<Float>,
    stepSize: Float = 0f,
    visibilityThreshold: Float = 0.01f,
    modifier: Modifier = Modifier,
    contentDescription: String,
    onValueChangeFinished: () -> Unit = {},
    enabled: Boolean = true,
    compact: Boolean = false,
    activeTrackColor: Color? = null,
    inactiveTrackColor: Color? = null,
) {
    if (melox.ui.desktop.LocalDesktopSettingsPresentation.current) {
        melox.ui.desktop.DesktopSettingsSlider(value, onValueChange, onTransientValueChange, valueRange,
            stepSize, modifier, contentDescription, onValueChangeFinished, enabled)
        return
    }
    require(valueRange.endInclusive > valueRange.start) { "valueRange must not be empty" }
    require(stepSize >= 0f) { "stepSize must be non-negative" }
    val externalValue = quantizeMeloXSliderValue(value, valueRange, stepSize)
    val currentEnabled = rememberUpdatedState(enabled)
    val currentExternalValue = rememberUpdatedState(externalValue)
    var transientValue by remember { mutableFloatStateOf(externalValue) }
    var interacting by remember { mutableStateOf(false) }
    var dirtyDuringInteraction by remember { mutableStateOf(false) }
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnTransientValueChange by rememberUpdatedState(onTransientValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    val steps = if (stepSize > 0f) {
        (((valueRange.endInclusive - valueRange.start) / stepSize).roundToInt() - 1).coerceAtLeast(0)
    } else 0

    LaunchedEffect(externalValue, interacting) {
        if (!interacting) transientValue = externalValue
    }

    fun finish() {
        // Node removal can synchronously finish/cancel the previous detector
        // before its remembered callback is refreshed. Read current state here.
        if (!currentEnabled.value) {
            transientValue = currentExternalValue.value
            interacting = false
            dirtyDuringInteraction = false
            return
        }
        val settled = quantizeMeloXSliderValue(transientValue, valueRange, stepSize)
        val shouldCommit = dirtyDuringInteraction || settled != currentExternalValue.value
        transientValue = settled
        interacting = false
        dirtyDuringInteraction = false
        if (shouldCommit) latestOnValueChange(settled)
        latestOnFinished()
    }

    val semantics = Modifier.semantics(mergeDescendants = true) {
        this.contentDescription = contentDescription
        progressBarRangeInfo = ProgressBarRangeInfo(transientValue, valueRange, steps)
        if (!enabled) disabled()
        if (enabled) setProgress { requested ->
            transientValue = quantizeMeloXSliderValue(requested, valueRange, stepSize)
            finish()
            true
        }
    }
    val backdrop = LocalMeloXLayerBackdrop.current
    if (!compact && (backdrop == null || melox.settings.MeloXSettingsRuntime.frostedGlassEnabled)) {
        Slider(
            value = transientValue,
            onValueChange = {
                interacting = true
                dirtyDuringInteraction = true
                transientValue = it.coerceIn(valueRange)
                latestOnTransientValueChange(transientValue)
            },
            onValueChangeFinished = ::finish,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            modifier = modifier.then(semantics),
        )
        return
    }

    MeloXDesktopLiquidSlider(
        value = { transientValue },
        onValueChange = {
            if (currentEnabled.value) {
                interacting = true
                dirtyDuringInteraction = true
                transientValue = it.coerceIn(valueRange)
                latestOnTransientValueChange(transientValue)
            }
        },
        onValueChangeFinished = ::finish,
        onValueChangeCancelled = {
            transientValue = currentExternalValue.value
            interacting = false
            dirtyDuringInteraction = false
        },
        valueRange = valueRange,
        visibilityThreshold = visibilityThreshold,
        modifier = modifier.then(semantics),
        enabled = enabled,
        compact = compact,
        activeTrackColor = activeTrackColor,
        inactiveTrackColor = inactiveTrackColor,
    )
}

@Composable
private fun MeloXDesktopLiquidSlider(
    value: () -> Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    visibilityThreshold: Float,
    modifier: Modifier = Modifier,
    onValueChangeFinished: () -> Unit = {},
    onValueChangeCancelled: () -> Unit = {},
    enabled: Boolean = true,
    compact: Boolean = false,
    activeTrackColor: Color? = null,
    inactiveTrackColor: Color? = null,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val accentColor = activeTrackColor ?: if (compact) {
        if (dark) Color.White.copy(alpha = 0.92f) else Color(0xFF1D1D1F).copy(alpha = 0.85f)
    } else {
        if (dark) Color(0xFF0091FF) else Color(0xFF0088FF)
    }
    val trackColor = inactiveTrackColor ?: if (compact) {
        if (dark) Color.White.copy(alpha = 0.20f) else Color(0xFF1D1D1F).copy(alpha = 0.14f)
    } else {
        if (dark) Color(0xFF787880).copy(.36f) else Color(0xFF787878).copy(.20f)
    }
    val trackHeight = if (compact) 4.dp else 6.dp
    val thumbWidth = if (compact) 18.dp else 40.dp
    val thumbHeight = if (compact) 12.dp else 24.dp
    val pressedScale = if (compact) 1.24f else 1.5f
    val frosted = melox.settings.MeloXSettingsRuntime.frostedGlassEnabled
    val trackBackdrop = rememberMeloXLayerBackdrop()
    val pageBackdrop = LocalMeloXLayerBackdrop.current

    BoxWithConstraints(
        modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else .45f },
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackWidth = constraints.maxWidth
        val latestTrackWidth by rememberUpdatedState(trackWidth)
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        var didDrag by remember { mutableStateOf(false) }
        val latestOnValueChange by rememberUpdatedState(onValueChange)
        val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
        val latestOnCancelled by rememberUpdatedState(onValueChangeCancelled)
        val dampedDragAnimation = remember(animationScope, valueRange, visibilityThreshold, isLtr, pressedScale) {
            PublicDampedDragAnimation(
                animationScope = animationScope,
                initialValue = value(),
                valueRange = valueRange,
                visibilityThreshold = visibilityThreshold,
                initialScale = 1f,
                pressedScale = pressedScale,
                onDragStarted = { didDrag = false },
                onDragStopped = {
                    if (didDrag) latestOnValueChange(targetValue)
                    latestOnFinished()
                },
                onTap = { latestOnFinished() },
                onDragCancelled = { didDrag = false; latestOnCancelled() },
                onDrag = { _, dragAmount ->
                    if (!didDrag) didDrag = dragAmount.x != 0f
                    val delta = (valueRange.endInclusive - valueRange.start) * (dragAmount.x / latestTrackWidth.coerceAtLeast(1))
                    latestOnValueChange(
                        if (isLtr) (targetValue + delta).coerceIn(valueRange)
                        else (targetValue - delta).coerceIn(valueRange),
                    )
                },
            )
        }
        LaunchedEffect(dampedDragAnimation) {
            snapshotFlow { value() }
                .collectLatest { current ->
                    if (dampedDragAnimation.targetValue != current) {
                        dampedDragAnimation.updateValue(current)
                    }
                }
        }

        Box(Modifier.meloXRecordBackdrop(trackBackdrop)) {
        Box(
            Modifier
                .clip(MeloXShapes.capsule)
                .background(trackColor)
                .pointerInput(animationScope, enabled, isLtr, trackWidth, valueRange) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { position ->
                        val delta = (valueRange.endInclusive - valueRange.start) * (position.x / trackWidth.coerceAtLeast(1))
                        val targetValue = (if (isLtr) valueRange.start + delta
                        else valueRange.endInclusive - delta).coerceIn(valueRange)
                        dampedDragAnimation.animateToValue(targetValue)
                        latestOnValueChange(targetValue)
                        latestOnFinished()
                    }
                }
                .height(trackHeight)
                .fillMaxWidth(),
        )
        Box(
            Modifier
                .clip(MeloXShapes.capsule)
                .background(accentColor)
                .height(trackHeight)
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val width = (constraints.maxWidth * safeGlassProgress(dampedDragAnimation.progress)).roundToInt()
                    layout(width, placeable.height) {
                        placeable.place(0, 0)
                    }
                },
        )
        }
        val p = safeGlassProgress(dampedDragAnimation.pressProgress)
        val useLens = !frosted && (pageBackdrop != null || !compact)
        val thumbGlassModifier = if (useLens) {
            Modifier
                .meloXGlassShadow(MeloXShapes.capsule, if (compact) .75f else 1f, .08f, if (compact) 3.dp else 4.dp)
                .meloXGlassDecoration(
                    MeloXShapes.capsule,
                    if (compact) (0.55f + 0.45f * p).coerceAtMost(1f) else p,
                    if (compact) (2.dp + 2.dp * p) else 4.dp * p,
                    if (compact) (0.25f + 0.55f * p) else p,
                    .14f,
                    rimWidth = if (compact) .5.dp else .5.dp / 1.5f,
                    ambient = true,
                )
                .clip(MeloXShapes.capsule)
                .meloXSampleBackdrop(
                    if (compact) 3.dp * (1f - p * 0.7f) else 8.dp * (1f - p),
                    trackBackdrop,
                    shape = MeloXShapes.capsule,
                    lensHeight = if (compact) (4.dp + 3.dp * p) else if (p > .001f) 10.dp * p else 0.dp,
                    lensAmount = if (compact) (5.dp + 5.dp * p) else if (p > .001f) 14.dp * p else 0.dp,
                    dispersion = !compact || p > .05f,
                    underlay = pageBackdrop,
                    sampleScale = if (compact) Offset(0.85f + 0.15f * p, 0.4f + 0.6f * p) else Offset(2f / 3f + p / 3f, p),
                )
                .drawBehind {
                    val restingFill = if (compact) (0.82f * (1f - p * 0.78f)) else (1f - p)
                    drawRect(Color.White.copy(alpha = restingFill.coerceIn(0f, 1f)))
                }
        } else {
            Modifier
                .meloXGlassShadow(MeloXShapes.capsule, .6f, .10f, 3.dp)
                .clip(MeloXShapes.capsule)
                .drawBehind { drawRect(Color.White.copy(alpha = if (enabled) 0.94f else 0.5f)) }
        }
        Box(
            Modifier
                .graphicsLayer {
                    val progress = safeGlassProgress(dampedDragAnimation.progress)
                    translationX = if (compact) {
                        val travel = (trackWidth - size.width).coerceAtLeast(0f)
                        (travel * progress) * if (isLtr) 1f else -1f
                    } else {
                        (-size.width / 2f + trackWidth * progress)
                            .coerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f) * if (isLtr) 1f else -1f
                    }
                    val velocity = dampedDragAnimation.velocity.glassFinite() / 10f
                    scaleX = (dampedDragAnimation.scaleX.glassFinite() / (1f - (velocity * 0.75f).coerceIn(-0.2f, 0.2f))).glassFinite()
                    scaleY = (dampedDragAnimation.scaleY.glassFinite() * (1f - (velocity * 0.25f).coerceIn(-0.2f, 0.2f))).glassFinite()
                }
                .then(if (enabled) dampedDragAnimation.modifier else Modifier)
                .semantics {
                    this[MeloXSliderOpticalStateKey] = listOf(p, dampedDragAnimation.scaleX, dampedDragAnimation.scaleY)
                }
                .then(thumbGlassModifier)
                .size(thumbWidth, thumbHeight),
        )
    }
}

internal fun quantizeMeloXSliderValue(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    stepSize: Float,
): Float {
    val clamped = value.coerceIn(range.start, range.endInclusive)
    if (stepSize <= 0f) return clamped
    val steps = ((clamped - range.start) / stepSize).roundToInt()
    return (range.start + steps * stepSize).coerceIn(range.start, range.endInclusive)
}
