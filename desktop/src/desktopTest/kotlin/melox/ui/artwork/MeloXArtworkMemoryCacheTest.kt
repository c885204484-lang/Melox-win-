package melox.ui.artwork

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface

class MeloXArtworkMemoryCacheTest {
    private fun solidBitmap(color: Int): ImageBitmap {
        val surface = Surface.makeRasterN32Premul(16, 16)
        surface.canvas.clear(color)
        val snapshot: Image = surface.makeImageSnapshot()
        surface.close()
        return snapshot.toComposeImageBitmap().also { snapshot.close() }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun switchingOwnerKeyWithSameUrlReloadsBitmapInsteadOfStayingBlank() = runBlocking {
        MeloXArtworkMemoryCache.clear()
        var ownerId by mutableStateOf("track-A")
        var key by mutableStateOf<String?>("https://cdn.example/shared-album-cover.jpg#crop=256x256")
        var observed: ImageBitmap? = null
        var decodeCalls = 0

        val scene = ImageComposeScene(200, 200, Density(1f), coroutineContext = coroutineContext) {
            observed = rememberMeloXArtworkBitmap(
                key = key,
                cacheAllowed = true,
                retainIdentity = "artwork:$ownerId|shared-album-cover",
            ) {
                decodeCalls++
                solidBitmap(0xFFCC2244.toInt())
            }
        }
        try {
            var now = 0L
            suspend fun pump(frames: Int = 8) {
                repeat(frames) {
                    now += 16_666_667L
                    scene.render(now).close()
                    delay(10)
                }
            }

            pump(10)
            assertNotNull(observed, "Track A must load the album artwork")
            assertTrue(decodeCalls >= 1)

            // Switch to Track B on the SAME album (ownerKey changes, key/URL stays identical).
            ownerId = "track-B"
            pump(10)
            assertNotNull(observed, "Track B on the same album must acquire/reload the artwork instead of going blank")

            // Transitioning key to null must release and clear the stale bitmap.
            key = null
            pump(6)
            assertNull(observed, "Null artwork key must clear the previous bitmap")
        } finally {
            scene.close()
            MeloXArtworkMemoryCache.clear()
        }
    }
}
