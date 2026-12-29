package melox.platform

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties

private val storageLock = Any()

private val dataDir: File by lazy {
    val home = System.getProperty("user.home")
    File(home, ".melox").also { it.mkdirs() }
}

private val cacheDir: File by lazy {
    File(dataDir, "cache").also { it.mkdirs() }
}

private val settingsFile: File by lazy {
    File(dataDir, "settings.properties").also { if (!it.exists()) it.createNewFile() }
}

private fun loadSettingsLocked(): Properties {
    val props = Properties()
    if (settingsFile.exists()) {
        runCatching { settingsFile.inputStream().use { props.load(it) } }
    }
    return props
}

private fun saveSettingsLocked(props: Properties) {
    val bytes = ByteArrayOutputStream().use { out ->
        props.store(out, null)
        out.toByteArray()
    }
    atomicWrite(settingsFile, bytes)
}

actual fun meloXDataDir(): String = dataDir.absolutePath

actual fun meloXCacheDir(): String = cacheDir.absolutePath

actual fun readSettings(key: String): String? = synchronized(storageLock) {
    loadSettingsLocked().getProperty(key)
}

actual fun writeSettings(key: String, value: String) = synchronized(storageLock) {
    val props = loadSettingsLocked()
    props.setProperty(key, value)
    saveSettingsLocked(props)
}

actual fun deleteSettings(key: String) = synchronized(storageLock) {
    val props = loadSettingsLocked()
    props.remove(key)
    saveSettingsLocked(props)
}

actual fun readFile(path: String): String? {
    return try {
        File(path).readText()
    } catch (_: Exception) {
        null
    }
}

actual fun writeFile(path: String, content: String) = synchronized(storageLock) {
    val target = File(path)
    target.parentFile?.mkdirs()
    atomicWrite(target, content.toByteArray(Charsets.UTF_8))
}

actual fun deleteFile(path: String) {
    File(path).delete()
}

actual fun fileExists(path: String): Boolean = File(path).exists()