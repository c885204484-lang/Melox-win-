package melox.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import melox.ui.theme.MeloXDesktopDisplayFontFamily
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.WindowState
import java.awt.Cursor
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle

internal class MeloXWindowChrome(
    val scope: FrameWindowScope,
    val state: WindowState,
    val onClose: () -> Unit,
) {
    fun toggleMaximized() {
        val next = if (state.placement == WindowPlacement.Floating) WindowPlacement.Maximized else WindowPlacement.Floating
        // Clear Skiko fullscreen before applying an ordinary window placement.
        if (scope.window.placement == WindowPlacement.Fullscreen) scope.window.placement = WindowPlacement.Floating
        if (next == WindowPlacement.Maximized) {
            updateMaximizedBoundsForActiveScreen(scope.window)
        }
        state.placement = next
        scope.window.placement = next
    }

    private fun updateMaximizedBoundsForActiveScreen(window: java.awt.Frame) {
        runCatching {
            val gc = window.graphicsConfiguration ?: return
            val bounds = gc.bounds
            val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
            window.maximizedBounds = Rectangle(
                bounds.x + insets.left,
                bounds.y + insets.top,
                (bounds.width - insets.left - insets.right).coerceAtLeast(320),
                (bounds.height - insets.top - insets.bottom).coerceAtLeast(240),
            )
        }
    }
}

internal val LocalMeloXWindowChrome = staticCompositionLocalOf<MeloXWindowChrome?> { null }
internal val LocalMeloXCaptionInset = staticCompositionLocalOf { 0.dp }
internal class MeloXWindowEscapeBridge {
    var onEscape: (() -> Boolean)? = null
    var shouldInterceptWindowEscape: () -> Boolean = { false }
}
internal val LocalMeloXWindowEscapeBridge = staticCompositionLocalOf<MeloXWindowEscapeBridge?> { null }

internal fun createMeloXWindowEscapeDispatcher(
    window: java.awt.Window,
    bridge: MeloXWindowEscapeBridge,
    activeWindowProvider: () -> java.awt.Window? = {
        val manager = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
        manager.activeWindow ?: manager.focusedWindow
    },
): java.awt.KeyEventDispatcher = java.awt.KeyEventDispatcher { awtEvent ->
    if (awtEvent.keyCode != java.awt.event.KeyEvent.VK_ESCAPE) return@KeyEventDispatcher false
    val activeWindow = activeWindowProvider()
    val eventWindow = (awtEvent.component as? java.awt.Window)
        ?: awtEvent.component?.let(javax.swing.SwingUtilities::getWindowAncestor)
    if (activeWindow != null && activeWindow !== window) return@KeyEventDispatcher false
    if (activeWindow == null && eventWindow !== window) return@KeyEventDispatcher false
    if (!bridge.shouldInterceptWindowEscape()) return@KeyEventDispatcher false
    when (awtEvent.id) {
        java.awt.event.KeyEvent.KEY_RELEASED -> bridge.onEscape?.invoke() == true
        java.awt.event.KeyEvent.KEY_PRESSED -> true
        else -> false
    }
}
internal class MeloXCaptionPalette {
    class Entry(val background: Color, val foreground: Color)
    val layers = mutableStateListOf<Entry>()
}
private val LocalMeloXCaptionPalette = staticCompositionLocalOf<MeloXCaptionPalette?> { null }

/** Palette-backed details extend their own surface into the Windows caption. */
@Composable
internal fun MeloXCaptionSurface(background: Color, foreground: Color) {
    val palette = LocalMeloXCaptionPalette.current ?: return
    val entry = remember(background, foreground) { MeloXCaptionPalette.Entry(background, foreground) }
    DisposableEffect(palette, entry) {
        palette.layers.add(entry)
        onDispose { palette.layers.remove(entry) }
    }
}

