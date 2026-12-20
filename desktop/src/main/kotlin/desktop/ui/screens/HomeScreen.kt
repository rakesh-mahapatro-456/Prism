package desktop.ui.screens

import androidx.compose.foundation.Image
import com.prism.music.data.ExplicitFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.Strings
import com.prism.music.data.foryou.Discover
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.data.model.quickPicks
import com.prism.music.data.model.speedDial
import com.prism.music.data.prefs.HomeHeader
import com.prism.music.data.prefs.HomeSections
import com.prism.music.data.prefs.HomeShortcut
import com.prism.music.data.prefs.QuickPicksSource
import com.prism.music.data.prefs.RecentShows
import com.prism.music.tr
import desktop.data.ListeningData
import desktop.data.MusicSource
import desktop.data.Played
import desktop.data.mergeLikedVideos
import desktop.data.recentAlbums
import desktop.data.recentSongs
import desktop.ui.components.BrowseCard
import desktop.ui.components.CoverArt
import desktop.ui.components.ScreenEmptyState
import desktop.ui.components.ScreenErrorState
import desktop.ui.components.ScreenLoadingState
import desktop.ui.components.ShelfSection
import desktop.ui.components.openBrowseItem
import desktop.ui.state.Route
import desktop.ui.theme.PrismDesktopTheme
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import com.prism.music.ui.theme.PrismIcons as PhoneIcons

/** The greeting for [hour] (the phone's hours), with no words of the listener's own. */
fun greetingForHour(hour: Int): String = homeGreeting(com.prism.music.data.prefs.AppSettings(), hour)

/** YouTube's Home shelves as shown: without explicit songs when "Hide them" is set (#216), and none left empty. */
internal fun homeShelves(shelves: List<Shelf>, explicit: com.prism.music.data.prefs.ExplicitContent): List<Shelf> =
    shelves.map { it.copy(items = ExplicitFilter.items(explicit, it.items)) }.filter { it.items.isNotEmpty() }

private sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Ready(val shelves: List<Shelf>) : HomeUiState
    data class Error(val message: String) : HomeUiState
}

/**
 * Home, laid out by Settings → Home & library as on the phone: the top (greeting, none, a picture or the playing cover),
 * then Customize Home's sections in their order (shortcut tiles, Quick picks, Made for you, Recently played, Liked songs,
 * Speed dial, YouTube's shelves), YouTube's other shelves when "Add new sections automatically" is on, and the
 * Customize Home button at the end.
 */
