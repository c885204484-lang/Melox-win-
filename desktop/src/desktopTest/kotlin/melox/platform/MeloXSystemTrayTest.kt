package melox.platform

import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import melox.music.model.MusicArtistRef
import melox.music.model.MusicResourceId
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.player.AudioPlayer
import melox.settings.MeloXAppLanguage

class MeloXSystemTrayTest {
    @Test
    fun trayFontSupportsChineseLabelsWithoutTofu() {
        val font = MeloXSystemTray.selectTrayFont(13f)
        assertTrue(font.family.isNotBlank())
        val hostHasCjkFont = runCatching {
            java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.any { name ->
                val f = java.awt.Font(name, java.awt.Font.PLAIN, 13)
                f.canDisplay('显') && f.canDisplay('退')
            }
        }.getOrDefault(false)
        if (hostHasCjkFont) {
            assertTrue(font.canDisplay('显'), "Expected tray font ${font.family} to render Chinese characters")
            assertTrue(font.canDisplay('退'), "Expected tray font ${font.family} to render Chinese characters")
        }
    }

    @Test
    fun trayEntriesExposeDistinctReadableShowAndQuitActions() {
        val entries = MeloXSystemTray.buildMenuEntries(
            showLabel = "显示 MeloX",
            quitLabel = "退出 MeloX",
            onShow = {},
            onQuit = {},
        )
        val show = entries.firstOrNull { it.label.contains("显示") || it.label.contains("Show") }
        val quit = entries.firstOrNull { it.destructive }
        assertTrue(show != null, "Expected a clear Show MeloX menu entry")
        assertTrue(quit != null, "Expected a clear Quit MeloX menu entry")
        assertFalse(show.label == quit.label, "Show and Quit tray entries must be clearly distinguishable")
        assertTrue(quit.separatorBefore, "Quit action should be separated from standard actions")
    }

    @Test
    fun trayEntriesIncludeActiveTrackSummaryAndTransportControls() {
        val prevTag = MeloXAppLanguage.selectedTag
        try {
            AudioPlayer.selectTrack(
                MusicTrack(
                    id = MusicResourceId(MusicSource.KugouLite, "tray_test_01"),
                    title = "这是一首名字特别特别特别特别长的测试歌曲标题",
                    artists = listOf(MusicArtistRef(name = "测试歌手")),
                ),
                loading = false,
            )
            MeloXAppLanguage.select("zh-CN")
            val zhEntries = MeloXSystemTray.buildMenuEntries("", "", {}, {})
            assertTrue(zhEntries.first().label.endsWith("…"), "Long track title must be cleanly truncated with ellipsis")
            assertFalse(zhEntries.first().enabled)
            assertTrue(zhEntries.any { it.label == "继续播放" || it.label == "暂停播放" })
            assertTrue(zhEntries.any { it.label == "上一首" })
            assertTrue(zhEntries.any { it.label == "下一首" })
            assertTrue(zhEntries.any { it.label == "显示 MeloX 主窗口" })
            assertTrue(zhEntries.any { it.label == "退出 MeloX" })

            MeloXAppLanguage.select("en-US")
            val enEntries = MeloXSystemTray.buildMenuEntries("", "", {}, {})
            assertTrue(enEntries.any { it.label == "Play" || it.label == "Pause" })
            assertTrue(enEntries.any { it.label == "Show MeloX" })
            assertTrue(enEntries.any { it.label == "Quit MeloX" })
        } finally {
            AudioPlayer.stop(clearTrack = true)
            MeloXAppLanguage.select(prevTag)
        }
    }

    @Test
    fun resolvePopupLocationStaysOnSecondaryMonitorIncludingNegativeCoordinates() {
        val primary = Rectangle(0, 0, 1920, 1040)
        val leftSecondary = Rectangle(-1920, 0, 1920, 1040)
        val dialogSize = Dimension(240, 180)

        // Right-clicking near bottom-right of the left secondary monitor must keep popup inside leftSecondary.
        val loc = MeloXSystemTray.resolvePopupLocation(
            pointer = Point(-40, 1030),
            dialogSize = dialogSize,
            workAreas = listOf(primary, leftSecondary),
        )
        assertTrue(loc.x in (leftSecondary.x + 8)..(leftSecondary.x + leftSecondary.width - dialogSize.width - 8),
            "Popup X=${loc.x} should stay on secondary monitor")
        assertTrue(loc.y in (leftSecondary.y + 8)..(leftSecondary.y + leftSecondary.height - dialogSize.height - 8),
            "Popup Y=${loc.y} should stay above taskbar on secondary monitor")
        assertEquals(leftSecondary.x + leftSecondary.width - dialogSize.width - 8, loc.x)
    }
}
