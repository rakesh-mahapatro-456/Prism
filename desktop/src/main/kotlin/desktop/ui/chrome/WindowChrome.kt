package desktop.ui.chrome

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.prism.music.data.prefs.MiniPlayerStyle
import com.prism.music.data.prefs.MiniProgress
import com.prism.music.data.prefs.NavBarSize
import com.prism.music.data.prefs.NavBarStyle
import com.prism.music.data.prefs.NavBarTint
import com.prism.music.data.prefs.NavLabels
import com.prism.music.data.prefs.NavTab
import com.prism.music.data.prefs.TabTint
import com.prism.music.ui.components.tabTint
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalArtworkColor
import com.prism.music.ui.theme.LocalIsDark
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.R
import com.prism.music.data.model.PlaylistItem
import com.prism.music.tr
import desktop.player.PlayerState
import desktop.player.RepeatMode
import desktop.signin.SignInStrings
import desktop.ui.about.AboutStrings
import desktop.ui.components.CoverArt
import desktop.ui.components.InteractiveBar
import desktop.ui.components.PrismLogo
import desktop.ui.components.accessibleButtonSemantics
import desktop.ui.components.desktopFocusRing
import desktop.ui.signin.SignInIcons
import desktop.ui.components.formatTimeMs
import desktop.ui.state.Route
import desktop.ui.theme.PrismDesktopTheme
import desktop.ui.theme.PrismIcons
import desktop.ui.tour.desktopTourAnchor

/** Custom title bar matching mockup-home: Prism logo, history arrows, theme/mini toggles, Windows caption buttons. */
@Composable
fun DesktopTitleBar(
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    isDark: Boolean,
    onToggleTheme: () -> Unit,
    onToggleMiniPlayer: () -> Unit,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
    onDarkSurface: Boolean = false,
    modifier: Modifier = Modifier,
    /** The theme menu (mode, Look code, reset); null keeps the plain light/dark toggle ([onToggleTheme]). */
    themeMenu: ThemeMenuActions? = null,
) {
    val colors = PrismDesktopTheme.colors
    val spacing = PrismDesktopTheme.spacing
    val fg = if (onDarkSurface) colors.fullPlayerMuted else colors.titleBarText

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(spacing.titleBarHeight)
            .pointerInput(onToggleMaximize) {
                detectTapGestures(onDoubleTap = { onToggleMaximize() })
            }
            // Mac port: room for macOS's red, yellow and green buttons on the left.
            .padding(start = if (desktop.os.MacWindow.isMac) desktop.os.MacWindow.TRAFFIC_LIGHTS_WIDTH_DP.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Mac port: the app's own icon (as in the Dock), whatever the Look's colours: a Look with a plain spectrum
        // drew PrismLogo as a white square.
        if (desktop.os.MacWindow.isMac) {
            androidx.compose.foundation.Image(
                painter = desktop.app.AppIcon.painter, contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        } else PrismLogo(size = 14.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Prism",
            style = MaterialTheme.typography.labelMedium,
            color = fg,
        )
        Spacer(Modifier.width(12.dp))
        TitleIconButton(
            icon = PrismIcons.Back,
            description = tr(R.string.back),
            tint = if (canGoBack) fg else fg.copy(alpha = 0.3f),
            enabled = canGoBack,
            onClick = onBack,
            tag = "nav_back",
        )
        TitleIconButton(
            icon = PrismIcons.Forward,
            description = tr(R.string.d_forward),
            tint = if (canGoForward) fg else fg.copy(alpha = 0.3f),
            enabled = canGoForward,
            onClick = onForward,
            tag = "nav_forward",
        )
        Spacer(Modifier.weight(1f))
        TitleIconButton(
            icon = PrismIcons.MiniWindow,
            description = tr(R.string.d_mini_player),
            tint = fg,
            onClick = onToggleMiniPlayer,
            tag = "title_mini_player",
        )
        Box(Modifier.desktopTourAnchor(desktop.ui.tour.DesktopTourAnchor.TITLE_THEME)) {
            if (themeMenu != null) ThemeMenuButton(themeMenu, isDark, fg)
            else TitleIconButton(
                icon = if (isDark) PrismIcons.ThemeSun else PrismIcons.ThemeMoon,
                description = if (isDark) tr(R.string.d_switch_to_light) else tr(R.string.d_switch_to_dark),
                tint = fg,
                onClick = onToggleTheme,
                tag = "title_theme_toggle",
            )
        }
        Spacer(Modifier.width(6.dp))
        // Mac port: macOS draws its own buttons (desktop.os.MacWindow); these are Windows' caption buttons.
        if (!desktop.os.MacWindow.isMac) {
            CaptionButton(PrismIcons.Minimize, tr(R.string.d_minimize), fg, onMinimize)
            CaptionButton(PrismIcons.Maximize, tr(R.string.d_maximize), fg, onToggleMaximize)
            CaptionButton(PrismIcons.Close, tr(R.string.close), fg, onClose)
        } else Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun TitleIconButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
    tag: String = "",
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(PrismDesktopTheme.shapes.keycap)
            .desktopFocusRing(PrismDesktopTheme.shapes.keycap)
            .accessibleButtonSemantics(description)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun CaptionButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .width(46.dp)
            .fillMaxHeight()
            .desktopFocusRing(RoundedCornerShape(4.dp))
            .accessibleButtonSemantics(description)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(13.dp))
    }
}

