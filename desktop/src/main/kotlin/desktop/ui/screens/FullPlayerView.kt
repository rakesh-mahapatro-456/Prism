package desktop.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.request.ImageRequest
import com.prism.music.R
import com.prism.music.data.BestPart
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.BleedFit
import com.prism.music.data.prefs.CoverShape
import com.prism.music.data.prefs.DeckPart
import com.prism.music.data.prefs.MenuAction
import com.prism.music.data.prefs.PanelPlayer
import com.prism.music.data.prefs.PlayerLayout
import com.prism.music.data.prefs.PlayerPart
import com.prism.music.data.prefs.PlayerTitleAlign
import com.prism.music.data.prefs.SettingsRepository
import com.prism.music.data.prefs.TonearmStyle
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.data.prefs.shows
import com.prism.music.data.prefs.showsMenuButton
import com.prism.music.tr
import com.prism.music.ui.player.CassetteTape
import com.prism.music.ui.player.CurrentLyricStrip
import com.prism.music.ui.player.FullArtworkBlurBackdrop
import com.prism.music.ui.player.LocalVisualizer
import com.prism.music.ui.player.PlayerFallbackBackdrop
import com.prism.music.ui.player.VinylRecord
import com.prism.music.ui.player.VisualizerBars
import com.prism.music.ui.player.VisualizerGlow
import com.prism.music.ui.player.VisualizerRing
import com.prism.music.ui.player.VisualizerState
import com.prism.music.ui.player.VisualizerWave
import com.prism.music.ui.player.rememberFullArtworkBlur
import com.prism.music.ui.player.rememberVisualizer
import com.prism.music.ui.player.scrubberFill
import com.prism.music.ui.theme.CoverShapes
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalHazeState
import com.prism.music.ui.theme.PrismTokens
import com.prism.music.ui.theme.glassSamplesThePage
import com.prism.music.ui.theme.glassSource
import desktop.os.ScreenAwake
import desktop.player.PlayerState
import desktop.ui.components.CoverArt
import desktop.ui.components.accessibleButtonSemantics
import desktop.ui.components.desktopFocusRing
import desktop.ui.lyrics.FullPlayerLyricsPane
import desktop.ui.lyrics.LyricsLoader
import desktop.ui.lyrics.PlayerLyrics
import desktop.ui.lyrics.rememberPlayerLyrics
import desktop.ui.player.BestPartChip
import desktop.ui.player.ButtonRow
import desktop.ui.player.ButtonRowState
import desktop.ui.player.CoverMouseAction
import desktop.ui.player.FullWindowView
import desktop.ui.player.PlayerGestureActions
import desktop.ui.player.PlayerLook
import desktop.ui.player.PlayerMenu
import desktop.ui.player.PlayerMenuActions
import desktop.ui.player.PlayerProgress
import desktop.ui.player.QualityLabel
import desktop.ui.player.QueuePanel
import desktop.ui.player.TransportControls
import desktop.ui.player.VolumeRow
import desktop.ui.player.coverMouse
import desktop.ui.player.gestureFor
import desktop.ui.player.runPlayerGesture
import desktop.ui.shared.PlayerBackground
import desktop.ui.shared.SharedDrawing
import desktop.lyrics.ui.LyricToolsWindows
import desktop.lyrics.ui.lyricToolActions
import desktop.ui.state.FullPlayerTab
import desktop.ui.theme.PrismDesktopTheme
import desktop.ui.theme.PrismIcons
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How long the cover takes to fly in from the player bar, and back (Player → Cover animation). */
const val COVER_FLIGHT_MS = 420

/** While the lyrics are open, "Hide after a moment" fades the controls this long after the mouse last moved. */
const val PANEL_CONTROLS_HIDE_MS = 3_000L

/**
 * Where the full player reopens, for "Reopen on the last page" (Player → Lyrics and the queue): the lyrics open or
 * closed and the side panel's tab, kept while Prism runs.
 */
object PlayerPageMemory {
    var lyricsOpen = true
    var tab = FullPlayerTab.UP_NEXT
    /** Mac port: the side panel (Up next / Related / About) shown or closed by the queue button. */
    var panelOpen = true

    /** Mac port: whether the side panel opens shown: as it was left with "Reopen on the last page", else shown. */
    fun panelFor(s: AppSettings): Boolean = if (s.behavior.playerRemembersPage) panelOpen else true

    /** The tab to open on: the last one with "Reopen on the last page", else Up next. */
    fun tabFor(s: AppSettings): FullPlayerTab = if (s.behavior.playerRemembersPage) tab else FullPlayerTab.UP_NEXT
}

