package melox.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import melox.model.SearchSong
import melox.music.model.MeloXTrackJson
import melox.music.model.MusicAlbumRef
import melox.music.model.MusicArtistRef
import melox.music.model.MusicPlaylistSummary
import melox.music.model.MusicResourceId
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.music.model.ProviderTrackMetadata
import melox.music.model.SourceId
import melox.music.model.TrackAvailability
import melox.music.provider.MeloXLegacyUiBridge
import melox.platform.MeloXPreferences
import melox.platform.getPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** User-created collection folder ("收藏夹") capable of holding tracks from any music source. */
data class MeloXCollectionFolder(
    val id: String,
    val name: String,
    val description: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val tracks: List<MusicTrack> = emptyList(),
) {
    val coverUrl: String?
        get() = tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl

    val collageUrls: List<String>
        get() = tracks.mapNotNull { it.artworkUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
}

/** App-level bookmarked / collected playlist (including homepage recommended playlists from any source). */
data class MeloXSavedPlaylist(
    val key: String,
    val sourceId: String,
    val nativeId: String,
    val neteaseId: Long? = null,
    val title: String,
    val artworkUrl: String? = null,
    val creatorName: String = "",
    val description: String? = null,
    val trackCount: Int = 0,
    val playCount: Long = 0L,
    val savedAt: Long = 0L,
) {
    fun toNeteasePlaylistSummary(): NeteasePlaylistSummary {
        val parsedSource = SourceId.parse(sourceId)
        if (neteaseId != null && neteaseId > 0L && (parsedSource == null || parsedSource.builtIn == MusicSource.Netease)) {
            return NeteasePlaylistSummary(
                id = neteaseId,
                name = title,
                coverUrl = artworkUrl,
                trackCount = trackCount,
                creatorName = creatorName,
                playCount = playCount,
                description = description,
                subscribed = true,
            )
        }
        val resolvedSource = parsedSource ?: SourceId.fromBuiltIn(MusicSource.Netease)
        val summary = MusicPlaylistSummary(
            id = MusicResourceId(resolvedSource, nativeId),
            title = title,
            artworkUrl = artworkUrl,
            creatorName = creatorName.takeIf(String::isNotBlank),
            description = description,
            trackCount = trackCount.takeIf { it > 0 },
            playCount = playCount.takeIf { it > 0L },
        )
        return MeloXLegacyUiBridge.playlist(summary).copy(subscribed = true)
    }
}

data class MeloXCollectionsSnapshot(
    val folders: List<MeloXCollectionFolder> = emptyList(),
    val favoriteTracks: List<MusicTrack> = emptyList(),
    val favoritePlaylists: List<MeloXSavedPlaylist> = emptyList(),
) {
    /** Precomputed O(1) lookup sets for high-FPS list scrolling without per-row scans. */
    val favoriteTrackIds: Set<MusicResourceId> =
        if (favoriteTracks.isEmpty()) emptySet() else favoriteTracks.mapTo(HashSet(favoriteTracks.size)) { it.id }

    val favoritePlaylistKeys: Set<String> =
        if (favoritePlaylists.isEmpty()) emptySet() else favoritePlaylists.mapTo(HashSet(favoritePlaylists.size)) { it.key }
}

/**
 * Persistent cross-source store for user-created collection folders ("收藏夹"),
 * favorited single tracks ("收藏单曲"), and bookmarked recommended playlists ("首页推荐歌单").
 */
open class AppCollectionsStore(private val prefs: MeloXPreferences) {
    private val lock = Any()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _snapshot = MutableStateFlow(loadInternal())
    val snapshot: StateFlow<MeloXCollectionsSnapshot> = _snapshot.asStateFlow()

    fun current(): MeloXCollectionsSnapshot = _snapshot.value

    fun reload() = synchronized(lock) {
        _snapshot.value = loadInternal()
        _revision.value += 1L
    }

    fun clearAll() = synchronized(lock) {
        prefs.clear()
        _snapshot.value = MeloXCollectionsSnapshot()
        _revision.value += 1L
    }

    // ── Collection Folders ("收藏夹") ──

    fun createFolder(
        name: String,
        description: String = "",
        initialTrack: MusicTrack? = null,
    ): MeloXCollectionFolder = synchronized(lock) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "收藏夹名称不能为空" }
        val now = System.currentTimeMillis()
        val folder = MeloXCollectionFolder(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            description = description.trim(),
            createdAt = now,
            updatedAt = now,
            tracks = listOfNotNull(initialTrack),
        )
        val state = _snapshot.value
        val next = state.copy(folders = listOf(folder) + state.folders)
        commitLocked(next)
        folder
    }

    fun renameFolder(folderId: String, newName: String, newDescription: String? = null): Boolean = synchronized(lock) {
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "收藏夹名称不能为空" }
        val state = _snapshot.value
        val index = state.folders.indexOfFirst { it.id == folderId }
        if (index < 0) return@synchronized false
        val now = System.currentTimeMillis()
        val updated = state.folders.toMutableList()
        val existing = updated[index]
        updated[index] = existing.copy(
            name = trimmed,
            description = newDescription?.trim() ?: existing.description,
            updatedAt = now,
        )
        commitLocked(state.copy(folders = updated))
        true
    }

    fun deleteFolder(folderId: String): Boolean = synchronized(lock) {
        val state = _snapshot.value
        val filtered = state.folders.filterNot { it.id == folderId }
        if (filtered.size == state.folders.size) return@synchronized false
        commitLocked(state.copy(folders = filtered))
        true
    }

    fun addTrackToFolder(folderId: String, track: MusicTrack): Boolean = synchronized(lock) {
        val state = _snapshot.value
        val index = state.folders.indexOfFirst { it.id == folderId }
        if (index < 0) return@synchronized false
        val updated = state.folders.toMutableList()
        val folder = updated[index]
        if (folder.tracks.any { it.id == track.id }) return@synchronized false
        updated[index] = folder.copy(
            tracks = listOf(track) + folder.tracks,
            updatedAt = System.currentTimeMillis(),
        )
        commitLocked(state.copy(folders = updated))
        true
    }

    fun removeTrackFromFolder(folderId: String, trackId: MusicResourceId): Boolean = synchronized(lock) {
        val state = _snapshot.value
        val index = state.folders.indexOfFirst { it.id == folderId }
        if (index < 0) return@synchronized false
        val updated = state.folders.toMutableList()
        val folder = updated[index]
        val filtered = folder.tracks.filterNot { it.id == trackId }
        if (filtered.size == folder.tracks.size) return@synchronized false
        updated[index] = folder.copy(
            tracks = filtered,
            updatedAt = System.currentTimeMillis(),
        )
        commitLocked(state.copy(folders = updated))
        true
    }

    fun foldersContaining(track: MusicTrack): Set<String> =
        _snapshot.value.folders.filter { folder -> folder.tracks.any { it.id == track.id } }.map { it.id }.toSet()

    // ── Favorited Single Tracks ("收藏单曲") ──

    fun isTrackFavorited(track: MusicTrack): Boolean =
        track.id in _snapshot.value.favoriteTrackIds

    fun isSongFavorited(song: SearchSong): Boolean =
        trackIdForSearchSong(song) in _snapshot.value.favoriteTrackIds

    fun setTrackFavorited(track: MusicTrack, favorited: Boolean): Boolean = synchronized(lock) {
        val state = _snapshot.value
        val existingIdx = state.favoriteTracks.indexOfFirst { it.id == track.id }
        val nextTracks = when {
            favorited && existingIdx < 0 -> listOf(track) + state.favoriteTracks
            favorited && existingIdx >= 0 -> state.favoriteTracks.toMutableList().apply {
                val prev = this[existingIdx]
                this[existingIdx] = prev.copy(
                    artworkUrl = track.artworkUrl?.takeIf(String::isNotBlank) ?: prev.artworkUrl,
                    durationMs = track.durationMs?.takeIf { it > 0L } ?: prev.durationMs,
                )
            }
            !favorited && existingIdx >= 0 -> state.favoriteTracks.filterNot { it.id == track.id }
            else -> return@synchronized false
        }
        commitLocked(state.copy(favoriteTracks = nextTracks))
        true
    }

    fun toggleTrackFavorite(track: MusicTrack): Boolean = synchronized(lock) {
        val desired = !isTrackFavorited(track)
        setTrackFavorited(track, desired)
        desired
    }

    fun toggleSongFavorite(song: SearchSong): Boolean =
        toggleTrackFavorite(trackFromSearchSong(song))

    // ── Favorited / Collected Playlists ("首页推荐歌单") ──

    fun keyFor(playlist: MusicPlaylistSummary): String =
        "${playlist.id.sourceId.value}:${playlist.id.value}"

    fun keyFor(playlist: NeteasePlaylistSummary): String =
        playlist.providerPlaylist?.let(::keyFor) ?: "netease:${playlist.id}"

    fun isPlaylistFavorited(playlist: MusicPlaylistSummary): Boolean =
        keyFor(playlist) in _snapshot.value.favoritePlaylistKeys

    fun isPlaylistFavorited(playlist: NeteasePlaylistSummary): Boolean =
        keyFor(playlist) in _snapshot.value.favoritePlaylistKeys

    fun setPlaylistFavorited(playlist: MusicPlaylistSummary, favorited: Boolean): Boolean = synchronized(lock) {
        val key = keyFor(playlist)
        val entry = MeloXSavedPlaylist(
            key = key,
            sourceId = playlist.id.sourceId.value,
            nativeId = playlist.id.value,
            neteaseId = playlist.id.value.toLongOrNull()?.takeIf { playlist.id.sourceId.builtIn == MusicSource.Netease && it > 0L },
            title = playlist.title,
            artworkUrl = playlist.artworkUrl,
            creatorName = playlist.creatorName.orEmpty(),
            description = playlist.description,
            trackCount = playlist.trackCount ?: 0,
            playCount = playlist.playCount ?: 0L,
            savedAt = System.currentTimeMillis(),
        )
        applyPlaylistFavoriteLocked(entry, favorited)
    }

    fun setPlaylistFavorited(playlist: NeteasePlaylistSummary, favorited: Boolean): Boolean = synchronized(lock) {
        val backing = playlist.providerPlaylist
        if (backing != null) return@synchronized setPlaylistFavorited(backing, favorited)
        val key = keyFor(playlist)
        val entry = MeloXSavedPlaylist(
            key = key,
            sourceId = MusicSource.Netease.storageValue,
            nativeId = playlist.id.toString(),
            neteaseId = playlist.id.takeIf { it > 0L },
            title = playlist.name,
            artworkUrl = playlist.coverUrl,
            creatorName = playlist.creatorName,
            description = playlist.description,
            trackCount = playlist.trackCount,
            playCount = playlist.playCount,
            savedAt = System.currentTimeMillis(),
        )
        applyPlaylistFavoriteLocked(entry, favorited)
    }

    fun togglePlaylistFavorite(playlist: MusicPlaylistSummary): Boolean = synchronized(lock) {
        val desired = !isPlaylistFavorited(playlist)
        setPlaylistFavorited(playlist, desired)
        desired
    }

    fun togglePlaylistFavorite(playlist: NeteasePlaylistSummary): Boolean = synchronized(lock) {
        val desired = !isPlaylistFavorited(playlist)
        setPlaylistFavorited(playlist, desired)
        desired
    }

    fun removeFavoritePlaylist(key: String): Boolean = synchronized(lock) {
        val state = _snapshot.value
        val filtered = state.favoritePlaylists.filterNot { it.key == key }
        if (filtered.size == state.favoritePlaylists.size) return@synchronized false
        commitLocked(state.copy(favoritePlaylists = filtered))
        true
    }

    private fun applyPlaylistFavoriteLocked(entry: MeloXSavedPlaylist, favorited: Boolean): Boolean {
        val state = _snapshot.value
        val exists = state.favoritePlaylists.any { it.key == entry.key }
        val next = when {
            favorited && !exists -> listOf(entry) + state.favoritePlaylists
            favorited && exists -> state.favoritePlaylists.map { if (it.key == entry.key) entry.copy(savedAt = it.savedAt) else it }
            !favorited && exists -> state.favoritePlaylists.filterNot { it.key == entry.key }
            else -> return false
        }
        commitLocked(state.copy(favoritePlaylists = next))
        return true
    }

    fun exportJson(): String = synchronized(lock) {
        encodeSnapshot(_snapshot.value).toString(2)
    }

    fun importJson(rawJson: String, merge: Boolean = true): MeloXCollectionsSnapshot = synchronized(lock) {
        val imported = decodeSnapshot(JSONObject(rawJson))
        val next = if (!merge) imported else {
            val current = _snapshot.value
            val mergedFolders = buildList {
                val byId = linkedMapOf<String, MeloXCollectionFolder>()
                current.folders.forEach { byId[it.id] = it }
                imported.folders.forEach { incoming ->
                    val existing = byId[incoming.id]
                    if (existing == null) byId[incoming.id] = incoming
                    else {
                        val combinedTracks = (existing.tracks + incoming.tracks).distinctBy { it.id }
                        byId[incoming.id] = existing.copy(
                            tracks = combinedTracks,
                            updatedAt = maxOf(existing.updatedAt, incoming.updatedAt),
                        )
                    }
                }
                addAll(byId.values)
            }
            val mergedTracks = (current.favoriteTracks + imported.favoriteTracks).distinctBy { it.id }
            val mergedPlaylists = (current.favoritePlaylists + imported.favoritePlaylists).distinctBy { it.key }
            MeloXCollectionsSnapshot(mergedFolders, mergedTracks, mergedPlaylists)
        }
        commitLocked(next)
        next
    }

    private fun commitLocked(next: MeloXCollectionsSnapshot) {
        val json = encodeSnapshot(next)
        prefs.putString(KEY_STATE, json.toString())
        _snapshot.value = next
        _revision.value += 1L
    }

    private fun loadInternal(): MeloXCollectionsSnapshot {
        val raw = prefs.getString(KEY_STATE, null)?.takeIf(String::isNotBlank) ?: return MeloXCollectionsSnapshot()
        return runCatching { decodeSnapshot(JSONObject(raw)) }.getOrElse {
            // Preserve unreadable raw data in a backup key before returning an empty snapshot
            // so a subsequent write never silently destroys user collections.
            if (prefs.getString(KEY_CORRUPT_BACKUP, null).isNullOrBlank()) {
                runCatching { prefs.putString(KEY_CORRUPT_BACKUP, raw) }
            }
            MeloXCollectionsSnapshot()
        }
    }

    companion object {
        private const val KEY_STATE = "collections_v1"
        internal const val KEY_CORRUPT_BACKUP = "collections_v1_corrupt_backup"
        private val ArtistSplitRegex = Regex("\\s*(?:/|、|,)\\s*")

        /** Zero-allocation O(1) resource identity lookup for list rows during scroll. */
        fun trackIdForSearchSong(song: SearchSong): MusicResourceId =
            song.providerTrack?.id ?: MusicResourceId(MusicSource.Netease, song.id.toString())

        fun trackFromSearchSong(song: SearchSong): MusicTrack {
            song.providerTrack?.let { provider ->
                return provider.copy(
                    artworkUrl = provider.artworkUrl?.takeIf(String::isNotBlank) ?: song.artworkUrl,
                    durationMs = provider.durationMs?.takeIf { it > 0L } ?: song.durationMs.takeIf { it > 0L },
                )
            }
            val artistNames = song.artists
                .split(ArtistSplitRegex)
                .map(String::trim)
                .filter(String::isNotBlank)
                .ifEmpty { listOf("未知歌手") }
            return MusicTrack(
                id = MusicResourceId(MusicSource.Netease, song.id.toString()),
                title = song.name,
                artists = artistNames.mapIndexed { index, artist ->
                    MusicArtistRef(
                        id = if (index == 0) song.artistId?.let { MusicResourceId(MusicSource.Netease, it.toString()) } else null,
                        name = artist,
                    )
                },
                album = song.album.takeIf(String::isNotBlank)?.let {
                    MusicAlbumRef(
                        id = song.albumId?.let { id -> MusicResourceId(MusicSource.Netease, id.toString()) },
                        name = it,
                        artworkUrl = song.artworkUrl,
                    )
                },
                artworkUrl = song.artworkUrl,
                durationMs = song.durationMs.takeIf { it > 0L },
                availability = TrackAvailability.Playable,
                providerMetadata = if (song.id > 0L) ProviderTrackMetadata.Netease(song.id) else ProviderTrackMetadata.Empty,
                bestQuality = song.bestQuality,
                bestBitrate = song.bestBitrate,
            )
        }

        private fun encodeSnapshot(snapshot: MeloXCollectionsSnapshot): JSONObject = JSONObject().apply {
            put("folders", JSONArray().apply {
                snapshot.folders.forEach { folder ->
                    put(JSONObject().apply {
                        put("id", folder.id)
                        put("name", folder.name)
                        put("description", folder.description)
                        put("createdAt", folder.createdAt)
                        put("updatedAt", folder.updatedAt)
                        put("tracks", JSONArray().apply { folder.tracks.forEach { put(MeloXTrackJson.encode(it)) } })
                    })
                }
            })
            put("favoriteTracks", JSONArray().apply {
                snapshot.favoriteTracks.forEach { put(MeloXTrackJson.encode(it)) }
            })
            put("favoritePlaylists", JSONArray().apply {
                snapshot.favoritePlaylists.forEach { pl ->
                    put(JSONObject().apply {
                        put("key", pl.key)
                        put("sourceId", pl.sourceId)
                        put("nativeId", pl.nativeId)
                        pl.neteaseId?.let { put("neteaseId", it) }
                        put("title", pl.title)
                        put("artworkUrl", pl.artworkUrl)
                        put("creatorName", pl.creatorName)
                        put("description", pl.description)
                        put("trackCount", pl.trackCount)
                        put("playCount", pl.playCount)
                        put("savedAt", pl.savedAt)
                    })
                }
            })
        }

        private fun decodeSnapshot(json: JSONObject): MeloXCollectionsSnapshot {
            val foldersArray = json.optJSONArray("folders") ?: JSONArray()
            val folders = buildList {
                for (i in 0 until foldersArray.length()) {
                    val obj = foldersArray.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf(String::isNotBlank) ?: continue
                    val name = obj.optString("name").takeIf(String::isNotBlank) ?: continue
                    val tracksArray = obj.optJSONArray("tracks") ?: JSONArray()
                    val tracks = buildList {
                        for (t in 0 until tracksArray.length()) {
                            tracksArray.optJSONObject(t)?.let(MeloXTrackJson::decode)?.let(::add)
                        }
                    }
                    add(
                        MeloXCollectionFolder(
                            id = id,
                            name = name,
                            description = obj.optString("description"),
                            createdAt = obj.optLong("createdAt", 0L),
                            updatedAt = obj.optLong("updatedAt", 0L),
                            tracks = tracks,
                        ),
                    )
                }
            }
            val favTracksArray = json.optJSONArray("favoriteTracks") ?: JSONArray()
            val favoriteTracks = buildList {
                for (i in 0 until favTracksArray.length()) {
                    favTracksArray.optJSONObject(i)?.let(MeloXTrackJson::decode)?.let(::add)
                }
            }
            val favPlaylistsArray = json.optJSONArray("favoritePlaylists") ?: JSONArray()
            val favoritePlaylists = buildList {
                for (i in 0 until favPlaylistsArray.length()) {
                    val obj = favPlaylistsArray.optJSONObject(i) ?: continue
                    val key = obj.optString("key").takeIf(String::isNotBlank) ?: continue
                    val sourceId = obj.optString("sourceId").takeIf(String::isNotBlank) ?: continue
                    val nativeId = obj.optString("nativeId").takeIf(String::isNotBlank) ?: continue
                    val title = obj.optString("title").takeIf(String::isNotBlank) ?: continue
                    add(
                        MeloXSavedPlaylist(
                            key = key,
                            sourceId = sourceId,
                            nativeId = nativeId,
                            neteaseId = obj.optLong("neteaseId", 0L).takeIf { it > 0L },
                            title = title,
                            artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() && it != "null" },
                            creatorName = obj.optString("creatorName"),
                            description = obj.optString("description").takeIf { it.isNotBlank() && it != "null" },
                            trackCount = obj.optInt("trackCount", 0),
                            playCount = obj.optLong("playCount", 0L),
                            savedAt = obj.optLong("savedAt", 0L),
                        ),
                    )
                }
            }
            return MeloXCollectionsSnapshot(
                folders = folders,
                favoriteTracks = favoriteTracks,
                favoritePlaylists = favoritePlaylists,
            )
        }
    }
}

object MeloXCollectionsStore : AppCollectionsStore(getPreferences("melox_app_collections"))
