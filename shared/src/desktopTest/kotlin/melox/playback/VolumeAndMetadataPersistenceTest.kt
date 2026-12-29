package melox.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import melox.music.model.MusicArtistRef
import melox.music.model.MusicResourceId
import melox.music.model.MusicSource
import melox.music.model.MusicTrack
import melox.music.model.ProviderTrackMetadata
import melox.player.AudioPlayer
import melox.provider.kugou.enrichKugouTrackMetadata
import melox.provider.kugou.kugouArtworkUrl
import melox.provider.kugou.normalizeKugouDurationMs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject

class VolumeAndMetadataPersistenceTest {
    @Test
    fun volumePreferencePersistsAndRestoresWithoutResettingToMax() {
        val previousPref = MeloXPlaybackModePreferences.volume()
        val previousAudio = AudioPlayer.volumeLevel.value
        try {
            MeloXPlaybackModePreferences.setVolume(0.28f)
            assertEquals(0.28f, MeloXPlaybackModePreferences.volume(), 0.001f)

            // Simulate cold launch where AudioPlayer started at 1.0f before initialize().
            AudioPlayer.setVolume(1f)
            MeloXPlaybackModePreferences.initialize()
            assertEquals(0.28f, AudioPlayer.volumeLevel.value, 0.001f)

            // Creating a fresh desktop player must keep saved volume instead of slamming to 1.0f.
            val player = MeloXDesktopPlayer()
            try {
                assertEquals(0.28f, AudioPlayer.volumeLevel.value, 0.001f)

                // Transient updates shouldn't overwrite preference until persisted commit.
                player.setVolume(0.62f, persist = false)
                assertEquals(0.62f, AudioPlayer.volumeLevel.value, 0.001f)
                assertEquals(0.28f, MeloXPlaybackModePreferences.volume(), 0.001f)

                player.setVolume(0.45f, persist = true)
                assertEquals(0.45f, AudioPlayer.volumeLevel.value, 0.001f)
                assertEquals(0.45f, MeloXPlaybackModePreferences.volume(), 0.001f)
            } finally {
                player.release()
            }
        } finally {
            MeloXPlaybackModePreferences.setVolume(previousPref)
            AudioPlayer.setVolume(previousAudio)
        }
    }

    @Test
    fun kugouUnionCoverAndDurationHydrationPopulateMissingCoverAndLength() {
        val playlistItem = JSONObject(
            """
            {
              "hash": "ABC123HASH",
              "timelen": 248000,
              "trans_param": {
                "union_cover": "http://imge.kugou.com/stdmusic/{size}/20260101/cover.jpg"
              }
            }
            """.trimIndent(),
        )
        assertEquals(
            "https://imge.kugou.com/stdmusic/400/20260101/cover.jpg",
            kugouArtworkUrl(playlistItem),
        )
        assertEquals(248_000L, normalizeKugouDurationMs(248L))
        assertEquals(248_000L, normalizeKugouDurationMs(248_000L))

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val payload = """
                    {
                      "hash": "ABC123HASH",
                      "album_img": "http://imge.kugou.com/stdmusic/{size}/baorong.jpg",
                      "timeLength": 265,
                      "album_name": "包容"
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val bareTrack = MusicTrack(
            id = MusicResourceId(MusicSource.KugouLite, "ABC123HASH"),
            title = "包容",
            artists = listOf(MusicArtistRef(name = "郑源")),
            artworkUrl = null,
            durationMs = null,
            providerMetadata = ProviderTrackMetadata.Kugou(hash = "ABC123HASH", albumAudioId = 99L),
        )
        val enriched = enrichKugouTrackMetadata(bareTrack, httpClient = mockClient)
        assertNotNull(enriched)
        assertEquals("https://imge.kugou.com/stdmusic/400/baorong.jpg", enriched.artworkUrl)
        assertEquals(265_000L, enriched.durationMs)
        assertEquals("包容", enriched.album?.name)
    }

    @Test
    fun nonFiniteVolumeAndOpacityInputsAreSafelyRejected() {
        val prevVol = AudioPlayer.volumeLevel.value
        val prevOpacity = melox.settings.MeloXSettingsRuntime.liquidGlassOpacity
        try {
            AudioPlayer.setVolume(0.55f)
            AudioPlayer.setVolume(Float.NaN)
            assertEquals(1f, AudioPlayer.volumeLevel.value, 0.001f)
            AudioPlayer.setVolume(Float.POSITIVE_INFINITY)
            assertEquals(1f, AudioPlayer.volumeLevel.value, 0.001f)
            AudioPlayer.setVolume(-0.4f)
            assertEquals(0f, AudioPlayer.volumeLevel.value, 0.001f)

            melox.settings.MeloXSettingsPreferences.setFloat("appearance_liquid_glass_opacity", 0.72f)
            melox.settings.MeloXSettingsPreferences.setFloat("appearance_liquid_glass_opacity", Float.NaN)
            assertEquals(0.72f, melox.settings.MeloXSettingsRuntime.liquidGlassOpacity, 0.001f)
        } finally {
            AudioPlayer.setVolume(prevVol)
            melox.settings.MeloXSettingsPreferences.setFloat("appearance_liquid_glass_opacity", prevOpacity)
        }
    }
}
