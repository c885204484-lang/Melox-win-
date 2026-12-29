package melox.platform

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import melox.MeloXBuildConfig
import melox.network.MeloXGitHubRouting
import melox.network.MeloXGitHubSource
import melox.update.DesktopStableRelease
import okhttp3.Request

internal sealed interface SelfUpdateProgress {
    data class Downloading(
        val sourceLabel: String,
        val receivedBytes: Long,
        val totalBytes: Long,
    ) : SelfUpdateProgress {
        val fraction: Float? get() = if (totalBytes > 0L) (receivedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    }

    data object Verifying : SelfUpdateProgress
    data class ReadyToInstall(val zipFile: File, val portableDir: File) : SelfUpdateProgress
    data class DownloadedOnly(val zipFile: File) : SelfUpdateProgress
    data class Failed(val message: String) : SelfUpdateProgress
}

/**
 * In-app Windows portable updater (Scheme B):
 * 1. Downloads the release ZIP through China-accessible GitHub mirrors (GhFast / GhProxy / GhProxy.org / DoH)
 *    with automatic route failover;
 * 2. Verifies SHA-256 (when published) and inspects ZIP entries against Zip Slip before trusting any mirror output;
 * 3. Writes an isolated PowerShell helper script that waits for the current PID to exit, replaces program files in-place
 *    without touching `%USERPROFILE%\.melox` user data, and relaunches the updated `MeloX-Desktop.exe`.
 */
internal object DesktopSelfUpdater {
    private const val MAX_ARCHIVE_BYTES = 800L * 1024L * 1024L
    private const val PORTABLE_EXE_NAME = "MeloX-Desktop.exe"

    fun detectPortableAppDir(): File? {
        val candidates = buildList {
            System.getProperty("jpackage.app-path")?.takeIf(String::isNotBlank)?.let { exePath ->
                File(exePath).parentFile?.let(::add)
            }
            runCatching { File(DesktopSelfUpdater::class.java.protectionDomain.codeSource.location.toURI()).parentFile }
                .getOrNull()?.let { dir ->
                    add(dir)
                    dir.parentFile?.let(::add)
                }
            System.getProperty("user.dir")?.takeIf(String::isNotBlank)?.let { add(File(it)) }
        }.distinctBy { file -> runCatching { file.canonicalPath }.getOrElse { file.absolutePath } }

        return candidates.firstOrNull { dir ->
            dir.isDirectory && File(dir, PORTABLE_EXE_NAME).isFile && canWriteDirectory(dir)
        }
    }

    suspend fun downloadAndVerify(
        release: DesktopStableRelease,
        routing: MeloXGitHubRouting,
        onProgress: (SelfUpdateProgress) -> Unit,
    ): SelfUpdateProgress = withContext(Dispatchers.IO) {
        val assetUrl = release.assetUrl?.takeIf {
            it.startsWith(MeloXBuildConfig.DESKTOP_PLATFORM.releaseDownloadPrefix)
        } ?: return@withContext SelfUpdateProgress.Failed("该版本未提供受信任的 Windows 压缩包下载地址。")

        val portableDir = detectPortableAppDir()
        val updateDir = resolveUpdateWorkspace(portableDir)
        val safeName = (release.assetName ?: "MeloX-Desktop-${release.tag}.zip")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }
        val targetZip = File(updateDir, safeName)
        val partFile = File(updateDir, "$safeName.part")

        val sources = runCatching { routing.candidates() }
            .getOrDefault(listOf(MeloXGitHubSource.GhFast, MeloXGitHubSource.GhProxy, MeloXGitHubSource.GhProxyOrg, MeloXGitHubSource.GitHubDoh))

