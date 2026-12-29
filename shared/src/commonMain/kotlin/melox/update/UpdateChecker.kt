package melox.update

import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import melox.network.MeloXGitHubRouting
import melox.network.MeloXGitHubSource
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class DesktopReleasePlatform(
    val owner: String,
    val repo: String,
    val projectName: String = repo.replace('-', ' '),
) {
    // Fork of https://github.com/MeloX-Third/MeloX-Windows under GPLv3.
    Windows(owner = "c885204484-lang", repo = "Melox-win-", projectName = "MeloX Windows"),
    Linux(owner = "MeloX-Third", repo = "MeloX-Linux", projectName = "MeloX Linux");

    val fullName get() = "$owner/$repo"
    val repositoryUrl get() = "https://github.com/$owner/$repo"
    val repositoryApi get() = "https://api.github.com/repos/$owner/$repo"
    val releaseIndexUrl get() = "$repositoryUrl/releases"
    val releaseDownloadPrefix get() = "$repositoryUrl/releases/download/"
    val manifestRawUrl get() = "https://raw.githubusercontent.com/$owner/$repo/main/release-manifest.json"
    val manifestJsDelivrUrl get() = "https://cdn.jsdelivr.net/gh/$owner/$repo@main/release-manifest.json"
}

/**
 * Stable-release lookup supporting both strict direct GitHub API queries and
 * mirror-routed manifest lookups (for direct access in mainland China without VPN).
 */
class DesktopReleaseChecker(
    private val http: OkHttpClient = directHttp,
) {
    suspend fun check(platform: DesktopReleasePlatform, installedRelease: String?): DesktopReleaseResult =
        checkApiWithClient(http, platform, installedRelease)

    /**
     * Checks updates via China-accessible mirrors first (jsDelivr CDN + MeloXGitHubRouting mirrors
     * against `release-manifest.json`), then falls back to GitHub Releases API over DoH/direct.
     */
    suspend fun checkViaMirrors(
        platform: DesktopReleasePlatform,
        installedRelease: String?,
        routing: MeloXGitHubRouting,
    ): DesktopReleaseResult = withContext(Dispatchers.IO) {
        val candidates = runCatching { routing.candidates() }
            .getOrDefault(listOf(MeloXGitHubSource.GhFast, MeloXGitHubSource.GhProxy, MeloXGitHubSource.GhProxyOrg, MeloXGitHubSource.GitHubDoh))

        // 1) Try static release-manifest.json over fast China-accessible routes.
        val manifestAttempts = buildList<Pair<OkHttpClient, String>> {
            val selected = routing.selectedSource()
            if (selected == MeloXGitHubSource.Auto) {
                add(routing.client(MeloXGitHubSource.GhFast) to platform.manifestJsDelivrUrl)
            }
            for (source in candidates) {
                add(routing.client(source) to routing.routedUrl(source, platform.manifestRawUrl))
            }
            if (selected != MeloXGitHubSource.Auto) {
                add(routing.client(MeloXGitHubSource.GhFast) to platform.manifestJsDelivrUrl)
            }
        }
        var lastFailure: DesktopReleaseResult.Failed? = null
        for ((client, url) in manifestAttempts) {
            val probe = runCatching {
                val bounded = client.newBuilder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .callTimeout(12, TimeUnit.SECONDS)
                    .build()
                get(bounded, url)
            }
            val wire = probe.getOrNull()
            if (wire == null) {
                val err = probe.exceptionOrNull()
                if (err is CancellationException) throw err
                lastFailure = DesktopReleaseResult.Failed(DesktopCheckFailure.Connection)
                continue
            }
            if (wire.code == 200 && !wire.tooLarge) {
                val parsed = runCatching {
                    parseManifestRelease(platform, installedRelease, JSONObject(wire.content))
                }.getOrNull()
                if (parsed is DesktopReleaseResult.Stable) return@withContext parsed
            }
        }

        // 2) Fallback: GitHub Releases API via DoH client (bypasses DNS pollution in China).
        val dohClient = routing.client(MeloXGitHubSource.GitHubDoh).newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .build()
        val apiResult = checkApiWithClient(dohClient, platform, installedRelease)
        if (apiResult !is DesktopReleaseResult.Failed) return@withContext apiResult
        lastFailure ?: apiResult
    }

    private suspend fun checkApiWithClient(
        client: OkHttpClient,
        platform: DesktopReleasePlatform,
        installedRelease: String?,
    ): DesktopReleaseResult =
        try {
            val latest = get(client, "${platform.repositoryApi}/releases/latest")
            if (latest.code == 404) {
                // GitHub returns 404 for both empty stable releases and a missing repository.
                // Verify the exact public repo rather than misreporting a network/API error as up-to-date.
                val repo = get(client, platform.repositoryApi)
                classifyFailure(repo)?.let { it } ?: if (
                    JSONObject(repo.content).optString("full_name").equals(platform.fullName, true)
                ) DesktopReleaseResult.NoStableRelease else DesktopReleaseResult.Failed(DesktopCheckFailure.InvalidResponse)
            } else {
                classifyFailure(latest) ?: parseStableRelease(platform, installedRelease, JSONObject(latest.content))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            DesktopReleaseResult.Failed(DesktopCheckFailure.Connection)
        } catch (_: JSONException) {
            DesktopReleaseResult.Failed(DesktopCheckFailure.InvalidResponse)
        }

    private fun classifyFailure(response: Wire): DesktopReleaseResult.Failed? = when {
        response.code == 200 && response.tooLarge -> DesktopReleaseResult.Failed(DesktopCheckFailure.InvalidResponse)
        response.code == 200 -> null
        response.code == 429 || (response.code == 403 && response.limited) ->
            DesktopReleaseResult.Failed(DesktopCheckFailure.RateLimited)
        else -> DesktopReleaseResult.Failed(DesktopCheckFailure.Service)
    }

    private data class Wire(val code: Int, val limited: Boolean, val tooLarge: Boolean, val content: String)

    private suspend fun get(client: OkHttpClient, url: String): Wire = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json, application/json")
            .header("User-Agent", "MeloX-Desktop-ReleaseCheck")
            .build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val wire = try {
                        val bytes = if (it.code == 200) it.peekBody(MaxBytes + 1L).bytes() else byteArrayOf()
                        Wire(it.code, it.header("X-RateLimit-Remaining") == "0" || it.header("Retry-After") != null,
                            bytes.size > MaxBytes, if (bytes.size <= MaxBytes) bytes.toString(Charsets.UTF_8) else "")
                    } catch (e: IOException) {
                        continuation.resumeWithException(e)
                        return
                    }
                    continuation.resume(wire)
                }
            }
        })
    }

    private companion object {
        const val MaxBytes = 1_048_576
        // Independent client: no general routing, mirror, authenticator, cookie jar or redirects.
        val directHttp = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }
}

