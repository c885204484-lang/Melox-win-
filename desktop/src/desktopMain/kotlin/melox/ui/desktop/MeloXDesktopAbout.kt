package melox.ui.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import melox.MeloXBuildConfig
import melox.network.MeloXGitHubRouting
import melox.platform.DesktopSelfUpdater
import melox.platform.SelfUpdateProgress
import melox.ui.legal.pinnedString
import melox.ui.screens.presentation
import melox.update.DesktopReleaseChecker
import melox.update.DesktopReleaseRelation
import melox.update.DesktopStableRelease
import melox.ui.screens.aboutSponsorRows
import melox.ui.screens.aboutSponsorString

internal val LocalMeloXAppExit = staticCompositionLocalOf<() -> Unit> { {} }

/** DesktopAboutView: original 600x320 horizontal layout, shipped Desktop logo + in-app mirror updater. */
@Composable
internal fun MeloXDesktopAbout(onExit: () -> Unit = LocalMeloXAppExit.current) {
    val installedRelease = MeloXBuildConfig.DESKTOP_RELEASE_VERSION
    val platform = MeloXBuildConfig.DESKTOP_PLATFORM
    val routing = remember { MeloXGitHubRouting() }
    val checker = remember { DesktopReleaseChecker() }
    val commit = melox.MeloXBuildConfig.BUILD_COMMIT.substringBefore(' ').take(7)
    val scope = rememberCoroutineScope()
    var showBuildNotes by remember { mutableStateOf(false) }
    if (showBuildNotes) melox.ui.screens.InstalledBuildNotes(installedRelease) { showBuildNotes = false }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    var releaseFound by remember { mutableStateOf<DesktopStableRelease?>(null) }
    var updateProgress by remember { mutableStateOf<SelfUpdateProgress?>(null) }
    var updateJob by remember { mutableStateOf<Job?>(null) }
    var showSponsors by remember { mutableStateOf(false) }

    fun browse(url: String) {
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
            .onFailure { message = "ui.about.update_check_failed.title" to (it.message ?: desktopString("ui.error.unknown")) }
    }

    fun startSelfUpdate(release: DesktopStableRelease) {
        message = null
        updateJob?.cancel()
        updateJob = scope.launch {
            updateProgress = SelfUpdateProgress.Downloading("连接中", 0L, -1L)
            DesktopSelfUpdater.downloadAndVerify(release, routing) { progress ->
                updateProgress = progress
            }
        }
    }

    Row(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 52.dp, bottom = 28.dp).testTag("desktop-about"),
        horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.Top) {
        Image(painterResource("branding/melox-android.png"), null, Modifier.size(176.dp).testTag("desktop-about-logo"))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text("MeloX", fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
            Text(if (installedRelease == null) "${pinnedString("desktop_update_unversioned")} ($commit)"
                else desktopFormat("ui.desktop.about.version_build", installedRelease, commit), Modifier.padding(top = 10.dp), fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(desktopPlatformString("about_developer"), Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showBuildNotes = true }, modifier = Modifier.testTag("desktop-about-build-notes"),
                    contentPadding = PaddingValues(0.dp)) { Text(pinnedString("desktop_build_notes_title"), fontSize = 12.sp) }
                TextButton(onClick = { showSponsors = true }, modifier = Modifier.testTag("desktop-about-sponsors"),
                contentPadding = PaddingValues(0.dp)) { Text(aboutSponsorString("sponsors_title"), fontSize = 12.sp) }
            }
            Spacer(Modifier.weight(1f))
            Text(String.format(desktopPlatformString("about_copyright"), java.time.Year.now().value), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopSettingsButton(desktopString(if (checking) "ui.about.checking_updates" else "ui.about.check_updates"), Modifier.weight(1.03f).testTag("desktop-about-check"), !checking) {
                    checking = true
                    scope.launch {
                        try {
                            releaseFound = null
                            val result = checker.checkViaMirrors(platform, installedRelease, routing).presentation()
                            releaseFound = result.release
                            val title = when {
                                result.failed -> "ui.about.update_check_failed.title"
                                result.release?.relation == DesktopReleaseRelation.Same -> "ui.about.up_to_date.title"
                                result.release?.relation == DesktopReleaseRelation.Newer -> "ui.about.update_available.title"
                                else -> "ui.about.check_updates"
                            }
                            val body = buildString {
                                append(result.text)
                                val notes = result.release?.notes?.trim().orEmpty()
                                if (notes.isNotBlank()) {
                                    append("\n\n更新内容：\n")
                                    append(notes.take(600))
                                }
                            }
                            message = title to body
                        } catch (cancelled: CancellationException) { throw cancelled }
                        finally { checking = false }
                    }
                }
                DesktopSettingsButton(desktopString("ui.about.github"), Modifier.weight(1.02f).testTag("desktop-about-github")) { browse(platform.repositoryUrl) }
                DesktopSettingsButton(desktopString("ui.legal.projects_licenses.title"), Modifier.weight(1.12f).testTag("desktop-about-licenses")) { MeloXDesktopToolWindows.show(DesktopTool.Licenses) }
            }
        }
    }

    message?.let { (title, text) ->
        val rel = releaseFound
        val canSelfUpdate = rel?.assetUrl != null && rel.relation == DesktopReleaseRelation.Newer
        if (canSelfUpdate && rel != null) {
            AlertDialog(
                onDismissRequest = { message = null; releaseFound = null },
                title = { Text(desktopString(title)) },
                text = { Text(text) },
                confirmButton = {
                    TextButton(onClick = { startSelfUpdate(rel) }) {
                        Text(if (melox.settings.MeloXAppLanguage.locale.language == "zh") "一键下载并更新" else "Download & Update")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { message = null; browse(rel.page) }) {
                            Text(desktopString("ui.about.open_release_page"))
                        }
                        TextButton(onClick = { message = null; releaseFound = null }) {
                            Text(desktopString("ui.common.close"))
                        }
                    }
                },
            )
        } else {
            DesktopMessageDialog(title, text, { message = null; releaseFound = null },
                confirmKey = if (rel == null) "ui.common.ok" else "ui.about.open_release_page",
                onConfirm = rel?.let { r -> { message = null; releaseFound = null; browse(r.page) } })
        }
    }

    updateProgress?.let { state ->
        DesktopSelfUpdateDialog(
            state = state,
            onCancel = {
                updateJob?.cancel()
                updateProgress = null
            },
            onInstallNow = { zipFile, portableDir ->
                DesktopSelfUpdater.launchUpdaterAndExit(zipFile, portableDir, onExit)
                    .onFailure { err -> updateProgress = SelfUpdateProgress.Failed("启动更新脚本失败：${err.message}") }
            },
            onOpenFolder = { file ->
                runCatching { java.awt.Desktop.getDesktop().open(file.parentFile ?: file) }
                updateProgress = null
            },
            onDismiss = { updateProgress = null },
        )
    }

    if (showSponsors) DesktopTextDialog(aboutSponsorString("sponsors_title"),
        aboutSponsorRows().joinToString("\n") { (name, amount) -> "$name  ·  $amount" } + "\n\n" + aboutSponsorString("sponsors_note"),
        onDismiss = { showSponsors = false })
}

