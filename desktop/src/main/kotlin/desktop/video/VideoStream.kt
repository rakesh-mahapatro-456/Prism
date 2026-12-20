package desktop.video

import desktop.player.ByteSource
import org.bytedeco.ffmpeg.avcodec.AVCodec
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVIOInterruptCB
import org.bytedeco.ffmpeg.avutil.AVBufferRef
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec.AV_CODEC_HW_CONFIG_METHOD_HW_DEVICE_CTX
import org.bytedeco.ffmpeg.global.avcodec.av_packet_alloc
import org.bytedeco.ffmpeg.global.avcodec.av_packet_free
import org.bytedeco.ffmpeg.global.avcodec.av_packet_unref
import org.bytedeco.ffmpeg.global.avcodec.avcodec_alloc_context3
import org.bytedeco.ffmpeg.global.avcodec.avcodec_find_decoder
import org.bytedeco.ffmpeg.global.avcodec.avcodec_flush_buffers
import org.bytedeco.ffmpeg.global.avcodec.avcodec_free_context
import org.bytedeco.ffmpeg.global.avcodec.avcodec_get_hw_config
import org.bytedeco.ffmpeg.global.avcodec.avcodec_get_name
import org.bytedeco.ffmpeg.global.avcodec.avcodec_open2
import org.bytedeco.ffmpeg.global.avcodec.avcodec_parameters_to_context
import org.bytedeco.ffmpeg.global.avcodec.avcodec_receive_frame
import org.bytedeco.ffmpeg.global.avcodec.avcodec_send_packet
import org.bytedeco.ffmpeg.global.avformat.AVSEEK_FLAG_BACKWARD
import org.bytedeco.ffmpeg.global.avformat.av_find_best_stream
import org.bytedeco.ffmpeg.global.avformat.av_read_frame
import org.bytedeco.ffmpeg.global.avformat.av_seek_frame
import org.bytedeco.ffmpeg.global.avformat.avformat_alloc_context
import org.bytedeco.ffmpeg.global.avformat.avformat_close_input
import org.bytedeco.ffmpeg.global.avformat.avformat_find_stream_info
import org.bytedeco.ffmpeg.global.avformat.avformat_open_input
import org.bytedeco.ffmpeg.global.avcodec.AVDISCARD_ALL
import org.bytedeco.ffmpeg.global.avutil.AVERROR_EOF
import org.bytedeco.ffmpeg.global.avutil.av_rescale
import org.bytedeco.ffmpeg.global.avutil.AVMEDIA_TYPE_VIDEO
import org.bytedeco.ffmpeg.global.avutil.AV_HWDEVICE_TYPE_D3D11VA
import org.bytedeco.ffmpeg.global.avutil.AV_HWDEVICE_TYPE_VIDEOTOOLBOX
import org.bytedeco.ffmpeg.global.avutil.AV_NOPTS_VALUE
import org.bytedeco.ffmpeg.global.avutil.AV_PIX_FMT_BGRA
import org.bytedeco.ffmpeg.global.avutil.AV_PIX_FMT_NONE
import org.bytedeco.ffmpeg.global.avutil.AV_TIME_BASE
import org.bytedeco.ffmpeg.global.avutil.av_buffer_ref
import org.bytedeco.ffmpeg.global.avutil.av_buffer_unref
import org.bytedeco.ffmpeg.global.avutil.av_dict_free
import org.bytedeco.ffmpeg.global.avutil.av_dict_set
import org.bytedeco.ffmpeg.global.avutil.av_frame_alloc
import org.bytedeco.ffmpeg.global.avutil.av_frame_free
import org.bytedeco.ffmpeg.global.avutil.av_frame_unref
import org.bytedeco.ffmpeg.global.avutil.av_hwdevice_ctx_create
import org.bytedeco.ffmpeg.global.avutil.av_hwframe_transfer_data
import org.bytedeco.ffmpeg.global.swscale.SWS_BILINEAR
import org.bytedeco.ffmpeg.global.swscale.sws_freeContext
import org.bytedeco.ffmpeg.global.swscale.sws_getCachedContext
import org.bytedeco.ffmpeg.global.swscale.sws_scale
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.ffmpeg.swscale.SwsFilter
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.avutil.av_frame_get_buffer
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer

/** Where a picture comes from. */
sealed interface VideoSource {
    /** For diagnostics only (never a link with its signature). */
    val name: String