/**
 * The window's sidebar: the phone's tab bar for a window (Settings → Sidebar & player bar). Its style, labels, size,
 * fill, tint, icon color and selection mark, its items (which, in what order, their names) and whether it is one piece
 * with the player bar all follow the settings ([PrismDesktopTheme.settings]); see ChromeLook.kt for what each means here.
 */
@Composable
fun DesktopSidebar(
    currentRoute: Route,
    searchQuery: String,
    searchFocusRequester: FocusRequester,
    onSearchQueryChange: (String) -> Unit,
    onSearchSubmit: (String) -> Unit,
    onSearchFocusChanged: (Boolean) -> Unit,
    onNavigate: (Route) -> Unit,
    playlists: List<PlaylistItem> = emptyList(),
    modifier: Modifier = Modifier,
    /** The account signed in (its name), or null: the foot's account item says "Sign in" then. */
    accountName: String? = null,
) {
    val s = PrismDesktopTheme.settings
    val colors = PrismDesktopTheme.colors
    val dark = LocalIsDark.current
    val rail = sidebarIsRail(s)
    val m = sidebarMetrics(s.navBarSize)
    val joined = chromeJoined(s)
    val width = if (rail) m.railWidth else m.width
    val fill = chromeFillColor(s.navBarFill, s.view.navBarTint, colors.material.surfaceContainerHigh, colors.material.primary, dark)
    val look = ItemLook(
        style = s.navStyle, labels = s.navLabels, tabTint = s.shapes.tabTint, markShown = !s.shapes.tabLineHidden,
        metrics = m, rail = rail,
    )
    val tabs = sidebarTabs(s)
    val side = if (rail) 8.dp else 14.dp

    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = side, end = side, top = if (joined || s.navStyle == NavBarStyle.DOCKED) 6.dp else 12.dp, bottom = 14.dp)
                    .testTag("sidebar_items"),
                verticalArrangement = Arrangement.spacedBy(if (rail) 4.dp else 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.desktopTourAnchor(desktop.ui.tour.DesktopTourAnchor.SIDEBAR_SEARCH)) {
                    if (rail) {
                        RailSearch(currentRoute, searchQuery, searchFocusRequester, onSearchQueryChange, onSearchSubmit, onSearchFocusChanged, onNavigate, width)
                    } else {
                        SidebarSearchBox(
                            currentRoute, searchQuery, searchFocusRequester, onSearchQueryChange, onSearchSubmit, onSearchFocusChanged, onNavigate,
                            compact = s.navBarSize == NavBarSize.COMPACT,
                        )
                    }
                }
                tabs.forEach { tab ->
                    val route = routeOf(tab) ?: return@forEach
                    val selected = isTabSelected(tab, currentRoute)
                    val anchor = when (tab) {
                        NavTab.LIBRARY -> desktop.ui.tour.DesktopTourAnchor.SIDEBAR_LIBRARY
                        NavTab.SETTINGS -> desktop.ui.tour.DesktopTourAnchor.SIDEBAR_SETTINGS
                        else -> null
                    }
                    Box(Modifier.desktopTourAnchor(anchor)) {
                        SidebarNavItem(tabName(s, tab), ChromeIcons.tab(tab, selected), selected, tabTag(tab), look) { onNavigate(route) }
                    }
                }
                SidebarPlaylists(playlists, currentRoute, rail, onNavigate)
            }
            // The account, Settings (unless it is one of the items) and About, kept at the foot.
            Column(
                Modifier.fillMaxWidth().padding(start = side, end = side, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SidebarNavItem(accountName?.ifBlank { null } ?: SignInStrings.SIGN_IN, ChromeIcons.Person, currentRoute is Route.SignIn, "nav_signin", look) {
                    onNavigate(Route.SignIn)
                }
                if (NavTab.SETTINGS !in tabs) {
                    Box(Modifier.desktopTourAnchor(desktop.ui.tour.DesktopTourAnchor.SIDEBAR_SETTINGS)) {
                        SidebarNavItem(tr(R.string.settings), ChromeIcons.Settings, currentRoute is Route.Settings, "nav_settings", look) {
                            onNavigate(Route.Settings())
                        }
                    }
                }
                SidebarNavItem(AboutStrings.ABOUT, ChromeIcons.Info, currentRoute is Route.About, "nav_about", look) { onNavigate(Route.About) }
            }
        }
    }

    if (!joined && s.navStyle != NavBarStyle.DOCKED) {
        // Floating (and Minimal, a rounded column of icons): a piece of glass held off the window's edges.
        val shape = if (s.navStyle == NavBarStyle.MINIMAL) RoundedCornerShape(width / 2) else RoundedCornerShape(PrismDesktopTheme.shapes.r(20.dp))
        Box(modifier.width(width + 16.dp).fillMaxHeight().padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 10.dp)) {
            GlassSurface(Modifier.fillMaxSize().testTag("sidebar_panel"), shape = shape, tint = fill, elevation = 6.dp) { content() }
        }
    } else {
        // Docked: flat against the window's edge with a hairline. Joined: the player bar's fill, no seam, one piece with it.
        val bg = if (joined) joinedFill(fill) else fill
        val panel: @Composable (Modifier) -> Unit = { m ->
            Row(m) {
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                if (!joined) Box(Modifier.width(1.dp).fillMaxHeight().background(colors.sidebarBorder))
            }
        }
        // Over a page background with glass on, the Glass background is glass (the phone's flat bars: frosted, no lens).
        if (chromeIsGlass(fill, joined)) {
            GlassSurface(modifier.width(width).fillMaxHeight().testTag("sidebar_panel"), shape = RectangleCorners, elevation = 0.dp, refract = false) {
                panel(Modifier.fillMaxSize())
            }
        } else panel(modifier.width(width).fillMaxHeight().then(if (bg.isSpecified) Modifier.background(bg) else Modifier).testTag("sidebar_panel"))
    }
}

