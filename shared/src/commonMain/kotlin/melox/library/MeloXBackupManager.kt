package melox.library

import java.time.Instant
import melox.playback.MeloXPlaybackModePreferences
import melox.playback.MeloXSoundProfile
import melox.playback.MeloXSoundProfileState
import melox.settings.MeloXSettingsPreferences
import melox.settings.MeloXSettingsRuntime
import org.json.JSONObject

data class MeloXBackupImportSummary(
    val foldersCount: Int,
    val favoriteTracksCount: Int,
    val favoritePlaylistsCount: Int,
    val restoredSettingsCount: Int,
)

/**
 * Single-file JSON backup/restore for user collections and non-sensitive desktop preferences.
 * Explicitly excludes account cookies, DPAPI secrets, tokens, and cache data.
 */
object MeloXBackupManager {
    private const val FORMAT_VERSION = 1

    private val ExportableBooleanSettings = listOf(
        "theme_mode_unused_placeholder",
        "general_desktop_layout",
        "windows_close_to_tray",
        "windows_immersive_caption",
        "immersive_playback",
        "reduce_motion",
        "player_frosted_glass",
        "player_flowing_backdrop",
        "playback_show_volume_slider",
        "lyrics_translation",
        "lyrics_romanization",
        "lyrics_word_by_word",
        "lyrics_auto_follow",
        "floating_lyrics_enabled",
    ).filterNot { it == "theme_mode_unused_placeholder" }

    private val ExportableFloatSettings = listOf(
        "appearance_liquid_glass_opacity",
        "desktop_sidebar_width_dp",
        "lyrics_font_scale",
        "player_flowing_speed",
    )

    private val ExportableStringSettings = listOf(
        "theme_mode",
        "application_language",
        "player_shell",
        "player_background_mode",
    )

    fun exportJson(store: AppCollectionsStore = MeloXCollectionsStore): String {
        val root = JSONObject()
        root.put("formatVersion", FORMAT_VERSION)
        root.put("exportedAt", Instant.now().toString())
        root.put("collections", JSONObject(store.exportJson()))

        val prefsJson = JSONObject()
        val booleans = JSONObject()
        ExportableBooleanSettings.forEach { key ->
            booleans.put(key, MeloXSettingsPreferences.boolean(key, false))
        }
        val floats = JSONObject()
        ExportableFloatSettings.forEach { key ->
            val value = MeloXSettingsPreferences.float(key, Float.NaN)
            if (value.isFinite()) floats.put(key, value.toDouble())
        }
        val strings = JSONObject()
        ExportableStringSettings.forEach { key ->
            val value = MeloXSettingsPreferences.string(key, "")
            if (value.isNotBlank()) strings.put(key, value)
        }
        prefsJson.put("booleans", booleans)
        prefsJson.put("floats", floats)
        prefsJson.put("strings", strings)
        prefsJson.put("playbackVolume", MeloXPlaybackModePreferences.volume().toDouble())
        prefsJson.put("soundProfile", MeloXSoundProfileState.activeProfile.name)
        root.put("preferences", prefsJson)
        return root.toString(2)
    }

    fun importJson(
        rawJson: String,
        mergeCollections: Boolean = true,
        store: AppCollectionsStore = MeloXCollectionsStore,
    ): MeloXBackupImportSummary {
        val root = JSONObject(rawJson)
        val version = root.optInt("formatVersion", -1)
        require(version == FORMAT_VERSION) { "不支持的备份文件格式版本：$version" }

        val collectionsObj = root.optJSONObject("collections")
            ?: throw IllegalArgumentException("备份文件缺少 collections 数据")
        val merged = store.importJson(collectionsObj.toString(), merge = mergeCollections)

        var restored = 0
        val prefsJson = root.optJSONObject("preferences")
        if (prefsJson != null) {
            prefsJson.optJSONObject("booleans")?.let { obj ->
                ExportableBooleanSettings.forEach { key ->
                    if (obj.has(key)) {
                        MeloXSettingsPreferences.setBoolean(key, obj.optBoolean(key))
                        restored++
                    }
                }
            }
            prefsJson.optJSONObject("floats")?.let { obj ->
                ExportableFloatSettings.forEach { key ->
                    if (obj.has(key)) {
                        val v = obj.optDouble(key, Double.NaN).toFloat()
                        if (v.isFinite()) {
                            MeloXSettingsPreferences.setFloat(key, v)
                            restored++
                        }
                    }
                }
            }
            prefsJson.optJSONObject("strings")?.let { obj ->
                ExportableStringSettings.forEach { key ->
                    val v = obj.optString(key, "").trim()
                    if (v.isNotBlank()) {
                        MeloXSettingsPreferences.setString(key, v)
                        restored++
                    }
                }
            }
            if (prefsJson.has("playbackVolume")) {
                val vol = prefsJson.optDouble("playbackVolume", 1.0).toFloat()
                if (vol.isFinite()) {
                    MeloXPlaybackModePreferences.setVolume(vol)
                    melox.player.AudioPlayer.setVolume(vol)
                    restored++
                }
            }
            prefsJson.optString("soundProfile", "").takeIf(String::isNotBlank)?.let { name ->
                val profile = MeloXSoundProfile.entries.firstOrNull { it.name == name }
                if (profile != null) {
                    MeloXSoundProfileState.select(profile, persist = true)
                    restored++
                }
            }
            MeloXSettingsRuntime.initialize(force = true)
        }

        return MeloXBackupImportSummary(
            foldersCount = merged.folders.size,
            favoriteTracksCount = merged.favoriteTracks.size,
            favoritePlaylistsCount = merged.favoritePlaylists.size,
            restoredSettingsCount = restored,
        )
    }
}