data class DesktopStableRelease(
    val tag: String,
    val page: String,
    val relation: DesktopReleaseRelation,
    val notes: String = "",
    val assetName: String? = null,
    val assetUrl: String? = null,
    val sha256: String? = null,
)

enum class DesktopReleaseRelation { Newer, Same, Older, UnknownInstalled }
enum class DesktopCheckFailure { RateLimited, Connection, InvalidResponse, Service }

sealed interface DesktopReleaseResult {
    data class Stable(val release: DesktopStableRelease) : DesktopReleaseResult
    data object NoStableRelease : DesktopReleaseResult
    data class Failed(val reason: DesktopCheckFailure) : DesktopReleaseResult
}

private val Sha256HexPattern = Regex("^[0-9a-fA-F]{64}$")

internal fun parseManifestRelease(
    platform: DesktopReleasePlatform,
    installedRelease: String?,
    value: JSONObject,
): DesktopReleaseResult {
    val invalid = DesktopReleaseResult.Failed(DesktopCheckFailure.InvalidResponse)
    val rawTag = value.optString("tag").ifBlank { value.optString("version") }.trim()
    val releaseVersion = ReleaseVersion.parse(rawTag)?.takeUnless { it.prerelease } ?: return invalid
    val relation = compareInstalledRelease(releaseVersion, installedRelease)
    val page = platform.releaseIndexUrl.toHttpUrl().newBuilder().addPathSegment("tag").addPathSegment(rawTag).build()
    val platformKey = when (platform) {
        DesktopReleasePlatform.Windows -> "windows"
        DesktopReleasePlatform.Linux -> "linux"
    }
    val platformObj = value.optJSONObject(platformKey)
    val rawAssetUrl = platformObj?.optString("downloadUrl")?.trim()?.takeIf(String::isNotBlank)
    val trustedAssetUrl = rawAssetUrl?.takeIf { it.startsWith(platform.releaseDownloadPrefix) }
    val assetName = platformObj?.optString("assetName")?.trim()?.takeIf(String::isNotBlank)
    val sha256 = platformObj?.optString("sha256")?.trim()?.lowercase(Locale.ROOT)?.takeIf(Sha256HexPattern::matches)
    val notes = value.optString("notes").trim().take(2048)
    return DesktopReleaseResult.Stable(
        DesktopStableRelease(
            tag = rawTag,
            page = page.toString(),
            relation = relation,
            notes = notes,
            assetName = assetName,
            assetUrl = trustedAssetUrl,
            sha256 = sha256,
        ),
    )
}

