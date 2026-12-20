package desktop.app

import desktop.data.keepPlayingInTray
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.prism.music.data.db.LyricsDao
import com.prism.music.data.db.MemoryLyricsDao
import com.prism.music.data.MoodsCache
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.lyrics.LyricsRepository
import com.prism.music.data.prefs.SettingsRepository
import com.prism.music.data.prefs.ThemeMode
import desktop.data.YouTubeLibraryActions
import desktop.signin.followLikes
import desktop.data.YouTubeLibraryRemote
import desktop.data.YouTubeMusicSource
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import desktop.net.StreamHttp
import desktop.os.WindowsMedia
import desktop.signin.Account
import desktop.signin.SignInController
import desktop.signin.SignInStore
import desktop.signin.connect.PairingStore
import desktop.player.PlayerController
import desktop.ui.PrismDesktopShell
import desktop.ui.components.DesktopImageLoader
import desktop.ui.components.LocalDesktopImageLoader
import desktop.ui.debug.FakePlayer
import desktop.ui.lyrics.RepositoryLyricsLoader
import desktop.ui.mini.MiniPlayerWindow
import desktop.ui.state.DesktopNavigator
import desktop.ui.state.Route
import desktop.ui.state.YouTubeMusicSearchSource
import desktop.ui.theme.PrismDesktopTheme
import java.awt.AWTEvent
import java.awt.Frame
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import java.io.File
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import kotlinx.coroutines.launch
import com.prism.music.data.stream.StreamResolver

/**
 * The player: Prism's own [StreamResolver] picks each song's stream and [DesktopPlayer] plays it. `-Dprism.fakePlayer`
 * runs the screens on the silent [FakePlayer] instead; `-Dprism.volume=0` starts the real one silent (checks, tests).
 */
internal fun createPlayerController(
    net: StreamHttp, settings: SettingsRepository, inner: InnerTube,
    ytm: YouTubeMusic? = null,
    loudness: desktop.player.LoudnessStore = desktop.player.LoudnessStore(null),
    heard: com.prism.music.playback.SessionHeard? = null,
    corrections: desktop.data.HeadphoneCorrections? = null,
    eqPresets: com.prism.music.data.prefs.EqPresetStore? = null,
    podcasts: desktop.podcasts.DesktopPodcasts? = null,
    // desktop/sound: where the song scan keeps what it finds (the prefs folder and the song_traits table).
    dataDir: File? = null,
    database: desktop.data.DesktopDatabase? = null,
    /** desktop/sing: while Sing is on, songs play in its key. */
    sing: desktop.sing.DesktopSing? = null,
    // desktop/offline: downloaded songs (and later your own files) play from this computer before the stream.
    offline: desktop.offline.Offline? = null,
): PlayerController {
    if (System.getProperty("prism.fakePlayer") != null) return FakePlayer.withDemoQueue()
    val resolver = StreamResolver(android.content.Context(), net.http, settings, inner).also { net.resolver = it }
    val volume = System.getProperty("prism.volume")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
    // Volume leveling's stand-in figure until a song is measured: YouTube's loudnessDb (the phone's loadExtras).
    val youtubeLoudness: (com.prism.music.data.model.Song) -> Float? = { song ->
        ytm?.let { y -> kotlinx.coroutines.runBlocking { y.playerExtras(song.id, resolver.signatureTimestamp()).loudnessDb?.toFloat() } }
    }
    // desktop/picture (B43): live stations open their HLS playlist through FFmpeg; everything else as before (and your
    // own files stand in for streams first: desktop/offline).
    val songOpener = desktop.player.StreamTrackOpener(resolver, net.streamHttp).let { offline?.opener(it) ?: it }
    val baseOpener = desktop.player.LiveTrackOpener(
        songOpener,
        resolver::liveManifest, { desktop.player.LiveHls.soundUrl(net.http, it) },
    )
    // desktop/sound (B19): the song scan, for Crossfade, Automix and DJ mode; it waits while the player is busy. It reads
    // songs only (a live station has no end to read to).
    var scanFor: desktop.player.DesktopPlayer? = null
    val scanner = dataDir?.let { dir -> desktop.player.SongScanner.create(dir, database, { s -> songOpener.open(s, 0, -1) }) { scanFor?.busy == true } }
    return desktop.player.DesktopPlayer(
        podcasts?.opener(baseOpener) ?: baseOpener, initialVolume = volume,
        // The equalizer as set, or the preset picked for the sound device playing now (read off the player's thread).
        prefs = {
            desktop.player.PlayerPrefs.of(settings.current).let {
                it.copy(
                    eq = desktop.data.EqPresetsOnDesktop.effective(it.eq, corrections?.outputNow(), eqPresets),
                    episodeSpeed = podcasts?.speed?.value ?: 1f,
                )
            }.let { desktop.sing.SingSetup.withSing(it, sing) }
        },
        loudness = loudness, youtubeLoudness = youtubeLoudness, heard = heard,
        songForVideo = { v -> ytm?.let { y -> kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(8_000) { y.songForVideo(v) } } } },
        correction = { corrections?.activeNow()?.let { it.profile to it.strength } ?: (null to 1f) },
        resumeAt = podcasts?.let { it::resumeAt } ?: { 0L },
        scans = scanner, transitions = database?.let { desktop.player.TransitionBook.forDatabase(it) },
        // desktop/sound: no crossfade while singing along (each song whole, as on the phone).
        singing = { sing?.onNow == true },
        // desktop/offline: a Wi-Fi drop is waited out, as on the phone.
        network = offline?.playerNetwork(),
    ).also { p ->
        desktop.player.VisualizerFeed.attach(p.engine)
        scanFor = p
        // A song's scan came in: DJ mode may put it in order now.
        scanner?.onScanned = { _, _ -> p.scanLanded() }
    }
}

/** The sign-in: loaded from disk at start; after a fresh one, what the phone fills in after its own sign-in. */
internal fun createSignIn(
    settings: SettingsRepository, inner: InnerTube, ytm: YouTubeMusic,
    restoredAccounts: Map<String, String>? = null,
): SignInController {
    val store = SignInStore(settings).apply { load() }
    // A restored backup's Accounts: its sign-in (sealed like any other), or none when it was made signed out.
    restoredAccounts?.let { desktop.data.backup.restoreSignIn(store, it) }
    return SignInController(store, PairingStore(), fillIn = { s ->
        s.fillIn(
            sessionInfo = { cookie -> inner.sessionInfo(cookie) },
            accountInfo = { ytm.accountInfo()?.let { Account(it.name, it.email.orEmpty(), it.avatar.orEmpty()) } },
        )
    })
}

