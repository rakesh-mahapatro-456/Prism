package desktop.services

import com.prism.music.data.lastfm.LastFm
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.AppSettings
import desktop.player.PlayerController
import desktop.signin.Protector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import java.io.File

/**
 * Prism's everyday extras that run beside the player (milestone 4: F5, B4, B5): Windows notifications ([notifier]),
 * the background jobs ([jobs]), Last.fm ([lastFm]; null in a build without Prism's Last.fm key, as on the phone) and
 * the Discord status ([discord]). Made once in Main; Settings (Accounts & sharing) reads them.
 */
class DesktopServices(
    val notifier: DesktopNotifier,
    val jobs: BackgroundJobs,
    val lastFm: DesktopLastFm?,
    val discord: DiscordStatus,
) : AutoCloseable {
    /** Follows [player] and the settings ([settings], live in [flow]): Last.fm's plays, the Discord status; starts the jobs. */
    fun start(player: PlayerController, settings: () -> AppSettings, flow: Flow<AppSettings>, scope: CoroutineScope) {
        lastFm?.watch(player) { com.prism.music.data.HistoryPause.paused(settings().behavior) }
        discord.watch(player, flow.map { it.discordPresence })
        jobs.start(scope)
    }

    /** A song was liked or unliked in Prism: loved or unloved on Last.fm too, when that's on (the phone's rule). */
    fun liked(song: Song, liked: Boolean) { lastFm?.client?.liked(song, liked) }

    override fun close() {
        jobs.stop()
        discord.close()
    }

    companion object {
        /**
         * The services for this run: their files in [dataDir] (Last.fm's sealed in `accounts\lastfm.bin`, the jobs'
         * times in `jobs.properties`), on [http], in [scope]. [keys]: Prism's Last.fm key and secret (blank: no Last.fm).
         */
        fun create(
            dataDir: File,
            http: OkHttpClient,
            scope: CoroutineScope,
            settings: () -> AppSettings,
            keys: Pair<String, String> = desktop.app.BuildInfo.LASTFM_KEY to desktop.app.BuildInfo.LASTFM_SECRET,
            protector: (String) -> Protector = { desktop.signin.platformProtector(it) },
            pipes: IpcPipeOpener = WindowsDiscordPipes,
            openBrowser: (String) -> Boolean = ::browse,
        ): DesktopServices {
            val (key, secret) = keys
            val lastFm = if (key.isBlank() || secret.isBlank()) null else {
                val context = SealedPrefsContext(File(dataDir, "accounts"), protector)
                DesktopLastFm(LastFm(context, http, scope, key, secret), http, scope, key, secret, openBrowser)
            }
            return DesktopServices(
                notifier = DesktopNotifier(settings),
                jobs = BackgroundJobs(File(dataDir, "jobs.properties")).apply {
                    // Scrobbles that waited (offline, Last.fm busy) go out again every hour, beside the phone's sends
                    // after each new scrobble and after connecting.
                    lastFm?.let { lf -> every("lastfm_flush", 60 * 60_000L) { lf.client.flush() } }
                },
                lastFm = lastFm,
                discord = DiscordStatus(DiscordIpc(pipes, DiscordStatus.APP_ID), scope),
            )
        }

        /** Opens [url] in the listener's browser. */
        fun browse(url: String): Boolean = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }.isSuccess
    }
}

/**
 * [inner] with each like and unlike also told to [onLiked] (Last.fm's "Love when I like a song"), the way the phone's
 * like action tells Last.fm. Everything else is [inner]'s.
 */
class LikeObservingActions(
    private val inner: desktop.data.LibraryActions,
    private val onLiked: (Song, Boolean) -> Unit,
) : desktop.data.LibraryActions by inner {
    override suspend fun setLiked(song: Song, liked: Boolean): desktop.data.LibraryActionResult =
        // Liked here even when YouTube didn't take it yet (it's sent again later): Last.fm hears of it as the phone's does.
        inner.setLiked(song, liked).also { onLiked(song, liked) }

    override suspend fun toggleLike(song: Song): desktop.data.LibraryActionResult = setLiked(song, song.id !in inner.likedIds.value)
}
