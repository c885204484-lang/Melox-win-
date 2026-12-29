package melox.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import melox.lyrics.LyricLine
import melox.lyrics.LyricsDocument
import melox.model.SearchSong
import melox.music.model.MusicAlbumRef
import melox.music.model.MusicArtistRef
import melox.music.model.MusicResourceId
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.music.model.SourceId
import melox.playback.MeloXSingModeState
import melox.playback.MeloXSoundProfile
import melox.playback.MeloXSoundProfileState
import melox.settings.MeloXSettingsPreferences
import melox.settings.MeloXSettingsRuntime
import melox.ui.glass.LocalMeloXLayerBackdrop
import melox.ui.glass.meloXRecordBackdrop
import melox.ui.glass.rememberMeloXLayerBackdrop
import melox.ui.screens.LocalMeloXPlayerLyrics
import melox.ui.screens.MeloXPlayerLyricsState
import melox.ui.theme.MeloXColors
import melox.validation.captureSemantics
import melox.validation.tagged
import org.jetbrains.skia.EncodedImageFormat

class NowPlayingImmersiveAndLiquidMenuTest {
    private val screenshotDir: File? = System.getenv("MELOX_RENDER_SNAPSHOTS_DIR")
        ?.takeIf(String::isNotBlank)
        ?.let(::File)

    private fun sampleTrack(): MusicTrack = MusicTrack(
        id = MusicResourceId(SourceId.fromBuiltIn(MusicSource.KugouLite), "demo_immersion_01"),
        title = "当年情",
        artists = listOf(MusicArtistRef(name = "张国荣")),
        album = MusicAlbumRef(name = "爱慕"),
        durationMs = 256_000L,
    )