/**
 * First run gets the phone's new-install defaults and the desktop's own ([DesktopDefaults]); once onboarded is stored,
 * nothing is overwritten.
 */
internal fun applyFirstRunDefaults(settings: SettingsRepository) {
    if (!settings.current.onboarded) settings.setOnboarded(true)
}

/** What closing the main window does: quit the app, or keep playing in the tray. */
internal enum class WindowCloseAction { QUIT, HIDE_TO_TRAY }

/**
 * Decides what closing the main window does from the real `stop_on_swipe_away` setting (`AppSettings.stopOnSwipeAway`).
 * On the desktop, close-to-tray is off by default (`stopOnSwipeAway == false` -> [WindowCloseAction.QUIT]); turning on
 * "Keep playing in the tray" sets it to `true` -> [WindowCloseAction.HIDE_TO_TRAY].
 */
internal fun windowCloseAction(keepPlayingInTray: Boolean): WindowCloseAction =
    if (keepPlayingInTray) WindowCloseAction.HIDE_TO_TRAY else WindowCloseAction.QUIT

fun main(args: Array<String>) {
    // Mac port: "Prism" in the menu bar and the Dock, before AWT starts.
    desktop.os.MacWindow.nameTheApp()
    // Before any window: RivaTuner's frame counter in Prism's process made its memory grow without end (OverlayHooks).
    desktop.os.OverlayHooks.keepOut()
    val dataDir = SingleInstance.defaultDataDir()
    // An error nothing catches is written to <data>\crashes first thing (Backup & about → Diagnostics shows the last),
    // and the diagnostics log (off until its switch is on) is kept in <data>\diagnostics.
    val crashLog = desktop.diagnostics.CrashLog(File(dataDir, "crashes"), BuildInfo.VERSION).also { it.install() }
    com.prism.music.playback.AudioDiagnostics.init(File(dataDir, "diagnostics"))
    // :core's words and logs (desktop.core): set before anything resolves a stream or reads a label.
    desktop.core.DesktopCore.install()
    var bringToFront: (() -> Unit)? = null
    // desktop/finish-m9 (B49): launch arguments and single-instance handoff arguments.
    val incomingArgs = kotlinx.coroutines.flow.MutableSharedFlow<List<String>>(replay = 4, extraBufferCapacity = 16)
    val initialArgs = args.toList()

    val instance = SingleInstance.acquire(
        dataDir = dataDir,
        args = initialArgs,
        onActivate = { SwingUtilities.invokeLater { bringToFront?.invoke() } },
        onArgs = { handedOff -> incomingArgs.tryEmit(handedOff) },
    )
    if (instance is SingleInstance.AcquireResult.Secondary) {
        return
    }
    if (initialArgs.isNotEmpty()) {
        incomingArgs.tryEmit(initialArgs)
    }
    val primaryHandle = instance as SingleInstance.AcquireResult.Primary
    // prism:// links and "Open with" for music files, from the installed app only (never takes over a file type).
    WindowsRegistration.registerIfInstalled()
    // A restore picked last time (Settings → Backup & about) goes in place first, before anything opens its files.
    val restored = desktop.data.backup.PendingRestore.apply(dataDir)
    // The database (%LOCALAPPDATA%\Prism\prism.db): opened once here, closed at exit. Without it (a file from a newer
    // Prism, a broken file) Prism still plays, keeping nothing.
    val opened = runCatching { desktop.data.DesktopDatabase.open() }
        .onFailure { System.err.println("database not opened: ${it.message}") }
    val database = opened.getOrNull()
    // Said on screen too (desktop.ui.signin.StartupNotice): Prism plays, but keeps nothing until the library opens.
    val startupNotice = opened.exceptionOrNull()?.let { e ->
        if (e is desktop.data.DatabaseTooNewException) desktop.data.backup.BringLibraryStrings.TOO_NEW
        else desktop.data.backup.BringLibraryStrings.UNREADABLE
    } ?: (restored as? desktop.data.backup.PendingRestore.Result.Failed)?.let { desktop.ui.settings.pages.BackupWords.RESTORE_UNDONE }
    // Quitting in order (desktop.app.AppShutdown): player, history, database, then the lock.
    val shutdown = AppShutdown(database, primaryHandle).apply { runAtJvmExit() }

    try {
        // Not exitProcessOnExit: that would end the process before the history and the database are closed below.
        application(exitProcessOnExit = false) {
            val net = remember { StreamHttp() }
            val settingsRepo = remember { desktop.data.DesktopSettings.open().also(::applyFirstRunDefaults) }
            val inner = remember { InnerTube(net.http, { settingsRepo.current }) }
            // "Songs instead of videos everywhere": an album's tracks listed as videos are its songs (the phone's AppContainer).
            val ytm = remember { YouTubeMusic(inner, songsEverywhere = { settingsRepo.current.let { it.radioSongsOnly && it.songsEverywhere } }) }
            val moodsCache = remember(dataDir) { MoodsCache(dataDir) }
            val musicSource = remember(ytm, moodsCache) { YouTubeMusicSource(ytm, moodsCache) }
            // The kept sign-in (sealed for this Windows user) goes into the settings before anything asks YouTube.
            val signIn = remember { createSignIn(settingsRepo, inner, ytm, (restored as? desktop.data.backup.PendingRestore.Result.Done)?.accounts).also { c -> shutdown.signIn.set(AutoCloseable { c.close() }) } }
            // Home and Library follow the account: a sign-in or sign-out drops the feed kept for this session.
            val signedInAccount by signIn.account.collectAsState()
            LaunchedEffect(signedInAccount) { musicSource.clearHomeCache() }
            // Prism's background work for this run (likes, mixes, radio, library import, updates), off the UI thread.
            val appScope = remember {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
                    .also { shutdown.background.set(AppShutdown.stopScope(it)) }
            }
            // The downloads are made further down (they read the likes): a like reaches them once they're there.
            val likeDownloads = remember { java.util.concurrent.atomic.AtomicReference<desktop.offline.DesktopDownloads?>() }
            // Sync with the phone (desktop.sync), made further down once its stores are: plays reach it once it's there.
            val sync = remember { java.util.concurrent.atomic.AtomicReference<desktop.sync.DesktopSync?>() }
            val libraryActions = remember(ytm, database, signIn) {
                YouTubeLibraryActions(
                    remote = YouTubeLibraryRemote(ytm),
                    database = database,
                    isSignedIn = { signIn.account.value != null },
                    scope = appScope,
                    downloadLikes = { settingsRepo.current.downloadLikes },
                    download = { song -> likeDownloads.get()?.download(song) },
                    // Before the account's likes come in: home sync stops carrying likes (signed in, they're the account's).
                    likesOff = { desktop.sync.DesktopSync.likesOff(dataDir, sync.get()) },
                ).also { signIn.followLikes(it) }
            }
            // Notifications, background jobs, Last.fm and the Discord status (desktop.services); likes also reach Last.fm.
            val services = remember { desktop.services.DesktopServices.create(dataDir, net.http, appScope, { settingsRepo.current }) }
            DisposableEffect(services) { onDispose { services.close() } }
            val likeActions = remember(libraryActions, services) { desktop.services.LikeObservingActions(libraryActions, services::liked) }
            val likedIds by libraryActions.likedIds.collectAsState()
            val searchSource = remember { YouTubeMusicSearchSource(ytm) }
            // The lyrics cache lives in the database; without one (a newer file, a broken disk) it is kept in memory.
            val lyricsDao: LyricsDao = remember { database?.lyrics ?: MemoryLyricsDao() }
            // The lyric tools (B32, B33): your own synced lyrics (kept in <data>\user_lyrics, read first as on the phone),
            // LRCLIB's publishing, and the covers on share cards.
            val lyricTools = remember { desktop.lyrics.LyricTools.create(net.http, dataDir).also { t -> com.prism.music.ui.player.LyricShare.cover = t.cover } }
            val lyricsRepo = remember { LyricsRepository(net.http, lyricsDao, ytm, { settingsRepo.current }).also { it.userLyrics = lyricTools.userLyrics } }
            val lyricsLoader = remember { RepositoryLyricsLoader(lyricsRepo) }
            // The phone's lyrics and backgrounds, shared (desktop.ui.shared): its lyric services and translation, on this connection.
            val sharedParts = remember {
                desktop.ui.shared.SharedParts(
                    lyrics = { lyricsRepo },
                    translator = { com.prism.music.data.lyrics.LyricsTranslator(net.http, File(dataDir, "translations")) },
                    lyricTools = lyricTools,
                )
            }
            val imageLoader = remember { DesktopImageLoader(net.http) }
            // Songs' loudness (volume leveling) and the songs heard this session (No repeats), shared by the player and the radio.
            val loudness = remember { desktop.player.LoudnessStore(File(dataDir, "loudness.properties")) }
            val heard = remember { com.prism.music.playback.SessionHeard() }
            // Headphone correction (AutoEq), kept for each sound device Windows plays to.
            val corrections = remember {
                desktop.data.HeadphoneCorrections(File(dataDir, "headphone_eq.json"), net.http, File(dataDir, "cache"), desktop.os.OutputDeviceName::read)
            }
            // Your own equalizer presets, and one per sound device (the phone's "eq_presets").
            val eqPresets = remember { com.prism.music.data.prefs.EqPresetStore(android.content.FilePrefsContext(File(dataDir, "prefs"))) }
            // Podcasts (YouTube + RSS, episode progress and speed) and Smart playlists / tags on the desktop database.
            val podcasts = remember(dataDir, ytm) { desktop.podcasts.DesktopPodcasts(dataDir, desktop.podcasts.YouTubePodcasts(ytm)) }
            val ownLibrary = remember(dataDir, database) {
                val meta = database?.let { com.prism.music.data.meta.MetaRepository(net.http, desktop.foryou.CurrentMetaDao(it)) }
                desktop.library.OwnLibrary(dataDir, database, genres = { songs -> meta?.cachedGenres(songs) ?: emptyMap() })
            }
            // Sync 1b: Prism's playlists kept in the YouTube account (the phone's class; off as Prism comes).
            val playlistMirror = remember(ownLibrary, ytm) {
                com.prism.music.data.PrismPlaylistMirror(
                    File(dataDir, "library"), ownLibrary.playlists, com.prism.music.data.mirror.YouTubeMirrorAccount(ytm), settingsRepo, appScope,
                ).also { it.start() }
            }
            // desktop/finish-m9 (B42): Blend taste codes and saved Blends.
            val blends = remember(dataDir, database, signIn) {
                desktop.blend.DesktopBlends.create(
                    database = database,
                    prefs = android.content.FilePrefs(File(File(dataDir, "prefs"), "${desktop.blend.DesktopBlends.PREFS}.json")),
                    defaultDisplayName = { signIn.account.value?.name.orEmpty() },
                )
            }
            // desktop/finish-m9 (B46): First steps / What's new store.
            val tourStore = remember(dataDir) {
                desktop.ui.tour.DesktopTourStore(
                    android.content.FilePrefs(File(File(dataDir, "prefs"), "${desktop.ui.tour.DesktopTourStore.PREFS}.json")),
                )
            }
            var whatsNewRequests by remember { mutableStateOf(0) }
            // desktop/sing (B44): Sing, made before the player (its key rides on the player's pitch).
            val singPlayer = remember { java.util.concurrent.atomic.AtomicReference<PlayerController?>() }
            val singParts = remember {
                desktop.sing.SingSetup.sing(dataDir, net.http, net.streamHttp, { net.resolver }, { settingsRepo.current }) { singPlayer.get()?.state?.value?.current?.id }
            }
            // Mac port: Japanese kanji readings for romanized lyrics (the dictionary in <data>/models, downloaded when asked for).
            remember { desktop.lyrics.JapaneseReadings.install(dataDir, net.http) }
            // desktop/offline: downloads, their covers and lyrics, kept playlists and the online check (B22-B24).
            val offline = remember {
                desktop.offline.Offline.create(
                    dataDir, net.streamHttp, net.http, { net.resolver }, database, { lyricsRepo }, appScope, settingsRepo,
                    readPlaylist = { id -> var all = true; ytm.playlistAll(id) { all = false }.songs to all },
                    radio = { song -> ytm.next(song.id, "RDAMVM${song.id}").songs },
                    likedIds = { libraryActions.likedIds.value },
                ).also { o ->
                    o.likedSongs = { database?.read { db -> db.songs().liked() }?.map { it.toSong() }.orEmpty() }
                    likeDownloads.set(o.downloads)
                }
            }
            DisposableEffect(offline) { openFilesTarget = offline; onDispose { openFilesTarget = null; offline.close() } }
            // Offline mode (B24): Home, Library and pages from kept copies and downloads when there's no network.
            val browseSource = remember(musicSource, offline) {
                offline.musicSource(musicSource, signedIn = { signIn.account.value != null }) { database?.read { db -> db.songs().liked() }?.map { it.toSong() }.orEmpty() }
            }
            val player = remember { createPlayerController(net, settingsRepo, inner, ytm, loudness, heard, corrections, eqPresets, podcasts, dataDir, database, offline = offline, sing = singParts.sing).also { shutdown.player.set(it as? AutoCloseable) } }
            // Mac port: the last queue back (paused) at launch, kept as it changes and at exit (desktop.player.QueueMemory).
            LaunchedEffect(player) {
                val memory = desktop.player.QueueMemory(File(dataDir, "queue.json"))
                memory.restore(player)
                memory.follow(player, appScope)
            }
            LaunchedEffect(player, offline) { offline.watch(player, this) }
            // desktop/sing (B44, B45): Sing on the player's decks, and song recognition by the search box (the microphone
            // is opened only when the listener asks; fingerprints kept offline are looked up a little after start).
            DisposableEffect(player) {
                singPlayer.set(player)
                val attached = desktop.sing.SingSetup.attach(singParts, player, settingsRepo.flow, appScope)
                onDispose { attached.close() }
            }
            val recognize = remember(player) {
                desktop.sing.SingSetup.recognize(net.http, ytm, { database?.db?.recognitions() }, player, appScope) { desktop.services.DesktopServices.browse(it) }
            }
            LaunchedEffect(recognize) { kotlinx.coroutines.delay(10_000); runCatching { recognize.recognizer.lookUpPending() } }
            LaunchedEffect(player, podcasts) {
                val tracker = desktop.podcasts.EpisodeTracker(podcasts.progress)
                try {
                    withContext(Dispatchers.IO) {
                        player.state.collect { tracker.onState(it) }
                    }
                } finally {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { tracker.flush() }
                }
            }
            // desktop/picture (B29): Canvas, the phone's finders and rules, following the song playing and Canvas's settings.
            val canvas = remember {
                desktop.canvas.DesktopCanvas(net.http, File(dataDir, "canvas"), { settingsRepo.current.effective() }, appScope).also { c ->
                    // B30: loops cut from music videos, their rows in the database (none without one).
                    if (database != null) c.clips = desktop.canvas.DesktopClips(net.http, net.streamHttp, inner, ytm, database, File(dataDir, "canvas"), { settingsRepo.current.effective() })
                }
            }
            LaunchedEffect(player, canvas) { desktop.canvas.followPlayer(canvas, player, settingsRepo.flow) }
            // desktop/picture (B28): music videos, a picture on the player's clock (the sound stays the player's).
            val musicVideos = remember {
                desktop.video.MusicVideos(ytm, { net.resolver }, net.streamHttp, net.http, File(dataDir, "video"), appScope, { settingsRepo.current })
            }
            LaunchedEffect(player, musicVideos) { musicVideos.followPlayer(player) }
            LaunchedEffect(player, services) { services.start(player, { settingsRepo.current }, settingsRepo.flow, appScope) }
            // Plays kept the phone's way (desktop.data.PlayHistory), from the player's state.
            LaunchedEffect(player) {
                if (database != null) desktop.data.PlayHistory(database, { settingsRepo.current.behavior }, onPlay = { e, song -> sync.get()?.recordPlay(e, song) })
                    .also { shutdown.history.set(it); it.watch(player, this) }
            }
            // Made for you and radio (desktop.foryou): mixes from this computer's plays, radio when the queue ends.
            val forYou = remember(player) {
                database?.let { desktop.foryou.ForYouService.create(it, ytm, net.http, { settingsRepo.current }, player, appScope, heard = heard, loudness = loudness) }
            }
            // Home & library's own music: plays, likes, the songs' genres (the phone's lookups, kept in the database) and
            // artist pages' Wikipedia bios (kept in <data>\bios; asked for only while that switch is on).
            val listening = remember {
                database?.let { db ->
                    desktop.data.DatabaseListening(
                        db,
                        com.prism.music.data.meta.MetaRepository(net.http, desktop.foryou.CurrentMetaDao(db)),
                        com.prism.music.data.ArtistBios(File(dataDir, "bios"), com.prism.music.data.WikipediaBios(net.http, "Prism (https://github.com/Yigder/Prism)")::find),
                    )
                } ?: desktop.data.ListeningData.None
            }
            // Bring your history (Settings → Accounts & sharing): Spotify's data download and Google Takeout on this
            // computer's database, matched in the background; songs still waiting are matched from the start.
            val imports = remember {
                database?.let { db ->
                    desktop.data.imports.DesktopImports(
                        db, android.content.FilePrefs(File(dataDir, "prefs/${desktop.data.imports.DesktopImports.PREFS}.json")),
                        search = { q ->
                            ytm.search(q, com.prism.music.data.innertube.SearchFilter.SONGS).items
                                .filterIsInstance<com.prism.music.data.model.SongItem>().map { it.song }
                        },
                        scope = appScope,
                        // Last.fm's scrobbles, through the account connected in Accounts & sharing.
                        lastFm = services.lastFm?.let { lf ->
                            desktop.data.imports.DesktopImports.LastFmAccount({ lf.client.user.value }) { page, per, from -> lf.client.recentTracksPage(page, per, from) }
                        },
                        // desktop/spotify-web: a Spotify download's Liked Songs and playlists, into Library as they're matched.
                        library = desktop.data.imports.DownloadLibrary(
                            db, File(dataDir, "imports/library.json"), desktop.spotify.SpotifyShelf(File(dataDir, "imports/spotify-library.json")),
                        ) { com.prism.music.tr(com.prism.music.R.string.spot_session_likes) },
                    ).also { it.startMatching() }
                }
            }
            // Backup & about → Diagnostics: the log follows its switch; the self-test asks the player's own pieces.
            val diagnosticsHeader = remember {
                { desktop.diagnostics.DiagnosticsActions.about(settingsRepo.current, BuildInfo.VERSION, desktop.os.OutputDeviceName.read()) }
            }
            LaunchedEffect(settingsRepo) {
                settingsRepo.flow.map { it.audioDiagnostics }.distinctUntilChanged().collect { on ->
                    withContext(Dispatchers.IO) { com.prism.music.playback.AudioDiagnostics.setEnabled(on, diagnosticsHeader) }
                }
            }
            val diagnostics = remember(player) {
                desktop.diagnostics.DiagnosticsActions(
                    crashes = crashLog, folder = File(dataDir, "diagnostics"), header = diagnosticsHeader,
                    probe = {
                        desktop.diagnostics.DesktopProbe(
                            settings = { settingsRepo.current }, inner = inner, resolver = { net.resolver }, http = net.http,
                            streamHttp = net.streamHttp, lyricsRepo = { lyricsRepo },
                            output = {
                                com.prism.music.data.SelfTestChecks.Output(desktop.os.OutputDeviceName.read() ?: "?", player.state.value.volume <= 0f)
                            },
                        )
                    },
                )
            }
            // Support Prism's asks (desktop.support): the phone's rules and marks; this computer's own listening.
            val support = remember {
                desktop.support.DesktopSupport(
                    com.prism.music.ui.support.SupportMarks(android.content.FilePrefsContext(File(dataDir, "prefs"))),
                    listenedMs = { database?.read { it.plays().totalMs(0, System.currentTimeMillis()) } ?: 0L },
                )
            }
            // Replay (desktop.replay): what it counts, kept Rewinds, milestones, and Replay's notices, shown as Windows
            // notifications under their own switches (desktop.services.replayNotices).
            val replay = remember(player) {
                database?.let { db ->
                    val meta = com.prism.music.data.meta.MetaRepository(net.http, desktop.foryou.CurrentMetaDao(db))
                    desktop.replay.ReplaySetup.create(
                        db, dataDir, { settingsRepo.current }, { lyricsRepo }, { songs -> meta.cachedGenres(songs) },
                        play = { songs, i, shuffle -> player.playQueue(if (shuffle) songs.shuffled() else songs, i) },
                        notices = desktop.services.replayNotices(services.notifier), scope = appScope,
                        // "Count history from": imported plays Replay counts too (Bring your history's switches).
                        counted = { imports?.counted?.value.orEmpty() },
                    )
                } ?: desktop.replay.Replay.None
            }
            // desktop/devices (F3, B35-B40): Prism Connect beyond the sign-in: the web remote, casting to speakers and TVs,
            // moving music to and from other Prisms. Off until switched on; only on the home network card.
            val connect = remember(player) {
                net.resolver?.let { r ->
                    desktop.connect.DesktopConnect.create(
                        player, settingsRepo, signIn.pairings, dataDir, net.http, desktop.player.StreamTrackOpener(r, net.streamHttp),
                        ytm, { lyricsRepo }, appScope,
                    )
                }
            }
            DisposableEffect(connect) { onDispose { connect?.close() } }
            // Song extras (milestone 4, B12): own covers and artist photos, versions, credits, details, own best parts.
            val songExtras = remember(player) {
                val plays = database?.let { desktop.replay.DatabaseReplay(it) }
                desktop.data.extras.SongExtrasSetup.create(dataDir, ytm, player, net.resolver) { id -> plays?.playsOf(id, System.currentTimeMillis()) ?: 0 }
            }
            // The page Prism opens on (Sidebar & player bar → Open Prism on), as the phone picks it.
            val navigator = remember { DesktopNavigator(desktop.ui.chrome.startRoute(settingsRepo.current)) }
            // A phone backup's library brought into this computer's database (the account page).
            // Home's holiday mixes (made from YouTube Music signed out) and New from your artists, kept in the data folder.
            val homeExtras = remember(ytm, musicSource) {
                desktop.foryou.HomeExtras(
                    holidays = desktop.foryou.HolidayMixesStore(File(dataDir, "seasonal"), appScope, { mix, week ->
                        com.prism.music.data.seasonal.HolidayMixMaker(com.prism.music.data.seasonal.YouTubeHolidaySources(ytm)).build(mix, week)
                    }),
                    newReleases = desktop.foryou.NewReleases(File(dataDir, "release_radar.json"), musicSource::artist),
                    scope = appScope,
                )
            }
            val libraryImporter = remember { database?.let { desktop.data.backup.LibraryImporter(it, appScope) } }
            // Backing up and restoring (Settings → Backup & about): the phone's format both ways; a restore goes in place
            // at the next start (desktop.data.backup.PendingRestore), so Prism quits (and starts again) after one is staged.
            val backups = remember {
                val writer = desktop.data.backup.DesktopBackup(dataDir, database, settingsRepo, versionName = BuildInfo.VERSION)
                desktop.ui.settings.pages.BackupActions(
                    export = writer::export,
                    estimate = writer::estimate,
                    partsOf = desktop.data.backup.BackupRestore::partsOf,
                    stage = { f -> desktop.data.backup.BackupRestore.stage(f, dataDir) },
                    restart = { Relaunch.ask(); exitApplication() },
                    canRelaunch = Relaunch.canRelaunch,
                )
            }
            // Spotify with the listener's own developer app (B6): sealed tokens in accounts\spotify_auth.bin (DPAPI),
            // playlists mirrored on a shelf, daily refresh via BackgroundJobs, and matched songs placed as imports finish.
            val spotify = remember(services, imports) {
                database?.let { db ->
                    val store = com.prism.music.data.spotify.SpotifyStore(
                        auth = desktop.services.SealedPrefs(
                            File(File(dataDir, "accounts"), "${com.prism.music.data.spotify.SpotifyStore.AUTH_PREFS}.bin"),
                            desktop.signin.platformProtector(com.prism.music.data.spotify.SpotifyStore.AUTH_PREFS),
                        ),
                        prefs = android.content.FilePrefs(File(File(dataDir, "prefs"), "${com.prism.music.data.spotify.SpotifyStore.PREFS}.json")),
                        box = desktop.spotify.DesktopSpotify.PlainBox,
                    )
                    desktop.spotify.DesktopSpotify(
                        store = store,
                        http = net.http,
                        dir = File(dataDir, "spotify"),
                        database = { db.db },
                        importer = imports?.importer ?: com.prism.music.data.imports.HistoryImporter(db),
                        search = { q ->
                            ytm.search(q, com.prism.music.data.innertube.SearchFilter.SONGS).items
                                .filterIsInstance<com.prism.music.data.model.SongItem>().map { it.song }
                        },
                        scope = appScope,
                        openBrowser = desktop.services.DesktopServices::browse,
                        startMatching = { imports?.startMatching() },
                        // desktop/spotify-web (B7): "Sign in to Spotify" through Edge or Chrome, its cookies sealed (DPAPI).
                        web = desktop.spotify.SpotifyWebSession(
                            desktop.spotify.SpotifyCookieJar(
                                File(File(dataDir, "accounts"), desktop.spotify.SpotifyCookieJar.FILE), desktop.signin.platformProtector("spotify_web"),
                            ),
                            // Profiles a crash left are deleted before its first start (EdgeBrowser.open), never while one is open.
                            desktop.web.EdgeBrowser(File(dataDir, "web")),
                            net.http,
                        ),
                        downloads = imports?.library?.shelf,
                    ).also { s ->
                        services.jobs.every(desktop.spotify.DesktopSpotify.JOB_NAME, desktop.spotify.DesktopSpotify.JOB_EVERY_MS) { s.runScheduled() }
                        imports?.let { imp -> s.watchMatches(imp.statuses) }
                    }
                }
            }
            DisposableEffect(spotify) { onDispose { spotify?.cancelConnect() } }
            // desktop/picture (B31): Spotify's canvas through the connection's finder, first while "Spotify's canvas first"
            // (Canvas's sheet, the phone's canvas_spotify_first) is on and the web-player session is signed in. The
            // connection's own switch follows Canvas's (off forgets what it found).
            LaunchedEffect(spotify, canvas) {
                val s = spotify ?: return@LaunchedEffect
                val finder = s.canvas ?: return@LaunchedEffect
                canvas.connectSpotify(finder) { desktop.canvas.SpotifyCanvasSession.on.value }
                launch {
                    s.connection.collect { c ->
                        desktop.canvas.SpotifyCanvasSession.on.value = s.bySession && c is desktop.spotify.DesktopSpotify.Connection.Connected
                    }
                }
                settingsRepo.flow.map { it.behavior.canvas.spotifyFirst }.distinctUntilChanged().collect { on ->
                    if (s.options.value.canvas != on) s.setCanvas(on)
                    canvas.refresh()
                }
            }
            // Uploads (B9): the listener's own songs on YouTube Music, kept between starts in uploads.json.
            val uploads = remember(ytm, signIn) {
                desktop.data.DesktopUploads(
                    remote = desktop.data.YouTubeUploads(ytm),
                    prefs = android.content.FilePrefs(File(File(dataDir, "prefs"), "${desktop.data.DesktopUploads.PREFS}.json")),
                    keptFile = File(dataDir, "uploads.json"),
                    account = { settingsRepo.current.takeIf { it.isLoggedIn }?.let { "${it.authUser}|${it.dataSyncId}" } },
                    onFirstFound = {
                        val cur = settingsRepo.current.library.tiles
                        if (com.prism.music.data.prefs.LibraryTile.UPLOADS !in cur) {
                            settingsRepo.setLibraryTiles(cur + com.prism.music.data.prefs.LibraryTile.UPLOADS)
                        }
                    },
                ).also { u ->
                    signIn.onAccountChange { previous, now ->
                        when (desktop.signin.AccountChange.of(previous, now)) {
                            desktop.signin.AccountChange.SIGNED_OUT, desktop.signin.AccountChange.SWITCHED -> u.forget()
                            desktop.signin.AccountChange.SIGNED_IN, desktop.signin.AccountChange.NONE -> Unit
                        }
                    }
                }
            }
            // GitHub's latest release, checked at start and once a day (never in checks: -Dprism.updates=false).
            val updates = remember {
                if (System.getProperty("prism.updates") == "false") null
                else DesktopUpdates(DesktopUpdates.GitHub(net.http), appScope).also { it.start() }
            }

            // Prism's settings, live: the theme follows them (the theme menu, a Look code, later the settings pages).
            val appSettings by settingsRepo.flow.collectAsState()
            val looks = remember(settingsRepo) { desktop.ui.theme.DesktopLooks(settingsRepo) }
            // Saved Looks, history and day/night (the phone's LookStore), kept in <data>\looks.
            val looksContext = remember { android.content.FilePrefsContext(File(dataDir, "looks")) }
            val lookStore = remember(settingsRepo) {
                // The icon pack a Look brought (kept beside the Looks, as the phone keeps it): drawn from this start on.
                com.prism.music.ui.theme.IconStyle.load(looksContext)
                com.prism.music.data.looks.LookStore(looksContext, settingsRepo, appScope)
            }
            // The community Looks gallery (B15): its index is downloaded from GitHub only when it's opened, kept in <data>\gallery (a
            // cache, apart from the Looks folder, whose .json files are all preference files).
            val lookGallery = remember { com.prism.music.data.looks.LookGallery(net.http, File(dataDir, "gallery"), { settingsRepo.lookKinds }) }
            // Sync with the phone on the home network (plan-sync.md, Part 2): the shared kinds on this computer's stores,
            // whenever Prism runs. Nothing goes anywhere until a phone is paired (the QR sign-in) and the transport is in.
            remember(ownLibrary, songExtras, lookStore, signIn, connect) {
                desktop.sync.DesktopSync(
                    dataDir,
                    desktop.sync.DesktopSync.Parts.of(dataDir, ownLibrary.playlists, settingsRepo, database, { songExtras.bestParts }, { lookStore }, { lyricTools.userLyrics }),
                    appScope,
                    signIn.syncPairings,
                    signedIn = { signIn.account.value != null },
                ).also { s ->
                    sync.set(s)
                    // Settings → Sync and the QR pairing's first sync use the runner; the home-network link carries it.
                    signIn.sync = s.control
                    // Signed in or out: likes stop or start again over home sync.
                    appScope.launch {
                        signIn.account.map { it != null }.distinctUntilChanged().drop(1).collect { s.signedInChanged(it) }
                    }
                    connect?.sync?.let { node -> desktop.sync.DesktopSyncLink.plug(s, node, signIn, appScope) }
                    s.start()
                }
            }
            var mainVisible by remember { mutableStateOf(true) }
            // The mini player's lyric line asks the main window to open the full player (each ask counts up).
            var fullPlayerRequests by remember { mutableStateOf(0) }
            var miniPlayerOpen by remember { mutableStateOf(false) }

            val windowState = rememberWindowState(
                size = DpSize(1200.dp, 760.dp),
                position = WindowPosition(Alignment.Center),
            )
            val playerState by player.state.collectAsState()
            // The playing cover's color, for an accent that follows the artwork (and the light "From the cover").
            val artworkColor = desktop.ui.theme.rememberArtworkColor(playerState.current, appSettings, imageLoader)
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val dark = desktop.ui.theme.isDesktopDark(appSettings, systemDark)
            val miniPositionFile = remember(dataDir) { File(dataDir, "window-state.properties") }

            // Windows' media flyout, lock screen and media keys (no-op elsewhere or if Windows says no).
            DisposableEffect(player) {
                val media = WindowsMedia.start(player)
                // Mac port: Control Center's Now Playing, the media keys and AirPods (desktop.os.MacMedia).
                val macMedia = desktop.os.MacMedia.start(player)
                onDispose { media?.close(); macMedia?.close() }
            }
            // Checks: `-Dprism.autoplay="query"` plays the first song search finds, as a click on it would.
            LaunchedEffect(Unit) {
                val query = System.getProperty("prism.autoplay")?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
                val songs = runCatching { searchSource.search(query).songs }.getOrDefault(emptyList())
                if (songs.isNotEmpty()) player.playQueue(songs, 0) else System.err.println("prism.autoplay: nothing for \"$query\"")
            }

            // The lock is let go by the shutdown, after the database is closed.
            fun quitApp() = exitApplication()
            // Mac port: ⌘Q hides the windows first, then quits the same way (desktop.os.MacWindow).
            LaunchedEffect(Unit) { desktop.os.MacWindow.quitThrough(::quitApp) }

            fun closeMainWindow() {
                when (windowCloseAction(settingsRepo.keepPlayingInTray)) {
                    WindowCloseAction.HIDE_TO_TRAY -> mainVisible = false
                    WindowCloseAction.QUIT -> quitApp()
                }
            }

            val currentLiked = playerState.current?.id?.let { it in likedIds } ?: false
            fun toggleCurrentLikeFromChrome() {
                val song = playerState.current ?: return
                appScope.launch { likeActions.toggleLike(song) }
            }

            DesktopTray(
                state = playerState,
                notifier = services.notifier,
                liked = currentLiked,
                onTogglePlay = { player.togglePlay() },
                onNext = { player.next() },
                onToggleLike = ::toggleCurrentLikeFromChrome,
                onOpenMain = {
                    // A click on a notification reaches Prism as a click on the tray icon: open where it pointed.
                    services.notifier.takeLink()?.let { link ->
                        desktop.services.routeOf(link)?.let { navigator.navigate(it) }
                        // A Rewind or recap notice opens its story on Replay.
                        replay.open(link)
                    }
                    mainVisible = true
                    bringToFront?.invoke()
                },
                onToggleMiniPlayer = { miniPlayerOpen = !miniPlayerOpen },
                onOpenAbout = {
                    navigator.navigate(Route.About)
                    mainVisible = true
                    bringToFront?.invoke()
                },
                onQuit = ::quitApp,
            )

            CompositionLocalProvider(LocalDesktopImageLoader provides imageLoader, desktop.ui.shared.LocalSharedParts provides sharedParts, desktop.support.LocalSupport provides support, desktop.connect.LocalConnect provides connect, desktop.offline.LocalOffline provides offline) {
                PrismDesktopTheme(settings = appSettings, artworkColor = artworkColor, systemDark = systemDark, inWindow = false) {
                    if (mainVisible) {
                        Window(
                            onCloseRequest = ::closeMainWindow,
                            title = "Prism",
                            icon = AppIcon.painter,
                            state = windowState,
                            // Mac port: macOS's own frame, see-through (desktop.os.MacWindow), for the native buttons.
                            undecorated = !desktop.os.MacWindow.isMac,
                            resizable = true,
                        ) { desktop.ui.theme.PrismWindowLocals {
                          LaunchedEffect(window) { desktop.os.MacWindow.useNativeFrame(window) }
                          // A moving page background holds still while the window is minimized (the phone's "hidden").
                          // Mac port: the full window view takes macOS's own full screen (desktop.ui.player.LocalFullScreenWindow).
                          androidx.compose.runtime.CompositionLocalProvider(
                              com.prism.music.ui.components.LocalHiddenByPlayer provides { windowState.isMinimized },
                              desktop.ui.player.LocalFullScreenWindow provides windowState.takeIf { desktop.os.MacWindow.isMac },
                          ) {
                            LaunchedEffect(window) {
                                bringToFront = {
                                    mainVisible = true
                                    window.isMinimized = false
                                    window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                                    window.toFront()
                                    window.requestFocus()
                                }
                            }

                            // desktop/finish-m9 (B49): accept dropped music files and YouTube Music / prism:// links on the window.
                            DisposableEffect(window) {
                                val prev = window.dropTarget
                                window.dropTarget = java.awt.dnd.DropTarget(
                                    window,
                                    java.awt.dnd.DnDConstants.ACTION_COPY_OR_MOVE,
                                    object : java.awt.dnd.DropTargetAdapter() {
                                        override fun drop(dtde: java.awt.dnd.DropTargetDropEvent) {
                                            runCatching {
                                                dtde.acceptDrop(java.awt.dnd.DnDConstants.ACTION_COPY)
                                                val t = dtde.transferable
                                                when {
                                                    t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor) -> {
                                                        @Suppress("UNCHECKED_CAST")
                                                        val dropped = (t.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as? List<File>).orEmpty()
                                                        val audio = desktop.app.LaunchLinks.filterAudioPaths(dropped.map { it.toPath() })
                                                        if (audio.isNotEmpty()) {
                                                            desktop.app.openFiles(audio)
                                                        }
                                                    }
                                                    t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.stringFlavor) -> {
                                                        val text = t.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
                                                        if (!text.isNullOrBlank()) {
                                                            incomingArgs.tryEmit(listOf(text.trim()))
                                                        }
                                                    }
                                                }
                                                dtde.dropComplete(true)
                                            }.onFailure { dtde.dropComplete(false) }
                                        }
                                    },
                                    true,
                                )
                                onDispose { window.dropTarget = prev }
                            }

                            // Support hardware mouse Back (button 4) and Forward (button 5)
                            DisposableEffect(window, navigator) {
                                val listener = AWTEventListener { evt ->
                                    if (evt is MouseEvent && evt.id == MouseEvent.MOUSE_PRESSED) {
                                        when (evt.button) {
                                            4 -> SwingUtilities.invokeLater { navigator.back() }
                                            5 -> SwingUtilities.invokeLater { navigator.forward() }
                                        }
                                    }
                                }
                                Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK)
                                onDispose {
                                    Toolkit.getDefaultToolkit().removeAWTEventListener(listener)
                                }
                            }

                            // Holiday Mode (B13): asked once a season, the first time Prism opens in its month.
                            desktop.ui.settings.pages.HolidayModeQuestion(lookStore, looksContext, appSettings.onboarded || signedInAccount != null)
                            // Prism Connect's pairing codes and notices, over any screen (desktop/devices).
                            desktop.ui.connect.ConnectOverlays(connect)
                            // Phone/desktop sync: "Bringing your Prism…" after a phone paired, never in the way.
                            desktop.ui.sync.SyncStatusOverlay(signIn.sync)
                            // desktop/sound (B21): Mix it yourself's editor, where the player keeps transitions.
                            val mixItYourself = remember(player) { desktop.ui.mix.MixItYourself.of(player, settingsRepo) }
                            CompositionLocalProvider(
                                desktop.data.extras.LocalSongExtras provides songExtras, desktop.sing.LocalSing provides singParts, desktop.recognize.LocalRecognize provides recognize,
                                desktop.canvas.LocalDesktopCanvas provides canvas, desktop.video.LocalMusicVideos provides musicVideos,
                                desktop.ui.mix.LocalMixItYourself provides mixItYourself,
                            ) {
                            PrismDesktopShell(
                                fullPlayerRequests = fullPlayerRequests,
                                player = player,
                                playerPrefs = settingsRepo,
                                outputDevice = desktop.os.OutputDeviceName::read,
                                // Kept as the phone keeps them: prefs file "search", key "q" (in the data folder's prefs).
                                recentSearches = remember(dataDir) {
                                    desktop.data.RecentSearches(android.content.FilePrefs(File(File(dataDir, "prefs"), desktop.data.RecentSearches.PREFS + ".json")))
                                },
                                searchSource = searchSource,
                                lyricsLoader = lyricsLoader,
                                musicSource = browseSource,
                                navigator = navigator,
                                darkTheme = dark,
                                onToggleTheme = { settingsRepo.setThemeMode(if (dark) ThemeMode.LIGHT else ThemeMode.DARK) },
                                themeMenu = desktop.ui.chrome.ThemeMenuActions(appSettings.themeMode, settingsRepo::setThemeMode, looks),
                                miniPlayerOpen = miniPlayerOpen,
                                onToggleMiniPlayer = { miniPlayerOpen = !miniPlayerOpen },
                                onMinimize = { windowState.isMinimized = true },
                                onToggleMaximize = {
                                    windowState.placement = if (windowState.placement == WindowPlacement.Maximized) {
                                        WindowPlacement.Floating
                                    } else {
                                        WindowPlacement.Maximized
                                    }
                                },
                                onClose = ::closeMainWindow,
                                titleBarWrapper = { content -> WindowDraggableArea { content() } },
                                signIn = signIn,
                                libraryImporter = libraryImporter,
                                startupNotice = startupNotice,
                                updates = updates,
                                onQuit = { quitApp() },
                                libraryActions = likeActions,
                                forYou = forYou ?: desktop.foryou.ForYouHome.None,
                                homeExtras = homeExtras,
                                onStartRadio = forYou?.let { f -> { song -> appScope.launch { f.startRadio(song) } } },
                                relatedSource = { song -> withContext(Dispatchers.IO) { ytm.related(song.id, song.title) } },
                                listening = listening,
                                replay = replay,
                                libraryExtras = remember(spotify, uploads) {
                                    desktop.ui.screens.LibraryExtras(
                                        spotify = spotify,
                                        uploads = uploads,
                                        pickUpload = { desktop.ui.screens.openUploadFile() },
                                    )
                                },
                                podcasts = podcasts,
                                ownLibrary = ownLibrary,
                                playlistMirror = playlistMirror,
                                incomingArgs = incomingArgs,
                                resolveVideo = { id ->
                                    withContext(Dispatchers.IO) {
                                        runCatching { ytm.next(id).songs.firstOrNull { it.id == id } }.getOrNull()
                                    }
                                },
                                blends = blends,
                                tourStore = tourStore,
                                whatsNewRequests = whatsNewRequests,
                                settingsContent = { page, onPage ->
                                    desktop.ui.settings.SettingsScreen(
                                        prefs = settingsRepo,
                                        page = desktop.ui.settings.SettingsPage.of(page) ?: desktop.ui.settings.SettingsPage.LOOKS,
                                        onPage = { onPage(it.key) },
                                        looks = lookStore,
                                        actions = desktop.ui.settings.SettingsActions(
                                            openAbout = { navigator.navigate(desktop.ui.state.Route.About) },
                                            openSignIn = { navigator.navigate(desktop.ui.state.Route.SignIn) },
                                            signedIn = signedInAccount != null,
                                            accountName = signedInAccount?.name,
                                            sync = signIn.syncPanel,
                                            copy = desktop.ui.settings.DesktopClipboard::copy,
                                            paste = desktop.ui.settings.DesktopClipboard::paste,
                                            corrections = corrections,
                                            eqPresets = eqPresets,
                                            iconPrefs = looksContext,
                                            services = services,
                                            backups = backups,
                                            imports = imports?.let { desktop.ui.settings.pages.ImportActions(it) },
                                            gallery = lookGallery,
                                            diagnostics = diagnostics,
                                            playedYears = { withContext(Dispatchers.IO) { database?.read { it.plays().yearsPlayed() }.orEmpty() } },
                                            spotify = spotify,
                                            hasUploads = uploads.has.collectAsState().value,
                                            openGuide = { navigator.navigate(Route.Guide) },
                                            openWhatsNew = { whatsNewRequests++ },
                                        ),
                                    )
                                },
                            )
                            }
                        } } }
                    }

                    // desktop/picture (B28): the music video in a small window kept on top (it outlives the full player).
                    desktop.video.SmallVideoWindow(
                        musicVideos, { player.positionNow() }, playerState.playing,
                        lyrics = null, reduceMotion = appSettings.reduceMotion,
                    )

                    if (miniPlayerOpen) {
                        MiniPlayerWindow(
                            state = playerState,
                            liked = currentLiked,
                            positionFile = miniPositionFile,
                            onPrevious = { player.previous() },
                            onTogglePlay = { player.togglePlay() },
                            onNext = { player.next() },
                            onToggleLike = ::toggleCurrentLikeFromChrome,
                            onClose = { miniPlayerOpen = false },
                            lyricsLoader = lyricsLoader,
                            positionNow = { player.positionNow() },
                            onOpenPlayer = {
                                mainVisible = true
                                bringToFront?.invoke()
                                fullPlayerRequests++
                            },
                        )
                    }
                }
            }
        }
    } finally {
        shutdown.run()
    }
    // After a restore was staged: the new Prism starts once this one let go of its lock.
    Relaunch.runIfAsked()
    // Nothing may keep the process alive with no window (a non-daemon thread of AWT's or a library's).
    exitProcess(0)
}