/** Square corners for glass laid flat against the window's edges. */
private val RectangleCorners = RoundedCornerShape(0.dp)

/**
 * Whether a flat bar (the docked sidebar, the Card player bar) is glass: its Background is Glass, it isn't joined to the
 * other (they share one fill then), and there is a page background for glass to copy (LocalHazeState, provided by
 * desktop.ui.shared.DesktopScreenBackdrop only over a drawn background with glass on). Otherwise it stays as it was.
 */
@Composable
private fun chromeIsGlass(fill: Color, joined: Boolean): Boolean =
    !fill.isSpecified && !joined && com.prism.music.ui.theme.LocalHazeState.current != null

/** The fill the sidebar and the player bar share when joined: the sidebar's own fill, or the bar's where that is the glass. */
@Composable
private fun joinedFill(fill: Color): Color = if (fill.isSpecified) fill else PrismDesktopTheme.colors.playerBarBg

/**
 * The page's inner corner where a joined sidebar and player bar meet round it: the corner filled in their color and a
 * hairline along the page's edge. On the page's box (PrismDesktopShell); nothing unless they are joined.
 */
@Composable
fun Modifier.joinedPageCorner(): Modifier {
    val s = PrismDesktopTheme.settings
    if (!chromeJoined(s)) return this
    val colors = PrismDesktopTheme.colors
    val dark = LocalIsDark.current
    val fill = joinedFill(chromeFillColor(s.navBarFill, s.view.navBarTint, colors.material.surfaceContainerHigh, colors.material.primary, dark))
    val line = colors.sidebarBorder
    val radius = PrismDesktopTheme.shapes.r(14.dp)
    return this.drawWithContent {
        drawContent()
        val r = radius.toPx()
        val h = size.height
        // Outside the rounded corner, in the frame's color (over the same window as the frame, so it matches).
        val corner = Path().apply {
            moveTo(0f, h - r)
            lineTo(0f, h)
            lineTo(r, h)
            arcTo(Rect(0f, h - 2 * r, 2 * r, h), 90f, 90f, false)
            close()
        }
        drawPath(corner, fill)
        val edge = Path().apply {
            moveTo(0.5f, 0f)
            lineTo(0.5f, h - r)
            arcTo(Rect(0.5f, h - 2 * r - 0.5f, 2 * r + 0.5f, h - 0.5f), 180f, -90f, false)
            lineTo(size.width, h - 0.5f)
        }
        drawPath(edge, line, style = Stroke(width = 1f))
    }.testTag("joined_page")
}

/** How the items are drawn: the settings they follow. */
private data class ItemLook(
    val style: NavBarStyle,
    val labels: NavLabels,
    val tabTint: TabTint,
    val markShown: Boolean,
    val metrics: SidebarMetrics,
    val rail: Boolean,
)

