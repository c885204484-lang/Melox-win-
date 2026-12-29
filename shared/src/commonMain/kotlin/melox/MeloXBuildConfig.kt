package melox

import melox.update.DesktopReleasePlatform

object MeloXBuildConfig {
    const val APP_VERSION: String = "1.0.1"
    val SPOTIFY_CLIENT_ID: String = ""
    val DEBUG: Boolean = false
    val DESKTOP_PLATFORM = DesktopReleasePlatform.Windows
    private val releaseInfo by lazy {
        java.util.Properties().apply {
            MeloXBuildConfig::class.java.classLoader.getResourceAsStream("parity/build-info.properties")
                ?.reader(Charsets.UTF_8)?.use(::load)
        }
    }
    val BUILD_COMMIT: String get() = releaseInfo.getProperty("commit", "local development / unavailable")
    /** Set via build-info.properties in CI, falling back to APP_VERSION for local builds. */
    val DESKTOP_RELEASE_VERSION: String? get() =
        releaseInfo.getProperty("release.version")?.trim()?.takeIf(String::isNotEmpty) ?: APP_VERSION
}
