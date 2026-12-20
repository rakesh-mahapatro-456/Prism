package desktop.data

import androidx.compose.runtime.Immutable
import com.prism.music.data.PrismLibrary
import com.prism.music.data.MoodsCache
import com.prism.music.data.innertube.ChartsPage
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.ArtistPage
import com.prism.music.data.model.CollectionKind
import com.prism.music.data.model.CollectionPage
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.Song
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Immutable
data class LibraryData(
    val playlists: List<PlaylistItem> = emptyList(),
    val albums: List<AlbumItem> = emptyList(),
    val artists: List<ArtistItem> = emptyList(),
    val likedSongs: List<Song> = emptyList(),
) {
    val isEmpty: Boolean
        get() = playlists.isEmpty() && albums.isEmpty() && artists.isEmpty() && likedSongs.isEmpty()

    /**
     * The account's library with Prism's own playlists and saved albums ([own], OwnLibrary.kept) after it. One the
     * account has too shows once, as the account's: a saved one by its id, and one of Prism's own by its name and its
     * number of songs (its copy made by "Keep Prism's playlists in your YouTube account", here or on the phone). When
     * the account's line doesn't say how many, or says another number, both show: twice is better than not at all.
     */
    fun withOwn(own: LibraryData): LibraryData {
        if (own.playlists.isEmpty() && own.albums.isEmpty()) return this
        // A title and each number in the line under it ("You · 12 songs").
        val named = playlists.flatMapTo(HashSet()) { p -> NUMBER.findAll(p.subtitle).map { p.title.trim() to it.value } }
        fun copied(p: PlaylistItem) = NUMBER.findAll(p.subtitle).any { (p.title.trim() to it.value) in named }
        val ids = playlists.mapTo(HashSet()) { it.id.removePrefix("VL") }
        val albumIds = albums.mapTo(HashSet()) { it.id }
        return copy(
            playlists = playlists + own.playlists.filterNot { if (PrismLibrary.isPrismList(it.id)) copied(it) else it.id.removePrefix("VL") in ids },
            albums = albums + own.albums.filterNot { it.id in albumIds },
        )
    }

    private companion object { val NUMBER = Regex("\\d+") }
}

/**
 * Abstraction over YouTube Music browsing so desktop screens can be tested against fake data
 * without hitting the network.
 */
interface MusicSource {
    suspend fun home(forceRefresh: Boolean = false): List<Shelf>
    suspend fun explore(): List<Shelf>
    suspend fun moodsAndGenres(): List<Shelf>
    suspend fun charts(country: String? = null): ChartsPage
    suspend fun browseMood(browseId: String, params: String? = null): List<Shelf>
    suspend fun album(id: String): CollectionPage
    suspend fun artist(id: String): ArtistPage
    suspend fun playlist(id: String): CollectionPage
    suspend fun library(): LibraryData
}

/** No-op source used as a default in shell tests that don't exercise browse pages. */
object EmptyMusicSource : MusicSource {
    override suspend fun home(forceRefresh: Boolean): List<Shelf> = emptyList()
    override suspend fun explore(): List<Shelf> = emptyList()
    override suspend fun moodsAndGenres(): List<Shelf> = emptyList()
    override suspend fun charts(country: String?): ChartsPage = ChartsPage(null, emptyList(), emptyList())
    override suspend fun browseMood(browseId: String, params: String?): List<Shelf> = emptyList()
    override suspend fun album(id: String): CollectionPage = CollectionPage(
        id = id, kind = CollectionKind.ALBUM, title = "", subtitle = "", thumbnail = null, songs = emptyList(),
    )
    override suspend fun artist(id: String): ArtistPage = ArtistPage(
        id = id, name = "", thumbnail = null, description = null, subscribers = null,
        shelves = emptyList(), radioPlaylistId = null, shufflePlaylistId = null,
    )
    override suspend fun playlist(id: String): CollectionPage = CollectionPage(
        id = id, kind = CollectionKind.PLAYLIST, title = "", subtitle = "", thumbnail = null, songs = emptyList(),
    )
    override suspend fun library(): LibraryData = LibraryData()
}

/** Small coroutine-safe in-memory session cache used for the Home feed. */
internal class SessionCache<T>(private val shouldCache: (T) -> Boolean = { true }) {
    private val lock = Mutex()
    @Volatile
    private var cached: T? = null

    suspend fun getOrLoad(forceRefresh: Boolean = false, loader: suspend () -> T): T = lock.withLock {
        if (!forceRefresh) {
            cached?.let { return@withLock it }
        }
        val value = loader()
        if (shouldCache(value)) {
            cached = value
        }
        value
    }

    fun clear() {
        cached = null
    }
}

/**
 * Live [MusicSource] backed by Prism's shared [YouTubeMusic] InnerTube client.
 * Caches the Home feed in memory for the current session.
 */
