package melox.library

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import melox.music.model.MusicAlbumRef
import melox.music.model.MusicArtistRef
import melox.music.model.MusicPlaylistSummary
import melox.music.model.MusicResourceId
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.music.model.SourceId
import melox.platform.getPreferences

class MeloXCollectionsStoreTest {
    private fun track(source: MusicSource, id: String, title: String, art: String? = "https://cdn.example/$id.jpg") = MusicTrack(
        id = MusicResourceId(source, id),
        title = title,
        artists = listOf(MusicArtistRef(name = "Artist $id")),
        album = MusicAlbumRef(name = "Album $id", artworkUrl = art),
        artworkUrl = art,
        durationMs = 210_000L,
    )

    @Test
    fun createRenameAddRemoveAndDeleteFoldersPersistAcrossReload() {
        val prefName = "test_melox_collections_${UUID.randomUUID()}"
        val prefs = getPreferences(prefName)
        try {
            val store = AppCollectionsStore(prefs)
            val t1 = track(MusicSource.KugouLite, "hash_1", "包容")
            val t2 = track(MusicSource.Netease, "2026", "晴天")

            val created = store.createFolder("通勤必听", "上下班听的歌", initialTrack = t1)
            assertEquals("通勤必听", created.name)
            assertEquals(1, created.tracks.size)
            assertEquals(t1.id, created.tracks.first().id)

            assertTrue(store.addTrackToFolder(created.id, t2))
            assertFalse(store.addTrackToFolder(created.id, t2), "duplicate tracks should not be re-added")
            assertEquals(setOf(created.id), store.foldersContaining(t2))

            assertTrue(store.renameFolder(created.id, "深夜精选", "更新后的描述"))

            // Reload from a brand new store instance backed by the same preferences.
            val reloaded = AppCollectionsStore(prefs)
            val persisted = reloaded.current().folders.single()
            assertEquals("深夜精选", persisted.name)
            assertEquals("更新后的描述", persisted.description)
            assertEquals(listOf(t2.id, t1.id), persisted.tracks.map { it.id })
            assertEquals(2, persisted.collageUrls.size)

            assertTrue(reloaded.removeTrackFromFolder(created.id, t1.id))
            assertEquals(listOf(t2.id), reloaded.current().folders.single().tracks.map { it.id })

            assertTrue(reloaded.deleteFolder(created.id))
            assertTrue(AppCollectionsStore(prefs).current().folders.isEmpty())
        } finally {
            prefs.clear()
        }
    }

    @Test
    fun singleTrackAndRecommendedPlaylistFavoritesPersistAcrossSources() {
        val prefName = "test_melox_favorites_${UUID.randomUUID()}"
        val prefs = getPreferences(prefName)
        try {
            val store = AppCollectionsStore(prefs)
            val kugouTrack = track(MusicSource.KugouLite, "baorong_hash", "包容")
            val neteaseTrack = track(MusicSource.Netease, "9988", "夜曲")

            assertTrue(store.toggleTrackFavorite(kugouTrack))
            assertTrue(store.toggleTrackFavorite(neteaseTrack))
            assertTrue(store.isTrackFavorited(kugouTrack))
            assertTrue(store.isTrackFavorited(neteaseTrack))

            val kugouPlaylist = MusicPlaylistSummary(
                id = MusicResourceId(SourceId.fromBuiltIn(MusicSource.KugouLite), "kg_rec_01"),
                title = "酷狗首页推荐华语精选",
                artworkUrl = "https://img.example/rec1.jpg",
                creatorName = "酷狗编辑部",
                trackCount = 50,
                playCount = 123_456L,
            )
            val neteasePlaylist = NeteasePlaylistSummary(
                id = 88001L,
                name = "网易云首页私人雷达",
                coverUrl = "https://img.example/radar.jpg",
                trackCount = 30,
                creatorName = "云音乐官方",
                playCount = 999_000L,
            )

            assertTrue(store.togglePlaylistFavorite(kugouPlaylist))
            assertTrue(store.togglePlaylistFavorite(neteasePlaylist))
            assertTrue(store.isPlaylistFavorited(kugouPlaylist))
            assertTrue(store.isPlaylistFavorited(neteasePlaylist))

            val reloaded = AppCollectionsStore(prefs)
            assertEquals(2, reloaded.current().favoriteTracks.size)
            assertEquals(2, reloaded.current().favoritePlaylists.size)
            assertEquals(setOf(kugouTrack.id, neteaseTrack.id), reloaded.current().favoriteTrackIds)
            assertEquals(setOf(reloaded.keyFor(kugouPlaylist), reloaded.keyFor(neteasePlaylist)), reloaded.current().favoritePlaylistKeys)
            assertTrue(reloaded.isTrackFavorited(kugouTrack))
            assertTrue(reloaded.isPlaylistFavorited(kugouPlaylist))
            assertTrue(reloaded.isPlaylistFavorited(neteasePlaylist))

            val bridgedKugou = melox.music.provider.MeloXLegacyUiBridge.track(kugouTrack)
            assertEquals(kugouTrack.id, AppCollectionsStore.trackIdForSearchSong(bridgedKugou))
            assertTrue(reloaded.isSongFavorited(bridgedKugou))

            val restoredKugou = reloaded.current().favoritePlaylists.first { it.nativeId == "kg_rec_01" }.toNeteasePlaylistSummary()
            assertEquals("酷狗首页推荐华语精选", restoredKugou.name)
            assertEquals(MusicSource.KugouLite, restoredKugou.providerPlaylist?.id?.source)

            assertFalse(reloaded.togglePlaylistFavorite(kugouPlaylist))
            assertFalse(reloaded.isPlaylistFavorited(kugouPlaylist))
            assertFalse(reloaded.toggleTrackFavorite(kugouTrack))
            assertFalse(reloaded.isTrackFavorited(kugouTrack))
        } finally {
            prefs.clear()
        }
    }

