package melox.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.capsule.ContinuousRoundedRectangle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import melox.account.NeteaseSessionStore
import melox.account.rememberNeteaseSessionStore
import melox.library.MeloXCollectionsStore
import melox.library.NeteaseLibraryCache
import melox.library.NeteaseLibraryClient
import melox.library.NeteasePlaylistSummary
import melox.model.SearchSong
import melox.music.model.MusicSource
import melox.network.*
import melox.playback.PlaybackCommands
import melox.ui.navigation.MeloXCollectionLaunchBus
import melox.ui.navigation.MeloXCollectionTarget
import melox.ui.screens.PlaylistDetailScreen
import melox.ui.screens.LibraryPlaylistRemovalButton
import melox.ui.screens.PlaylistRemovalCatalog
import melox.ui.screens.PlaylistRemovalConsent
import melox.ui.screens.rememberLibraryPlaylistGateway
import melox.ui.screens.NeteasePlaylistRemovalDialog
import melox.ui.theme.MeloXColors
import melox.ui.theme.MeloXDesktopDisplayFontFamily
import melox.ui.theme.MeloXDesktopTextFontFamily
import kotlin.math.floor

private data class DesktopLibraryCard(val id: Long, val title: String, val subtitle: String, val artwork: String?, val playlist: NeteasePlaylistSummary? = null, val open: () -> Unit)

/** Non-NetEase providers keep the macOS 27 grid/list structure alongside local collections. */
@Composable
internal fun MeloXDesktopProviderLibrary(source: MusicSource, playlists: List<NeteasePlaylistSummary>,
    loading: Boolean, error: String?, accountName: String?, onLogin: () -> Unit, onRetry: () -> Unit,
    onOpen: (NeteasePlaylistSummary) -> Unit) {
    val collections by MeloXCollectionsStore.snapshot.collectAsState()
    var creatingFolder by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalTextStyle provides androidx.compose.ui.text.TextStyle(fontFamily = MeloXDesktopTextFontFamily,
        fontSize = 13.sp, color = colors.onSurface)) {
        Column(Modifier.fillMaxSize().background(colors.background).desktopVerticalScroll()
            .padding(horizontal = 36.dp, vertical = 28.dp).testTag("desktop-provider-library"),
            verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(desktopString("ui.navigation.library"), fontFamily = MeloXDesktopDisplayFontFamily, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                        Text(source.displayName, fontSize = 12.5.sp, color = colors.onSurfaceVariant)
                    }
                    accountName?.let { Text(it, color = colors.onSurfaceVariant, fontSize = 12.5.sp) }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.onSurface.copy(alpha = 0.08f))
            }
            DesktopCollectionsOverviewSection(
                onCreateFolder = { creatingFolder = true },
                onOpenSavedPlaylist = { saved -> onOpen(saved.toNeteasePlaylistSummary()) },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.onSurface.copy(alpha = 0.08f))
            Text(
                collectionUiText("${source.displayName} 歌单", "${source.displayName} Playlists"),
                fontFamily = MeloXDesktopDisplayFontFamily,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            when {
                loading && playlists.isEmpty() -> Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MeloXColors.appleAccent())
                }
                playlists.isEmpty() -> Column(Modifier.fillMaxWidth().heightIn(min = 240.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                    Text(desktopString(if (accountName == null) "ui.desktop.library.sign_in_title" else "ui.desktop.library.empty"),
                        fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(error ?: desktopString("ui.desktop.library.empty.message"), color = colors.onSurfaceVariant)
                    if (accountName == null) DesktopDialogButton("ui.common.login", prominent = true, tag = "provider-library-login", onClick = onLogin)
                    if (error != null) DesktopDialogButton("ui.common.retry", tag = "provider-library-retry", onClick = onRetry)
                }
                else -> BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val count = floor((maxWidth.value + 20) / 165).toInt().coerceAtLeast(1)
                    val width = ((maxWidth.value - (count - 1) * 20) / count).coerceAtMost(205f).dp
                    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        playlists.chunked(count).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                row.forEach { playlist ->
                                    val key = MeloXCollectionsStore.keyFor(playlist)
                                    val fav = key in collections.favoritePlaylistKeys
                                    DesktopHomeMediaCard(playlist.name, playlist.creatorName, playlist.coverUrl, width,
                                        "desktop-provider-library-card:${playlist.id}", playlist.playCount,
                                        onOpen = { onOpen(playlist) },
                                        isFavorited = fav,
                                        onToggleFavorite = { MeloXCollectionsStore.togglePlaylistFavorite(playlist) })
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(92.dp))
        }
    }
    if (creatingFolder) DesktopCreateCollectionFolderDialog(onDismiss = { creatingFolder = false })
}

