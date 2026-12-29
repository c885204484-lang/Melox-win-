package melox.platform

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopSelfUpdaterTest {
    private fun createZip(target: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(target.outputStream()).use { zos ->
            entries.forEach { (name, data) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
    }

    @Test
    fun validateArchiveAcceptsValidPortableZipAndMatchesSha256() {
        val dir = Files.createTempDirectory("melox-updater-ok").toFile()
        try {
            val zip = File(dir, "MeloX-Desktop-Windows-1.0.2.zip")
            val rng = java.util.Random(42L)
            createZip(
                zip,
                mapOf(
                    "MeloX-Desktop/MeloX-Desktop.exe" to ByteArray(2048).also(rng::nextBytes),
                    "MeloX-Desktop/app/MeloX-Desktop.jar" to ByteArray(2048).also(rng::nextBytes),
                ),
            )
            val digest = DesktopSelfUpdater.sha256Hex(zip)
            DesktopSelfUpdater.validateArchive(zip, expectedSha256 = digest)

            assertFailsWith<IOException>("Tampered SHA-256 must be rejected") {
                DesktopSelfUpdater.validateArchive(zip, expectedSha256 = "0".repeat(64))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun validateArchiveRejectsZipSlipAndEmptyStructure() {
        val dir = Files.createTempDirectory("melox-updater-bad").toFile()
        try {
            val zipSlip = File(dir, "evil.zip")
            createZip(
                zipSlip,
                mapOf(
                    "../evil.dll" to ByteArray(2048) { 1 },
                    "MeloX-Desktop/MeloX-Desktop.exe" to ByteArray(2048) { 2 },
                ),
            )
            assertFailsWith<IOException>("Zip Slip path traversal must be rejected") {
                DesktopSelfUpdater.validateArchive(zipSlip, expectedSha256 = null)
            }

            val noApp = File(dir, "random.zip")
            createZip(noApp, mapOf("readme.txt" to ByteArray(2048) { 65 }))
            assertFailsWith<IOException>("Archive without MeloX-Desktop files must be rejected") {
                DesktopSelfUpdater.validateArchive(noApp, expectedSha256 = null)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun powerShellUpdaterScriptWaitsForPidPreservesUserDataAndRelaunches() {
        val script = DesktopSelfUpdater.buildPowerShellUpdaterScript(
            pid = 4242L,
            zipPath = "D:\\Apps\\MeloX\\_melox_update\\update.zip",
            targetDir = "D:\\Apps\\MeloX",
            stagingDir = "D:\\Apps\\MeloX\\_melox_update\\staging",
            exeName = "MeloX-Desktop.exe",
        )
        assertTrue(script.contains("4242"))
        assertTrue(script.contains("ZipFile]::ExtractToDirectory"))
        assertTrue(script.contains("_melox_update"))
        assertTrue(script.contains("Start-Process"))
        assertTrue(!script.contains(".melox"), "Updater script must never touch user data under .melox")
    }
}
