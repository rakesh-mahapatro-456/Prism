package desktop.video

import com.sun.net.httpserver.HttpServer
import org.bytedeco.javacpp.Loader
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

/**
 * Test media made at test time by the ffmpeg.exe that ships inside the same LGPL FFmpeg build (no files checked in, no
 * network): small clips whose picture changes over time, MP4 and HLS, and a sine tone as HLS audio. Each is made once
 * per run under the tests' data folder.
 */
object TestMedia {
    private val dir: File by lazy {
        File(System.getProperty("prism.data") ?: "build/test-data", "test-media").apply { mkdirs() }
    }

    private val ffmpegExe: String by lazy {
        Ffmpeg.require() // natives unpack into the tests' data folder, not the user's home
        Loader.load(org.bytedeco.ffmpeg.ffmpeg::class.java)
    }

    @Synchronized
    internal fun make(name: String, vararg args: String): File {
        val out = File(dir, name)
        if (out.isFile && out.length() > 0) return out
        out.parentFile.mkdirs()
        val cmd = listOf(ffmpegExe, "-hide_banner", "-loglevel", "error", "-y") + args.map { it.replace("{out}", out.absolutePath) }
        // In the output's folder: HLS writes its init segment beside the playlist only by working there.
        val p = ProcessBuilder(cmd).directory(out.parentFile).redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        // Mac port: macOS's FFmpeg build has no libvorbis encoder. Prism plays Ogg with JOrbis, so only the making of
        // the test file is missing: the test is skipped there, not failed.
        org.junit.Assume.assumeFalse("this FFmpeg can't make $name: $log", "Unknown encoder" in log)
        check(p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0) { "ffmpeg failed for $name: $log" }
        check(out.isFile) { "ffmpeg made no $name: $log" }
        return out
    }

    /** 4 s, 320x240, 25 fps, H.264 (OpenH264) in MP4 with its index at the front, as YouTube's video-only files. */
    val mp4: File get() = make(
        "clip.mp4", "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=25:duration=4",
        "-c:v", "libopenh264", "-b:v", "300k", "-g", "25", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "{out}",
    )

    /** 3 s square (240x240) loop, MPEG-4 Part 2, like Tidal's video covers (a plain MP4). */
    val square: File get() = make(
        "square.mp4", "-f", "lavfi", "-i", "testsrc2=size=240x240:rate=20:duration=3",
        "-c:v", "mpeg4", "-q:v", "5", "-g", "10", "{out}",
    )

    /** 3 s upright (180x320) loop with a silent sound track (the loop shows the picture only). */
    val upright: File get() = make(
        "upright.mp4", "-f", "lavfi", "-i", "testsrc2=size=180x320:rate=20:duration=3",
        "-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo", "-shortest",
        "-c:v", "mpeg4", "-q:v", "5", "-g", "10", "-c:a", "aac", "{out}",
    )

    /** 10 s, a music video's kept fragments (B30): calm, a picture that moves slowly, H.264 with a key frame each second. */
    val calmClip: File get() = make(
        "calm-clip.mp4", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25:duration=10",
        "-c:v", "libopenh264", "-b:v", "300k", "-g", "25", "-pix_fmt", "yuv420p", "{out}",
    )

    /** 10 s that flash black and white every frame (B30: such a loop is never shown). */
    val flashingClip: File get() = make(
        "flashing-clip.mp4", "-f", "lavfi", "-i", "nullsrc=size=320x180:rate=25:duration=10,geq=lum='255*mod(N,2)':cb=128:cr=128",
        "-c:v", "libopenh264", "-b:v", "600k", "-g", "25", "-pix_fmt", "yuv420p", "{out}",
    )

    /** An HLS video playlist (1 s fMP4 segments, H.264), as Apple's animated covers come. */
    val hlsVideo: File get() = make(
        "hls-video/index.m3u8", "-f", "lavfi", "-i", "testsrc2=size=240x240:rate=20:duration=4",
        "-c:v", "libopenh264", "-b:v", "200k", "-g", "20", "-pix_fmt", "yuv420p",
        "-f", "hls", "-hls_time", "1", "-hls_playlist_type", "vod", "-hls_segment_type", "fmp4", "{out}",
    )

    /**
     * A made-up "song" for the video lag (B28): tones whose pitch jumps every quarter second and that pulse every
     * eighth, from a fixed formula (no music). [toneAt] gives it at time [t]; [seed] makes a different one.
     */
    private fun toneAt(t: String, seed: Double = 12.9898) =
        "sin(2*PI*$t*(220+660*abs(sin(floor($t*4)*$seed))))*(0.3+0.7*gt(abs(sin(floor($t*8)*78.233)),0.4))*0.5"

    /** 80 s of the made-up song, AAC 44.1 kHz in M4A (a song's sound stream). */
    val syncSong: File get() = make(
        "sync-song.m4a", "-f", "lavfi", "-i", "aevalsrc=exprs='${toneAt("t")}':s=44100:d=80",
        "-c:a", "aac", "-b:a", "96k", "{out}",
    )

    /** Its "music video's" sound: 3.5 s of silence first, then the same song, AAC 48 kHz at a lower rate. */
    val syncVideo: File get() = make(
        "sync-video.m4a", "-f", "lavfi", "-i", "aevalsrc=exprs='gte(t,3.5)*${toneAt("(t-3.5)")}':s=48000:d=95",
        "-c:a", "aac", "-b:a", "64k", "{out}",
    )

    /** 10 s of the made-up song: too short to match. */
    val syncShort: File get() = make(
        "sync-short.m4a", "-f", "lavfi", "-i", "aevalsrc=exprs='${toneAt("t")}':s=44100:d=10",
        "-c:a", "aac", "-b:a", "96k", "{out}",
    )

    /** Another made-up song of the same kind that never matches [syncSong]. */
    val syncOther: File get() = make(
        "sync-other.m4a", "-f", "lavfi", "-i", "aevalsrc=exprs='${toneAt("t", seed = 4.1414)}':s=44100:d=95",
        "-c:a", "aac", "-b:a", "96k", "{out}",
    )

    /** An HLS sound playlist: a 440 Hz tone, AAC-LC 48 kHz stereo in 1 s TS segments, like a live station's. */
    val hlsTone: File get() = make(
        "hls-tone/index.m3u8", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=6",
        "-ac", "2", "-c:a", "aac", "-b:a", "128k", "-f", "hls", "-hls_time", "1", "-hls_playlist_type", "vod", "{out}",
    )

    /** 10 s of a 440 Hz tone as raw ADTS AAC (one stream FFmpeg reads as it arrives: the stalled-network tests). */
    val adtsTone: File get() = make(
        "tone.aac", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=10",
        "-ac", "2", "-c:a", "aac", "-b:a", "128k", "-f", "adts", "{out}",
    )

    /** Serves [root]'s files on 127.0.0.1 (a loopback server, no network); close it when done. */
    fun serve(root: File): Server = Server(root)

    class Server(private val root: File) : AutoCloseable {
        private val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val f = File(root, ex.requestURI.path.removePrefix("/"))
                if (!f.isFile || !f.canonicalPath.startsWith(root.canonicalPath)) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
                val bytes = f.readBytes()
                ex.responseHeaders.add("Content-Type", if (f.name.endsWith(".m3u8")) "application/vnd.apple.mpegurl" else "video/mp2t")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            start()
        }

        fun url(path: String) = "http://127.0.0.1:${http.address.port}/$path"

        override fun close() = http.stop(0)
    }
}
