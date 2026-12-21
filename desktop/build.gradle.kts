import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.security.MessageDigest
import java.util.Properties
import java.time.Duration

plugins {
    kotlin("jvm") version "2.4.20"
    kotlin("plugin.serialization") version "2.4.20"
    kotlin("plugin.compose") version "2.4.20"
    id("org.jetbrains.compose") version "1.13.0"
    // The database (Room on the JVM, the phone's version): KSP generates the code, the plugin exports the schema.
    id("com.google.devtools.ksp") version "2.3.12"
    id("androidx.room") version "2.8.5"
}

kotlin { jvmToolchain(17) }

/** Mac port: the build packs the natives of the computer it runs on (Apple-silicon Mac, else Windows x64). */
val hostMac = System.getProperty("os.name").orEmpty().startsWith("Mac")
/** JavaCPP's name for the natives (bytedeco classifier). */
val NATIVE_CLASSIFIER = if (hostMac) "macosx-arm64" else "windows-x86_64"
/** Javet's V8 artifact for this computer. */
val JAVET_V8 = if (hostMac) "javet-v8-macos-arm64" else "javet-v8-windows-x86_64"

/** desktop/picture: the trimmed copy of FFmpeg's natives the app ships (ffmpegNatives). */
val FFMPEG_NATIVES_SHIPPED = "ffmpeg-8.1.2-1.5.14-$NATIVE_CLASSIFIER-prism.jar"
/** Mac port: Kuromoji's IPADIC code without its dictionary (kuromojiLean); the dictionary is downloaded on first use. */
val KUROMOJI_SHIPPED = "kuromoji-ipadic-0.9.0-prism.jar"

// The desktop's exported schema (desktop/schemas), checked against the phone's app/schemas by DatabaseSchemaTest.
room { schemaDirectory("$projectDir/schemas") }

/**
 * The app's version follows the phone's (plan-desktop.md Â§6: one release carries both files): app/build.gradle.kts's
 * versionName, read here, never changed. The About page and the update check use it (desktop.app.BuildInfo.VERSION).
 */