@Composable
private fun SidebarSearchBox(
    currentRoute: Route,
    searchQuery: String,
    searchFocusRequester: FocusRequester,
    onSearchQueryChange: (String) -> Unit,
    onSearchSubmit: (String) -> Unit,
    onSearchFocusChanged: (Boolean) -> Unit,
    onNavigate: (Route) -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    Row(
        modifier = modifier
            .clip(shapes.searchBox)
            .background(colors.searchFieldBg)
            .border(1.dp, colors.sidebarBorder, shapes.searchBox)
            .padding(horizontal = 12.dp, vertical = if (compact) 7.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = ChromeIcons.Search,
            contentDescription = tr(R.string.search),
            tint = colors.searchPlaceholder,
            modifier = Modifier.size(16.dp),
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (searchQuery.isEmpty()) {
                Text(
                    text = tr(R.string.search),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.searchPlaceholder,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = { value ->
                    onSearchQueryChange(value)
                    if (value.isNotBlank() && currentRoute !is Route.Search) {
                        onNavigate(Route.Search(value))
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.material.onSurface),
                cursorBrush = SolidColor(colors.material.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearchSubmit(searchQuery) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(searchFocusRequester)
                    .onFocusChanged { onSearchFocusChanged(it.isFocused) }
                    .testTag("sidebar_search_input"),
            )
        }
        // desktop/sing (B45): recognize a song playing nearby (only when the app gives recognition).
        desktop.recognize.RecognizeButton(colors.searchPlaceholder) { q -> onSearchQueryChange(q); onNavigate(Route.Search(q)) }
        Box(
            modifier = Modifier
                .clip(shapes.keycap)
                .border(1.dp, colors.keycapBorder, shapes.keycap)
                .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
            Text(
                text = if (desktop.os.MacWindow.isMac) "⌘K" else "Ctrl K",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.sp),
                color = colors.keycapText,
                maxLines = 1,
            )
        }
    }
}

/**
 * The rail's search: a button that opens the search box beside the rail (Ctrl K opens it too, as it goes to the search
 * page). Typing goes to the search page as in the full sidebar.
 */
@Composable
private fun RailSearch(
    currentRoute: Route,
    searchQuery: String,
    searchFocusRequester: FocusRequester,
    onSearchQueryChange: (String) -> Unit,
    onSearchSubmit: (String) -> Unit,
    onSearchFocusChanged: (Boolean) -> Unit,
    onNavigate: (Route) -> Unit,
    railWidth: Dp,
) {
    val colors = PrismDesktopTheme.colors
    var open by remember { mutableStateOf(false) }
    val onSearch = currentRoute is Route.Search
    LaunchedEffect(onSearch) { if (onSearch) open = true }
    Box(Modifier.padding(bottom = 8.dp)) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(colors.searchFieldBg)
                .border(1.dp, colors.sidebarBorder, CircleShape)
                .clickable { open = !open }
                .testTag("sidebar_search_button"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(ChromeIcons.Search, contentDescription = tr(R.string.search), tint = colors.searchPlaceholder, modifier = Modifier.size(18.dp))
        }
        if (open) {
            val offset = with(LocalDensity.current) { IntOffset((railWidth - 8.dp).roundToPx(), 0) }
            Popup(
                alignment = Alignment.TopStart,
                offset = offset,
                onDismissRequest = { open = false; onSearchFocusChanged(false) },
                properties = PopupProperties(focusable = true),
            ) {
                SidebarSearchBox(
                    currentRoute, searchQuery, searchFocusRequester, onSearchQueryChange,
                    onSearchSubmit = { onSearchSubmit(it); open = false },
                    onSearchFocusChanged = onSearchFocusChanged, onNavigate = onNavigate, compact = false,
                    modifier = Modifier.width(280.dp).shadow(8.dp, PrismDesktopTheme.shapes.searchBox),
                )
                LaunchedEffect(Unit) { runCatching { searchFocusRequester.requestFocus() } }
            }
        }
    }
}

@Composable
private fun SidebarPlaylists(playlists: List<PlaylistItem>, currentRoute: Route, rail: Boolean, onNavigate: (Route) -> Unit) {
    if (playlists.isEmpty()) return
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    if (rail) {
        Box(Modifier.padding(vertical = 10.dp).width(24.dp).height(1.dp).background(colors.sidebarBorder))
    } else {
        Text(
            text = tr(R.string.playlists).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.sectionEyebrow,
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, top = 18.dp, bottom = 6.dp),
        )
    }
    playlists.forEach { playlist ->
        val selected = currentRoute is Route.PlaylistPage && currentRoute.id == playlist.id
        val open = { onNavigate(Route.PlaylistPage(playlist.id, playlist.title)) }
        if (rail) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(shapes.rounded(11.dp))
                    .then(if (selected) Modifier.background(colors.navActiveBg) else Modifier)
                    .clickable(onClick = open)
                    .semantics { contentDescription = playlist.title }
                    .testTag("sidebar_playlist_${playlist.id}"),
                contentAlignment = Alignment.Center,
            ) {
                CoverArt(
                    thumbnail = desktop.data.extras.OwnCovers.itemArt(playlist),
                    seedKey = playlist.id.ifBlank { playlist.title },
                    shape = shapes.playlistArt,
                    useSpectrumSwatch = playlist.id == LIKED_PLAYLIST_ID,
                    modifier = Modifier.size(34.dp),
                )
            }
        } else Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shapes.rounded(9.dp))
                .then(if (selected) Modifier.background(colors.navActiveBg) else Modifier)
                .clickable(onClick = open)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("sidebar_playlist_${playlist.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CoverArt(
                thumbnail = desktop.data.extras.OwnCovers.itemArt(playlist),
                seedKey = playlist.id.ifBlank { playlist.title },
                shape = shapes.playlistArt,
                useSpectrumSwatch = playlist.id == LIKED_PLAYLIST_ID,
                modifier = Modifier.size(30.dp),
            )
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) colors.navActiveText else colors.navText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * One sidebar item, the phone's TabItem for a window. Full sidebar: icon and name (Words only: the name alone), the
 * current one lifted (Floating) or flat (Docked), with the split light's mark at its start. Rail: the icon (Selected:
 * with the current one's name under it); Minimal: the phone's pill, the current one filled with ink or the accent.
 */