@Composable
internal fun DesktopSelfUpdateDialog(
    state: SelfUpdateProgress,
    onCancel: () -> Unit,
    onInstallNow: (java.io.File, java.io.File) -> Unit,
    onOpenFolder: (java.io.File) -> Unit,
    onDismiss: () -> Unit,
) {
    val zh = melox.settings.MeloXAppLanguage.locale.language == "zh"
    AlertDialog(
        onDismissRequest = { if (state is SelfUpdateProgress.Failed || state is SelfUpdateProgress.DownloadedOnly) onDismiss() },
        title = {
            Text(
                when (state) {
                    is SelfUpdateProgress.Downloading -> if (zh) "正在下载更新包" else "Downloading Update"
                    SelfUpdateProgress.Verifying -> if (zh) "正在校验完整性" else "Verifying Archive"
                    is SelfUpdateProgress.ReadyToInstall -> if (zh) "更新包已就绪" else "Update Ready"
                    is SelfUpdateProgress.DownloadedOnly -> if (zh) "更新包已下载" else "Update Downloaded"
                    is SelfUpdateProgress.Failed -> if (zh) "自动更新失败" else "Update Failed"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (state) {
                    is SelfUpdateProgress.Downloading -> {
                        val mbDone = "%.1f MB".format(state.receivedBytes / (1024.0 * 1024.0))
                        val desc = if (state.totalBytes > 0L) {
                            val mbTotal = "%.1f MB".format(state.totalBytes / (1024.0 * 1024.0))
                            val pct = ((state.fraction ?: 0f) * 100).toInt()
                            "加速源：${state.sourceLabel} · $mbDone / $mbTotal ($pct%)"
                        } else {
                            "加速源：${state.sourceLabel} · 已下载 $mbDone"
                        }
                        Text(desc)
                        if (state.fraction != null) {
                            LinearProgressIndicator(progress = { state.fraction ?: 0f }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    SelfUpdateProgress.Verifying -> {
                        Text(if (zh) "正在校验 SHA-256 与压缩包结构，请稍候…" else "Verifying SHA-256 and archive integrity…")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is SelfUpdateProgress.ReadyToInstall -> {
                        Text(
                            if (zh) "更新包已下载并校验通过！点击“立即重启更新”后，软件会自动退出、覆盖更新程序文件并重新启动（你的账号、歌单与设置均保存在 .melox 目录，不会丢失）。"
                            else "Update verified! Click Restart & Update to apply the new files and relaunch (user data in .melox is preserved).",
                        )
                    }
                    is SelfUpdateProgress.DownloadedOnly -> {
                        Text(
                            if (zh) "更新包已下载至：\n${state.zipFile.absolutePath}\n\n当前运行于开发/非便携目录，请解压覆盖便携版程序文件夹即可。"
                            else "Downloaded to:\n${state.zipFile.absolutePath}",
                        )
                    }
                    is SelfUpdateProgress.Failed -> Text(state.message)
                }
            }
        },
        confirmButton = {
            when (state) {
                is SelfUpdateProgress.ReadyToInstall -> TextButton(onClick = { onInstallNow(state.zipFile, state.portableDir) }) {
                    Text(if (zh) "立即重启更新" else "Restart & Update")
                }
                is SelfUpdateProgress.DownloadedOnly -> TextButton(onClick = { onOpenFolder(state.zipFile) }) {
                    Text(if (zh) "打开所在文件夹" else "Open Folder")
                }
                is SelfUpdateProgress.Failed -> TextButton(onClick = onDismiss) {
                    Text(desktopString("ui.common.ok"))
                }
                else -> {}
            }
        },
        dismissButton = {
            when (state) {
                is SelfUpdateProgress.Downloading, SelfUpdateProgress.Verifying -> TextButton(onClick = onCancel) {
                    Text(if (zh) "取消" else "Cancel")
                }
                is SelfUpdateProgress.ReadyToInstall, is SelfUpdateProgress.DownloadedOnly -> TextButton(onClick = onDismiss) {
                    Text(if (zh) "稍后" else "Later")
                }
                is SelfUpdateProgress.Failed -> {}
            }
        },
    )
}

/** Project-reference links are real upstream documents, with offline bundled GPLv3 & third-party notices. */
@Composable
internal fun MeloXDesktopProjectLicenses() {
    var error by remember { mutableStateOf<String?>(null) }
    var selectedDocument by remember { mutableStateOf<Int?>(null) }
    val documents = listOf(
        Triple("melox", "MeloX (GPLv3)", "https://github.com/c885204484-lang/Melox-win-/blob/main/LICENSE"),
        Triple("yesplaymusic", "YesPlayMusic", "https://github.com/qier222/YesPlayMusic/blob/main/LICENSE"),
        Triple("netease_api", desktopString("ui.legal.netease_audio_fingerprint"), "https://github.com/neteasecloudmusicapienhanced/api-enhanced"),
        Triple("pv_tool", "PV Tool", "https://github.com/DanteAlighieri13210914/pv-tool"),
        Triple("source_han_serif", "Source Han Serif CN", "https://openfontlicense.org/open-font-license-official-text/"),
        Triple("beatnet", "BeatNet", "https://github.com/mjhydri/BeatNet"))
    fun open(url: String) { runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }.onFailure { error = it.message ?: desktopString("ui.error.unknown") } }
    if (selectedDocument != null) {
        val (key, _, url) = documents[requireNotNull(selectedDocument)]
        val resourcePaths = when (key) {
            "melox" -> listOf("/legal/THIRD_PARTY_NOTICES.txt", "/legal/GPL-3.0-LICENSE.txt")
            "netease_api" -> listOf("/parity/legal/NeteaseAudioFingerprint-NOTICE.txt", "/parity/legal/NeteaseAPI-LICENSE.txt")
            "beatnet" -> listOf("/parity/legal/BeatNet-NOTICE.md")
            else -> emptyList()
        }
        val contents = resourcePaths.mapNotNull { path -> object {}.javaClass.getResourceAsStream(path)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                DesktopDialogButton("ui.common.back", tag = "desktop-legal-back") { selectedDocument = null }
                Text(desktopString("ui.legal.document.$key.title"), Modifier.weight(1f).padding(horizontal = 12.dp), fontWeight = FontWeight.SemiBold)
                DesktopDialogButton("ui.legal.view_source") { open(url) }
            }
            SelectionContainer(Modifier.fillMaxSize().desktopVerticalScroll().padding(24.dp)) { Text(contents.takeIf { it.isNotEmpty() }?.joinToString("\n\n──────────\n\n") ?: desktopString("ui.legal.document.$key.fallback")) }
        }
    } else {
    Column(Modifier.fillMaxSize().desktopVerticalScroll().padding(24.dp).testTag("desktop-project-licenses"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(desktopString("ui.legal.section.important"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(desktopString("ui.legal.pv_tool.noncommercial.title"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
        Text(desktopString("ui.legal.pv_tool.noncommercial.message"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(desktopString("ui.legal.pv_tool.gpl_notice"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(desktopString("ui.legal.section.licenses"), fontWeight = FontWeight.SemiBold)
        documents.forEachIndexed { index, (_, title, _) ->
            DesktopSettingsButton(title, Modifier.testTag("desktop-legal-document:$index")) { selectedDocument = index }
        }
        Text(desktopString("ui.legal.section.references"), fontWeight = FontWeight.SemiBold)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            DesktopSettingsButton("MeloX-Third/MeloX-Windows (GPLv3 Upstream)") { open("https://github.com/MeloX-Third/MeloX-Windows") }
            Text("本二开仓库（c885204484-lang/Melox-win-）的直接上游项目，继续遵循 GPLv3 开源协议。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            DesktopSettingsButton("FFmpeg (GPLv3)") { open("https://ffmpeg.org/") }
            Text("随应用分发的音频解码组件，遵循 GPLv3 协议。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        listOf("jayfunc/BetterLyrics" to "better_lyrics", "WXRIW/Lyricify-Lyrics-Helper" to "lyricify", "qier222/YesPlayMusic" to "yesplaymusic",
            "neteasecloudmusicapienhanced/api-enhanced" to "netease_api", "DanteAlighieri13210914/pv-tool" to "pv_tool", "mjhydri/BeatNet" to "beatnet").forEach { (project, key) ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { DesktopSettingsButton(project) { open("https://github.com/$project") }; Text(desktopString("ui.legal.reference.$key"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(desktopString("ui.legal.references.footer"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(desktopString("ui.legal.section.disclaimer"), fontWeight = FontWeight.SemiBold)
        Text(desktopString("ui.legal.unofficial_disclaimer"), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    }
    error?.let { DesktopMessageDialog("ui.library.error.title", it, { error = null }) }
}