    /** FFmpeg opens it itself: a file on this computer, or an http(s) link (Apple's HLS loops, Tidal's MP4s). */
    data class Link(val url: String, override val name: String = url.substringBefore('?')) : VideoSource

    /** Prism's own reader ([desktop.player.HttpSource] for googlevideo's video-only streams, a file in tests). */
    class Reader(override val name: String, val open: () -> ByteSource) : VideoSource
}

/** One decoded picture, BGRA (Skia's N32 on Windows), [timeMs] from the start of the video (loops count on). */
class VideoFrame(val generation: Int, val timeMs: Long, val width: Int, val height: Int, val pixels: ByteArray)

/** What the video is, once open. [hardware]: Windows' decoder (D3D11) does the work, else FFmpeg's own on the CPU. */
data class VideoInfo(val width: Int, val height: Int, val durationMs: Long, val codec: String, val hardware: Boolean) {
    /** Width over height (1 for a square loop, below 1 for an upright one). */
    val aspect: Float get() = if (height > 0) width.toFloat() / height else 1f
}

/**
 * One video, decoded on its own thread into a few frames ahead (F2). Picture only: the sound is always the player's.
 * It never sets the time: [FramePicker] picks what shows against a clock and asks for [seek]s. [loop] (Canvas) plays
 * the video round and round, the frames' times counting on past its end, so the loop's clock only ever goes forward.
 *
 * Frames are scaled down (never up) to [setMaxSize] so a small window doesn't pay for 1080p. [setPaused] stops the
 * decoding (a hidden window, a minimized one, Performance mode); [close] ends the thread and frees FFmpeg's memory.
 */