class YouTubeMusicSource(
    private val ytm: YouTubeMusic,
    moodsCache: MoodsCache? = null,
) : MusicSource {
    private val homeCache = SessionCache<List<Shelf>> { it.isNotEmpty() }

    init {
        if (moodsCache != null) {
            ytm.moodsCache = moodsCache
        }
    }

    fun clearHomeCache() {
        homeCache.clear()
    }

    override suspend fun home(forceRefresh: Boolean): List<Shelf> = homeCache.getOrLoad(forceRefresh) {
        ytm.fullHome(pages = 2).filter { it.items.isNotEmpty() }
    }

    override suspend fun explore(): List<Shelf> = ytm.explore()

    override suspend fun moodsAndGenres(): List<Shelf> = ytm.moodsAndGenres()

    override suspend fun charts(country: String?): ChartsPage = ytm.charts(country)

    override suspend fun browseMood(browseId: String, params: String?): List<Shelf> =
        ytm.browseShelves(browseId, params).filter { it.items.isNotEmpty() }

    override suspend fun album(id: String): CollectionPage = ytm.album(id)

    override suspend fun artist(id: String): ArtistPage = ytm.artist(id)

    /**
     * Fork fix: YouTube Music sends a playlist 100 songs at a time; the page only had the first 100 (a 366-song playlist
     * showed 100). The rest follow here, with their slots (setVideoIds) so a song past 100 can still be removed.
     * A token seen before, or a page with nothing new, ends it; a page that fails keeps what came so far.
     */
    private suspend fun withEveryPage(first: CollectionPage, limit: Int = 5_000): CollectionPage {
        var token = first.continuation ?: return first
        val songs = first.songs.toMutableList()
        val slots = first.setVideoIds.toMutableMap()
        val editable = first.setVideoIds.isNotEmpty()
        val ids = songs.mapTo(HashSet()) { it.id }
        val seen = HashSet<String>()
        while (songs.size < limit && seen.add(token)) {
            val chunk = runCatching { ytm.playlistPage(token) }.getOrNull() ?: break
            val fresh = chunk.songs.filter { ids.add(it.id) }
            if (fresh.isEmpty()) break
            songs += fresh
            if (editable) slots += chunk.setVideoIds
            token = chunk.next ?: break
        }
        return first.copy(songs = songs, setVideoIds = slots, continuation = null)
    }

    override suspend fun playlist(id: String): CollectionPage {
        val cleanId = id.removePrefix("VL")
        val direct = runCatching { ytm.playlist(cleanId) }
        val page = direct.getOrNull()
        if (page != null && (page.songs.isNotEmpty() || !cleanId.startsWith("RD"))) {
            return withEveryPage(page)
        }
        if (cleanId.startsWith("RD")) {
            val next = runCatching { ytm.next(videoId = null, playlistId = cleanId) }.getOrNull()
            if (next != null && next.songs.isNotEmpty()) {
                return CollectionPage(
                    id = cleanId,
                    kind = CollectionKind.PLAYLIST,
                    title = page?.title?.takeIf { it.isNotBlank() && it != "Playlist" } ?: "Mix",
                    subtitle = page?.subtitle.orEmpty(),
                    thumbnail = page?.thumbnail ?: next.songs.firstOrNull()?.thumbnail,
                    songs = next.songs,
                    playlistId = cleanId,
                )
            }
        }
        return direct.getOrThrow()
    }

    override suspend fun library(): LibraryData = coroutineScope {
        val playlistsJob = async {
            runCatching { ytm.libraryPlaylists().filterIsInstance<PlaylistItem>() }
        }
        val albumsJob = async {
            runCatching { ytm.libraryAlbums().filterIsInstance<AlbumItem>() }
        }
        val artistsJob = async {
            runCatching { ytm.libraryArtists().filterIsInstance<ArtistItem>() }
        }
        val likedJob = async {
            runCatching { ytm.likedSongs(limit = 500).songs }
        }

        val playlistsRes = playlistsJob.await()
        val albumsRes = albumsJob.await()
        val artistsRes = artistsJob.await()
        val likedRes = likedJob.await()

        val allFailed = listOf(playlistsRes, albumsRes, artistsRes, likedRes).all { it.isFailure }
        if (allFailed) {
            throw playlistsRes.exceptionOrNull()
                ?: albumsRes.exceptionOrNull()
                ?: artistsRes.exceptionOrNull()
                ?: likedRes.exceptionOrNull()
                ?: IllegalStateException("Could not load library")
        }

        LibraryData(
            playlists = playlistsRes.getOrDefault(emptyList()),
            albums = albumsRes.getOrDefault(emptyList()),
            artists = artistsRes.getOrDefault(emptyList()),
            likedSongs = likedRes.getOrDefault(emptyList()),
        )
    }
}
