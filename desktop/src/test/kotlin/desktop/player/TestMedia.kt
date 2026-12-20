package desktop.player

import org.junit.Assert.fail
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Test sound made with FFmpeg (on PATH) into build/test-media the first time a test asks for it: tones and chirps, a
 * few seconds each, no music. Checked by their decoded samples, never by ear.
 */
object TestMedia {
    private val dir = File("build/test-media").apply { mkdirs() }

    /** A chirp whose frequency is 200 + 5 t Hz: its frequency says which moment of it is playing ([ChirpProbe]). */
    const val CHIRP = "0.5*sin(2*PI*(200*t+2.5*t*t))"
    const val CHIRP_SECONDS = 20

    private val made = HashMap<String, File>()

    @Synchronized
    fun file(name: String, vararg ffmpegArgs: String): File = made.getOrPut(name) {
        val f = File(dir, name)
        if (!f.isFile || f.length() == 0L) {
            val cmd = listOf("ffmpeg", "-y", "-hide_banner", "-loglevel", "error") + ffmpegArgs + f.path
            val p = try { ProcessBuilder(cmd).redirectErrorStream(true).start() } catch (e: Exception) {
                fail("FFmpeg is needed on PATH to make the test sound: $e"); throw e
            }
            val out = p.inputStream.bufferedReader().readText()
            // Mac port: Homebrew's FFmpeg has no libvorbis encoder; Prism plays Ogg with JOrbis, so only the test file
            // can't be made there: skipped, not failed.
            org.junit.Assume.assumeFalse("this FFmpeg can't make $name: $out", "Unknown encoder" in out)
            if (p.waitFor() != 0 || !f.isFile) fail("FFmpeg couldn't make $name: $out")
        }
        f
    }

    private fun src(expr: String, rate: Int, seconds: Double) =
        arrayOf("-f", "lavfi", "-i", "aevalsrc='$expr|$expr':s=$rate:d=$seconds")

    fun chirpWebm() = file("chirp.webm", *src(CHIRP, 48000, CHIRP_SECONDS.toDouble()), "-c:a", "libopus", "-b:a", "160k")
    fun chirpPlain() = file("chirp_plain.m4a", *src(CHIRP, 44100, CHIRP_SECONDS.toDouble()), "-c:a", "aac", "-b:a", "128k")
    fun chirpFaststart() = file("chirp_faststart.m4a", *src(CHIRP, 44100, CHIRP_SECONDS.toDouble()), "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart")
    fun chirpFrag() = file("chirp_frag.m4a", *src(CHIRP, 44100, CHIRP_SECONDS.toDouble()), "-c:a", "aac", "-b:a", "128k",
        "-movflags", "frag_keyframe+empty_moov+default_base_moof")
    /** Like YouTube's itag 140: DASH, a global sidx, 2 s fragments. */
    fun chirpDash() = file("chirp_dash.m4a", *src(CHIRP, 44100, CHIRP_SECONDS.toDouble()), "-c:a", "aac", "-b:a", "128k",
        "-f", "mp4", "-movflags", "dash+global_sidx", "-frag_duration", "2000000")

    /** [chirpFrag] / [chirpDash] with the edit list FFmpeg leaves out of fragmented files (YouTube's own may have one). */
    fun chirpFragEdited() = withEditList(chirpFrag(), "chirp_frag_elst.m4a", 1024, CHIRP_SECONDS.toDouble())
    fun chirpDashEdited() = withEditList(chirpDash(), "chirp_dash_elst.m4a", 1024, CHIRP_SECONDS.toDouble())

    /**
     * A copy of [src] with an edit list in its track (after tkhd): [mediaTime] priming ticks, [seconds] long. Fragment
     * data offsets count from each moof, so nothing else moves.
     */
    fun withEditList(src: File, name: String, mediaTime: Int, seconds: Double): File {
        val out = File(dir, name)
        if (out.isFile && out.lastModified() >= src.lastModified()) return out
        val d = src.readBytes()
        fun u32(i: Int) = ((d[i].toLong() and 0xFF) shl 24) or ((d[i + 1].toLong() and 0xFF) shl 16) or ((d[i + 2].toLong() and 0xFF) shl 8) or (d[i + 3].toLong() and 0xFF)
        fun type(i: Int) = String(d, i + 4, 4, Charsets.ISO_8859_1)
        fun find(t: String, from: Int, to: Int): Int { var p = from; while (p + 8 <= to) { if (type(p) == t) return p; p += u32(p).toInt() }; error("no $t") }
        val moov = find("moov", 0, d.size)
        val mvhd = find("mvhd", moov + 8, moov + u32(moov).toInt())
        val movieScale = if (d[mvhd + 8].toInt() == 1) u32(mvhd + 8 + 20) else u32(mvhd + 8 + 12)
        val segmentMovieTicks = Math.round(seconds * movieScale)
        val trak = find("trak", moov + 8, moov + u32(moov).toInt())
        val tkhd = find("tkhd", trak + 8, trak + u32(trak).toInt())
        val at = tkhd + u32(tkhd).toInt()
        val edts = java.nio.ByteBuffer.allocate(36)
            .putInt(36).put("edts".toByteArray()).putInt(28).put("elst".toByteArray()).putInt(0).putInt(1)
            .putInt(segmentMovieTicks.toInt()).putInt(mediaTime).putInt(0x00010000).array()
        val res = d.copyOfRange(0, at) + edts + d.copyOfRange(at, d.size)
        fun put32(i: Int, v: Long) { res[i] = (v shr 24).toByte(); res[i + 1] = (v shr 16).toByte(); res[i + 2] = (v shr 8).toByte(); res[i + 3] = v.toByte() }
        put32(moov, u32(moov) + 36); put32(trak, u32(trak) + 36)
        out.writeBytes(res)
        return out
    }