/**
 * The full-window player. Its drawing is the phone's, shared (milestone 3, plan §3a): the background per Settings →
 * Player → Background, the cover per Player → Layout (the turning record, the tape, the cover in its shape and size, or
 * edge to edge), the visualizer, and the lyrics by the phone's renderer in the middle. Everything Settings → Player sets
 * is read here as the phone's player reads it, for a window: which parts show and in what order, the progress bar's and
 * the controls' styles, the title, the buttons and the ⋯ menu, Up next's headings and lengths, the full window view
 * (immersive), the cover flying in from the player bar, keeping the screen awake; and Keys & mouse's cover actions.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun FullPlayerView(
    state: PlayerState,
    liked: Boolean,
    activeTab: FullPlayerTab,
    onSelectTab: (FullPlayerTab) -> Unit,
    onClose: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkipTo: (Int) -> Unit,
    onRemoveAt: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    lyricsLoader: LyricsLoader = LyricsLoader.None,
    positionNow: () -> Long = { state.positionMs },
    modifier: Modifier = Modifier,
    /** "Start radio" from the song playing (Up next's header); null hides it. */
    onStartRadio: (() -> Unit)? = null,
    /** YouTube Music's Related for a song (the Related tab); null hides the tab. */
    relatedLoader: (suspend (Song) -> com.prism.music.data.model.Related)? = null,
    /** A Related song clicked: play that list from there. */
    onPlaySongs: (List<Song>, Int) -> Unit = { _, _ -> },
    /** A Related artist clicked: open their page. */
    onOpenArtist: (ArtistItem) -> Unit = {},
    /** Repeat off → all → one (beside the transport with Shuffle and repeat on). */
    onCycleRepeat: () -> Unit = {},
    /** The volume slider: Prism's own volume, 0…1 (never the computer's). */
    onVolumeChange: (Float) -> Unit = {},
    /** "From the album …" clicked: open the album (its id and title). */
    onOpenAlbum: (String, String) -> Unit = { _, _ -> },
    /** Add the song playing to a playlist; null hides the button and the menu's item. */
    onAddToPlaylist: (() -> Unit)? = null,
    /** The settings, for what the player changes itself (the right-hand time, edge to edge, the full window view). */
    prefs: SettingsRepository? = null,
    /** The sound device's name (Output device); null shows none. Read off the UI thread, now and then. */
    outputDevice: (() -> String?)? = null,
    /** Closing with the cover flying back into the player bar (Player → Cover animation: opening and closing). */
    leaving: Boolean = false,
    /** The sleep timer (the ⋯ menu's, the cover's Sleep action, and the time left under the title); null hides it. */
    sleep: desktop.ui.player.SleepTimerActions? = null,
    /** What a song extra changed ("Cover changed"), for the window's status line. */
    onMessage: (String) -> Unit = {},
    /** DJ mode on or off (desktop/sound, B20; the queue's switch); null hides it. */
    onDjMode: ((Boolean) -> Unit)? = null,
    /** Opens the Ambient / desk screen (B50) from the ⋯ menu; null hides the item. */
    onOpenAmbient: (() -> Unit)? = null,
) {
    // A lyric line clicked keeps the keyboard with the player (Space, Esc and the rest reach the window's shortcuts).
    val keys = remember { FocusRequester() }
    SharedDrawing(state, positionNow, onSeek = { onSeek(it); runCatching { keys.requestFocus() } }) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    val song = state.current
    val settings = PrismDesktopTheme.settings
    val haze = rememberHazeState()
    val glassOn = glassSamplesThePage(android.os.Build.VERSION.SDK_INT, settings.liquidGlass, settings.frostedGlass)
    val lyrics = rememberPlayerLyrics(song, lyricsLoader)
    // desktop/picture (B28): the song's music video, a picture on the player's clock (the sound stays the song's).
    val videos = desktop.video.LocalMusicVideos.current
    val videoOn = videos?.mode?.collectAsState()?.value == true
    val videoWhere = videos?.where?.collectAsState()?.value
    val videoFound = videos?.video?.collectAsState()?.value?.takeIf { it.songId == song?.id }
    val videoMissing = videos?.missing?.collectAsState()?.value == song?.id && song != null
    val videoLyrics = lyrics.lyrics.takeIf { settings.lyrics.onVideos }
    // desktop/picture (B29): the song's canvas, in the cover's place, or behind the whole window (Canvas's Full screen).
    // Not while the song's video shows.
    val canvasHub = desktop.canvas.LocalDesktopCanvas.current
    val canvasShown = canvasHub?.shown?.collectAsState()?.value
    val canvasArt = canvasShown?.takeIf { canvasHub.following?.id == song?.id && !videoOn }
    val canvasFull = desktop.canvas.canvasFillsWindow(settings, canvasArt)

    // Reopen on the last page (or on the lyrics and Up next).
    var lyricsOpen by remember { mutableStateOf(if (settings.behavior.playerRemembersPage) PlayerPageMemory.lyricsOpen else true) }
    LaunchedEffect(lyricsOpen) { PlayerPageMemory.lyricsOpen = lyricsOpen }
    LaunchedEffect(activeTab) { PlayerPageMemory.tab = activeTab }
    // Mac port: the queue button closes the side panel when it shows Up next, and opens it on Up next otherwise.
    var panelOpen by remember { mutableStateOf(PlayerPageMemory.panelFor(settings)) }
    LaunchedEffect(panelOpen) { PlayerPageMemory.panelOpen = panelOpen }
    val showQueue: () -> Unit = { panelOpen = true; onSelectTab(FullPlayerTab.UP_NEXT) }
    val toggleQueue: () -> Unit = { if (panelOpen && activeTab == FullPlayerTab.UP_NEXT) panelOpen = false else showQueue() }
    var menuOpen by remember { mutableStateOf(false) }
    var sleepOpen by remember { mutableStateOf(false) }
    if (sleepOpen && sleep != null) desktop.ui.player.SleepTimerDialog(state, sleep) { sleepOpen = false }
    // The lyric tools (B32, B33): sync the lyrics yourself, share them to LRCLIB, and the song's share card.
    val tools = desktop.ui.shared.LocalSharedParts.current.lyricTools
    val lyricTools = desktop.lyrics.ui.rememberLyricToolsState()
    LyricToolsWindows(lyricTools, tools, song, state, positionNow, onTogglePlay, onSeek, settings.shareYoutubeLinks)
    // Song extras (milestone 4, B12): credits, details, versions, cover and the listener's own best part.
    val extras = desktop.data.extras.LocalSongExtras.current
    var extraOpen by remember { mutableStateOf<desktop.ui.extras.SongExtra?>(null) }
    var bestPartOpen by remember { mutableStateOf(false) }
    // desktop/sing (B44): Sing's window, from the ⋯ menu, the row's Sing button and the one under the lyrics.
    val singParts = desktop.sing.LocalSing.current
    var singOpen by remember { mutableStateOf(false) }
    val singOn by (singParts?.sing?.on ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsState()
    if (singOpen && singParts != null && song != null) desktop.sing.SingDialog(singParts, song) { singOpen = false }
    val onSing: (() -> Unit)? = if (singParts != null && song != null && singParts.sing.canSing(song)) ({ singOpen = true }) else null

    // Keep the screen awake while the player shows (Windows' own request, let go when it closes).
    val awake = settings.behavior.playerScreenOn
    DisposableEffect(awake) {
        if (awake) ScreenAwake.hold()
        onDispose { if (awake) ScreenAwake.release() }
    }

    // The cover's flight from the player bar (and back when [leaving]).
    val flight = remember { Animatable(if (settings.view.coverFlight && !settings.reduceMotion) 0f else 1f) }
    LaunchedEffect(leaving) {
        if (leaving) flight.animateTo(0f, tween(COVER_FLIGHT_MS, easing = FastOutSlowInEasing))
        else if (flight.value < 1f) flight.animateTo(1f, tween(COVER_FLIGHT_MS, easing = FastOutSlowInEasing))
    }

    val seekBy: (Long) -> Unit = { d -> onSeek((positionNow() + d).coerceIn(0, state.durationMs.coerceAtLeast(0))) }
    val gestureActions = PlayerGestureActions(
        next = onNext, previous = onPrevious, seekBy = seekBy, togglePlay = onTogglePlay, like = onToggleLike,
        queue = showQueue, lyrics = { lyricsOpen = !lyricsOpen },
        fullBleed = { if (PlayerLookBleed.shows(settings.player.layout)) prefs?.setFullBleedArtwork(!settings.fullBleedArtwork) },
        immersive = { prefs?.setImmersivePlayer(!settings.immersivePlayer) },
        menu = { menuOpen = true },
        sleep = { if (sleep != null) sleepOpen = true },
    )
    val onMouse: (CoverMouseAction, Float) -> Unit = { action, x ->
        runPlayerGesture(settings.gestures.gestureFor(action), gestureActions, x, settings.doubleTapSeekSeconds)
    }

    // The best part, from the lyrics (the chorus coming round), as the phone finds it without its replay heatmap.
    val foundBestMs = remember(lyrics.lyrics, state.durationMs) {
        lyrics.lyrics?.takeIf { it.synced }?.let { l ->
            BestPart.chorusMs(l.lines, state.durationMs)?.let { BestPart.snap(it, l.lines.map { line -> line.timeMs }, null) }
        }
    }
    // The listener's own best part wins (Compose state: a new one shows at once).
    val bestMs = song?.let { extras?.bestParts?.mine(it.id) } ?: foundBestMs
    if (song != null && extras != null) {
        extraOpen?.let { e -> desktop.ui.extras.SongExtraDialog(e, song, extras, onMessage) { extraOpen = null } }
        if (bestPartOpen) desktop.ui.extras.BestPartDialog(
            song, state.durationMs, foundBestMs, positionNow, onListen = onSeek, extras = extras, onMessage = onMessage,
        ) { bestPartOpen = false }
    }

    val vizStyle = settings.visualizer
    val viz = rememberVisualizer(vizStyle != VisualizerStyle.OFF && !settings.reduceMotion && state.playing)
    val vizBrush: Brush = if (viz == null) SolidColor(Color.White) else
        scrubberFill(settings.visualizerColor, song?.thumbnail) ?: Brush.horizontalGradient(*PrismTokens.spectrumColors(true).toTypedArray())
    val vizColor: Color = (vizBrush as? SolidColor)?.value ?: PrismTokens.spectrumColors(true).let { it[it.size / 2].second }

    CompositionLocalProvider(LocalVisualizer provides viz) {
    Box(modifier = modifier.fillMaxSize().focusRequester(keys).focusable().testTag("full_player_view")) {
        if (settings.immersivePlayer) {
            FullWindowView(
                state, lyrics, lyricsLoader, onPrevious, onTogglePlay, onNext, seekBy,
                onExit = { prefs?.setImmersivePlayer(false) },
                cover = Modifier.coverMouse(settings.gestures, onMouse),
            )
            return@Box
        }
        Box(Modifier.fillMaxSize().glassSource(haze, glassOn, PlayerFallbackBackdrop).testTag("full_player_backdrop")) {
            PlayerBackground(song?.let { desktop.data.extras.OwnCovers.artOf(it) })
            if (canvasFull && canvasArt != null) desktop.canvas.CanvasLoop(
                canvasArt, state.playing, Modifier.fillMaxSize(), desktop.canvas.CanvasPlace.WINDOW,
                // Mac port: the player stays at the left, so with lyrics closed an upright video fills the empty right side
                panelX = if (lyricsOpen) 0f else 1f, brightness = settings.behavior.canvas.brightness,
            )
            if (viz != null && vizStyle == VisualizerStyle.GLOW) VisualizerGlow(viz, vizColor, Modifier.fillMaxSize())
        }
        if (viz != null && vizStyle == VisualizerStyle.BARS) VisualizerBars(
            viz, vizBrush,
            Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.2f).padding(start = 12.dp, end = SIDE_PANEL_WIDTH + 12.dp).testTag("full_player_viz_bars"),
        )

        val layout = settings.player.layout
        val bleed = settings.fullBleedArtwork && PlayerLookBleed.shows(layout) && settings.shows(PlayerPart.COVER)
        val roomy = bleed && settings.view.bleedRoomy
        val coverSide = PlayerLook.coverSide(layout, settings.coverSize, lyricsOpen)
        val columnWidth = if (bleed) maxOf(480.dp, PlayerLook.columnWidth(layout, settings.coverSize, lyricsOpen)) else PlayerLook.columnWidth(layout, settings.coverSize, lyricsOpen)
        val everywhere = settings.behavior.gesturesEverywhere

        // While the lyrics are open, "Hide after a moment" fades the controls when the mouse rests (they stay where they are).
        var moves by remember { mutableIntStateOf(0) }
        var controlsAway by remember { mutableStateOf(false) }
        // Over a full-window canvas the controls fade the same way, unless Canvas's "Keep the controls" is on.
        val autoHide = state.playing &&
            ((lyricsOpen && settings.view.panelPlayer == PanelPlayer.AUTO_HIDE) || (canvasFull && !settings.behavior.canvas.keepControls))
        LaunchedEffect(moves, autoHide) {
            controlsAway = false
            if (autoHide) { delay(PANEL_CONTROLS_HIDE_MS); controlsAway = true }
        }
        val deckAlpha by animateFloatAsState(if (controlsAway) 0f else 1f, tween(if (settings.reduceMotion) 0 else 300), label = "deckAlpha")

        // DJ mode's row in Up next (desktop/sound, B20): one object while nothing in it changes. A new one each time would
        // make the queue lay itself out again on every recomposition, and every mouse move above recomposes this view
        // (moves++): the window then answers that layout with another move, and the two never stop.
        val djToggle by rememberUpdatedState(onDjMode)
        val djPrefs by rememberUpdatedState(prefs)
        val queueDj = if (onDjMode == null) null else remember(state.djOn, state.djProgress, settings.djFlow) {
            desktop.ui.player.QueueDj(state.djOn, state.djProgress, settings.djFlow, { on -> djToggle?.invoke(on) }) { f -> djPrefs?.setDjFlow(f) }
        }
        Row(Modifier.fillMaxSize().onPointerEvent(PointerEventType.Move) { moves++ }) {
            // Mac port: lyrics closed, the player stays at the left (it sat in the middle of the room they leave).
            // Left column: the cover, the title and the deck under it.
            Box(
                Modifier.width(columnWidth).fillMaxHeight().testTag("full_player_column")
                    .then(if (everywhere) Modifier.coverMouse(settings.gestures, onMouse) else Modifier),
            ) {
                if (bleed) BleedCover(song, settings.view.bleedFit, roomy, flight.value, Modifier.matchParentSize())
                Column(
                    Modifier.fillMaxSize().padding(start = 52.dp, top = if (bleed) 0.dp else 56.dp, end = 24.dp, bottom = 24.dp),
                    verticalArrangement = if (layout == PlayerLayout.MINIMAL || bleed) Arrangement.Bottom else Arrangement.Top,
                ) {
                    val wide = columnWidth - 76.dp
                    val coverMouse = if (everywhere) Modifier else Modifier.coverMouse(settings.gestures, onMouse)
                    if (!bleed && settings.shows(PlayerPart.FROM_ALBUM)) song?.album?.takeIf { it.id != null }?.let { album ->
                        Text(
                            tr(R.string.from_the_album_2, album.title), style = MaterialTheme.typography.labelMedium, color = colors.fullPlayerMuted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(6.dp)).clickable { onOpenAlbum(album.id!!, album.title) }
                                .testTag("full_player_from_album"),
                        )
                    }
                    val coverShown = settings.shows(PlayerPart.COVER) && !bleed && layout != PlayerLayout.MINIMAL
                    if (layout == PlayerLayout.LYRICS && lyricsOpen) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (coverShown) {
                                // The small cover beside the lyrics: Keys & mouse → Click the small cover plays or pauses.
                                val small = if (settings.behavior.lyricsCoverPlays) Modifier.coverMouseSmall(onTogglePlay) { lyricsOpen = false }
                                    else Modifier.clickable { lyricsOpen = false }
                                PlayerCover(song, layout, coverSide, state.playing, viz, vizStyle, vizBrush, small.testTag("full_player_small_cover"), flight.value, canvasArt.takeIf { !canvasFull })
                                Spacer(Modifier.width(16.dp))
                            }
                            Column(Modifier.weight(1f)) { TitleBlock(song, state.playing, liked, onToggleLike, { menuOpen = true }, onOpenArtist, viz, vizStyle, vizBrush) }
                        }
                    } else {
                        if (coverShown) {
                            if (videos != null && videoOn && videoWhere == desktop.video.MusicVideos.Where.PLAYER && (videoFound != null || videoMissing)) {
                                // desktop/picture (B28): the video in the cover's place, as wide as the column.
                                val box = Modifier.width(wide).aspectRatio(16f / 9f).clip(RoundedCornerShape(settings.player.artCorners.dp))
                                if (videoFound != null) desktop.video.MusicVideoPicture(
                                    videos, videoFound, positionNow, state.playing, box, videoLyrics, settings.reduceMotion, desktop.video.playerVideoButtons(videos),
                                ) else desktop.video.NoMusicVideo(colors.fullPlayerMuted, box)
                            } else {
                                // Mac port: the cover gives way when the window is short, so the deck under it (its buttons,
                                // the queue's among them) always fits: the lyric line that shows with the lyrics closed
                                // pushed the button row off the window's bottom.
                                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                                    PlayerCover(
                                        song, layout, minOf(coverSide, maxHeight, maxWidth), state.playing, viz, vizStyle, vizBrush, coverMouse, flight.value,
                                        canvasArt.takeIf { !canvasFull },
                                    )
                                }
                            }
                            Spacer(Modifier.height(22.dp))
                        }
                        Box(Modifier.width(wide)) { TitleBlock(song, state.playing, liked, onToggleLike, { menuOpen = true }, onOpenArtist, viz, vizStyle, vizBrush) }
                    }
                    if (sleep != null && desktop.ui.player.SleepTimer.isSet(state)) {
                        Spacer(Modifier.height(8.dp))
                        desktop.ui.player.SleepBadge(state, { sleepOpen = true }, ink = colors.fullPlayerMuted)
                    }
                    if (menuOpen) Box {
                        PlayerMenu(menuOpen, { menuOpen = false }, settings, PlayerMenuActions(menuActions(
                            settings, song, onAddToPlaylist, onStartRadio, onOpenAlbum, onOpenArtist, { lyricsOpen = true }, showQueue,
                            onPrevious, onNext, prefs, onSleep = if (sleep != null) ({ sleepOpen = true }) else null,
                            onExtra = if (extras != null) ({ extraOpen = it }) else null, onBestPart = if (extras != null) ({ bestPartOpen = true }) else null,
                            onSing = onSing,
                        ) + lyricToolActions(lyricTools, tools, song, lyrics, state.durationMs) + desktop.canvas.canvasMenuActions(canvasHub, song, canvasArt, settings)), onAmbient = onOpenAmbient)
                    }
                    Spacer(Modifier.height(if (roomy) 8.dp else 16.dp))
                    if (!PlayerLook.controlsHidden(settings, lyricsOpen)) Column(
                        Modifier.width(wide).graphicsLayer { alpha = deckAlpha * flight.value }.testTag("full_player_deck"),
                    ) {
                        Deck(
                            settings, state, song, lyrics, lyricsOpen, liked, panelOpen && activeTab == FullPlayerTab.UP_NEXT, small = PlayerLook.smallDeck(settings, lyricsOpen) || roomy,
                            bestMs = bestMs, positionNow = positionNow, onSeek = onSeek, seekBy = seekBy, prefs = prefs,
                            onPrevious = onPrevious, onTogglePlay = onTogglePlay, onNext = onNext, onToggleShuffle = onToggleShuffle,
                            onCycleRepeat = onCycleRepeat, onVolumeChange = onVolumeChange, onToggleLyrics = { lyricsOpen = !lyricsOpen },
                            onQueue = toggleQueue, onToggleLike = onToggleLike, onAddToPlaylist = onAddToPlaylist,
                            onStartRadio = onStartRadio,
                            onShare = if (tools != null) ({ lyricTools.shareOpen = true }) else null,
                            onSing = onSing, singOn = singOn,
                        )
                        if (settings.shows(PlayerPart.OUTPUT) && outputDevice != null) OutputLine(outputDevice)
                    }
                }
            }

            // Center column: the lyrics, drawn by the phone's renderer (closed: the room goes to the cover and the deck).
            if (lyricsOpen) Box(Modifier.weight(1f).fillMaxHeight()) {
                FullPlayerLyricsPane(
                    song = song, playing = state.playing, lyricsLoader = lyricsLoader, loaded = lyrics,
                    modifier = Modifier.fillMaxSize().padding(start = 16.dp, top = 52.dp, end = 24.dp, bottom = 24.dp).graphicsLayer { alpha = flight.value },
                )
                // desktop/sing: Sing's button under the open lyrics (Lyrics & Sing → Show the Sing button), unless it's in the row.
                if (onSing != null && settings.lyrics.singButton && com.prism.music.data.prefs.PlayerButton.SING !in PlayerLook.buttons(settings)) {
                    desktop.sing.SingLyricsButton(singOn, onSing, Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 28.dp).graphicsLayer { alpha = flight.value })
                }
            } else Spacer(Modifier.weight(1f))

            // Right column: Up next / Related / About (Mac port: only while the queue button has it open).
            if (panelOpen) CompositionLocalProvider(LocalHazeState provides haze) {
                GlassSurface(
                    modifier = Modifier.width(SIDE_PANEL_WIDTH).fillMaxHeight().padding(top = 44.dp, end = 12.dp, bottom = 12.dp)
                        .graphicsLayer { alpha = flight.value }.testTag("full_player_panel"),
                    shape = shapes.card, onMedia = true, elevation = 8.dp,
                ) {
                    Column(Modifier.fillMaxSize().background(colors.fullPlayerPanelBg).padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FullPlayerTab.entries.filter { it != FullPlayerTab.RELATED || relatedLoader != null }.forEach { tab ->
                                val selected = activeTab == tab
                                Box(
                                    Modifier.clip(shapes.pill)
                                        .then(if (selected) Modifier.background(colors.fullPlayerButtonBg) else Modifier.border(1.dp, colors.fullPlayerOnBg.copy(alpha = 0.22f), shapes.pill))
                                        .clickable { onSelectTab(tab) }.padding(horizontal = 12.dp, vertical = 5.dp).testTag("queue_tab_${tab.name.lowercase()}"),
                                ) {
                                    Text(tab.label, style = MaterialTheme.typography.labelMedium, color = if (selected) colors.fullPlayerButtonIcon else colors.fullPlayerOnBg)
                                }
                            }
                            // Mac port: close the panel here too (the queue button opens it again).
                            Spacer(Modifier.weight(1f))
                            Box(
                                Modifier.clip(shapes.pill).clickable { panelOpen = false }.padding(5.dp).testTag("full_player_panel_close"),
                            ) {
                                Icon(PrismIcons.Close, tr(R.string.close), tint = colors.fullPlayerMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        when (activeTab) {
                            FullPlayerTab.UP_NEXT -> {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        tr(R.string.d_player_up_next_count, state.queue.size), style = MaterialTheme.typography.labelSmall,
                                        color = colors.fullPlayerMuted, modifier = Modifier.weight(1f),
                                    )
                                    if (onStartRadio != null && song != null) Text(
                                        tr(R.string.start_radio), style = MaterialTheme.typography.labelMedium, color = colors.fullPlayerOnBg,
                                        modifier = Modifier.clip(shapes.pill).clickable(onClick = onStartRadio).padding(horizontal = 10.dp, vertical = 4.dp).testTag("start_radio"),
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                QueuePanel(
                                    state.queue, state.index, onSkipTo, onRemoveAt, onMove, Modifier.weight(1f), smartPicks = state.smartPicks,
                                    dj = queueDj,
                                )
                            }
                            FullPlayerTab.RELATED -> if (relatedLoader != null) RelatedPanel(song, relatedLoader, onPlaySongs, onOpenArtist, Modifier.weight(1f))
                            FullPlayerTab.ABOUT -> desktop.ui.extras.SongAboutPanel(
                                song, extras, bestMs, onExtra = { extraOpen = it }, onBestPart = { bestPartOpen = true },
                                onColor = colors.fullPlayerOnBg, mutedColor = colors.fullPlayerMuted, modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // desktop/picture (B29): Canvas's "Lyrics": the line being sung stays over a full-window canvas while the controls are away.
        if (canvasFull && !lyricsOpen && settings.behavior.canvas.lyrics && controlsAway) {
            desktop.video.SungLine(lyrics.lyrics, positionNow, Modifier.align(Alignment.BottomCenter), settings.reduceMotion)
        }

        // desktop/picture (B28): the Song / Video switch, at the top in the middle.
        if (videos != null && settings.showVideoSwitch) desktop.video.VideoSwitch(
            videos, song, colors.fullPlayerOnBg, Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
        )

        // Top-left Esc pill
        Row(
            Modifier.align(Alignment.TopStart).padding(start = 20.dp, top = 14.dp).clip(shapes.pill)
                .border(1.dp, colors.fullPlayerOnBg.copy(alpha = 0.2f), shapes.pill).clickable(onClick = onClose)
                .padding(horizontal = 12.dp, vertical = 6.dp).testTag("full_player_close"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(PrismIcons.ChevronDown, tr(R.string.d_close_player), tint = colors.fullPlayerMuted, modifier = Modifier.size(14.dp))
            Text("Esc", style = MaterialTheme.typography.labelMedium, color = colors.fullPlayerMuted)
        }
        // desktop/picture (B28): the video filling the player's window (its Full screen); Esc goes back.
        if (videos != null && videoOn && videoWhere == desktop.video.MusicVideos.Where.FULL_WINDOW && videoFound != null) {
            desktop.video.FullWindowVideo(videos, videoFound, positionNow, state.playing, videoLyrics, settings.reduceMotion)
        }
    }
    }
    }
}

/** Which layouts draw a cover edge to edge (not the record, the tape, or none). */
internal object PlayerLookBleed {
    fun shows(layout: PlayerLayout) = layout != PlayerLayout.VINYL && layout != PlayerLayout.CASSETTE && layout != PlayerLayout.MINIMAL
}

/** The ⋯ menu's actions the desktop has now, for [song]. */
private fun menuActions(
    s: AppSettings, song: Song?, onAddToPlaylist: (() -> Unit)?, onStartRadio: (() -> Unit)?, onOpenAlbum: (String, String) -> Unit,
    onOpenArtist: (ArtistItem) -> Unit, openLyrics: () -> Unit, openQueue: () -> Unit, previous: () -> Unit, next: () -> Unit, prefs: SettingsRepository?,
    onSleep: (() -> Unit)? = null,
    onExtra: ((desktop.ui.extras.SongExtra) -> Unit)? = null,
    onBestPart: (() -> Unit)? = null,
    onSing: (() -> Unit)? = null,
): Map<MenuAction, () -> Unit> = buildMap {
    if (song == null) return@buildMap
    onAddToPlaylist?.let { put(MenuAction.ADD_TO_PLAYLIST, it) }
    onStartRadio?.let { put(MenuAction.RADIO, it) }
    song.album?.id?.let { id -> put(MenuAction.ALBUM) { onOpenAlbum(id, song.album!!.title) } }
    song.artists.firstOrNull { it.id != null }?.let { a -> put(MenuAction.ARTIST) { onOpenArtist(ArtistItem(a.id!!, a.name, "", null)) } }
    put(MenuAction.OPEN_LYRICS, openLyrics)
    put(MenuAction.OPEN_QUEUE, openQueue)
    put(MenuAction.PREVIOUS, previous)
    put(MenuAction.NEXT, next)
    if (prefs != null) put(MenuAction.IMMERSIVE) { prefs.setImmersivePlayer(!s.immersivePlayer) }
    onSleep?.let { put(MenuAction.SLEEP, it) }
    onExtra?.let { open ->
        put(MenuAction.CREDITS) { open(desktop.ui.extras.SongExtra.CREDITS) }
        put(MenuAction.DETAILS) { open(desktop.ui.extras.SongExtra.DETAILS) }
        if (!song.isLocal && !song.isEpisode) put(MenuAction.VERSION) { open(desktop.ui.extras.SongExtra.VERSIONS) }
        put(MenuAction.COVER) { open(desktop.ui.extras.SongExtra.COVER) }
    }
    onBestPart?.let { put(MenuAction.BEST_PART, it) }
    onSing?.let { put(MenuAction.SING, it) }
}

/** The small cover beside the lyrics, with "click plays or pauses" on: a click plays or pauses, a right-click closes the lyrics. */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.coverMouseSmall(onTogglePlay: () -> Unit, onCloseLyrics: () -> Unit): Modifier =
    this.onPointerEvent(PointerEventType.Press) { e ->
        if (e.buttons.isSecondaryPressed) onCloseLyrics() else if (e.buttons.isPrimaryPressed) onTogglePlay()
        e.changes.forEach { it.consume() }
    }

/** The parts under the title in the listener's order (Player → Under the title), each only while it's on the player. */
@Composable
private fun Deck(
    s: AppSettings, state: PlayerState, song: Song?, lyrics: PlayerLyrics, lyricsOpen: Boolean, liked: Boolean, queueShown: Boolean, small: Boolean,
    bestMs: Long?, positionNow: () -> Long, onSeek: (Long) -> Unit, seekBy: (Long) -> Unit, prefs: SettingsRepository?,
    onPrevious: () -> Unit, onTogglePlay: () -> Unit, onNext: () -> Unit, onToggleShuffle: () -> Unit, onCycleRepeat: () -> Unit,
    onVolumeChange: (Float) -> Unit, onToggleLyrics: () -> Unit, onQueue: () -> Unit, onToggleLike: () -> Unit,
    onAddToPlaylist: (() -> Unit)?, onStartRadio: (() -> Unit)?,
    /** The Share button: the song's share card (null: its link is copied). */
    onShare: (() -> Unit)? = null,
    onSing: (() -> Unit)? = null,
    singOn: Boolean = false,
) {
    val parts = PlayerLook.deckParts(s, lyricsOpen)
    val duration = state.durationMs
    parts.forEachIndexed { i, part ->
        when (part) {
            DeckPart.STRIP -> Box(Modifier.fillMaxWidth().testTag("full_player_lyric_line")) {
                lyrics.state?.let { CurrentLyricStrip(it, state.playing, onClick = onToggleLyrics) }
            }
            DeckPart.SCRUBBER -> PlayerProgress(
                state.positionMs, duration, state.playing, song?.thumbnail, onSeek,
                onToggleLength = { prefs?.setShowTrackLength(!s.showTrackLength) },
                bestMark = bestMs?.takeIf { s.shows(PlayerPart.BEST_PART) && duration > 0 }?.let { (it.toFloat() / duration).takeIf { f -> f in 0.01f..0.99f } },
                small = small,
            ) { Center(s, state, bestMs, onSeek) }
            DeckPart.TRANSPORT -> TransportControls(
                state.playing, state.shuffle, state.repeat, onPrevious, onTogglePlay, onNext, seekBy, onToggleShuffle, onCycleRepeat,
                small = small, minimal = s.player.layout == PlayerLayout.MINIMAL, smartShuffle = state.smartShuffle,
            )
            DeckPart.VOLUME -> VolumeRow(state.volume, onVolumeChange, song?.thumbnail)
            DeckPart.BUTTONS -> ButtonRow(
                PlayerLook.buttons(s), s.view.buttonsPill,
                ButtonRowState(
                    lyricsOpen, queueShown, liked, onToggleLyrics, onQueue, onToggleLike, onAddToPlaylist,
                    onShare = song?.let { sg -> onShare ?: { copyLink(sg, s.shareYoutubeLinks) } }, onRadio = onStartRadio,
                    onSing = onSing, singOn = singOn,
                ),
            )
        }
        if (i < parts.lastIndex) Spacer(Modifier.height(PlayerLook.gapAfter(part, small)))
    }
}

/** Between the times: the best part while it's still ahead in the song's first seconds, else the stream's quality. */
@Composable
private fun BoxScope.Center(s: AppSettings, state: PlayerState, bestMs: Long?, onSeek: (Long) -> Unit) {
    val at = state.positionMs
    if (bestMs != null && s.shows(PlayerPart.BEST_PART) && at < 30_000L && at < bestMs - 3_000L) {
        BestPartChip { onSeek(bestMs) }
        return
    }
    if (s.shows(PlayerPart.QUALITY)) PlayerLook.qualityText(state.format)?.let { QualityLabel(it) }
}

/** The song's link on the clipboard (Share): music.youtube.com, or youtube.com with "Share youtube.com links". */
private fun copyLink(song: Song, youtube: Boolean) {
    val link = if (youtube) "https://youtube.com/watch?v=${song.id}" else "https://music.youtube.com/watch?v=${song.id}"
    runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(link), null) }
}

/** Where the sound goes: the device's name under the controls (Output device), read now and then off the UI thread. */
@Composable
private fun OutputLine(read: () -> String?) {
    val name by produceState<String?>(null, read) {
        while (true) { value = withContext(Dispatchers.IO) { read() }; delay(5_000) }
    }
    val n = name ?: return
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().testTag("full_player_output"), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(com.prism.music.ui.theme.PrismIcons.named("Speaker"), null, tint = PrismDesktopTheme.colors.fullPlayerMuted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(n, style = MaterialTheme.typography.labelSmall, color = PrismDesktopTheme.colors.fullPlayerMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The full player's side panel (Up next, Related, About), its end gap included. */
private val SIDE_PANEL_WIDTH = 310.dp

/**
 * The title and artist as Player → Title sets them (alignment, size, weight, long titles scrolling while the song plays),
 * each artist its own link or one click asking which, the like and ⋯ buttons beside them, and the Wave visualizer behind.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TitleBlock(
    song: Song?, playing: Boolean, liked: Boolean, onToggleLike: () -> Unit, onMenu: () -> Unit, onOpenArtist: (ArtistItem) -> Unit,
    viz: VisualizerState?, vizStyle: VisualizerStyle, vizBrush: Brush,
) {
    val colors = PrismDesktopTheme.colors
    val s = PrismDesktopTheme.settings
    val centered = s.player.titleAlign == PlayerTitleAlign.CENTER
    val scale = s.player.titleSize.scale
    val base = MaterialTheme.typography.headlineSmall
    val titleStyle = base.copy(
        fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale,
        fontWeight = s.type.playerTitleWeight.title ?: FontWeight.Medium,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
    )
    val artistStyle = MaterialTheme.typography.bodyLarge.copy(
        fontWeight = s.type.playerTitleWeight.artist ?: MaterialTheme.typography.bodyLarge.fontWeight,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
    )
    val scrolls = s.player.titleScroll && playing && !s.reduceMotion
    var askArtist by remember(song?.id) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        if (viz != null && vizStyle == VisualizerStyle.WAVE) VisualizerWave(viz, vizBrush, Modifier.matchParentSize().testTag("full_player_viz_wave"))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (s.shows(PlayerPart.TITLE)) Text(
                    song?.title ?: tr(R.string.widget_nothing), style = titleStyle, color = colors.fullPlayerOnBg, maxLines = 1,
                    overflow = if (scrolls) TextOverflow.Clip else TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().then(if (scrolls) Modifier.basicMarquee(initialDelayMillis = 2_500).testTag("full_player_title_scrolling") else Modifier)
                        .testTag("full_player_title"),
                )
                if (s.shows(PlayerPart.ARTIST)) {
                    Spacer(Modifier.height(2.dp))
                    val artists = song?.artists.orEmpty()
                    val linked = artists.filter { it.id != null }
                    if (s.view.artistLinks && linked.size > 1) Row(
                        Modifier.fillMaxWidth().testTag("full_player_artist_links"),
                        horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start,
                    ) {
                        artists.forEachIndexed { i, a ->
                            if (i > 0) Text(", ", style = artistStyle, color = colors.fullPlayerMuted)
                            Text(
                                a.name, style = artistStyle, color = colors.fullPlayerMuted, maxLines = 1,
                                modifier = if (a.id != null) Modifier.clip(RoundedCornerShape(4.dp)).clickable { onOpenArtist(ArtistItem(a.id!!, a.name, "", null)) }
                                    .testTag("full_player_artist_$i") else Modifier,
                            )
                        }
                    } else Box {
                        Text(
                            listOfNotNull(song?.artistText, song?.album?.title).joinToString(" · ").ifBlank { tr(R.string.d_player_queue_hint) },
                            style = artistStyle, color = colors.fullPlayerMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().then(
                                if (linked.isEmpty()) Modifier else Modifier.clip(RoundedCornerShape(4.dp)).clickable {
                                    if (linked.size == 1) onOpenArtist(ArtistItem(linked[0].id!!, linked[0].name, "", null)) else askArtist = true
                                },
                            ).testTag("full_player_artist"),
                        )
                        DropdownMenu(askArtist, { askArtist = false }, modifier = Modifier.testTag("full_player_which_artist")) {
                            Text(tr(R.string.go_to_artist), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                            linked.forEach { a ->
                                DropdownMenuItem(text = { Text(a.name) }, onClick = { askArtist = false; onOpenArtist(ArtistItem(a.id!!, a.name, "", null)) })
                            }
                        }
                    }
                }
            }
            if (s.shows(PlayerPart.LIKE)) TitleGlyph(
                if (liked) PrismIcons.HeartFilled else PrismIcons.HeartOutline,
                if (liked) tr(R.string.unlike) else tr(R.string.widget_like), if (liked) colors.likeActive else colors.fullPlayerOnBg, "full_player_like", onToggleLike,
            )
            if (s.showsMenuButton()) TitleGlyph(PrismIcons.MoreVert, tr(R.string.song_menu), colors.fullPlayerOnBg, "full_player_menu", onMenu)
        }
    }
}

@Composable
private fun TitleGlyph(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, tint: Color, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.padding(start = 6.dp).size(34.dp).clip(CircleShape)
            .desktopFocusRing(CircleShape)
            .accessibleButtonSemantics(description)
            .clickable(onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * The cover edge to edge (Player → Edge to edge): the column's whole height from the window's left edge, fading into the
 * background on its right and at the bottom; "Whole cover" shows it uncut on a blurred copy of itself. "More room for the
 * picture" fades it later. [shown] is the flight in (0…1).
 */
@Composable
private fun BleedCover(song: Song?, fit: BleedFit, roomy: Boolean, shown: Float, modifier: Modifier) {
    val art = song?.let { desktop.data.extras.OwnCovers.artOf(it) }?.let { com.prism.music.data.model.hiResSharp(it, 1200) ?: it } // Fork fix: sharp video frames
    val fade = if (roomy) 0.24f else 0.42f
    Box(
        modifier.graphicsLayer { alpha = shown; compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height * (1f - fade), endY = size.height), blendMode = BlendMode.DstIn)
                drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width * 0.78f, endX = size.width), blendMode = BlendMode.DstIn)
            }
            .testTag("full_player_bleed_${fit.name.lowercase()}"),
    ) {
        if (fit == BleedFit.FIT) {
            FullArtworkBlurBackdrop(rememberFullArtworkBlur(art), Modifier.matchParentSize(), scrim = 0.6f)
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.matchParentSize()) {
                CoverArt(art, song?.id ?: "prism-full", RectangleShape, Modifier.align(Alignment.TopCenter).size(minOf(maxWidth, maxHeight)))
            }
        } else CoverArt(art, song?.id ?: "prism-full", RectangleShape, Modifier.matchParentSize())
        // Under the deck, a shade so the controls read over any picture.
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
    }
}

