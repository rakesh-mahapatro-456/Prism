package desktop.canvas

import com.prism.music.data.canvas.CanvasArtwork
import com.prism.music.data.canvas.CanvasSource
import com.prism.music.data.canvas.ClipFetcher
import com.prism.music.data.canvas.ClipFiles
import com.prism.music.data.canvas.ClipFinder
import com.prism.music.data.canvas.ClipGate
import com.prism.music.data.canvas.ClipRepository
import com.prism.music.data.canvas.PlayerAnswers
import com.prism.music.data.canvas.canvasHeight
import com.prism.music.data.canvas.canvasNetworkAllowed
import com.prism.music.data.canvas.canvasWant
import com.prism.music.data.canvas.spotifyBeforeVideo
import com.prism.music.data.db.CanvasClipDao
import com.prism.music.data.db.CanvasClipEntity
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.AppSettings
import desktop.data.DesktopDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

/**
 * Canvas loops cut from music videos on the desktop (B30): the phone's own [ClipRepository] (which video, which ~8 s,
 * judged from the video's preview frames without downloading it; then only those seconds fetched, as whole fragments)
 * with its rows in the desktop's copy of the phone's database (`canvas_clips`, so a phone backup's choices come along)
 * and its files in the data folder (`canvas/clips_recent`, kept to [RECENT_BYTES]).
 *
 * The second look at the real frames is [ClipReader] (FFmpeg) in place of the phone's ClipDecode. The phone's face
 * finder (Android's own) has no counterpart here: the crop stays where the finder put it.
 *
 * A computer is never on mobile data here: the loop's network rule is the phone's on Wi-Fi (Data saver still stops it).
 */
class DesktopClips(
    http: OkHttpClient,
    streamHttp: OkHttpClient,
    inner: InnerTube,
    ytm: YouTubeMusic,
    database: DesktopDatabase,
    dir: File,
    private val settings: () -> AppSettings,
) {
    val files = ClipFiles(File(dir, "clips_recent"), File(dir, "clips_saved")) { RECENT_BYTES }

    val repo: ClipRepository = run {
        // The player answer the finder had for a video is the one the fetch right after it uses (the phone's 1.8.7).
        val answers = PlayerAnswers()
        ClipRepository(
            dao(database),
            ClipFinder.create(ytm, inner, http, answers = answers),
            ClipFetcher(streamHttp, { id -> withContext(Dispatchers.IO) { inner.visionOsPlayer(id) } }, files, answers = answers, highFrameRates = true), // Fork fix: sharp loops on a big screen
        ).also { it.files = files; it.refiner = ClipReader }
    }

    /** The listener's "Use:" for the song, if they chose (the loop or the animated cover first). */
    suspend fun choice(song: Song): CanvasSource? = runCatching { repo.choice(song.id) }.getOrNull()

    /**
     * The song's loop when it is the one that would show (the phone's NowPlaying: [canvasWant] for whether the song has
     * an animated cover and whether that is Spotify's canvas), else null. Looked up, fetched and judged here.
     */
    suspend fun loop(song: Song, hasCover: Boolean, spotifys: Boolean, hidden: Boolean): CanvasArtwork? {
        val s = settings()
        if (!s.behavior.canvas.useVideos || hidden || !ClipGate.isSong(song)) return null
        val want = canvasWant(if (spotifys) spotifyBeforeVideo(s) else s, metered = false, hasCover = hasCover, songChoice = choice(song), hidden = hidden, isSong = true)
        if (!want.video) return null
        return repo.artworkFor(song, want.height, saved = false, allowed = { canvasNetworkAllowed(settings(), metered = false) })
    }

    /** Looks the song's video up beside the cover's lookup, so a loop asked for next finds that done (the phone's findAhead). */
    suspend fun findAhead(song: Song) {
        val s = settings()
        if (!s.behavior.canvas.enabled || !s.behavior.canvas.useVideos || !ClipGate.isSong(song)) return
        runCatching { repo.findAhead(song, canvasHeight(s), allowed = { canvasNetworkAllowed(settings(), metered = false) }) }
    }

    companion object {
        /** What the recent loops may take on disk (the phone's 400 MB for animated covers and loops together). */
        const val RECENT_BYTES = 400L * 1024 * 1024

        /** The phone's CanvasClipDao on the desktop's database, by its own reads and writes (a library swap waits). */
        fun dao(database: DesktopDatabase): CanvasClipDao = object : CanvasClipDao {
            override suspend fun get(songId: String) = withContext(Dispatchers.IO) { database.read { it.canvasClips().get(songId) } }
            override suspend fun put(e: CanvasClipEntity) = withContext(Dispatchers.IO) { database.write { it.canvasClips().put(e) } }
            override suspend fun delete(songId: String) = withContext(Dispatchers.IO) { database.write { it.canvasClips().delete(songId) } }
            override suspend fun clearGuesses() = withContext(Dispatchers.IO) { database.write { it.canvasClips().clearGuesses() } }
            override suspend fun count() = withContext(Dispatchers.IO) { database.read { it.canvasClips().count() } }
        }
    }
}