@Composable
fun HomeScreen(
    musicSource: MusicSource,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onNavigate: (Route) -> Unit,
    modifier: Modifier = Modifier,
    /** Made for you (Prism's own mixes from this computer's plays); none shows nothing. */
    forYou: desktop.foryou.ForYouHome = desktop.foryou.ForYouHome.None,
    /** This computer's plays and likes (Recently played, Liked songs, Speed dial, Prism's Quick picks). */
    listening: ListeningData = ListeningData.None,
    /** The signed-in account's name, for "Show your name". */
    accountName: String? = null,
    /** The song playing, for the "Now playing" top. */
    nowPlaying: Song? = null,
    /** A Quick pick's radio ("Quick picks start a radio"); null plays the picks in order. */
    onStartRadio: ((Song) -> Unit)? = null,
    /** The holiday mixes and New from your artists (none: those sections stay empty). */
    extras: desktop.foryou.HomeExtras = desktop.foryou.HomeExtras.None,
    /** Replay, for its card (the year so far) and last month's recap. */
    replay: desktop.replay.Replay = desktop.replay.Replay.None,
    /** The songs of one of Prism's own playlists (`prism:…`) pinned to Home, here or on a paired phone. */
    ownSongs: suspend (String) -> List<Song>? = { null },
) {
    val settings = PrismDesktopTheme.settings
    val spacing = PrismDesktopTheme.spacing

    // Made for you is made (or brought up to date) each time Home opens, off the UI thread.
    LaunchedEffect(forYou) { forYou.onHomeShown() }
    val ownMixes by forYou.mixes.collectAsState()
    val hasOwnMixes = !ownMixes.isNullOrEmpty()

    var retryTick by remember { mutableIntStateOf(0) }
    var uiState by remember(musicSource) { mutableStateOf<HomeUiState>(HomeUiState.Loading) }
    LaunchedEffect(musicSource, retryTick) {
        uiState = HomeUiState.Loading
        uiState = runCatching { musicSource.home(forceRefresh = retryTick > 0) }
            .fold(
                onSuccess = { HomeUiState.Ready(it) },
                onFailure = { HomeUiState.Error(it.message ?: tr(R.string.d_home_error)) },
            )
    }
    // #216: "Hide them" leaves explicit songs off Home's shelves and rows (albums, artists and playlists stay).
    val explicit = settings.behavior.explicitContent
    val playsAll by produceState(emptyList<Played>(), listening) { value = runCatching { listening.plays() }.getOrDefault(emptyList()) }
    val plays = remember(playsAll, explicit) { playsAll.filter { ExplicitFilter.shows(explicit, it.song) } }
    val likedAll by produceState(emptyList<Song>(), listening) { value = runCatching { listening.liked() }.getOrDefault(emptyList()) }
    val liked = remember(likedAll, settings.mergeLikedVideos, explicit) { ExplicitFilter.shown(explicit, mergeLikedVideos(likedAll, settings.mergeLikedVideos)) }
    val recent = remember(plays) { recentSongs(plays) }
    val yourLists = remember(plays, likedAll) { YourLists.of(plays, likedAll) }
    val ownSources = remember(musicSource, listening, extras, ownSongs) {
        OwnSections.Sources(
            music = musicSource, plays = { listening.plays() }, likedSince = { listening.likedSince(it) },
            holidayMix = { id -> extras.holidays?.mix(id)?.songs.orEmpty() },
            own = { id -> ownSongs(id) },
        )
    }
    // New from your artists: a look round the artists played here (and the library's) when one is due.
    val wantsReleases = settings.home.layout.any { it.key == HomeSections.NEW_RELEASES && it.visible }
    LaunchedEffect(extras, wantsReleases) {
        if (wantsReleases) extras.lookForReleases {
            val played = desktop.data.playCounts(listening.plays(System.currentTimeMillis() - 90 * DAY_MS))
                .mapNotNull { (song, _) -> song.artists.firstOrNull { !it.id.isNullOrBlank() }?.let { desktop.foryou.NewReleases.Artist(it.id!!, it.name) } }
                .distinctBy { it.id }
            val library = runCatching { musicSource.library().artists }.getOrDefault(emptyList()).map { desktop.foryou.NewReleases.Artist(it.id, it.title) }
            desktop.foryou.NewReleases.watchList(played, library)
        }
    }

    Column(modifier = modifier.fillMaxSize().testTag("screen_home")) {
        val shown = remember(uiState, explicit) { (uiState as? HomeUiState.Ready)?.let { HomeUiState.Ready(homeShelves(it.shelves, explicit)) } ?: uiState }
        when (val state = shown) {
            HomeUiState.Loading -> {
                HomeTop(recent, accountName, nowPlaying, onNavigate)
                ScreenLoadingState(label = tr(R.string.d_home_loading), tag = "home_loading", modifier = Modifier.weight(1f))
            }
            is HomeUiState.Error -> {
                HomeTop(recent, accountName, nowPlaying, onNavigate)
                ScreenErrorState(
                    title = tr(R.string.d_home_error), message = state.message, onRetry = { retryTick++ },
                    tag = "home_error", retryTag = "home_retry", modifier = Modifier.weight(1f),
                )
            }
            is HomeUiState.Ready -> {
                if (state.shelves.isEmpty() && !hasOwnMixes && recent.isEmpty() && liked.isEmpty()) {
                    HomeTop(recent, accountName, nowPlaying, onNavigate)
                    ScreenEmptyState(
                        title = tr(R.string.d_home_empty_title), subtitle = tr(R.string.d_home_empty_subtitle),
                        tag = "home_empty", modifier = Modifier.weight(1f),
                    )
                } else {
                    val blocks = remember(settings, state.shelves, accountName) { homeBlocks(settings, state.shelves, accountName?.ifBlank { null }) }
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    ) {
                        HomeTop(recent, accountName, nowPlaying, onNavigate)
                        Spacer(Modifier.height(spacing.md))
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.xl),
                            verticalArrangement = Arrangement.spacedBy(spacing.lg),
                        ) {
                            // Support Prism's 100-hour card (desktop.support): once, by the phone's rules.
                            desktop.support.SupportHomeCard(settings)
                            var youtubeIndex = 0
                            blocks.forEach { block ->
                                when (block) {
                                    is HomeBlock.Tiles -> ShortcutTiles(recent, onNavigate, onPlaySongs)
                                    is HomeBlock.QuickPicks -> QuickPicksSection(block.title, state.shelves, accountName, plays, liked, onPlaySongs, onStartRadio)
                                    is HomeBlock.MadeForYou -> {
                                        val mixes by forYou.mixes.collectAsState()
                                        MixShelf(block.title, mixes.orEmpty(), "home_made_for_you", onOpen = { onNavigate(Route.Mix(it.id, it.title)) })
                                        // New to you and Deep cuts beside it while Made for you is set to add them (desktop.foryou).
                                        if (forYou.discoverOnHome && blocks.none { it is HomeBlock.Discover }) DiscoverShelves(forYou, onNavigate)
                                    }
                                    is HomeBlock.Discover -> {
                                        val discovered by forYou.discovered.collectAsState()
                                        val which = if (block.key == HomeSections.NEW_TO_YOU) Discover.NEW else Discover.DEEP
                                        val tag = if (block.key == HomeSections.NEW_TO_YOU) "home_new_to_you" else "home_deep_cuts"
                                        discovered[which]?.let { MixShelf(block.title, listOf(it), tag, onOpen = { m -> onNavigate(Route.Mix(m.id, m.title)) }) }
                                    }
                                    is HomeBlock.Recent -> RecentSection(block.title, plays, recent, onPlaySongs, onNavigate)
                                    is HomeBlock.Liked -> if (liked.isNotEmpty()) SongCards(block.title, liked.take(20), "home_liked", onPlaySongs, onNavigate)
                                    is HomeBlock.Replay -> desktop.replay.ui.ReplayHomeSection(replay, onNavigate)
                                    is HomeBlock.SpeedDial -> SpeedDialSection(block.title, state.shelves, accountName, plays, recent, liked, onPlaySongs, onNavigate)
                                    is HomeBlock.YouTube -> ShelfSection(
                                        shelf = block.shelf.copy(title = block.title),
                                        tagPrefix = "home_shelf_${youtubeIndex++}",
                                        onPlaySongs = onPlaySongs,
                                        onNavigate = onNavigate,
                                    )
                                    is HomeBlock.Yours -> YoursSection(block, yourLists, onPlaySongs, onNavigate)
                                    is HomeBlock.NewReleases -> NewReleasesSection(block.title, extras, onPlaySongs, onNavigate)
                                    is HomeBlock.Holiday -> HolidaySection(block.title, extras, onNavigate)
                                    is HomeBlock.OnThisDay -> OnThisDaySection(block.title, plays, onPlaySongs, onNavigate)
                                    is HomeBlock.Genres -> GenresSection(block.title, likedAll, listening, onNavigate)
                                    is HomeBlock.Moods -> MoodsSection(block.title, musicSource, onNavigate)
                                    is HomeBlock.Own -> OwnSection(block, ownSources, onPlaySongs, onNavigate)
                                }
                            }
                            if (settings.home.customizeButton) CustomizeHomeButton { onNavigate(Route.Settings(CUSTOMIZE_PAGE)) }
                            Spacer(Modifier.height(spacing.lg))
                        }
                    }
                }
            }
        }
    }
}

