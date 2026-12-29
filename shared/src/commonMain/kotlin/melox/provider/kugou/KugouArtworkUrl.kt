package melox.provider.kugou

import melox.music.model.MusicAlbumRef
import melox.music.model.MusicTrack
import melox.music.model.ProviderTrackMetadata
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

internal val KugouArtistSplitRegex = Regex("\\s*(?:、|/|&|,|;|；)\\s*")

internal fun normalizeKugouArtworkUrl(value: String): String? {
    val trimmed = value.trim()
    if (trimmed.isBlank() || trimmed.equals("null", ignoreCase = true)) return null
    val normalized = trimmed.replace("{size}", "400", ignoreCase = true)
    return when {
        normalized.startsWith("//") -> "https:$normalized"
        normalized.startsWith("http://", ignoreCase = true) -> "https://${normalized.substringAfter("://")}"
        else -> normalized
    }
}

internal fun normalizeKugouDurationMs(raw: Long): Long? =
    raw.takeIf { it > 0L }?.let { if (it > 10_000L) it else it * 1_000L }

internal fun kugouTrackDurationMs(item: JSONObject, recursive: Boolean = false): Long? {
    // Millisecond fields take priority when strictly positive (ignoring 0 placeholders).
    val ms = if (recursive) kugouFirstPositiveLong(item, "timelen", "timelength")
    else kugouDirectPositiveLong(item, "timelen", "timelength")
    if (ms > 0L) return ms
    val secondOrMixed = if (recursive) {
        kugouFirstPositiveLong(item, "timeLength", "time_length", "Duration", "duration")
    } else {
        kugouDirectPositiveLong(item, "timeLength", "time_length", "Duration", "duration")
    }
    return normalizeKugouDurationMs(secondOrMixed)
}

internal fun kugouDirectPositiveLong(value: JSONObject, vararg keys: String): Long {
    for (key in keys) {
        if (value.isNull(key)) continue
        val parsed = when (val raw = value.opt(key)) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull()
            else -> null
        }
        if (parsed != null && parsed > 0L) return parsed
    }
    return -1L
}

private val KugouArtworkKeys = arrayOf(
    "union_cover", "unionCover", "album_sizable_cover", "sizable_cover",
    "Image", "image", "img", "imgurl", "img_url", "album_img", "AlbumImage",
    "cover", "cover_url", "sizable_pic", "pic", "pic_url", "banner7url",
    "author_sizable_cover", "sizable_avatar", "avatar",
)

internal fun kugouArtworkUrl(item: JSONObject): String? {
    fun fromObject(value: JSONObject): String? = KugouArtworkKeys
        .asSequence()
        .filterNot(value::isNull)
        .map(value::optString)
        .mapNotNull(::normalizeKugouArtworkUrl)
        .firstOrNull()

    fun parseJsonObject(raw: Any?): JSONObject? = when (raw) {
        is JSONObject -> raw
        is String -> raw.trim().takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
        else -> null
    }

    fromObject(item)?.let { return it }
    parseJsonObject(item.opt("trans_param"))?.let(::fromObject)?.let { return it }
    for (key in listOf("album_info", "albumInfo", "audio_info", "base", "info", "album")) {
        val nested = parseJsonObject(item.opt(key)) ?: continue
        fromObject(nested)?.let { return it }
        parseJsonObject(nested.opt("trans_param"))?.let(::fromObject)?.let { return it }
    }
    return null
}

