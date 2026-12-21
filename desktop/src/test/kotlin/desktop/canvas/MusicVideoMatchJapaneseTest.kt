package desktop.canvas

import com.prism.music.data.canvas.ClipRepository
import com.prism.music.data.canvas.NoClip
import com.prism.music.data.canvas.clipRow
import com.prism.music.data.innertube.MusicVideoMatch
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fork fix: Japanese songs' music videos, from what YouTube's video search really gave (2026-12-20). The songs come
 * with their Latin reading after a dash, and the videos name them in 【】.
 */
class MusicVideoMatchJapaneseTest {
    private fun song(title: String, artist: String, id: String, seconds: Int) = Song("song", title, listOf(ArtistRef(artist, id)), durationSec = seconds)
    private fun video(title: String, channel: String, channelId: String?, seconds: Int, id: String) =
        Song(id, title, listOf(ArtistRef(channel, channelId)), durationSec = seconds, isVideo = true)

    @Test fun aSongWithItsReadingFindsTheVideoTitledInJapanese() {
        val s = song("ハジメノウタ - Hajimeno Uta", "DracoVirgo", "UC850emGqCTij9vXxLcFLUtQ", 283)
        val found = listOf(
            video("Hajime no Uta  ハジメノウタ - Ending Arifureta by DracoVirgo_ Lyrics kan/rom/eng", "triplet slim", "UCDTzJ711raa-i89Oyq3loag", 280, "fan"),
            video("ハジメノウタ", "DracoVirgo", "UC850emGqCTij9vXxLcFLUtQ", 283, "1JzsXxp63_Y"),
        )
        assertEquals("1JzsXxp63_Y", MusicVideoMatch.pick(s, found))
    }

    @Test fun aTitleInCornerBracketsCounts() {
        val s = song("ゲシュタルト後悔 - Gestalt Regret", "CARAMEL CANDiD", "UC1dLBWBxnwqyNRAH4cODNSw", 190)
        val found = listOf(
            video("CARAMEL CANDiD || Gestalt Kokai 【ゲシュタルト後悔】|| Rom/Sub es", "Haru Hare19", "UCC5l_QfcDFq7KkkH-TBqdVA", 195, "fan"),
            video("【ゲシュタルト後悔】MV CARAMEL CANDiD", "CARAMEL CANDiD", "UCWQGEnrmAqKVSw_IStuYhkg", 195, "1gXzZhcc3cg"),
            video("【@kiemasuyoni】MV CARAMEL CANDiD", "CARAMEL CANDiD", "UC1dLBWBxnwqyNRAH4cODNSw", 217, "other"),
        )
        assertEquals("1gXzZhcc3cg", MusicVideoMatch.pick(s, found))
    }

    @Test fun othersUploadsStillDontCount() {
        val s = song("ファタール - Fatal", "GEMN", "UC_JKYrXIr6lgJNLnB_Q2fBA", 220)
        val found = listOf(
            video("【AMV】【推しの子】-ファタール/FATAL （GEMN）", "长草中", "UC2qFM5tIXjDPwAFCFjyG4Jw", 218, "amv"),
            video("【MAD】推しの子×ファタール-GEMN-", "灰狼ガウ", "UCI8sdoiyeXePcT9xGd9JAsQ", 221, "mad"),
        )
        assertNull(MusicVideoMatch.pick(s, found))
    }

    @Test fun aLatinTitleWithADashStaysWhole() {
        val s = song("Bohemian Rhapsody - Remastered 2011", "Queen", "UCiMhD4jzUqG-IgPzUmmytRQ", 355)
        assertFalse(MusicVideoMatch.sameTitle(s, video("Remastered 2011", "Queen", null, 355, "x")))
        assertTrue(MusicVideoMatch.sameTitle(song("夜に駆ける", "YOASOBI", "UCI6B8NkZKqlFWoiC_xE-hzA", 262), video("YOASOBI「夜に駆ける」 Official Music Video", "Ayase / YOASOBI", null, 262, "x8VYWazR5mE")))
    }

    @Test fun aNoVideoFromBeforeThisMatchingIsAskedAgainOnce() {
        val before = ClipRepository.TITLES_CHANGED_AT - 1_000
        val after = ClipRepository.TITLES_CHANGED_AT + 1_000
        assertTrue(ClipRepository.needsFinding(clipRow("s", null, NoClip.NO_VIDEO, null, before), after))
        assertFalse(ClipRepository.needsFinding(clipRow("s", null, NoClip.NO_VIDEO, null, after), after + 60_000))
    }
}