@Composable
private fun SidebarNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    tag: String,
    look: ItemLook,
    onClick: () -> Unit,
) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    val m = look.metrics
    val fg = if (selected) colors.navActiveText else colors.navText
    // The current item's icon in ink, the accent or the light (the phone's "The tab you're on").
    val iconMod = Modifier.size(m.icon).then(if (selected) Modifier.tabTint(look.tabTint) else Modifier)
    val markDown = Brush.verticalGradient(colors.spectrum)
    val markAcross = Brush.horizontalGradient(colors.spectrum)
    val docked = look.style == NavBarStyle.DOCKED
    val textStyle = (if (m.largeText) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium)
        .copy(fontWeight = if (selected) (if (docked) FontWeight.SemiBold else FontWeight.Medium) else FontWeight.Normal)

    if (look.style == NavBarStyle.MINIMAL) {
        val accent = look.tabTint == TabTint.ACCENT
        val bg = if (!selected) Color.Transparent else if (accent) colors.material.primary else colors.material.onSurface
        val ink = if (!selected) colors.navText else if (accent) colors.material.onPrimary else colors.material.surface
        Box(
            Modifier
                .padding(vertical = 1.dp)
                .size(m.railWidth - 22.dp, m.railWidth - 30.dp + m.itemPadding)
                .clip(CircleShape)
                .background(bg)
                .clickable(onClick = onClick)
                .semantics { this.selected = selected }
                .testTag(tag),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon, contentDescription = label, tint = ink,
                modifier = Modifier.size(m.icon + 2.dp).then(if (selected && look.tabTint == TabTint.LIGHT) Modifier.tabTint(look.tabTint) else Modifier),
            )
        }
        return
    }

    val lifted = selected && !docked
    val base = Modifier
        .then(
            if (lifted) Modifier
                .shadow(2.dp, shapes.navItem, ambientColor = Color.Black.copy(alpha = 0.08f))
                .background(colors.navActiveBg, shapes.navItem)
            else Modifier
        )
        .clip(shapes.navItem)
        .clickable(onClick = onClick)
        .semantics { this.selected = selected }
    // The split light's mark (the phone's line under the current tab): down the item's start, or under a rail's icon.
    val mark = if (!selected || !look.markShown) Modifier else Modifier.drawWithContent {
        drawContent()
        if (look.rail && !docked) {
            val w = 16.dp.toPx()
            drawRoundRect(markAcross, Offset((size.width - w) / 2, size.height - 4.dp.toPx()), Size(w, 2.dp.toPx()), CornerRadius(1.dp.toPx()))
        } else {
            val h = (if (docked) 24.dp else 16.dp).toPx()
            val w = (if (docked) 3.dp else 2.5.dp).toPx()
            drawRoundRect(markDown, Offset(if (docked) 0f else 3.dp.toPx(), (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
        }
    }.semantics { this[SelectionMark] = true }

    if (look.rail) {
        val showLabel = look.labels == NavLabels.SELECTED && selected
        Column(
            Modifier.fillMaxWidth().then(base).then(mark).padding(vertical = if (showLabel) 7.dp else m.itemPadding + 3.dp).testTag(tag),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, contentDescription = label, tint = fg, modifier = iconMod)
            if (showLabel) Text(
                label, color = fg, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp),
            )
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth().then(base).then(mark).padding(horizontal = 12.dp, vertical = m.itemPadding).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (look.labels != NavLabels.WORDS) Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = iconMod)
        Text(
            text = label,
            style = textStyle,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Words only: the name takes the current item's color (the phone's I12).
            modifier = if (selected && look.labels == NavLabels.WORDS) Modifier.tabTint(look.tabTint) else Modifier,
        )
    }
}

/** Set on the current item while its mark (the split light's line) is drawn: for tests, not read aloud. */
val SelectionMark = SemanticsPropertyKey<Boolean>("SelectionMark")

/**
 * The window's player bar: the phone's mini player for a window (Settings → Sidebar & player bar). Card is the full bar
 * along the bottom; Slim and Pill float above it as a lower piece of glass. Its buttons, its progress (a line, a fill
 * across the bar, or none) and that progress's color, the cover's tint and size, and whether it is one piece with the
 * sidebar follow the settings ([PrismDesktopTheme.settings]).
 */
