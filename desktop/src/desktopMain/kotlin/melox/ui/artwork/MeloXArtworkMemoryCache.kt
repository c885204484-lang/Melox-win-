package melox.ui.artwork

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import melox.cache.MeloXResourceLruCache

/** One decoded-image budget shared by list/detail artwork and the player backdrop.
 * Budget RGBA at eight bytes/pixel to also accommodate high-precision bitmaps.
 * Each visible UI owns a lease; native pixels close immediately after the last
 * cache/UI owner releases them, without forcing Java garbage collection.
 */
internal object MeloXArtworkMemoryCache {
    // Allow up to 6 concurrent network artwork fetches so 2 slow CDN requests
    // never stall the entire home shelf, while keeping cache budget strictly bounded.
    val decodePermits = Semaphore(6)
    private val cache = MeloXResourceLruCache<String, ImageBitmap>(128, 64L * 1024 * 1024,
        { it.width.toLong() * it.height.toLong() * 8L }, { it.asSkiaBitmap().close() })

    fun acquire(key: String) = cache.acquire(key)
    fun publishAndAcquire(key: String, image: ImageBitmap) = cache.publishAndAcquire(key, image)
    fun clear() = cache.clear()
    fun stats() = cache.stats()
}

/** Owns the bitmap through the effect lifetime, including cancellation after IO.
 * Publication/lease release occurs on the UI dispatcher, outside drawing.
 * Retries transient startup failures and optionally retains the previous resolution
 * bitmap across viewport bucket changes without leaking or reading closed leases.
 */
@Composable
internal fun rememberMeloXArtworkBitmap(
    key: String?,
    cacheAllowed: Boolean = true,
    retainIdentity: String? = null,
    decode: () -> ImageBitmap?,
): ImageBitmap? {
    val ownerKey = retainIdentity ?: key
    var bitmap by remember(ownerKey) { mutableStateOf<ImageBitmap?>(null) }
    val activeLease = remember(ownerKey) { arrayOfNulls<MeloXResourceLruCache.Lease<ImageBitmap>>(1) }
    val activeUnpublished = remember(ownerKey) { arrayOfNulls<ImageBitmap>(1) }
    val latestDecode by rememberUpdatedState(decode)
    DisposableEffect(ownerKey) {
        onDispose {
            bitmap = null
            activeLease[0]?.close()
            activeLease[0] = null
            activeUnpublished[0]?.asSkiaBitmap()?.close()
            activeUnpublished[0] = null
        }
    }
    LaunchedEffect(ownerKey, key, cacheAllowed) {
        if (key.isNullOrBlank()) {
            bitmap = null
            activeLease[0]?.close()
            activeLease[0] = null
            activeUnpublished[0]?.asSkiaBitmap()?.close()
            activeUnpublished[0] = null
            return@LaunchedEffect
        }
        val retryDelaysMs = longArrayOf(0L, 600L, 1_800L)
        for (attempt in retryDelaysMs.indices) {
            if (retryDelaysMs[attempt] > 0L) kotlinx.coroutines.delay(retryDelaysMs[attempt])
            var unpublished: ImageBitmap? = null
            var lease: MeloXResourceLruCache.Lease<ImageBitmap>? = null
            try {
                if (!cacheAllowed) {
                    MeloXArtworkMemoryCache.decodePermits.withPermit {
                        withContext(Dispatchers.IO) { unpublished = latestDecode() }
                    }
                    val decoded = unpublished ?: continue
                    val oldLease = activeLease[0]
                    val oldUnpublished = activeUnpublished[0]
                    activeLease[0] = null
                    activeUnpublished[0] = decoded
                    bitmap = decoded
                    unpublished = null
                    oldLease?.close()
                    oldUnpublished?.asSkiaBitmap()?.close()
                    return@LaunchedEffect
                }
                lease = MeloXArtworkMemoryCache.acquire(key)
                if (lease == null) {
                    MeloXArtworkMemoryCache.decodePermits.withPermit {
                        // Another visible owner may have loaded this image while we waited.
                        lease = MeloXArtworkMemoryCache.acquire(key)
                        if (lease == null) {
                            withContext(Dispatchers.IO) { unpublished = latestDecode() }
                            val decoded = unpublished ?: continue
                            lease = MeloXArtworkMemoryCache.publishAndAcquire(key, decoded)
                            unpublished = null
                        }
                    }
                }
                val acquired = lease ?: continue
                val oldLease = activeLease[0]
                val oldUnpublished = activeUnpublished[0]
                activeLease[0] = acquired
                activeUnpublished[0] = null
                bitmap = acquired.value
                lease = null
                oldLease?.close()
                oldUnpublished?.asSkiaBitmap()?.close()
                return@LaunchedEffect
            } finally {
                lease?.close()
                // withContext propagates cancellation before returning its result.
                // A completed decode must not leak when the page/URL changed during IO.
                unpublished?.asSkiaBitmap()?.close()
            }
        }
    }
    return bitmap
}