internal fun parseStableRelease(
    platform: DesktopReleasePlatform,
    installedRelease: String?,
    value: JSONObject,
): DesktopReleaseResult {
    val invalid = DesktopReleaseResult.Failed(DesktopCheckFailure.InvalidResponse)
    if (value.opt("draft") != false || value.opt("prerelease") != false) return invalid
    val tag = value.optString("tag_name")
    val releaseVersion = ReleaseVersion.parse(tag)?.takeUnless { it.prerelease } ?: return invalid
    val relation = compareInstalledRelease(releaseVersion, installedRelease)
    // Build a canonical HTTPS release page; ignore supplied html_url and redirects.
    val page = platform.releaseIndexUrl.toHttpUrl().newBuilder().addPathSegment("tag").addPathSegment(tag).build()
    val notes = value.optString("body").trim().take(2048)
    val (assetName, assetUrl) = extractTrustedArchiveAsset(platform, value.optJSONArray("assets"))
    val sha256 = extractSha256FromNotes(notes, assetName)
    return DesktopReleaseResult.Stable(
        DesktopStableRelease(
            tag = tag,
            page = page.toString(),
            relation = relation,
            notes = notes,
            assetName = assetName,
            assetUrl = assetUrl,
            sha256 = sha256,
        ),
    )
}

private fun extractTrustedArchiveAsset(
    platform: DesktopReleasePlatform,
    assets: JSONArray?,
): Pair<String?, String?> {
    if (assets == null) return null to null
    val preferredExt = if (platform == DesktopReleasePlatform.Windows) ".zip" else ".tar.gz"
    for (i in 0 until assets.length()) {
        val obj = assets.optJSONObject(i) ?: continue
        val name = obj.optString("name").trim()
        val url = obj.optString("browser_download_url").trim()
        if (name.endsWith(preferredExt, ignoreCase = true) && url.startsWith(platform.releaseDownloadPrefix)) {
            return name to url
        }
    }
    return null to null
}

private fun extractSha256FromNotes(notes: String, assetName: String?): String? {
    if (notes.isBlank()) return null
    val shaLine = notes.lineSequence().firstOrNull { line ->
        line.contains("sha256", ignoreCase = true) || (assetName != null && line.contains(assetName, ignoreCase = true))
    } ?: return null
    return Regex("([0-9a-fA-F]{64})").find(shaLine)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
}

private fun compareInstalledRelease(
    releaseVersion: ReleaseVersion,
    installedRelease: String?,
): DesktopReleaseRelation {
    val installedVersion = installedRelease?.let(ReleaseVersion::parse)
    return if (installedVersion == null) DesktopReleaseRelation.UnknownInstalled else {
        val cmp = releaseVersion.compareTo(installedVersion)
        when {
            cmp > 0 -> DesktopReleaseRelation.Newer
            cmp < 0 -> DesktopReleaseRelation.Older
            else -> DesktopReleaseRelation.Same
        }
    }
}

private data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int, val prerelease: Boolean) :
    Comparable<ReleaseVersion> {
    // Only stable releases are compared on the left; pre-release identifier ordering is not needed.
    override fun compareTo(other: ReleaseVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }, { !it.prerelease })

    companion object {
        private val pattern = Regex(
            """v?(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})(-[A-Za-z0-9]+(?:[.\-][A-Za-z0-9]+)*)?(\+[A-Za-z0-9]+(?:[.\-][A-Za-z0-9]+)*)?""",
            RegexOption.IGNORE_CASE,
        )
        fun parse(text: String): ReleaseVersion? {
            if (text.length > 96) return null
            val m = pattern.matchEntire(text.trim().lowercase(Locale.ROOT)) ?: return null
            return ReleaseVersion(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                m.groupValues[4].isNotEmpty())
        }
    }
}
