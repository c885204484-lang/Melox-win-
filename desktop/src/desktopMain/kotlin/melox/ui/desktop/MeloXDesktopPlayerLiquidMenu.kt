package melox.ui.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.capsule.ContinuousRoundedRectangle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import melox.account.NeteaseSessionStore
import melox.audio.MusicQualityPreferences
import melox.download.MeloXDownloadStore
import melox.download.formatDownloadProgressDetail
import melox.library.NeteaseLibraryClient
import melox.library.NeteasePlaylistSummary
import melox.model.SearchSong
import melox.music.model.MusicPlaylistSummary
import melox.music.model.MusicResourceId
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.music.provider.*
import melox.network.MeloXSearchKind
import melox.network.NeteaseMusicOperationsClient
import melox.network.NeteaseSearchClient
import melox.playback.PlaybackCommands
import melox.settings.MeloXSettingsRuntime
import melox.ui.foundation.MeloXSymbol
import melox.ui.foundation.MeloXSymbolIcon
import melox.ui.glass.meloXGlassSurface
import melox.ui.navigation.MeloXBackHandler
import melox.ui.navigation.MeloXCollectionLaunchBus
import melox.ui.navigation.MeloXCollectionTarget
import melox.ui.navigation.MeloXSearchLaunchBus
import melox.ui.navigation.localSongDetailsCopyText
import melox.ui.navigation.songShareUrl
import melox.ui.theme.MeloXDesktopTextFontFamily
import kotlin.math.roundToInt

private enum class PlayerLiquidMenuPage { Main, AddTo, Sleep, LyricOffset }

/**
 * In-window Liquid Glass song action menu for the Desktop Now Playing screen.
 * Samples the live player backdrop (including ambient light, artwork, and lyrics),
 * anchors directly to the three-dots `...` button, blooms out of its center on open,
 * and shrinks smoothly back into the three dots on dismiss.
 */
