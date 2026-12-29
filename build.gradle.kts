plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.plugin.serialization) apply false
    alias(libs.plugins.compose.gradle.plugin) apply false
    alias(libs.plugins.kotlin.plugin.compose) apply false
}

// Every desktop JVM test gets its own empty application profile. Never point marker or writes at user data.
subprojects {
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        doFirst {
            val parent = temporaryDir.canonicalFile.toPath()
            java.nio.file.Files.createDirectories(parent)
            val profile = java.nio.file.Files.createTempDirectory(parent, "melox-synthetic-profile-")
            val testTmp = java.nio.file.Files.createDirectories(profile.resolve("tmp")).toRealPath().toString()
            java.nio.file.Files.createFile(profile.resolve("isolated-l09-fixture.marker"))
            java.nio.file.Files.createFile(profile.resolve("isolated-d05-fixture.marker"))
            val data = java.nio.file.Files.createDirectories(profile.resolve("data")).toAbsolutePath().toString()
            val config = java.nio.file.Files.createDirectories(profile.resolve("config")).toAbsolutePath().toString()
            val cache = java.nio.file.Files.createDirectories(profile.resolve("cache")).toAbsolutePath().toString()
            systemProperty("java.io.tmpdir", testTmp)
            systemProperty("user.home", profile.toAbsolutePath().toString())
            systemProperty("java.util.prefs.userRoot", config)
            environment("TMP", testTmp)
            environment("TEMP", testTmp)
            environment("HOME", profile.toAbsolutePath().toString())
            environment("USERPROFILE", profile.toAbsolutePath().toString())
            environment("APPDATA", config)
            environment("LOCALAPPDATA", data)
            environment("XDG_DATA_HOME", data)
            environment("XDG_CONFIG_HOME", config)
            environment("XDG_CACHE_HOME", cache)
        }
    }
}