/** App-owned caption. The six page surfaces remain inside the client area. */
@Composable
internal fun MeloXWindowFrame(
    playerVisible: Boolean = false,
    hideCaption: Boolean = false,
    onMaximizeRequested: (() -> Boolean)? = null,
    content: @Composable () -> Unit,
) {
    val owner = LocalMeloXWindowChrome.current
    if (owner == null) {
        CompositionLocalProvider(LocalMeloXCaptionInset provides 0.dp) { content() }
        return
    }
    val immersive = melox.settings.MeloXSettingsRuntime.immersiveCaptionEnabled
    val palette = remember { MeloXCaptionPalette() }
    val surface = palette.layers.lastOrNull()
    val foreground = if (immersive && playerVisible) Color.White else if (immersive) surface?.foreground ?: MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onBackground
    val captionInset = if (hideCaption) 0.dp else if (immersive) 34.dp else 0.dp
    fun handleMaximizeToggle() {
        if (owner.state.placement == WindowPlacement.Floating && onMaximizeRequested?.invoke() == true) return
        owner.toggleMaximized()
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            if (!immersive && !hideCaption) Spacer(Modifier.height(34.dp))
            CompositionLocalProvider(
                LocalMeloXCaptionInset provides captionInset,
                LocalMeloXCaptionPalette provides if (immersive && !hideCaption) palette else null,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            }
        }
        if (!hideCaption) {
            Row(Modifier.fillMaxWidth().height(34.dp).align(Alignment.TopCenter).zIndex(100f)
                .background(if (immersive && !playerVisible) surface?.background ?: Color.Transparent else Color.Transparent)
                .testTag("window-caption")) {
                with(owner.scope) {
                    WindowDraggableArea(Modifier.weight(1f).fillMaxHeight()
                        .testTag("window-drag-area").pointerInput(owner, onMaximizeRequested) {
                            detectTapGestures(onDoubleTap = { handleMaximizeToggle() })
                        }) {
                        Box(Modifier.fillMaxSize().padding(start = 14.dp), contentAlignment = Alignment.CenterStart) {
                            Text("MeloX", fontFamily = MeloXDesktopDisplayFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.2.sp, color = foreground.copy(alpha = .74f))
                        }
                    }
                }
                CaptionButton("minimize", foreground) { owner.state.isMinimized = true }
                CaptionButton(if (owner.state.placement == WindowPlacement.Floating) "maximize" else "restore", foreground) { handleMaximizeToggle() }
                CaptionButton("close", foreground, owner.onClose)
            }
        }
        if (!hideCaption && owner.state.placement == WindowPlacement.Floating) {
            ResizeEdge(owner, -1, 0, Modifier.align(Alignment.CenterStart).width(5.dp).fillMaxHeight())
            ResizeEdge(owner, 1, 0, Modifier.align(Alignment.CenterEnd).width(5.dp).fillMaxHeight())
            ResizeEdge(owner, 0, -1, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(5.dp))
            ResizeEdge(owner, 0, 1, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(5.dp))
            ResizeEdge(owner, -1, -1, Modifier.align(Alignment.TopStart).size(10.dp))
            ResizeEdge(owner, 1, -1, Modifier.align(Alignment.TopEnd).size(10.dp))
            ResizeEdge(owner, -1, 1, Modifier.align(Alignment.BottomStart).size(10.dp))
            ResizeEdge(owner, 1, 1, Modifier.align(Alignment.BottomEnd).size(10.dp))
        }
    }
}

@Composable
private fun CaptionButton(action: String, captionForeground: Color, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val foreground = if (action == "close" && hovered) Color.White else captionForeground
    Box(Modifier.width(46.dp).fillMaxHeight().testTag("window-$action")
        .background(if (!hovered) Color.Transparent else if (action == "close") Color(0xFFC42B1C) else foreground.copy(alpha = .1f))
        .semantics { contentDescription = desktopPlatformString("window_$action") }
        .hoverable(interaction).clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(12.dp)) {
            val stroke = 1.25.dp.toPx()
            val inset = stroke / 2
            val corner = CornerRadius(2.4.dp.toPx())
            val roundStroke = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (action) {
                "minimize" -> drawLine(foreground, Offset(inset, size.height / 2), Offset(size.width - inset, size.height / 2), stroke, cap = StrokeCap.Round)
                "close" -> {
                    drawLine(foreground, Offset(inset + 0.5f, inset + 0.5f), Offset(size.width - inset - 0.5f, size.height - inset - 0.5f), stroke, cap = StrokeCap.Round)
                    drawLine(foreground, Offset(size.width - inset - 0.5f, inset + 0.5f), Offset(inset + 0.5f, size.height - inset - 0.5f), stroke, cap = StrokeCap.Round)
                }
                "restore" -> {
                    val shift = 3.dp.toPx()
                    val innerCorner = CornerRadius(2.dp.toPx())
                    drawRoundRect(foreground, Offset(shift, inset), Size(size.width - shift - inset, size.height - shift - inset), cornerRadius = innerCorner, style = roundStroke)
                    drawRoundRect(foreground, Offset(inset, shift), Size(size.width - shift - inset, size.height - shift - inset), cornerRadius = innerCorner, style = roundStroke)
                }
                else -> drawRoundRect(foreground, Offset(inset, inset), Size(size.width - stroke, size.height - stroke), cornerRadius = corner, style = roundStroke)
            }
        }
    }
}

@Composable
private fun ResizeEdge(owner: MeloXWindowChrome, horizontal: Int, vertical: Int, modifier: Modifier) {
    val cursor = when {
        horizontal == 0 -> Cursor.N_RESIZE_CURSOR
        vertical == 0 -> Cursor.E_RESIZE_CURSOR
        horizontal == vertical -> Cursor.NW_RESIZE_CURSOR
        else -> Cursor.NE_RESIZE_CURSOR
    }
    Box(modifier.pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(cursor)))
        .pointerInput(owner, horizontal, vertical) {
            var bounds = Rectangle()
            var start: Point? = null
            detectDragGestures(onDragStart = {
                bounds = owner.scope.window.bounds
                start = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
            }) { change, _ ->
                change.consume()
                val origin = start ?: return@detectDragGestures
                val pointer = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: return@detectDragGestures
                val dx = pointer.x - origin.x
                val dy = pointer.y - origin.y
                val minimum = owner.scope.window.minimumSize
                val width = if (horizontal == 0) bounds.width else (bounds.width + dx * horizontal).coerceAtLeast(minimum.width.coerceAtLeast(320))
                val height = if (vertical == 0) bounds.height else (bounds.height + dy * vertical).coerceAtLeast(minimum.height.coerceAtLeast(240))
                owner.scope.window.setBounds(if (horizontal < 0) bounds.x + bounds.width - width else bounds.x,
                    if (vertical < 0) bounds.y + bounds.height - height else bounds.y, width, height)
            }
        })
}
