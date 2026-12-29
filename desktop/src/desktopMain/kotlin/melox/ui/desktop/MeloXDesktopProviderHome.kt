package melox.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import melox.library.MeloXCollectionsStore
import melox.model.SearchSong
import melox.music.model.*
import melox.music.provider.MeloXLegacyUiBridge
import melox.playback.PlaybackCommands
import melox.ui.theme.MeloXColors
import melox.ui.theme.MeloXDesktopDisplayFontFamily

/** Provider-native feed with Desktop geometry and complete actionable ranking routes. */
@Composable
internal fun MeloXDesktopProviderHome(source: SourceId, sourceLabel: String, feed: MusicHomeFeed?, loading: Boolean, error: String?,
    onRetry: () -> Unit, onPlaylist: (MusicPlaylistSummary) -> Unit, onRanking: (MusicRankingSummary) -> Unit) {
    val scroll = rememberLazyListState()
    val queue by PlaybackCommands.queue.collectAsState()
    val state by melox.playback.MeloXPlaybackOutput.state.collectAsState()
    val collections by MeloXCollectionsStore.snapshot.collectAsState()
    var actionSong by remember(source) { mutableStateOf<SearchSong?>(null) }
    var menuAnchor by remember(source) { mutableStateOf<IntOffset?>(null) }
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    CompositionLocalProvider(LocalTextStyle provides androidx.compose.ui.text.TextStyle(
        fontFamily = melox.ui.theme.MeloXDesktopTextFontFamily, fontSize = 13.sp, color = colors.onSurface)) {
    LazyColumn(Modifier.fillMaxSize().background(colors.background).desktopPromotedDragScroll(scroll)
        .testTag("desktop-provider-home:${source.builtIn?.name ?: source.value}"), state = scroll,
        contentPadding = PaddingValues(start = 36.dp, end = 36.dp, top = 28.dp, bottom = 150.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp)) {
        item("title") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(desktopString("ui.navigation.home"), fontFamily = MeloXDesktopDisplayFontFamily, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                        Text(sourceLabel, color = colors.onSurfaceVariant, fontSize = 12.5.sp)
                    }
                    DesktopPluginEntries(melox.plugin.PluginUiSlot.Home, owner = source)
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.onSurface.copy(alpha = 0.08f))
            }
        }
        if (loading && feed == null) item("loading") { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = accent) }
        if (feed?.recommendedPlaylists?.isNotEmpty() == true) item("playlists") {
            Text(desktopString("ui.home.section.recommended_playlists"), fontFamily = MeloXDesktopDisplayFontFamily, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            DesktopHomePagingShelf(feed.recommendedPlaylists, { it.id.value }, 175.dp, 20.dp, 0, "provider-home-playlists:${source.value}") { playlist ->
                val key = MeloXCollectionsStore.keyFor(playlist)
                val fav = key in collections.favoritePlaylistKeys
                DesktopHomeMediaCard(playlist.title, playlist.creatorName.orEmpty(), playlist.artworkUrl, 175.dp,
                    "desktop-provider-home-playlist:${playlist.id.value}", playlist.playCount ?: 0,
                    onOpen = { onPlaylist(playlist) },
                    isFavorited = fav,
                    onToggleFavorite = { MeloXCollectionsStore.togglePlaylistFavorite(playlist) })
            }
        }
        if (feed?.rankings?.isNotEmpty() == true) item("rankings") {
            Text(desktopString("ui.category.toplists"), fontFamily = MeloXDesktopDisplayFontFamily, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            DesktopHomePagingShelf(feed.rankings, { it.id.value }, 175.dp, 20.dp, 0, "provider-home-rankings:${source.value}") { ranking ->
                DesktopHomeMediaCard(ranking.title, ranking.subtitle.orEmpty(), ranking.artworkUrl, 175.dp,
                    "desktop-provider-home-ranking:${ranking.id.value}", onOpen = { onRanking(ranking) })
            }
        }
        if (feed?.newSongs?.isNotEmpty() == true) item("songs") {
            val songs = feed.newSongs.map(MeloXLegacyUiBridge::track)
            Text(desktopString("ui.desktop.explore.new_songs"), fontFamily = MeloXDesktopDisplayFontFamily, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Column {
                songs.forEachIndexed { index, song -> DesktopCollectionTrackRow(index + 1, song,
                    queue.songs.getOrNull(queue.index)?.id == song.id, state.isPlaying, false,
                    { PlaybackCommands.playQueue(songs, song.id) },
                    onMore = { anchor -> menuAnchor = anchor; actionSong = song }, showsArtwork = true) }
            }
        }
        error?.let { message -> item("error") {
            Text(message, color = colors.error, modifier = Modifier.testTag("provider-home-error"))
            TextButton(onRetry, Modifier.testTag("provider-home-retry")) { Text(desktopString("ui.common.retry")) }
        } }
        if (!loading && error == null && feed?.recommendedPlaylists.isNullOrEmpty() && feed?.newSongs.isNullOrEmpty() && feed?.rankings.isNullOrEmpty()) item("empty") {
            Text(desktopString("ui.desktop.library.empty.message"), color = colors.onSurfaceVariant)
            TextButton(onRetry) { Text(desktopString("ui.common.retry")) }
        }
    }
    actionSong?.let { song ->
        MeloXDesktopSongMenu(song = song, onDismiss = { actionSong = null }, anchor = menuAnchor)
    }
    }
}