@Composable
fun BottomPlayerBar(
    state: PlayerState,
    liked: Boolean,
    lyricsActive: Boolean,
    queueActive: Boolean,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenFullPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    /** The bar's ⋯ with the sleep timer, and the time left while one runs; null hides them. */
    sleep: desktop.ui.player.SleepTimerActions? = null,
) {
    val s = PrismDesktopTheme.settings
    val colors = PrismDesktopTheme.colors
    val spacing = PrismDesktopTheme.spacing
    val dark = LocalIsDark.current
    val style = s.miniPlayerStyle
    val joined = chromeJoined(s)
    // The bar takes the sidebar's Background (the phone's mini player takes the tab bar's); joined, its tint too.
    val ownFill = chromeFillColor(
        s.navBarFill, if (joined) s.view.navBarTint else NavBarTint.USUAL, colors.material.surfaceContainerHigh, colors.material.primary, dark,
    )
    val frameFill = if (ownFill.isSpecified) ownFill else colors.playerBarBg
    val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val cover = LocalArtworkColor.current
    val brush = barProgressBrush(s.view.miniProgressColor, colors.spectrum, colors.material.onSurface, colors.material.primary, cover, dark)
    val tintAlpha = barTintAlpha(s.view.miniFillStrength, dark)
    val duration = state.durationMs
    val seekTo: (Float) -> Unit = { frac -> if (duration > 0) onSeek((frac * duration).toLong()) }

    // The cover's color across the whole bar, and Fill's played part, under the bar's content. Fill: the bar itself is
    // the seek bar (a click or a drag where no button is).
    val layers: @Composable BoxScope.() -> Unit = {
        if (s.view.miniCoverColor && cover != null) Box(
            Modifier.matchParentSize().drawBehind { drawRect(cover, alpha = tintAlpha) }.testTag("player_bar_cover_tint"),
        )
        if (s.miniProgress == MiniProgress.FILL) Box(
            Modifier.matchParentSize()
                .drawBehind { if (progress > 0f) drawRect(brush, size = Size(size.width * progress, size.height), alpha = tintAlpha) }
                .pointerInput(duration) {
                    detectTapGestures { o -> if (size.width > 0) seekTo(o.x / size.width) }
                }
                .pointerInput(duration) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        if (size.width > 0) seekTo((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                }
                .testTag("player_bar_fill"),
        )
    }
    val parts = BarParts(
        state = state, liked = liked, lyricsActive = lyricsActive, queueActive = queueActive, style = style,
        progressStyle = s.miniProgress, brush = brush,
        coverSize = barCoverSize(style, s.view.miniLargeCover),
        showPrev = s.miniPrevButton, showPlay = s.view.miniPlayButton, showNext = s.miniSkipButtons,
        onToggleLike = onToggleLike, onToggleShuffle = onToggleShuffle, onPrevious = onPrevious, onTogglePlay = onTogglePlay,
        onNext = onNext, onCycleRepeat = onCycleRepeat, seekTo = seekTo, onVolumeChange = onVolumeChange, onToggleMute = onToggleMute,
        onOpenLyrics = onOpenLyrics, onOpenQueue = onOpenQueue, onOpenFullPlayer = onOpenFullPlayer, sleep = sleep,
    )

    when (style) {
        MiniPlayerStyle.CARD -> {
            val row: @Composable () -> Unit = {
                // Joined, the sidebar runs into the bar: the hairline is the page's own edge (joinedPageCorner).
                if (!joined) Box(Modifier.fillMaxWidth().height(1.dp).background(colors.playerBarBorder))
                Box(Modifier.fillMaxWidth().height(spacing.playerBarHeight)) {
                    layers()
                    BarRow(parts, Modifier.fillMaxSize().padding(horizontal = 18.dp))
                }
            }
            // Over a page background with glass on, the Glass background is glass (the phone's flat tab bar: frosted, no lens).
            if (chromeIsGlass(ownFill, joined)) {
                GlassSurface(modifier.fillMaxWidth().testTag("player_bar"), shape = RectangleCorners, elevation = 0.dp, refract = false) {
                    Column(Modifier.fillMaxWidth()) { row() }
                }
            } else Column(modifier.fillMaxWidth().background(frameFill).testTag("player_bar")) { row() }
        }
        MiniPlayerStyle.SLIM, MiniPlayerStyle.PILL -> {
            val pill = style == MiniPlayerStyle.PILL
            val shape = if (pill) RoundedCornerShape(50) else RoundedCornerShape(PrismDesktopTheme.shapes.r(16.dp))
            Box(
                modifier.fillMaxWidth().then(if (joined) Modifier.background(frameFill) else Modifier)
                    .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlassSurface(
                    Modifier.then(if (pill) Modifier.widthIn(max = 1040.dp) else Modifier).fillMaxWidth()
                        .height(barHeight(style, spacing.playerBarHeight)).testTag("player_bar"),
                    shape = shape, tint = ownFill, elevation = 6.dp,
                ) {
                    layers()
                    BarRow(parts, Modifier.fillMaxSize().padding(start = if (pill) 8.dp else 10.dp, end = if (pill) 20.dp else 14.dp))
                }
            }
        }
    }
}

/** What the bar's row draws, gathered once. */
private class BarParts(
    val state: PlayerState,
    val liked: Boolean,
    val lyricsActive: Boolean,
    val queueActive: Boolean,
    val style: MiniPlayerStyle,
    val progressStyle: MiniProgress,
    val brush: Brush,
    val coverSize: Dp,
    val showPrev: Boolean,
    val showPlay: Boolean,
    val showNext: Boolean,
    val onToggleLike: () -> Unit,
    val onToggleShuffle: () -> Unit,
    val onPrevious: () -> Unit,
    val onTogglePlay: () -> Unit,
    val onNext: () -> Unit,
    val onCycleRepeat: () -> Unit,
    val seekTo: (Float) -> Unit,
    val onVolumeChange: (Float) -> Unit,
    val onToggleMute: () -> Unit,
    val onOpenLyrics: () -> Unit,
    val onOpenQueue: () -> Unit,
    val onOpenFullPlayer: () -> Unit,
    val sleep: desktop.ui.player.SleepTimerActions? = null,
)

@Composable
private fun BarRow(p: BarParts, modifier: Modifier) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    val state = p.state
    val song = state.current
    val card = p.style == MiniPlayerStyle.CARD
    val pill = p.style == MiniPlayerStyle.PILL
    val progress = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
    val narrow = maxWidth < 760.dp
    val veryNarrow = maxWidth < 580.dp
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        // Left: what's playing.
        Row(
            modifier = if (narrow) Modifier.weight(1f).widthIn(min = 100.dp, max = 220.dp)
            else Modifier.width(if (card) 280.dp else 260.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (card && !narrow) 12.dp else 8.dp),
        ) {
            CoverArt(
                thumbnail = song?.let { desktop.data.extras.OwnCovers.artOf(it) },
                seedKey = song?.title ?: "prism",
                shape = if (pill) CircleShape else if (card) shapes.smallArt else shapes.rounded(9.dp),
                modifier = Modifier
                    .size(p.coverSize)
                    .clickable(onClick = p.onOpenFullPlayer)
                    .testTag("player_bar_cover"),
                contentDescription = song?.title ?: tr(R.string.d_album_cover),
            )
            Column(Modifier.weight(1f).clickable(onClick = p.onOpenFullPlayer)) {
                Text(
                    text = song?.title ?: tr(R.string.widget_nothing),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.material.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("player_bar_title"),
                )
                // Slim keeps one line where the song names no artist (the phone's Slim).
                val artist = song?.artistText ?: tr(R.string.d_pick_a_song_to_play)
                if (p.style != MiniPlayerStyle.SLIM || artist.isNotBlank()) Text(
                    text = artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.material.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("player_bar_artist"),
                )
            }
            val likeDesc = if (p.liked) tr(R.string.unlike) else tr(R.string.widget_like)
            Box(
                modifier = Modifier.size(32.dp).clip(shapes.pill)
                    .desktopFocusRing(shapes.pill)
                    .accessibleButtonSemantics(likeDesc)
                    .clickable(onClick = p.onToggleLike).testTag("player_bar_like"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (p.liked) ChromeIcons.HeartFilled else ChromeIcons.Heart,
                    contentDescription = likeDesc,
                    tint = if (p.liked) colors.likeActive else colors.material.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Center: the buttons, with the progress under them (Card) or beside them (Slim, Pill).
        val transport: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (narrow) 6.dp else if (card) 18.dp else 12.dp)) {
                TransportIconButton(
                    icon = if (state.smartShuffle) com.prism.music.ui.theme.PrismIcons.named("SmartShuffle") else ChromeIcons.Shuffle, description = tr(R.string.shuffle),
                    tint = if (state.shuffle) colors.material.primary else colors.navText, onClick = p.onToggleShuffle, tag = "player_bar_shuffle",
                )
                if (p.showPrev) TransportIconButton(
                    icon = ChromeIcons.Previous, description = tr(R.string.widget_previous), tint = colors.navText, onClick = p.onPrevious, tag = "player_bar_prev",
                )
                if (p.showPlay) PlayButton(state.playing, p.style, p.onTogglePlay)
                if (p.showNext) TransportIconButton(
                    icon = ChromeIcons.Next, description = tr(R.string.widget_next), tint = colors.navText, onClick = p.onNext, tag = "player_bar_next",
                )
                Box(contentAlignment = Alignment.Center) {
                    TransportIconButton(
                        icon = ChromeIcons.Repeat,
                        description = tr(R.string.d_repeat_state, state.repeat.name.lowercase()),
                        tint = if (state.repeat != RepeatMode.OFF) colors.material.primary else colors.navText,
                        onClick = p.onCycleRepeat,
                        tag = "player_bar_repeat",
                    )
                    if (state.repeat == RepeatMode.ONE) {
                        Text(text = "1", style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp), color = colors.material.primary)
                    }
                }
            }
        }
        val timeStyle = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
        val seekRow: @Composable (Modifier) -> Unit = { m ->
            // Line: the times at the line's ends. Fill (the bar is the line): the times together, "1:24 / 3:41".
            val line = p.progressStyle == MiniProgress.LINE
            Row(
                m, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (line) Arrangement.spacedBy(10.dp) else Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            ) {
                Text(formatTimeMs(state.positionMs), style = timeStyle, color = colors.searchPlaceholder, modifier = Modifier.testTag("player_bar_position"))
                if (line) {
                    InteractiveBar(fraction = progress, onChange = p.seekTo, fillBrush = p.brush, modifier = Modifier.weight(1f).testTag("player_bar_seek"))
                } else Text("/", style = timeStyle, color = colors.searchPlaceholder)
                Text(formatTimeMs(state.durationMs), style = timeStyle, color = colors.searchPlaceholder, modifier = Modifier.testTag("player_bar_duration"))
            }
        }
        val showsTime = p.progressStyle != MiniProgress.NONE
        if (card) {
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                transport()
                if (showsTime) seekRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            }
        } else {
            Row(
                Modifier.weight(1f).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            ) {
                transport()
                if (showsTime) seekRow(if (p.progressStyle == MiniProgress.LINE) Modifier.weight(1f).widthIn(max = 420.dp) else Modifier)
            }
        }

        // Right: lyrics, queue, volume; the ⋯ (with the sleep timer's time left beside it while one runs).
        val menuRoom = if (p.sleep == null) 0.dp else if (desktop.ui.player.SleepTimer.isSet(state)) 120.dp else 38.dp
        Row(
            modifier = if (narrow) Modifier.padding(start = 4.dp) else Modifier.width((if (card) 280.dp else 250.dp) + menuRoom),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!veryNarrow) {
                BarPillChip(tr(R.string.lyrics), p.lyricsActive, p.onOpenLyrics, "player_bar_lyrics")
                Spacer(Modifier.width(if (narrow) 4.dp else 8.dp))
                BarPillChip(tr(R.string.queue), p.queueActive, p.onOpenQueue, "player_bar_queue")
                Spacer(Modifier.width(if (narrow) 6.dp else 12.dp))
            }
            TransportIconButton(
                icon = if (state.volume <= 0.001f) ChromeIcons.VolumeOff else ChromeIcons.VolumeUp,
                description = if (state.volume <= 0.001f) tr(R.string.unmute) else tr(R.string.mute),
                tint = colors.navText,
                onClick = p.onToggleMute,
                tag = "player_bar_mute",
            )
            if (!narrow) {
                Spacer(Modifier.width(6.dp))
                InteractiveBar(
                    fraction = state.volume,
                    onChange = p.onVolumeChange,
                    fillColor = colors.volumeFilled,
                    modifier = Modifier.width(if (card) 84.dp else 72.dp).testTag("player_bar_volume"),
                )
            }
            if (p.sleep != null) {
                Spacer(Modifier.width(if (narrow) 4.dp else 8.dp))
                desktop.ui.player.PlayerBarMenu(state, p.sleep, colors.navText)
            }
        }
    }
    }
}

