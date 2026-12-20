package desktop.offline

import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.Lyrics
import com.prism.music.data.prefs.LyricsSource
import desktop.player.Decoders
import desktop.player.FileSource
import desktop.player.TestMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B27: lyrics read out of your files and written into them, with the phone's shared tag code. Made-up lines only;
 * sound made by FFmpeg at test time; nothing plays.
 */
class FileLyricsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val madeUp = Lyrics(
        LyricsSource.LRCLIB, synced = true,
        lines = listOf(
            LyricLine(1_000, "Paper boats along the copper river"),
            LyricLine(2_500, "Counting lanterns no one ever lit"),
            LyricLine(4_000, "", isGap = true),
        ),
    )

    /**
     * Quiet noise, long enough to be over 1 MB: the shared LyricsTags.audioIntact compares a file's last megabyte, so a
     * smaller file is never written (as on the phone; real songs are bigger).
     */
    private fun tone(name: String, seconds: Int, vararg codec: String) = TestMedia.file(
        name, "-f", "lavfi", "-i", "anoisesrc=color=pink:amplitude=0.05:sample_rate=44100:duration=$seconds", "-ac", "2",
        "-metadata", "title=Made-up Tune", *codec,
    ).copyTo(File(tmp.root, name)).also { if (it.extension != "opus") assertTrue("${it.name} is over 1 MB", it.length() > 1L shl 20) }

    private fun frames(f: File): Long = FileSource(f).use { src ->
        val d = Decoders.open(src, null)
        var n = 0L
        while (true) { val c = d.read() ?: break; n += c.frames }
        n
    }

    private fun roundTrip(f: File) {
        assertNull("nothing stored yet", FileLyrics.read(f))
        val before = frames(f)
        assertTrue(FileLyrics.write(f, madeUp))
        val text = FileLyrics.read(f)!!
        assertTrue(text, text.contains("[00:01.00]Paper boats along the copper river"))
        assertTrue(text, text.contains("[00:02.50]Counting lanterns no one ever lit"))
        assertEquals("the audio is untouched", before, frames(f))
        assertFalse("no temporary file left", tmp.root.listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test fun lyricsGoIntoAndComeOutOfAFlac() = roundTrip(tone("lyr.flac", 12, "-c:a", "flac"))

    @Test fun lyricsGoIntoAndComeOutOfAnMp3() = roundTrip(tone("lyr.mp3", 60, "-c:a", "libmp3lame", "-b:a", "192k"))

    @Test fun lyricsGoIntoAndComeOutOfAnM4a() = roundTrip(tone("lyr.m4a", 70, "-c:a", "aac", "-b:a", "160k"))

    @Test fun plainLyricsAreWrittenAsPlainText() {
        val f = tone("plain.flac", 12, "-c:a", "flac")
        assertTrue(FileLyrics.write(f, madeUp.copy(synced = false)))
        assertEquals("Paper boats along the copper river\nCounting lanterns no one ever lit", FileLyrics.read(f))
    }

    @Test fun aKindItCantWriteIsLeftAlone() {
        val f = tone("lyr.opus", 5, "-c:a", "libopus", "-b:a", "96k")
        val bytes = f.readBytes()
        assertFalse(FileLyrics.canWrite(f))
        assertFalse(FileLyrics.write(f, madeUp))
        assertTrue(bytes.contentEquals(f.readBytes()))
    }

    @Test fun lyricsAlreadyInAFileAreRead() {
        val f = TestMedia.file(
            "with_lyrics.flac", "-f", "lavfi", "-i", "sine=frequency=220:sample_rate=44100:duration=2",
            "-metadata", "LYRICS=Moths that hum in borrowed light", "-c:a", "flac",
        )
        assertEquals("Moths that hum in borrowed light", FileLyrics.read(f))
    }

    // ------------------------------------------------------------------ Review finding 2

    private fun small(name: String, vararg codec: String) = TestMedia.file(
        name, "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=44100:duration=3", "-ac", "2", "-metadata", "title=Made-up Tune", *codec,
    ).copyTo(File(tmp.root, name))

    @Test fun aSmallFileTakesLyricsToo() {
        // Under 1 MB: the shared tail check refused these; the desktop's own audio check doesn't need it.
        val f = small("small.flac", "-c:a", "flac")
        assertTrue(f.length() < 1L shl 20)
        roundTrip(f)
    }

    @Test fun aFileChangedMeanwhileKeepsTheChange() {
        val f = small("changed.mp3", "-c:a", "libmp3lame", "-b:a", "128k")
        var theirs: ByteArray? = null
        val ok = FileLyrics.writeText(f, "[00:01.00]Paper boats along the copper river", beforeReplace = {
            // A tag editor saves the file just before Prism would replace it.
            f.appendBytes(ByteArray(3) { 9 })
            f.setLastModified(f.lastModified() + 2_000)
            theirs = f.readBytes()
        })
        assertFalse(ok)
        assertTrue(theirs!!.contentEquals(f.readBytes()))
        assertFalse(tmp.root.listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test fun aFileThatIsPlayingIsLeftAsItIs() {
        // Mac port: Windows locks a playing file and Prism leaves it; a Mac doesn't, and the write (a side file moved
        // into place) is safe while it plays, so this Windows rule isn't checked there.
        org.junit.Assume.assumeFalse("Windows-only file locking", System.getProperty("os.name").orEmpty().startsWith("Mac"))
        val f = small("playing.flac", "-c:a", "flac")
        val before = f.readBytes()
        FileSource(f).use {
            assertFalse(FileLyrics.write(f, madeUp))
        }
        assertTrue(before.contentEquals(f.readBytes()))
        assertFalse(tmp.root.listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test fun aChangedAudioByteIsCaught() {
        val f = small("check.flac", "-c:a", "flac")
        val a = FileLyrics.audioOf(f, com.prism.music.data.local.LyricsTags.Kind.FLAC)!!
        val bytes = f.readBytes()
        bytes[bytes.size - 100] = (bytes[bytes.size - 100] + 1).toByte()
        val g = File(tmp.root, "check2.flac").apply { writeBytes(bytes) }
        val b = FileLyrics.audioOf(g, com.prism.music.data.local.LyricsTags.Kind.FLAC)
        assertTrue(b == null || b != a)
    }
}
