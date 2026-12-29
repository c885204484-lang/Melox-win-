package melox.ui.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import melox.account.rememberNeteaseSessionStore
import melox.music.model.MusicSource
import melox.player.AudioPlayer
import melox.playback.PlaybackCommands
import melox.settings.MeloXContentLayout
import melox.settings.MeloXSettingsPreferences
import melox.settings.MeloXSettingsRuntime
import java.awt.Cursor
import kotlin.math.roundToInt
import melox.ui.foundation.MeloXSymbol
import melox.ui.foundation.MeloXSymbolIcon
import melox.ui.glass.*
import androidx.compose.ui.zIndex
import melox.ui.layout.MeloXListDetailLayout
import melox.ui.navigation.AppTab
import melox.ui.navigation.MeloXCollectionLaunchBus
import melox.ui.navigation.MeloXCollectionTarget
import melox.ui.screens.LyricsPage
import melox.ui.screens.MeloXArtworkImage
import melox.ui.screens.MeloXPlaybackArtworkImage
import melox.ui.screens.nativeCoverId
import melox.ui.theme.MeloXColors
import com.kyant.capsule.ContinuousRoundedRectangle

internal enum class DesktopInspector { Lyrics, Queue }

/** macOS 27 Apple Music metrics: edge-to-edge sidebar + floating Liquid Glass player capsule. */
internal object DesktopMetrics {
    const val Sidebar = 224
    const val SidebarDefault = 224
    const val SidebarMin = 176
    const val SidebarMax = 340
    const val Inspector = 272
    // The lyrics-pane uses a wider reading column than the queue.
    const val LyricsInspector = 368
    const val PlayerWidth = 768
    const val PlayerHeight = 58
    const val PlayerBottom = 12
}