/** The settings page Home's Customize button opens (Settings → Home & library, where Customize Home is). */
internal const val CUSTOMIZE_PAGE = "home_library"

@Composable
private fun DiscoverShelves(forYou: desktop.foryou.ForYouHome, onNavigate: (Route) -> Unit) {
    val discovered by forYou.discovered.collectAsState()
    discovered[Discover.NEW]?.let { MixShelf(tr(R.string.section_new_to_you), listOf(it), "home_new_to_you", onOpen = { m -> onNavigate(Route.Mix(m.id, m.title)) }) }
    discovered[Discover.DEEP]?.let { MixShelf(tr(R.string.section_deep_cuts), listOf(it), "home_deep_cuts", onOpen = { m -> onNavigate(Route.Mix(m.id, m.title)) }) }
}

/**
 * The top of Home (Customize Home → Top of Home): the date and greeting (the listener's own words when set), their
 * name, the Continue line; nothing but the shortcut hint ("Just the buttons"); or the greeting over a picture or the
 * playing cover, at the chosen height, fading into the page.
 */
@Composable
private fun HomeTop(recent: List<Song>, accountName: String?, nowPlaying: Song?, onNavigate: (Route) -> Unit) {
    val settings = PrismDesktopTheme.settings
    val spacing = PrismDesktopTheme.spacing
    val header = settings.home.header
    val greeting = homeGreeting(settings, LocalTime.now().hour)
    val dateLabel = remember {
        val locale = Strings.activeLocale()
        LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale)).uppercase(locale)
    }
    val pictured = header == HomeHeader.PICTURE || header == HomeHeader.NOW_PLAYING
    if (!pictured) {
        Box(Modifier.fillMaxWidth().padding(horizontal = spacing.xl).padding(top = spacing.md)) {
            HomeTopRow(greeting, dateLabel, showGreeting = header != HomeHeader.NONE, recent, accountName, onNavigate)
        }
        return
    }
    Box(Modifier.fillMaxWidth().height(settings.home.headerHeight.dp.dp).testTag(if (header == HomeHeader.PICTURE) "home_header_picture" else "home_header_now_playing")) {
        val fade = Modifier.matchParentSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0.45f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }
        if (header == HomeHeader.NOW_PLAYING) {
            val song = nowPlaying ?: recent.firstOrNull()
            val frost = com.prism.music.ui.components.rememberFrost(song?.thumbnail)
            Box(fade) {
                if (frost != null) Image(frost.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else if (song != null) CoverArt(song.thumbnail, song.id, shape = androidx.compose.ui.graphics.RectangleShape, modifier = Modifier.fillMaxSize().blur(48.dp))
            }
        } else {
            // The design or photo kept for it (the picture picker is a follow-up; the default is Aurora).
            val (style, photo) = com.prism.music.ui.theme.Backdrop.parse(settings.home.headerPicture)
            com.prism.music.ui.theme.BackdropLayer(style, photo, 0f, settings.backdropMotion && !settings.reduceMotion, fade)
        }
        Box(Modifier.align(Alignment.BottomStart).padding(horizontal = spacing.xl).padding(bottom = spacing.md)) {
            HomeTopRow(greeting, dateLabel, showGreeting = true, recent, accountName, onNavigate)
        }
    }
}

