package melox.ui.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.capsule.ContinuousRoundedRectangle
import melox.playback.MeloXSoundProfile
import melox.playback.MeloXSoundProfileState
import melox.settings.MeloXSettingsRuntime
import melox.ui.foundation.MeloXSymbol
import melox.ui.foundation.MeloXSymbolIcon
import melox.ui.glass.meloXGlassSurface
import melox.ui.navigation.MeloXBackHandler
import melox.ui.theme.MeloXColors
import melox.ui.theme.MeloXDesktopDisplayFontFamily
import melox.ui.theme.MeloXDesktopTextFontFamily
import kotlin.math.roundToInt

/**
 * 同窗级 SkSL 液态玻璃音效模式选择器：
 * - 在主界面底部栏和全屏播放页共用同一套组件与全局音效状态；
 * - 从音效按钮正上方弹簧绽放，关闭时平滑缩放收回至音效按钮；
 * - 提供「耳机沉浸空间」「笔记本外放（ASUS VivoBook 15 OLED · Harman Kardon）」「原声直通」切换。
 */
@Composable
internal fun MeloXDesktopSoundProfilePopover(
    visible: Boolean,
    anchorRectInOverlay: Rect?,
    onDismiss: () -> Unit,
    onMountedChanged: (Boolean) -> Unit = {},
    alwaysDarkGlass: Boolean = true,
) {
    val density = LocalDensity.current
    val currentProfile by MeloXSoundProfileState.current.collectAsState()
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

    val darkSurface = alwaysDarkGlass || MaterialTheme.colorScheme.background.luminance() < 0.5f
    val fg = if (darkSurface) Color.White else Color(0xFF1D1D1F)
    val accent = if (darkSurface) MeloXColors.AppleMusicAccentDark else MeloXColors.AppleMusicAccentLight
    val p = morphProgress.value
    val clamped = p.coerceIn(0f, 1.06f)
    val scale = (0.12f + 0.88f * clamped).coerceAtLeast(0.08f)
    val alpha = (p * 1.45f).coerceIn(0f, 1f)
    val marginPx = with(density) { 16.dp.roundToPx() }
    val gapPx = with(density) { (if (alwaysDarkGlass) 12.dp else 18.dp).roundToPx() }
    val cardShape = remember { ContinuousRoundedRectangle(20.dp) }
    val rimBrush = remember(darkSurface) {
        Brush.verticalGradient(
            if (darkSurface) {
                listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.24f))
            } else {
                listOf(Color.White.copy(alpha = 0.82f), Color.Black.copy(alpha = 0.08f), Color.White.copy(alpha = 0.45f))
            }
        )
    }
    val pivotRef = remember { arrayOf(TransformOrigin(0.5f, 1.0f)) }

    Box(Modifier.fillMaxSize().testTag("desktop-sound-profile-host")) {
        if (visible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("desktop-sound-profile-scrim")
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
                Column(
                    Modifier
                        .width(316.dp)
                        .graphicsLayer {
                            transformOrigin = pivotRef[0]
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                        }
                        .shadow(
                            elevation = 26.dp,
                            shape = cardShape,
                            ambientColor = Color.Black.copy(alpha = if (darkSurface) 0.42f else 0.18f),
                            spotColor = Color.Black.copy(alpha = if (darkSurface) 0.48f else 0.22f),
                        )
                        .meloXGlassSurface(
                            shape = cardShape,
                            tint = if (darkSurface) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.36f),
                            surfaceColor = if (darkSurface) Color(0xFF0E1016).copy(alpha = 0.40f) else Color(0xFFF6F6FA).copy(alpha = 0.62f),
                            blurRadius = 20.dp,
                            lensRadius = 22.dp,
                            refractionHeight = 14.dp,
                            dark = darkSurface,
                        )
                        .border(0.8.dp, rimBrush, cardShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .testTag("desktop-sound-profile-popover")
                        .semantics {
                            stateDescription = "morph=${"%.2f".format(java.util.Locale.ROOT, p.coerceIn(0f, 1f))};profile=${currentProfile.storageKey}"
                        }
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            collectionUiText("音效模式", "Sound Profile"),
                            fontFamily = MeloXDesktopDisplayFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = fg.copy(alpha = 0.92f),
                            modifier = Modifier.weight(1f),
                        )
                        val badgeText = when (currentProfile) {
                            MeloXSoundProfile.Off -> collectionUiText("原声", "Off")
                            MeloXSoundProfile.Headphones -> collectionUiText("耳机", "Headphones")
                            MeloXSoundProfile.LaptopSpeaker -> collectionUiText("外放", "Speaker")
                        }
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(
                                    if (currentProfile != MeloXSoundProfile.Off) accent.copy(alpha = 0.22f)
                                    else fg.copy(alpha = 0.09f)
                                )
                                .border(
                                    0.5.dp,
                                    if (currentProfile != MeloXSoundProfile.Off) accent.copy(alpha = 0.45f)
                                    else fg.copy(alpha = 0.14f),
                                    CircleShape,
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                badgeText,
                                fontFamily = MeloXDesktopTextFontFamily,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (currentProfile != MeloXSoundProfile.Off) {
                                    if (darkSurface) Color.White else accent
                                } else fg.copy(alpha = 0.72f),
                            )
                        }
                    }

                    SoundProfileOptionRow(
                        profile = MeloXSoundProfile.Headphones,
                        title = collectionUiText("耳机沉浸空间", "Headphones Spatial"),
                        subtitle = collectionUiText("自然声场 · 细腻低频与高解析人声", "Natural crossfeed · deep bass & clarity"),
                        selected = currentProfile == MeloXSoundProfile.Headphones,
                        fg = fg,
                        accent = accent,
                        darkSurface = darkSurface,
                    ) {
                        MeloXSoundProfileState.select(MeloXSoundProfile.Headphones)
                        onDismiss()
                    }

                    SoundProfileOptionRow(
                        profile = MeloXSoundProfile.LaptopSpeaker,
                        title = collectionUiText("笔记本外放增强", "Laptop Speaker Boost"),
                        subtitle = collectionUiText("VivoBook 15 OLED · Harman Kardon", "VivoBook 15 OLED · Harman Kardon"),
                        selected = currentProfile == MeloXSoundProfile.LaptopSpeaker,
                        fg = fg,
                        accent = accent,
                        darkSurface = darkSurface,
                    ) {
                        MeloXSoundProfileState.select(MeloXSoundProfile.LaptopSpeaker)
                        onDismiss()
                    }

                    SoundProfileOptionRow(
                        profile = MeloXSoundProfile.Off,
                        title = collectionUiText("原声直通", "Original (Off)"),
                        subtitle = collectionUiText("关闭音效渲染 · 还原原始音质", "Bit-exact bypass without coloration"),
                        selected = currentProfile == MeloXSoundProfile.Off,
                        fg = fg,
                        accent = accent,
                        darkSurface = darkSurface,
                    ) {
                        MeloXSoundProfileState.select(MeloXSoundProfile.Off)
                        onDismiss()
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
                val anchorCenter = anchorRectInOverlay?.center ?: Offset(layoutW * 0.5f, layoutH * 0.78f)
                val anchorTop = anchorRectInOverlay?.top ?: (anchorCenter.y - 18.dp.toPx())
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

@Composable
private fun SoundProfileOptionRow(
    profile: MeloXSoundProfile,
    title: String,
    subtitle: String,
    selected: Boolean,
    fg: Color,
    accent: Color,
    darkSurface: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val bgColor = when {
        selected -> accent.copy(alpha = if (darkSurface) 0.24f else 0.14f)
        hovered -> fg.copy(alpha = if (darkSurface) 0.12f else 0.07f)
        else -> Color.Transparent
    }
    val borderColor = when {
        selected -> accent.copy(alpha = if (darkSurface) 0.52f else 0.36f)
        hovered -> fg.copy(alpha = if (darkSurface) 0.18f else 0.10f)
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor)
            .border(0.6.dp, borderColor, shape)
            .hoverable(interaction)
            .testTag("desktop-sound-profile-option:${profile.storageKey}")
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(
                    if (selected) accent.copy(alpha = if (darkSurface) 0.88f else 0.92f)
                    else fg.copy(alpha = if (darkSurface) 0.10f else 0.07f)
                ),
            contentAlignment = Alignment.Center,
        ) {
            SoundProfileGlyph(
                profile = profile,
                color = if (selected) Color.White else fg.copy(alpha = 0.88f),
                modifier = Modifier.size(16.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
            Text(
                title,
                fontFamily = MeloXDesktopTextFontFamily,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg.copy(alpha = if (selected) 0.98f else 0.90f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                fontFamily = MeloXDesktopTextFontFamily,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                color = fg.copy(alpha = if (selected) 0.76f else 0.56f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            MeloXSymbolIcon(
                MeloXSymbol.Checkmark,
                size = 12,
                weight = FontWeight.Bold,
                color = if (darkSurface) Color.White else accent,
            )
        }
    }
}

/** 圆润 Apple 风格音效图标（耳机 / 笔记本外放 / 原声波形），无尖锐直角。 */
@Composable
private fun SoundProfileGlyph(profile: MeloXSoundProfile, color: Color, modifier: Modifier = Modifier) {
    when (profile) {
        MeloXSoundProfile.Off -> {
            MeloXSymbolIcon(MeloXSymbol.Waveform, size = 14, weight = FontWeight.SemiBold, color = color)
        }
        MeloXSoundProfile.Headphones -> {
            Canvas(modifier) {
                val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val w = size.width
                val h = size.height
                // 圆润头梁弧线
                drawArc(
                    color = color,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.14f, h * 0.12f),
                    size = Size(w * 0.72f, h * 0.74f),
                    style = stroke,
                )
                // 左右圆润耳罩胶囊
                val cupW = w * 0.22f
                val cupH = h * 0.38f
                val cupTop = h * 0.48f
                val cupCorner = CornerRadius(cupW * 0.5f, cupW * 0.5f)
                drawRoundRect(color, Offset(w * 0.10f, cupTop), Size(cupW, cupH), cupCorner)
                drawRoundRect(color, Offset(w * 0.68f, cupTop), Size(cupW, cupH), cupCorner)
            }
        }
        MeloXSoundProfile.LaptopSpeaker -> {
            Canvas(modifier) {
                val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val w = size.width
                val h = size.height
                // 圆润笔记本屏幕框
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.15f, h * 0.18f),
                    size = Size(w * 0.70f, h * 0.48f),
                    cornerRadius = CornerRadius(2.4.dp.toPx(), 2.4.dp.toPx()),
                    style = stroke,
                )
                // 屏幕内小声波弧线，体现外放声场
                drawArc(
                    color = color,
                    startAngle = -45f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.38f, h * 0.29f),
                    size = Size(w * 0.24f, h * 0.26f),
                    style = Stroke(width = 1.35.dp.toPx(), cap = StrokeCap.Round),
                )
                // 圆润底座条
                drawLine(
                    color = color,
                    start = Offset(w * 0.08f, h * 0.78f),
                    end = Offset(w * 0.92f, h * 0.78f),
                    strokeWidth = 1.8.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