/**
 * The cover as Player → Layout draws it: the phone's turning record (Vinyl, with its tonearm as picked) or tape
 * (Cassette), else the cover in Player → Cover shape and size (Full width keeps square corners); the Ring visualizer
 * around it; easing back while paused (Shrink when paused); flying in from the player bar ([flight] 0 there, 1 in place).
 */
@Composable
private fun PlayerCover(
    song: Song?, layout: PlayerLayout, size: Dp, playing: Boolean,
    viz: VisualizerState?, vizStyle: VisualizerStyle, vizBrush: Brush, mouse: Modifier, flight: Float,
    /** The song's canvas, playing in the cover's place (desktop/picture, B29); null: the still cover. */
    canvas: com.prism.music.data.canvas.CanvasArtwork? = null,
) {
    val settings = PrismDesktopTheme.settings
    val context = LocalContext.current
    val density = LocalDensity.current
    val art = song?.let { desktop.data.extras.OwnCovers.artOf(it) }?.let { com.prism.music.data.model.hiResSharp(it, 544) ?: it } // Fork fix: sharp video frames
    val request = remember(art) { ImageRequest.Builder(context).data(art).build() }
    val fullWidth = PlayerLook.fullWidthCover(settings)
    val corners = if (fullWidth) 0.dp else settings.player.artCorners.dp
    val shape: Shape = when {
        layout == PlayerLayout.VINYL -> CircleShape
        settings.shapes.player != CoverShape.ROUNDED && layout != PlayerLayout.CASSETTE -> CoverShapes.of(settings.shapes.player, corners)
        else -> RoundedCornerShape(corners)
    }
    val scale by animateFloatAsState(
        PlayerLook.pausedScale(playing, settings.artShrinkOnPause, settings.reduceMotion, fullWidth), tween(if (settings.reduceMotion) 0 else 360), label = "coverScale",
    )
    // Where the cover sits, to fly from the player bar's cover (the window's bottom left) to here.
    var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    Box(
        Modifier.size(size).onGloballyPositioned { bounds = it.boundsInRoot() }
            .graphicsLayer {
                val k = 1f - flight
                if (k > 0f && bounds.width > 0f) {
                    val bar = with(density) { 48.dp.toPx() }
                    val fromX = with(density) { 40.dp.toPx() }
                    val fromY = bounds.bottom + with(density) { 300.dp.toPx() }
                    translationX = (fromX - bounds.center.x) * k
                    translationY = (fromY - bounds.center.y) * k
                    val small = bar / bounds.width
                    scaleX = (small + (scale - small) * flight); scaleY = scaleX
                } else { scaleX = scale; scaleY = scale }
            }
            .then(mouse)
            .testTag("full_player_cover_${layout.name.lowercase()}"),
    ) {
        if (flight < 1f) Box(Modifier.matchParentSize().testTag("full_player_cover_flying"))
        if (viz != null && vizStyle == VisualizerStyle.RING) {
            val cornerPx = with(density) { corners.toPx() }
            VisualizerRing(
                viz, vizBrush, round = layout == PlayerLayout.VINYL, cornerPx = cornerPx, modifier = Modifier.matchParentSize().testTag("full_player_viz_ring"),
                aspect = if (layout == PlayerLayout.CASSETTE) 0.64f else 1f,
            )
        }
        when (layout) {
            PlayerLayout.VINYL -> VinylRecord(request, playing, settings.vinylTonearm, Modifier.fillMaxSize(), turntable = settings.player.tonearm == TonearmStyle.TURNTABLE)
            PlayerLayout.CASSETTE -> CassetteTape(request, playing, Modifier.fillMaxSize())
            // Fork fix: the cover at the size it's drawn (a Retina screen's pixels), not the list's small thumbnail
            // (60–226 px from YouTube Music), which was stretched blurry; video frames ask for maxres (hiResSharp).
            else -> CoverArt(
                thumbnail = song?.let { desktop.data.extras.OwnCovers.artOf(it) }?.let { com.prism.music.data.model.hiResSharp(it, 1200) ?: it },
                seedKey = song?.title ?: "prism-full", shape = shape,
                modifier = Modifier.fillMaxSize().shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.5f)),
                contentDescription = song?.title ?: tr(R.string.d_cover),
            )
        }
        if (canvas != null && layout != PlayerLayout.VINYL && layout != PlayerLayout.CASSETTE) {
            desktop.canvas.CanvasLoop(canvas, playing, Modifier.fillMaxSize().clip(shape))
        }
    }
}