@Composable
private fun HomeTopRow(greeting: String, dateLabel: String, showGreeting: Boolean, recent: List<Song>, accountName: String?, onNavigate: (Route) -> Unit) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    val settings = PrismDesktopTheme.settings
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
        if (showGreeting) Column(Modifier.weight(1f)) {
            Text(dateLabel, style = MaterialTheme.typography.labelSmall, color = colors.material.onSurfaceVariant, modifier = Modifier.testTag("home_date"))
            Spacer(Modifier.height(2.dp))
            Text(greeting, style = MaterialTheme.typography.displayMedium, color = colors.material.onSurface, maxLines = 2, modifier = Modifier.testTag("home_greeting"))
            val name = accountName?.takeIf { it.isNotBlank() } ?: settings.accountName
            if (settings.greetingShowName && name.isNotBlank()) Text(
                name, style = MaterialTheme.typography.bodyMedium, color = colors.material.onSurfaceVariant, modifier = Modifier.testTag("home_name"),
            )
            if (settings.home.continueLine) ContinueLine(recent, onNavigate)
        } else Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.padding(top = 4.dp).clip(shapes.hintPill).background(colors.hintPillBg).padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(tr(R.string.d_home_shortcuts_hint), style = MaterialTheme.typography.labelMedium, color = colors.hintPillText)
            }
            // Mac port: the phone's "Customize button at the top" (on by default): only the one at the end of Home showed,
            // below every section.
            if (settings.home.customizeTopButton) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.padding(top = 4.dp).clip(CircleShape).background(colors.hintPillBg)
                        .clickable { onNavigate(Route.Settings(CUSTOMIZE_PAGE)) }.padding(8.dp).testTag("home_customize_top"),
                ) {
                    Icon(PhoneIcons.Customize, tr(R.string.customize_home), Modifier.size(18.dp), tint = colors.hintPillText)
                }
            }
        }
    }
}

