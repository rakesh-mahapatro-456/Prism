package desktop.test

import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.PlaylistItem
import desktop.data.YouTubeMusicSource
import desktop.net.StreamHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

/** Live signed-out checks for Home, Explore, Album, Artist, and Playlist through [YouTubeMusicSource]. */
@Category(LiveNetwork::class)
class MusicSourceLiveTest {
    private val net = StreamHttp()
    private val settings = TestSettings.fresh()
    private val inner = InnerTube(net.http, { settings.current })
    private val ytm = YouTubeMusic(inner)
    private val source = YouTubeMusicSource(ytm)

    @Test
    fun homeLoadsShelvesAndCachesInSession() = runBlocking {
        val first = source.home()
        assertTrue("Expected non-empty Home shelves", first.isNotEmpty())
        assertTrue("Expected at least one item in Home", first.any { it.items.isNotEmpty() })
        val second = source.home()
        assertEquals("Expected session-cached Home shelves", first, second)
    }

    @Test
    fun exploreMoodsAndChartsReturnShelves() = runBlocking {
        val explore = source.explore()
        val moods = source.moodsAndGenres()
        val charts = source.charts()
        assertTrue("Expected Explore or Moods or Charts data", explore.isNotEmpty() || moods.isNotEmpty() || charts.shelves.isNotEmpty())
        assertTrue("Expected Moods & genres shelves", moods.isNotEmpty())
    }

    @Test
    fun albumLoadsTracks() = runBlocking {
        val albumItem = ytm.search("Random Access Memories", SearchFilter.ALBUMS)
            .items.filterIsInstance<AlbumItem>().first()
        val page = source.album(albumItem.id)
        assertTrue("Expected album title", page.title.isNotBlank())
        assertTrue("Expected album tracks", page.songs.isNotEmpty())
    }

    @Test
    fun artistLoadsHeaderAndShelves() = runBlocking {
        val artistItem = ytm.search("Daft Punk", SearchFilter.ARTISTS)
            .items.filterIsInstance<ArtistItem>().first()
        val page = source.artist(artistItem.id)
        assertTrue("Expected artist name", page.name.isNotBlank())
        assertTrue("Expected artist shelves", page.shelves.isNotEmpty())
    }

    @Test
    fun playlistLoadsTracks() = runBlocking {
        val playlistItem = (ytm.search("Today's Biggest Hits", SearchFilter.FEATURED_PLAYLISTS).items +
            ytm.search("chill beats", SearchFilter.PLAYLISTS).items)
            .filterIsInstance<PlaylistItem>().first()
        val page = source.playlist(playlistItem.id)
        assertTrue("Expected playlist title", page.title.isNotBlank())
        assertTrue("Expected playlist tracks", page.songs.isNotEmpty())
    }

    /** Fork fix: a playlist longer than YouTube Music's first page (100 songs) comes whole, not cut at 100. */
    @Test
    fun aLongPlaylistComesWhole() = runBlocking {
        val lists = ytm.search("top 500 songs of all time", SearchFilter.PLAYLISTS).items.filterIsInstance<PlaylistItem>()
        val long = lists.take(6).firstOrNull { runCatching { ytm.playlist(it.id).continuation }.getOrNull() != null }
        org.junit.Assume.assumeTrue("no playlist past one page found", long != null)
        val firstPage = ytm.playlist(long!!.id).songs.size
        val page = source.playlist(long.id)
        assertTrue("expected more than the first page ($firstPage), got ${page.songs.size}", page.songs.size > firstPage)
        assertEquals(null, page.continuation)
    }
}

