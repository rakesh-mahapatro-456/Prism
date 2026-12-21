package desktop.canvas

import com.prism.music.data.canvas.ClipFetcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Fork fix: the desktop's loops keep the video's best height even when it comes only at 50/60 frames a second. */
class SharpLoopStreamTest {
    private fun format(itag: Int, height: Int, fps: Int) = buildJsonObject {
        put("itag", itag); put("mimeType", "video/mp4; codecs=\"avc1.640028\""); put("url", "https://example.invalid/$itag")
        put("width", height * 16 / 9); put("height", height); put("fps", fps); put("qualityLabel", "${height}p")
        putJsonObject("initRange") { put("start", "0"); put("end", "740") }
        putJsonObject("indexRange") { put("start", "741"); put("end", "1500") }
    }
    private fun answer(vararg f: JsonObject) = buildJsonObject {
        putJsonObject("streamingData") { put("adaptiveFormats", buildJsonArray { f.forEach { add(it) } }) }
    }
    private fun pick(high: Boolean, vararg f: JsonObject) =
        ClipFetcher.chooseStream(answer(*f), 1080, high)?.let { "${it.itag}:${it.height}@${it.fps}" }

    @Test fun sixtyOnlyAboveFourEightyStaysSharpOnAComputer() {
        val f = arrayOf(format(299, 1080, 60), format(298, 720, 60), format(135, 480, 30))
        assertEquals("the phone's rule: down to 480", "135:480@30", pick(false, *f))
        assertEquals("299:1080@60", pick(true, *f))
    }

    @Test fun atTheSameHeightThirtyStillWins() {
        assertEquals("137:1080@30", pick(true, format(299, 1080, 60), format(137, 1080, 30), format(136, 720, 30)))
    }
}