@Composable
internal fun MeloXDesktopPlayerLiquidMenu(
    song: SearchSong,
    visible: Boolean,
    anchorRectInOverlay: Rect?,
    containerSize: IntSize,
    onDismiss: () -> Unit,
    onMountedChanged: (Boolean) -> Unit = {},
    onSelectLyrics: (() -> Unit)? = null,
    onSelectQuality: (() -> Unit)? = null,
    onSelectOutput: (() -> Unit)? = null,
    wikiLoader: suspend (Long) -> List<melox.network.MeloXWikiSection> = ::loadDesktopSongWiki,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val cookie = remember { { NeteaseSessionStore.readCookie() } }
    val operations = remember { NeteaseMusicOperationsClient(cookie) }
    val track = song.providerTrack
    val id = song.neteaseSongId
    val registry = remember { MeloXMusicProviders.create() }
    val providerGeneration by registry.changes.collectAsState()
    val provider = remember(track?.id?.sourceId, providerGeneration) { track?.let { registry[it.id.sourceId] } }
    val capabilities = provider?.capabilities.orEmpty()
    val writer = (provider as? PlaylistWriteCapability)?.takeIf {
        provider.sourceId.builtIn != null || MusicCapability.PlaylistWrite in capabilities
    }
    val sync = provider as? PlaylistSyncCapability
    val local = (provider as? melox.provider.local.LocalProvider)?.takeIf { track?.id?.source == MusicSource.Local }
    val creator = (provider as? PlaylistCreateCapability)?.takeIf {
        sync != null || MusicCapability.PlaylistCreate in capabilities
    }
    val favoriteReader = provider as? FavoriteStateCapability
    val favoriteWriter = provider as? FavoriteCapability
    val unifiedRevision by MeloXUnifiedFavorites.revision.collectAsState()
    val collectionsSnapshot by melox.library.MeloXCollectionsStore.snapshot.collectAsState()
    val unified = MeloXUnifiedFavorites.enabled()
    val favoriteTrack = remember(song) { runCatching { MeloXUnifiedFavorites.fromSong(song) }.getOrNull() }
    val appTrack = remember(song) { melox.library.AppCollectionsStore.trackFromSearchSong(song) }
    val loggedIn = NeteaseSessionStore.containsMusicU(NeteaseSessionStore.readCookie())
    val useRemoteNeteaseFavorite = !unified && id != null && loggedIn
    val useProviderFavorite = !unified && !useRemoteNeteaseFavorite && favoriteReader != null && favoriteWriter != null
    val useAppCollectionFavorite = !unified && !useRemoteNeteaseFavorite && !useProviderFavorite

    var page by remember(song) { mutableStateOf(PlayerLiquidMenuPage.Main) }
    var owned by remember(song) { mutableStateOf<List<NeteasePlaylistSummary>>(emptyList()) }
    var writable by remember(song) { mutableStateOf<List<MusicPlaylistSummary>>(emptyList()) }
    var liked by remember(song) {
        mutableStateOf<Boolean?>(if (useAppCollectionFavorite) melox.library.MeloXCollectionsStore.isTrackFavorited(appTrack) else null)
    }
    var busy by remember(song) { mutableStateOf(false) }
    var loadingPlaylists by remember(song) { mutableStateOf(false) }
    var playlistError by remember(song) { mutableStateOf<String?>(null) }
    var error by remember(song) { mutableStateOf<String?>(null) }

    var creatingFolderTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var creatingPlaylistTarget by remember { mutableStateOf<Pair<SearchSong, MusicTrack?>?>(null) }
    var wikiTarget by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val feedbackGate = LocalRecommendationFeedbackGate.current
    val feedbackSessionRevision by NeteaseSessionStore.revision.collectAsState()
    val feedbackAvailable = remember(feedbackGate, song, feedbackSessionRevision) { feedbackGate.isAvailable(song) }
    val feedbackCopy = recommendationFeedbackCopy(melox.settings.MeloXAppLanguage.locale.language == "zh")
    var feedbackRequest by remember { mutableStateOf<PendingRecommendationFeedback?>(null) }

    val offsetTrack = song.providerTrack?.id?.takeIf { it.source == MusicSource.Bilibili }
    LaunchedEffect(offsetTrack) {
        if (offsetTrack == null && page == PlayerLiquidMenuPage.LyricOffset) page = PlayerLiquidMenuPage.Main
    }

    val pluginManager = if (track?.id?.sourceId?.builtIn == null && track != null)
        remember { melox.plugin.DesktopPluginRuntime.manager() } else null
    val pluginEntries = if (pluginManager == null) emptyList() else
        rememberDesktopPluginEntries(pluginManager, melox.plugin.PluginUiSlot.PlayerMenu, resource = track?.id)
    var pluginEntry by remember { mutableStateOf<Pair<DesktopPluginEntry, MusicResourceId?>?>(null) }

    val downloadStore = remember { MeloXDownloadStore.instance() }
    val downloadProgress = downloadStore.activeDownloads[song.id]
    val pausedProgress = downloadStore.pausedDownloads[song.id]
    val preparingLabel = desktopPlatformString("download-preparing")
    val downloadLabel = when {
        downloadProgress != null -> {
            val percent = downloadProgress.fractionCompleted?.let { "${(it * 100).toInt()}%" } ?: preparingLabel
            "${desktopString("ui.common.download")} $percent"
        }
        pausedProgress != null -> {
            val percent = pausedProgress.fractionCompleted?.let { "${(it * 100).toInt()}%" }
                ?: desktopPlatformString("download-paused")
            "${desktopPlatformString("download-paused")} $percent"
        }
        else -> desktopString("ui.common.download")
    }
    val downloadDetail = (downloadProgress ?: pausedProgress)?.let {
        formatDownloadProgressDetail(
            it.receivedByteCount, it.expectedByteCount,
            if (downloadProgress != null) it.bytesPerSecond else 0L, preparingLabel,
        )
    }

    // Morph animation state: stays mounted until the exit shrink back into `...` completes.
    val morphProgress = remember { Animatable(if (visible) 1f else 0f) }
    var mounted by remember { mutableStateOf(visible) }
    LaunchedEffect(mounted) { onMountedChanged(mounted) }
    LaunchedEffect(visible) {
        if (visible) {
            page = PlayerLiquidMenuPage.Main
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
                    animationSpec = tween(durationMillis = 230, easing = CubicBezierEasing(0.32f, 0f, 0.67f, 1f)),
                )
            }
            mounted = false
            page = PlayerLiquidMenuPage.Main
        }
    }

    fun requestBackOrDismiss() {
        if (busy) return
        if (page != PlayerLiquidMenuPage.Main) page = PlayerLiquidMenuPage.Main else onDismiss()
    }
    MeloXBackHandler(enabled = visible, priority = 100, onBack = ::requestBackOrDismiss)

    fun operation(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: desktopString("ui.error.unknown") }
            finally { busy = false }
        }
    }

    suspend fun readFavorite(): Boolean = if (unified) {
        MeloXUnifiedFavorites.contains(requireNotNull(favoriteTrack))
    } else if (useAppCollectionFavorite) {
        melox.library.MeloXCollectionsStore.isTrackFavorited(appTrack)
    } else if (useRemoteNeteaseFavorite) {
        val user = NeteaseSearchClient(cookieProvider = cookie).accountProfile().userId
        withContext(Dispatchers.IO) { requireNotNull(id) in NeteaseLibraryClient(cookie).likedSongIdsBlocking(user) }
    } else requireNotNull(favoriteReader).isFavorite(requireNotNull(track))

    LaunchedEffect(visible, song, unifiedRevision, collectionsSnapshot) {
        if (!visible) return@LaunchedEffect
        if (useAppCollectionFavorite) {
            liked = melox.library.MeloXCollectionsStore.isTrackFavorited(appTrack)
            return@LaunchedEffect
        }
        liked = null
        if (unified && favoriteTrack != null || useRemoteNeteaseFavorite || useProviderFavorite) {
            try { liked = readFavorite() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }

    suspend fun loadPlaylists() {
        loadingPlaylists = true
        playlistError = null
        try {
            if (id != null && loggedIn) {
                val user = NeteaseSearchClient(cookieProvider = cookie).accountProfile().userId
                owned = withContext(Dispatchers.IO) {
                    NeteaseLibraryClient(cookie).userPlaylistsBlocking(user).filter { it.creatorUserId == user }
                }
            } else if (writer != null) {
                val playlists = mutableListOf<MusicPlaylistSummary>()
                var p = 1
                do {
                    val result = writer.writablePlaylists(p++, 50)
                    playlists += result.items
                } while (result.hasMore)
                writable = playlists.distinctBy { it.id }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { playlistError = failure.message ?: desktopString("ui.error.unknown") }
        finally { loadingPlaylists = false }
    }

    LaunchedEffect(visible, page) {
        if (visible && page == PlayerLiquidMenuPage.AddTo) loadPlaylists()
    }

    val menuFocus = remember { FocusRequester() }
    LaunchedEffect(visible, mounted, page) {
        if (visible && mounted && page != PlayerLiquidMenuPage.LyricOffset) {
            withFrameNanos { }
            runCatching { menuFocus.requestFocus() }
        }
    }

    if (mounted) {
        val p = morphProgress.value
        val clamped = p.coerceIn(0f, 1.06f)
        val scale = (0.10f + 0.90f * clamped).coerceAtLeast(0.08f)
        val alpha = (p * 1.45f).coerceIn(0f, 1f)
        val menuWidthDp = 272.dp
        val marginPx = with(density) { 16.dp.roundToPx() }
        val gapPx = with(density) { 10.dp.roundToPx() }
        val anchorAlignOffsetPx = with(density) { 36.dp.roundToPx() }
        val containerH = containerSize.height.takeIf { it > 0 } ?: with(density) { 800.dp.roundToPx() }
        val maxPanelHeightDp = with(density) { (containerH - marginPx * 2).coerceAtLeast(240).toDp() }.coerceAtMost(560.dp)
        val menuShape = remember { ContinuousRoundedRectangle(20.dp) }
        val rimBrush = remember {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.36f),
                    Color.White.copy(alpha = 0.16f),
                    Color.White.copy(alpha = 0.24f),
                )
            )
        }
        val focusManager = LocalFocusManager.current
        // Written in Layout measurePolicy (layout phase) and read in graphicsLayer (draw phase):
        // frame-0 morph originates from exact `...` center with zero extra recomposition.
        val pivotRef = remember { arrayOf(TransformOrigin(0.16f, 1.0f)) }

        Box(Modifier.fillMaxSize().testTag("desktop-player-liquid-menu-host")) {
            // Fullscreen dismiss scrim (active while menu is open).
            if (visible) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .testTag("desktop-player-liquid-menu-scrim")
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { if (!busy) onDismiss() },
                        ),
                )
            }

            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    Box(
                        Modifier
                            .width(menuWidthDp)
                            .heightIn(max = maxPanelHeightDp)
                            .graphicsLayer {
                                transformOrigin = pivotRef[0]
                                scaleX = scale
                                scaleY = scale
                                this.alpha = alpha
                            }
                            .shadow(
                                elevation = 28.dp,
                                shape = menuShape,
                                ambientColor = Color.Black.copy(alpha = 0.42f),
                                spotColor = Color.Black.copy(alpha = 0.48f),
                            )
                            .meloXGlassSurface(
                                shape = menuShape,
                                tint = Color.White.copy(alpha = 0.06f),
                                surfaceColor = Color(0xFF0E1016).copy(alpha = 0.36f),
                                blurRadius = 20.dp,
                                lensRadius = 22.dp,
                                refractionHeight = 14.dp,
                                dark = true,
                            )
                            .border(0.8.dp, rimBrush, menuShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            )
                            .testTag("desktop-song-menu")
                            .semantics {
                                stateDescription = "morph=${"%.2f".format(java.util.Locale.ROOT, p.coerceIn(0f, 1f))};page=${page.name}"
                            }
                            .focusRequester(menuFocus)
                            .onPreviewKeyEvent { event ->
                                when (event.key) {
                                    Key.Escape -> {
                                        if (event.type == KeyEventType.KeyUp) requestBackOrDismiss()
                                        true
                                    }
                                    Key.DirectionDown, Key.DirectionUp -> {
                                        if (event.type == KeyEventType.KeyDown) {
                                            focusManager.moveFocus(
                                                if (event.key == Key.DirectionDown) FocusDirection.Next else FocusDirection.Previous,
                                            )
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable(),
                    ) {
                        CompositionLocalProvider(
                            LocalTextStyle provides TextStyle(
                                fontFamily = MeloXDesktopTextFontFamily,
                                color = Color.White.copy(alpha = 0.94f),
                            )
                        ) {
                            AnimatedContent(
                                targetState = page,
                                transitionSpec = {
                                    val forward = targetState != PlayerLiquidMenuPage.Main
                                    val dur = if (MeloXSettingsRuntime.reduceMotion) 0 else 180
                                    ((slideInHorizontally(tween(dur)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(dur))) togetherWith
                                        (slideOutHorizontally(tween(dur)) { if (forward) -it / 4 else it / 4 } + fadeOut(tween(dur))))
                                        .using(SizeTransform(clip = true) { _, _ -> tween(dur) })
                                },
                                label = "player-liquid-menu-page",
                            ) { currentPage ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .desktopVerticalScroll()
                                        .padding(7.dp),
                                ) {
                            when (currentPage) {
                                PlayerLiquidMenuPage.Main -> {
                                    LiquidMenuRow("ui.player.play_next", MeloXSymbol.NextTrack, "next", !busy) {
                                        PlaybackCommands.playNext(song); onDismiss()
                                    }
                                    LiquidMenuRow("ui.player.add_to_queue", MeloXSymbol.Badge, "queue", !busy) {
                                        PlaybackCommands.addToQueue(song); onDismiss()
                                    }
                                    LiquidMenuRow("ui.playlists.add_to", MeloXSymbol.Badge, "add-to", !busy, submenu = true) {
                                        page = PlayerLiquidMenuPage.AddTo
                                    }
                                    LiquidMenuDivider()
                                    LiquidMenuRow(
                                        key = if (liked == true) "ui.song.unlike" else "ui.song.like",
                                        symbol = if (liked == true) MeloXSymbol.HeartFill else MeloXSymbol.Heart,
                                        tag = "favorite",
                                        enabled = !busy && (!unified || favoriteTrack != null),
                                        accentIcon = if (liked == true) melox.ui.theme.MeloXColors.AppleMusicAccentDark else null,
                                    ) {
                                        if (useAppCollectionFavorite) {
                                            liked = melox.library.MeloXCollectionsStore.toggleTrackFavorite(appTrack)
                                            onDismiss()
                                        } else {
                                            operation {
                                                val desired = !(liked ?: readFavorite())
                                                if (unified) withContext(Dispatchers.IO) {
                                                    MeloXUnifiedFavorites.set(requireNotNull(favoriteTrack), desired)
                                                } else if (useRemoteNeteaseFavorite) {
                                                    operations.setSongLiked(requireNotNull(id), desired)
                                                    melox.library.MeloXCollectionsStore.setTrackFavorited(appTrack, desired)
                                                } else {
                                                    requireNotNull(favoriteWriter).setFavorite(requireNotNull(track), desired)
                                                    melox.library.MeloXCollectionsStore.setTrackFavorited(appTrack, desired)
                                                }
                                                liked = desired
                                                onDismiss()
                                            }
                                        }
                                    }
                                    if (track?.id?.source != MusicSource.Local) {
                                        LiquidMenuRow(
                                            key = "ui.common.download",
                                            symbol = MeloXSymbol.Download,
                                            tag = "download",
                                            enabled = !busy && id != null && downloadProgress == null,
                                            label = downloadLabel,
                                            detail = downloadDetail,
                                        ) {
                                            if (pausedProgress != null) downloadStore.resume(song.id)
                                            else MeloXDownloadStore.instance().start(song, MusicQualityPreferences.read(), null)
                                            onDismiss()
                                        }
                                    }
                                    if (downloadProgress != null || pausedProgress != null) {
                                        LiquidMenuRow(
                                            key = null,
                                            symbol = MeloXSymbol.XMark,
                                            tag = "download-cancel",
                                            label = desktopPlatformString("download-cancel"),
                                        ) {
                                            downloadStore.cancel(song.id); onDismiss()
                                        }
                                    }
                                    LiquidMenuDivider()
                                    if (onSelectLyrics != null) {
                                        LiquidMenuRow(null, MeloXSymbol.Book, "select-lyrics", label = "选择歌词来源") {
                                            onSelectLyrics(); onDismiss()
                                        }
                                    }
                                    if (onSelectQuality != null) {
                                        LiquidMenuRow("ui.player.playback_quality", MeloXSymbol.MusicNote, "quality") {
                                            onSelectQuality(); onDismiss()
                                        }
                                    }
                                    if (onSelectOutput != null) {
                                        LiquidMenuRow(null, MeloXSymbol.Volume, "output", label = desktopPlatformString("audio-output")) {
                                            onSelectOutput(); onDismiss()
                                        }
                                    }
                                    pluginEntries.forEach { target ->
                                        LiquidMenuRow(null, null, "plugin:${target.entry.id}", !busy, label = target.label) {
                                            pluginEntry = target to track?.id
                                            onDismiss()
                                        }
                                    }
                                    if (offsetTrack != null) {
                                        LiquidMenuRow(
                                            key = null,
                                            symbol = MeloXSymbol.Clock,
                                            tag = "lyric-offset",
                                            enabled = !busy,
                                            label = melox.ui.legal.pinnedString("player_lyric_offset"),
                                            submenu = true,
                                        ) {
                                            page = PlayerLiquidMenuPage.LyricOffset
                                        }
                                    }
                                    LiquidMenuRow("ui.sleep.title", MeloXSymbol.Moon, "sleep", !busy, submenu = true) {
                                        page = PlayerLiquidMenuPage.Sleep
                                    }
                                    if (feedbackAvailable) {
                                        LiquidMenuRow(null, MeloXSymbol.XMark, "netease-recommendation-feedback", !busy, label = feedbackCopy.title) {
                                            feedbackGate.open(song)?.let { feedbackRequest = it; onDismiss() }
                                        }
                                    }
                                    LiquidMenuRow("ui.song.view_information", MeloXSymbol.Info, "information") {
                                        song.neteaseSongId?.let { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.Song(it, song)) }
                                            ?: MeloXSearchLaunchBus.postSourceId(
                                                song.name, MeloXSearchKind.Songs,
                                                track?.id?.sourceId ?: melox.music.model.SourceId.fromBuiltIn(MusicSource.Netease),
                                            )
                                        onDismiss()
                                    }
                                    if (id != null) {
                                        LiquidMenuRow(null, MeloXSymbol.Book, "wiki", !busy, label = desktopPlatformString("song_wiki")) {
                                            wikiTarget = id to song.name
                                            onDismiss()
                                        }
                                    }
                                    if (song.artists.isNotBlank()) {
                                        LiquidMenuRow("ui.artist.go_to_generic", MeloXSymbol.Person, "artist") {
                                            val indexedTarget = song.indexedLocalGroupTarget(SonifyLocalGroupKind.Artist)
                                            if (indexedTarget != null) {
                                                onDismiss()
                                                MeloXCollectionLaunchBus.open(indexedTarget)
                                                return@LiquidMenuRow
                                            }
                                            val artistId = song.artistId ?: track?.artists?.firstOrNull()?.id?.value?.toLongOrNull()
                                            if (id != null && artistId != null) MeloXCollectionLaunchBus.open(MeloXCollectionTarget.Artist(artistId))
                                            else MeloXSearchLaunchBus.postSourceId(
                                                song.artists, MeloXSearchKind.Artists,
                                                track?.id?.sourceId ?: melox.music.model.SourceId.fromBuiltIn(MusicSource.Netease),
                                            )
                                            onDismiss()
                                        }
                                    }
                                    if (song.album.isNotBlank()) {
                                        LiquidMenuRow("ui.common.album", MeloXSymbol.Library, "album") {
                                            val indexedTarget = song.indexedLocalGroupTarget(SonifyLocalGroupKind.Album)
                                            if (indexedTarget != null) {
                                                onDismiss()
                                                MeloXCollectionLaunchBus.open(indexedTarget)
                                                return@LiquidMenuRow
                                            }
                                            val albumId = song.albumId ?: track?.album?.id?.value?.toLongOrNull()
                                            if (id != null && albumId != null) MeloXCollectionLaunchBus.open(MeloXCollectionTarget.Album(albumId, song.album))
                                            else MeloXSearchLaunchBus.postSourceId(
                                                song.album, MeloXSearchKind.Albums,
                                                track?.id?.sourceId ?: melox.music.model.SourceId.fromBuiltIn(MusicSource.Netease),
                                            )
                                            onDismiss()
                                        }
                                    }
                                    if (track?.id?.sourceId?.builtIn == MusicSource.Local) {
                                        val text = localSongDetailsCopyText(song)
                                        LiquidMenuRow("ui.song.copy_local_details", MeloXSymbol.Share, "copy-local-details", text != null) {
                                            operation {
                                                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                                    java.awt.datatransfer.StringSelection(requireNotNull(text)), null,
                                                )
                                                onDismiss()
                                            }
                                        }
                                    } else {
                                        LiquidMenuRow("ui.common.share", MeloXSymbol.Share, "share", songShareUrl(song) != null) {
                                            operation {
                                                java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                                    java.awt.datatransfer.StringSelection(requireNotNull(songShareUrl(song))), null,
                                                )
                                                onDismiss()
                                            }
                                        }
                                    }
                                }

                                PlayerLiquidMenuPage.AddTo -> {
                                    LiquidSubmenuHeader(
                                        title = desktopString("ui.playlists.add_to"),
                                        backTag = "add-to-back",
                                    ) { page = PlayerLiquidMenuPage.Main }
                                    LiquidMenuDivider()
                                    Box(Modifier.fillMaxWidth().testTag("desktop-song-add-menu")) {
                                        Column(Modifier.fillMaxWidth()) {
                                            LiquidMenuRow(
                                                key = null,
                                                symbol = MeloXSymbol.Plus,
                                                tag = "create-folder",
                                                enabled = true,
                                                label = collectionUiText("新建收藏夹并加入…", "New Collection…"),
                                            ) {
                                                creatingFolderTrack = appTrack
                                                onDismiss()
                                            }
                                            if (collectionsSnapshot.folders.isNotEmpty()) {
                                                val containing = melox.library.MeloXCollectionsStore.foldersContaining(appTrack)
                                                collectionsSnapshot.folders.forEach { folder ->
                                                    val alreadyIn = folder.id in containing
                                                    LiquidMenuRow(
                                                        key = null,
                                                        symbol = if (alreadyIn) MeloXSymbol.Checkmark else MeloXSymbol.Library,
                                                        tag = "folder:${folder.id}",
                                                        enabled = !busy,
                                                        label = folder.name,
                                                        detail = collectionUiText("${folder.tracks.size} 首", "${folder.tracks.size} songs"),
                                                        accentIcon = if (alreadyIn) melox.ui.theme.MeloXColors.AppleMusicAccentDark else null,
                                                    ) {
                                                        if (alreadyIn) melox.library.MeloXCollectionsStore.removeTrackFromFolder(folder.id, appTrack.id)
                                                        else melox.library.MeloXCollectionsStore.addTrackToFolder(folder.id, appTrack)
                                                        onDismiss()
                                                    }
                                                }
                                                LiquidMenuDivider()
                                            }
                                            LiquidMenuRow(
                                                key = "ui.playlists.create.title",
                                                symbol = MeloXSymbol.Plus,
                                                tag = "create",
                                                enabled = if (id != null) loggedIn else creator != null,
                                            ) {
                                                creatingPlaylistTarget = song to track
                                                onDismiss()
                                            }
                                            LiquidMenuDivider()
                                            when {
                                                loadingPlaylists -> Box(
                                                    Modifier.fillMaxWidth().height(34.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    CircularProgressIndicator(
                                                        Modifier.size(15.dp),
                                                        strokeWidth = 1.6.dp,
                                                        color = Color.White.copy(alpha = 0.85f),
                                                    )
                                                }
                                                playlistError != null -> {
                                                    Text(
                                                        requireNotNull(playlistError),
                                                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                        fontSize = 12.sp,
                                                        color = Color(0xFFFF8A90),
                                                    )
                                                    LiquidMenuRow("ui.common.retry", MeloXSymbol.Refresh, "retry-playlists") {
                                                        scope.launch { loadPlaylists() }
                                                    }
                                                }
                                                owned.isEmpty() && writable.isEmpty() && collectionsSnapshot.folders.isEmpty() -> Text(
                                                    desktopString("ui.playlists.none_available"),
                                                    Modifier.padding(10.dp),
                                                    fontSize = 12.sp,
                                                    color = Color.White.copy(alpha = 0.56f),
                                                )
                                            }
                                            owned.forEach { playlist ->
                                                LiquidMenuRow(null, MeloXSymbol.Library, "playlist:${playlist.id}", !busy, label = playlist.name) {
                                                    operation { operations.addSongToPlaylist(requireNotNull(id), playlist.id); onDismiss() }
                                                }
                                            }
                                            writable.forEach { playlist ->
                                                LiquidMenuRow(null, MeloXSymbol.Library, "provider-playlist:${playlist.id}", !busy, label = playlist.title) {
                                                    operation { requireNotNull(writer).addTrackToPlaylist(requireNotNull(track), playlist); onDismiss() }
                                                }
                                            }
                                        }
                                    }
                                }

                                PlayerLiquidMenuPage.Sleep -> {
                                    LiquidSubmenuHeader(
                                        title = desktopString("ui.sleep.title"),
                                        backTag = "sleep-back",
                                    ) { page = PlayerLiquidMenuPage.Main }
                                    LiquidMenuDivider()
                                    MeloXSleepTimerRows(onDismiss) { label, rowId, action ->
                                        LiquidMenuRow(null, MeloXSymbol.Clock, "sleep-$rowId", label = label, onClick = action)
                                    }
                                }

                                PlayerLiquidMenuPage.LyricOffset -> {
                                    LiquidSubmenuHeader(
                                        title = melox.ui.legal.pinnedString("player_lyric_offset"),
                                        backTag = "lyric-offset-back",
                                    ) { page = PlayerLiquidMenuPage.Main }
                                    LiquidMenuDivider()
                                    if (offsetTrack != null) {
                                        val offsetFocus = remember(offsetTrack) { FocusRequester() }
                                        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                                        var positioned by remember(offsetTrack) { mutableStateOf(false) }
                                        LaunchedEffect(positioned) { if (positioned) runCatching { offsetFocus.requestFocus() } }
                                        CompositionLocalProvider(melox.ui.glass.LocalMeloXLayerBackdrop provides null) {
                                            melox.ui.screens.BilibiliOffset(
                                                song,
                                                Modifier
                                                    .focusRequester(offsetFocus)
                                                    .onPreviewKeyEvent { event ->
                                                        val store = melox.provider.bilibili.BilibiliLyricOffsetStore
                                                        val current = store.read(offsetTrack.value)
                                                        val step = if (rtl) -100 else 100
                                                        val next = when (event.key) {
                                                            Key.DirectionRight -> current + step
                                                            Key.DirectionLeft -> current - step
                                                            Key.MoveHome -> -5_000
                                                            Key.MoveEnd -> 5_000
                                                            else -> return@onPreviewKeyEvent false
                                                        }
                                                        if (event.type == KeyEventType.KeyDown) {
                                                            store.write(offsetTrack.value, next.coerceIn(-5_000, 5_000))
                                                        }
                                                        true
                                                    }
                                                    .focusable()
                                                    .onGloballyPositioned { positioned = true },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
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
                val anchorCenter = anchorRectInOverlay?.center ?: Offset(layoutW * 0.40f, layoutH * 0.74f)
                val anchorTop = anchorRectInOverlay?.top ?: (anchorCenter.y - 16.dp.toPx())
                val maxX = (layoutW - w - marginPx).coerceAtLeast(marginPx)
                val maxY = (layoutH - h - marginPx).coerceAtLeast(marginPx)
                val preferredRightX = (anchorCenter.x - anchorAlignOffsetPx).roundToInt()
                val desiredX = if (preferredRightX + w <= layoutW - marginPx) preferredRightX
                    else (anchorCenter.x - w + anchorAlignOffsetPx).roundToInt()
                val menuX = desiredX.coerceIn(marginPx, maxX)
                val desiredY = (anchorTop - h - gapPx).roundToInt()
                val menuY = desiredY.coerceIn(marginPx, maxY)
                val nextPivot = TransformOrigin(
                    pivotFractionX = if (w > 0) (anchorCenter.x - menuX) / w.toFloat() else 0.16f,
                    pivotFractionY = if (h > 0) (anchorCenter.y - menuY) / h.toFloat() else 1.0f,
                )
                pivotRef[0] = nextPivot
                layout(layoutW, layoutH) {
                    placeable.place(menuX, menuY)
                }
            },
        )
        }
    }

    // Secondary modal dialogs stay alive smoothly after the Liquid Glass menu morphs back into `...`.
    pluginEntry?.let { (target, resourceId) ->
        if (pluginManager != null) {
            melox.ui.screens.PluginContributionDialog(
                pluginManager, target.state,
                melox.plugin.PluginUiRequest(target.entry, resource = resourceId),
            ) { pluginEntry = null }
        }
    }
    creatingFolderTrack?.let { targetTrack ->
        DesktopCreateCollectionFolderDialog(
            initialTrack = targetTrack,
            onDismiss = { creatingFolderTrack = null },
            onCreated = { },
        )
    }
    creatingPlaylistTarget?.let { (targetSong, targetTrack) ->
        val targetId = targetSong.neteaseSongId
        DesktopPlaylistCreation(
            privateSupported = targetId != null,
            busy = busy,
            error = error,
            onDismiss = { if (!busy) creatingPlaylistTarget = null },
        ) { name, private ->
            operation {
                when {
                    local != null && targetTrack != null -> local.createPlaylistWithTrack(name, targetTrack)
                    targetId != null -> operations.createPlaylist(name, private)
                    else -> requireNotNull(creator).createPlaylist(name)
                }
                creatingPlaylistTarget = null
            }
        }
    }
    feedbackRequest?.let { request ->
        RecommendationFeedbackDialog(request, feedbackCopy) { feedbackRequest = null }
    }
    wikiTarget?.let { (targetId, targetName) ->
        DesktopSongWikiDialog(targetId, targetName, { wikiTarget = null }, wikiLoader)
    }
    if (error != null && creatingPlaylistTarget == null) {
        DesktopMessageDialog("ui.library.error.title", requireNotNull(error), onDismiss = { error = null })
    }
}

@Composable
private fun LiquidSubmenuHeader(title: String, backTag: String, onBack: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (hovered) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .hoverable(interaction)
            .testTag("desktop-song-$backTag")
            .clickable(role = Role.Button, onClick = onBack)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MeloXSymbolIcon(MeloXSymbol.ChevronLeft, size = 12, weight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.86f))
        Text(
            title,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiquidMenuDivider() {
    HorizontalDivider(
        Modifier.padding(vertical = 5.dp, horizontal = 9.dp),
        thickness = 0.5.dp,
        color = Color.White.copy(alpha = 0.16f),
    )
}

@Composable
private fun LiquidMenuRow(
    key: String?,
    symbol: MeloXSymbol?,
    tag: String,
    enabled: Boolean = true,
    label: String = key?.let(::desktopString).orEmpty(),
    detail: String? = null,
    submenu: Boolean = false,
    accentIcon: Color? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val textColor = Color.White.copy(alpha = if (!enabled) 0.36f else if (hovered) 1f else 0.92f)
    val iconColor = if (accentIcon != null && enabled && !hovered) accentIcon else textColor
    val rowShape = RoundedCornerShape(9.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 31.dp)
            .clip(rowShape)
            .background(if (hovered && enabled) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .then(
                if (hovered && enabled) Modifier.border(0.5.dp, Color.White.copy(alpha = 0.24f), rowShape)
                else Modifier
            )
            .testTag("desktop-song-$tag")
            .hoverable(interaction)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) {
            if (symbol != null) MeloXSymbolIcon(symbol, size = 13, weight = FontWeight.Medium, color = iconColor)
        }
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = textColor,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = if (hovered && enabled) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    detail,
                    color = Color.White.copy(alpha = if (enabled) 0.58f else 0.32f),
                    fontSize = 10.5.sp,
                    lineHeight = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (submenu) {
            MeloXSymbolIcon(MeloXSymbol.ChevronRight, size = 10, weight = FontWeight.SemiBold, color = textColor.copy(alpha = 0.72f))
        }
    }
}