val prismVersion: String = Regex("""versionName\s*=\s*"([^"]+)"""").find(file("../app/build.gradle.kts").readText())
    ?.groupValues?.get(1) ?: error("no versionName in app/build.gradle.kts")

/**
 * Fork fix: the fork's own build number, added to the installer's last number (1.9.0 build 4 -> 1.9.4), so a newer fork
 * build replaces the one installed: Windows took a second "1.9.0" for the same product, already installed. Raise it for
 * every fork release.
 */
val forkBuild = 4
fun forkMsiVersion(v: String): String = msiVersionOf(v).split('.').let { "${it[0]}.${it[1]}.${it[2].toInt() + forkBuild}" }

/** While the desktop is a preview: About says so, and the installer's file name (Prism-Setup-<version>-preview.msi). */
val prismPreview = true

/**
 * Windows Installer takes three numbers (major.minor.build, build up to 65535), the phone's versions have four:
 * 1.8.9.6 -> 1.8.906, 1.9.0 -> 1.9.0, 1.9.1 -> 1.9.100. Always rising with the phone's. desktop.app.Versions.msiVersionOf is
 * the same rule, and VersionsTest checks the two agree.
 */
fun msiVersionOf(v: String): String {
    val p = v.substringBefore('-').split('.').map { it.toInt() }
    require(p.size in 2..4 && p.getOrElse(3) { 0 } < 100) { "version $v" }
    return "${p[0]}.${p[1]}.${p.getOrElse(2) { 0 } * 100 + p.getOrElse(3) { 0 }}"
}

// The engine files the desktop app shares with Android, copied as they are from the app (nothing under app/ is changed)
// into build/shared-src, so the desktop's own stand-ins (src/main/kotlin) can sit in the same packages.
val sharedSrc = layout.buildDirectory.dir("shared-src")
val copyShared by tasks.registering(Sync::class) {
    from("../app/src/main/java") {
        include(
            // data/innertube, data/model, data/lyrics, data/stream and MoodsCache are :core's now (project(":core") below).
            "com/prism/music/data/BestPart.kt",
            // What counts as a play, and pausing history: the phone's own rules (desktop.data.PlayHistory).
            "com/prism/music/data/HistoryRules.kt",
            // Likes sent to YouTube that no sync has seen land yet (the phone's L1 rules, desktop.data.LibraryActions).
            "com/prism/music/data/LikeWaiting.kt",
            // Home & library's settings: a song and its video shown once, and artist pages' Wikipedia bios.
            "com/prism/music/data/LikedMerge.kt",
            "com/prism/music/data/ArtistBios.kt",
            // Prism Connect's link (pairing, sealed lines, the sign-in message) for signing in from the phone.
            "com/prism/music/connect/HandoffProtocol.kt",
            "com/prism/music/connect/HandoffPeer.kt",
            "com/prism/music/connect/LinkCrypto.kt",
            "com/prism/music/connect/BringTransfer.kt",
            "com/prism/music/connect/HttpServer.kt",
            // Home-network sync's transport (plan-sync.md Part 2): the phone's own, on Prism Connect's pairing and crypto.
            "com/prism/music/sync/link/SyncWire.kt",
            "com/prism/music/sync/link/SyncTransport.kt",
            "com/prism/music/sync/link/SyncNode.kt",
            "com/prism/music/sync/link/SyncRounds.kt",
            "com/prism/music/playback/together/Protocol.kt",
            // Made for you and radio: the phone's own mixing, as it is (desktop.foryou drives it from this computer's plays).
            "com/prism/music/data/foryou/MixMaker.kt",
            "com/prism/music/data/foryou/Variety.kt",
            "com/prism/music/data/foryou/LocalRadio.kt",
            "com/prism/music/data/foryou/RadioTopUp.kt",
            "com/prism/music/data/foryou/Discovery.kt",
            "com/prism/music/data/foryou/MadeForYou.kt",
            "com/prism/music/data/foryou/RecFeedback.kt",
            "com/prism/music/data/foryou/Exclusions.kt",
            // 1.9.0 I335: Exclusions reads AiSongs (off on the desktop: nothing sets it, so AI skipping waits, map row D).
            "com/prism/music/data/foryou/AiSongs.kt",
            "com/prism/music/data/imports/ImportKeys.kt",
            // Bring your history (milestone 4, B8): the phone's readers of Spotify's data download, Google Takeout and
            // Last.fm, its matcher and its library steps, as they are (desktop.data.imports.DesktopImports stores and matches
            // on this computer; LibraryJob and LastFmHistory compile now and wait for the library and Last.fm there).
            "com/prism/music/data/imports/ImportModels.kt",
            "com/prism/music/data/imports/ImportFiles.kt",
            "com/prism/music/data/imports/SpotifyExport.kt",
            "com/prism/music/data/imports/TakeoutHistory.kt",
            "com/prism/music/data/imports/LastFmHistory.kt",
            "com/prism/music/data/imports/TrackMatcher.kt",
            "com/prism/music/data/imports/LibraryJob.kt",
            // Last.fm's look before an import, and "Count history from"'s rows (desktop/finish-m4).
            "com/prism/music/data/imports/LastFmPeek.kt",
            "com/prism/music/data/imports/CountSources.kt",
            "com/prism/music/data/meta/MetaRepository.kt",
            "com/prism/music/data/seasonal/HolidayMixes.kt",
            // Home's holiday mixes (desktop.foryou.HolidayMixesStore): how a mix is made, and its drawn cover.
            "com/prism/music/data/seasonal/HolidayMixMaker.kt",
            "com/prism/music/ui/screens/HolidayCovers.kt",
            // The settings model (AppSettings, its groups, the keys, SettingsRepository) and Looks, as on the phone;
            // DataStore runs on the JVM, its file in the data folder (androidx.datastore.preferences, the stand-in).
            "com/prism/music/data/prefs/Settings.kt",
            "com/prism/music/data/prefs/LookValue.kt",
            "com/prism/music/data/prefs/BackupValue.kt",
            // Your own equalizer presets and a preset per sound device (android.util.Base64 has a stand-in for its codes).
            "com/prism/music/data/prefs/EqPresetStore.kt",
            "com/prism/music/data/looks/Looks.kt",
            "com/prism/music/data/looks/Seasons.kt",
            "com/prism/music/data/looks/LookStore.kt",
            // What a scheduled Day and night turn still changes over the listener's own changes (main, 1.8.9.6 I274).
            "com/prism/music/data/looks/LookColors.kt",
            "com/prism/music/data/looks/SunClock.kt",
            "com/prism/music/data/AutoplayLength.kt",
            // The player's queue rules (desktop.player): the explicit filter, and the songs heard this session.
            "com/prism/music/data/ExplicitFilter.kt",
            "com/prism/music/playback/SessionHeard.kt",
            "com/prism/music/ui/theme/Spectrum.kt",
            // Prism's theme, as on the phone (milestone 3): the color schemes from the accent, the cover's color, the
            // type and fonts, shapes and cover shapes, glass, icons. Their few Android pieces have desktop stand-ins
            // in the same packages (src/main/kotlin: android.*, androidx.core, androidx.palette, ui.text.font).
            "com/prism/music/ui/theme/Theme.kt",
            "com/prism/music/ui/theme/Tokens.kt",
            "com/prism/music/ui/theme/ColorMath.kt",
            "com/prism/music/ui/theme/CoverShapes.kt",
            "com/prism/music/ui/theme/Glass.kt",
            "com/prism/music/ui/theme/ArtistType.kt",
            "com/prism/music/ui/theme/PrismAvatars.kt",
            // The Classic icon pack (Prism 1.6's drawings): the sidebar and player bar draw with it when it is picked.
            "com/prism/music/ui/theme/ClassicIcons.kt",
            // The settings kit, as on the phone (milestone 3): the five row types, the group cards, the pick sheets and
            // their â“˜, with Prism's switch, slider, chips and segmented control. The desktop's stand-ins (src/main/kotlin)
            // give them a window's dialog for a sheet, the phone's icon drawings, and the few pieces of Components.kt
            // they reach. The pages themselves are the desktop's (desktop.ui.settings).
            "com/prism/music/ui/components/Controls.kt",
            "com/prism/music/ui/screens/SettingsKit.kt",
            "com/prism/music/ui/screens/settings/SettingsRows.kt",
            "com/prism/music/ui/screens/settings/SettingsGroup.kt",
            "com/prism/music/ui/screens/settings/PickSheet.kt",
            // The settings' merged choices (glass, changing screens; Home's).
            "com/prism/music/ui/screens/LookChoices.kt",
            "com/prism/music/ui/screens/HomeChoices.kt",
            // The player's and the lyrics' drawing, as on the phone (milestone 3, Â§3a point 2): the lyric renderer and its
            // styles, the player's backgrounds, the record and the tape, the visualizer and its ear, the pages'
            // backgrounds and the ambient frost. Their Android pieces have desktop stand-ins in the same packages
            // (src/main/kotlin: android.graphics.Bitmap, coil3, the container, the player's clock, PlayerParts.kt).
            "com/prism/music/ui/player/PlayerLyrics.kt",
            "com/prism/music/ui/player/LyricStyles.kt",
            "com/prism/music/ui/player/Backdrop.kt",
            // The player's Gradient and One color backgrounds (the cover's own colors), drawn through Paint's stand-in.
            "com/prism/music/ui/player/CoverGradient.kt",
            "com/prism/music/ui/player/Vinyl.kt",
            "com/prism/music/ui/player/Cassette.kt",
            "com/prism/music/ui/player/VisualizerViews.kt",
            "com/prism/music/playback/Visualizer.kt",
            "com/prism/music/ui/theme/Backdrops.kt",
            "com/prism/music/ui/theme/Designs.kt",
            "com/prism/music/ui/theme/SeasonalDesigns.kt",
            "com/prism/music/ui/theme/Blur.kt",
            "com/prism/music/ui/components/Frosted.kt",
            "com/prism/music/ui/components/OnScreen.kt",
            // The equalizer and Prism Spatial (milestone 4, B16 and B17): the phone's own filters and effects, as they are.
            // The headphone correction's maths (AutoEq profiles, the biquads) and the two Media3 processors run on the
            // desktop's mixed sound through Media3's processor calls (src/main/kotlin: androidx.media3.common.audio).
            "com/prism/music/playback/ParametricEq.kt",
            "com/prism/music/playback/ParametricEqProcessor.kt",
            "com/prism/music/playback/SpatialAudioProcessor.kt",
            "com/prism/music/playback/PlayedOut.kt",
            // Last.fm scrobbling (milestone 4, B4): the phone's client as it is; its prefs file is sealed on the desktop.
            "com/prism/music/data/lastfm/LastFm.kt",
            // Replay, Rewind, milestones, the monthly recap and Finish the lyric (milestone 4, B1-B3): the phone's counting,
            // calendars and story rules, as they are, on the desktop's own plays (desktop.replay).
            "com/prism/music/data/ReplayStats.kt",
            "com/prism/music/data/ReplayBuckets.kt",
            "com/prism/music/data/Rewind.kt",
            "com/prism/music/data/RewindParts.kt",
            "com/prism/music/data/Recap.kt",
            "com/prism/music/data/Milestones.kt",
            "com/prism/music/data/MilestoneWatch.kt",
            "com/prism/music/data/FinishLyric.kt",
            "com/prism/music/data/HistorySearch.kt",
            "com/prism/music/data/LibrarySearch.kt",
            "com/prism/music/data/imports/PlayStats.kt",
            "com/prism/music/data/imports/ImportModels.kt",
            // Replay's drawing that needs no phone screen: Home's Replay cards, the timeline chart, the recap's Home card.
            "com/prism/music/ui/screens/ReplayCards.kt",
            "com/prism/music/ui/screens/ReplayTimeline.kt",
            "com/prism/music/ui/screens/RecapHomeCard.kt",
            // Finish the lyric: the phone's card and game, as they are (songs with saved lyrics; the round plays on the desktop's player).
            "com/prism/music/ui/screens/FinishLyricScreen.kt",
            // Song extras, Holiday Mode and Community Looks (milestone 4, B12, B13, B15): versions picked to play in a
            // song's place, the once-a-season question, and the community gallery's index, as they are.
            "com/prism/music/data/SongVersions.kt",
            "com/prism/music/data/looks/SeasonPrompt.kt",
            "com/prism/music/data/looks/LookGallery.kt",
            // Self-test, diagnostics and crash log (milestone 4, B47): "Is playback working?"'s checks and their order, as
            // on the phone (desktop.diagnostics gives them this computer's pieces).
            "com/prism/music/data/SelfTest.kt",
            "com/prism/music/data/SelfTestChecks.kt",
            // Supporters and the gentle support asks (milestone 4, B48): the phone's rules (once each, after 100 hours, a
            // quiet first week, one a day, never with "I've supported Prism") and its list's reader; desktop.support draws them.
            "com/prism/music/ui/support/SupportAsks.kt",
            "com/prism/music/ui/support/Supporters.kt",
            // Spotify with the listener's own developer app (milestone 4, B6): the phone's official Web API client, its
            // sign-in (PKCE, the loopback redirect on 127.0.0.1:43827, the same address the phone registers), the store and
            // the playlists' mirror, as they are (desktop.spotify.DesktopSpotify). The web-player session's reads compile
            // only for SpotifyLibrary's sake: its sign-in waits for an embedded browser (B7).
            "com/prism/music/data/spotify/SpotifyAuth.kt",
            "com/prism/music/data/spotify/LoopbackReceiver.kt",
            "com/prism/music/data/spotify/SpotifyApi.kt",
            "com/prism/music/data/spotify/SpotifyParse.kt",
            "com/prism/music/data/spotify/SpotifyGuard.kt",
            "com/prism/music/data/spotify/SpotifyQueue.kt",
            "com/prism/music/data/spotify/SpotifyPlaylists.kt",
            "com/prism/music/data/spotify/SpotifyLibrary.kt",
            "com/prism/music/data/spotify/SpotifyStore.kt",
            "com/prism/music/data/spotify/SpotifySession.kt",
            "com/prism/music/data/spotify/SpotifyWeb.kt",
            "com/prism/music/data/spotify/SpotifyWebParse.kt",
            // desktop/spotify-web (milestone 7, B31): Spotify's canvas finder, as it is (desktop.spotify.SpotifyCanvasFinder).
            "com/prism/music/data/spotify/SpotifyCanvas.kt",
            // Podcasts (milestone 4, B10): feeds read, guarded and kept the phone's way (data/library/rss-shows.json), episodes'
            // places (EpisodeProgress, its prefs files in data/prefs) and a show's episode search, as they are.
            "com/prism/music/data/podcast/RssFeed.kt",
            "com/prism/music/data/podcast/RssGuard.kt",
            "com/prism/music/data/podcast/RssPodcasts.kt",
            "com/prism/music/data/podcast/EpisodeSearch.kt",
            "com/prism/music/data/EpisodeProgress.kt",
            // Smart playlists, tags and Prism's own playlists (milestone 4, B11): the phone's rules as one SQL query on the
            // database, its tags and its playlist file (data/library/prism.json). Room's Android-only raw SQL has desktop
            // stand-ins (com.prism.music.data.DesktopSql, androidx.sqlite.db, android.database). Keys by the Camelot wheel.
            "com/prism/music/data/PrismLibrary.kt",
            // Sync (plan-sync.md, Part 2): the adapters of the stores both apps keep the same way (the library file, the
            // prefs files, the database, Looks and settings, own lyrics), shared as they are (desktop.sync.DesktopSync).
            "com/prism/music/sync/LibraryKinds.kt",
            "com/prism/music/sync/PrefsKinds.kt",
            "com/prism/music/sync/DbKinds.kt",
            "com/prism/music/sync/LookKinds.kt",
            "com/prism/music/sync/LyricsKinds.kt",
            "com/prism/music/sync/SyncWords.kt",
            // Sync 1b: Prism's playlists kept in the YouTube account, the phone's class around :core's PlaylistMirror.
            "com/prism/music/data/PrismPlaylistMirror.kt",
            "com/prism/music/data/SmartPlaylists.kt",
            "com/prism/music/data/SongTags.kt",
            // The tags' and measurements' tables with their DAOs (the desktop's database had the tables alone).
            "com/prism/music/data/db/Tags.kt",
            "com/prism/music/data/db/Traits.kt",
            "com/prism/music/playback/MusicKey.kt",
            "com/prism/music/playback/sing/Fft.kt",
            // desktop/sound (milestone 5, B18-B21): crossfade, Automix, DJ mode and Mix it yourself. The phone's rules and
            // maths as they are: the skip-blend's timings and level match, Automix's moves and their effects, saved
            // transitions' points and sound, the song scan (tempo, edges, key, loudness, shape and outline, fed from the
            // desktop's own decoders: android.media's stand-ins are never called) and DJ mode's ordering.
            "com/prism/music/playback/SkipFadeRules.kt",
            "com/prism/music/playback/MixMoves.kt",
            "com/prism/music/playback/Transitions.kt",
            "com/prism/music/playback/TransitionFx.kt",
            "com/prism/music/playback/MixTempo.kt",
            "com/prism/music/playback/QuickScan.kt",
            "com/prism/music/playback/BackgroundBudget.kt",
            "com/prism/music/playback/SongShape.kt",
            "com/prism/music/playback/Energy.kt",
            "com/prism/music/playback/DjSequencer.kt",
            "com/prism/music/playback/DjMode.kt",
            "com/prism/music/data/SongWaves.kt",
            "com/prism/music/data/SongTraits.kt",
            // desktop/finish-m9 (B42): Blend taste-code encoding/decoding and deterministic matching maths.
            "com/prism/music/data/blend/BlendCode.kt",
            "com/prism/music/data/blend/BlendMaths.kt",
            // desktop/sing (B44, B45): Sing's separation (Spleeter on ONNX Runtime, the quick way, the pace rules), its
            // store of separated vocals, and song recognition's fingerprint and Shazam lookup, as they are on the phone.
            "com/prism/music/playback/sing/Spleeter.kt",
            "com/prism/music/playback/sing/SingPace.kt",
            "com/prism/music/playback/sing/StemStore.kt",
            "com/prism/music/data/recognize/ShazamSignature.kt",
            "com/prism/music/data/recognize/Shazam.kt",
            // desktop/devices (F3, B35-B41): Prism Connect beyond the sign-in, as on the phone: reaching another Prism, the
            // web remote's server and pairing, casting to UPnP / DLNA speakers, TVs and Sonos (SSDP, descriptions, SOAP, the
            // media server) and Google Cast (Prism's own Cast protocol over TLS). The desktop's doors are in desktop.connect.
            "com/prism/music/connect/LinkReach.kt",
            "com/prism/music/connect/RemoteServer.kt",
            "com/prism/music/connect/Upnp.kt",
            "com/prism/music/connect/Discovery.kt",
            "com/prism/music/connect/LanHttp.kt",
            "com/prism/music/connect/MediaServer.kt",
            "com/prism/music/connect/RendererControl.kt",
            "com/prism/music/connect/RendererLink.kt",
            "com/prism/music/connect/CastBodies.kt",
            "com/prism/music/connect/GoogleCast.kt",
            // Offline and your files (desktop/offline, B22-B27): Library's "Downloaded" rules, offline queues, and the
            // phone's lyric tag reader and writer for your own files, as they are.
            "com/prism/music/data/LibraryDownloaded.kt",
            "com/prism/music/playback/OfflineQueue.kt",
            "com/prism/music/data/local/EmbeddedLyrics.kt",
            "com/prism/music/data/local/LyricsTags.kt",
            // Pages kept for offline (B24): the account's lists and the playlists, albums and artists opened.
            "com/prism/music/data/OfflineLibrary.kt",
            "com/prism/music/data/PlaylistMembership.kt",
            // Your own files standing in for streams (B25): the phone's matching and which file wins.
            "com/prism/music/data/local/OwnFiles.kt",
            // desktop/picture (B29): Canvas's animated covers as the phone finds them (Apple Music, Tidal, the community
            // list), its rules for which picture shows, and Spotify's canvas source: the seam the Spotify web session
            // plugs into later (desktop.canvas.DesktopCanvas.connectSpotify), as on the phone.
            "com/prism/music/data/canvas/Canvas.kt",
            "com/prism/music/data/canvas/VideoCanvas.kt",
            "com/prism/music/data/canvas/CanvasWanted.kt",
            "com/prism/music/data/canvas/ImmersiveCanvas.kt",
            "com/prism/music/data/canvas/SpotifyCanvasSource.kt",
            "com/prism/music/data/canvas/ClipFinder.kt",
            "com/prism/music/data/canvas/Storyboard.kt",
            "com/prism/music/data/canvas/CanvasTimes.kt",
            "com/prism/music/data/canvas/FrameJudge.kt",
            "com/prism/music/data/canvas/Fmp4.kt",
            "com/prism/music/data/canvas/ClipFetch.kt",
            "com/prism/music/data/canvas/ClipFiles.kt",
            "com/prism/music/data/canvas/ClipRefine.kt",
            "com/prism/music/data/canvas/ClipRepository.kt",
            "com/prism/music/data/spotify/SpotifyCanvas.kt",
            // desktop/picture (B28): the phone's music-video sync (its matching: desktop.video.DesktopVideoSync decodes).
            "com/prism/music/playback/VideoSync.kt",
            "com/prism/music/playback/Downmix.kt",
        )
        // desktop/devices: the shared servers (the web remote, the casting media server) listen on the one address
        // DesktopBind names (this computer's home network card; 127.0.0.1 until one is picked, and in every test), never on
        // every address as the phone does. Only the two lines that open the server change; DesktopBindTest checks both.
        filesMatching("com/prism/music/connect/HttpServer.kt") {
            filter { it.replace("ServerSocket(preferredPort)", "DesktopBind.server(preferredPort)").replace("ServerSocket(0)", "DesktopBind.server(0)") }
        }
    }
    into(sharedSrc)
}
// desktop/offline (B26): the phone's vendored Apple Lossless decoder (Java, BSD-3), compiled as it is.
val sharedJava = layout.buildDirectory.dir("shared-java")
val copySharedJava by tasks.registering(Sync::class) {
    from("../app/src/main/java") { include("com/beatofthedrum/alacdecoder/**") }
    into(sharedJava)
}
sourceSets.main { java.srcDir(copySharedJava) }
sourceSets.main {
    kotlin.srcDir(copyShared)
}
// The phone's own tests of the shared Replay maths (milestone 4, B1-B3), run as they are on the desktop's copy of that
// code: the same answers on both, checked by the phone's own cases. Only tests that need no Android (no Robolectric).
val sharedTestSrc = layout.buildDirectory.dir("shared-test-src")
val copySharedTests by tasks.registering(Sync::class) {
    from("../app/src/test/java") {
        include(
            "com/prism/music/ReplayBucketsTest.kt",
            "com/prism/music/MilestonesTest.kt",
            "com/prism/music/RecapCalendarTest.kt",
            "com/prism/music/RecapNoticeTest.kt",
            "com/prism/music/RewindPartsTest.kt",
            "com/prism/music/FinishLyricTest.kt",
            "com/prism/music/ReplayGridsTest.kt",
            // desktop/sound: the phone's own tests of the shared Mix maths (Automix's moves, transitions' lengths, the scan's
            // tempo, key, energy and shape, DJ mode's order), run on the desktop's copy. (SkipFadeRulesTest and TransitionFxTest
            // need the phone's SkipFade and Media3 itself: they stay on the phone.)
            "com/prism/music/MixMovesTest.kt",
            "com/prism/music/MixTempoTest.kt",
            "com/prism/music/TransitionLengthAgreeTest.kt",
            "com/prism/music/EnergyTest.kt",
            "com/prism/music/KeyDetectorTest.kt",
            "com/prism/music/DjSequencerTest.kt",
            "com/prism/music/DjShuffleTest.kt",
            "com/prism/music/playback/MixTempoStreamTest.kt",
            "com/prism/music/playback/ScanAllocationTest.kt",
            "com/prism/music/playback/ScanReference.kt",
        )
    }
    into(sharedTestSrc)
}
sourceSets.test {
    kotlin.srcDir(copySharedTests)
}
tasks.processResources {
    from("../app/src/main/assets") { include("ejs/**") }
    // The time zones' places, for a Look by day and night at sunrise and sunset (the shared SunClock reads assets/).
    from("../app/src/main/assets") { include("looks/zones.txt"); into("assets") }
    // The Supporters list shipped with the phone (read only, never edited here): the shared Supporters reads assets/.
    from("../app/src/main/assets") { include("supporters.json"); into("assets") }
    // The phone's English and 31 translations (read-only); values-night-v31 and values-v31 hold colors/themes, not strings.
    from("../app/src/main/res") {
        include("values/strings.xml", "values-*/strings.xml")
        exclude("values-night-v31/**", "values-v31/**")
    }
    // The phone's typefaces (Text â†’ Font), read by the shared AppFonts through R.font (fonts/<name>.ttf|otf).
    from("../app/src/main/res/font") { include("*.ttf", "*.otf"); into("fonts") }
    // License texts the phone already ships (read only); the desktop's own are in src/main/resources/licenses.
    from("../app/src/main/assets/licenses") { into("licenses") }
    // Prism's icon for the windows and the tray (the .ico goes to the installer; see desktop/icons).
    from("icons") { include("prism.png"); into("icons") }
    // Prism's icon drawings, read by the desktop's PrismIcons (com.prism.music.ui.theme) as the phone's generator reads them.
    from("../design/icons") { include("*.svg"); into("icons/prism") }
    // desktop/devices: the web remote's page, as the phone serves it (read only).
    from("../app/src/main/assets") { include("remote/**") }
}

val graalSpike by configurations.creating

dependencies {
    // Prism's engine, the phone's own :core (settings.gradle.kts). Kuromoji's dictionary is downloaded on first use, as
    // below, so it isn't packed.
    implementation(project(":core")) { exclude(group = "com.atilika.kuromoji") }
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    // The settings' store, the phone's DataStore version (Preferences, on the JVM); Apache-2.0.
    implementation("androidx.datastore:datastore-preferences-core:1.2.1")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.5")
    implementation("org.jsoup:jsoup:1.23.2")
    // Prism's glass (Liquid and Frosted), the same library and version as on the phone; Apache-2.0.
    implementation("dev.chrisbanes.haze:haze:2.0.1")
    implementation("dev.chrisbanes.haze:haze-blur:2.0.1")
    implementation("dev.chrisbanes.haze:haze-glass:2.0.1")
    implementation("org.mozilla:rhino:1.9.2")
    // GraalJS: compared in the spike only, not shipped (V8 through Javet won).
    compileOnly("org.graalvm.polyglot:polyglot:23.1.2")
    graalSpike("org.graalvm.polyglot:polyglot:23.1.2")
    graalSpike("org.graalvm.polyglot:js-community:23.1.2")
    implementation("com.caoccao.javet:javet:6.0.4")
    implementation("com.caoccao.javet:$JAVET_V8:6.0.4")
    // The player's decoders, pure Java (plan D3): Opus (BSD-3) and AAC (Apache-2.0; not FDK-AAC).
    implementation("io.github.jaredmdobson:concentus:1.0.2")
    implementation("com.tianscar.javasound:jaad:0.9.4")
    // Windows' media flyout and media keys (desktop.os.WindowsMedia): WinRT through COM, no native code of our own.
    // Apache-2.0 / LGPL-2.1 dual license (used under Apache-2.0).
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    // The sign-in page's pairing QR code, the same library and version as on the phone; Apache-2.0.
    implementation("com.google.zxing:core:3.5.3")
    // Podcast feeds' XML, read the phone's way (XmlPullParser): kXML 2, the parser Android itself carries; MIT license.
    implementation("net.sf.kxml:kxml2:2.3.0")
    // RSS episodes' MP3 sound: JLayer, a pure-Java MP3 decoder; LGPL-2.1.
    implementation("javazoom:jlayer:1.0.1")
    // desktop/picture: music videos, Canvas and live stations (F2, B28-B30, B43). FFmpeg through bytedeco's JavaCPP
    // presets (Apache-2.0), the LGPL build of FFmpeg (LGPL-3.0-or-later; never the "-gpl" one), Windows x64 natives
    // only. The app ships them trimmed (ffmpegNatives, below); the tests take the whole jar (its ffmpeg.exe makes clips).
    implementation("org.bytedeco:javacpp:1.5.14")
    implementation("org.bytedeco:javacpp:1.5.14:$NATIVE_CLASSIFIER")
    implementation("org.bytedeco:ffmpeg:8.1.2-1.5.14")
    runtimeOnly(files(layout.buildDirectory.file("ffmpeg-natives/$FFMPEG_NATIVES_SHIPPED")).builtBy("ffmpegNatives"))
    testRuntimeOnly("org.bytedeco:ffmpeg:8.1.2-1.5.14:$NATIVE_CLASSIFIER")
    // desktop/offline (B25-B27): Ogg Vorbis files (JOrbis, LGPL-2.0-or-later) and your files' tags (JAudiotagger, LGPL-2.1).
    implementation("org.jcraft:jorbis:0.0.17")
    implementation("net.jthink:jaudiotagger:3.0.1")
    // Japanese readings: the dictionary is downloaded on first use, as on Android (ModelStore), so not packed.
    // Mac port: Kuromoji's code ships (kuromojiLean: its jar without the dictionary's .bin files); the tests read the
    // dictionary from the whole jar (Japanese.bundled()).
    implementation("com.atilika.kuromoji:kuromoji-core:0.9.0")
    implementation(files(layout.buildDirectory.file("kuromoji/$KUROMOJI_SHIPPED")).builtBy("kuromojiLean"))
    testImplementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    graalSpike("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // The database: Room with SQLite built in (the phone's Room version; Apache-2.0, SQLite itself public domain).
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.sqlite:sqlite-bundled:2.6.2")
    // desktop/devices (F3): finding Prisms and Google Cast devices on the home network in place of Android's NSD (mDNS /
    // DNS-SD); JmDNS is Apache-2.0, its logging facade slf4j-api MIT.
    implementation("org.jmdns:jmdns:3.6.5")
    ksp("androidx.room:room-compiler:2.8.5")
    testImplementation("androidx.room:room-testing:2.8.5")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
    testImplementation(compose.desktop.uiTestJUnit4)
}

compose.desktop {
    application {
        mainClass = "desktop.app.MainKt"
        nativeDistributions {
            if (hostMac) targetFormats(TargetFormat.Dmg) else targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Prism"
            packageVersion = msiVersionOf(prismVersion)
            vendor = "Yigder"
            description = "Prism"
            licenseFile.set(file("../LICENSE"))
            modules("java.instrument", "java.management", "java.net.http", "jdk.dynalink", "jdk.unsupported", "java.naming", "jdk.crypto.ec", "java.sql")
            // B49: no installer file associations (they can take a music type over); the installed app adds itself to
            // "Open with" and registers prism:// links instead (desktop.app.WindowsRegistration).
            // The program goes to %LOCALAPPDATA%\PrismApp. Uninstalling, and so every update, deletes the whole install
            // folder, and the default (%LOCALAPPDATA%\Prism) is the data folder: the library and the sign-in would go too.
            // One folder name only: the installer tool refuses a nested one for a per-user install (ICE64).
            windows { msiPackageVersion = forkMsiVersion(prismVersion); exePackageVersion = forkMsiVersion(prismVersion); installationPath = "PrismApp"; iconFile.set(file("icons/prism.ico")); menuGroup = "Prism"; upgradeUuid = "6f1b8c1e-3d0a-4c55-9a77-2b0b3f8e9a10"; shortcut = true; perUserInstall = true }
            // Mac port: Prism.app in a .dmg. The data stays in ~/Library/Application Support/Prism (desktop.data.DesktopPaths).
            macOS {
                bundleID = "com.prism.music.desktop"
                appCategory = "public.app-category.music"
                if (file("icons/prism.icns").isFile) iconFile.set(file("icons/prism.icns"))
                // Local network (Handoff, sync, casting: Bonjour types it looks for) and the microphone (voice search,
                // song recognition): macOS asks the user once and needs the reasons written in the app.
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSLocalNetworkUsageDescription</key>
                        <string>Prism finds your phone, speakers and TVs on your Wi-Fi to move music between them.</string>
                        <key>NSBonjourServices</key>
                        <array>
                            <string>_prismconnect._tcp</string>
                            <string>_prismsync._tcp</string>
                            <string>_prismlisten._tcp</string>
                            <string>_googlecast._tcp</string>
                        </array>
                        <key>NSMicrophoneUsageDescription</key>
                        <string>Prism listens only while you search by voice or ask it to recognize a song.</string>
                    """.trimIndent()
                }
            }
        }
    }
}

// Checks pass the app's switches through Gradle: `-Pprism.volume=0 -Pprism.autoplay="query"` reach `run` as
// -Dprism.volume / -Dprism.autoplay (only for `run`; nothing is baked into the packaged app).
afterEvaluate {
    tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
        project.properties.filterKeys { it.startsWith("prism.") }.forEach { (k, v) -> systemProperty(k, v.toString()) }
    }
}

tasks.register<JavaExec>("spike") {
    group = "spike"
    classpath = sourceSets.main.get().runtimeClasspath + graalSpike
    mainClass.set(providers.gradleProperty("main").orElse("desktop.spike.SpikeKt"))
    args = (providers.gradleProperty("args").orNull ?: "").split(" ").filter { it.isNotBlank() }
    workingDir = projectDir
    providers.gradleProperty("js").orNull?.let { systemProperty("prism.js", it) }
    providers.gradleProperty("rhinoVersion").orNull?.let { systemProperty("prism.rhinoVersion", it) }
    jvmArgs("-Xss16m")
}

// Prism's own words on the desktop: R.string ids generated from the app's values/strings.xml (31 languages live beside
// it in values-*/) and the desktop's own values/desktop_strings.xml (d_-prefixed ids), so shared and desktop code both
// resolve through tr(R.string.x) in the user's language.
val genStrings by tasks.registering {
    val xml = file("../app/src/main/res/values/strings.xml")
    val desktopXml = file("src/main/resources/values/desktop_strings.xml")
    val fontDir = file("../app/src/main/res/font")
    val out = layout.buildDirectory.dir("gen-strings")
    inputs.file(xml)
    if (desktopXml.exists()) inputs.file(desktopXml)
    inputs.dir(fontDir)
    outputs.dir(out)
    doLast {
        val text = xml.readText()
        val phoneNames = Regex("<string name=\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }.distinct().toList()
        val phonePlurals = Regex("<plurals name=\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }.distinct().toList()
        val desktopText = if (desktopXml.isFile) desktopXml.readText() else ""
        val desktopNames = Regex("<string name=\"([^\"]+)\"").findAll(desktopText).map { it.groupValues[1] }.distinct().toList()
        val desktopPlurals = Regex("<plurals name=\"([^\"]+)\"").findAll(desktopText).map { it.groupValues[1] }.distinct().toList()
        desktopNames.firstOrNull { !it.startsWith("d_") }?.let { error("Desktop string '$it' must start with 'd_'") }
        desktopPlurals.firstOrNull { !it.startsWith("d_") }?.let { error("Desktop plural '$it' must start with 'd_'") }
        val names = (phoneNames + desktopNames).distinct()
        val plurals = (phonePlurals + desktopPlurals).distinct()
        val sb = StringBuilder("package com.prism.music\n\n@Suppress(\"ClassName\", \"ObjectPropertyName\")\nobject R {\n    object string {\n")
        names.forEachIndexed { i, n -> sb.append("        const val $n = ${0x7f100000 + i}\n") }
        sb.append("    }\n    object plurals {\n")
        plurals.forEachIndexed { i, n -> sb.append("        const val $n = ${0x7f110000 + i}\n") }
        // R.font: the phone's typefaces, by file name (FONT_FILES, read by the desktop's Font(resId) stand-in).
        val fonts = fontDir.listFiles().orEmpty().map { it.name }.filter { it.endsWith(".ttf") || it.endsWith(".otf") }.sorted()
        sb.append("    }\n    object font {\n")
        fonts.forEachIndexed { i, n -> sb.append("        const val ${n.substringBeforeLast('.')} = ${0x7f120000 + i}\n") }
        sb.append("    }\n}\n\ninternal val FONT_FILES: Array<String> = arrayOf(${fonts.joinToString { "\"$it\"" }})\n")
        sb.append("\ninternal val STRING_NAMES: Array<String> = arrayOf(\n")
        // Chunked so no single method gets too big.
        names.forEach { sb.append("    \"$it\",\n") }
        sb.append(")\n")
        // The plurals' names, for the desktop's trp.
        sb.append("\ninternal val PLURAL_NAMES: Array<String> = arrayOf(\n")
        plurals.forEach { sb.append("    \"$it\",\n") }
        sb.append(")\n")
        val dir = out.get().asFile.resolve("com/prism/music").apply { mkdirs() }
        dir.resolve("R.kt").writeText(sb.toString())
    }
}
sourceSets.main { kotlin.srcDir(genStrings) }

// Settings' search (desktop.ui.settings.SettingsSearch): every titled row and group of the desktop's settings pages,
// read from the pages' own code, so a new row is found without a list to keep. A page's file is <Page>Page.kt
// (SettingsPage's name in camel case); a group is `Group(<title>`, a row is one of the kit's rows called with its title
// first. Titles are the phone's strings (`tr(R.string.x)`) or the desktop's own words (`DesktopWords.X`).
val genSettingsIndex by tasks.registering {
    val pages = file("src/main/kotlin/desktop/ui/settings/pages")
    val out = layout.buildDirectory.dir("gen-settings-index")
    inputs.dir(pages)
    outputs.dir(out)
    doLast {
        val title = """(tr\(R\.string\.\w+\)|DesktopWords\.\w+)"""
        val rows = "SwitchRow|PickRow|SliderRow|ChoiceRow|ShowChipsRow|LinkRow|PickCardsRow|PickListRow|ColorRow|OrderRow|TextRow"
        val token = Regex("""\bGroup\(\s*$title|\b(?:$rows)\(\s*$title""")
        val comments = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
        val lineComments = Regex("""//[^\n]*""")
        val sb = StringBuilder()
        sb.append("package desktop.ui.settings\n\nimport com.prism.music.R\nimport com.prism.music.tr\n\n")
        sb.append("/** Generated by desktop/build.gradle.kts (genSettingsIndex) from the settings pages' code: (page key, group, row title). */\n")
        sb.append("internal object SettingsIndexData {\n    fun entries(): List<Triple<String, String?, String>> = listOf(\n")
        pages.listFiles { f -> f.name.endsWith("Page.kt") }.orEmpty().sortedBy { it.name }.forEach { f ->
            val key = f.name.removeSuffix("Page.kt").replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()
            val text = f.readText().replace(comments, " ").replace(lineComments, " ")
            var group = "null"
            token.findAll(text).forEach { m ->
                val g = m.groups[1]?.value
                if (g != null) {
                    group = g
                    sb.append("        Triple(SettingsPage.$key.key, $g, $g),\n")
                } else sb.append("        Triple(SettingsPage.$key.key, $group, ${m.groups[2]!!.value}),\n")
            }
        }
        sb.append("    )\n}\n")
        val dir = out.get().asFile.resolve("desktop/ui/settings").apply { mkdirs() }
        dir.resolve("SettingsIndexData.kt").writeText(sb.toString())
    }
}
sourceSets.main { kotlin.srcDir(genSettingsIndex) }

// Prism's Last.fm key and secret, as the phone's build reads them (local.properties at the repository's root:
// lastfm.apiKey, lastfm.secret; not in git). A build without them doesn't offer Last.fm, as on the phone.
val lastFmKeys: Pair<String, String> = file("../local.properties").takeIf { it.isFile }?.let { f ->
    val p = Properties().apply { f.reader().use { load(it) } }
    p.getProperty("lastfm.apiKey", "").trim() to p.getProperty("lastfm.secret", "").trim()
} ?: ("" to "")

val genBuildInfo by tasks.registering {
    val version = prismVersion
    val preview = prismPreview
    val msi = msiVersionOf(prismVersion)
    val lastFm = lastFmKeys
    val out = layout.buildDirectory.dir("gen-buildinfo")
    inputs.property("version", version)
    inputs.property("preview", preview)
    inputs.property("lastFm", lastFm.toString().hashCode())
    outputs.dir(out)
    doLast {
        val dir = out.get().asFile.resolve("desktop/app").apply { mkdirs() }
        dir.resolve("BuildInfo.kt").writeText(
            "package desktop.app\n\n/** Generated by build.gradle.kts from prismVersion and prismPreview. */\nobject BuildInfo {\n" +
                "    const val VERSION = \"$version\"\n    const val PREVIEW = $preview\n    const val MSI_VERSION = \"$msi\"\n" +
                "    internal const val LASTFM_KEY = \"${lastFm.first}\"\n    internal const val LASTFM_SECRET = \"${lastFm.second}\"\n}\n"
        )
    }
}

/** The installer under the name it is released with: Prism-Setup-<version>[-preview].msi, beside jpackage's own. */
val releaseMsi by tasks.registering(Copy::class) {
    dependsOn("packageMsi")
    from(layout.buildDirectory.dir("compose/binaries/main/msi")) { include("Prism-${msiVersionOf(prismVersion)}.msi") }
    into(layout.buildDirectory.dir("release"))
    rename { "Prism-Setup-$prismVersion${if (prismPreview) "-preview" else ""}.msi" }
}
sourceSets.main { kotlin.srcDir(genBuildInfo) }

// The Cupertino, Facet and Dots icon packs, from the phone's own sources (read only), so the desktop can't drift from
// them: the Cupertino drawings and their helpers (ui/theme/PrismIcons.kt, with which icon each redraws) and the
// geometry the phone's build turns drawings into Facet and Dots with (app/build.gradle.kts's IconGeometry). The desktop's
// PrismIcons (com.prism.music.ui.theme) draws from them at run time.
val genIconPacks by tasks.registering {
    val icons = file("../app/src/main/java/com/prism/music/ui/theme/PrismIcons.kt")
    val appBuild = file("../app/build.gradle.kts")
    val out = layout.buildDirectory.dir("gen-icon-packs")
    inputs.file(icons); inputs.file(appBuild)
    outputs.dir(out)
    doLast {
        val src = icons.readText().replace("\r\n", "\n")
        fun cut(text: String, start: String, end: String): String {
            val a = text.indexOf(start).also { require(it >= 0) { "genIconPacks: '$start' not found" } }
            val b = text.indexOf(end, a).also { require(it >= 0) { "genIconPacks: '$end' not found" } }
            return text.substring(a, b)
        }
        val imports = Regex("^import .*$", RegexOption.MULTILINE).findAll(src).joinToString("\n") { it.value }
        val helpers = cut(src, "    private const val STROKE", "    // ----------------------------------------------------------------")
        val cupertino = cut(src, "    private object Cupertino {", "\n}\n").replace("    private object Cupertino {", "    object Cupertino {")
        val twins = Regex("""val \w+ = drawn\("(\w+)"(, filled = true)?\)\.or \{ Cupertino\.(\w+) \}""").findAll(src)
            .joinToString("\n") { m -> "        \"${m.groupValues[1]}|${m.groupValues[2].isNotEmpty()}\" -> Cupertino.${m.groupValues[3]}" }
        require(twins.isNotEmpty()) { "genIconPacks: no Cupertino twins found" }
        val geo = appBuild.readText().replace("\r\n", "\n").let { cut(it, "object IconGeometry {", "\n}\n") + "\n}\n" }
        val dir = out.get().asFile.resolve("com/prism/music/ui/theme").apply { mkdirs() }
        dir.resolve("CupertinoIcons.kt").writeText(
            "// Generated by desktop/build.gradle.kts (genIconPacks) from app/src/main/java/com/prism/music/ui/theme/PrismIcons.kt.\n" +
                "@file:Suppress(\"unused\", \"UnusedImport\")\npackage com.prism.music.ui.theme\n\n$imports\n\n" +
                "/** The phone's Cupertino pack, as it draws it; [find] is the icon it redraws for a drawing's name, or null. */\n" +
                "internal object CupertinoIcons {\n$helpers$cupertino\n\n" +
                "    fun find(name: String, filled: Boolean): ImageVector? = when (\"\$name|\$filled\") {\n$twins\n        else -> null\n    }\n}\n",
        )
        dir.resolve("IconGeometry.kt").writeText(
            "// Generated by desktop/build.gradle.kts (genIconPacks) from app/build.gradle.kts's IconGeometry (Facet and Dots).\n" +
                "package com.prism.music.ui.theme\n\nimport java.awt.geom.Path2D\n\ninternal " + geo,
        )
    }
}
sourceSets.main { kotlin.srcDir(genIconPacks) }

// desktop/picture: FFmpeg's Windows natives as shipped, without what Prism never loads: the filters and devices
// (avfilter, avdevice and their JNI parts) and the command-line programs (ffmpeg.exe, ffprobe.exe), about 11 MB.
val ffmpegNativesFull by configurations.creating { isTransitive = false }
dependencies { ffmpegNativesFull("org.bytedeco:ffmpeg:8.1.2-1.5.14:$NATIVE_CLASSIFIER") }
val ffmpegNatives by tasks.registering(Jar::class) {
    archiveFileName.set(FFMPEG_NATIVES_SHIPPED)
    destinationDirectory.set(layout.buildDirectory.dir("ffmpeg-natives"))
    from({ ffmpegNativesFull.map { zipTree(it) } })
    exclude(
        "**/avfilter-*", "**/avdevice-*", "**/jniavfilter*", "**/jniavdevice*", "**/ffmpeg.exe", "**/ffprobe.exe",
        // Mac port: the same parts in the macOS jar (libavfilter.N.dylib, and the two programs without .exe).
        "**/libavfilter*", "**/libavdevice*", "**/libjniavfilter*", "**/libjniavdevice*", "**/macosx-arm64/ffmpeg", "**/macosx-arm64/ffprobe",
        "META-INF/native-image/*/jniavfilter/**", "META-INF/native-image/*/jniavdevice/**",
    )
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// Mac port: Kuromoji's IPADIC jar as shipped: its classes only. The dictionary (com/atilika/kuromoji/ipadic/*.bin,
// 33 MB unpacked) comes from Prism's models-v1 release when Japanese lyrics are first romanized (desktop.lyrics.JapaneseReadings).
val kuromojiFull by configurations.creating { isTransitive = false }
dependencies { kuromojiFull("com.atilika.kuromoji:kuromoji-ipadic:0.9.0") }
val kuromojiLean by tasks.registering(Jar::class) {
    archiveFileName.set(KUROMOJI_SHIPPED)
    destinationDirectory.set(layout.buildDirectory.dir("kuromoji"))
    from({ kuromojiFull.map { zipTree(it) } })
    exclude("com/atilika/kuromoji/ipadic/*.bin")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// What ships works: after the tests, FFmpeg loads and decodes from the trimmed natives alone (the clips and tone the
// tests made), and the left-out parts really are gone.
val shippedFfmpegTest by tasks.registering(Test::class) {
    description = "FFmpeg from the shipped (trimmed) natives only"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().output + sourceSets.main.get().runtimeClasspath +
        configurations.testRuntimeClasspath.get().filter { !it.name.startsWith("ffmpeg-8.1.2-1.5.14-$NATIVE_CLASSIFIER") }
    useJUnit()
    filter { includeTestsMatching("desktop.video.ShippedFfmpegCheck") }
    systemProperty("prism.data", layout.buildDirectory.dir("test-data").get().asFile.absolutePath)
    systemProperty("prism.shippedNatives", "true")
    mustRunAfter(tasks.test)
    // It decodes clips the whole suite makes (the video and sound tests, with ffmpeg.exe); a run of a few tests (--tests)
    // may make none, and then the check waits for a full run instead of failing.
    val media = layout.buildDirectory.dir("test-data/test-media").get().asFile
    onlyIf("the tests made its clips") { media.resolve("clip.mp4").isFile && media.resolve("tone.aac").isFile }
}

// As on Android: tests that reach real services carry @Category(LiveNetwork::class) and are left out unless -Plive
// (everything) or -PliveOnly (only them).
tasks.test {
    useJUnit {
        when {
            project.hasProperty("liveOnly") -> includeCategories("desktop.test.LiveNetwork")
            project.hasProperty("live") -> {}
            else -> excludeCategories("desktop.test.LiveNetwork")
        }
    }
    jvmArgs("-Xss16m")
    // A cap on the whole run (-PtestTimeoutMinutes=40), so a test that hangs fails the run instead of holding it for hours.
    (project.findProperty("testTimeoutMinutes") as String?)?.toLongOrNull()?.let { timeout.set(Duration.ofMinutes(it)) }
    // desktop/picture: the tests use FFmpeg's whole natives jar, not the trimmed copy the app ships (see ffmpegNatives).
    classpath = classpath.filter { it.name != FFMPEG_NATIVES_SHIPPED && it.name != KUROMOJI_SHIPPED }
    finalizedBy(shippedFfmpegTest)
    // Tests never touch the real data folder (%LOCALAPPDATA%\Prism): desktop.data.DesktopPaths reads this first.
    systemProperty("prism.data", layout.buildDirectory.dir("test-data").get().asFile.absolutePath)
}

// The About page's license list must cover everything the packaged app ships. This writes the resolved runtime
// classpath's module ids (group:name, one per line, only modules that bring a jar) for LicensesCompletenessTest.
val licenseModules by tasks.registering {
    val runtime = configurations.named("runtimeClasspath")
    val ids = runtime.flatMap { c -> c.incoming.artifacts.resolvedArtifacts }.map { arts ->
        arts.mapNotNull { (it.id.componentIdentifier as? org.gradle.api.artifacts.component.ModuleComponentIdentifier)?.let { m -> "${m.group}:${m.module}" } }
            .distinct().sorted()
    }
    val out = layout.buildDirectory.dir("gen-license-modules")
    inputs.property("ids", ids)
    outputs.dir(out)
    doLast {
        val f = out.get().asFile.resolve("prism-runtime-modules.txt")
        f.parentFile.mkdirs()
        f.writeText(ids.get().joinToString("\n", postfix = "\n"))
    }
}
sourceSets.test { resources.srcDir(licenseModules) }

// desktop/sing (B44): ONNX Runtime for Java (Microsoft, MIT), which Sing runs Spleeter on, with only its Windows x64
// libraries: the published jar carries every system's (51 MB); this copy of it drops the others (Linux, Mac). The same
// version as the phone's. Loaded only when Sing first separates a song.
val ortFull by configurations.creating { isTransitive = false }
dependencies { ortFull("com.microsoft.onnxruntime:onnxruntime:1.31.0") }
// desktop/sing: the jar as Maven Central has it (its SHA-1 there, b7a30ddd…, matched on 13 Dec 2026), checked before
// it's repacked with only its Windows x64 libraries and without any signature files (a repacked jar isn't signed).
val ortSha256 = "d3f903af31fe8f01300adb6b2b67297aa5bee7895909afc32e76ef29a3921149"
val ortWindowsJar by tasks.registering(Jar::class) {
    // Mac port: the same jar with the Apple-silicon natives (osx-aarch64) on a Mac.
    archiveFileName.set(if (hostMac) "onnxruntime-1.31.0-osx-aarch64.jar" else "onnxruntime-1.31.0-win-x64.jar")
    destinationDirectory.set(layout.buildDirectory.dir("onnxruntime"))
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    inputs.property("ortSha256", ortSha256)
    doFirst {
        val sha = MessageDigest.getInstance("SHA-256").digest(ortFull.singleFile.readBytes()).joinToString("") { "%02x".format(it) }
        check(sha == ortSha256) { "onnxruntime-1.31.0.jar isn't the one checked (SHA-256 $sha)" }
    }
    from({ zipTree(ortFull.singleFile) }) {
        exclude { it.path.startsWith("ai/onnxruntime/native/") && !it.path.startsWith(if (hostMac) "ai/onnxruntime/native/osx-aarch64" else "ai/onnxruntime/native/win-x64") }
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/*.EC")
    }
}
dependencies { implementation(files(ortWindowsJar)) }