/** DesktopLibraryView uses sidebar destinations, never the phone segmented picker. */
@Composable
internal fun MeloXDesktopLibrary(page: String?, onLogin: () -> Unit) {
    val session = rememberNeteaseSessionStore()
    val revision by NeteaseSessionStore.revision.collectAsState()
    var section by remember(page) { mutableStateOf(page ?: "Playlists") }
    val identityRevision by NeteaseSessionStore.libraryIdentityRevision.collectAsState()
    val identityKey = if (section in setOf("Songs", "Playlists")) identityRevision else 0L
    val cookie = remember(revision) { NeteaseSessionStore.readCookie() }
    val client = remember(cookie) { NeteaseLibraryClient(cookieProvider = { cookie }) }
    val cache = remember { NeteaseLibraryCache() }
    val details = remember(cookie) { NeteaseCollectionDetailsClient({ cookie }) }
    val universal = remember(cookie) { NeteaseUniversalSearchClient(cookieProvider = { cookie }) }
    val operations = remember(cookie) { NeteaseMusicOperationsClient(cookieProvider = { cookie }) }
    var songs by remember(section, cookie, revision, identityKey) { mutableStateOf<List<SearchSong>>(emptyList()) }
    var cards by remember(section, cookie, revision, identityKey) { mutableStateOf<List<DesktopLibraryCard>>(emptyList()) }
    var playlist by remember(section, cookie, revision, identityKey) { mutableStateOf<NeteasePlaylistSummary?>(null) }
    var podcast by remember(section, cookie, revision, identityKey) { mutableStateOf<MeloXPodcast?>(null) }
    var loading by remember(section, cookie, revision, identityKey) { mutableStateOf(session.isLoggedIn) }
    var error by remember(section, cookie, revision, identityKey) { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var offlineRows by remember(section, cookie, revision, identityKey) { mutableStateOf<List<Pair<String, String>>?>(null) }
    val playlistOwner = remember(section, cookie, revision, identityKey) {
        if (section == "Playlists") verifiedWideLibraryOwner(cookie, revision) else null
    }
    val removeGateway = rememberLibraryPlaylistGateway(playlistOwner?.userId, revision, cookie,
        section == "Playlists" && playlist == null && offlineRows == null && !loading && error == null)
    var removingPlaylist by remember(section, playlist, removeGateway) { mutableStateOf<PlaylistRemovalConsent?>(null) }
    var creating by remember(cookie, revision, identityKey) { mutableStateOf(false) }
    var creatingLocalFolder by remember(section) { mutableStateOf(false) }
    var busy by remember(cookie, revision, identityKey) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val title = when (section) {
        "Playlists" -> "ui.navigation.library.liked_playlists"; "Albums" -> "ui.navigation.library.liked_albums"
        "Artists" -> "ui.library.artists.title"; "Podcasts" -> "ui.navigation.library.podcasts"
        "History" -> "ui.navigation.library.history"; else -> "ui.navigation.library.liked_songs"
    }
    LaunchedEffect(section, cookie, revision, identityKey, refresh) {
        session.reloadFromStorage()
        if (!NeteaseSessionStore.containsMusicU(cookie)) {
            if (revision == NeteaseSessionStore.revision.value) recentWideLibrary.bind(null)
            loading = false
            return@LaunchedEffect
        }
        if (section in setOf("Cloud", "Downloads")) {
            loading = false
            return@LaunchedEffect
        }
        loading = true; error = null
        try {
            when (section) {
                "Albums" -> cards = details.subscribedAlbums().map { album -> DesktopLibraryCard(album.id, album.name, album.artistText, album.artworkUrl) { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.Album(album.id, album.name)) } }
                "Artists" -> cards = details.subscribedArtists().map { artist -> DesktopLibraryCard(artist.id, artist.name, artist.aliases.joinToString(" / "), artist.artworkUrl) { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.Artist(artist.id)) } }
                "Podcasts" -> cards = universal.subscribedPodcasts().map { value -> DesktopLibraryCard(value.id, value.name, value.host?.nickname.orEmpty(), value.artworkUrl) { podcast = value } }
                "History" -> songs = client.recentSongs()
                else -> {
                    if (verifiedWideLibraryOwner(cookie, revision) == null) {
                        session.refreshProfile()
                        currentCoroutineContext().ensureActive()
                    }
                    if (NeteaseSessionStore.revision.value != revision || NeteaseSessionStore.readCookie() != cookie) {
                        throw CancellationException("Library account changed")
                    }
                    val owner = verifiedWideLibraryOwner(cookie, revision)
                        ?: throw java.io.IOException(desktopString("ui.desktop.library.sign_in_message"))
                    fun checkOwner() = requireWideLibraryOwner(owner, cookie)
                    checkOwner()
                    recentWideLibrary.bind(owner)
                    val stored = cache.loadSnapshot(owner.userId)
                    currentCoroutineContext().ensureActive()
                    checkOwner()
                    val personalClient = NeteaseLibraryClient(cookieProvider = {
                        cookie.takeIf { verifiedWideLibraryOwner(cookie, revision) == owner }.orEmpty()
                    })
                    if (section == "Playlists") {
                        val saved = recentWideLibrary.playlists(owner)
                            ?: stored?.playlists?.let { recentWideLibrary.filterPlaylists(owner, it) }
                        offlineRows = saved?.map { it.name to it.creatorName }
                        val fresh = personalClient.userPlaylists(owner.userId)
                        currentCoroutineContext().ensureActive()
                        checkOwner()
                        val available = recentWideLibrary.recordPlaylists(owner, fresh)
                        cards = available.map { value -> DesktopLibraryCard(value.id, value.name, value.creatorName, value.coverUrl, value) { playlist = value } }
                        offlineRows = null
                        try { cache.updateExistingLibrarySnapshot(owner.userId, ::checkOwner) { it.copy(playlists = available) } }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { /* Keep the confirmed live result; local cache update is best effort. */ }
                    } else {
                        val saved = recentWideLibrary.favorites(owner) ?: stored?.savedWideFavorites()
                        offlineRows = saved?.songs?.map { it.name to it.artists }
                        val fresh = personalClient.readOrderedLibraryFavorites(owner.userId)
                        currentCoroutineContext().ensureActive()
                        checkOwner()
                        val available = retainWideFavoriteOrder(fresh, saved)
                        recentWideLibrary.recordFavorites(owner, available)
                        songs = available.songs
                        offlineRows = null
                        if (available.verifiedOrder != null && available.playlistId != null) {
                            try {
                                cache.updateExistingLibrarySnapshot(owner.userId, ::checkOwner) { previous ->
                                    previous.copy(likedSongs = available.songs, likedPlaylistId = available.playlistId,
                                        favoriteOrderedIds = available.verifiedOrder)
                                }
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { /* Keep the confirmed live result. */ }
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (revision == NeteaseSessionStore.revision.value && NeteaseSessionStore.readCookie() == cookie) {
                error = failure.message ?: desktopString("ui.error.unknown")
            }
        } finally { loading = false }
    }
    melox.ui.navigation.MeloXBackHandler(LocalSonifyDedicatedLibraryPage.current && (playlist != null || podcast != null)) {
        if (playlist != null) playlist = null else podcast = null
    }
    val showInlineTabs = playlist == null && podcast == null && section !in setOf("Cloud", "Downloads")
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (showInlineTabs) {
            val tabItems = listOf(
                "Playlists" to desktopString("ui.navigation.library.liked_playlists"),
                "Songs" to desktopString("ui.navigation.library.liked_songs"),
                "Albums" to desktopString("ui.navigation.library.liked_albums"),
                "Artists" to desktopString("ui.library.artists.title"),
                "History" to desktopString("ui.navigation.library.history"),
            )
            val colors = MaterialTheme.colorScheme
            Row(Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .clip(ContinuousRoundedRectangle(9.dp))
                        .background(colors.onSurface.copy(alpha = 0.06f))
                        .border(0.5.dp, colors.onSurface.copy(alpha = 0.09f), ContinuousRoundedRectangle(9.dp))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    tabItems.forEach { (id, label) ->
                        val active = section == id
                        Box(
                            Modifier
                                .height(28.dp)
                                .clip(ContinuousRoundedRectangle(7.dp))
                                .background(if (active) colors.surface else Color.Transparent)
                                .then(if (active) Modifier.border(0.5.dp, colors.onSurface.copy(alpha = 0.12f), ContinuousRoundedRectangle(7.dp)) else Modifier)
                                .testTag("desktop-library-tab:$id")
                                .clickable(role = Role.Tab) { section = id }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) colors.onSurface else colors.onSurface.copy(alpha = 0.68f))
                        }
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
    when {
        section == "Cloud" -> MeloXDesktopCloud(onLogin)
        section == "Downloads" -> MeloXDesktopDownloads()
        playlist != null -> PlaylistDetailScreen(requireNotNull(playlist), onBack = { playlist = null })
        podcast != null -> MeloXDesktopPodcastDetail(universal, requireNotNull(podcast)) { podcast = null }
        offlineRows != null -> DesktopCachedNeteaseLibrary(section, title, requireNotNull(offlineRows), loading) { refresh++ }
        section in setOf("Songs", "History") -> DesktopLibrarySongs(title, songs, loading, error, { refresh++ }, if (session.isLoggedIn) null else onLogin, tag = "desktop-library:$section")
        else -> Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).desktopVerticalScroll().padding(horizontal = 36.dp, vertical = 22.dp).testTag("desktop-library:$section"), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(desktopString(title), Modifier.weight(1f), fontFamily = MeloXDesktopDisplayFontFamily, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    if (section == "Playlists") DesktopDialogButton("ui.playlists.create.title", session.isLoggedIn && error == null && !loading, "desktop-library-create") { creating = true }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            }
            if (section == "Playlists") {
                DesktopCollectionsOverviewSection(
                    onCreateFolder = { creatingLocalFolder = true },
                    onOpenSavedPlaylist = { saved -> playlist = saved.toNeteasePlaylistSummary() },
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            }
            when {
                loading -> Box(Modifier.fillMaxWidth().height(340.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MeloXColors.appleAccent()) }
                cards.isEmpty() -> Column(Modifier.fillMaxWidth().heightIn(min = 340.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                    Text(desktopString(if (session.isLoggedIn) "ui.desktop.library.empty" else "ui.desktop.library.sign_in_title"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(error ?: desktopString(if (session.isLoggedIn) "ui.desktop.library.empty.message" else "ui.desktop.library.sign_in_message"))
                    if (!session.isLoggedIn) DesktopDialogButton("ui.common.login", onClick = onLogin)
                    else if (error != null) DesktopDialogButton("ui.common.retry") { refresh++ }
                }
                else -> BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val count = floor((maxWidth.value + 20) / 165).toInt().coerceAtLeast(1)
                    val width = ((maxWidth.value - (count - 1) * 20) / count).coerceAtMost(205f).dp
                    val account = removeGateway.account()
                    val catalog = remember(cards) { PlaylistRemovalCatalog(cards.mapNotNull { it.playlist }) }
                    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) { cards.chunked(count).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        row.forEach { card ->
                            val value = card.playlist
                            if (value != null) DesktopLibraryPlaylistCard(value, width, card.open,
                                removal = catalog.actionFor(account, value.id), onRemove = { removingPlaylist = it })
                            else DesktopHomeMediaCard(card.title, card.subtitle, card.artwork, width, "desktop-library-card:${card.id}", onOpen = card.open, isCircular = section == "Artists")
                        }
                    } } }
                }
            }
            Spacer(Modifier.height(90.dp))
        }
    }
        }
    }
    if (creatingLocalFolder) DesktopCreateCollectionFolderDialog(onDismiss = { creatingLocalFolder = false })
    if (creating && offlineRows == null) DesktopPlaylistCreation(true, busy, error, { if (!busy) creating = false }) { name, private ->
        busy = true
        scope.launch {
            try { operations.createPlaylist(name, private); creating = false; refresh++ }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: desktopString("ui.error.unknown") }
            finally { busy = false }
        }
    }
    removingPlaylist?.takeIf { offlineRows == null }?.let { consent ->
        NeteasePlaylistRemovalDialog(consent, removeGateway,
            onDismiss = { removingPlaylist = null },
            onRemoved = {
                removingPlaylist = null
                val owner = verifiedWideLibraryOwner(cookie, revision)
                if (owner != null && owner.userId == consent.account.userId && owner.revision == consent.account.revision) {
                    recentWideLibrary.confirmRemoval(owner, consent.playlistId)
                    cards = cards.filterNot { it.id == consent.playlistId }
                    scope.launch {
                        try {
                            cache.updateExistingLibrarySnapshot(owner.userId, { requireWideLibraryOwner(owner, cookie) }) {
                                it.copy(playlists = it.playlists.filterNot { row -> row.id == consent.playlistId })
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { /* Do not retry the remote mutation if local invalidation was unavailable. */ }
                        requireWideLibraryOwner(owner, cookie)
                        refresh++
                    }
                }
            })
    }
}


@Composable
internal fun DesktopLibraryPlaylistCard(
    playlist: NeteasePlaylistSummary,
    width: androidx.compose.ui.unit.Dp,
    onOpen: () -> Unit,
    removal: PlaylistRemovalConsent? = null,
    onRemove: (PlaylistRemovalConsent) -> Unit = {},
) {
    Column(Modifier.width(width)) {
        DesktopHomeMediaCard(playlist.name, playlist.creatorName, playlist.coverUrl, width,
            "desktop-library-card:${playlist.id}", onOpen = onOpen)
        if (removal != null) LibraryPlaylistRemovalButton(removal, "desktop-library-remove:${playlist.id}", onRemove)
    }
}