/** The page composition stays in the same keyed slot when the UI toggle changes. */
@Composable
internal fun MeloXInterfaceLayout(
    hasMedia: Boolean,
    selectedTab: AppTab,
    source: MusicSource,
    libraryPage: String?,
    onSelect: (AppTab, String?) -> Unit,
    onAccount: () -> Unit,
    onManageSources: () -> Unit,
    onOpenMessages: () -> Unit,
    onLogin: () -> Unit,
    onExpandPlayer: () -> Unit,
    playerOpen: Boolean,
    backdrop: MeloXLayerBackdrop,
    modifier: Modifier = Modifier,
    collectionOverlay: @Composable () -> Unit = {},
    rootTabs: List<AppTab> = MeloXContentLayout.visibleTabs(source).map(AppTab::valueOf),
    content: @Composable () -> Unit,
) {
    val desktop = MeloXSettingsRuntime.desktopLayoutEnabled
    var inspector by remember { mutableStateOf<DesktopInspector?>(null) }
    var inspectorWidth by remember { mutableIntStateOf(DesktopMetrics.Inspector) }
    if (inspector != null) inspectorWidth = if (inspector == DesktopInspector.Lyrics) DesktopMetrics.LyricsInspector else DesktopMetrics.Inspector
    var soundProfileOpen by remember { mutableStateOf(false) }
    var soundProfileAnchorRoot by remember { mutableStateOf<Rect?>(null) }
    var shellOrigin by remember { mutableStateOf(Offset.Zero) }
    var accountSheet by remember { mutableStateOf(false) }
    val account = rememberNeteaseSessionStore()
    LaunchedEffect(desktop, account.cookie) { if (desktop && account.isLoggedIn) account.refreshProfile() }
    LaunchedEffect(desktop, hasMedia, playerOpen) {
        if (!desktop || !hasMedia) inspector = null
        if (!desktop || !hasMedia || playerOpen) soundProfileOpen = false
    }
    val duration = if (MeloXSettingsRuntime.reduceMotion) 0 else 280
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { shellOrigin = it.positionInRoot() },
    ) {
        Row(Modifier.fillMaxSize().testTag(if (desktop) "interface-desktop" else "interface-current")) {
            if (desktop) CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                DesktopSidebar(selectedTab, source, libraryPage, rootTabs, onSelect, account) { accountSheet = true }
            }
            key("retained-page") {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds(),
                ) {
                    // Record the active page and collection together, excluding every
                    // glass consumer. Panels must reflect the detail, not stale Home.
                    Box(Modifier.fillMaxSize().meloXRecordBackdrop(backdrop)) {
                        MeloXListDetailLayout(hasMedia, modifier) { content() }
                        if (desktop) {
                            Box(Modifier.fillMaxSize().padding(top = melox.ui.desktop.LocalMeloXCaptionInset.current)) {
                                collectionOverlay()
                            }
                        }
                    }
                    if (desktop) {
                        androidx.compose.animation.AnimatedVisibility(inspector != null && !playerOpen, Modifier.align(Alignment.CenterEnd).width(inspectorWidth.dp).fillMaxHeight()
                            .padding(top = melox.ui.desktop.LocalMeloXCaptionInset.current),
                            enter = slideInHorizontally(tween(duration)) { it } + fadeIn(tween(duration)),
                            exit = slideOutHorizontally(tween(duration)) { it } + fadeOut(tween(duration))) {
                            var retained by remember { mutableStateOf(inspector ?: DesktopInspector.Lyrics) }
                            if (inspector != null) retained = inspector!!
                            CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                                DesktopInspectorPanel(retained, inspector != null)
                            }
                        }
                        if (hasMedia && !playerOpen) {
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .padding(start = 24.dp, end = 24.dp,
                                    bottom = DesktopMetrics.PlayerBottom.dp), contentAlignment = Alignment.Center) {
                                CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                                    DesktopBottomPlayer(
                                        inspector = inspector,
                                        onInspector = { inspector = if (inspector == it) null else it },
                                        onExpand = onExpandPlayer,
                                        soundProfileVisible = soundProfileOpen,
                                        onToggleSoundProfile = { soundProfileOpen = !soundProfileOpen },
                                        onSoundProfileAnchor = { soundProfileAnchorRoot = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (desktop && hasMedia && !playerOpen) {
            val soundAnchorInShell = soundProfileAnchorRoot?.translate(-shellOrigin.x, -shellOrigin.y)
            CompositionLocalProvider(LocalMeloXLayerBackdrop provides backdrop) {
                MeloXDesktopSoundProfilePopover(
                    visible = soundProfileOpen,
                    anchorRectInOverlay = soundAnchorInShell,
                    onDismiss = { soundProfileOpen = false },
                    alwaysDarkGlass = false,
                )
            }
        }
    }
    if (desktop && accountSheet) {
        MeloXDesktopAccountSheet(
            session = account,
            onDismiss = { accountSheet = false },
            onAccountSettings = { accountSheet = false; onAccount() },
            onManageSources = { accountSheet = false; onManageSources() },
            onMessages = { accountSheet = false; onOpenMessages() },
            onLogin = { accountSheet = false; onLogin() },
            onSelect = { tab, page -> accountSheet = false; onSelect(tab, page) },
        )
    }
}

@Composable
private fun DesktopSidebar(selectedTab: AppTab, source: MusicSource, libraryPage: String?, rootTabs: List<AppTab>,
    onSelect: (AppTab, String?) -> Unit, session: melox.account.NeteaseSessionStore, onAccount: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val selectionRevision by melox.music.provider.MusicProviderSelectionStore.revision.collectAsState()
    val selectedId = remember(selectionRevision) { melox.music.provider.MusicProviderSelectionStore.selectedSourceId() }
    val collections by melox.library.MeloXCollectionsStore.snapshot.collectAsState()
    val activeCollection by MeloXCollectionLaunchBus.target.collectAsState()
    var creatingFolder by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<melox.library.MeloXCollectionFolder?>(null) }
    var deletingFolder by remember { mutableStateOf<melox.library.MeloXCollectionFolder?>(null) }
    val persistedSidebarWidth = MeloXSettingsRuntime.desktopSidebarWidthDp
    var sidebarWidthDp by remember { mutableFloatStateOf(persistedSidebarWidth) }
    LaunchedEffect(persistedSidebarWidth) { sidebarWidthDp = persistedSidebarWidth }
    val density = LocalDensity.current
    val resizeInteraction = remember { MutableInteractionSource() }
    val resizeHovered by resizeInteraction.collectIsHoveredAsState()
    var resizing by remember { mutableStateOf(false) }
    val compactPadding = if (sidebarWidthDp < 196f) 8.dp else 12.dp

    // macOS 27 HIG: edge-to-edge full-height resizable translucent sidebar with crisp vertical hairline.
    CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides colors.onSurface) {
    Box(Modifier.zIndex(1f).padding(top = melox.ui.desktop.LocalMeloXCaptionInset.current).width(sidebarWidthDp.roundToInt().dp).fillMaxHeight()) {
        Column(
            Modifier.fillMaxSize()
                .desktopLiquidPanel(androidx.compose.ui.graphics.RectangleShape, reflectPageAtRightEdge = true)
                .testTag("desktop-sidebar"),
        ) {
            Column(Modifier.weight(1f).desktopVerticalScroll().padding(horizontal = compactPadding, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                fun selected(tab: AppTab, page: String? = null) = activeCollection == null && tab == selectedTab && (page == null || libraryPage == page)
                // macOS 27 Apple Music capsule search pill pinned at sidebar top
                DesktopSidebarSearchPill(selected(AppTab.Search)) { onSelect(AppTab.Search, null) }
                Spacer(Modifier.height(10.dp))
                for (entry in desktopSidebarRootEntries(rootTabs)) {
                    val symbol = when (entry.tab) {
                        AppTab.Home -> MeloXSymbol.Home
                        AppTab.Explore -> MeloXSymbol.Grid
                        AppTab.Library -> MeloXSymbol.Library
                        AppTab.Podcasts -> MeloXSymbol.Podcast
                        AppTab.Downloads -> MeloXSymbol.Download
                        AppTab.Cloud -> MeloXSymbol.ICloud
                        AppTab.Settings -> MeloXSymbol.Settings
                        AppTab.Search -> MeloXSymbol.Search
                    }
                    val picked = selected(entry.tab)
                    DesktopNavigationRow(entry.rowId, entry.labelKey, symbol, picked) { onSelect(entry.tab, null) }
                }
                DesktopPluginEntries(melox.plugin.PluginUiSlot.Navigation, Modifier.padding(start = 4.dp, top = 6.dp))
                if (AppTab.Library in rootTabs && selectedId.builtIn == null) {
                    DesktopPluginEntries(melox.plugin.PluginUiSlot.Library, Modifier.padding(start = 4.dp), owner = selectedId)
                }
                // macOS 27 Apple Music Collections ("收藏夹") section with inline + create & folder deletion
                Row(
                    Modifier.fillMaxWidth().padding(top = 18.dp, start = 10.dp, end = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        collectionUiText("收藏夹", "Collections"),
                        Modifier.weight(1f),
                        color = colors.onSurface.copy(alpha = .44f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.3.sp,
                    )
                    val addInteraction = remember { MutableInteractionSource() }
                    val addHovered by addInteraction.collectIsHoveredAsState()
                    Box(
                        Modifier.size(22.dp).clip(CircleShape)
                            .background(if (addHovered) colors.onSurface.copy(alpha = 0.10f) else Color.Transparent)
                            .hoverable(addInteraction)
                            .testTag("desktop-sidebar-create-folder")
                            .semantics { contentDescription = collectionUiText("新建收藏夹", "New Collection") }
                            .clickable(role = Role.Button) { creatingFolder = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        MeloXSymbolIcon(MeloXSymbol.Plus, size = 12, weight = FontWeight.SemiBold, color = if (addHovered) accent else colors.onSurface.copy(alpha = .62f))
                    }
                }
                DesktopCollectionNavRow(
                    id = "fav-songs",
                    label = collectionUiText("收藏单曲", "Favorite Songs"),
                    symbol = MeloXSymbol.HeartFill,
                    badge = collections.favoriteTracks.size.takeIf { it > 0 }?.toString(),
                    isSelected = activeCollection is MeloXCollectionTarget.FavoriteSongs,
                    onClick = { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.FavoriteSongs) },
                )
                DesktopCollectionNavRow(
                    id = "saved-playlists",
                    label = collectionUiText("收藏歌单", "Saved Playlists"),
                    symbol = MeloXSymbol.StarFill,
                    badge = collections.favoritePlaylists.size.takeIf { it > 0 }?.toString(),
                    isSelected = activeCollection is MeloXCollectionTarget.SavedPlaylists,
                    onClick = { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.SavedPlaylists) },
                )
                collections.folders.forEach { folder ->
                    val folderSelected = (activeCollection as? MeloXCollectionTarget.FavoriteFolder)?.folderId == folder.id
                    DesktopCollectionNavRow(
                        id = "folder:${folder.id}",
                        label = folder.name,
                        symbol = MeloXSymbol.Library,
                        badge = folder.tracks.size.takeIf { it > 0 }?.toString(),
                        isSelected = folderSelected,
                        onRename = { renamingFolder = folder },
                        onDelete = { deletingFolder = folder },
                        onClick = { MeloXCollectionLaunchBus.open(MeloXCollectionTarget.FavoriteFolder(folder.id)) },
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(.5.dp).background(colors.outlineVariant))
            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val accountInteraction = remember { MutableInteractionSource() }
                val accountHovered by accountInteraction.collectIsHoveredAsState()
                Row(
                    Modifier.fillMaxWidth().height(44.dp).clip(ContinuousRoundedRectangle(10.dp))
                        .background(if (accountHovered) colors.onSurface.copy(alpha = .06f) else Color.Transparent)
                        .hoverable(accountInteraction)
                        .testTag("desktop-account").clickable(role = Role.Button, onClick = onAccount)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val profile = session.profile
                    if (profile?.avatarUrl != null) MeloXArtworkImage(profile.avatarUrl, colors.primary, Modifier.size(28.dp).clip(CircleShape))
                    else Box(Modifier.size(28.dp).clip(CircleShape).background(accent.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
                        Text(desktopPlatformString("avatar_initial"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Text(
                        profile?.nickname ?: if (session.isLoggedIn) desktopPlatformString("services_signed_in") else desktopString("ui.desktop.sidebar.not_signed_in"),
                        color = colors.onSurface.copy(alpha = 0.90f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                val settingsInteraction = remember { MutableInteractionSource() }
                val settingsHovered by settingsInteraction.collectIsHoveredAsState()
                val settingsSelected = activeCollection == null && selectedTab == AppTab.Settings
                Row(
                    Modifier.fillMaxWidth().height(34.dp).clip(ContinuousRoundedRectangle(9.dp))
                        .background(
                            when {
                                settingsSelected -> accent.copy(alpha = 0.16f)
                                settingsHovered -> colors.onSurface.copy(alpha = .06f)
                                else -> Color.Transparent
                            },
                        )
                        .hoverable(settingsInteraction)
                        .testTag("desktop-settings").clickable(role = Role.Button) { onSelect(AppTab.Settings, null) }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    MeloXSymbolIcon(MeloXSymbol.Settings, size = 15, color = if (settingsSelected) accent else colors.onSurface.copy(alpha = .76f), nativeGlyph = true)
                    Text(desktopPlatformString("settings"), fontSize = 12.5.sp, fontWeight = if (settingsSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (settingsSelected) colors.onSurface else colors.onSurface.copy(alpha = .82f))
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(8.dp)
                .fillMaxHeight()
                .testTag("desktop-sidebar-resize-handle")
                .semantics {
                    contentDescription = collectionUiText("调节侧边栏宽度", "Resize Sidebar")
                    stateDescription = "${sidebarWidthDp.roundToInt()}dp"
                }
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                .hoverable(resizeInteraction)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        sidebarWidthDp = DesktopMetrics.SidebarDefault.toFloat()
                        MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", sidebarWidthDp)
                    })
                }
                .pointerInput(density) {
                    detectHorizontalDragGestures(
                        onDragStart = { resizing = true },
                        onDragEnd = {
                            resizing = false
                            val settled = sidebarWidthDp.roundToInt().toFloat()
                            sidebarWidthDp = settled
                            MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", settled)
                        },
                        onDragCancel = {
                            resizing = false
                            val settled = sidebarWidthDp.roundToInt().toFloat()
                            sidebarWidthDp = settled
                            MeloXSettingsPreferences.setFloat("desktop_sidebar_width_dp", settled)
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val deltaDp = with(density) { dragAmount.toDp().value }
                        sidebarWidthDp = (sidebarWidthDp + deltaDp)
                            .coerceIn(DesktopMetrics.SidebarMin.toFloat(), DesktopMetrics.SidebarMax.toFloat())
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier
                    .width(if (resizing || resizeHovered) 2.dp else .5.dp)
                    .fillMaxHeight()
                    .background(if (resizing || resizeHovered) accent.copy(alpha = 0.60f) else colors.outlineVariant),
            )
        }
    }
    }

    if (creatingFolder) DesktopCreateCollectionFolderDialog(
        onDismiss = { creatingFolder = false },
        onCreated = { folder -> MeloXCollectionLaunchBus.open(MeloXCollectionTarget.FavoriteFolder(folder.id)) },
    )
    renamingFolder?.let { target ->
        DesktopRenameCollectionFolderDialog(target) { renamingFolder = null }
    }
    deletingFolder?.let { target ->
        DesktopDeleteCollectionFolderDialog(
            folder = target,
            onDismiss = { deletingFolder = null },
            onDeleted = {
                if ((activeCollection as? MeloXCollectionTarget.FavoriteFolder)?.folderId == target.id) {
                    MeloXCollectionLaunchBus.dismiss()
                }
            },
        )
    }
}

@Composable
private fun DesktopSidebarSearchPill(isSelected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val title = desktopString("ui.navigation.search")
    Row(
        Modifier.fillMaxWidth().height(34.dp).clip(CircleShape)
            .background(
                when {
                    isSelected -> accent.copy(alpha = 0.18f)
                    hovered -> colors.onSurface.copy(alpha = 0.09f)
                    else -> colors.onSurface.copy(alpha = 0.06f)
                },
            )
            .border(
                0.5.dp,
                if (isSelected) accent.copy(alpha = 0.36f) else colors.onSurface.copy(alpha = 0.10f),
                CircleShape,
            )
            .testTag("desktop-nav:Search")
            .semantics {
                selected = isSelected
                contentDescription = title
            }
            .hoverable(interaction)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MeloXSymbolIcon(MeloXSymbol.Search, size = 14, color = if (isSelected) accent else colors.onSurface.copy(alpha = 0.56f), nativeGlyph = true)
        Text(
            title,
            color = if (isSelected) colors.onSurface else colors.onSurface.copy(alpha = 0.64f),
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun DesktopCollectionNavRow(
    id: String,
    label: String,
    symbol: MeloXSymbol,
    badge: String?,
    isSelected: Boolean,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var contextMenuOpen by remember(id) { mutableStateOf(false) }
    val shape = ContinuousRoundedRectangle(10.dp)
    Box {
        Row(
            Modifier.fillMaxWidth().height(34.dp).clip(shape)
                .background(
                    when {
                        isSelected -> accent.copy(alpha = 0.16f)
                        hovered -> colors.onSurface.copy(alpha = 0.06f)
                        else -> Color.Transparent
                    },
                )
                .then(if (isSelected) Modifier.border(0.5.dp, accent.copy(alpha = 0.30f), shape) else Modifier)
                .testTag("desktop-nav-collection:$id")
                .semantics {
                    selected = isSelected
                    contentDescription = label
                }
                .hoverable(interaction)
                .then(
                    if (onRename != null || onDelete != null) {
                        Modifier.onPointerEvent(PointerEventType.Press) { event ->
                            if (event.buttons.isSecondaryPressed) {
                                contextMenuOpen = true
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } else Modifier,
                )
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            MeloXSymbolIcon(symbol, size = 15, color = if (isSelected) accent else accent.copy(alpha = 0.82f), nativeGlyph = true)
            Text(
                label,
                color = if (isSelected) colors.onSurface else colors.onSurface.copy(alpha = 0.88f),
                fontSize = 13.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (hovered && onDelete != null) {
                Box(
                    Modifier.size(20.dp).clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.09f))
                        .testTag("desktop-sidebar-delete-$id")
                        .semantics { contentDescription = collectionUiText("删除收藏夹", "Delete Collection") }
                        .clickable(role = Role.Button, onClick = onDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    MeloXSymbolIcon(MeloXSymbol.Trash, size = 10, color = Color(0xFFFF453A))
                }
            } else if (badge != null) {
                Text(badge, fontSize = 11.sp, color = colors.onSurface.copy(alpha = 0.44f), fontWeight = FontWeight.Medium)
            }
        }
        if (onRename != null || onDelete != null) {
            androidx.compose.material3.DropdownMenu(
                expanded = contextMenuOpen,
                onDismissRequest = { contextMenuOpen = false },
            ) {
                if (onRename != null) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(collectionUiText("重命名 / 编辑", "Rename / Edit")) },
                        leadingIcon = { MeloXSymbolIcon(MeloXSymbol.Info, size = 13) },
                        onClick = { contextMenuOpen = false; onRename() },
                    )
                }
                if (onDelete != null) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(collectionUiText("删除收藏夹", "Delete Collection"), color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { MeloXSymbolIcon(MeloXSymbol.Trash, size = 13, color = MaterialTheme.colorScheme.error) },
                        onClick = { contextMenuOpen = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopNavigationRow(id: String, key: String?, symbol: MeloXSymbol, isSelected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val title = key?.let(::desktopString) ?: desktopPlatformString("settings")
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    val accent = MeloXColors.appleAccent()
    val shape = ContinuousRoundedRectangle(10.dp)
    val iconColor = when {
        !enabled -> colors.onSurface.copy(alpha = .30f)
        isSelected -> accent
        else -> accent.copy(alpha = .85f)
    }
    val textColor = when {
        !enabled -> colors.onSurface.copy(alpha = .32f)
        isSelected -> colors.onSurface
        else -> colors.onSurface.copy(alpha = .88f)
    }
    Row(
        Modifier.fillMaxWidth().height(34.dp).clip(shape)
            .background(
                when {
                    isSelected -> accent.copy(alpha = 0.16f)
                    hovered && enabled -> colors.onSurface.copy(alpha = .06f)
                    else -> Color.Transparent
                },
            )
            .then(if (isSelected) Modifier.border(0.5.dp, accent.copy(alpha = 0.30f), shape) else Modifier)
            .testTag("desktop-nav:$id").semantics {
                selected = isSelected
                contentDescription = title + if (enabled) "" else ": " + desktopPlatformString("unavailable")
            }.hoverable(interaction).clickable(enabled = enabled, role = Role.Tab, onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MeloXSymbolIcon(symbol, size = 15, color = iconColor, nativeGlyph = true)
        Text(title, color = textColor, fontSize = 13.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun DesktopBottomPlayer(
    inspector: DesktopInspector?,
    onInspector: (DesktopInspector) -> Unit,
    onExpand: () -> Unit,
    previewTrack: melox.music.model.MusicTrack? = null,
    initialVolumeExpanded: Boolean = false,
    soundProfileVisible: Boolean = false,
    onToggleSoundProfile: (() -> Unit)? = null,
    onSoundProfileAnchor: ((Rect) -> Unit)? = null,
) {
    val track by AudioPlayer.currentTrack.collectAsState()
    val song = track ?: previewTrack ?: return
    val color = MaterialTheme.colorScheme.onSurface
    val accent = MeloXColors.appleAccent()
    val player = PlaybackCommands.playerController()
    val volume by melox.playback.MeloXPlaybackOutput.volumeLevel.collectAsState()
    val soundProfile by melox.playback.MeloXSoundProfileState.current.collectAsState()
    val soundProfileActive = soundProfile != melox.playback.MeloXSoundProfile.Off
    val collections by melox.library.MeloXCollectionsStore.snapshot.collectAsState()
    val unifiedRevision by melox.music.provider.MeloXUnifiedFavorites.revision.collectAsState()
    val unifiedEnabled = remember(unifiedRevision) { melox.music.provider.MeloXUnifiedFavorites.enabled() }
    val trackLiked = remember(collections.favoriteTrackIds, unifiedRevision, unifiedEnabled, song.id) {
        if (unifiedEnabled) melox.music.provider.MeloXUnifiedFavorites.contains(song) || song.id in collections.favoriteTrackIds
        else song.id in collections.favoriteTrackIds
    }
    val showVolumeSlider = melox.settings.MeloXSettingsRuntime.showVolumeSlider
    var volumeExpanded by remember(showVolumeSlider, initialVolumeExpanded) { mutableStateOf(initialVolumeExpanded) }
    var lanOpen by remember { mutableStateOf(false) }
    var progressExpanded by remember { mutableStateOf(false) }
    val playerHoverInteraction = remember { MutableInteractionSource() }
    val playerHovered by playerHoverInteraction.collectIsHoveredAsState()
    val progressHoverInteraction = remember { MutableInteractionSource() }
    val progressHovered by progressHoverInteraction.collectIsHoveredAsState()
    LaunchedEffect(playerHovered, progressHovered) {
        when {
            progressHovered -> progressExpanded = true
            !playerHovered -> progressExpanded = false
        }
    }
    val pillShape = RoundedCornerShape((DesktopMetrics.PlayerHeight / 2).dp)
    Row(
        Modifier.widthIn(max = DesktopMetrics.PlayerWidth.dp).fillMaxWidth().height(DesktopMetrics.PlayerHeight.dp)
            .testTag("desktop-bottom-player").shadow(18.dp, pillShape, ambientColor = Color.Black.copy(alpha = .28f), spotColor = Color.Black.copy(alpha = .28f))
            .meloXLiquidBottomBar(pillShape, bottomLiquidGlassTint(), surfaceColor = bottomGlassSurfaceColor(), dark = bottomBarTone() > .5f)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DesktopTransport(Modifier.width(148.dp), color)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).fillMaxHeight().hoverable(playerHoverInteraction)) {
            Row(Modifier.fillMaxWidth().fillMaxHeight()
                .then(if (progressExpanded) Modifier.blur(7.dp) else Modifier)
                .testTag("mini-player-expand").clickable(role = Role.Button, onClick = onExpand),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val artworkInteraction = remember(song.id) { MutableInteractionSource() }
                val artworkHovered by artworkInteraction.collectIsHoveredAsState()
                val artworkHoverProgress by animateFloatAsState(if (artworkHovered) 1f else 0f,
                    tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 180), label = "bottom-artwork-hover")
                val artShape = ContinuousRoundedRectangle(8.dp)
                Box(Modifier.size(40.dp).zIndex(if (artworkHovered) 1f else 0f)
                    .graphicsLayer { scaleX = 1f + .14f * artworkHoverProgress; scaleY = 1f + .14f * artworkHoverProgress }
                    .clip(artShape)
                    .border(0.5.dp, color.copy(alpha = 0.14f), artShape)
                    .hoverable(artworkInteraction)
                    .testTag("desktop-bottom-player-artwork").semantics {
                        stateDescription = if (artworkHovered) "hovered" else "idle"
                    }) {
                    MeloXPlaybackArtworkImage(song.nativeCoverId(), song.artworkUrl, color.copy(alpha = .2f), Modifier.fillMaxSize())
                    if (artworkHoverProgress > .001f) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .32f * artworkHoverProgress)),
                            contentAlignment = Alignment.Center) {
                            MeloXSymbolIcon(MeloXSymbol.Pip, color = Color.White.copy(alpha = artworkHoverProgress), size = 11)
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(song.title, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(song.artistText, song.album?.name.orEmpty()).filter { it.isNotBlank() }.joinToString(" — "),
                        color = color.copy(alpha = .58f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DesktopIconButton(
                    symbol = if (trackLiked) MeloXSymbol.HeartFill else MeloXSymbol.Heart,
                    tag = "desktop-bottom-favorite",
                    label = desktopString(if (trackLiked) "ui.desktop.collection.unfavorite" else "ui.desktop.collection.favorite"),
                    tint = if (trackLiked) accent else color.copy(alpha = 0.56f),
                    width = 30,
                    iconSize = 13,
                ) {
                    val desired = !trackLiked
                    melox.library.MeloXCollectionsStore.setTrackFavorited(song, desired)
                    if (unifiedEnabled) {
                        runCatching { melox.music.provider.MeloXUnifiedFavorites.set(song, desired) }
                    }
                }
            }
            DesktopBottomPlayerProgressSlot(
                progressExpanded = progressExpanded,
                progressHoverInteraction = progressHoverInteraction,
                color = color,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 2.dp),
            )
        }
        Spacer(Modifier.width(4.dp))
        DesktopIconButton(
            symbol = MeloXSymbol.Waveform,
            tag = "desktop-bottom-sound-profile",
            label = collectionUiText("音效模式", "Sound Profile"),
            tint = if (soundProfileActive || soundProfileVisible) accent else color.copy(alpha = 0.84f),
            width = 34,
            iconSize = 15,
            modifier = if (onSoundProfileAnchor != null) {
                Modifier.onGloballyPositioned { onSoundProfileAnchor(it.boundsInRoot()) }
            } else Modifier,
        ) { onToggleSoundProfile?.invoke() }
        if (showVolumeSlider && volumeExpanded) {
            fun applyBottomVolume(raw: Float, persist: Boolean) {
                val clamped = raw.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 1f
                if (player != null) {
                    player.setVolume(clamped, persist = persist)
                } else {
                    AudioPlayer.setVolume(clamped)
                    if (persist) melox.playback.MeloXPlaybackModePreferences.setVolume(clamped)
                }
            }
            MeloXLiquidSlider(
                value = volume.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 1f,
                onValueChange = { applyBottomVolume(it, persist = true) },
                onTransientValueChange = { applyBottomVolume(it, persist = false) },
                valueRange = 0f..1f,
                enabled = melox.dlna.DlnaSession.state.collectAsState().value.device?.let { it.rendering != null } ?: true,
                modifier = Modifier.width(104.dp).height(28.dp).testTag("desktop-volume-slider"),
                contentDescription = desktopString("ui.player.volume"),
                compact = true,
            )
            Spacer(Modifier.width(4.dp))
        } else {
            DesktopIconButton(MeloXSymbol.Quote, "desktop-show-lyrics", desktopString("ui.desktop.commands.show_lyrics"),
                if (inspector == DesktopInspector.Lyrics) accent else color.copy(alpha = 0.84f)) { onInspector(DesktopInspector.Lyrics) }
            DesktopIconButton(MeloXSymbol.ListBullet, "desktop-show-queue", desktopString("ui.desktop.commands.show_queue"),
                if (inspector == DesktopInspector.Queue) accent else color.copy(alpha = 0.84f)) { onInspector(DesktopInspector.Queue) }
        }
        if (showVolumeSlider) {
            val volSymbol = when {
                volume <= .001f -> MeloXSymbol.VolumeMuted
                volume < .35f -> MeloXSymbol.VolumeLow
                volume < .7f -> MeloXSymbol.Volume
                else -> MeloXSymbol.VolumeHigh
            }
            DesktopIconButton(volSymbol, "desktop-volume", desktopString("ui.player.volume"),
                if (volumeExpanded) accent else color.copy(alpha = 0.84f)) { volumeExpanded = !volumeExpanded }
        }
        DesktopIconButton(MeloXSymbol.Cloud, "desktop-lan", "局域网播放", color.copy(alpha = 0.84f)) { lanOpen = true }
    }
    if (lanOpen) MeloXLanDialog(true) { lanOpen = false }
}

/** Isolated progress & time reader so playback ticks never recompose the entire bottom Liquid Glass bar. */
@Composable
private fun DesktopBottomPlayerProgressSlot(
    progressExpanded: Boolean,
    progressHoverInteraction: MutableInteractionSource,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AnimatedVisibility(progressExpanded) {
            val positionMs by melox.playback.MeloXPlaybackOutput.positionMs.collectAsState()
            val durationMs by melox.playback.MeloXPlaybackOutput.durationMs.collectAsState()
            Row(Modifier.fillMaxWidth().height(15.dp).testTag("desktop-progress-time"),
                verticalAlignment = Alignment.CenterVertically) {
                Text(formatPlayerTime(positionMs), fontSize = 11.5.sp,
                    color = color.copy(alpha = .74f), style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                Spacer(Modifier.weight(1f))
                Text("−${formatPlayerTime((durationMs - positionMs).coerceAtLeast(0L))}", fontSize = 11.5.sp,
                    color = color.copy(alpha = .74f), style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
            }
        }
        DesktopSeekBar(Modifier.fillMaxWidth().height(if (progressExpanded) 14.dp else 8.dp)
            .hoverable(progressHoverInteraction), color)
    }
}

private fun formatPlayerTime(positionMs: Long): String {
    val seconds = (positionMs.coerceAtLeast(0L) / 1_000L).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
internal fun DesktopTransport(modifier: Modifier, tint: Color, prominent: Boolean = false, scale: Float = 1f) {
    val player = PlaybackCommands.playerController()
    val state by melox.playback.MeloXPlaybackOutput.state.collectAsState()
    val queue by PlaybackCommands.queue.collectAsState()
    val shuffle by player?.shuffleEnabled?.collectAsState() ?: remember { mutableStateOf(false) }
    val repeat by player?.repeatMode?.collectAsState() ?: remember { mutableIntStateOf(0) }
    val accent = MeloXColors.appleAccent()
    Row(modifier, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        DesktopIconButton(MeloXSymbol.Shuffle, "desktop-shuffle", desktopString(if (shuffle) "ui.player.shuffle_off" else "ui.player.shuffle_on"),
            if (shuffle) accent else tint.copy(alpha = .58f), width = 28, iconSize = if (prominent) 16 else 11,
            scale = scale, weight = FontWeight.SemiBold) { player?.setShuffleEnabled(!shuffle) }
        DesktopIconButton(MeloXSymbol.PreviousTrack, "desktop-previous", desktopString("ui.player.previous"), tint,
            width = if (prominent) 36 else 28, iconSize = if (prominent) 24 else 13,
            scale = scale, weight = FontWeight.SemiBold) { player?.previous() }
        DesktopIconButton(if (state.isPlaying) MeloXSymbol.Pause else MeloXSymbol.Play, "mini-player-play-pause", desktopString(if (state.isPlaying) "ui.player.pause" else "ui.common.play"), tint,
            width = if (prominent) 48 else 36, iconSize = if (prominent) 30 else 19,
            scale = scale, weight = FontWeight.SemiBold) { player?.togglePlay() }
        DesktopIconButton(MeloXSymbol.NextTrack, "mini-player-next", desktopString("ui.player.next"), tint,
            enabled = queue.index < queue.songs.lastIndex || repeat == PlaybackCommands.REPEAT_ALL,
            width = if (prominent) 36 else 28, iconSize = if (prominent) 24 else 13,
            scale = scale, weight = FontWeight.SemiBold) { player?.next() }
        DesktopIconButton(if (repeat == PlaybackCommands.REPEAT_ONE) MeloXSymbol.RepeatOne else MeloXSymbol.Repeat,
            "desktop-repeat", desktopString("ui.player.repeat"), if (repeat != 0) accent else tint.copy(alpha = .58f),
            width = 28, iconSize = if (prominent) 16 else 11,
            scale = scale, weight = FontWeight.SemiBold) { player?.cycleRepeatMode() }
    }
}

@Composable
internal fun DesktopIconButton(symbol: MeloXSymbol, tag: String, label: String, tint: Color,
    enabled: Boolean = true, width: Int = 36, iconSize: Int = 15, scale: Float = 1f,
    weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(modifier.size((width * scale).dp, (36 * scale).dp).clip(CircleShape)
        .background(if (hovered && enabled) tint.copy(alpha = 0.10f) else Color.Transparent)
        .hoverable(interaction)
        .testTag(tag).semantics { contentDescription = label }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        MeloXSymbolIcon(symbol, size = (iconSize * scale).toInt(), weight = weight, color = tint.copy(alpha = tint.alpha * if (enabled) 1f else .3f))
    }
}

@Composable
internal fun DesktopSeekBar(modifier: Modifier, tint: Color) {
    val progress by melox.playback.MeloXPlaybackOutput.progress.collectAsState()
    val duration by melox.playback.MeloXPlaybackOutput.durationMs.collectAsState()
    var drag by remember { mutableStateOf<Float?>(null) }
    val latestDuration by rememberUpdatedState(duration)
    fun seek(fraction: Float) { PlaybackCommands.playerController()?.seekTo((latestDuration * fraction.coerceIn(0f, 1f)).toLong()) }
    Canvas(modifier.testTag("desktop-seek").semantics {
        contentDescription = desktopString("ui.player.progress")
        progressBarRangeInfo = ProgressBarRangeInfo(drag ?: progress, 0f..1f)
        if (duration <= 0) disabled()
        setProgress { if (latestDuration > 0) { seek(it); true } else false }
    }.pointerInput(duration > 0) {
        if (latestDuration <= 0) return@pointerInput
        detectTapGestures { seek(it.x / size.width.coerceAtLeast(1)) }
    }.pointerInput(duration > 0) {
        if (latestDuration <= 0) return@pointerInput
        detectDragGestures(onDragStart = { drag = (it.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) },
            onDragCancel = { drag = null }, onDragEnd = { drag?.let(::seek); drag = null }) { change, _ ->
            change.consume(); drag = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
        }
    }) {
        val inset = size.width * .015f
        val width = (size.width - inset * 2).coerceAtLeast(0f)
        val height = 2.dp.toPx()
        val top = Offset(inset, (size.height - height) / 2)
        drawRoundRect(tint.copy(alpha = .18f), top, Size(width, height), CornerRadius(height))
        drawRoundRect(tint.copy(alpha = .55f), top, Size(width * (drag ?: progress).coerceIn(0f, 1f), height), CornerRadius(height))
    }
}

@Composable
private fun DesktopInspectorPanel(kind: DesktopInspector, active: Boolean) {
    val track by AudioPlayer.currentTrack.collectAsState()
    val colors = MaterialTheme.colorScheme
    val color = colors.onSurface
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(.5.dp).fillMaxHeight().background(colors.outlineVariant))
        Box(Modifier.weight(1f).fillMaxHeight().desktopLiquidPanel(androidx.compose.ui.graphics.RectangleShape).testTag("desktop-inspector:${kind.name}")) {
            androidx.compose.animation.AnimatedContent(kind,
                transitionSpec = { fadeIn(tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 280)) togetherWith fadeOut(tween(if (MeloXSettingsRuntime.reduceMotion) 0 else 280)) },
                label = "desktop-inspector-crossfade") { destination ->
                if (destination == DesktopInspector.Lyrics) track?.let { DesktopLyrics(it, color, active = active, compact = true) }
                else DesktopQueueInspector(active)
            }
        }
    }
}

@Composable
internal fun DesktopQueueInspector(active: Boolean, prominent: Boolean = false) {
    val queue by PlaybackCommands.queue.collectAsState()
    val player = PlaybackCommands.playerController()
    val color = if (prominent) Color.White else MaterialTheme.colorScheme.onSurface
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(queue.entryIds.getOrNull(queue.index)) {
        // The History header is item zero. Keep the current track, not the Upcoming header, in view.
        list.scrollToItem(if (queue.index >= 0) queue.index + 1 else 0)
    }
    CompositionLocalProvider(androidx.compose.material3.LocalTextStyle provides androidx.compose.ui.text.TextStyle(
        fontFamily = melox.ui.theme.MeloXDesktopTextFontFamily, color = color)) {
    Column(Modifier.fillMaxSize().padding(start = if (prominent) 32.dp else 0.dp).testTag("desktop-queue")) {
        Row(Modifier.fillMaxWidth().padding(start = 9.dp, end = if (prominent) 20.dp else 9.dp, top = if (prominent) 0.dp else 7.dp),
            horizontalArrangement = Arrangement.spacedBy(if (prominent) 11.dp else 9.dp)) {
            val autoplay = melox.playback.MeloXPlaybackModeRuntime.autoplayEnabled
            val automix = melox.playback.MeloXPlaybackModeRuntime.autoMixEnabled
            val accent = MeloXColors.appleAccent()
            for ((id, title, checked) in listOf(Triple("autoplay", "ui.desktop.player.autoplay", autoplay),
                Triple("automix", "ui.settings.automix.title", automix))) {
                val foreground = if (prominent && checked) Color.Black.copy(alpha = .82f) else if (checked) Color.White else color.copy(alpha = .88f)
                Row(Modifier.weight(1f).height(if (prominent) 36.dp else 38.dp).clip(CircleShape).testTag("desktop-queue-$id")
                    .background(if (checked) { if (prominent) Color.White.copy(alpha = .90f) else accent } else color.copy(alpha = .10f))
                    .border(.5.dp, color.copy(alpha = .07f), CircleShape)
                    .semantics { selected = checked; contentDescription = desktopString(title) }
                    .clickable(enabled = active, role = Role.Button) {
                        if (id == "autoplay") player?.setAutoplayEnabled(!autoplay) else player?.setAutoMixEnabled(!automix)
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    MeloXSymbolIcon(MeloXSymbol.Infinity, size = 16, weight = if (id == "automix") FontWeight.Black else FontWeight.SemiBold, color = foreground)
                    if (prominent) {
                        Spacer(Modifier.width(8.dp))
                        Text(desktopString(title), color = foreground,
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (active) DesktopPluginEntries(melox.plugin.PluginUiSlot.Queue, Modifier.padding(start = 9.dp, top = 6.dp),
            resource = queue.songs.getOrNull(queue.index)?.providerTrack?.id)
        Box(Modifier.weight(1f).fillMaxWidth()) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()
            .then(if (active) Modifier.desktopPromotedDragScroll(list) else Modifier)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fade = 72.dp.toPx().coerceAtMost(size.height)
                drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - fade, endY = size.height),
                    topLeft = Offset(0f, size.height - fade), size = Size(size.width, fade), blendMode = BlendMode.DstIn)
            }, state = list, userScrollEnabled = active,
            contentPadding = PaddingValues(bottom = if (prominent) 64.dp else 0.dp)) {
        fun header(title: String, tag: String, enabled: Boolean, onClear: () -> Unit) {
            item(key = tag) {
                Row(Modifier.fillMaxWidth().height(if (prominent) 58.dp else 44.dp).padding(start = if (prominent) 22.dp else 16.dp, end = if (prominent) 33.dp else 16.dp),
                    verticalAlignment = if (prominent) Alignment.Top else Alignment.CenterVertically) {
                    Text(desktopString(title), Modifier.weight(1f).padding(top = if (prominent) 12.dp else 0.dp), color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(desktopString("ui.common.clear"), Modifier.align(Alignment.CenterVertically).testTag(tag).clickable(enabled = active && enabled, role = Role.Button, onClick = onClear),
                        color = MeloXColors.appleAccent().copy(alpha = if (enabled) 1f else .3f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        fun rows(indices: List<Int>) {
        items(indices.size, key = { queue.entryIds.getOrNull(indices[it]) ?: indices[it] }) { row ->
            val index = indices[row]
            val song = queue.songs[index]
            val entryId = queue.entryIds.getOrNull(index)
            var dragOffset by remember(entryId) { mutableFloatStateOf(0f) }
            var dragging by remember(entryId) { mutableStateOf(false) }
            fun playEntry() { entryId?.let(PlaybackCommands::activateQueueEntry) }
            var menu by remember(entryId) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().height(48.dp)
                .upcomingQueueShortcuts(entryId, active)
                .graphicsLayer {
                    translationY = dragOffset
                    val scale = if (dragging) 1.025f else 1f
                    scaleX = scale; scaleY = scale
                }
                .pointerInput(active, entryId, queue.index) {
                    if (!active || index <= queue.index) return@pointerInput
                    detectDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = { dragging = false; dragOffset = 0f },
                        onDragCancel = { dragging = false; dragOffset = 0f },
                    ) { change, amount ->
                        change.consume()
                        dragOffset += amount.y
                        val currentQueue = PlaybackCommands.queue.value
                        val current = currentQueue.entryIds.indexOf(entryId)
                        val rowHeight = 48.dp.toPx()
                        if (dragOffset > rowHeight && current > currentQueue.index && current < currentQueue.songs.lastIndex) {
                            player?.move(current, current + 1); dragOffset -= rowHeight
                        } else if (dragOffset < -rowHeight && current > currentQueue.index + 1) {
                            player?.move(current, current - 1); dragOffset += rowHeight
                        }
                    }
                }
                .padding(start = if (prominent) 14.dp else 16.dp, end = if (prominent) 21.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).fillMaxHeight().testTag("desktop-queue-track:$index").clickable(enabled = active, onClick = ::playEntry),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                MeloXArtworkImage(song.artworkUrl, color.copy(alpha = .2f), Modifier.size(34.dp).clip(RoundedCornerShape(5.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(song.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (index == queue.index) MeloXColors.appleAccent() else color)
                    Text(listOf(song.artists, song.album).filter(String::isNotBlank).joinToString(desktopString("ui.common.title_detail_separator")), fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = color.copy(alpha = .55f))
                }
                }
                Box {
                    DesktopQueueMoreButton(index, desktopString("ui.common.more"), color) { menu = true }
                    DesktopQueueEntryMenu(menu, entryId, active, onDismiss = { menu = false }) {
                        androidx.compose.material3.DropdownMenuItem(text = { Text(desktopString("ui.common.play")) }, onClick = { menu = false; playEntry() })
                        if (index > queue.index) DesktopQueueReorderItems(queue, entryId, active) { menu = false }
                        if (index != queue.index) androidx.compose.material3.DropdownMenuItem(text = { Text(desktopString("ui.desktop.player.remove_from_queue")) }, onClick = {
                            menu = false
                            PlaybackCommands.queue.value.entryIds.indexOf(entryId).takeIf { it >= 0 }?.let { player?.removeAt(it) }
                        })
                    }
                }
            }
            if (row < indices.lastIndex) Box(Modifier.fillMaxWidth().padding(start = if (prominent) 60.dp else 16.dp).height(.5.dp).background(color.copy(alpha = .13f)))
        }
        }
        if (queue.index >= 0) {
            header("ui.common.history", "desktop-queue-clear-history", queue.index > 0) {
                for (index in PlaybackCommands.queue.value.index - 1 downTo 0) player?.removeAt(index)
            }
            rows((0..queue.index.coerceAtMost(queue.songs.lastIndex)).toList())
        }
        header("ui.desktop.player.continue_playing", "desktop-queue-clear-upcoming", queue.index < queue.songs.lastIndex) {
            val current = PlaybackCommands.queue.value
            for (index in current.songs.lastIndex downTo current.index + 1) player?.removeAt(index)
        }
        val upcoming = (queue.index + 1 until queue.songs.size).toList()
        if (upcoming.isEmpty()) item { Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
            Text(desktopString("ui.player.queue_empty"), color = color.copy(alpha = .55f), fontSize = 15.sp)
        } } else rows(upcoming)
        }
        if (list.canScrollBackward || list.canScrollForward) VerticalScrollbar(rememberScrollbarAdapter(list),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 3.dp).width(6.dp).testTag("desktop-queue-scrollbar"))
        }
    }
    }
}
