package melox.ui.screens

import melox.network.DesktopTrafficCategory
import melox.network.openCountedArtwork
import melox.network.trafficCategory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import melox.platform.logDebug
import melox.ui.artwork.rememberMeloXArtworkBitmap
import melox.ui.foundation.MeloXSymbol
import melox.ui.foundation.MeloXSymbolIcon
import okhttp3.Request

internal fun normalizeArtworkRequestUrl(url: String?): String? {
    val raw = url?.trim()?.takeIf(String::isNotBlank) ?: return null
    val replaced = raw.replace("{size}", "400", ignoreCase = true)
    return if (replaced.startsWith("//")) "https:$replaced" else replaced
}

/**
 * Desktop artwork loader. Android uses coil3 AsyncImage; the desktop port
 * fetches the URL on IO and caches decoded ImageBitmaps in memory.
 */
@Composable
fun MeloXArtworkImage(
    url: String?,
    fallbackColor: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    browseThumbnail: Boolean = false,
) = MeloXArtworkImageInternal(url, fallbackColor, modifier, contentDescription, browseThumbnail, null)

@Composable
internal fun MeloXPlaybackArtworkImage(
    nativeCoverId: Long?, url: String?, fallbackColor: Color, modifier: Modifier = Modifier,
    contentDescription: String? = null,
) = MeloXArtworkImageInternal(url, fallbackColor, modifier, contentDescription, false, nativeCoverId)

internal fun melox.music.model.MusicTrack.nativeCoverId(): Long? =
    id.value.toLongOrNull()?.takeIf {
        it > 0 && it.toString() == id.value && id.sourceId.builtIn == melox.music.model.MusicSource.Netease
    }

internal fun melox.model.SearchSong.nativeCoverId(): Long? =
    providerTrack?.nativeCoverId() ?: id.takeIf { providerTrack == null && it > 0 }

@Composable
private fun MeloXArtworkImageInternal(
    url: String?, fallbackColor: Color, modifier: Modifier, contentDescription: String?,
    browseThumbnail: Boolean, nativeCoverId: Long?,
    decodedContent: (@Composable (ImageBitmap?, Modifier) -> Unit)? = null,
) {
    val normalizedUrl = remember(url) { normalizeArtworkRequestUrl(url) }
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val viewport = remember(measured) {
        if (measured.width <= 0 || measured.height <= 0) IntSize.Zero else IntSize(
            melox.ui.artwork.artworkSizeBucket(measured.width),
            melox.ui.artwork.artworkSizeBucket(measured.height),
        )
    }
    val sizedModifier = modifier.onSizeChanged { if (measured != it) measured = it }
    val revision by melox.provider.jellyfin.JellyfinSessionStore.revision.collectAsState()
    val session = remember(revision) { melox.provider.jellyfin.JellyfinSessionStore.read() }
    val pluginRevision = melox.ui.artwork.pluginArtworkRevision()
    val plugin = normalizedUrl?.let(melox.plugin.PluginArtworkAccess::isPluginArtwork) == true
    val variant = remember(browseThumbnail, normalizedUrl, viewport, session) {
        val original = normalizedUrl
        if (browseThumbnail && !original.isNullOrBlank() && viewport.width > 0 && viewport.height > 0 &&
            melox.provider.jellyfin.JellyfinArtworkAccess.requestHeaders(original, session).isEmpty())
            melox.network.browseThumbnailUrl(original, maxOf(viewport.width, viewport.height))
        else null
    }
    val cacheKey = remember(normalizedUrl, session, variant, viewport, pluginRevision) { normalizedUrl?.takeIf { it.isNotBlank() && viewport != IntSize.Zero }?.let {
        melox.provider.jellyfin.JellyfinArtworkAccess.cacheKey(it, session) + "#crop=${viewport.width}x${viewport.height}" + (variant?.let { "#thumb=$it" } ?: "") +
            (if (plugin) "#plugin=$pluginRevision" else "")
    } }
    val requestedViewport = viewport
    val downloads = nativeCoverId?.let { melox.download.MeloXDownloadStore.instance() }
    // Reading the index snapshot triggers a repaint after hydration/removal; the backing record
    // lookup itself is O(1), even when the queue has many items.
    val record = downloads?.let { store ->
        if (store.downloads.isNotEmpty()) store.recordFor(requireNotNull(nativeCoverId)) else null
    }?.takeIf { it.artworkFileName != null }
    val offlineKey = record?.takeIf { viewport != IntSize.Zero }?.let {
        "managed-cover:$nativeCoverId:${it.downloadedAt}:${it.byteCount}:${viewport.width}x${viewport.height}"
    }
    // During cold hydration don't start a network artwork request before knowing whether native media exists.
    val combinedKey = if (downloads?.localIndexState?.loading == true) null
        else offlineKey?.let { "$it|${cacheKey.orEmpty()}" } ?: cacheKey
    val retainIdentity = remember(normalizedUrl, nativeCoverId, pluginRevision) {
        "artwork:${nativeCoverId ?: ""}|${normalizedUrl.orEmpty()}|${if (plugin) pluginRevision else 0L}"
    }
    val bitmap = rememberMeloXArtworkBitmap(
        key = combinedKey,
        cacheAllowed = !plugin && offlineKey == null,
        retainIdentity = retainIdentity,
    ) {
        try {
            if (offlineKey != null) {
                val managed = downloads?.readPlaybackArtwork(requireNotNull(nativeCoverId))
                if (managed != null) {
                    val cover = runCatching {
                        melox.ui.artwork.decodeMeloXArtwork(managed, requestedViewport.width, requestedViewport.height)
                    }.getOrNull()
                    if (cover != null) return@rememberMeloXArtworkBitmap cover
                }
            }
            if (normalizedUrl.isNullOrBlank()) return@rememberMeloXArtworkBitmap null
            if (plugin) {
                val access = checkNotNull(melox.plugin.PluginArtworkAccess.capture(normalizedUrl))
                val bytes = checkNotNull(melox.ui.artwork.pluginArtworkBytes(normalizedUrl))
                melox.ui.artwork.decodeMeloXArtwork(bytes, requestedViewport.width, requestedViewport.height).also { image ->
                    try { access.checkCurrent() } catch (failure: Throwable) {
                        image.asSkiaBitmap().close(); throw failure
                    }
                }
            } else {
                melox.network.readBrowseArtwork(normalizedUrl, variant) { candidate ->
                    val bytes = readDesktopArtworkBytes(candidate, session)
                    melox.ui.artwork.decodeMeloXArtwork(bytes, requestedViewport.width, requestedViewport.height)
                }
            }
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            logDebug("MeloXArtwork", "artwork load failed: ${failed::class.simpleName}")
            null
        }
    }

    if (decodedContent != null) {
        decodedContent(bitmap, sizedModifier)
    } else if (bitmap != null) {
        Image(
            painter = BitmapPainter(bitmap),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = sizedModifier,
        )
    } else {
        // Loading/failed placeholder: Apple Music subtle tinted surface with musical note glyph.
        Box(
            modifier = sizedModifier.background(
                Brush.linearGradient(
                    listOf(
                        fallbackColor.copy(alpha = 0.42f),
                        fallbackColor.copy(alpha = 0.22f),
                    )
                )
            ),
            contentAlignment = Alignment.Center,
        ) {
            val density = androidx.compose.ui.platform.LocalDensity.current.density.coerceAtLeast(1f)
            val iconDp = minOf(measured.width, measured.height) / density
            if (iconDp >= 40f) {
                val symbolSize = (iconDp * 0.28f).toInt().coerceIn(14, 48)
                MeloXSymbolIcon(MeloXSymbol.MusicNote, size = symbolSize, color = Color.White.copy(alpha = 0.22f))
            }
        }
    }
}

