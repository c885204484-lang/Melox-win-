package melox

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import melox.ui.MeloXApp
import melox.settings.DesktopShellGeometry
import melox.settings.DesktopShellLayoutMode
import melox.settings.DesktopShellLayoutPreference
import melox.settings.DesktopShellSize
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import javax.swing.JOptionPane
import kotlinx.coroutines.launch

private const val MAX_RETAINED_CRASH_LOGS = 10

private fun crashLogDirectory(): File {
    val dir = File(melox.platform.meloXDataDir(), "logs")
    dir.mkdirs()
    return dir
}

private fun pruneOldCrashLogs(dir: File, prefix: String) {
    runCatching {
        val logs = dir.listFiles { file -> file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        logs.drop(MAX_RETAINED_CRASH_LOGS).forEach { runCatching { it.delete() } }
    }
}

private fun showFatalErrorDialogIfGui(title: String, message: String) {
    if (GraphicsEnvironment.isHeadless()) return
    runCatching {
        JOptionPane.showMessageDialog(null, message, title, JOptionPane.ERROR_MESSAGE)
    }
}

private data class SavedWindowGeometry(
    val x: Float?,
    val y: Float?,
    val width: Float,
    val height: Float,
    val maximized: Boolean,
)

private object WindowGeometryStore {
    private const val PREF_NAME = "melox_window_geometry"
    private const val KEY_X = "window_x"
    private const val KEY_Y = "window_y"
    private const val KEY_W = "window_w"
    private const val KEY_H = "window_h"
    private const val KEY_MAX = "window_maximized"

    fun load(defaultSize: DesktopShellSize): SavedWindowGeometry {
        val prefs = melox.platform.getPreferences(PREF_NAME)
        val w = prefs.getFloat(KEY_W, -1f).takeIf { it.isFinite() && it >= 360f && it <= 7680f } ?: defaultSize.widthDp
        val h = prefs.getFloat(KEY_H, -1f).takeIf { it.isFinite() && it >= 320f && it <= 4320f } ?: defaultSize.heightDp
        val x = prefs.getFloat(KEY_X, Float.NaN).takeIf { it.isFinite() }
        val y = prefs.getFloat(KEY_Y, Float.NaN).takeIf { it.isFinite() }
        val max = prefs.getBoolean(KEY_MAX, false)
        val validPos = if (x != null && y != null && isVisibleOnAnyScreen(x, y, w, h)) x to y else null
        return SavedWindowGeometry(validPos?.first, validPos?.second, w, h, max)
    }

    fun save(x: Float?, y: Float?, width: Float, height: Float, maximized: Boolean) {
        if (!width.isFinite() || !height.isFinite() || width < 360f || height < 320f) return
        val prefs = melox.platform.getPreferences(PREF_NAME)
        prefs.putFloat(KEY_W, width)
        prefs.putFloat(KEY_H, height)
        if (x != null && y != null && x.isFinite() && y.isFinite()) {
            prefs.putFloat(KEY_X, x)
            prefs.putFloat(KEY_Y, y)
        }
        prefs.putBoolean(KEY_MAX, maximized)
    }

    private fun isVisibleOnAnyScreen(x: Float, y: Float, w: Float, h: Float): Boolean = runCatching {
        val rect = Rectangle(x.toInt(), y.toInt(), w.toInt(), h.toInt())
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { device ->
            val bounds = device.defaultConfiguration.bounds
            val intersection = bounds.intersection(rect)
            !intersection.isEmpty && intersection.width >= 120 && intersection.height >= 80
        }
    }.getOrDefault(false)
}

fun main() {
    melox.platform.logInfo("MeloXStartup", "version=${MeloXBuildConfig.DESKTOP_RELEASE_VERSION} commit=${MeloXBuildConfig.BUILD_COMMIT} pid=${ProcessHandle.current().pid()} os=${System.getProperty("os.name")} ${System.getProperty("os.version")} arch=${System.getProperty("os.arch")} java=${System.getProperty("java.version")}")
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stackTrace = melox.diagnostics.MeloXProcessLogs.redact(sw.toString())
        melox.platform.logError("MeloXCrash", "thread=${thread.name}\n$stackTrace")
        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(Date())
        val dir = crashLogDirectory()
        val logFile = File(dir, "MeloX-crash-$timestamp.log")
        try {
            logFile.writeText(
                """
                |MeloX Desktop Crash Log
                |========================
                |Time: ${Date()}
                |Version: ${MeloXBuildConfig.DESKTOP_RELEASE_VERSION}
                |Thread: ${melox.diagnostics.MeloXProcessLogs.redact(thread.name)}
                |Exception: ${throwable.javaClass.name}: ${melox.diagnostics.MeloXProcessLogs.redact(throwable.message.orEmpty())}
                |
                |Stack Trace:
                |$stackTrace
                """.trimMargin()
            )
            pruneOldCrashLogs(dir, "MeloX-crash-")
            System.err.println("CRASH LOG written to: ${logFile.absolutePath}")
            System.err.println(stackTrace)
        } catch (e: Exception) {
            System.err.println("Failed to write crash log: $e")
            System.err.println(stackTrace)
        }
    }

    try {
        val singleInstance = SingleInstance.acquire(java.nio.file.Path.of(melox.platform.meloXDataDir())) ?: return
        try {
        melox.settings.MeloXSettingsPreferences.initializeCritical()
        melox.plugin.DesktopPluginRuntime.initialize()
        val workArea = runCatching {
            GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.let {
                DesktopShellSize(it.width.toFloat(), it.height.toFloat())
            }
        }.getOrNull()
        val launchSize = DesktopShellGeometry.initialSize(DesktopShellLayoutPreference.mode, workArea)
        val savedGeometry = WindowGeometryStore.load(launchSize)
        DesktopShellLayoutPreference.onWindowSize(DesktopShellSize(savedGeometry.width, savedGeometry.height), initial = true)
        application {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    melox.network.MeloXHttpClient.initialize()
                    melox.lan.MeloXLanRuntime.start()
                }
                while (true) {
                    val images = melox.ui.artwork.MeloXArtworkMemoryCache.stats()
                    melox.platform.logInfo("MeloXMemory", "${melox.diagnostics.MeloXMemoryDiagnostics.describe()} " +
                        "artwork_entries=${images.entries} artwork_budgeted_bytes=${images.retainedWeight} artwork_budget_bytes=${images.maxWeight}")
                    kotlinx.coroutines.delay(60_000L)
                }
            }
            val initialPosition = if (savedGeometry.x != null && savedGeometry.y != null) {
                WindowPosition.Absolute(savedGeometry.x.dp, savedGeometry.y.dp)
            } else if (DesktopShellLayoutPreference.mode == DesktopShellLayoutMode.Automatic) {
                WindowPosition.Aligned(androidx.compose.ui.Alignment.Center)
            } else WindowPosition.PlatformDefault
            val windowState = rememberWindowState(
                placement = if (savedGeometry.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
                width = savedGeometry.width.dp,
                height = savedGeometry.height.dp,
                position = initialPosition,
            )
            var lastFloatingSize by remember { mutableStateOf(savedGeometry.width to savedGeometry.height) }
            var lastFloatingPos by remember { mutableStateOf(savedGeometry.x to savedGeometry.y) }
            LaunchedEffect(windowState.placement, windowState.size, windowState.position) {
                if (windowState.placement == WindowPlacement.Floating) {
                    lastFloatingSize = windowState.size.width.value to windowState.size.height.value
                    val pos = windowState.position
                    if (pos is WindowPosition.Absolute) {
                        lastFloatingPos = pos.x.value to pos.y.value
                    }
                }
            }
            var windowVisible by remember { mutableStateOf(true) }
            var trayInstalled by remember { mutableStateOf(false) }
            var restoreRequest by remember { mutableIntStateOf(0) }
            LaunchedEffect(windowVisible, windowState.isMinimized) {
                melox.remoteconfig.MeloXRemoteConfigRuntime.setForeground(windowVisible && !windowState.isMinimized)
            }
            val quitScope = rememberCoroutineScope()
            var quitting by remember { mutableStateOf(false) }
            val quitApplication: () -> Unit = {
                if (!quitting) {
                    quitting = true
                    WindowGeometryStore.save(
                        x = lastFloatingPos.first,
                        y = lastFloatingPos.second,
                        width = lastFloatingSize.first,
                        height = lastFloatingSize.second,
                        maximized = windowState.placement == WindowPlacement.Maximized,
                    )
                    quitScope.launch {
                        try { melox.dlna.DlnaSession.disconnect(resumeLocal = false) }
                        finally {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { melox.lan.MeloXLanRuntime.stop() }
                            melox.playback.PlaybackCommands.playerController()?.release()
                            exitApplication()
                        }
                    }
                }
            }
            val showWindow: () -> Unit = { windowVisible = true; windowState.isMinimized = false; restoreRequest++ }
            val currentShow by rememberUpdatedState(showWindow)
            DisposableEffect(singleInstance) {
                singleInstance.onActivate { currentShow() }
                onDispose { }
            }
            val currentQuit by rememberUpdatedState(quitApplication)
            val closeToTray = melox.settings.MeloXSettingsRuntime.closeToTrayEnabled
            DisposableEffect(closeToTray) {
                if (!closeToTray && !windowVisible) currentShow()
                val tray = if (closeToTray) melox.platform.MeloXSystemTray.install(
                    showLabelProvider = { melox.ui.desktop.desktopPlatformString("tray_show") },
                    quitLabelProvider = { melox.ui.desktop.desktopPlatformString("tray_quit") },
                    onShow = { currentShow() },
                    onQuit = { currentQuit() },
                ) else null
                trayInstalled = tray != null
                onDispose { tray?.close(); trayInstalled = false }
            }
            val closeWindow: () -> Unit = {
                if (melox.settings.MeloXSettingsRuntime.closeToTrayEnabled && trayInstalled) windowVisible = false
                else quitApplication()
            }
            val currentClose by rememberUpdatedState(closeWindow)
            val escapeBridge = remember { melox.ui.desktop.MeloXWindowEscapeBridge() }
            Window(
                title = "MeloX",
                icon = androidx.compose.ui.res.painterResource("branding/melox-android.png"),
                state = windowState,
                visible = windowVisible,
                undecorated = true,
                onCloseRequest = closeWindow,
                onKeyEvent = { event ->
                    if (event.type == KeyEventType.KeyUp &&
                        (event.key == Key.Escape || event.key.nativeKeyCode == java.awt.event.KeyEvent.VK_ESCAPE)
                    ) {
                        escapeBridge.onEscape?.invoke() == true
                    } else false
                },
            ) {
                LaunchedEffect(window) {
                    runCatching {
                        val gc = window.graphicsConfiguration ?: return@runCatching
                        val b = gc.bounds
                        val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
                        window.maximizedBounds = Rectangle(
                            b.x + insets.left,
                            b.y + insets.top,
                            (b.width - insets.left - insets.right).coerceAtLeast(320),
                            (b.height - insets.top - insets.bottom).coerceAtLeast(240),
                        )
                    }
                }
                LaunchedEffect(windowVisible, restoreRequest) {
                    if (windowVisible && restoreRequest > 0) { window.toFront(); window.requestFocus() }
                }
                val smtc = melox.platform.MeloXWindowsMediaSession
                val windowsMediaConsent by smtc.consent.collectAsState()
                var mediaPeerEpoch by remember(window) { mutableIntStateOf(0) }
                if (windowsMediaConsent.allowed) {
                    DisposableEffect(window) {
                        val interest = java.awt.event.HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() or
                            java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong()
                        val peer = java.awt.event.HierarchyListener { event ->
                            if (event.changeFlags and interest != 0L) mediaPeerEpoch++
                        }
                        window.addHierarchyListener(peer)
                        onDispose { window.removeHierarchyListener(peer) }
                    }
                    LaunchedEffect(window, windowVisible, mediaPeerEpoch, windowsMediaConsent) {
                        if (windowVisible) smtc.bind(window, windowsMediaConsent) { windowVisible && window.isShowing }
                    }
                }
                val shellMode = DesktopShellLayoutPreference.mode
                val shellContainer = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
                val shellDensity = androidx.compose.ui.platform.LocalDensity.current
                val shellSize = with(shellDensity) {
                    DesktopShellSize(shellContainer.width.toDp().value, shellContainer.height.toDp().value)
                }
                androidx.compose.runtime.LaunchedEffect(shellMode, shellSize) {
                    DesktopShellLayoutPreference.onWindowSize(shellSize)
                }
                // Automatic must be able to shrink below the wide threshold again.
                // The historical minimum applies only to deliberate or legacy Wide.
                val explicitWide = shellMode == DesktopShellLayoutMode.Wide
                androidx.compose.runtime.DisposableEffect(window, explicitWide) {
                    val previousMinimum = window.minimumSize
                    if (explicitWide) {
                        val frame = window.insets
                        window.minimumSize = java.awt.Dimension(
                            DesktopShellGeometry.WideMinWidthDp.toInt() + frame.left + frame.right,
                            DesktopShellGeometry.WideMinHeightDp.toInt() + frame.top + frame.bottom,
                        )
                    }
                    onDispose { window.minimumSize = previousMinimum }
                }
                androidx.compose.runtime.LaunchedEffect(explicitWide) {
                    if (explicitWide) windowState.size = androidx.compose.ui.unit.DpSize(
                        maxOf(windowState.size.width, DesktopShellGeometry.WideMinWidthDp.dp),
                        maxOf(windowState.size.height, DesktopShellGeometry.WideMinHeightDp.dp),
                    )
                }
                val immersiveOwner = androidx.compose.runtime.remember(windowState, window) { melox.ui.player.MeloXImmersiveWindowOwner(windowState, window) }
                androidx.compose.runtime.DisposableEffect(immersiveOwner) { onDispose { immersiveOwner.close() } }
                val displayAwake = androidx.compose.runtime.remember { melox.platform.MeloXDisplayAwakeController(initialForeground = false) }
                androidx.compose.runtime.DisposableEffect(window, displayAwake) {
                    fun foreground() = window.isVisible && window.isFocused && (window.extendedState and java.awt.Frame.ICONIFIED) == 0
                    val listener = object : java.awt.event.WindowAdapter() {
                        override fun windowLostFocus(event: java.awt.event.WindowEvent) { displayAwake.setForeground(false) }
                        override fun windowGainedFocus(event: java.awt.event.WindowEvent) { displayAwake.setForeground(foreground()) }
                        override fun windowStateChanged(event: java.awt.event.WindowEvent) { displayAwake.setForeground(foreground()) }
                    }
                    window.addWindowFocusListener(listener)
                    window.addWindowStateListener(listener)
                    displayAwake.setForeground(foreground())
                    onDispose {
                        window.removeWindowFocusListener(listener)
                        window.removeWindowStateListener(listener)
                        displayAwake.close()
                    }
                }
                val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
                val chrome = androidx.compose.runtime.remember(window, windowState) {
                    melox.ui.desktop.MeloXWindowChrome(this, windowState) { currentClose() }
                }
                androidx.compose.runtime.DisposableEffect(window, escapeBridge) {
                    // 直接在 AWT 事件分发层拦截主窗口的 Esc 抬起事件，避免全屏或点击暂停后
                    // 焦点不在 SkiaLayer 时 Esc 无法送达 ComposeScene。
                    val manager = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                    val dispatcher = melox.ui.desktop.createMeloXWindowEscapeDispatcher(window, escapeBridge)
                    manager.addKeyEventDispatcher(dispatcher)
                    onDispose { manager.removeKeyEventDispatcher(dispatcher) }
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    melox.ui.desktop.LocalMeloXWindowChrome provides chrome,
                    melox.ui.desktop.LocalMeloXWindowEscapeBridge provides escapeBridge,
                    melox.ui.player.LocalMeloXDisplayAwakeOwner provides displayAwake,
                    melox.ui.player.LocalMeloXWindowForeground provides (windowVisible && focused && !windowState.isMinimized),
                    melox.ui.player.LocalMeloXImmersiveWindowOwner provides immersiveOwner,
                ) {
                    MeloXApp(onExit = quitApplication)
                }
            }
            if (melox.settings.MeloXSettingsRuntime.floatingLyricsEnabled) melox.ui.screens.FloatingLyricsWindow()
        }
        } finally {
            try { melox.plugin.DesktopPluginRuntime.close() }
            finally { singleInstance.close() }
        }
    } catch (e: Exception) {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val stackTrace = melox.diagnostics.MeloXProcessLogs.redact(sw.toString())
        melox.platform.logError("MeloXStartup", stackTrace)
        val dir = crashLogDirectory()
        val logFile = File(dir, "MeloX-startup-error-${SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(Date())}.log")
        try {
            logFile.writeText("Startup Error (v${MeloXBuildConfig.DESKTOP_RELEASE_VERSION}):\n$stackTrace")
            pruneOldCrashLogs(dir, "MeloX-startup-error-")
            System.err.println("STARTUP ERROR written to: ${logFile.absolutePath}")
        } catch (_: Exception) {}
        System.err.println(stackTrace)
        showFatalErrorDialogIfGui(
            "MeloX 启动失败",
            "MeloX 启动时遇到错误：${e.message ?: e.javaClass.simpleName}\n\n错误日志已保存至：\n${logFile.absolutePath}",
        )
        throw e
    }
}