    private fun sampleLyrics(track: MusicTrack): MeloXPlayerLyricsState = MeloXPlayerLyricsState(track).apply {
        loading = false
        document = LyricsDocument(
            lines = listOf(
                LyricLine(0L, text = "今日我 与你又试肩并肩"),
                LyricLine(4_000L, text = "当年情 此刻是添上新鲜"),
                LyricLine(8_000L, text = "一望你 眼里温馨已通电"),
                LyricLine(12_000L, text = "心里边 从前梦一点未改变"),
                LyricLine(16_000L, text = "今日我 与你又试肩并肩"),
                LyricLine(20_000L, text = "当年情 再度添上新鲜"),
            ),
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun immersiveNowPlayingHidesCaptionAndTopLeftCloseAlignsPageSwitcherAndShowsEscHint() = runBlocking {
        MeloXSettingsPreferences.initialize()
        MeloXSingModeState.reset()
        val prevReduce = MeloXSettingsRuntime.reduceMotion
        MeloXSettingsPreferences.setBoolean("reduce_motion", false)
        val track = sampleTrack()
        val lyrics = sampleLyrics(track)
        var immersive by mutableStateOf(false)
        var measuredInset: Dp? = null
        val scene = ImageComposeScene(1280, 720, Density(1f), coroutineContext = coroutineContext) {
            MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                val backdrop = rememberMeloXLayerBackdrop()
                MeloXWindowFrame(playerVisible = true, hideCaption = immersive) {
                    measuredInset = LocalMeloXCaptionInset.current
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .meloXRecordBackdrop(backdrop)
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            Color(0xFF473726),
                                            Color(0xFF33261B),
                                            Color(0xFF201811),
                                            Color(0xFF140F0B),
                                        ),
                                        start = Offset(0f, 0f),
                                        end = Offset(1280f, 720f),
                                    )
                                ),
                        )
                        CompositionLocalProvider(
                            LocalMeloXLayerBackdrop provides backdrop,
                            LocalMeloXPlayerLyrics provides lyrics,
                        ) {
                            MeloXDesktopNowPlaying(
                                track = track,
                                onDismiss = {},
                                onActions = {},
                                onSing = {},
                                immersiveFullscreen = immersive,
                                onEnterImmersive = { immersive = true },
                                immersiveHintDurationMs = 900L,
                            )
                        }
                    }
                }
            }
        }
        try {
            val start = System.nanoTime()
            suspend fun pump(ms: Long) {
                val deadline = System.nanoTime() + ms * 1_000_000L
                do {
                    scene.render(System.nanoTime() - start).close()
                    delay(16)
                } while (System.nanoTime() < deadline)
            }
            pump(160)
            // Before entering immersive mode: top-left X and expand button are shown, Esc hint is hidden.
            assertNotNull(scene.captureSemantics().tagged("player-collapse"), "Non-immersive player must keep close X button")
            assertNotNull(scene.captureSemantics().tagged("desktop-player-immersive-enter"))
            assertNull(scene.captureSemantics().tagged("desktop-player-immersive-hint"))

            // Click enter-immersive button.
            val enterBtn = assertNotNull(scene.captureSemantics().tagged("desktop-player-immersive-enter"))
            scene.sendPointerEvent(PointerEventType.Press, enterBtn.boundsInWindow.center, button = PointerButton.Primary)
            pump(32)
            scene.sendPointerEvent(PointerEventType.Release, enterBtn.boundsInWindow.center, button = PointerButton.Primary)
            pump(360)

            assertTrue(immersive, "Clicking expand button must enter immersive fullscreen")
            assertEquals(0.dp, measuredInset, "Immersive mode must provide 0.dp caption inset")
            assertNull(scene.captureSemantics().tagged("window-caption"), "Top window caption must be hidden in immersive mode")
            assertNull(scene.captureSemantics().tagged("player-collapse"), "Top-left close X must be removed in immersive mode")
            assertNull(scene.captureSemantics().tagged("desktop-player-immersive-enter"), "Enter button should hide while already immersive")

            val hint = assertNotNull(scene.captureSemantics().tagged("desktop-player-immersive-hint"), "Liquid Glass Esc hint pill must appear on entering immersive mode")
            val mute = assertNotNull(scene.captureSemantics().tagged("desktop-full-mute"))
            assertTrue(hint.boundsInWindow.right < mute.boundsInWindow.left - 16f, "Esc hint must not overlap volume bar")
            assertTrue(abs(hint.boundsInWindow.center.x - 640f) < 40f, "Esc hint should be horizontally centered")

            // Verify bottom-right Liquid Glass page switcher bottom edge aligns with the transport play button bottom edge!
            val transportBounds = assertNotNull(scene.captureSemantics().tagged("desktop-player-transport")).boundsInWindow
            val switcherPillBounds = assertNotNull(scene.captureSemantics().tagged("desktop-player-page-switcher-pill")).boundsInWindow
            assertTrue(
                abs(switcherPillBounds.bottom - transportBounds.bottom) <= 2.5f,
                "Bottom-right page switcher bottom (${switcherPillBounds.bottom}) must align with transport bottom (${transportBounds.bottom})",
            )

            // Save screenshot of immersive mode when MELOX_RENDER_SNAPSHOTS_DIR is configured.
            screenshotDir?.let { dir ->
                dir.mkdirs()
                scene.render(System.nanoTime() - start).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                        File(dir, "07_now_playing_immersive_esc_hint.png").writeBytes(data.bytes)
                    }
                }
            }

            // Wait past hint duration + exit animation and confirm clean auto-dismiss.
            pump(1200)
            assertNull(scene.captureSemantics().tagged("desktop-player-immersive-hint"), "Esc hint pill must auto-dismiss after display timeout")
        } finally {
            scene.close()
            MeloXSettingsPreferences.setBoolean("reduce_motion", prevReduce)
            MeloXSingModeState.reset()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun singButtonOpensVerticalLiquidGlassVocalSliderAndAdjustsVocalLevel() = runBlocking {
        MeloXSettingsPreferences.initialize()
        MeloXSingModeState.reset()
        val prevReduce = MeloXSettingsRuntime.reduceMotion
        val prevDesktop = MeloXSettingsRuntime.desktopLayoutEnabled
        MeloXSettingsPreferences.setBoolean("reduce_motion", false)
        MeloXSettingsPreferences.setBoolean("general_desktop_layout", true)
        val track = sampleTrack()
        val lyrics = sampleLyrics(track)
        var showSing by mutableStateOf(false)
        var singMounted by mutableStateOf(false)
        var singAnchorRoot by mutableStateOf<Rect?>(null)
        var rootOrigin by mutableStateOf(Offset.Zero)

        val scene = ImageComposeScene(1280, 800, Density(1f), coroutineContext = coroutineContext) {
            MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                val playerBackdrop = rememberMeloXLayerBackdrop()
                val menuBackdrop = rememberMeloXLayerBackdrop()
                val recordMenuBackdrop = showSing || singMounted
                Box(
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { rootOrigin = it.positionInRoot() },
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (recordMenuBackdrop) Modifier.meloXRecordBackdrop(menuBackdrop) else Modifier),
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .meloXRecordBackdrop(playerBackdrop)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            Color(0xFF5A4531),
                                            Color(0xFF33271D),
                                            Color(0xFF17110D),
                                        ),
                                        center = Offset(380f, 340f),
                                        radius = 960f,
                                    )
                                ),
                        )
                        CompositionLocalProvider(
                            LocalMeloXLayerBackdrop provides playerBackdrop,
                            LocalMeloXPlayerLyrics provides lyrics,
                        ) {
                            MeloXDesktopNowPlaying(
                                track = track,
                                onDismiss = {},
                                onActions = {},
                                onSing = { showSing = !showSing },
                                singVisible = showSing,
                                onSingAnchor = { singAnchorRoot = it },
                                immersiveFullscreen = false,
                                onEnterImmersive = {},
                            )
                        }
                    }

                    val singAnchorInOverlay = singAnchorRoot?.translate(-rootOrigin.x, -rootOrigin.y)
                    CompositionLocalProvider(
                        LocalMeloXLayerBackdrop provides (if (recordMenuBackdrop) menuBackdrop else playerBackdrop),
                    ) {
                        MeloXDesktopPlayerSingPopover(
                            visible = showSing,
                            anchorRectInOverlay = singAnchorInOverlay,
                            onDismiss = { showSing = false },
                            onMountedChanged = { singMounted = it },
                        )
                    }
                }
            }
        }
        try {
            var simTimeNs = 0L
            suspend fun pumpFrames(frames: Int) {
                repeat(frames) {
                    simTimeNs += 16_666_667L
                    scene.render(simTimeNs).close()
                    delay(1)
                }
            }
            fun savePng(name: String) {
                simTimeNs += 16_666_667L
                val dir = screenshotDir ?: return
                dir.mkdirs()
                scene.render(simTimeNs).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                        File(dir, name).writeBytes(data.bytes)
                    }
                }
            }

            pumpFrames(6)
            val singNode = assertNotNull(scene.captureSemantics().tagged("player-sing"), "Sing button must exist")
            val favNode = assertNotNull(scene.captureSemantics().tagged("desktop-player-favorite"), "Favorite button must exist")
            val dotsNode = assertNotNull(scene.captureSemantics().tagged("player-actions"), "Three-dots button must exist")
            assertTrue(
                singNode.boundsInWindow.right <= favNode.boundsInWindow.left + 1f &&
                    favNode.boundsInWindow.right <= dotsNode.boundsInWindow.left + 1f,
                "Sing button must sit immediately to the left of favorite and more buttons",
            )
            assertNull(scene.captureSemantics().tagged("desktop-player-sing-popover"))

            // Click Sing button -> blooms vertical Liquid Glass vocal slider directly above it.
            scene.sendPointerEvent(PointerEventType.Move, singNode.boundsInWindow.center)
            scene.sendPointerEvent(PointerEventType.Press, singNode.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, singNode.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(30)

            val popover = assertNotNull(scene.captureSemantics().tagged("desktop-player-sing-popover"), "Vertical Liquid Glass Sing slider must open")
            assertTrue(popover.boundsInWindow.height > popover.boundsInWindow.width * 2f, "Sing slider popover must be vertical")
            assertTrue(
                abs(popover.boundsInWindow.center.x - singNode.boundsInWindow.center.x) < 12f,
                "Sing slider popover must be horizontally centered over the Sing button",
            )
            assertTrue(
                popover.boundsInWindow.bottom <= singNode.boundsInWindow.top + 4f,
                "Sing slider popover must bloom cleanly above the Sing button",
            )
            savePng("09_now_playing_sing_vertical_slider.png")

            // Drag down on the vertical slider to lower vocal volume (~20%).
            val sliderBounds = assertNotNull(scene.captureSemantics().tagged("desktop-player-sing-slider")).boundsInWindow
            val topPt = Offset(sliderBounds.center.x, sliderBounds.top + sliderBounds.height * 0.15f)
            val lowPt = Offset(sliderBounds.center.x, sliderBounds.top + sliderBounds.height * 0.80f)
            scene.sendPointerEvent(PointerEventType.Move, topPt)
            scene.sendPointerEvent(PointerEventType.Press, topPt, button = PointerButton.Primary)
            pumpFrames(2)
            scene.sendPointerEvent(PointerEventType.Move, lowPt, button = PointerButton.Primary)
            pumpFrames(2)
            scene.sendPointerEvent(PointerEventType.Release, lowPt, button = PointerButton.Primary)
            pumpFrames(6)

            assertTrue(
                MeloXSingModeState.vocalLevel.value in 0.05f..0.32f,
                "Dragging down must lower vocal volume, got ${MeloXSingModeState.vocalLevel.value}",
            )
            assertTrue(MeloXSingModeState.isAttenuating, "Sing attenuation must be active when vocal volume is lowered")
            savePng("09b_now_playing_sing_attenuating.png")

            // Dismiss popover by clicking outside -> morphs back into Sing button while KEEPING vocal attenuation active!
            val outsidePt = Offset(100f, 160f)
            scene.sendPointerEvent(PointerEventType.Move, outsidePt)
            scene.sendPointerEvent(PointerEventType.Press, outsidePt, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, outsidePt, button = PointerButton.Primary)
            pumpFrames(6)
            assertNotNull(scene.captureSemantics().tagged("desktop-player-sing-popover"), "Sing popover must stay mounted while shrinking back into Sing button")
            pumpFrames(20)
            assertNull(scene.captureSemantics().tagged("desktop-player-sing-popover"), "Sing popover must unmount after shrink finishes")
            assertTrue(MeloXSingModeState.isAttenuating, "Dismissing Sing popover must keep chosen vocal attenuation active")

            // Re-open and tap bottom mic reset button -> restores 100% vocals.
            scene.sendPointerEvent(PointerEventType.Move, singNode.boundsInWindow.center)
            scene.sendPointerEvent(PointerEventType.Press, singNode.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, singNode.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(30)
            val resetBtn = assertNotNull(scene.captureSemantics().tagged("desktop-player-sing-reset"))
            scene.sendPointerEvent(PointerEventType.Move, resetBtn.boundsInWindow.center)
            scene.sendPointerEvent(PointerEventType.Press, resetBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, resetBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(4)
            assertEquals(1.0f, MeloXSingModeState.vocalLevel.value, "Reset toggle must restore 100% original vocal level")
        } finally {
            scene.close()
            MeloXSingModeState.reset()
            MeloXSettingsPreferences.setBoolean("reduce_motion", prevReduce)
            MeloXSettingsPreferences.setBoolean("general_desktop_layout", prevDesktop)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun liquidGlassMoreMenuMorphsFromAndBackToThreeDotsWithInlineSubmenus() = runBlocking {
        MeloXSettingsPreferences.initialize()
        MeloXSingModeState.reset()
        val prevReduce = MeloXSettingsRuntime.reduceMotion
        val prevDesktop = MeloXSettingsRuntime.desktopLayoutEnabled
        MeloXSettingsPreferences.setBoolean("reduce_motion", false)
        MeloXSettingsPreferences.setBoolean("general_desktop_layout", true)
        val track = sampleTrack()
        val lyrics = sampleLyrics(track)
        val song = SearchSong(
            id = 0L,
            name = track.title,
            artists = track.artistText,
            album = track.album?.name.orEmpty(),
            artworkUrl = null,
            durationMs = track.durationMs ?: 0L,
            providerTrack = track,
        )
        var showActions by mutableStateOf(false)
        var menuMounted by mutableStateOf(false)
        var actionsAnchorRoot by mutableStateOf<Rect?>(null)
        var rootOrigin by mutableStateOf(Offset.Zero)
        var containerSize by mutableStateOf(IntSize.Zero)

        val scene = ImageComposeScene(1280, 800, Density(1f), coroutineContext = coroutineContext) {
            MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                val playerBackdrop = rememberMeloXLayerBackdrop()
                val menuBackdrop = rememberMeloXLayerBackdrop()
                val recordMenuBackdrop = showActions || menuMounted
                Box(
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned {
                            rootOrigin = it.positionInRoot()
                            containerSize = it.size
                        },
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (recordMenuBackdrop) Modifier.meloXRecordBackdrop(menuBackdrop) else Modifier),
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .meloXRecordBackdrop(playerBackdrop)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            Color(0xFF8C6D2E),
                                            Color(0xFF5A4823),
                                            Color(0xFF332916),
                                        ),
                                        center = Offset(380f, 340f),
                                        radius = 960f,
                                    )
                                ),
                        )
                        CompositionLocalProvider(
                            LocalMeloXLayerBackdrop provides playerBackdrop,
                            LocalMeloXPlayerLyrics provides lyrics,
                        ) {
                            MeloXDesktopNowPlaying(
                                track = track,
                                onDismiss = {},
                                onActions = { showActions = !showActions },
                                actionsVisible = showActions,
                                onActionsAnchor = { actionsAnchorRoot = it },
                                immersiveFullscreen = false,
                                onEnterImmersive = {},
                            )
                        }
                    }

                    val anchorInOverlay = actionsAnchorRoot?.translate(-rootOrigin.x, -rootOrigin.y)
                    CompositionLocalProvider(
                        LocalMeloXLayerBackdrop provides (if (recordMenuBackdrop) menuBackdrop else playerBackdrop),
                    ) {
                        MeloXDesktopPlayerLiquidMenu(
                            song = song,
                            visible = showActions,
                            anchorRectInOverlay = anchorInOverlay,
                            containerSize = containerSize,
                            onDismiss = { showActions = false },
                            onMountedChanged = { menuMounted = it },
                            onSelectLyrics = {},
                            onSelectQuality = {},
                            onSelectOutput = {},
                        )
                    }
                }
            }
        }
        try {
            var simTimeNs = 0L
            suspend fun pumpFrames(frames: Int) {
                repeat(frames) {
                    simTimeNs += 16_666_667L
                    scene.render(simTimeNs).close()
                    delay(1)
                }
            }
            fun savePng(name: String) {
                simTimeNs += 16_666_667L
                val dir = screenshotDir ?: return
                dir.mkdirs()
                scene.render(simTimeNs).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                        File(dir, name).writeBytes(data.bytes)
                    }
                }
            }

            pumpFrames(6)
            val dotsNode = assertNotNull(scene.captureSemantics().tagged("player-actions"), "Three-dots button must exist")
            val dotsBounds = dotsNode.boundsInWindow
            assertNotNull(actionsAnchorRoot, "Three-dots button anchor rect must be measured")
            assertNull(scene.captureSemantics().tagged("desktop-song-menu"), "Menu must not be mounted before click")

            // Click `...` button to bloom the Liquid Glass menu out of it.
            scene.sendPointerEvent(PointerEventType.Move, dotsBounds.center)
            scene.sendPointerEvent(PointerEventType.Press, dotsBounds.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, dotsBounds.center, button = PointerButton.Primary)
            pumpFrames(5)
            savePng("08a_more_menu_opening_morph.png")

            // Settle full open state (~500ms).
            pumpFrames(30)
            val menuNode = assertNotNull(scene.captureSemantics().tagged("desktop-song-menu"), "Liquid Glass menu must open")
            val menuBounds = menuNode.boundsInWindow
            val menuState = menuNode.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
            assertEquals("morph=1.00;page=Main", menuState, "Menu should settle cleanly at full morph on Main page")
            assertTrue(menuMounted, "Menu mounted flag should be true while open")

            val muteBounds = assertNotNull(scene.captureSemantics().tagged("desktop-full-mute")).boundsInWindow
            assertTrue(
                menuBounds.right < muteBounds.left - 80f,
                "Menu must stay anchored to three-dots (${dotsBounds.center}), NOT overlap top-right volume ($muteBounds); got menu=$menuBounds",
            )
            assertTrue(
                dotsBounds.center.x in (menuBounds.left - 24f)..(menuBounds.right + 24f),
                "Menu must horizontally originate from three-dots x=${dotsBounds.center.x}; got menu=$menuBounds",
            )
            assertTrue(
                menuBounds.bottom <= dotsBounds.top + 8f && dotsBounds.top - menuBounds.bottom <= 40f,
                "Menu should sit directly above three-dots button (dotsTop=${dotsBounds.top}, menuBottom=${menuBounds.bottom})",
            )
            savePng("08_now_playing_liquid_glass_more_menu.png")

            // Verify inline Liquid Glass submenu (Add To) stays inside the same glass card.
            val addToBtn = assertNotNull(scene.captureSemantics().tagged("desktop-song-add-to"))
            scene.sendPointerEvent(PointerEventType.Move, addToBtn.boundsInWindow.center)
            scene.sendPointerEvent(PointerEventType.Press, addToBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, addToBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(18)
            assertNotNull(scene.captureSemantics().tagged("desktop-song-add-menu"), "Inline Add To Liquid Glass submenu must appear")
            savePng("08b_more_menu_liquid_add_to_submenu.png")
            val backBtn = assertNotNull(scene.captureSemantics().tagged("desktop-song-add-to-back"), "Inline submenu back header must appear")

            // Return to Main menu page.
            val backPt = backBtn.boundsInWindow.center
            scene.sendPointerEvent(PointerEventType.Move, backPt)
            scene.sendPointerEvent(PointerEventType.Press, backPt, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, backPt, button = PointerButton.Primary)
            pumpFrames(18)
            assertNotNull(scene.captureSemantics().tagged("desktop-song-next"), "Back header must return to Main page")

            // Dismiss by clicking outside scrim and verify real shrink-back morph animation stays mounted mid-close!
            val dismissPt = Offset(100f, 160f)
            scene.sendPointerEvent(PointerEventType.Move, dismissPt)
            scene.sendPointerEvent(PointerEventType.Press, dismissPt, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, dismissPt, button = PointerButton.Primary)
            assertFalse(showActions, "Clicking scrim must initiate dismiss")
            pumpFrames(7)
            val closingNode = assertNotNull(
                scene.captureSemantics().tagged("desktop-song-menu"),
                "Menu must stay mounted while morphing back into the three dots instead of vanishing instantaneously",
            )
            val closingState = closingNode.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }.orEmpty()
            val closingMorph = closingState.substringAfter("morph=").substringBefore(";").toFloatOrNull() ?: -1f
            assertTrue(
                closingMorph in 0.05f..0.95f,
                "Mid-close morph progress must animate back toward 0 (three dots), got state='$closingState'",
            )
            savePng("08c_more_menu_closing_morph.png")

            pumpFrames(20)
            assertNull(scene.captureSemantics().tagged("desktop-song-menu"), "Menu must unmount after finishing morph back into three dots")
            assertFalse(menuMounted, "Mounted flag must clear after close animation finishes")
        } finally {
            scene.close()
            MeloXSettingsPreferences.setBoolean("reduce_motion", prevReduce)
            MeloXSettingsPreferences.setBoolean("general_desktop_layout", prevDesktop)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun pausedImmersiveEscExitDoesNotBounceBackAcrossFloatingToMaximizedTransition() = runBlocking<Unit> {
        MeloXSettingsPreferences.initialize()
        val prevReduce = MeloXSettingsRuntime.reduceMotion
        MeloXSettingsPreferences.setBoolean("reduce_motion", true)
        val track = sampleTrack()
        val lyrics = sampleLyrics(track)
        var placement by mutableStateOf(WindowPlacement.Maximized)
        var isPlaying by mutableStateOf(true)
        var playerImmersive by mutableStateOf(false)
        var immersiveDismissedByEsc by mutableStateOf(false)

        val scene = ImageComposeScene(1280, 720, Density(1f), coroutineContext = coroutineContext) {
            LaunchedEffect(placement, immersiveDismissedByEsc) {
                val enlarged = placement == WindowPlacement.Maximized || placement == WindowPlacement.Fullscreen
                if (!immersiveDismissedByEsc && enlarged) {
                    playerImmersive = true
                }
            }
            LaunchedEffect(playerImmersive) {
                if (playerImmersive) {
                    placement = WindowPlacement.Fullscreen
                } else if (placement == WindowPlacement.Fullscreen) {
                    // Simulate MeloXImmersiveWindowOwner.applyPlacement(Maximized) transient Floating -> Maximized.
                    placement = WindowPlacement.Floating
                    delay(16)
                    placement = WindowPlacement.Maximized
                }
            }
            val rootFocus = androidx.compose.runtime.remember { FocusRequester() }
            LaunchedEffect(playerImmersive, isPlaying) {
                rootFocus.requestFocus()
            }
            MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                val backdrop = rememberMeloXLayerBackdrop()
                Box(
                    Modifier
                        .fillMaxSize()
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyUp && event.key == Key.Escape && playerImmersive) {
                                immersiveDismissedByEsc = true
                                playerImmersive = false
                                true
                            } else false
                        }
                        .focusRequester(rootFocus)
                        .focusable(),
                ) {
                    Box(Modifier.fillMaxSize().meloXRecordBackdrop(backdrop).background(Color(0xFF221A14)))
                    CompositionLocalProvider(
                        LocalMeloXLayerBackdrop provides backdrop,
                        LocalMeloXPlayerLyrics provides lyrics,
                    ) {
                        MeloXDesktopNowPlaying(
                            track = track,
                            onDismiss = {},
                            onActions = {},
                            immersiveFullscreen = playerImmersive,
                            onEnterImmersive = {
                                immersiveDismissedByEsc = false
                                playerImmersive = true
                            },
                        )
                    }
                }
            }
        }
        try {
            val start = System.nanoTime()
            suspend fun pump(ms: Long) {
                val deadline = System.nanoTime() + ms * 1_000_000L
                do {
                    scene.render(System.nanoTime() - start).close()
                    delay(16)
                } while (System.nanoTime() < deadline)
            }
            pump(120)
            assertTrue(playerImmersive, "Opening player while maximized must enter immersive mode")
            assertEquals(WindowPlacement.Fullscreen, placement)

            // Pause playback in immersive mode, then press Escape.
            isPlaying = false
            pump(120)
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            pump(240)

            assertFalse(playerImmersive, "Pressing Esc while paused in immersive mode must exit immersive mode without bouncing back")
            assertEquals(WindowPlacement.Maximized, placement, "Restored Maximized placement must not bounce back into Fullscreen")
            assertNotNull(scene.captureSemantics().tagged("player-collapse"), "Close X must reappear after exiting immersive mode")
            assertNotNull(scene.captureSemantics().tagged("desktop-player-immersive-enter"), "Expand button must reappear after exiting immersive mode")
        } finally {
            scene.close()
            MeloXSettingsPreferences.setBoolean("reduce_motion", prevReduce)
        }
    }

    @Test
    fun awtWindowEscapeDispatcherInterceptsPlayerEscRegardlessOfChildFocus() {
        val mainWindow = javax.swing.JFrame("MeloX-Test-Main")
        val modalDialog = javax.swing.JDialog(mainWindow, "MeloX-Test-Dialog")
        try {
            var activeWindow: java.awt.Window? = mainWindow
            var playerActive = true
            var escapeCalls = 0
            val bridge = MeloXWindowEscapeBridge().apply {
                shouldInterceptWindowEscape = { playerActive }
                onEscape = { escapeCalls++; true }
            }
            val dispatcher = createMeloXWindowEscapeDispatcher(mainWindow, bridge) { activeWindow }

            val press = java.awt.event.KeyEvent(
                mainWindow, java.awt.event.KeyEvent.KEY_PRESSED, System.currentTimeMillis(),
                0, java.awt.event.KeyEvent.VK_ESCAPE, java.awt.event.KeyEvent.CHAR_UNDEFINED,
            )
            val release = java.awt.event.KeyEvent(
                mainWindow, java.awt.event.KeyEvent.KEY_RELEASED, System.currentTimeMillis(),
                0, java.awt.event.KeyEvent.VK_ESCAPE, java.awt.event.KeyEvent.CHAR_UNDEFINED,
            )

            // 1) 主窗口激活且处于播放器/沉浸态：即使焦点停在 JFrame 壳上，Esc 也必被拦截并只触发一次
            assertTrue(dispatcher.dispatchKeyEvent(press))
            assertEquals(0, escapeCalls, "KEY_PRESSED 不应提前触发退出")
            assertTrue(dispatcher.dispatchKeyEvent(release))
            assertEquals(1, escapeCalls, "KEY_RELEASED 必须准确触发一次 Esc 退出")

            // 2) 当独立模态对话框激活时，绝不抢占对话框的 Esc
            activeWindow = modalDialog
            assertFalse(dispatcher.dispatchKeyEvent(release))
            assertEquals(1, escapeCalls)

            // 3) 退出播放器后，主界面不拦截（交由原页面/搜索框处理）
            activeWindow = mainWindow
            playerActive = false
            assertFalse(dispatcher.dispatchKeyEvent(release))
            assertEquals(1, escapeCalls)
        } finally {
            modalDialog.dispose()
            mainWindow.dispose()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun nowPlayingSoundProfileButtonPlacedLeftOfSingAndOpensLiquidGlassSelector() = runBlocking<Unit> {
        MeloXSettingsPreferences.initialize()
        val prevReduce = MeloXSettingsRuntime.reduceMotion
        val prevProfile = MeloXSoundProfileState.activeProfile
        MeloXSettingsPreferences.setBoolean("reduce_motion", false)
        MeloXSoundProfileState.select(MeloXSoundProfile.Off, persist = false)
        val track = sampleTrack()
        val lyrics = sampleLyrics(track)
        var showSound by mutableStateOf(false)
        var soundMounted by mutableStateOf(false)
        var soundAnchorRoot by mutableStateOf<Rect?>(null)
        var rootOrigin by mutableStateOf(Offset.Zero)

        val scene = ImageComposeScene(1280, 800, Density(1f), coroutineContext = coroutineContext) {
            MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                val playerBackdrop = rememberMeloXLayerBackdrop()
                val menuBackdrop = rememberMeloXLayerBackdrop()
                val recordMenuBackdrop = showSound || soundMounted
                Box(
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { rootOrigin = it.positionInRoot() },
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (recordMenuBackdrop) Modifier.meloXRecordBackdrop(menuBackdrop) else Modifier),
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .meloXRecordBackdrop(playerBackdrop)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(Color(0xFF8B6352), Color(0xFF5A3F35), Color(0xFF281D19)),
                                        center = Offset(380f, 320f),
                                        radius = 960f,
                                    )
                                ),
                        )
                        CompositionLocalProvider(
                            LocalMeloXLayerBackdrop provides playerBackdrop,
                            LocalMeloXPlayerLyrics provides lyrics,
                        ) {
                            MeloXDesktopNowPlaying(
                                track = track,
                                onDismiss = {},
                                onActions = {},
                                onSing = {},
                                onSoundProfile = { showSound = !showSound },
                                soundProfileVisible = showSound,
                                onSoundProfileAnchor = { soundAnchorRoot = it },
                                immersiveFullscreen = false,
                                onEnterImmersive = {},
                            )
                        }
                    }

                    val soundAnchorInOverlay = soundAnchorRoot?.translate(-rootOrigin.x, -rootOrigin.y)
                    CompositionLocalProvider(
                        LocalMeloXLayerBackdrop provides (if (recordMenuBackdrop) menuBackdrop else playerBackdrop),
                    ) {
                        MeloXDesktopSoundProfilePopover(
                            visible = showSound,
                            anchorRectInOverlay = soundAnchorInOverlay,
                            onDismiss = { showSound = false },
                            onMountedChanged = { soundMounted = it },
                            alwaysDarkGlass = true,
                        )
                    }
                }
            }
        }
        try {
            var simTimeNs = 0L
            suspend fun pumpFrames(frames: Int) {
                repeat(frames) {
                    simTimeNs += 16_666_667L
                    scene.render(simTimeNs).close()
                    delay(1)
                }
            }
            fun savePng(name: String) {
                simTimeNs += 16_666_667L
                val dir = screenshotDir ?: return
                dir.mkdirs()
                scene.render(simTimeNs).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                        File(dir, name).writeBytes(data.bytes)
                    }
                }
            }

            pumpFrames(6)
            val soundBtn = assertNotNull(scene.captureSemantics().tagged("player-sound-profile"), "播放页音效按钮必须存在")
            val singBtn = assertNotNull(scene.captureSemantics().tagged("player-sing"), "唱歌按钮必须存在")
            val favBtn = assertNotNull(scene.captureSemantics().tagged("desktop-player-favorite"), "收藏按钮必须存在")
            assertTrue(
                soundBtn.boundsInWindow.right <= singBtn.boundsInWindow.left + 1f &&
                    singBtn.boundsInWindow.right <= favBtn.boundsInWindow.left + 1f,
                "播放页音效按钮必须位于唱歌按钮正左侧",
            )

            // 点击音效按钮弹出液态玻璃音效面板
            scene.sendPointerEvent(PointerEventType.Move, soundBtn.boundsInWindow.center)
            scene.sendPointerEvent(PointerEventType.Press, soundBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, soundBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(30)

            val popover = assertNotNull(scene.captureSemantics().tagged("desktop-sound-profile-popover"), "音效液态玻璃选择器必须展开")
            assertTrue(popover.boundsInWindow.bottom <= soundBtn.boundsInWindow.top + 4f, "音效选择器应锚定在音效按钮正上方")
            assertNotNull(scene.captureSemantics().tagged("desktop-sound-profile-option:headphones"))
            val laptopOpt = assertNotNull(scene.captureSemantics().tagged("desktop-sound-profile-option:laptop_speaker"))
            assertTrue(laptopOpt.boundsInWindow.height > 20f, "笔记本外放选项应具有正常可点击高度")
            assertNotNull(scene.captureSemantics().tagged("desktop-sound-profile-option:off"))

            // 选中笔记本外放后先截一张高亮状态图
            MeloXSoundProfileState.select(MeloXSoundProfile.LaptopSpeaker, persist = false)
            pumpFrames(4)
            savePng("10_now_playing_sound_profile_popover.png")

            // 点击「耳机沉浸空间」选项 -> 切换音效并平滑收回
            val hpOpt = assertNotNull(scene.captureSemantics().tagged("desktop-sound-profile-option:headphones"))
            scene.sendPointerEvent(PointerEventType.Move, hpOpt.boundsInWindow.center)
            scene.sendPointerEvent(PointerEventType.Press, hpOpt.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, hpOpt.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(24)
            assertEquals(MeloXSoundProfile.Headphones, MeloXSoundProfileState.activeProfile)
            assertNull(scene.captureSemantics().tagged("desktop-sound-profile-popover"), "选择后音效面板应平滑收回卸载")
        } finally {
            scene.close()
            MeloXSoundProfileState.select(prevProfile, persist = false)
            MeloXSettingsPreferences.setBoolean("reduce_motion", prevReduce)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun bottomMiniPlayerSoundProfileButtonPlacedBetweenFavoriteAndLyricsAndOpensPopover() = runBlocking<Unit> {
        MeloXSettingsPreferences.initialize()
        val prevReduce = MeloXSettingsRuntime.reduceMotion
        val prevProfile = MeloXSoundProfileState.activeProfile
        MeloXSettingsPreferences.setBoolean("reduce_motion", false)
        MeloXSoundProfileState.select(MeloXSoundProfile.LaptopSpeaker, persist = false)
        val track = sampleTrack()
        var soundOpen by mutableStateOf(false)
        var soundAnchorRoot by mutableStateOf<Rect?>(null)
        var rootOrigin by mutableStateOf(Offset.Zero)

        val scene = ImageComposeScene(1080, 480, Density(1f), coroutineContext = coroutineContext) {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = MeloXColors.AppleMusicAccentDark,
                    background = MeloXColors.MacDarkCanvas,
                    surface = MeloXColors.MacDarkElevated,
                    onSurface = Color(0xFFF5F5F7),
                    onBackground = Color(0xFFF5F5F7),
                )
            ) {
                val backdrop = rememberMeloXLayerBackdrop()
                Box(
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { rootOrigin = it.positionInRoot() },
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .meloXRecordBackdrop(backdrop)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFF1D1D22), Color(0xFF141418), Color(0xFF1A151B)),
                                )
                            ),
                    )
                    Box(
                        Modifier
                            .align(androidx.compose.ui.Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                            DesktopBottomPlayer(
                                inspector = null,
                                onInspector = {},
                                onExpand = {},
                                previewTrack = track,
                                soundProfileVisible = soundOpen,
                                onToggleSoundProfile = { soundOpen = !soundOpen },
                                onSoundProfileAnchor = { soundAnchorRoot = it },
                            )
                        }
                    }
                    val soundAnchorInArea = soundAnchorRoot?.translate(-rootOrigin.x, -rootOrigin.y)
                    CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                        MeloXDesktopSoundProfilePopover(
                            visible = soundOpen,
                            anchorRectInOverlay = soundAnchorInArea,
                            onDismiss = { soundOpen = false },
                            alwaysDarkGlass = false,
                        )
                    }
                }
            }
        }
        try {
            var simTimeNs = 0L
            suspend fun pumpFrames(frames: Int) {
                repeat(frames) {
                    simTimeNs += 16_666_667L
                    scene.render(simTimeNs).close()
                    delay(1)
                }
            }
            fun savePng(name: String) {
                simTimeNs += 16_666_667L
                val dir = screenshotDir ?: return
                dir.mkdirs()
                scene.render(simTimeNs).use { image ->
                    image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                        File(dir, name).writeBytes(data.bytes)
                    }
                }
            }

            pumpFrames(6)
            val favBtn = assertNotNull(scene.captureSemantics().tagged("desktop-bottom-favorite"), "底部收藏爱心必须存在")
            val soundBtn = assertNotNull(scene.captureSemantics().tagged("desktop-bottom-sound-profile"), "底部音效按钮必须存在")
            val lyricsBtn = assertNotNull(scene.captureSemantics().tagged("desktop-show-lyrics"), "底部歌词按钮必须存在")
            assertTrue(
                soundBtn.boundsInWindow.left >= favBtn.boundsInWindow.right - 2f &&
                    soundBtn.boundsInWindow.right <= lyricsBtn.boundsInWindow.left + 2f,
                "底部栏音效按钮必须精确位于爱心右侧、歌词按钮左侧 (fav=${favBtn.boundsInWindow}, sound=${soundBtn.boundsInWindow}, lyrics=${lyricsBtn.boundsInWindow})",
            )

            // 点击底部栏音效按钮，展开液态玻璃音效面板
            scene.sendPointerEvent(PointerEventType.Move, soundBtn.boundsInWindow.center)
            scene.sendPointerEvent(PointerEventType.Press, soundBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(1)
            scene.sendPointerEvent(PointerEventType.Release, soundBtn.boundsInWindow.center, button = PointerButton.Primary)
            pumpFrames(30)

            val popover = assertNotNull(scene.captureSemantics().tagged("desktop-sound-profile-popover"), "底部栏音效面板必须展开")
            assertTrue(popover.boundsInWindow.bottom <= soundBtn.boundsInWindow.top + 4f)
            savePng("11_bottom_bar_sound_profile_popover.png")
        } finally {
            scene.close()
            MeloXSoundProfileState.select(prevProfile, persist = false)
            MeloXSettingsPreferences.setBoolean("reduce_motion", prevReduce)
        }
    }
}