/** Lightweight metadata hydration for Kugou / KugouLite tracks restored or parsed without cover/duration. */
internal fun enrichKugouTrackMetadata(
    track: MusicTrack,
    httpClient: OkHttpClient = melox.network.MeloXHttpClient.shared,
): MusicTrack? {
    val meta = track.providerMetadata as? ProviderTrackMetadata.Kugou
    val hash = meta?.hash?.takeIf(String::isNotBlank) ?: track.id.value.takeIf(String::isNotBlank) ?: return null
    val url = "https://m.kugou.com/app/i/getSongInfo.php".toHttpUrl().newBuilder()
        .addQueryParameter("cmd", "playInfo")
        .addQueryParameter("hash", hash)
        .apply { meta?.albumAudioId?.takeIf { it > 0L }?.let { addQueryParameter("album_audio_id", it.toString()) } }
        .build()
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", KugouRequestClient.UserAgent)
        .header("Accept", "application/json, text/plain, */*")
        .get()
        .build()
    val json = runCatching {
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val text = response.body.string().takeIf(String::isNotBlank) ?: return@use null
            JSONObject(text)
        }
    }.getOrNull() ?: return null
    val cover = kugouArtworkUrl(json)
    val duration = kugouTrackDurationMs(json, recursive = true)
    val albumName = kugouFirstString(json, "album_name", "AlbumName", "albumname")
    val nextArtwork = track.artworkUrl?.takeIf(String::isNotBlank) ?: cover
    val nextDuration = track.durationMs?.takeIf { it > 0L } ?: duration
    val nextAlbum = track.album?.let { existing ->
        if (existing.artworkUrl.isNullOrBlank() && !nextArtwork.isNullOrBlank()) existing.copy(artworkUrl = nextArtwork) else existing
    } ?: albumName.takeIf(String::isNotBlank)?.let { MusicAlbumRef(name = it, artworkUrl = nextArtwork) }
    if (nextArtwork == track.artworkUrl && nextDuration == track.durationMs && nextAlbum == track.album) return null
    return track.copy(
        artworkUrl = nextArtwork,
        durationMs = nextDuration,
        album = nextAlbum,
    )
}

internal fun kugouFirstString(value: JSONObject, vararg keys: String): String =
    kugouObjects(value)
        .asSequence()
        .flatMap { item -> keys.asSequence().filterNot(item::isNull).map(item::optString) }
        .map(String::trim)
        .firstOrNull { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        .orEmpty()

internal fun kugouFirstLong(value: JSONObject, vararg keys: String): Long {
    for (item in kugouObjects(value)) {
        for (key in keys) {
            if (item.isNull(key)) continue
            when (val raw = item.opt(key)) {
                is Number -> return raw.toLong()
                is String -> raw.trim().toLongOrNull()?.let { return it }
            }
        }
    }
    return -1L
}

internal fun kugouFirstPositiveLong(value: JSONObject, vararg keys: String): Long {
    for (item in kugouObjects(value)) {
        val found = kugouDirectPositiveLong(item, *keys)
        if (found > 0L) return found
    }
    return -1L
}

/** True when a JSONObject is a list/page container (not an individual track node). */
internal fun isKugouTrackContainer(item: JSONObject): Boolean =
    listOf("songs", "info", "list", "lists", "data").any { key -> item.opt(key) is JSONArray }

/** Reads direct fields of a track object and its known single-track sub-objects without recursing into arrays. */
internal fun kugouTrackFieldString(item: JSONObject, vararg keys: String): String {
    for (node in kugouTrackNodes(item)) {
        for (key in keys) {
            if (node.isNull(key)) continue
            val text = node.optString(key).trim()
            if (text.isNotBlank() && !text.equals("null", ignoreCase = true)) return text
        }
    }
    return ""
}

internal fun kugouTrackFieldPositiveLong(item: JSONObject, vararg keys: String): Long {
    for (node in kugouTrackNodes(item)) {
        val found = kugouDirectPositiveLong(node, *keys)
        if (found > 0L) return found
    }
    return -1L
}

internal fun kugouTrackNodeDurationMs(item: JSONObject): Long? {
    for (node in kugouTrackNodes(item)) {
        kugouDirectPositiveLong(node, "timelen", "timelength").takeIf { it > 0L }?.let { return it }
    }
    for (node in kugouTrackNodes(item)) {
        val value = kugouDirectPositiveLong(node, "timeLength", "time_length", "Duration", "duration")
        if (value > 0L) return normalizeKugouDurationMs(value)
    }
    return null
}

private fun kugouTrackNodes(item: JSONObject): List<JSONObject> = buildList {
    add(item)
    for (key in listOf("base", "audio_info", "album_info", "albumInfo", "trans_param", "deprecated", "album")) {
        (item.opt(key) as? JSONObject)?.let(::add)
    }
}

private fun kugouObjects(value: Any?): List<JSONObject> = when (value) {
    is JSONObject -> buildList {
        add(value)
        value.keys().forEach { key -> addAll(kugouObjects(value.opt(key))) }
    }
    is JSONArray -> buildList {
        for (index in 0 until value.length()) addAll(kugouObjects(value.opt(index)))
    }
    else -> emptyList()
}