        var lastError: String? = null
        for (source in sources) {
            currentCoroutineContext().ensureActive()
            partFile.delete()
            val routed = routing.routedUrl(source, assetUrl)
            val client = routing.client(source).newBuilder()
                .cache(null)
                .followRedirects(true)
                .followSslRedirects(true)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url(routed)
                .header("User-Agent", "MeloX-Desktop-Updater/${MeloXBuildConfig.APP_VERSION}")
                .build()
            try {
                onProgress(SelfUpdateProgress.Downloading(source.label, 0L, -1L))
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("${source.label} HTTP ${response.code}")
                    }
                    val body = response.body
                    val total = body.contentLength()
                    if (total > MAX_ARCHIVE_BYTES) throw IOException("更新包体积异常 ($total bytes)")
                    var received = 0L
                    var lastEmit = 0L
                    val buf = ByteArray(64 * 1024)
                    BufferedInputStream(body.byteStream()).use { input ->
                        FileOutputStream(partFile).use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                received += n
                                if (received > MAX_ARCHIVE_BYTES) throw IOException("更新包体积超出限制")
                                output.write(buf, 0, n)
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 120L || (total > 0L && received >= total)) {
                                    lastEmit = now
                                    onProgress(SelfUpdateProgress.Downloading(source.label, received, total))
                                }
                            }
                            output.fd.sync()
                        }
                    }
                }
                onProgress(SelfUpdateProgress.Verifying)
                validateArchive(partFile, release.sha256)
                Files.move(partFile.toPath(), targetZip.toPath(), StandardCopyOption.REPLACE_EXISTING)
                val finalState = if (portableDir != null) {
                    SelfUpdateProgress.ReadyToInstall(targetZip, portableDir)
                } else {
                    SelfUpdateProgress.DownloadedOnly(targetZip)
                }
                onProgress(finalState)
                return@withContext finalState
            } catch (cancelled: CancellationException) {
                partFile.delete()
                throw cancelled
            } catch (error: Exception) {
                partFile.delete()
                lastError = "${source.label}: ${error.message ?: error.javaClass.simpleName}"
                logWarn("MeloXUpdater", "Update download attempt failed ($lastError)")
            }
        }
        val failure = SelfUpdateProgress.Failed("所有更新源均下载失败：${lastError ?: "网络不可达"}")
        onProgress(failure)
        failure
    }

    internal fun validateArchive(archive: File, expectedSha256: String?) {
        if (!archive.isFile || archive.length() < 1024L) {
            throw IOException("下载的更新包不完整")
        }
        if (!expectedSha256.isNullOrBlank()) {
            val actual = sha256Hex(archive)
            if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                throw IOException("SHA-256 校验失败（镜像文件可能损坏或被篡改）")
            }
        }
        ZipFile(archive).use { zip ->
            var hasExecutableOrApp = false
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val normalized = entry.name.replace('\\', '/')
                if (normalized.startsWith("/") || normalized.contains("../") || normalized == ".." || normalized.contains(":")) {
                    throw IOException("更新包包含不安全路径: ${entry.name}")
                }
                if (normalized.endsWith(PORTABLE_EXE_NAME, ignoreCase = true) ||
                    normalized.contains("/app/", ignoreCase = true) ||
                    normalized.startsWith("app/", ignoreCase = true)
                ) {
                    hasExecutableOrApp = true
                }
            }
            if (!hasExecutableOrApp) {
                throw IOException("更新包结构无效：未找到 MeloX-Desktop 程序文件")
            }
        }
    }

    internal fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            DigestInputStream(input, digest).use { stream ->
                val buf = ByteArray(64 * 1024)
                while (stream.read(buf) >= 0) { /* digest */ }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun launchUpdaterAndExit(zipFile: File, portableDir: File, onExit: () -> Unit): Result<Unit> = runCatching {
        val updateDir = zipFile.parentFile ?: resolveUpdateWorkspace(portableDir)
        val scriptFile = File(updateDir, "apply-melox-update.ps1")
        val pid = ProcessHandle.current().pid()
        val script = buildPowerShellUpdaterScript(
            pid = pid,
            zipPath = zipFile.absolutePath,
            targetDir = portableDir.absolutePath,
            stagingDir = File(updateDir, "staging").absolutePath,
            exeName = PORTABLE_EXE_NAME,
        )
        // UTF-8 with BOM ensures Windows PowerShell 5.1 parses Chinese log/error messages cleanly.
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        scriptFile.writeBytes(bom + script.toByteArray(Charsets.UTF_8))

        ProcessBuilder(
            "powershell.exe",
            "-NoProfile",
            "-ExecutionPolicy", "Bypass",
            "-WindowStyle", "Hidden",
            "-File", scriptFile.absolutePath,
        )
            .directory(updateDir)
            .start()
        onExit()
    }

    internal fun buildPowerShellUpdaterScript(
        pid: Long,
        zipPath: String,
        targetDir: String,
        stagingDir: String,
        exeName: String,
    ): String {
        fun esc(s: String) = s.replace("'", "''")
        return """
            ${'$'}ErrorActionPreference = 'Stop'
            ${'$'}targetPid = $pid
            ${'$'}zipPath = '${esc(zipPath)}'
            ${'$'}targetDir = '${esc(targetDir)}'
            ${'$'}stagingDir = '${esc(stagingDir)}'
            ${'$'}exePath = Join-Path ${'$'}targetDir '${esc(exeName)}'
            ${'$'}logPath = Join-Path (Split-Path ${'$'}zipPath -Parent) 'update.log'

            function Write-Log([string]${'$'}msg) {
                Add-Content -Path ${'$'}logPath -Value "[$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')] ${'$'}msg" -Encoding UTF8
            }

            try {
                Write-Log "Waiting for PID ${'$'}targetPid to exit..."
                for (${'$'}i = 0; ${'$'}i -lt 60; ${'$'}i++) {
                    if (-not (Get-Process -Id ${'$'}targetPid -ErrorAction SilentlyContinue)) { break }
                    Start-Sleep -Milliseconds 500
                }
                Start-Sleep -Milliseconds 400

                if (Test-Path ${'$'}stagingDir) { Remove-Item -Recurse -Force ${'$'}stagingDir }
                New-Item -ItemType Directory -Force -Path ${'$'}stagingDir | Out-Null

                Add-Type -AssemblyName System.IO.Compression.FileSystem
                Write-Log "Extracting ${'$'}zipPath ..."
                [System.IO.Compression.ZipFile]::ExtractToDirectory(${'$'}zipPath, ${'$'}stagingDir)

                ${'$'}sourceRoot = ${'$'}stagingDir
                ${'$'}topItems = Get-ChildItem -Force ${'$'}stagingDir
                if (${'$'}topItems.Count -eq 1 -and ${'$'}topItems[0].PSIsContainer) {
                    ${'$'}sourceRoot = ${'$'}topItems[0].FullName
                }
                Write-Log "Applying update from ${'$'}sourceRoot to ${'$'}targetDir ..."

                ${'$'}files = Get-ChildItem -Path ${'$'}sourceRoot -Recurse -File
                foreach (${'$'}f in ${'$'}files) {
                    ${'$'}rel = ${'$'}f.FullName.Substring(${'$'}sourceRoot.Length).TrimStart('\', '/')
                    if (${'$'}rel.StartsWith('_melox_update', [System.StringComparison]::OrdinalIgnoreCase)) { continue }
                    ${'$'}dest = Join-Path ${'$'}targetDir ${'$'}rel
                    ${'$'}destParent = Split-Path ${'$'}dest -Parent
                    if (-not (Test-Path ${'$'}destParent)) { New-Item -ItemType Directory -Force -Path ${'$'}destParent | Out-Null }
                    ${'$'}copied = ${'$'}false
                    for (${'$'}try = 0; ${'$'}try -lt 8; ${'$'}try++) {
                        try {
                            Copy-Item -LiteralPath ${'$'}f.FullName -Destination ${'$'}dest -Force
                            ${'$'}copied = ${'$'}true
                            break
                        } catch {
                            Start-Sleep -Milliseconds 500
                        }
                    }
                    if (-not ${'$'}copied) { throw "无法写入文件: ${'$'}dest" }
                }

                Write-Log "Update applied successfully. Cleaning staging and relaunching..."
                Remove-Item -Recurse -Force ${'$'}stagingDir -ErrorAction SilentlyContinue
                Remove-Item -Force ${'$'}zipPath -ErrorAction SilentlyContinue
                if (Test-Path ${'$'}exePath) {
                    Start-Process -FilePath ${'$'}exePath -WorkingDirectory ${'$'}targetDir
                }
            } catch {
                Write-Log "ERROR: $(${'$'}_.Exception.Message)"
                Add-Type -AssemblyName System.Windows.Forms -ErrorAction SilentlyContinue
                [System.Windows.Forms.MessageBox]::Show("MeloX 自动更新失败：$(${'$'}_.Exception.Message)`n`n可手动解压更新包：${'$'}zipPath", "MeloX 更新失败") | Out-Null
            }
        """.trimIndent() + "\n"
    }

    private fun resolveUpdateWorkspace(portableDir: File?): File {
        val preferred = portableDir?.let { File(it, "_melox_update") }
        val chosen = if (preferred != null && (preferred.mkdirs() || preferred.isDirectory) && canWriteDirectory(preferred)) {
            preferred
        } else {
            File(meloXDataDir(), "updates").apply { mkdirs() }
        }
        return chosen
    }

    private fun canWriteDirectory(dir: File): Boolean = runCatching {
        val probe = File(dir, ".melox-write-probe-${ProcessHandle.current().pid()}")
        probe.writeText("ok")
        probe.delete()
        true
    }.getOrDefault(false)
}
