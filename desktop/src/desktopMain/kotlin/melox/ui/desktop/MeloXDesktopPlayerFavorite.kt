package melox.ui.desktop

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import melox.account.NeteaseSessionStore
import melox.library.MeloXCollectionsStore
import melox.library.NeteaseLibraryClient
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.music.provider.FavoriteCapability
import melox.music.provider.FavoriteStateCapability
import melox.network.NeteaseMusicOperationsClient
import melox.network.NeteaseSearchClient
import melox.music.provider.MeloXMusicProviders
import melox.music.provider.MeloXUnifiedFavorites
import melox.ui.foundation.MeloXSymbol
import melox.ui.theme.MeloXColors

/**
 * Real single-track favorite control for Now Playing:
 * uses unified favorites when enabled, native provider favorite APIs when available & signed in,
 * and seamlessly falls back to app-owned [MeloXCollectionsStore] for Kugou/KugouLite and all other sources.
 */
@Composable
internal fun DesktopPlayerFavorite(track: MusicTrack, scale: Float, refreshKey: Boolean) = key(track.id) {
    val scope = rememberCoroutineScope()
    val registry = remember { MeloXMusicProviders.create() }
    val generation by registry.changes.collectAsState()
    val provider = remember(generation) { registry[track.id.sourceId] }
    val reader = provider as? FavoriteStateCapability
    val writer = provider as? FavoriteCapability
    val neteaseId = track.id.value.toLongOrNull()?.takeIf { track.id.sourceId.builtIn == MusicSource.Netease }
    val unifiedRevision by MeloXUnifiedFavorites.revision.collectAsState()
    val collectionsRevision by MeloXCollectionsStore.revision.collectAsState()
    val unified = MeloXUnifiedFavorites.enabled()
    val session by NeteaseSessionStore.revision.collectAsState()
    val neteaseSignedIn = remember(session) { NeteaseSessionStore.containsMusicU(NeteaseSessionStore.readCookie()) }
    val useRemoteNetease = !unified && neteaseId != null && neteaseSignedIn
    val useProviderApi = !unified && !useRemoteNetease && reader != null && writer != null
    val useAppCollections = !unified && !useRemoteNetease && !useProviderApi
    var liked by remember { mutableStateOf<Boolean?>(if (useAppCollections) MeloXCollectionsStore.isTrackFavorited(track) else null) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var pendingToggle by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun read(): Boolean = when {
        unified -> MeloXUnifiedFavorites.contains(track)
        useAppCollections -> MeloXCollectionsStore.isTrackFavorited(track)
        useRemoteNetease -> {
            val cookie = { NeteaseSessionStore.readCookie() }
            val profile = NeteaseSearchClient(cookieProvider = cookie).accountProfile()
            withContext(Dispatchers.IO) { requireNotNull(neteaseId) in NeteaseLibraryClient(cookie).likedSongIdsBlocking(profile.userId) }
        }
        else -> requireNotNull(reader).isFavorite(track)
    }

    LaunchedEffect(session, refreshKey, unifiedRevision, collectionsRevision, generation, useAppCollections) {
        if (refreshKey || busy) return@LaunchedEffect
        if (useAppCollections) {
            liked = MeloXCollectionsStore.isTrackFavorited(track)
            return@LaunchedEffect
        }
        liked = null
        busy = true
        reading = true
        try { liked = read() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (pendingToggle) {
                pendingToggle = false
                error = failure.message ?: desktopString("ui.error.favorite_failed")
            }
        }
        finally { reading = false; busy = false }
    }

    fun toggle() {
        if (useAppCollections) {
            liked = MeloXCollectionsStore.toggleTrackFavorite(track)
            return
        }
        busy = true
        scope.launch {
            try {
                val desired = !(liked ?: read())
                if (unified) withContext(Dispatchers.IO) { MeloXUnifiedFavorites.set(track, desired) }
                else if (useRemoteNetease) {
                    NeteaseMusicOperationsClient(cookieProvider = { NeteaseSessionStore.readCookie() }).setSongLiked(requireNotNull(neteaseId), desired)
                    MeloXCollectionsStore.setTrackFavorited(track, desired)
                } else {
                    requireNotNull(writer).setFavorite(track, desired)
                    MeloXCollectionsStore.setTrackFavorited(track, desired)
                }
                liked = desired
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: desktopString("ui.error.favorite_failed") }
            finally { busy = false }
        }
    }

    LaunchedEffect(busy, pendingToggle) {
        if (!busy && pendingToggle) { pendingToggle = false; toggle() }
    }

    DesktopPlayerCircleButton(
        symbol = if (liked == true) MeloXSymbol.HeartFill else MeloXSymbol.Heart,
        tag = "desktop-player-favorite",
        label = desktopString(if (liked == true) "ui.desktop.collection.unfavorite" else "ui.desktop.collection.favorite"),
        scale = scale,
        accentTint = if (liked == true) MeloXColors.AppleMusicAccentDark else null,
        state = if (busy) "loading" else when (liked) { true -> "liked"; false -> "unliked"; null -> "unknown" },
        loading = busy,
    ) {
        if (busy) { if (reading) pendingToggle = true }
        else toggle()
    }

    error?.let { message ->
        AlertDialog(onDismissRequest = { error = null }, title = { Text(desktopString("ui.error.favorite_failed")) },
            text = { Text(message) }, confirmButton = {
                TextButton(onClick = { error = null }) { Text(desktopString("ui.common.close")) }
            })
    }
}