    /** Podcasts' MP3: the chirp at a constant 128 kbps (with an ID3v2 tag in front, as FFmpeg writes one). */
    fun chirpMp3() = file("chirp_cbr.mp3", *src(CHIRP, 44100, CHIRP_SECONDS.toDouble()), "-c:a", "libmp3lame", "-b:a", "128k", "-metadata", "title=Made-up")
    /** The chirp at a variable bit rate: its length and seek table come from the Xing header. */
    fun chirpMp3Vbr() = file("chirp_vbr.mp3", *src(CHIRP, 44100, CHIRP_SECONDS.toDouble()), "-c:a", "libmp3lame", "-q:a", "4")
    /** Mono at 22.05 kHz (MPEG-2: 576 frames each), as some spoken-word feeds are. */
    fun chirpMp3Mono() = file("chirp_mono22.mp3", "-f", "lavfi", "-i", "aevalsrc='$CHIRP':s=22050:d=$CHIRP_SECONDS", "-c:a", "libmp3lame", "-b:a", "48k")

    /** A 440 Hz sine, [seconds] long, starting [offset] s into it (so the second part of a pair carries on in phase). */
    fun sine(name: String, rate: Int, offset: Double, seconds: Double, codec: String): File {
        val expr = "0.5*sin(2*PI*440*(t+$offset))"
        return if (codec == "opus") file("$name.webm", *src(expr, rate, seconds), "-c:a", "libopus", "-b:a", "160k")
        else file("$name.m4a", *src(expr, rate, seconds), "-c:a", "aac", "-b:a", "192k")
    }

    /** Half a second of digital silence (as most songs start), half at 0.001 (-60 dBFS), then two at 0.5. */
    fun quietIntroM4a() = file("quiet_intro2.m4a", *src("if(lt(t,0.5),0,if(lt(t,1),0.001,0.5))*sin(2*PI*1000*t)", 44100, 3.0), "-c:a", "aac", "-b:a", "128k")

    /** Everything [d] gives, from where it stands, as one interleaved stereo array. */
    fun decodeAll(d: Decoder): Pair<FloatArray, Long> {
        val b = FloatArrayBuilder()
        var first = -1L
        while (true) {
            val c = d.read() ?: break
            if (first < 0) first = c.startFrame
            b.add(c.data, c.frames * 2)
        }
        return b.toArray() to first
    }

    fun open(f: File): Decoder = Decoders.open(FileSource(f))
}

/**
 * Reads the content time back from decoded chirp samples (frequency = 200 + 5 t Hz), in 250 ms windows: how far the
 * sound is from the time the decoder claims, without listening.
 */
class ChirpProbe(private val rate: Int) {
    val errors = ArrayList<Double>()

    /** [data] is interleaved stereo; its first frame is claimed to be at content time [startSec]. */
    fun feed(data: FloatArray, frames: Int, startSec: Double) {
        val win = rate / 4
        var f = 0
        while (f + win <= frames) {
            var first = Double.NaN; var last = 0.0; var count = 0
            var prev = data[2 * f]
            for (i in 1 until win) {
                val s = data[2 * (f + i)]
                if ((prev < 0f) != (s < 0f)) {
                    val at = i - 1 + prev / (prev - s).toDouble()
                    if (first.isNaN()) first = at
                    last = at; count++
                }
                prev = s
            }
            if (count >= 4) {
                val freq = (count - 1) / 2.0 / ((last - first) / rate)
                val center = startSec + (f + (first + last) / 2.0) / rate
                errors += abs(center - (freq - 200.0) / 5.0)
            }
            f += win
        }
    }

    fun maxError() = errors.maxOrNull() ?: Double.NaN
}

object Signal {
    /** The largest difference from 0.5 sin(2π·[freq]·(t + [offset])) over frames [from] until [to] of [data] (left side). */
    fun maxSineError(data: FloatArray, rate: Int, freq: Double, offset: Double, from: Int, to: Int): Double {
        var worst = 0.0
        for (i in from until to) {
            val t = i.toDouble() / rate + offset
            worst = maxOf(worst, abs(data[2 * i] - 0.5 * sin(2 * PI * freq * t)))
        }
        return worst
    }

    /** RMS of the left side over frames [from] until [to]. */
    fun rms(data: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += data[2 * i].toDouble() * data[2 * i]
        return kotlin.math.sqrt(s / (to - from))
    }

    fun peak(data: FloatArray, from: Int = 0, to: Int = data.size / 2): Float {
        var p = 0f
        for (i in from until to) p = maxOf(p, abs(data[2 * i]), abs(data[2 * i + 1]))
        return p
    }
}
