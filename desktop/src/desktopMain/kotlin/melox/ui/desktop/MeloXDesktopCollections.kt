package melox.ui.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.capsule.ContinuousRoundedRectangle
import melox.library.MeloXCollectionFolder
import melox.library.MeloXCollectionsStore
import melox.library.MeloXSavedPlaylist
import melox.model.SearchSong
import melox.music.model.MusicTrack
import melox.music.provider.MeloXLegacyUiBridge
import melox.playback.MeloXPlaybackOutput
import melox.playback.PlaybackCommands
import melox.playback.ProviderPlaybackCommands
import melox.settings.MeloXAppLanguage
import melox.settings.MeloXSettingsRuntime
import melox.ui.foundation.MeloXSymbol
import melox.ui.foundation.MeloXSymbolIcon
import melox.ui.input.BasicTextField
import melox.ui.navigation.MeloXCollectionLaunchBus
import melox.ui.navigation.MeloXCollectionTarget
import melox.ui.screens.MeloXBrowseArtworkImage
import melox.ui.theme.MeloXColors
import melox.ui.theme.MeloXDesktopDisplayFontFamily
import melox.ui.theme.MeloXDesktopTextFontFamily
import kotlin.math.floor

internal fun collectionUiText(zh: String, en: String): String =
    if (MeloXAppLanguage.locale.language == "zh") zh else en

/** Crisp 2×2 collage or single artwork tile for user-created folders ("收藏夹"). */
@Composable
internal fun DesktopCollectionFolderArtwork(
    folder: MeloXCollectionFolder,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
) {
    val shape = remember(cornerRadius) { ContinuousRoundedRectangle(cornerRadius) }
    val urls = folder.collageUrls
    val accent = MeloXColors.appleAccent()
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(shape)
            .border(0.5.dp, colors.onSurface.copy(alpha = 0.10f), shape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            urls.size >= 4 -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    MeloXBrowseArtworkImage(urls[0], colors.surfaceVariant, Modifier.weight(1f).fillMaxHeight())
                    MeloXBrowseArtworkImage(urls[1], colors.surfaceVariant, Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    MeloXBrowseArtworkImage(urls[2], colors.surfaceVariant, Modifier.weight(1f).fillMaxHeight())
                    MeloXBrowseArtworkImage(urls[3], colors.surfaceVariant, Modifier.weight(1f).fillMaxHeight())
                }
            }
            urls.isNotEmpty() -> MeloXBrowseArtworkImage(urls.first(), colors.surfaceVariant, Modifier.fillMaxSize())
            else -> Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(
                        listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.10f), colors.surfaceVariant),
                    ),
                ),
                contentAlignment = Alignment.Center,
            ) {
                MeloXSymbolIcon(MeloXSymbol.Library, size = 34, color = accent.copy(alpha = 0.85f))
            }
        }
    }
}

