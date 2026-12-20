package desktop.os

import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import desktop.player.PlayerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Mac port: the Mac's stand-in for [WindowsMedia]. What plays shows in Control Center's Now Playing (and on the lock
 * screen), and the media keys, AirPods and Control Center's buttons reach the player. Apple's MediaPlayer framework
 * (MPNowPlayingInfoCenter, MPRemoteCommandCenter) is called through the Objective-C runtime with JNA: no native code of
 * our own. [MediaSessionSync] decides when to call, as on Windows. Off with `-Dprism.mediaSession=off`.
 *
 * Every objc_msgSend goes through a fixed-argument [Function] call (never JNA's varargs), as Apple-silicon requires.
 */
class MacMedia private constructor(private val player: PlayerController) : AutoCloseable, MediaSessionSink {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "prism-mac-media").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + thread.asCoroutineDispatcher())
    @Volatile private var closed = false

    private var info: MediaInfo? = null
    private var status = MediaStatus.CLOSED
    private var positionMs = 0L
    private var durationMs = 0L

    private fun begin() = scope.launch {
        Objc.onMain { register(player) }
        val sync = MediaSessionSync(this@MacMedia)
        player.state.collect { state ->
            runCatching { Objc.pool { sync.update(state, System.currentTimeMillis()) } }.onFailure { logOnce("update", it) }
        }
    }.invokeOnCompletion { t -> if (t != null && t !is kotlinx.coroutines.CancellationException) logOnce("start", t) }

    override fun setInfo(info: MediaInfo?) { this.info = info; publish() }
    override fun setStatus(status: MediaStatus) { this.status = status; publish() }
    override fun setTimeline(positionMs: Long, durationMs: Long) { this.positionMs = positionMs; this.durationMs = durationMs; publish() }

    /** The whole Now Playing entry, as macOS wants it each time, and the play state. */
    private fun publish() {
        val center = Objc.send(Objc.cls("MPNowPlayingInfoCenter"), "defaultCenter") ?: return
        val i = info
        if (i == null || status == MediaStatus.CLOSED) {
            Objc.send(center, "setNowPlayingInfo:", Pointer.NULL)
            Objc.sendLong(center, "setPlaybackState:", STATE_STOPPED)
            return
        }
        val dict = Objc.send(Objc.cls("NSMutableDictionary"), "dictionary") ?: return
        fun put(key: String, value: Pointer?) { if (value != null) Objc.send2(dict, "setObject:forKey:", value, Objc.constant(key)) }
        put("MPMediaItemPropertyTitle", Objc.string(i.title))
        put("MPMediaItemPropertyArtist", Objc.string(i.artist))
        if (i.album.isNotBlank()) put("MPMediaItemPropertyAlbumTitle", Objc.string(i.album))
        if (durationMs > 0) put("MPMediaItemPropertyPlaybackDuration", Objc.number(durationMs / 1000.0))
        put("MPNowPlayingInfoPropertyElapsedPlaybackTime", Objc.number(positionMs / 1000.0))
        put("MPNowPlayingInfoPropertyPlaybackRate", Objc.number(if (status == MediaStatus.PLAYING) 1.0 else 0.0))
        Objc.send(center, "setNowPlayingInfo:", dict)
        Objc.sendLong(center, "setPlaybackState:", when (status) {
            MediaStatus.PLAYING -> STATE_PLAYING
            MediaStatus.PAUSED, MediaStatus.CHANGING -> STATE_PAUSED
            else -> STATE_STOPPED
        })
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        runCatching {
            thread.submit { runCatching { Objc.pool { info = null; publish() } } }.get(1, java.util.concurrent.TimeUnit.SECONDS)
        }
        thread.shutdown()
    }

    /** One handler per Control Center / media-key command; all return MPRemoteCommandHandlerStatusSuccess (0). */
    private interface Handler : Callback { fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long }

    companion object {
        private const val STATE_PLAYING = 1L
        private const val STATE_PAUSED = 2L
        private const val STATE_STOPPED = 3L
        private val logged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        // Held for good: the runtime calls these from the main thread for as long as the app runs.
        private val handlers = mutableListOf<Handler>()
        @Volatile private var target: Pointer? = null
        @Volatile private var current: PlayerController? = null

        /** Starts Now Playing for [player]; null (nothing done) off a Mac or with `-Dprism.mediaSession=off`. */
        fun start(player: PlayerController): MacMedia? {
            if (!MacWindow.isMac || System.getProperty("prism.mediaSession") == "off") return null
            return try {
                Objc.load()
                MacMedia(player).also { it.begin() }
            } catch (t: Throwable) {
                logOnce("start", t)
                null
            }
        }

        /** On the main thread: a target object whose methods are the handlers, added to each command once. */
        private fun register(player: PlayerController) {
            current = player
            if (target != null) return
            val p = { current }
            val cls = Objc.newClass("PrismRemoteTarget", listOf(
                "onPlay:" to handler { p()?.play() },
                "onPause:" to handler { p()?.pause() },
                "onToggle:" to handler { p()?.togglePlay() },
                "onNext:" to handler { p()?.next() },
                "onPrevious:" to handler { p()?.previous() },
                "onSeek:" to object : Handler {
                    override fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long {
                        runCatching {
                            val seconds = Objc.sendDouble(event, "positionTime")
                            p()?.seekTo((seconds * 1000).toLong().coerceAtLeast(0))
                        }.onFailure { logOnce("seek", it) }
                        return 0
                    }
                }.also { handlers += it },
            ))
            val t = Objc.send(Objc.send(cls, "alloc"), "init") ?: return
            target = t
            val commands = Objc.send(Objc.cls("MPRemoteCommandCenter"), "sharedCommandCenter") ?: return
            for ((command, action) in listOf(
                "playCommand" to "onPlay:", "pauseCommand" to "onPause:", "togglePlayPauseCommand" to "onToggle:",
                "nextTrackCommand" to "onNext:", "previousTrackCommand" to "onPrevious:",
                "changePlaybackPositionCommand" to "onSeek:",
            )) {
                val c = Objc.send(commands, command) ?: continue
                Objc.sendBool(c, "setEnabled:", true)
                Objc.send2(c, "addTarget:action:", t, Objc.sel(action))
            }
        }

        private fun handler(action: () -> Unit): Handler = object : Handler {
            override fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long {
                runCatching(action).onFailure { logOnce("command", it) }
                return 0
            }
        }.also { handlers += it }

        internal fun logOnce(what: String, t: Throwable) {
            if (logged.add(what)) System.err.println("Prism Now Playing: $what: $t")
        }
    }

    /** The few Objective-C runtime calls this needs. */
    private object Objc {
        private val objc by lazy { NativeLibrary.getInstance("objc") }
        private val media by lazy { NativeLibrary.getInstance("/System/Library/Frameworks/MediaPlayer.framework/MediaPlayer") }
        private val msgSend by lazy { objc.getFunction("objc_msgSend") }
        private val mainTarget by lazy { newClass("PrismMainRunner", listOf("run:" to runner)) }
        @Volatile private var onMainWork: (() -> Unit)? = null
        private val runner = object : Handler {
            override fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long {
                runCatching { onMainWork?.invoke() }.onFailure { logOnce("main", it) }
                return 0
            }
        }

        fun load() { media; objc }

        fun cls(name: String): Pointer? = objc.getFunction("objc_getClass").invokePointer(arrayOf(name))
        fun sel(name: String): Pointer? = objc.getFunction("sel_registerName").invokePointer(arrayOf(name))
        fun constant(name: String): Pointer? = media.getGlobalVariableAddress(name).getPointer(0)

        fun send(receiver: Pointer?, selector: String): Pointer? =
            if (receiver == null) null else msgSend.invokePointer(arrayOf(receiver, sel(selector)))
        fun send(receiver: Pointer?, selector: String, arg: Pointer?): Pointer? =
            if (receiver == null) null else msgSend.invokePointer(arrayOf(receiver, sel(selector), arg))
        fun send2(receiver: Pointer?, selector: String, a: Pointer?, b: Pointer?): Pointer? =
            if (receiver == null) null else msgSend.invokePointer(arrayOf(receiver, sel(selector), a, b))
        fun sendLong(receiver: Pointer?, selector: String, arg: Long) {
            if (receiver != null) msgSend.invokeVoid(arrayOf(receiver, sel(selector), arg))
        }
        fun sendBool(receiver: Pointer?, selector: String, arg: Boolean) {
            if (receiver != null) msgSend.invokeVoid(arrayOf(receiver, sel(selector), (if (arg) 1 else 0).toByte()))
        }
        fun sendDouble(receiver: Pointer?, selector: String): Double =
            if (receiver == null) 0.0 else msgSend.invokeDouble(arrayOf(receiver, sel(selector)))

        fun string(s: String): Pointer? {
            val bytes = s.toByteArray(Charsets.UTF_8)
            val m = Memory(bytes.size + 1L).apply { write(0, bytes, 0, bytes.size); setByte(bytes.size.toLong(), 0) }
            return msgSend.invokePointer(arrayOf(cls("NSString"), sel("stringWithUTF8String:"), m))
        }
        fun number(d: Double): Pointer? = msgSend.invokePointer(arrayOf(cls("NSNumber"), sel("numberWithDouble:"), d))

        /** An NSObject subclass whose methods ([methods]: selector to handler) take one object and return NSInteger. */
        fun newClass(name: String, methods: List<Pair<String, Handler>>): Pointer? {
            cls(name)?.takeIf { it != Pointer.NULL }?.let { return it }
            val c = objc.getFunction("objc_allocateClassPair").invokePointer(arrayOf(cls("NSObject"), name, 0L)) ?: return null
            for ((s, h) in methods) objc.getFunction("class_addMethod").invokeInt(arrayOf(c, sel(s), h, "q@:@"))
            objc.getFunction("objc_registerClassPair").invokeVoid(arrayOf(c))
            return c
        }

        /** [work] on the main (AppKit) thread, waiting for it: commands are added there. */
        @Synchronized fun onMain(work: () -> Unit) {
            pool {
                onMainWork = work
                val t = send(send(mainTarget, "alloc"), "init")
                msgSend.invokeVoid(arrayOf(t, sel("performSelectorOnMainThread:withObject:waitUntilDone:"), sel("run:"), Pointer.NULL, 1.toByte()))
                onMainWork = null
            }
        }

        /** [block] inside an autorelease pool: this thread isn't AppKit's, so it drains its own objects. */
        fun <T> pool(block: () -> T): T {
            val p = objc.getFunction("objc_autoreleasePoolPush").invokePointer(emptyArray())
            try { return block() } finally { objc.getFunction("objc_autoreleasePoolPop").invokeVoid(arrayOf(p)) }
        }
    }
}