private fun readDesktopArtworkBytes(candidate: String, session: melox.provider.jellyfin.JellyfinSession): ByteArray {
    if (candidate.startsWith("http://", ignoreCase = true) || candidate.startsWith("https://", ignoreCase = true)) {
        val client = melox.provider.jellyfin.JellyfinArtworkAccess.clientFor(candidate, melox.network.MeloXHttpClient.shared, session)
        val request = Request.Builder()
            .url(candidate)
            .trafficCategory(DesktopTrafficCategory.Artwork)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36")
            .apply {
                melox.provider.jellyfin.JellyfinArtworkAccess.requestHeaders(candidate, session).forEach(::header)
            }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("Artwork HTTP ${response.code}")
            val body = response.body
            val declared = body.contentLength()
            if (declared > MAX_ARTWORK_BYTES) throw java.io.IOException("Artwork exceeds size budget ($declared bytes)")
            return readBoundedBytes(body.byteStream(), MAX_ARTWORK_BYTES)
        }
    }
    val connection = melox.provider.jellyfin.JellyfinArtworkAccess.openConnection(candidate, session).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
    }
    return connection.openCountedArtwork().use { readBoundedBytes(it, MAX_ARTWORK_BYTES) }
}

private const val MAX_ARTWORK_BYTES = 16 * 1024 * 1024

private fun readBoundedBytes(stream: java.io.InputStream, limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val read = stream.read(buf)
        if (read < 0) break
        total += read
        if (total > limit) throw java.io.IOException("Artwork exceeds size budget ($limit bytes)")
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

/** Browse-surface image with Android-compatible CDN thumbnail requests; player artwork stays original. */
@Composable
fun MeloXBrowseArtworkImage(
    url: String?,
    fallbackColor: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) = MeloXArtworkImage(url, fallbackColor, modifier, contentDescription, browseThumbnail = true)

/** Uses the existing single browse decode/lease; the caller must not retain its borrowed pixels. */
@Composable
internal fun MeloXSonifyDecodedArtwork(
    url: String?, fallback: Color, modifier: Modifier,
    content: @Composable (ImageBitmap?, Modifier) -> Unit,
) = MeloXArtworkImageInternal(url, fallback, modifier, null, true, null, content)
