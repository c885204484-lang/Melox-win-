package melox.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import melox.library.MeloXCollectionsStore
import melox.library.NeteasePlaylistSummary
import melox.music.model.MusicAlbumRef
import melox.music.model.MusicArtistRef
import melox.music.model.MusicHomeFeed
import melox.music.model.MusicPlaylistSummary
import melox.music.model.MusicResourceId
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.music.model.SourceId
import melox.ui.glass.LocalMeloXLayerBackdrop
import melox.ui.glass.MeloXLiquidSlider
import melox.ui.glass.meloXRecordBackdrop
import melox.ui.glass.rememberMeloXLayerBackdrop
import melox.ui.navigation.AppTab
import melox.ui.theme.MeloXColors
import melox.validation.captureSemantics
import melox.validation.tagged
import org.jetbrains.skia.EncodedImageFormat

class MacOS27LiquidVolumeAndCollectionsTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun compactLiquidVolumeSliderStaysCompactAndRespondsToDrag() = runBlocking {
        var latest by mutableFloatStateOf(0.5f)
        var committed: Float? = null
        val scene = ImageComposeScene(320, 120, coroutineContext = coroutineContext) {
            val backdrop = rememberMeloXLayerBackdrop()
            MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().meloXRecordBackdrop(backdrop).background(Color(0xFF141416)))
                    CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                        MeloXLiquidSlider(
                            value = latest,
                            onValueChange = { latest = it; committed = it },
                            onTransientValueChange = { latest = it },
                            valueRange = 0f..1f,
                            modifier = Modifier.width(104.dp).height(28.dp).testTag("compact-volume-slider"),
                            contentDescription = "Volume",
                            compact = true,
                        )
                    }
                }
            }
        }
        try {
            val start = System.nanoTime()
            suspend fun frame() {
                scene.render(System.nanoTime() - start).close()
                delay(16)
            }
            repeat(3) { frame() }
            val node = assertNotNull(scene.captureSemantics().tagged("compact-volume-slider"))
            val bounds = node.boundsInWindow
            assertTrue(bounds.width in 98f..112f, "Compact volume slider width should stay compact: ${bounds.width}")
            assertTrue(bounds.height <= 32f, "Compact volume slider height should never spill over bar: ${bounds.height}")

            val startPt = Offset(bounds.left + bounds.width * 0.5f, bounds.center.y)
            val targetPt = Offset(bounds.left + bounds.width * 0.85f, bounds.center.y)
            scene.sendPointerEvent(PointerEventType.Press, startPt, button = PointerButton.Primary)
            frame()
            scene.sendPointerEvent(PointerEventType.Move, targetPt, button = PointerButton.Primary)
            frame()
            scene.sendPointerEvent(PointerEventType.Release, targetPt, button = PointerButton.Primary)
            repeat(3) { frame() }
            assertTrue(latest > 0.72f, "Expected dragging compact Liquid Glass volume slider to raise volume, got $latest")
            val finalCommitted = assertNotNull(committed, "Dragging slider must fire onValueChange commit callback on release even after transient recomposition")
            assertTrue(finalCommitted > 0.72f, "Committed volume must match dragged position, got $finalCommitted")
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun collectionsOverviewAndRecommendedPlaylistFavoriteToggleWorkInUi() = runBlocking {
        val folder = MeloXCollectionsStore.createFolder("UI测试收藏夹_macOS27")
        val playlist = MusicPlaylistSummary(
            id = MusicResourceId(SourceId.fromBuiltIn(MusicSource.KugouLite), "ui_test_playlist_27"),
            title = "首页推荐歌单测试",
            creatorName = "MeloX",
            playCount = 88_000L,
        )
        try {
            val scene = ImageComposeScene(960, 720, coroutineContext = coroutineContext) {
                MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                    var fav by remember { mutableStateOf(MeloXCollectionsStore.isPlaylistFavorited(playlist)) }
                    Column(Modifier.fillMaxSize().background(MeloXColors.MacDarkCanvas).padding(24.dp)) {
                        DesktopCollectionsOverviewSection(
                            onCreateFolder = {},
                            onOpenSavedPlaylist = {},
                        )
                        DesktopHomeMediaCard(
                            title = playlist.title,
                            subtitle = playlist.creatorName.orEmpty(),
                            artwork = null,
                            width = 160.dp,
                            tag = "test-home-playlist",
                            isFavorited = fav,
                            onToggleFavorite = { fav = MeloXCollectionsStore.togglePlaylistFavorite(playlist) },
                            onOpen = {},
                        )
                    }
                }
            }
            try {
                val start = System.nanoTime()
                suspend fun frame() {
                    scene.render(System.nanoTime() - start).close()
                    delay(16)
                }
                repeat(4) { frame() }
                val nodes = scene.captureSemantics()
                assertNotNull(nodes.tagged("desktop-collections-overview"))
                assertNotNull(nodes.tagged("desktop-collections-create"))
                assertNotNull(nodes.tagged("desktop-collections-liked-songs"))
                assertNotNull(nodes.tagged("desktop-collections-saved-playlists"))
                assertNotNull(nodes.tagged("desktop-folder-card:${folder.id}"))

                // Hover the recommended playlist card and click its favorite heart button.
                val cardBounds = assertNotNull(nodes.tagged("test-home-playlist")).boundsInWindow
                scene.sendPointerEvent(PointerEventType.Move, cardBounds.center)
                repeat(5) { frame() }
                val heartNode = assertNotNull(scene.captureSemantics().tagged("test-home-playlist:favorite"))
                scene.sendPointerEvent(PointerEventType.Press, heartNode.boundsInWindow.center, button = PointerButton.Primary)
                frame()
                scene.sendPointerEvent(PointerEventType.Release, heartNode.boundsInWindow.center, button = PointerButton.Primary)
                repeat(4) { frame() }
                assertTrue(MeloXCollectionsStore.isPlaylistFavorited(playlist))
                assertEquals(true, MeloXCollectionsStore.snapshot.value.favoritePlaylists.any { it.nativeId == "ui_test_playlist_27" })
            } finally {
                scene.close()
            }
        } finally {
            MeloXCollectionsStore.deleteFolder(folder.id)
            MeloXCollectionsStore.removeFavoritePlaylist(MeloXCollectionsStore.keyFor(playlist))
            assertFalse(MeloXCollectionsStore.isPlaylistFavorited(playlist))
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun sidebarResizeAndImmersiveCaptionOverlayPreventOverlap() = runBlocking {
        val settingsStore = melox.platform.getPreferences("melox_app_settings")
        val prevMode = settingsStore.getString(melox.settings.DesktopShellLayoutPreference.MODE_KEY, null)
        val prevLegacy = settingsStore.getString(melox.settings.DesktopShellLayoutPreference.LEGACY_KEY, null)
        val prevWidth = settingsStore.getString("desktop_sidebar_width_dp", null)
        melox.settings.DesktopShellLayoutPreference.select(melox.settings.DesktopShellLayoutMode.Wide)
        melox.settings.MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", 224f)
        var backClicks = 0
        var showSavedPlaylists by mutableStateOf(false)
        try {
            val scene = ImageComposeScene(1280, 800, coroutineContext = coroutineContext) {
                val backdrop = rememberMeloXLayerBackdrop()
                MaterialTheme(colorScheme = darkColorScheme(primary = MeloXColors.AppleMusicAccentDark)) {
                    CompositionLocalProvider(LocalMeloXCaptionInset provides 34.dp) {
                        MeloXInterfaceLayout(
                            hasMedia = false,
                            selectedTab = AppTab.Library,
                            source = MusicSource.KugouLite,
                            libraryPage = null,
                            onSelect = { _, _ -> },
                            onAccount = {},
                            onManageSources = {},
                            onOpenMessages = {},
                            onLogin = {},
                            onExpandPlayer = {},
                            playerOpen = false,
                            backdrop = backdrop,
                            rootTabs = listOf(AppTab.Home, AppTab.Explore, AppTab.Library, AppTab.Settings),
                            collectionOverlay = {
                                if (showSavedPlaylists) MeloXDesktopSavedPlaylistsView(onBack = { backClicks++ })
                                else MeloXDesktopFavoriteSongsDetail(onBack = { backClicks++ })
                            },
                        ) {
                            Box(Modifier.fillMaxSize().background(MeloXColors.MacDarkCanvas))
                        }
                    }
                }
            }
            try {
                val start = System.nanoTime()
                suspend fun frame() {
                    scene.render(System.nanoTime() - start).close()
                    delay(16)
                }
                repeat(4) { frame() }

                // 1. Verify Favorite Songs back button sits strictly below the 34dp immersive caption & is clickable
                val nodes = scene.captureSemantics()
                val backBtn = assertNotNull(nodes.tagged("desktop-collection-back"), "Favorite songs back button missing")
                assertTrue(backBtn.boundsInWindow.top >= 34f, "Back button overlaps 34dp caption bar: top=${backBtn.boundsInWindow.top}")
                // Empty Favorite Songs must not display a stray search button
                if (MeloXCollectionsStore.snapshot.value.favoriteTracks.isEmpty()) {
                    assertTrue(nodes.tagged("desktop-collection-search-toggle") == null, "Empty Favorite Songs should hide search toggle")
                    assertNotNull(nodes.tagged("desktop-collection-empty-state"), "Empty Favorite Songs should display empty state guidance")
                }
                scene.sendPointerEvent(PointerEventType.Press, backBtn.boundsInWindow.center, button = PointerButton.Primary)
                frame()
                scene.sendPointerEvent(PointerEventType.Release, backBtn.boundsInWindow.center, button = PointerButton.Primary)
                repeat(3) { frame() }
                assertEquals(1, backClicks, "Favorite Songs back button must respond to clicks")

                // 2. Verify Saved Playlists back button also sits strictly below the 34dp immersive caption
                showSavedPlaylists = true
                repeat(4) { frame() }
                val savedBack = assertNotNull(scene.captureSemantics().tagged("desktop-saved-playlists-back"))
                assertTrue(savedBack.boundsInWindow.top >= 34f, "Saved playlists back button overlaps 34dp caption bar: top=${savedBack.boundsInWindow.top}")
                scene.sendPointerEvent(PointerEventType.Press, savedBack.boundsInWindow.center, button = PointerButton.Primary)
                frame()
                scene.sendPointerEvent(PointerEventType.Release, savedBack.boundsInWindow.center, button = PointerButton.Primary)
                repeat(3) { frame() }
                assertEquals(2, backClicks, "Saved Playlists back button must respond to clicks")

                // 3. Drag sidebar resize handle right by +56px and verify width widens & persists
                val sidebarBefore = assertNotNull(scene.captureSemantics().tagged("desktop-sidebar")).boundsInWindow.width
                val handle = assertNotNull(scene.captureSemantics().tagged("desktop-sidebar-resize-handle"))
                val dragStart = handle.boundsInWindow.center
                scene.sendPointerEvent(PointerEventType.Press, dragStart, button = PointerButton.Primary)
                frame()
                scene.sendPointerEvent(PointerEventType.Move, Offset(dragStart.x + 28f, dragStart.y), button = PointerButton.Primary)
                frame()
                scene.sendPointerEvent(PointerEventType.Move, Offset(dragStart.x + 56f, dragStart.y), button = PointerButton.Primary)
                frame()
                scene.sendPointerEvent(PointerEventType.Release, Offset(dragStart.x + 56f, dragStart.y), button = PointerButton.Primary)
                repeat(4) { frame() }
                val sidebarAfter = assertNotNull(scene.captureSemantics().tagged("desktop-sidebar")).boundsInWindow.width
                assertTrue(sidebarAfter > sidebarBefore + 30f, "Expected sidebar to widen after drag ($sidebarBefore -> $sidebarAfter)")
                assertTrue(melox.settings.MeloXSettingsRuntime.desktopSidebarWidthDp > 250f, "Expected widened sidebar width to persist")
            } finally {
                scene.close()
            }
        } finally {
            settingsStore.putValues(
                mapOf(
                    melox.settings.DesktopShellLayoutPreference.MODE_KEY to prevMode,
                    melox.settings.DesktopShellLayoutPreference.LEGACY_KEY to prevLegacy,
                    "desktop_sidebar_width_dp" to prevWidth,
                ),
            )
            melox.settings.DesktopShellLayoutPreference.reload()
            melox.settings.MeloXSettingsRuntime.initializeCritical()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun renderMacOS27VisualVerificationSnapshotsWhenRequested() = runBlocking {
        val outDirPath = System.getenv("MELOX_RENDER_SNAPSHOTS_DIR")?.takeIf(String::isNotBlank) ?: return@runBlocking
        val outDir = File(outDirPath).apply { mkdirs() }
        val demoTrack = MusicTrack(
            id = MusicResourceId(MusicSource.KugouLite, "demo_baorong"),
            title = "包容",
            artists = listOf(MusicArtistRef(name = "郑源")),
            album = MusicAlbumRef(name = "包容"),
            durationMs = 265_000L,
        )
        val demoFolder1 = MeloXCollectionsStore.createFolder("深夜单曲循环", "适合安静听的华语老歌", initialTrack = demoTrack)
        val demoFolder2 = MeloXCollectionsStore.createFolder("通勤能量歌单", "轻快节奏")
        val recPlaylist = MusicPlaylistSummary(
            id = MusicResourceId(SourceId.fromBuiltIn(MusicSource.KugouLite), "demo_rec_1"),
            title = "华语经典怀旧热歌榜",
            creatorName = "酷狗音乐编辑部",
            playCount = 2_480_000L,
        )
        val recPlaylist2 = MusicPlaylistSummary(
            id = MusicResourceId(SourceId.fromBuiltIn(MusicSource.KugouLite), "demo_rec_2"),
            title = "晚安轻音乐 · 沉浸放松",
            creatorName = "MeloX 推荐",
            playCount = 630_000L,
        )
        MeloXCollectionsStore.setTrackFavorited(demoTrack, true)
        MeloXCollectionsStore.setPlaylistFavorited(recPlaylist, true)

        val darkScheme = darkColorScheme(
            primary = MeloXColors.AppleMusicAccentDark,
            background = MeloXColors.MacDarkCanvas,
            surface = MeloXColors.MacDarkElevated,
            surfaceVariant = Color(0xFF28282E),
            onBackground = Color(0xFFF5F5F7),
            onSurface = Color(0xFFF5F5F7),
            onSurfaceVariant = Color(0x99EBEBF5),
        )

        suspend fun renderToPng(
            width: Int,
            height: Int,
            fileName: String,
            afterCompose: suspend (ImageComposeScene, suspend () -> Unit) -> Unit = { _, _ -> },
            content: @androidx.compose.runtime.Composable () -> Unit,
        ) {
            val scene = ImageComposeScene(width, height, coroutineContext = coroutineContext) {
                MaterialTheme(colorScheme = darkScheme) { content() }
            }
            try {
                val start = System.nanoTime()
                suspend fun frame() {
                    scene.render(System.nanoTime() - start).close()
                    delay(20)
                }
                repeat(4) { frame() }
                afterCompose(scene, ::frame)
                var lastImg: org.jetbrains.skia.Image? = null
                repeat(4) {
                    lastImg?.close()
                    lastImg = scene.render(System.nanoTime() - start)
                    delay(20)
                }
                val bytes = requireNotNull(requireNotNull(lastImg).encodeToData(EncodedImageFormat.PNG)).bytes
                lastImg?.close()
                File(outDir, fileName).writeBytes(bytes)
            } finally {
                scene.close()
            }
        }

        try {
            // 1. Desktop Shell (Wide macOS 27) + KugouLite Library + Collections Overview + Floating Liquid Glass Bottom Player (volume expanded!)
            val settingsStore = melox.platform.getPreferences("melox_app_settings")
            val prevMode = settingsStore.getString(melox.settings.DesktopShellLayoutPreference.MODE_KEY, null)
            val prevLegacy = settingsStore.getString(melox.settings.DesktopShellLayoutPreference.LEGACY_KEY, null)
            val prevVolSlider = melox.settings.MeloXSettingsPreferences.boolean("playback_show_volume_slider", true)
            val prevVol = melox.player.AudioPlayer.volumeLevel.value
            melox.settings.DesktopShellLayoutPreference.select(melox.settings.DesktopShellLayoutMode.Wide)
            melox.settings.MeloXSettingsPreferences.setBoolean("playback_show_volume_slider", true)
            melox.player.AudioPlayer.setVolume(0.55f)
            try {
            renderToPng(
                1280,
                800,
                "01_macos27_shell_library_and_volume.png",
                afterCompose = { scene, frame ->
                    val sidebarNodes = scene.captureSemantics()
                    assertNotNull(sidebarNodes.tagged("desktop-nav:Library"), "Single Library entry must exist in sidebar")
                    assertTrue(sidebarNodes.tagged("desktop-nav:Playlists") == null, "Redundant sidebar Library subsection must be removed")
                    assertTrue(sidebarNodes.tagged("desktop-nav:Albums") == null, "Redundant sidebar Library subsection must be removed")
                    assertTrue(sidebarNodes.tagged("desktop-nav:Artists") == null, "Redundant sidebar Library subsection must be removed")
                    val volBtn = sidebarNodes.tagged("desktop-volume")
                    if (volBtn != null) {
                        val pt = volBtn.boundsInWindow.center
                        scene.sendPointerEvent(PointerEventType.Press, pt, button = PointerButton.Primary)
                        frame()
                        scene.sendPointerEvent(PointerEventType.Release, pt, button = PointerButton.Primary)
                        repeat(4) { frame() }
                        val slider = scene.captureSemantics().tagged("desktop-volume-slider")
                        assertNotNull(slider, "Expected compact Liquid Glass volume slider in bottom player bar")
                        assertTrue(slider.boundsInWindow.width <= 112f, "Bottom volume slider width must stay compact: ${slider.boundsInWindow.width}")
                        assertTrue(slider.boundsInWindow.height <= 32f, "Bottom volume slider height must not obscure bar: ${slider.boundsInWindow.height}")
                    }
                },
            ) {
                val backdrop = rememberMeloXLayerBackdrop()
                MeloXInterfaceLayout(
                    hasMedia = true,
                    selectedTab = AppTab.Library,
                    source = MusicSource.KugouLite,
                    libraryPage = null,
                    onSelect = { _, _ -> },
                    onAccount = {},
                    onManageSources = {},
                    onOpenMessages = {},
                    onLogin = {},
                    onExpandPlayer = {},
                    playerOpen = false,
                    backdrop = backdrop,
                    rootTabs = listOf(AppTab.Home, AppTab.Explore, AppTab.Library, AppTab.Settings),
                ) {
                    MeloXDesktopProviderLibrary(
                        source = MusicSource.KugouLite,
                        playlists = listOf(
                            NeteasePlaylistSummary(1L, "默认收藏", null, 42, "酷狗概念版用户"),
                            NeteasePlaylistSummary(2L, "我喜欢", null, 128, "酷狗概念版用户"),
                            NeteasePlaylistSummary(3L, "戒不掉的旋律电音", null, 35, "精选"),
                            NeteasePlaylistSummary(4L, "一听就上瘾的英文歌", null, 60, "精选"),
                        ),
                        loading = false,
                        error = null,
                        accountName = "酷狗概念版用户 1208015197",
                        onLogin = {},
                        onRetry = {},
                        onOpen = {},
                    )
                }
            }
            } finally {
                settingsStore.putValues(
                    mapOf(
                        melox.settings.DesktopShellLayoutPreference.MODE_KEY to prevMode,
                        melox.settings.DesktopShellLayoutPreference.LEGACY_KEY to prevLegacy,
                    ),
                )
                melox.settings.DesktopShellLayoutPreference.reload()
                melox.settings.MeloXSettingsPreferences.setBoolean("playback_show_volume_slider", prevVolSlider)
                melox.player.AudioPlayer.setVolume(prevVol)
            }

            // 2. Full-screen Now Playing with Liquid Glass top-right volume slider capsule
            renderToPng(1280, 800, "02_macos27_now_playing_liquid_volume.png") {
                val backdrop = rememberMeloXLayerBackdrop()
                Box(
                    Modifier
                        .fillMaxSize()
                        .meloXRecordBackdrop(backdrop)
                        .background(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(Color(0xFF1F162B), Color(0xFF2E1A3D), Color(0xFF141829)),
                            ),
                        ),
                )
                CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                    MeloXDesktopNowPlaying(
                        track = demoTrack,
                        onDismiss = {},
                        onActions = {},
                        actionsVisible = false,
                    )
                }
            }

            // 3. Provider Home with recommended playlists + favorite hearts + new songs with quick favorite
            renderToPng(1280, 800, "03_macos27_provider_home.png") {
                MeloXDesktopProviderHome(
                    source = SourceId.fromBuiltIn(MusicSource.KugouLite),
                    sourceLabel = "酷狗概念版",
                    feed = MusicHomeFeed(
                        recommendedPlaylists = listOf(recPlaylist, recPlaylist2),
                        newSongs = listOf(
                            demoTrack,
                            demoTrack.copy(
                                id = MusicResourceId(MusicSource.KugouLite, "demo_2"),
                                title = "讲不出再见",
                                artists = listOf(MusicArtistRef(name = "谭咏麟")),
                                durationMs = 294_000L,
                            ),
                        ),
                    ),
                    loading = false,
                    error = null,
                    onRetry = {},
                    onPlaylist = {},
                    onRanking = {},
                )
            }

            // 4. Create Collection Folder Dialog
            renderToPng(900, 560, "04_macos27_create_folder_dialog.png") {
                Box(Modifier.fillMaxSize().background(MeloXColors.MacDarkCanvas)) {
                    DesktopCreateCollectionFolderDialog(
                        initialTrack = demoTrack,
                        onDismiss = {},
                    )
                }
            }

            // 5. Floating macOS 27 Liquid Glass Bottom Player Bar with EXPANDED Compact Volume Slider (direct fix for Image 2!)
            val prevVol5 = melox.player.AudioPlayer.volumeLevel.value
            val prevShowVol5 = melox.settings.MeloXSettingsPreferences.boolean("playback_show_volume_slider", true)
            melox.settings.MeloXSettingsPreferences.setBoolean("playback_show_volume_slider", true)
            melox.player.AudioPlayer.setVolume(0.55f)
            try {
                renderToPng(
                    960,
                    220,
                    "05_macos27_bottom_player_compact_volume.png",
                    afterCompose = { scene, _ ->
                        val slider = assertNotNull(scene.captureSemantics().tagged("desktop-volume-slider"))
                        val volIcon = assertNotNull(scene.captureSemantics().tagged("desktop-volume"))
                        assertTrue(slider.boundsInWindow.width <= 110f, "Compact volume slider width=${slider.boundsInWindow.width}")
                        assertTrue(slider.boundsInWindow.right <= volIcon.boundsInWindow.left + 1f,
                            "Compact volume slider must NEVER overlap the volume icon (${slider.boundsInWindow.right} vs ${volIcon.boundsInWindow.left})")
                    },
                ) {
                    val backdrop = rememberMeloXLayerBackdrop()
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .meloXRecordBackdrop(backdrop)
                                .background(
                                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                                        listOf(Color(0xFF1A1E2E), Color(0xFF2B1C30), Color(0xFF1F2B2A), Color(0xFF28201A)),
                                    ),
                                ),
                        )
                        Box(
                            Modifier.fillMaxSize().padding(bottom = 26.dp, start = 24.dp, end = 24.dp),
                            contentAlignment = androidx.compose.ui.Alignment.BottomCenter,
                        ) {
                            CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                                DesktopBottomPlayer(
                                    inspector = null,
                                    onInspector = {},
                                    onExpand = {},
                                    previewTrack = demoTrack,
                                    initialVolumeExpanded = true,
                                )
                            }
                        }
                    }
                }
            } finally {
                melox.player.AudioPlayer.setVolume(prevVol5)
                melox.settings.MeloXSettingsPreferences.setBoolean("playback_show_volume_slider", prevShowVol5)
            }
            // 6. Immersive 34dp caption + Favorite Songs overlay + Resized 268dp sidebar (verifies Fixes #1, #2, #3!)
            val settingsStore6 = melox.platform.getPreferences("melox_app_settings")
            val prevMode6 = settingsStore6.getString(melox.settings.DesktopShellLayoutPreference.MODE_KEY, null)
            val prevLegacy6 = settingsStore6.getString(melox.settings.DesktopShellLayoutPreference.LEGACY_KEY, null)
            val prevWidth6 = settingsStore6.getString("desktop_sidebar_width_dp", null)
            melox.settings.DesktopShellLayoutPreference.select(melox.settings.DesktopShellLayoutMode.Wide)
            melox.settings.MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", 268f)
            MeloXCollectionsStore.setTrackFavorited(demoTrack, false)
            try {
                renderToPng(1280, 800, "06_macos27_favorite_songs_immersive_caption.png") {
                    val backdrop = rememberMeloXLayerBackdrop()
                    Box(Modifier.fillMaxSize().background(MeloXColors.MacDarkCanvas)) {
                        CompositionLocalProvider(LocalMeloXCaptionInset provides 34.dp) {
                            MeloXInterfaceLayout(
                                hasMedia = false,
                                selectedTab = AppTab.Library,
                                source = MusicSource.KugouLite,
                                libraryPage = null,
                                onSelect = { _, _ -> },
                                onAccount = {},
                                onManageSources = {},
                                onOpenMessages = {},
                                onLogin = {},
                                onExpandPlayer = {},
                                playerOpen = false,
                                backdrop = backdrop,
                                rootTabs = listOf(AppTab.Home, AppTab.Explore, AppTab.Library, AppTab.Settings),
                                collectionOverlay = { MeloXDesktopFavoriteSongsDetail(onBack = {}) },
                            ) {
                                Box(Modifier.fillMaxSize().background(MeloXColors.MacDarkCanvas))
                            }
                        }
                        // Simulated 34dp immersive window caption bar to visually prove zero overlap
                        androidx.compose.foundation.layout.Row(
                            Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 14.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.Text("MeloX", color = Color.White.copy(alpha = 0.72f), fontSize = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp))
                        }
                    }
                }
            } finally {
                settingsStore6.putValues(
                    mapOf(
                        melox.settings.DesktopShellLayoutPreference.MODE_KEY to prevMode6,
                        melox.settings.DesktopShellLayoutPreference.LEGACY_KEY to prevLegacy6,
                        "desktop_sidebar_width_dp" to prevWidth6,
                    ),
                )
                melox.settings.DesktopShellLayoutPreference.reload()
                melox.settings.MeloXSettingsRuntime.initializeCritical()
            }
        } finally {
            MeloXCollectionsStore.deleteFolder(demoFolder1.id)
            MeloXCollectionsStore.deleteFolder(demoFolder2.id)
            MeloXCollectionsStore.setTrackFavorited(demoTrack, false)
            MeloXCollectionsStore.removeFavoritePlaylist(MeloXCollectionsStore.keyFor(recPlaylist))
        }
    }
}