/** "Continue <album>" under the greeting (Settings → Home & library → Continue line): the last album played. */
@Composable
private fun ContinueLine(recent: List<Song>, onNavigate: (Route) -> Unit) {
    val album = recent.firstNotNullOfOrNull { s -> s.album?.takeIf { !it.id.isNullOrBlank() && it.title.isNotBlank() } } ?: return
    val colors = PrismDesktopTheme.colors
    val label = tr(R.string.continue_text, album.title)
    Row(
        Modifier.padding(top = 10.dp).clip(CircleShape).background(colors.tileSurface).border(1.dp, colors.chipBorder, CircleShape)
            .clickable(onClickLabel = label) { onNavigate(Route.Album(album.id!!, album.title)) }
            .padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 7.dp)
            .testTag("home_continue"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 20.dp, height = 3.dp).clip(CircleShape).background(PrismDesktopTheme.spectrumBrush(colors)))
        Spacer(Modifier.width(9.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.material.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(4.dp))
        Icon(PhoneIcons.ChevronRight, null, Modifier.size(16.dp), tint = colors.material.onSurfaceVariant)
    }
}

/**
 * The shortcut tiles (Customize Home → Shortcut tiles, in their order) and the recently played albums after them
 * (Recently played albums: 0 to 6). Downloads, the equalizer and Listen together have no page on the desktop yet, so
 * their tiles don't show.
 */
@Composable
private fun ShortcutTiles(recent: List<Song>, onNavigate: (Route) -> Unit, onPlaySongs: (List<Song>, Int) -> Unit) {
    val settings = PrismDesktopTheme.settings
    data class Tile(val key: String, val title: String, val icon: ImageVector?, val song: Song?, val onClick: () -> Unit)
    val tiles = buildList {
        settings.home.shortcuts.filter { it in desktopShortcuts }.forEach { sc ->
            val (icon, route) = when (sc) {
                HomeShortcut.LIKED -> PhoneIcons.named("Heart") to Route.PlaylistPage(desktop.ui.chrome.LIKED_PLAYLIST_ID, com.prism.music.tr(com.prism.music.R.string.liked_songs))
                HomeShortcut.REPLAY -> PhoneIcons.History to Route.Replay
                HomeShortcut.LIBRARY -> PhoneIcons.named("Library") to Route.Library
                HomeShortcut.MOODS -> PhoneIcons.named("Mood") to Route.Explore
                else -> PhoneIcons.Search to Route.Search("")
            }
            add(Tile("home_tile_${sc.name}", sc.label, icon, null) { onNavigate(route) })
        }
        recentTiles(recent, settings.home.recentTiles).forEach { s ->
            val album = s.album?.id?.takeIf { it.isNotBlank() }
            add(Tile("home_recent_tile_${album ?: s.id}", s.album?.title?.takeIf { it.isNotBlank() } ?: s.title, null, s) {
                if (album != null) onNavigate(Route.Album(album, s.album?.title.orEmpty())) else onPlaySongs(listOf(s), 0)
            })
        }
    }
    if (tiles.isEmpty()) return
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    // Two to four across, as wide as the window lets them be.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().testTag("home_tiles")) {
        val across = when { maxWidth > 900.dp -> 4; maxWidth > 560.dp -> 3; else -> 2 }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.chunked(across).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { t ->
                        Row(
                            Modifier.weight(1f).height(56.dp).clip(shapes.rounded(12.dp)).background(colors.tileSurface)
                                .clickable(onClick = t.onClick).testTag(t.key),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (t.song != null) CoverArt(t.song.thumbnail, t.song.album?.id ?: t.song.id, shape = shapes.smallArt, modifier = Modifier.size(56.dp))
                            else Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                Icon(t.icon!!, null, Modifier.size(22.dp), tint = colors.material.primary)
                            }
                            Text(
                                t.title, style = MaterialTheme.typography.titleSmall, color = colors.material.onSurface, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp),
                            )
                        }
                    }
                    repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * Quick picks: Prism's (made around the artists played here) or YouTube Music's own (Customize Home → Quick picks
 * from). A click plays the pick and its radio when "Quick picks start a radio" is on, else the picks in order.
 */