/** Play and pause: Card's filled circle, Slim's plain larger icon, Pill's circle of ink (the phone's mini player). */
@Composable
private fun PlayButton(playing: Boolean, style: MiniPlayerStyle, onClick: () -> Unit) {
    val colors = PrismDesktopTheme.colors
    val description = if (playing) tr(R.string.widget_pause) else tr(R.string.widget_play)
    val (bg, ink) = when (style) {
        MiniPlayerStyle.CARD -> colors.playButtonBg to colors.playButtonIcon
        MiniPlayerStyle.SLIM -> Color.Transparent to colors.material.onSurface
        MiniPlayerStyle.PILL -> colors.material.onSurface to colors.material.surface
    }
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(PrismDesktopTheme.shapes.pill)
            .background(bg)
            .desktopFocusRing(PrismDesktopTheme.shapes.pill)
            .accessibleButtonSemantics(description)
            .clickable(onClick = onClick)
            .testTag("player_bar_play_pause"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (playing) ChromeIcons.Pause else ChromeIcons.Play,
            contentDescription = description,
            tint = ink,
            modifier = Modifier.size(if (style == MiniPlayerStyle.SLIM) 24.dp else 18.dp),
        )
    }
}

@Composable
private fun TransportIconButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
    tag: String,
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(PrismDesktopTheme.shapes.pill)
            .desktopFocusRing(PrismDesktopTheme.shapes.pill)
            .accessibleButtonSemantics(description)
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun BarPillChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    Box(
        modifier = Modifier
            .clip(shapes.pill)
            .desktopFocusRing(shapes.pill)
            .accessibleButtonSemantics(label)
            .then(
                if (active) Modifier.background(colors.chipActiveBg)
                else Modifier.border(1.dp, colors.chipBorder, shapes.pill)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp)
            .testTag(tag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) colors.chipActiveText else colors.navText,
        )
    }
}
