package desktop.ui.lyrics

import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.LyricWord
import com.prism.music.data.lyrics.roman.Japanese
import desktop.lyrics.JapaneseReadings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mac port: a Japanese song's kanji read with Kuromoji once its dictionary is here (the tests read Kuromoji's own jar). */
class DesktopRomanizerJapaneseTest {
    @After fun tearDown() { JapaneseReadings.forTests = null }

    private val kanjiOnly = LyricLine(0, "君の名は")

    @Test fun withoutTheDictionaryKanjiStayAsWritten() {
        assertFalse(JapaneseReadings.ready)
        val line = DesktopRomanizer.romanizeLine(kanjiOnly, japaneseSong = true)
        assertTrue("kana still spelled, kanji kept: ${line?.text}", line?.text.orEmpty().contains("君"))
    }

    @Test fun withTheDictionaryAJapaneseSongsKanjiAreRead() {
        JapaneseReadings.forTests = Japanese.bundled()
        assertEquals("kimi no na wa", DesktopRomanizer.romanizeLine(kanjiOnly, japaneseSong = true)?.text)
        // A line of only kanji in a song with kana elsewhere counts as Japanese.
        val lines = listOf(LyricLine(0, "ありがとう"), LyricLine(1000, "世界"))
        assertTrue(DesktopRomanizer.isJapanese(lines))
        assertEquals("sekai", DesktopRomanizer.romanizeLines(lines)[1]?.text)
        // A song without kana is not taken for Japanese: its kanji (Chinese, likely) are left alone.
        assertNull(DesktopRomanizer.romanizeLine(LyricLine(0, "世界"), japaneseSong = false))
    }

    @Test fun wordTimingsStayLinedUp() {
        JapaneseReadings.forTests = Japanese.bundled()
        val words = listOf(LyricWord(0, 400, "君"), LyricWord(400, 600, "の"), LyricWord(600, 900, "名"), LyricWord(900, 1200, "は"))
        val line = DesktopRomanizer.romanizeLine(LyricLine(0, "君の名は", words = words), japaneseSong = true)!!
        assertEquals("kimi no na wa", line.text)
        assertEquals(listOf(0L, 400L, 600L, 900L), line.words.map { it.startMs })
        assertEquals("kimi no na wa", line.words.joinToString("") { it.text }.trim())
    }
}