class VideoStream(
    private val source: VideoSource,
    private val loop: Boolean = false,
    private val hardware: Boolean = hardwareWanted(),
    startMs: Long = 0,
    /**
     * B30: only this part of the file plays ([loop]: round and round), in the file's own time, its frames' times
     * counting from its start (a loop cut from a music video, kept with whole fragments around it).
     */
    private val part: LongRange? = null,
) : AutoCloseable {
    private val lock = Object()
    private val queue = ArrayDeque<VideoFrame>()
    private val pool = ArrayList<ByteArray>()
    @Volatile private var closed = false
    @Volatile private var paused = false
    // A part starts at its own 0 (in the part's time: [rawSeek] puts that at the part's start in the file).
    private var pendingSeek: Long? = if (part != null) 0L else startMs.takeIf { it > 0 }
    /** The decoder has gone past [part]'s end: the pass is over. */
    private var partEnded = false
    private var generation = 0
    @Volatile private var maxW = 1280
    @Volatile private var maxH = 1280

    /** Set once the video is open. */
    @Volatile var info: VideoInfo? = null; private set
    /** Why it couldn't play (then [info] stays null or the frames stop). */
    @Volatile var failure: Exception? = null; private set
    /** The end was reached (not with [loop]); a [seek] starts it again. */
    @Volatile var ended = false; private set
    /** A seek is under way: frames before it are gone, the new ones not decoded yet. */
    val seeking: Boolean get() = synchronized(lock) { pendingSeek != null || seekDropBefore != null }
    /** Frames decoded since it opened (for the cost measures and tests). */
    @Volatile var decoded = 0L; private set
    /** Tests: Windows' decoder "refuses" the next frame once, so the switch to FFmpeg's own decoder is exercised. */
    @Volatile internal var refuseHardware = false
    /** Frames the scaler refused (none expected; the tests hold that). */
    @Volatile var scaleFailures = 0; private set

    // Started at the end of construction (the last init below): everything the thread reads is set by then.
    private val thread = Thread({ run() }, "PrismVideo").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }

    /** The largest picture worth decoding to, in pixels (the view's size). */
    fun setMaxSize(width: Int, height: Int) {
        maxW = width.coerceIn(16, 4096); maxH = height.coerceIn(16, 4096)
    }

    fun setPaused(p: Boolean) {
        paused = p
        if (!p) synchronized(lock) { lock.notifyAll() }
    }

    /** Starts again from [ms] (the frames already decoded go). */
    fun seek(ms: Long) = synchronized(lock) {
        pendingSeek = ms.coerceAtLeast(0)
        generation++
        queue.forEach { give(it.pixels) }
        queue.clear()
        ended = false
        lock.notifyAll()
    }

    /** The waiting frames' times, oldest first. */
    fun queuedTimes(): List<Long> = synchronized(lock) { queue.map { it.timeMs } }

    /** Drops [drop] frames from the front and takes the next one (null: none waiting). */
    fun take(drop: Int): VideoFrame? = synchronized(lock) {
        repeat(drop.coerceAtMost(queue.size)) { give(queue.removeFirst().pixels) }
        queue.removeFirstOrNull().also { lock.notifyAll() }
    }

    /** A frame shown and replaced: its memory goes back to be decoded into again. */
    fun recycle(frame: VideoFrame) = synchronized(lock) { give(frame.pixels) }

    private fun give(a: ByteArray) { if (pool.size < POOL) pool += a }

    private fun buffer(size: Int): ByteArray = synchronized(lock) {
        val i = pool.indexOfFirst { it.size == size }
        if (i >= 0) pool.removeAt(i) else { pool.clear(); ByteArray(size) }
    }

    override fun close() {
        closed = true
        // The reader stops now (a network read under way gives up), not when the decoding thread gets round to it.
        io?.closeSource()
        synchronized(lock) { lock.notifyAll() }
        thread.interrupt()
    }

    // ------------------------------------------------------------------------------------------- the decoding thread

    private var fmt: AVFormatContext? = null
    @Volatile private var io: ByteSourceIo? = null
    private var ctx: AVCodecContext? = null
    private var hwDevice: AVBufferRef? = null
    private var hwFormat = AV_PIX_FMT_NONE
    private var usingHw = false
    private var streamIndex = -1
    private var tbNum = 1
    private var tbDen = 1
    private var startPts = 0L
    private var sws: SwsContext? = null
    private val pkt: AVPacket by lazy { av_packet_alloc() }
    private val frame: AVFrame by lazy { av_frame_alloc() }
    private val swFrame: AVFrame by lazy { av_frame_alloc() }
    /** The scaled picture (BGRA, FFmpeg's buffer). */
    private val out: AVFrame by lazy { av_frame_alloc() }
    /** After a seek, frames before this (ms, the loop's count not included) are decoded but not kept. */
    private var seekDropBefore: Long? = null
    /** Each pass of a loop adds the loop's length to the frames' times. */
    private var loopOffset = 0L
    private var lastRawMs = 0L
    private var frameMs = 33L

    /**
     * This stream's handle for FFmpeg's shared callbacks ([FfmpegCallbacks]): its interrupt and picture format. Made
     * once FFmpeg is loaded (nothing native is made before: its natives unpack into Prism's folder).
     */
    private var handle: org.bytedeco.javacpp.LongPointer? = null
    /** Reads that failed one after another (a network gone): a few are tried again, slower each time, then it stops. */
    private var readErrors = 0
    /** Frames decoded when the loop last started a pass: a pass with none means the loop can't play. */
    private var decodedAtPass = -1L

    private fun run() {
        try {
            Ffmpeg.require()
            handle = FfmpegCallbacks.handle(object : FfmpegCallbacks.Interruptible, FfmpegCallbacks.FormatPicker {
                override fun interrupted() = closed
                override fun hardwareFormat() = hwFormat
            })
            open()
            while (!closed) {
                val seekTo = synchronized(lock) { pendingSeek.also { pendingSeek = null } }
                if (seekTo != null) { rawSeek(seekTo); continue }
                val wait = synchronized(lock) { paused || queue.size >= QUEUE || ended }
                if (wait) { synchronized(lock) { if (paused || queue.size >= QUEUE || ended) lock.wait(50) }; continue }
                val f = decodeNext()
                if (f == null) {
                    if (closed) break
                    if (loop) {
                        // A pass that gave no picture at all (the file's end can't be read, a part past it): stop.
                        if (decodedAtPass == decoded) throw java.io.IOException("${source.name}: a loop pass with no pictures")
                        decodedAtPass = decoded
                    }
                    if (loop && part != null) {
                        loopOffset += partLength()
                        rawSeek(part.first, keepLoop = true)
                    } else if (loop && lastRawMs > 0) {
                        loopOffset += lastRawMs + frameMs
                        rawSeek(0, keepLoop = true)
                    } else synchronized(lock) {
                        ended = true
                        // A seek past the last frame ends here: it is over, not still under way.
                        seekDropBefore = null
                    }
                    continue
                }
                synchronized(lock) {
                    if (f.generation == generation && pendingSeek == null) queue.addLast(f) else give(f.pixels)
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (!closed) failure = e
        } finally {
            release()
        }
    }

    private fun open() {
        val f = avformat_alloc_context()
        fmt = f
        f.interrupt_callback().callback(FfmpegCallbacks.interrupt)
        f.interrupt_callback().opaque(handle)
        val remote = (source as? VideoSource.Link)?.let { FfmpegInputs.check(it.url) }
        val url: String? = when (source) {
            is VideoSource.Link -> source.url
            is VideoSource.Reader -> {
                val r = ByteSourceIo(source.open()).also { io = it }
                // FFmpeg marks the context as custom IO itself (avformat_open_input) when pb is set.
                f.pb(r.context)
                null
            }
        }
        val opts = AVDictionary(null as Pointer?)
        // A link: FFmpeg keeps to the web (or plain files for a path). Prism's own reader: FFmpeg opens nothing itself.
        if (remote != null) FfmpegInputs.limit(opts, remote) else av_dict_set(opts, "protocol_whitelist", "none", 0)
        av_dict_set(opts, "rw_timeout", "15000000", 0)
        av_dict_set(opts, "user_agent", USER_AGENT, 0)
        try {
            val r = avformat_open_input(f, url, null, opts)
            // A failed open frees the context itself.
            if (r < 0) fmt = null
            if (r < 0) throw java.io.IOException("open ${source.name}: ${Ffmpeg.error(r)}${io?.failure?.let { " ($it)" } ?: ""}")
        } finally {
            av_dict_free(opts)
        }
        val s = avformat_find_stream_info(f, null as PointerPointer<*>?)
        if (s < 0) throw java.io.IOException("stream info: ${Ffmpeg.error(s)}")
        streamIndex = av_find_best_stream(f, AVMEDIA_TYPE_VIDEO, -1, -1, null as AVCodec?, 0)
        if (streamIndex < 0) throw java.io.IOException("no picture in ${source.name}")
        // Only the picture is read: an HLS loop's sound (or other renditions) isn't even fetched.
        for (i in 0 until f.nb_streams()) if (i != streamIndex) f.streams(i).discard(AVDISCARD_ALL)
        val st = f.streams(streamIndex)
        tbNum = st.time_base().num(); tbDen = st.time_base().den()
        if (tbNum <= 0 || tbDen <= 0) throw java.io.IOException("no time base in ${source.name}")
        startPts = st.start_time().takeIf { it != AV_NOPTS_VALUE } ?: 0L
        val rate = st.avg_frame_rate()
        if (rate.num() > 0 && rate.den() > 0) frameMs = (1000L * rate.den() / rate.num()).coerceIn(5, 200)
        openCodec(tryHardware = hardware)
        val durationMs = when {
            f.duration() > 0 -> f.duration() * 1000 / AV_TIME_BASE
            st.duration() > 0 -> toMs(st.duration())
            else -> 0L
        }
        val par = st.codecpar()
        info = VideoInfo(par.width(), par.height(), durationMs, avcodec_get_name(par.codec_id()).string, usingHw)
    }

    private fun openCodec(tryHardware: Boolean) {
        ctx?.let { avcodec_free_context(it) }
        hwDevice?.let { av_buffer_unref(it) }
        hwDevice = null; usingHw = false; hwFormat = AV_PIX_FMT_NONE
        val par = fmt!!.streams(streamIndex).codecpar()
        val codec = avcodec_find_decoder(par.codec_id()) ?: throw java.io.IOException("no decoder for ${avcodec_get_name(par.codec_id()).string}")
        val c = avcodec_alloc_context3(codec)
        ctx = c
        avcodec_parameters_to_context(c, par)
        if (tryHardware) runCatching { hwFormatFor(codec) }.getOrNull()?.let { pix ->
            val dev = AVBufferRef(null as Pointer?)
            if (av_hwdevice_ctx_create(dev, HW_DEVICE, null as String?, null, 0) >= 0) {
                hwDevice = dev
                hwFormat = pix
                c.hw_device_ctx(av_buffer_ref(dev))
                c.opaque(handle)
                c.get_format(FfmpegCallbacks.getFormat)
                usingHw = true
            }
        }
        // Software decoding keeps to a few threads: a picture behind the music, not a video editor.
        if (!usingHw) c.thread_count(minOf(4, Runtime.getRuntime().availableProcessors()))
        val r = avcodec_open2(c, codec, null as AVDictionary?)
        if (r < 0) {
            if (usingHw) return openCodec(tryHardware = false)
            throw java.io.IOException("decoder: ${Ffmpeg.error(r)}")
        }
    }

    private fun hwFormatFor(codec: AVCodec): Int? {
        var i = 0
        while (true) {
            val cfg = avcodec_get_hw_config(codec, i++) ?: return null
            if (cfg.device_type() == HW_DEVICE && (cfg.methods() and AV_CODEC_HW_CONFIG_METHOD_HW_DEVICE_CTX) != 0) return cfg.pix_fmt()
        }
    }

    private fun partLength(): Long = (part!!.last - part.first).coerceAtLeast(1)

    private fun toMs(ts: Long): Long = av_rescale(ts, 1000L * tbNum, tbDen.toLong())

    private fun rawSeek(ms: Long, keepLoop: Boolean = false) {
        val f = fmt ?: return
        if (!keepLoop) loopOffset = 0
        // Within a loop's later passes, a seek lands in its own pass.
        val inVideo = when {
            keepLoop -> ms
            part != null -> { val inPart = ms % partLength(); if (loop) loopOffset = ms - inPart; part.first + inPart }
            loop && lastRawMs > 0 -> ms % (lastRawMs + frameMs)
            else -> ms
        }
        if (loop && !keepLoop && part == null && lastRawMs > 0) loopOffset = ms - inVideo
        val ts = inVideo * (AV_TIME_BASE / 1000) + av_rescale(startPts, tbNum.toLong() * AV_TIME_BASE, tbDen.toLong())
        av_seek_frame(f, -1, ts.coerceAtLeast(0), AVSEEK_FLAG_BACKWARD)
        ctx?.let { avcodec_flush_buffers(it) }
        synchronized(lock) { seekDropBefore = (inVideo - frameMs / 2).takeIf { it > 0 }; ended = false }
    }

    /** The next picture as a frame, or null at the end. */
    private fun decodeNext(): VideoFrame? {
        val f = fmt!!
        var hwFailures = 0
        while (!closed) {
            // Read afresh each time: falling back to FFmpeg's own decoder (below) frees the old context.
            val c = ctx!!
            val got = if (usingHw && refuseHardware) { refuseHardware = false; AVERROR_HW_REFUSED } else avcodec_receive_frame(c, frame)
            if (got == 0) {
                val out = convert()
                av_frame_unref(frame)
                if (out != null) return out
                if (partEnded) { partEnded = false; return null }
                continue
            }
            if (got == AVERROR_EOF) return null
            if (got != AVERROR_EAGAIN) {
                // Windows' decoder refused this video: the rest goes through FFmpeg's own.
                if (usingHw && hwFailures++ == 0) { openCodec(tryHardware = false); rawSeek(lastRawMs, keepLoop = true); continue }
                throw java.io.IOException("decode: ${Ffmpeg.error(got)}")
            }
            val r = av_read_frame(f, pkt)
            if (r < 0) {
                if (closed) return null
                io?.failure?.let { throw java.io.IOException("reading ${source.name}", it) }
                if (r != AVERROR_EOF) {
                    // Not the end: the network or the file failed. Tried again a few times, slower each time, then it stops.
                    if (++readErrors > MAX_READ_ERRORS) throw java.io.IOException("reading ${source.name}: ${Ffmpeg.error(r)}")
                    Thread.sleep(150L * readErrors)
                    continue
                }
                avcodec_send_packet(c, null as AVPacket?)
                continue
            }
            readErrors = 0
            if (pkt.stream_index() == streamIndex) avcodec_send_packet(c, pkt)
            av_packet_unref(pkt)
        }
        return null
    }

    private fun convert(): VideoFrame? {
        val pts = frame.best_effort_timestamp().takeIf { it != AV_NOPTS_VALUE } ?: return null
        val raw = toMs(pts - startPts)
        if (part != null && raw >= part.last) { partEnded = true; return null }
        val dropBefore = synchronized(lock) { seekDropBefore }
        if (dropBefore != null) {
            if (raw < dropBefore) return null
            synchronized(lock) { seekDropBefore = null }
        }
        lastRawMs = maxOf(lastRawMs, raw)
        val gen = synchronized(lock) { generation }
        var src = frame
        if (usingHw && frame.format() == hwFormat) {
            av_frame_unref(swFrame)
            if (av_hwframe_transfer_data(swFrame, frame, 0) < 0) return null
            src = swFrame
        }
        val sw = src.width(); val sh = src.height()
        if (sw <= 0 || sh <= 0) return null
        val (w, h) = scaledSize(sw, sh, maxW, maxH)
        sws = sws_getCachedContext(sws, sw, sh, src.format(), w, h, AV_PIX_FMT_BGRA, SWS_BILINEAR, null as SwsFilter?, null as SwsFilter?, null as DoublePointer?)
        // The scaler refuses a picture format, size or memory it can't take: the video stops (rather than crash).
        if (sws == null || sws!!.isNull) { scaleFailures++; sws = null; throw java.io.IOException("the scaler can't take ${sw}x$sh (format ${src.format()})") }
        val size = w * h * 4
        // The scaled picture goes into a frame of FFmpeg's own (its rows aligned and padded as its scaler writes them:
        // a buffer of ours, sized to the picture, corrupted the heap once frames were really written).
        if (out.width() != w || out.height() != h || out.data(0) == null || out.data(0).isNull) {
            av_frame_unref(out)
            out.format(AV_PIX_FMT_BGRA); out.width(w); out.height(h)
            if (av_frame_get_buffer(out, 64) < 0) return null
        }
        val rows = sws_scale(sws, src.data(), src.linesize(), 0, sh, out.data(), out.linesize())
        if (rows <= 0) { scaleFailures++; return null }
        val pixels = buffer(size)
        val stride = out.linesize(0)
        val d = out.data(0)
        if (stride == w * 4) d.position(0).get(pixels, 0, size)
        else for (y in 0 until h) d.position(y.toLong() * stride).get(pixels, y * w * 4, w * 4)
        if (src === swFrame) av_frame_unref(swFrame)
        decoded++
        return VideoFrame(gen, raw - (part?.first ?: 0L) + loopOffset, w, h, pixels)
    }

    private fun release() {
        runCatching { sws?.let { sws_freeContext(it) } }
        runCatching { av_frame_free(out) }
        runCatching { ctx?.let { avcodec_free_context(it) } }
        runCatching { hwDevice?.let { av_buffer_unref(it) } }
        runCatching { fmt?.let { avformat_close_input(it) } }
        runCatching { io?.close() }
        runCatching { av_packet_free(pkt) }
        runCatching { av_frame_free(frame) }
        runCatching { av_frame_free(swFrame) }
        handle?.let { FfmpegCallbacks.release(it) }
        handle = null
        synchronized(lock) { queue.clear(); pool.clear() }
    }

    init {
        thread.start()
    }

    companion object {
        /** What [refuseHardware] stands for: an error from Windows' decoder (AVERROR(EINVAL)). */
        private const val AVERROR_HW_REFUSED = -22
        /** The computer's own video decoder: Windows' D3D11, or (Mac port) Apple's VideoToolbox. */
        private val HW_DEVICE =
            if (System.getProperty("os.name").orEmpty().startsWith("Mac")) AV_HWDEVICE_TYPE_VIDEOTOOLBOX else AV_HWDEVICE_TYPE_D3D11VA
        /** Failed reads in a row before a video stops. */
        private const val MAX_READ_ERRORS = 4
        /** The largest picture side, and the most pixels, a frame is scaled to (a hostile file can't ask for more). */
        const val MAX_SIDE = 4096
        const val MAX_PIXELS = 3840 * 2160

        /**
         * A frame's size on screen: down to the view (cropping keeps the larger side filled), never up, within
         * [MAX_SIDE] and [MAX_PIXELS] whatever the picture's shape; even sizes for the scaler.
         */
        fun scaledSize(sw: Int, sh: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
            var scale = minOf(1.0, maxOf(maxW.toDouble() / sw, maxH.toDouble() / sh))
            scale = minOf(scale, MAX_SIDE.toDouble() / sw, MAX_SIDE.toDouble() / sh, Math.sqrt(MAX_PIXELS.toDouble() / sw / sh))
            val w = ((sw * scale).toInt() and 1.inv()).coerceIn(2, MAX_SIDE)
            val h = ((sh * scale).toInt() and 1.inv()).coerceIn(2, MAX_SIDE)
            return w to h
        }

        /** Frames decoded ahead of the clock. */
        const val QUEUE = 3
        private const val POOL = 4
        /**
         * AVERROR(EAGAIN): EAGAIN is 11 in FFmpeg's Windows (MinGW) build; the presets don't carry the macro.
         * Mac port: it is 35 on macOS (BSD errno), and a decoder that took -35 for an error stopped every video.
         */
        @JvmField internal val AVERROR_EAGAIN = if (System.getProperty("os.name").orEmpty().startsWith("Mac")) -35 else -11
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

        /** Windows' own decoder first (D3D11), unless `-Dprism.videoHardware=false` (measures, a misbehaving driver). */
        fun hardwareWanted(): Boolean = System.getProperty("prism.videoHardware")?.toBooleanStrictOrNull() ?: true
    }
}