@Composable
private fun QuickPicksSection(
    title: String, shelves: List<Shelf>, accountName: String?, plays: List<Played>, liked: List<Song>,
    onPlaySongs: (List<Song>, Int) -> Unit, onStartRadio: ((Song) -> Unit)?,
) {
    val settings = PrismDesktopTheme.settings
    val youtube = remember(shelves, accountName) {
        shelves.quickPicks(accountName?.ifBlank { null })?.items?.filterIsInstance<SongItem>()?.map { it.song }.orEmpty()
    }
    val fromYouTube = settings.behavior.quickPicksSource == QuickPicksSource.YOUTUBE
    val picks = remember(youtube, plays, liked, fromYouTube) {
        (if (fromYouTube) youtube else prismQuickPicks(youtube, plays, liked)).filter { !it.unavailable }
    }
    if (picks.isEmpty()) return
    val radio = settings.quickPicksRadio
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    Column(Modifier.fillMaxWidth().testTag(if (fromYouTube) "home_quick_picks_youtube" else "home_quick_picks")) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = colors.material.onSurface, maxLines = 1)
        Spacer(Modifier.height(12.dp))
        // Columns of four rows, side by side, as YouTube Music lays them out.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            picks.chunked(4).forEachIndexed { col, four ->
                Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    four.forEachIndexed { i, song ->
                        val idx = col * 4 + i
                        Row(
                            Modifier.fillMaxWidth().clip(shapes.rounded(10.dp)).clickable {
                                if (radio && onStartRadio != null) onStartRadio(song) else onPlaySongs(picks, idx)
                            }.padding(4.dp).testTag("home_pick_${song.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverArt(song.thumbnail, song.id, shape = shapes.smallArt, modifier = Modifier.size(48.dp), contentDescription = song.title)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(song.title, style = MaterialTheme.typography.titleSmall, color = colors.material.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artistText, style = MaterialTheme.typography.bodySmall, color = colors.material.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Recently played (Settings → Home & library → Recently played shows): the songs, or the albums they came from. */
@Composable
private fun RecentSection(title: String, plays: List<Played>, recent: List<Song>, onPlaySongs: (List<Song>, Int) -> Unit, onNavigate: (Route) -> Unit) {
    val settings = PrismDesktopTheme.settings
    val albums = remember(plays) { recentAlbums(plays) }
    if (settings.behavior.recentShows == RecentShows.COLLECTIONS && albums.isNotEmpty()) {
        ShelfSection(Shelf(title, items = albums), tagPrefix = "home_recent_albums", onPlaySongs = onPlaySongs, onNavigate = onNavigate)
    } else if (recent.isNotEmpty()) {
        SongCards(title, recent.take(20), "home_recent", onPlaySongs, onNavigate)
    }
}

@Composable
private fun SongCards(title: String, songs: List<Song>, tag: String, onPlaySongs: (List<Song>, Int) -> Unit, onNavigate: (Route) -> Unit) {
    ShelfSection(Shelf(title, items = songs.map(::SongItem)), tagPrefix = tag, onPlaySongs = onPlaySongs, onNavigate = onNavigate)
}

/**
 * Speed dial: YouTube Music's tiles, then the ones most played here (unless "YouTube Music's only"; yours first with
 * "Your plays first"), in pages of three across and 3, 5 or 6 rows (Speed dial rows), side by side.
 */
@Composable
private fun SpeedDialSection(
    title: String, shelves: List<Shelf>, accountName: String?, plays: List<Played>, recent: List<Song>, liked: List<Song>,
    onPlaySongs: (List<Song>, Int) -> Unit, onNavigate: (Route) -> Unit,
) {
    val settings = PrismDesktopTheme.settings
    val dial = remember(shelves, accountName) { shelves.speedDial(accountName?.ifBlank { null }) }
    val youtubeOnly = settings.speedDialYouTubeOnly && (dial?.items?.size ?: 0) >= 3
    val rows = speedDialRows(settings.home.speedDialRows)
    val items = remember(dial, plays, recent, liked, youtubeOnly, settings.behavior.speedDialYoursFirst, rows) {
        speedDialTiles(
            dial?.items.orEmpty(), speedDialFromPlays(plays), (recent + liked).filter { !it.isEpisode && !it.isLive }.map(::SongItem),
            youtubeOnly, settings.behavior.speedDialYoursFirst, rows,
        )
    }
    val pages = remember(items, youtubeOnly, rows) { speedDialPages(items, keepShortPage = youtubeOnly, rows = rows) }
    if (pages.isEmpty()) return
    val colors = PrismDesktopTheme.colors
    val rowSongs = remember(items) { items.filterIsInstance<SongItem>().map { it.song } }
    Column(Modifier.fillMaxWidth().testTag("home_speed_dial")) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = colors.material.onSurface, maxLines = 1)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            pages.forEachIndexed { p, page ->
                Column(Modifier.testTag("home_dial_page_$p"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    page.chunked(3).forEachIndexed { r, three ->
                        Row(Modifier.testTag("home_dial_page_${p}_row_$r"), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            three.forEach { item -> DialTile(item) { openBrowseItem(item, rowSongs, onPlaySongs, onNavigate) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DialTile(item: BrowseItem, onClick: () -> Unit) {
    val shapes = PrismDesktopTheme.shapes
    val colors = PrismDesktopTheme.colors
    Box(Modifier.size(112.dp).clip(shapes.tile).clickable(onClick = onClick).testTag("home_dial_tile_${item.id}")) {
        CoverArt(item.thumbnail, item.id.ifBlank { item.title }, shape = shapes.tile, modifier = Modifier.fillMaxSize(), contentDescription = item.title)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.65f))))
        Text(
            item.title, style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
        )
    }
}

/** "Customize Home" at the end of Home (Settings → Home & library → Customize button on Home): opens Home's settings. */
@Composable
private fun CustomizeHomeButton(onClick: () -> Unit) {
    val colors = PrismDesktopTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.Center) {
        Row(
            Modifier.clip(CircleShape).background(colors.tileSurface).border(1.dp, colors.chipBorder, CircleShape)
                .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 11.dp).testTag("home_customize"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PhoneIcons.Customize, null, Modifier.size(18.dp), tint = colors.material.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(tr(R.string.customize_home), style = MaterialTheme.typography.labelLarge, color = colors.material.onSurface)
        }
    }
}

/** Placeholder screen for routes not yet connected (e.g., Replay). */
@Composable
fun PlaceholderSectionScreen(
    title: String,
    subtitle: String,
    tag: String,
    modifier: Modifier = Modifier,
) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    val spacing = PrismDesktopTheme.spacing

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = spacing.xl, vertical = spacing.lg)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = colors.material.onSurface,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.material.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shapes.card)
                .background(colors.tileSurface)
                .padding(24.dp),
        ) {
            Text(
                text = tr(R.string.d_coming_soon_search),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.material.onSurfaceVariant,
            )
        }
    }
}
