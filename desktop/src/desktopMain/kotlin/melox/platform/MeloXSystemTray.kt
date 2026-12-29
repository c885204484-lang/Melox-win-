package melox.platform

import java.awt.AWTEvent
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.imageio.ImageIO
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import melox.playback.MeloXPlaybackOutput
import melox.playback.PlaybackCommands
import melox.player.AudioPlayer
import melox.settings.MeloXAppLanguage
import melox.settings.MeloXSettingsRuntime
import melox.settings.MeloXThemeMode

/**
 * A tray is usable only after successful registration; callers never hide without one.
 *
 * Uses a Swing-rendered undecorated popup menu rather than AWT's legacy `PopupMenu` so
 * Windows renders CJK labels cleanly (avoiding `□□` tofu boxes) with clear, modern styling.
 */
internal class MeloXSystemTray private constructor(
    private val tray: SystemTray,
    private val icon: TrayIcon,
    private val dismissActiveMenu: () -> Unit,
    private val shutdownHook: Thread,
) : AutoCloseable {
    @Volatile private var closed = false

    override fun close() {
        if (closed) return
        closed = true
        dismissActiveMenu()
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        runCatching { tray.remove(icon) }
    }

    companion object {
        private val availableFontFamilies: Set<String> by lazy {
            runCatching {
                GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
            }.getOrDefault(emptySet())
        }

        internal data class TrayMenuEntry(
            val label: String,
            val accent: Boolean = false,
            val destructive: Boolean = false,
            val enabled: Boolean = true,
            val separatorBefore: Boolean = false,
            val action: (() -> Unit)? = null,
        )

        internal fun selectTrayFont(size: Float = 13f, bold: Boolean = false): Font {
            val style = if (bold) Font.BOLD else Font.PLAIN
            val cjkPreferred = listOf("Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Noto Sans CJK SC", "SimSun", "NSimSun", "Yu Gothic UI")
            val chosen = cjkPreferred
                .asSequence()
                .filter { it in availableFontFamilies }
                .map { Font(it, style, size.toInt()).deriveFont(size) }
                .firstOrNull { it.canDisplay('显') && it.canDisplay('退') }
            if (chosen != null) return chosen
            val dialog = Font(Font.DIALOG, style, size.toInt()).deriveFont(size)
            if (dialog.canDisplay('显') && dialog.canDisplay('退')) return dialog
            val fallback = if ("Segoe UI" in availableFontFamilies) "Segoe UI" else Font.SANS_SERIF
            return Font(fallback, style, size.toInt()).deriveFont(size)
        }

        internal fun resolvePopupLocation(
            pointer: Point?,
            dialogSize: Dimension,
            workAreas: List<Rectangle>,
        ): Point {
            val activeBounds = pointer?.let { pt ->
                workAreas.firstOrNull { it.contains(pt) }
                    ?: workAreas.minByOrNull { rect ->
                        val cx = pt.x.coerceIn(rect.x, rect.x + rect.width)
                        val cy = pt.y.coerceIn(rect.y, rect.y + rect.height)
                        val dx = (pt.x - cx).toLong()
                        val dy = (pt.y - cy).toLong()
                        dx * dx + dy * dy
                    }
            } ?: workAreas.firstOrNull()
            val rawX = pointer?.x ?: activeBounds?.let { it.x + it.width - dialogSize.width - 12 } ?: 100
            val rawY = (pointer?.y ?: activeBounds?.let { it.y + it.height } ?: 100) - dialogSize.height - 8
            if (activeBounds == null) return Point(rawX, rawY)
            val minX = activeBounds.x + 8
            val maxX = (activeBounds.x + activeBounds.width - dialogSize.width - 8).coerceAtLeast(minX)
            val minY = activeBounds.y + 8
            val maxY = (activeBounds.y + activeBounds.height - dialogSize.height - 8).coerceAtLeast(minY)
            return Point(rawX.coerceIn(minX, maxX), rawY.coerceIn(minY, maxY))
        }

        private fun activeMonitorWorkAreas(): List<Rectangle> = runCatching {
            val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val toolkit = Toolkit.getDefaultToolkit()
            env.screenDevices.mapNotNull { device ->
                runCatching {
                    val gc = device.defaultConfiguration
                    val bounds = gc.bounds
                    val insets = toolkit.getScreenInsets(gc)
                    Rectangle(
                        bounds.x + insets.left,
                        bounds.y + insets.top,
                        (bounds.width - insets.left - insets.right).coerceAtLeast(200),
                        (bounds.height - insets.top - insets.bottom).coerceAtLeast(200),
                    )
                }.getOrNull()
            }.ifEmpty { listOf(env.maximumWindowBounds) }
        }.getOrDefault(emptyList())

        private fun resolveDarkTrayTheme(): Boolean = when (MeloXSettingsRuntime.themeMode) {
            MeloXThemeMode.Dark -> true
            MeloXThemeMode.Light -> false
            MeloXThemeMode.System -> runCatching {
                if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                    com.sun.jna.platform.win32.Advapi32Util.registryGetIntValue(
                        com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER,
                        "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                        "AppsUseLightTheme",
                    ) == 0
                } else true
            }.getOrDefault(true)
        }

        internal fun buildMenuEntries(
            showLabel: String,
            quitLabel: String,
            onShow: () -> Unit,
            onQuit: () -> Unit,
        ): List<TrayMenuEntry> {
            val chinese = MeloXAppLanguage.locale.language == "zh"
            val track = AudioPlayer.currentTrack.value
            val isPlaying = MeloXPlaybackOutput.state.value.isPlaying
            val player = PlaybackCommands.playerController()
            return buildList {
                if (track != null) {
                    val summary = listOf(track.title, track.artistText).filter(String::isNotBlank).joinToString(" · ")
                    add(
                        TrayMenuEntry(
                            label = summary.take(28).let { if (summary.length > 28) "$it…" else it },
                            enabled = false,
                        ),
                    )
                    add(
                        TrayMenuEntry(
                            label = if (isPlaying) (if (chinese) "暂停播放" else "Pause") else (if (chinese) "继续播放" else "Play"),
                            accent = true,
                            action = { player?.togglePlay() },
                        ),
                    )
                    add(
                        TrayMenuEntry(
                            label = if (chinese) "上一首" else "Previous Track",
                            action = { player?.previous() },
                        ),
                    )
                    add(
                        TrayMenuEntry(
                            label = if (chinese) "下一首" else "Next Track",
                            action = { player?.next() },
                        ),
                    )
                }
                add(
                    TrayMenuEntry(
                        label = showLabel.ifBlank { if (chinese) "显示 MeloX 主窗口" else "Show MeloX" },
                        separatorBefore = track != null,
                        action = onShow,
                    ),
                )
                add(
                    TrayMenuEntry(
                        label = quitLabel.ifBlank { if (chinese) "退出 MeloX" else "Quit MeloX" },
                        destructive = true,
                        separatorBefore = true,
                        action = onQuit,
                    ),
                )
            }
        }

        fun install(
            showLabel: String,
            quitLabel: String,
            onShow: () -> Unit,
            onQuit: () -> Unit,
        ): MeloXSystemTray? = install({ showLabel }, { quitLabel }, onShow, onQuit)

        fun install(
            showLabelProvider: () -> String,
            quitLabelProvider: () -> String,
            onShow: () -> Unit,
            onQuit: () -> Unit,
        ): MeloXSystemTray? {
            if (!SystemTray.isSupported()) return null
            return runCatching {
                val image = requireNotNull(MeloXSystemTray::class.java.getResourceAsStream("/branding/melox-android.png"))
                    .use { requireNotNull(ImageIO.read(it)) }
                var activeDialog: JDialog? = null
                var outsideDismissListener: AWTEventListener? = null
                fun cleanupMenuOnEdt() {
                    outsideDismissListener?.let {
                        runCatching { Toolkit.getDefaultToolkit().removeAWTEventListener(it) }
                        outsideDismissListener = null
                    }
                    activeDialog?.dispose()
                    activeDialog = null
                }
                fun dismissMenu() {
                    SwingUtilities.invokeLater(::cleanupMenuOnEdt)
                }
                fun openMenu() {
                    SwingUtilities.invokeLater {
                        cleanupMenuOnEdt()
                        val entries = buildMenuEntries(showLabelProvider(), quitLabelProvider(), onShow, onQuit)
                        val dark = resolveDarkTrayTheme()
                        val dialog = createPopupDialog(entries, dark, ::cleanupMenuOnEdt)
                        val pointer = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                        val location = resolvePopupLocation(pointer, dialog.size, activeMonitorWorkAreas())
                        dialog.setLocation(location.x, location.y)
                        activeDialog = dialog
                        val awtListener = AWTEventListener { event ->
                            if (event is MouseEvent && event.id == MouseEvent.MOUSE_PRESSED) {
                                val current = activeDialog ?: return@AWTEventListener
                                val clickWindow = SwingUtilities.getWindowAncestor(event.component)
                                if (clickWindow !== current) cleanupMenuOnEdt()
                            }
                        }
                        outsideDismissListener = awtListener
                        runCatching { Toolkit.getDefaultToolkit().addAWTEventListener(awtListener, AWTEvent.MOUSE_EVENT_MASK) }
                        dialog.isVisible = true
                        dialog.toFront()
                        dialog.requestFocus()
                    }
                }
                val icon = TrayIcon(image, "MeloX").apply {
                    isImageAutoSize = true
                    addMouseListener(object : MouseAdapter() {
                        override fun mouseClicked(event: MouseEvent) {
                            if (event.button == MouseEvent.BUTTON1 && event.clickCount == 1) {
                                dismissMenu()
                                onShow()
                            }
                        }

                        override fun mouseReleased(event: MouseEvent) {
                            if (event.isPopupTrigger || event.button == MouseEvent.BUTTON3) openMenu()
                        }
                    })
                }
                val tray = SystemTray.getSystemTray()
                tray.add(icon)
                val shutdownHook = Thread({
                    runCatching { tray.remove(icon) }
                }, "MeloX-Tray-Cleanup")
                runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
                MeloXSystemTray(tray, icon, ::dismissMenu, shutdownHook)
            }.onFailure { logInfo("MeloXTray", "Tray registration failed: ${it.javaClass.simpleName}") }.getOrNull()
        }

        private fun createPopupDialog(entries: List<TrayMenuEntry>, dark: Boolean, onDismiss: () -> Unit): JDialog {
            val bgColor = if (dark) Color(0x1E, 0x1E, 0x22) else Color(0xF9, 0xF9, 0xFB)
            val borderColor = if (dark) Color(255, 255, 255, 34) else Color(0, 0, 0, 28)
            val separatorColor = if (dark) Color(255, 255, 255, 22) else Color(0, 0, 0, 18)
            val textColor = if (dark) Color(0xF5, 0xF5, 0xF7) else Color(0x1D, 0x1D, 0x1F)
            val mutedColor = if (dark) Color(0xEB, 0xEB, 0xF5, 145) else Color(0x1D, 0x1D, 0x1F, 138)
            val hoverColor = Color(0xFA, 0x23, 0x3B)
            val subtleHoverColor = if (dark) Color(255, 255, 255, 24) else Color(0, 0, 0, 16)

            val dialog = JDialog(null as Window?).apply {
                isUndecorated = true
                isAlwaysOnTop = true
                type = Window.Type.UTILITY
                focusableWindowState = true
                runCatching { background = Color(0, 0, 0, 0) }.onFailure { background = bgColor }
            }
            val root = object : JPanel() {
                override fun paintComponent(g: Graphics) {
                    val g2 = g.create() as Graphics2D
                    try {
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                        g2.color = bgColor
                        g2.fillRoundRect(0, 0, width - 1, height - 1, 16, 16)
                        g2.color = borderColor
                        g2.drawRoundRect(0, 0, width - 1, height - 1, 16, 16)
                    } finally {
                        g2.dispose()
                    }
                }
            }.apply {
                isOpaque = false
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                border = BorderFactory.createEmptyBorder(6, 6, 6, 6)
            }

            val itemFont = selectTrayFont(13f, bold = false)
            val headerFont = selectTrayFont(12f, bold = true)
            val metrics = root.getFontMetrics(itemFont)
            val headerMetrics = root.getFontMetrics(headerFont)
            val targetWidth = entries.maxOfOrNull { entry ->
                val fm = if (entry.enabled) metrics else headerMetrics
                fm.stringWidth(entry.label) + 36
            }?.coerceIn(212, 308) ?: 212

            for (entry in entries) {
                if (entry.separatorBefore) {
                    val divider = object : JPanel() {
                        override fun paintComponent(g: Graphics) {
                            g.color = separatorColor
                            g.fillRect(8, height / 2, width - 16, 1)
                        }
                    }.apply {
                        isOpaque = false
                        preferredSize = Dimension(targetWidth, 9)
                        maximumSize = Dimension(targetWidth, 9)
                    }
                    root.add(divider)
                }
                var hovered = false
                val row = object : JPanel() {
                    override fun paintComponent(g: Graphics) {
                        if (hovered && entry.enabled) {
                            val g2 = g.create() as Graphics2D
                            try {
                                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                                g2.color = if (entry.destructive || entry.accent) hoverColor else subtleHoverColor
                                g2.fillRoundRect(0, 0, width, height, 10, 10)
                            } finally {
                                g2.dispose()
                            }
                        }
                    }
                }.apply {
                    isOpaque = false
                    layout = BoxLayout(this, BoxLayout.X_AXIS)
                    border = BorderFactory.createEmptyBorder(6, 11, 6, 11)
                    preferredSize = Dimension(targetWidth, if (entry.enabled) 32 else 28)
                    maximumSize = Dimension(targetWidth, if (entry.enabled) 32 else 28)
                    if (entry.enabled) cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                }
                val label = JLabel(entry.label).apply {
                    font = if (entry.enabled) itemFont else headerFont
                    foreground = when {
                        !entry.enabled -> mutedColor
                        entry.destructive -> Color(0xFF, 0x45, 0x3A)
                        else -> textColor
                    }
                }
                row.add(label)
                row.add(Box.createHorizontalGlue())
                if (entry.enabled) {
                    row.addMouseListener(object : MouseAdapter() {
                        override fun mouseEntered(e: MouseEvent) {
                            hovered = true
                            if (entry.destructive || entry.accent) label.foreground = Color.WHITE
                            row.repaint()
                        }

                        override fun mouseExited(e: MouseEvent) {
                            hovered = false
                            label.foreground = if (entry.destructive) Color(0xFF, 0x45, 0x3A) else textColor
                            row.repaint()
                        }

                        override fun mousePressed(e: MouseEvent) {
                            if (e.button == MouseEvent.BUTTON1) {
                                onDismiss()
                                entry.action?.invoke()
                            }
                        }
                    })
                }
                root.add(row)
            }

            dialog.contentPane = root
            dialog.rootPane.registerKeyboardAction(
                { onDismiss() },
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW,
            )
            dialog.pack()
            dialog.addWindowFocusListener(object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent) {}
                override fun windowLostFocus(e: WindowEvent) = onDismiss()
            })
            return dialog
        }
    }
}