/** macOS 27 modal dialog to create a new collection folder ("新建收藏夹"). */
@Composable
internal fun DesktopCreateCollectionFolderDialog(
    initialTrack: MusicTrack? = null,
    onDismiss: () -> Unit,
    onCreated: (MeloXCollectionFolder) -> Unit = {},
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val dialogShape = ContinuousRoundedRectangle(18.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(420.dp).testTag("desktop-folder-create-dialog"),
            shape = dialogShape,
            color = colors.surface,
            shadowElevation = 24.dp,
            border = BorderStroke(0.5.dp, colors.onSurface.copy(alpha = 0.14f)),
        ) {
            CompositionLocalProvider(
                LocalTextStyle provides TextStyle(fontFamily = MeloXDesktopTextFontFamily, color = colors.onSurface, fontSize = 13.sp),
            ) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier.size(32.dp).clip(ContinuousRoundedRectangle(9.dp)).background(accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            MeloXSymbolIcon(MeloXSymbol.Plus, size = 15, weight = FontWeight.Bold, color = accent)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                collectionUiText("新建收藏夹", "New Collection"),
                                fontFamily = MeloXDesktopDisplayFontFamily,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            if (initialTrack != null) {
                                Text(
                                    collectionUiText("创建后将自动加入「${initialTrack.title}」", "Will add \"${initialTrack.title}\""),
                                    fontSize = 11.5.sp,
                                    color = colors.onSurface.copy(alpha = 0.58f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Column(
                        Modifier
                            .clip(ContinuousRoundedRectangle(12.dp))
                            .background(colors.onSurface.copy(alpha = 0.045f))
                            .border(0.5.dp, colors.onSurface.copy(alpha = 0.10f), ContinuousRoundedRectangle(12.dp))
                            .padding(horizontal = 14.dp),
                    ) {
                        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(collectionUiText("名称", "Name"), color = colors.onSurface.copy(alpha = 0.7f), fontWeight = FontWeight.Medium)
                            BasicTextField(
                                value = name,
                                onValueChange = { name = it; error = null },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(color = colors.onSurface),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(accent),
                                modifier = Modifier.weight(1f).testTag("desktop-folder-create-name"),
                                decorationBox = { inner ->
                                    Box {
                                        if (name.isEmpty()) Text(
                                            collectionUiText("例如：通勤必听、深夜歌单", "e.g. Late Night, Favorites"),
                                            color = colors.onSurface.copy(alpha = 0.36f),
                                        )
                                        inner()
                                    }
                                },
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = colors.onSurface.copy(alpha = 0.08f))
                        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(collectionUiText("简介", "Notes"), color = colors.onSurface.copy(alpha = 0.7f), fontWeight = FontWeight.Medium)
                            BasicTextField(
                                value = description,
                                onValueChange = { description = it },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(color = colors.onSurface),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(accent),
                                modifier = Modifier.weight(1f).testTag("desktop-folder-create-desc"),
                                decorationBox = { inner ->
                                    Box {
                                        if (description.isEmpty()) Text(
                                            collectionUiText("可选描述", "Optional description"),
                                            color = colors.onSurface.copy(alpha = 0.36f),
                                        )
                                        inner()
                                    }
                                },
                            )
                        }
                    }
                    error?.let { Text(it, color = colors.error, fontSize = 12.sp) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        MacOS27PillButton(
                            label = desktopString("ui.common.cancel"),
                            tag = "desktop-folder-create-cancel",
                            onClick = onDismiss,
                        )
                        MacOS27PillButton(
                            label = collectionUiText("创建", "Create"),
                            tag = "desktop-folder-create-confirm",
                            prominent = true,
                            enabled = name.isNotBlank(),
                            onClick = {
                                runCatching { MeloXCollectionsStore.createFolder(name, description, initialTrack) }
                                    .onSuccess { folder -> onCreated(folder); onDismiss() }
                                    .onFailure { failure -> error = failure.message }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** macOS 27 modal dialog to rename a collection folder. */
@Composable
internal fun DesktopRenameCollectionFolderDialog(
    folder: MeloXCollectionFolder,
    onDismiss: () -> Unit,
) {
    var name by remember(folder.id) { mutableStateOf(folder.name) }
    var description by remember(folder.id) { mutableStateOf(folder.description) }
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val dialogShape = ContinuousRoundedRectangle(18.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(400.dp).testTag("desktop-folder-rename-dialog"),
            shape = dialogShape,
            color = colors.surface,
            shadowElevation = 24.dp,
            border = BorderStroke(0.5.dp, colors.onSurface.copy(alpha = 0.14f)),
        ) {
            CompositionLocalProvider(
                LocalTextStyle provides TextStyle(fontFamily = MeloXDesktopTextFontFamily, color = colors.onSurface, fontSize = 13.sp),
            ) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        collectionUiText("编辑收藏夹", "Edit Collection"),
                        fontFamily = MeloXDesktopDisplayFontFamily,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Column(
                        Modifier
                            .clip(ContinuousRoundedRectangle(12.dp))
                            .background(colors.onSurface.copy(alpha = 0.045f))
                            .border(0.5.dp, colors.onSurface.copy(alpha = 0.10f), ContinuousRoundedRectangle(12.dp))
                            .padding(horizontal = 14.dp),
                    ) {
                        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(collectionUiText("名称", "Name"), color = colors.onSurface.copy(alpha = 0.7f), fontWeight = FontWeight.Medium)
                            BasicTextField(
                                value = name,
                                onValueChange = { name = it },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(color = colors.onSurface),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(accent),
                                modifier = Modifier.weight(1f).testTag("desktop-folder-rename-name"),
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = colors.onSurface.copy(alpha = 0.08f))
                        Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(collectionUiText("简介", "Notes"), color = colors.onSurface.copy(alpha = 0.7f), fontWeight = FontWeight.Medium)
                            BasicTextField(
                                value = description,
                                onValueChange = { description = it },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(color = colors.onSurface),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(accent),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        MacOS27PillButton(desktopString("ui.common.cancel"), "desktop-folder-rename-cancel", onClick = onDismiss)
                        MacOS27PillButton(
                            collectionUiText("保存", "Save"),
                            "desktop-folder-rename-confirm",
                            prominent = true,
                            enabled = name.isNotBlank(),
                        ) {
                            MeloXCollectionsStore.renameFolder(folder.id, name, description)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }
}

/** macOS 27 confirmation dialog to delete a collection folder ("删除收藏夹"). */
@Composable
internal fun DesktopDeleteCollectionFolderDialog(
    folder: MeloXCollectionFolder,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val dialogShape = ContinuousRoundedRectangle(18.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(380.dp).testTag("desktop-folder-delete-dialog"),
            shape = dialogShape,
            color = colors.surface,
            shadowElevation = 24.dp,
            border = BorderStroke(0.5.dp, colors.onSurface.copy(alpha = 0.14f)),
        ) {
            CompositionLocalProvider(
                LocalTextStyle provides TextStyle(fontFamily = MeloXDesktopTextFontFamily, color = colors.onSurface, fontSize = 13.sp),
            ) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        collectionUiText("删除收藏夹", "Delete Collection"),
                        fontFamily = MeloXDesktopDisplayFontFamily,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        collectionUiText(
                            "确定要删除收藏夹「${folder.name}」（共 ${folder.tracks.size} 首歌曲）吗？此操作无法撤销。",
                            "Delete \"${folder.name}\" (${folder.tracks.size} songs)? This action cannot be undone.",
                        ),
                        color = colors.onSurface.copy(alpha = 0.72f),
                        lineHeight = 19.sp,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                        MacOS27PillButton(desktopString("ui.common.cancel"), "desktop-folder-delete-cancel", onClick = onDismiss)
                        MacOS27PillButton(
                            collectionUiText("删除", "Delete"),
                            "desktop-folder-delete-confirm",
                            prominent = true,
                            onClick = {
                                MeloXCollectionsStore.deleteFolder(folder.id)
                                onDeleted()
                                onDismiss()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MacOS27PillButton(
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    symbol: MeloXSymbol? = null,
    prominent: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = CircleShape
    val bg = when {
        prominent && enabled -> if (hovered) accent.copy(alpha = 0.90f) else accent
        prominent -> accent.copy(alpha = 0.35f)
        hovered && enabled -> colors.onSurface.copy(alpha = 0.11f)
        else -> colors.onSurface.copy(alpha = 0.065f)
    }
    val fg = when {
        prominent -> Color.White.copy(alpha = if (enabled) 1f else 0.72f)
        else -> colors.onSurface.copy(alpha = if (enabled) 0.92f else 0.38f)
    }
    Row(
        modifier
            .height(32.dp)
            .clip(shape)
            .background(bg)
            .border(0.5.dp, if (prominent) Color.White.copy(alpha = 0.16f) else colors.onSurface.copy(alpha = 0.12f), shape)
            .hoverable(interaction)
            .testTag(tag)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (symbol != null) MeloXSymbolIcon(symbol, size = 12, weight = FontWeight.SemiBold, color = fg)
        Text(label, fontFamily = MeloXDesktopTextFontFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

/** Detail page for a user-created collection folder ("收藏夹"). */
@Composable
internal fun MeloXDesktopFavoriteFolderDetail(folderId: String, onBack: () -> Unit) {
    val snapshot by MeloXCollectionsStore.snapshot.collectAsState()
    val folder = snapshot.folders.firstOrNull { it.id == folderId }
    if (folder == null) {
        LaunchedEffect(folderId) { onBack() }
        return
    }
    val queue by PlaybackCommands.queue.collectAsState()
    val playback by MeloXPlaybackOutput.state.collectAsState()
    val playingId = queue.songs.getOrNull(queue.index)?.id
    var filter by remember(folderId) { mutableStateOf("") }
    var actionSong by remember(folderId) { mutableStateOf<SearchSong?>(null) }
    var menuAnchor by remember(folderId) { mutableStateOf<IntOffset?>(null) }
    var renaming by remember(folderId) { mutableStateOf(false) }
    var deleting by remember(folderId) { mutableStateOf(false) }

    val allSongs = remember(folder.tracks) { folder.tracks.map(MeloXLegacyUiBridge::track) }
    val filtered = remember(allSongs, filter) {
        val q = filter.trim()
        if (q.isBlank()) allSongs else allSongs.filter {
            it.name.contains(q, true) || it.artists.contains(q, true) || it.album.contains(q, true)
        }
    }

    MeloXDesktopCollectionDetail(
        kind = collectionUiText("收藏夹", "COLLECTION"),
        title = folder.name,
        subtitle = collectionUiText("MeloX 本地收藏夹", "MeloX Collection"),
        metadata = collectionUiText("${folder.tracks.size} 首歌曲", "${folder.tracks.size} songs"),
        description = folder.description.takeIf(String::isNotBlank),
        artworkUrl = folder.coverUrl,
        songs = filtered,
        hasSongs = folder.tracks.isNotEmpty(),
        loading = false,
        error = null,
        playingId = playingId,
        isPlaying = playback.isPlaying,
        onBack = onBack,
        onPlayAll = {
            folder.tracks.firstOrNull()?.let { ProviderPlaybackCommands.playQueue(folder.tracks, it.id) }
        },
        onShuffle = {
            val shuffled = folder.tracks.shuffled()
            shuffled.firstOrNull()?.let { ProviderPlaybackCommands.playQueue(shuffled, it.id) }
        },
        filter = filter,
        onFilterChange = { filter = it },
        onRetry = {},
        onSong = { song ->
            val target = song.providerTrack
            if (target != null) ProviderPlaybackCommands.playQueue(folder.tracks, target.id)
            else PlaybackCommands.playQueue(allSongs, song.id)
        },
        onMore = { song -> actionSong = song },
        onMenuAnchor = { menuAnchor = it },
        tag = "desktop-favorite-folder:$folderId",
        collectionActions = { close ->
            DropdownMenuItem(
                text = { Text(collectionUiText("编辑收藏夹", "Edit Collection")) },
                leadingIcon = { MeloXSymbolIcon(MeloXSymbol.Info, size = 13) },
                modifier = Modifier.testTag("desktop-folder-action-rename"),
                onClick = { close(); renaming = true },
            )
            DropdownMenuItem(
                text = { Text(collectionUiText("删除收藏夹", "Delete Collection"), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { MeloXSymbolIcon(MeloXSymbol.Trash, size = 13, color = MaterialTheme.colorScheme.error) },
                modifier = Modifier.testTag("desktop-folder-action-delete"),
                onClick = { close(); deleting = true },
            )
        },
        toolbarAccessory = {
            MacOS27PillButton(
                label = collectionUiText("删除", "Delete"),
                symbol = MeloXSymbol.Trash,
                tag = "desktop-folder-toolbar-delete",
                onClick = { deleting = true },
            )
        },
        emptyContent = if (folder.tracks.isEmpty()) {
            {
                DesktopCollectionEmptyState(
                    symbol = MeloXSymbol.Library,
                    title = collectionUiText("收藏夹还是空的", "This Collection Is Empty"),
                    message = collectionUiText(
                        "在任意歌单或搜索结果中点击歌曲右侧的「···」即可加入此收藏夹。",
                        "Open the menu on any song to add it to this collection.",
                    ),
                    actionLabel = collectionUiText("返回浏览音乐", "Back to Browse"),
                    onAction = onBack,
                )
            }
        } else null,
    )

    actionSong?.let { song ->
        MeloXDesktopSongMenu(
            song = song,
            onDismiss = { actionSong = null },
            anchor = menuAnchor,
            sourceFolderId = folder.id,
        )
    }
    if (renaming) DesktopRenameCollectionFolderDialog(folder) { renaming = false }
    if (deleting) DesktopDeleteCollectionFolderDialog(folder, onDismiss = { deleting = false }, onDeleted = onBack)
}

/** Detail page for cross-source favorited single tracks ("收藏单曲"). */
@Composable
internal fun MeloXDesktopFavoriteSongsDetail(onBack: () -> Unit) {
    val snapshot by MeloXCollectionsStore.snapshot.collectAsState()
    val tracks = snapshot.favoriteTracks
    val queue by PlaybackCommands.queue.collectAsState()
    val playback by MeloXPlaybackOutput.state.collectAsState()
    val playingId = queue.songs.getOrNull(queue.index)?.id
    var filter by remember { mutableStateOf("") }
    var actionSong by remember { mutableStateOf<SearchSong?>(null) }
    var menuAnchor by remember { mutableStateOf<IntOffset?>(null) }

    val allSongs = remember(tracks) { tracks.map(MeloXLegacyUiBridge::track) }
    val filtered = remember(allSongs, filter) {
        val q = filter.trim()
        if (q.isBlank()) allSongs else allSongs.filter {
            it.name.contains(q, true) || it.artists.contains(q, true) || it.album.contains(q, true)
        }
    }

    MeloXDesktopCollectionDetail(
        kind = collectionUiText("音乐库", "LIBRARY"),
        title = collectionUiText("收藏单曲", "Favorite Songs"),
        subtitle = collectionUiText("跨音源收藏的喜爱的歌曲", "Liked tracks across all music sources"),
        metadata = collectionUiText("${tracks.size} 首歌曲", "${tracks.size} songs"),
        description = null,
        artworkUrl = tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
        songs = filtered,
        hasSongs = tracks.isNotEmpty(),
        loading = false,
        error = null,
        playingId = playingId,
        isPlaying = playback.isPlaying,
        onBack = onBack,
        onPlayAll = {
            tracks.firstOrNull()?.let { ProviderPlaybackCommands.playQueue(tracks, it.id) }
        },
        onShuffle = {
            val shuffled = tracks.shuffled()
            shuffled.firstOrNull()?.let { ProviderPlaybackCommands.playQueue(shuffled, it.id) }
        },
        filter = filter,
        onFilterChange = { filter = it },
        onRetry = {},
        onSong = { song ->
            val target = song.providerTrack
            if (target != null) ProviderPlaybackCommands.playQueue(tracks, target.id)
            else PlaybackCommands.playQueue(allSongs, song.id)
        },
        onMore = { song -> actionSong = song },
        onMenuAnchor = { menuAnchor = it },
        tag = "desktop-favorite-songs",
        emptyContent = if (tracks.isEmpty()) {
            {
                DesktopCollectionEmptyState(
                    symbol = MeloXSymbol.Heart,
                    title = collectionUiText("还没有收藏的单曲", "No Favorite Songs Yet"),
                    message = collectionUiText(
                        "点击任意歌曲右侧或底部播放条的爱心，即可跨音源收藏单曲。",
                        "Tap the heart on any track or the player bar to save songs across all sources.",
                    ),
                    actionLabel = collectionUiText("返回浏览音乐", "Back to Browse"),
                    onAction = onBack,
                )
            }
        } else null,
    )

    actionSong?.let { song ->
        MeloXDesktopSongMenu(song = song, onDismiss = { actionSong = null }, anchor = menuAnchor)
    }
}

/** Dedicated view for bookmarked/collected homepage recommended playlists ("收藏的歌单"). */
@Composable
internal fun MeloXDesktopSavedPlaylistsView(onBack: () -> Unit) {
    val snapshot by MeloXCollectionsStore.snapshot.collectAsState()
    val saved = snapshot.favoritePlaylists
    var filter by remember { mutableStateOf("") }
    val filtered = remember(saved, filter) {
        val q = filter.trim()
        if (q.isBlank()) saved else saved.filter {
            it.title.contains(q, ignoreCase = true) || it.creatorName.contains(q, ignoreCase = true)
        }
    }
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val backInteraction = remember { MutableInteractionSource() }
    val backHovered by backInteraction.collectIsHoveredAsState()
    CompositionLocalProvider(
        LocalTextStyle provides TextStyle(fontFamily = MeloXDesktopTextFontFamily, color = colors.onSurface, fontSize = 13.sp),
    ) {
        Column(Modifier.fillMaxSize().background(colors.background).testTag("desktop-saved-playlists")) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = if (backHovered) 0.12f else 0.055f))
                        .border(0.5.dp, colors.onSurface.copy(alpha = if (backHovered) 0.22f else 0.12f), CircleShape)
                        .hoverable(backInteraction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .testTag("desktop-saved-playlists-back")
                        .semantics { contentDescription = desktopString("ui.common.back") }
                        .clickable(role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    MeloXSymbolIcon(MeloXSymbol.ChevronLeft, size = 13, color = colors.onSurface)
                }
                Text(
                    collectionUiText("收藏的推荐歌单", "Saved Playlists"),
                    fontFamily = MeloXDesktopDisplayFontFamily,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (saved.size > 6 || filter.isNotEmpty()) {
                    Row(
                        Modifier
                            .width(210.dp)
                            .height(30.dp)
                            .clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = 0.06f))
                            .border(0.5.dp, colors.onSurface.copy(alpha = 0.12f), CircleShape)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MeloXSymbolIcon(MeloXSymbol.Search, size = 12, color = colors.onSurface.copy(alpha = 0.52f))
                        BasicTextField(
                            value = filter,
                            onValueChange = { filter = it },
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp, color = colors.onSurface),
                            cursorBrush = SolidColor(accent),
                            modifier = Modifier.weight(1f).testTag("desktop-saved-playlists-filter"),
                            decorationBox = { inner ->
                                Box {
                                    if (filter.isEmpty()) Text(
                                        collectionUiText("筛选已收藏歌单", "Filter saved playlists"),
                                        fontSize = 12.sp,
                                        color = colors.onSurface.copy(alpha = 0.42f),
                                    )
                                    inner()
                                }
                            },
                        )
                    }
                }
                Text(
                    collectionUiText("共 ${filtered.size} 个歌单", "${filtered.size} playlists"),
                    fontSize = 12.sp,
                    color = colors.onSurface.copy(alpha = 0.55f),
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.onSurface.copy(alpha = 0.08f))
            Column(Modifier.weight(1f).fillMaxWidth().desktopVerticalScroll().padding(horizontal = 38.dp, vertical = 26.dp)) {
                if (filtered.isEmpty()) {
                    DesktopCollectionEmptyState(
                        symbol = MeloXSymbol.Heart,
                        title = if (saved.isEmpty()) collectionUiText("还没有收藏歌单", "No Saved Playlists Yet")
                        else collectionUiText("未找到匹配的歌单", "No Matching Playlists"),
                        message = if (saved.isEmpty()) collectionUiText("在首页或歌单详情页点击爱心即可收藏喜欢的推荐歌单。", "Tap the heart on any Home playlist to save it here.")
                        else collectionUiText("试试更换关键词，或清空筛选框查看全部已收藏歌单。", "Try a different keyword or clear the filter."),
                        actionLabel = if (saved.isEmpty()) collectionUiText("返回浏览音乐", "Back to Browse") else collectionUiText("清空筛选", "Clear Filter"),
                        onAction = if (saved.isEmpty()) onBack else { { filter = "" } },
                    )
                } else {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val count = floor((maxWidth.value + 20) / 172).toInt().coerceAtLeast(1)
                        val width = ((maxWidth.value - (count - 1) * 20) / count).coerceAtMost(212f).dp
                        Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
                            filtered.chunked(count).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                    row.forEach { item ->
                                        DesktopHomeMediaCard(
                                            title = item.title,
                                            subtitle = item.creatorName.ifBlank { item.sourceId },
                                            artwork = item.artworkUrl,
                                            width = width,
                                            tag = "desktop-saved-playlist:${item.key}",
                                            playCount = item.playCount,
                                            isFavorited = true,
                                            onToggleFavorite = { MeloXCollectionsStore.removeFavoritePlaylist(item.key) },
                                            onOpen = {
                                                MeloXCollectionLaunchBus.open(MeloXCollectionTarget.ProviderPlaylist(item.toNeteasePlaylistSummary()))
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(104.dp))
            }
        }
    }
}

@Composable
private fun DesktopCollectionEmptyState(
    symbol: MeloXSymbol,
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val cardShape = ContinuousRoundedRectangle(16.dp)
    Box(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(colors.onSurface.copy(alpha = 0.035f))
                .border(0.5.dp, colors.onSurface.copy(alpha = 0.09f), cardShape)
                .padding(horizontal = 28.dp, vertical = 32.dp)
                .testTag("desktop-collection-empty-state"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MeloXSymbolIcon(symbol, size = 22, color = accent)
            }
            Text(title, fontFamily = MeloXDesktopDisplayFontFamily, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                message,
                fontSize = 13.sp,
                color = colors.onSurface.copy(alpha = 0.60f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(2.dp))
            MacOS27PillButton(
                label = actionLabel,
                tag = "desktop-collection-empty-action",
                prominent = true,
                onClick = onAction,
            )
        }
    }
}

/**
 * macOS 27 Collections overview embedded in Library pages:
 * displays quick-access tiles for Liked Songs, Saved Recommended Playlists, and all User Folders
 * with inline Create and Delete actions.
 */
@Composable
internal fun DesktopCollectionsOverviewSection(
    onCreateFolder: () -> Unit,
    onOpenSavedPlaylist: (MeloXSavedPlaylist) -> Unit,
) {
    val snapshot by MeloXCollectionsStore.snapshot.collectAsState()
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    var pendingDelete by remember { mutableStateOf<MeloXCollectionFolder?>(null) }

    Column(Modifier.fillMaxWidth().testTag("desktop-collections-overview"), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                collectionUiText("我的收藏夹与收藏", "My Collections & Favorites"),
                fontFamily = MeloXDesktopDisplayFontFamily,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            MacOS27PillButton(
                label = collectionUiText("新建收藏夹", "New Collection"),
                symbol = MeloXSymbol.Plus,
                tag = "desktop-collections-create",
                prominent = true,
                onClick = onCreateFolder,
            )
        }

        // Quick-access macOS 27 tiles: Liked Single Tracks + Saved Recommended Playlists
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CollectionQuickTile(
                title = collectionUiText("收藏单曲", "Favorite Songs"),
                subtitle = collectionUiText("${snapshot.favoriteTracks.size} 首单曲", "${snapshot.favoriteTracks.size} tracks"),
                symbol = MeloXSymbol.HeartFill,
                gradient = listOf(accent, Color(0xFFFF6482)),
                tag = "desktop-collections-liked-songs",
                modifier = Modifier.weight(1f),
            ) { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.FavoriteSongs) }

            CollectionQuickTile(
                title = collectionUiText("收藏的推荐歌单", "Saved Playlists"),
                subtitle = collectionUiText("${snapshot.favoritePlaylists.size} 个歌单", "${snapshot.favoritePlaylists.size} playlists"),
                symbol = MeloXSymbol.StarFill,
                gradient = listOf(Color(0xFF5E5CE6), Color(0xFFBF5AF2)),
                tag = "desktop-collections-saved-playlists",
                modifier = Modifier.weight(1f),
            ) { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.SavedPlaylists) }
        }

        // User-created folders grid
        if (snapshot.folders.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val count = floor((maxWidth.value + 20) / 172).toInt().coerceAtLeast(1)
                val width = ((maxWidth.value - (count - 1) * 20) / count).coerceAtMost(205f).dp
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    snapshot.folders.chunked(count).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            row.forEach { folder ->
                                DesktopFolderCard(
                                    folder = folder,
                                    width = width,
                                    onOpen = { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.FavoriteFolder(folder.id)) },
                                    onDelete = { pendingDelete = folder },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Inline preview strip of bookmarked homepage playlists (if any)
        if (snapshot.favoritePlaylists.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        collectionUiText("已收藏的推荐歌单", "Collected Playlists"),
                        fontFamily = MeloXDesktopDisplayFontFamily,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        collectionUiText("查看全部", "See All"),
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable(role = Role.Button) {
                            MeloXCollectionLaunchBus.open(MeloXCollectionTarget.SavedPlaylists)
                        },
                    )
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val count = floor((maxWidth.value + 20) / 172).toInt().coerceAtLeast(1)
                    val width = ((maxWidth.value - (count - 1) * 20) / count).coerceAtMost(205f).dp
                    val visible = snapshot.favoritePlaylists.take(count)
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        visible.forEach { saved ->
                            DesktopHomeMediaCard(
                                title = saved.title,
                                subtitle = saved.creatorName,
                                artwork = saved.artworkUrl,
                                width = width,
                                tag = "desktop-library-saved-playlist:${saved.key}",
                                playCount = saved.playCount,
                                isFavorited = true,
                                onToggleFavorite = { MeloXCollectionsStore.removeFavoritePlaylist(saved.key) },
                                onOpen = { onOpenSavedPlaylist(saved) },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        DesktopDeleteCollectionFolderDialog(target, onDismiss = { pendingDelete = null })
    }
}

@Composable
private fun CollectionQuickTile(
    title: String,
    subtitle: String,
    symbol: MeloXSymbol,
    gradient: List<Color>,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = ContinuousRoundedRectangle(14.dp)
    Row(
        modifier
            .height(68.dp)
            .clip(shape)
            .background(colors.onSurface.copy(alpha = if (hovered) 0.085f else 0.05f))
            .border(0.5.dp, colors.onSurface.copy(alpha = if (hovered) 0.18f else 0.10f), shape)
            .hoverable(interaction)
            .testTag(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(42.dp).clip(ContinuousRoundedRectangle(10.dp)).background(Brush.linearGradient(gradient)),
            contentAlignment = Alignment.Center,
        ) {
            MeloXSymbolIcon(symbol, size = 18, weight = FontWeight.SemiBold, color = Color.White)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 12.sp, color = colors.onSurface.copy(alpha = 0.56f), maxLines = 1)
        }
        MeloXSymbolIcon(MeloXSymbol.ChevronRight, size = 11, color = colors.onSurface.copy(alpha = 0.42f))
    }
}

@Composable
private fun DesktopFolderCard(
    folder: MeloXCollectionFolder,
    width: Dp,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val duration = if (MeloXSettingsRuntime.reduceMotion) 0 else 220
    val scale by animateFloatAsState(if (hovered) 1.018f else 1f, tween(duration), label = "folder-card-hover")
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(width).hoverable(interaction), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(width)) {
            DesktopCollectionFolderArtwork(
                folder = folder,
                cornerRadius = 12.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .shadow(if (hovered) 14.dp else 4.dp, ContinuousRoundedRectangle(12.dp), ambientColor = Color.Black.copy(alpha = 0.24f))
                    .testTag("desktop-folder-card:${folder.id}")
                    .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onOpen),
            )
            androidx.compose.animation.AnimatedVisibility(
                visible = hovered,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                enter = fadeIn(tween(duration)),
                exit = fadeOut(tween(duration)),
            ) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .border(0.5.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                        .testTag("desktop-folder-delete:${folder.id}")
                        .semantics { contentDescription = collectionUiText("删除收藏夹", "Delete Collection") }
                        .clickable(role = Role.Button, onClick = onDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    MeloXSymbolIcon(MeloXSymbol.Trash, size = 13, color = Color(0xFFFF6961))
                }
            }
            if (folder.tracks.isNotEmpty()) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = hovered,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                    enter = fadeIn(tween(duration)),
                    exit = fadeOut(tween(duration)),
                ) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .shadow(8.dp, CircleShape)
                            .clip(CircleShape)
                            .background(MeloXColors.appleAccent())
                            .clickable(role = Role.Button) {
                                ProviderPlaybackCommands.playQueue(folder.tracks, folder.tracks.first().id)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        MeloXSymbolIcon(MeloXSymbol.Play, size = 15, weight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
        Text(folder.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            collectionUiText("${folder.tracks.size} 首歌曲", "${folder.tracks.size} songs"),
            fontSize = 12.sp,
            color = colors.onSurface.copy(alpha = 0.56f),
            maxLines = 1,
        )
    }
}
