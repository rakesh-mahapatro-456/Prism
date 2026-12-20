package desktop.offline

import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.AppSettings
import desktop.player.TestMedia
import desktop.ui.debug.FakePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B25: your music folders: tags read with Jaudiotagger (made-up ones), files it can't read by their sound, the list kept
 * between starts, the folder watch (temp folders), your files standing in for streams by the phone's rules, and
 * openFiles. Sound made by FFmpeg at test time; nothing plays; no network.
 */
class LocalFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opened = ArrayList<AutoCloseable>()

    @After fun tearDown() {
        opened.forEach { runCatching { it.close() } }
        scope.cancel()
    }

    private fun tone(name: String, vararg codec: String, title: String = "Made-up Tune", artist: String = "Nobody Real", seconds: Int = 4) =
        TestMedia.file(
            name, "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=$seconds", "-ac", "2",
            "-metadata", "title=$title", "-metadata", "artist=$artist", "-metadata", "album=Imaginary Album", "-metadata", "track=3",
            *codec,
        )

    private fun mp3() = tone("local_tune.mp3", "-c:a", "libmp3lame", "-b:a", "192k")
    private fun flac() = tone("local_tune.flac", "-c:a", "flac", "-sample_fmt", "s16")
    private fun opus() = tone("local_tune.opus", "-c:a", "libopus", "-b:a", "128k", title = "Other Made-up Tune")

    private fun library(data: File = tmp.newFolder()) = LocalLibrary(data, scope).also { opened += it }

    private fun waitFor(ms: Long = 15_000, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return true; Thread.sleep(50) }
        return ok()
    }

    @Test fun aFolderIsReadForItsTagsAndKeptBetweenStarts() {
        val music = tmp.newFolder("music")
        mp3().copyTo(File(music, "a.mp3"))
        flac().copyTo(File(music, "sub/b.flac"))
        opus().copyTo(File(music, "c.opus"))
        File(music, "notes.txt").writeText("not a song")
        val data = tmp.newFolder("data")
        val lib = library(data)
        lib.addFolder(music)
        assertTrue(waitFor { lib.tracks.value.size == 3 && !lib.scanning.value })
        val mp3 = lib.tracks.value.first { it.path.endsWith("a.mp3") }
        assertEquals("Made-up Tune", mp3.title)
        assertEquals("Nobody Real", mp3.artist)
        assertEquals("Imaginary Album", mp3.album)
        assertEquals(3, mp3.track)
        assertTrue("about 4 s: ${mp3.durationMs}", mp3.durationMs in 3_800..4_300)
        val flac = lib.tracks.value.first { it.path.endsWith("b.flac") }
        assertTrue(flac.lossless)
        assertEquals(44_100, flac.sampleRate)
        // Opus, which the tag library doesn't read, still comes in with its length from Prism's decoder.
        val opus = lib.tracks.value.first { it.path.endsWith("c.opus") }
        assertTrue("about 4 s: ${opus.durationMs}", opus.durationMs in 3_800..4_300)
        // Ids are local: ones, the same across starts, and the songs play from their files.
        assertTrue(mp3.song.isLocal)
        assertEquals(File(music, "a.mp3"), lib.fileOf(mp3.id))
        lib.close()
        // The kept list is read when the library starts, on a thread of its own (the app makes it on the UI thread).
        val again = LocalLibrary(data, scope).also { opened += it }
        assertNull("nothing read when it's made", again.indexReadOn)
        again.start()
        assertTrue(waitFor { again.tracks.value.map { it.id }.toSet() == lib.tracks.value.map { it.id }.toSet() })
        assertTrue(again.indexReadOn != Thread.currentThread().name)
        assertEquals(listOf(music.path), again.folders.value)
    }

    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Test fun aFolderThatLoopsBackIsReadOnce() {
        org.junit.Assume.assumeTrue("junctions are Windows'", windows)
        val music = tmp.newFolder("looped")
        val sub = File(music, "a").apply { mkdirs() }
        mp3().copyTo(File(sub, "tune.mp3"))
        // A junction inside the folder back to the folder itself (no admin needed for a junction).
        val loop = File(sub, "loop")
        val made = ProcessBuilder("cmd", "/c", "mklink", "/J", loop.path, music.path).redirectErrorStream(true).start().waitFor()
        org.junit.Assume.assumeTrue("a junction could be made", made == 0 && loop.isDirectory)
        try {
            // The walk ends, and finds the one song once.
            val found = java.util.concurrent.CopyOnWriteArrayList<String>()
            val walk = Thread { LocalLibrary.walkFolder(music.toPath()) { found += it.toString(); if (found.size > 1000) throw IllegalStateException("endless") } }
            walk.isDaemon = true; walk.start(); walk.join(10_000)
            assertTrue("the walk ended", !walk.isAlive)
            assertEquals(listOf(File(sub, "tune.mp3").path), found.toList())
            val lib = library()
            lib.addFolder(music)
            assertTrue(waitFor { lib.tracks.value.isNotEmpty() && !lib.scanning.value })
            assertEquals(1, lib.tracks.value.size)
        } finally {
            // rmdir takes the junction away, never what it points to.
            ProcessBuilder("cmd", "/c", "rmdir", loop.path).start().waitFor()
        }
    }

    @Test fun aBurstOfChangesIsReadOnceItGoesQuiet() {
        // Mac port: Java's folder watch on a Mac polls (no instant events), so a burst can come in two reads there.
        org.junit.Assume.assumeFalse("instant folder events are Windows-only", System.getProperty("os.name").orEmpty().startsWith("Mac"))
        val music = tmp.newFolder("burst")
        mp3().copyTo(File(music, "first.mp3"))
        val lib = library()
        lib.addFolder(music)
        assertTrue(waitFor { lib.tracks.value.size == 1 && !lib.scanning.value })
        Thread.sleep(LocalLibrary.WATCH_SETTLE_MS + 500)
        val before = lib.scans.get()
        // Eight new files over 3.2 s, each well within the settling time of the last.
        for (i in 1..8) { mp3().copyTo(File(music, "copy$i.mp3")); Thread.sleep(400) }
        assertTrue(waitFor { lib.tracks.value.size == 9 })
        Thread.sleep(LocalLibrary.WATCH_SETTLE_MS + 1_000)
        assertEquals("one read, once it went quiet", 1, lib.scans.get() - before)
    }

    @Test fun eventsLostByTheWatchReadTheFoldersAgain() {
        val music = tmp.newFolder("overflow")
        mp3().copyTo(File(music, "first.mp3"))
        val lib = LocalLibrary(tmp.newFolder(), scope, watch = false).also { opened += it }
        lib.addFolder(music)
        assertTrue(waitFor { lib.tracks.value.size == 1 && !lib.scanning.value })
        flac().copyTo(File(music, "second.flac"))
        // Windows says OVERFLOW when it lost events: it has no file name, and anything may have changed.
        lib.noted(object : java.nio.file.WatchEvent<Any?> {
            override fun kind(): java.nio.file.WatchEvent.Kind<Any?> = java.nio.file.StandardWatchEventKinds.OVERFLOW
            override fun count() = 1
            override fun context(): Any? = null
        })
        assertTrue("read again", waitFor { lib.tracks.value.size == 2 })
    }

    @Test fun theWatchSeesASongAddedAndOneTakenAway() {
        val music = tmp.newFolder("watched")
        mp3().copyTo(File(music, "first.mp3"))
        val lib = library()
        lib.addFolder(music)
        assertTrue(waitFor { lib.tracks.value.size == 1 })
        flac().copyTo(File(music, "second.flac"))
        assertTrue("a new file shows by itself", waitFor { lib.tracks.value.size == 2 })
        File(music, "first.mp3").delete()
        assertTrue("a deleted file goes by itself", waitFor { lib.tracks.value.map { File(it.path).name } == listOf("second.flac") })
        // A folder taken out takes its songs with it (its files stay).
        lib.removeFolder(music.path)
        assertTrue(waitFor { lib.tracks.value.isEmpty() })
        assertTrue(File(music, "second.flac").isFile)
    }

    @Test fun yourOwnFileStandsInForTheStreamOnlyWhenItsSwitchIsOnAndItsTheSameSong() {
        val music = tmp.newFolder("own")
        mp3().copyTo(File(music, "tune.mp3"))
        val lib = library()
        lib.addFolder(music)
        assertTrue(waitFor { lib.tracks.value.size == 1 })
        var settings = AppSettings()
        val matcher = OwnFileMatcher({ lib.tracks.value }, { settings })
        val streamed = Song("ytMadeUp01", "Made-up Tune", listOf(ArtistRef("Nobody Real", "UCx")), durationSec = 4)
        assertNull("off by default", matcher.fileFor(streamed))
        settings = settings.copy(sound = settings.sound.copy(ownLossyFiles = true))
        assertNotNull(matcher.fileFor(streamed))
        // Another artist, or a length far off, is not the same song.
        assertNull(matcher.fileFor(streamed.copy(artists = listOf(ArtistRef("Someone Else", null)))))
        assertNull(matcher.fileFor(streamed.copy(durationSec = 60)))
        // A lossless file needs its own switch.
        val flacDir = tmp.newFolder("lossless")
        flac().copyTo(File(flacDir, "tune.flac"))
        lib.addFolder(flacDir)
        assertTrue(waitFor { lib.tracks.value.size == 2 })
        assertTrue(matcher.fileFor(streamed)!!.path.endsWith(".mp3"))
        settings = settings.copy(losslessLocal = true)
        assertTrue("lossless comes first", matcher.fileFor(streamed)!!.path.endsWith(".flac"))
    }

    @Test fun filesOpenedFromOutsidePlayFromTheFirst() {
        val drop = tmp.newFolder("drop")
        mp3().copyTo(File(drop, "1.mp3"))
        flac().copyTo(File(drop, "2.flac"))
        File(drop, "readme.txt").writeText("not a song")
        val data = tmp.newFolder("data2")
        val downloads = DesktopDownloads(data, FileFetcher(OkHttpClient(), { _, _ -> error("no network in this test") }), scope).also { opened += it }
        val lib = LocalLibrary(data, scope).also { opened += it }
        val offline = Offline(downloads, DesktopNetwork(scope), OfflineCovers(File(data, "covers"), OkHttpClient()), scope = scope, dataDir = data, local = lib)
        val player = FakePlayer()
        offline.watch(player, scope)
        offline.openFiles(listOf(drop.toPath()))
        assertTrue(waitFor { player.state.value.queue.size == 2 })
        val queue = player.state.value.queue
        assertTrue(queue.all { it.isLocal })
        assertEquals(0, player.state.value.index)
        // Each plays from its own file, though no folder holds it.
        assertEquals(File(drop, "1.mp3"), offline.playFile(queue[0])!!.file)
    }

    @Test fun theAppsOpenFilesPlaysThemOrSaysItCant() {
        val data = tmp.newFolder("data3")
        val downloads = DesktopDownloads(data, FileFetcher(OkHttpClient(), { _, _ -> error("no network in this test") }), scope).also { opened += it }
        val lib = LocalLibrary(data, scope).also { opened += it }
        val offline = Offline(downloads, DesktopNetwork(scope), OfflineCovers(File(data, "covers"), OkHttpClient()), scope = scope, dataDir = data, local = lib)
        val player = FakePlayer()
        offline.watch(player, scope)
        val notices = java.util.concurrent.CopyOnWriteArrayList<String>()
        desktop.app.openFilesTarget = offline
        desktop.app.openFilesNoticeSink = { notices += it }
        try {
            val notSong = File(tmp.root, "notes.txt").apply { writeText("not a song") }
            desktop.app.openFiles(listOf(notSong.toPath()))
            assertTrue(waitFor { notices.size == 1 })
            assertTrue(player.state.value.queue.isEmpty())
            val song = mp3().copyTo(File(tmp.root, "given.mp3"))
            desktop.app.openFiles(listOf(song.toPath()))
            assertTrue(waitFor { player.state.value.queue.size == 1 })
        } finally {
            desktop.app.openFilesTarget = null
            desktop.app.openFilesNoticeSink = null
        }
    }
}