    @Test
    fun emptyFolderNameIsRejected() {
        val prefName = "test_melox_empty_${UUID.randomUUID()}"
        val prefs = getPreferences(prefName)
        try {
            val store = AppCollectionsStore(prefs)
            assertFailsWith<IllegalArgumentException> { store.createFolder("   ") }
        } finally {
            prefs.clear()
        }
    }

    @Test
    fun sidebarWidthPreferenceClampsAndReloadsCritically() {
        val store = getPreferences("melox_app_settings")
        val previous = store.getString("desktop_sidebar_width_dp", null)
        try {
            melox.settings.MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", 286f)
            assertEquals(286f, melox.settings.MeloXSettingsRuntime.desktopSidebarWidthDp, 0.01f)

            melox.settings.MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", 900f)
            assertEquals(340f, melox.settings.MeloXSettingsRuntime.desktopSidebarWidthDp, 0.01f)

            melox.settings.MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", 50f)
            assertEquals(176f, melox.settings.MeloXSettingsRuntime.desktopSidebarWidthDp, 0.01f)

            melox.settings.MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", 268f)
            melox.settings.MeloXSettingsRuntime.initializeCritical()
            assertEquals(268f, melox.settings.MeloXSettingsRuntime.desktopSidebarWidthDp, 0.01f)
        } finally {
            store.putValues(mapOf("desktop_sidebar_width_dp" to previous))
            melox.settings.MeloXSettingsRuntime.initializeCritical()
        }
    }

    @Test
    fun corruptPayloadIsBackedUpBeforeRecoveryAndBackupManagerRoundTripsCleanly() {
        val prefName = "test_melox_corrupt_${UUID.randomUUID()}"
        val prefs = getPreferences(prefName)
        try {
            val corrupted = "{not-valid-json"
            prefs.putString("collections_v1", corrupted)
            val store = AppCollectionsStore(prefs)
            assertTrue(store.current().folders.isEmpty())
            assertEquals(corrupted, prefs.getString(AppCollectionsStore.KEY_CORRUPT_BACKUP, null))

            val t = track(MusicSource.KugouLite, "bk_1", "备份测试曲目")
            val folder = store.createFolder("我的收藏夹", "导出测试", initialTrack = t)
            store.toggleTrackFavorite(t)

            val exported = MeloXBackupManager.exportJson(store)
            assertFalse(exported.contains("MUSIC_U"), "Backup JSON must never include NetEase cookies")

            val targetPrefs = getPreferences("test_melox_import_${UUID.randomUUID()}")
            try {
                val targetStore = AppCollectionsStore(targetPrefs)
                val summary = MeloXBackupManager.importJson(exported, mergeCollections = true, store = targetStore)
                assertEquals(1, summary.foldersCount)
                assertEquals(1, summary.favoriteTracksCount)
                assertEquals(folder.name, targetStore.current().folders.single().name)
                assertTrue(targetStore.isTrackFavorited(t))
            } finally {
                targetPrefs.clear()
            }
        } finally {
            prefs.clear()
        }
    }
}
