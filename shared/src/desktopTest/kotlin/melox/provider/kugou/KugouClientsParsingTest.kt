package melox.provider.kugou

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import melox.music.model.MusicSource
import org.json.JSONObject

class KugouClientsParsingTest {
    @Test
    fun playlistTrackParsingNeverClobbersFirstTrackWithRootContainerMetadata() {
        val client = KugouPlaylistClient({ error("session unused in parser test") }, source = MusicSource.KugouLite)
        val rootResponse = JSONObject(
            """
            {
              "status": 1,
              "data": {
                "name": "歌单容器名称不应被误当成歌名",
                "songs": [
                  {
                    "hash": "HASH001",
                    "name": "真实歌手A - 真实歌曲一",
                    "timelen": 0,
                    "duration": 215,
                    "album_name": "专辑一",
                    "trans_param": {
                      "union_cover": "http://imge.kugou.com/stdmusic/{size}/song1.jpg"
                    }
                  },
                  {
                    "hash": "HASH002",
                    "name": "真实歌手B - 真实歌曲二",
                    "timelen": 198000,
                    "trans_param": {
                      "union_cover": "http://imge.kugou.com/stdmusic/{size}/song2.jpg"
                    }
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        // Root and data container objects must return null from parseTrack!
        assertNull(client.parseTrack(rootResponse))
        assertNull(client.parseTrack(rootResponse.getJSONObject("data")))

        val songs = rootResponse.getJSONObject("data").getJSONArray("songs")
        val first = client.parseTrack(songs.getJSONObject(0))!!
        assertEquals("HASH001", first.id.value)
        assertEquals("真实歌曲一", first.title)
        assertEquals("真实歌手A", first.artistText)
        assertEquals("https://imge.kugou.com/stdmusic/400/song1.jpg", first.artworkUrl)
        assertEquals(215_000L, first.durationMs, "timelen=0 must fall back to positive duration=215s")

        val second = client.parseTrack(songs.getJSONObject(1))!!
        assertEquals("HASH002", second.id.value)
        assertEquals(198_000L, second.durationMs)
    }

    @Test
    fun artworkUrlRejectsLiteralNullAndNormalizesProtocol() {
        val obj = JSONObject(
            """
            {
              "union_cover": "null",
              "album_img": "   ",
              "cover": "//img.kugou.com/stdmusic/{size}/real.jpg"
            }
            """.trimIndent(),
        )
        assertEquals("https://img.kugou.com/stdmusic/400/real.jpg", kugouArtworkUrl(obj))
        assertNull(normalizeKugouArtworkUrl("null"))
        assertNull(normalizeKugouArtworkUrl("NULL"))
        assertNull(normalizeKugouDurationMs(0L))
        assertNull(normalizeKugouDurationMs(-5L))
    }
}
