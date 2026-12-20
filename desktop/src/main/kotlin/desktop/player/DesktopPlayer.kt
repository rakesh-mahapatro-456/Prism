package desktop.player

import com.prism.music.R
import com.prism.music.data.ExplicitFilter
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.AddToQueue
import com.prism.music.data.prefs.ExplicitContent
import com.prism.music.data.prefs.PlayedTap
import com.prism.music.data.prefs.ShuffleButton
import com.prism.music.data.prefs.TapSong
import com.prism.music.playback.SessionHeard
import com.prism.music.playback.SkipFadeRules
import com.prism.music.data.stream.StreamException
import com.prism.music.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException
import kotlin.random.Random

/** What to save so the player picks up where it left off (persisting it comes later). */
data class ResumeInfo(
    val songs: List<Song>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    /** The shuffled play order (queue indices). */
    val order: List<Int>,
    val repeat: RepeatMode,
    val volume: Float,
)

/** Numbers for Stats for nerds and the checks. */
data class PlayerStats(
    /** From asking for a song to its first sound going out, plus the output's latency. */
    val timeToFirstSoundMs: Double?,
    /** From the last seek to its sound going out, plus the output's latency. */
    val lastSeekMs: Double?,
    val outputLatencyMs: Double,
    val framesRendered: Long,
    val underruns: Int,
    val outputReopens: Int,
)

/**
 * The desktop's player: Prism's queue rules over our own sound chain ([AudioEngine]: decks, mixing step, limiter, one
 * output). Every call is safe from the UI thread and returns at once; the work happens on the player's own thread, and
 * songs are opened (resolved, fetched, decoded) on loader threads.
 *
 * Like Android: Previous restarts a song that has played more than [restartAfterMs]; a song that won't play is tried
 * again from where it stopped (its link looked up afresh), then skipped with the reason in words after
 * [skipAfterFailureMs]; the next song is opened [prepareNextBeforeEndMs] before the end so it joins without a gap.
 */
class DesktopPlayer(
    private val opener: TrackOpener,
    output: AudioOutput = JavaSoundOutput(),
    initialVolume: Float = 1f,
    private val skipAfterFailureMs: Long = 1_500,
    private val prepareNextBeforeEndMs: Long = 20_000,
    private val restartAfterMs: Long = 3_000,
    private val tickMs: Long = 200,
    random: Random = Random.Default,
    /** Watch for the device stalling or changing and the computer sleeping (on for the real device). */
    watch: Boolean = output is JavaSoundOutput,
    /** The Playback and Sound & quality settings it follows, read again each tick (all off unless given). */
    private val prefs: () -> PlayerPrefs = { PlayerPrefs() },
    /** Songs' loudness for volume leveling: measured here as they play through, and YouTube's figures. */
    private val loudness: LoudnessStore = LoudnessStore(null),
    /** YouTube's loudness figure for a song (a network ask, made off the player's thread), or null. */
    private val youtubeLoudness: (Song) -> Float? = { null },
    /** The songs heard this session ("No repeats this session": a radio starts without them). */
    private val heard: SessionHeard? = null,
    /** A music video's song (a network ask, made on a loader thread), or null: "Songs instead of videos everywhere". */
    private val songForVideo: (Song) -> Song? = { null },
    /**
     * The headphone correction for this computer's sound (Settings → Sound & quality → Equalizer), read each tick:
     * the profile (null: none) and its strength.
     */
    private val correction: () -> Pair<com.prism.music.playback.EqProfile?, Float> = { null to 1f },
    /** Where a podcast episode picks up when it starts afresh (the phone's EpisodeProgress.positionOf); 0: the start. */
    private val resumeAt: (Song) -> Long = { 0L },
    /** The song scans ([SongScanner]): tempo, edges and keys for Crossfade, Automix and DJ mode; null: none. */
    private val scans: SongScans? = null,
    /** Mix it yourself's saved transitions ([TransitionBook]): a playlist's pairs play as the listener made them. */
    private val transitions: TransitionBook? = null,
    /** Sing is on (desktop.sing): each song plays whole, with no crossfade, as on the phone. */
    private val singing: () -> Boolean = { false },
    /** The network, to wait for it when a stream drops ([NetworkWait]); null: a song that fails is skipped. */
    private val network: PlayerNetwork? = null,
    /** How long it waits before each new try while the network is said to be there (shorter in tests). */
    private val onlineWaitsMs: List<Long> = NetworkWait.ONLINE_WAITS_MS,
    private val moveOnMs: Long = NetworkWait.MOVE_ON_MS,
) : PlayerController, Closeable {
    val engine = AudioEngine(output)
    /** Mix it yourself's parts, for its editor (desktop.ui.mix): where transitions are kept, the scans, the opener. */
    val transitionBook: TransitionBook? get() = transitions
    val songScans: SongScans? get() = scans
    val trackOpener: TrackOpener get() = opener
    /** The equalizer, headphone correction and Prism Spatial, on the mix (the phone's effects, [SoundEffects]). */
    val effects = SoundEffects(engine.rate).also { SoundEffects.attach(engine, it) }
    /**
     * The deck the current song is on. It moves to the other deck when a song comes in by a blend (the engine's [AudioEngine.lead]
     * follows once its sound is heard); the other deck holds a blend's incoming song before it, its outgoing one during it.
     */
    private var cur = 0
    private val deck get() = engine.decks[cur]
    private val spare get() = engine.decks[1 - cur]

    private val _state = MutableStateFlow(PlayerState(volume = initialVolume))
    override val state: StateFlow<PlayerState> = _state

    private val control = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "prism-player").apply { isDaemon = true } }
    private val loader = Executors.newFixedThreadPool(2) { r -> Thread(r, "prism-open").apply { isDaemon = true } }
    /** YouTube's loudness figures, asked beside the opening (a song never waits for one). */
    private val extras = Executors.newSingleThreadExecutor { r -> Thread(r, "prism-extras").apply { isDaemon = true } }
    private val ticker: ScheduledFuture<*>

    // Everything below is touched on the player's thread only (keyUid is read by positionNow too).
    private val queue = QueueModel(random)
    private val keyUid = ConcurrentHashMap<Long, Long>()
    private val keySeq = AtomicLong(1)
    @Volatile private var currentKey = -1L
    private var currentUid = -1L
    private var currentTrack: Track? = null
    private var token = 0L
    private var playWhenReady = false
    private var ended = false
    private var recovering = false
    private var failing: Long? = null
    private val retries = HashMap<Long, Int>()
    /**
     * Songs skipped for failing since sound last played: once it's the whole queue, it stops (repeat all would loop).
     * Starts again at 0 when the listener picks songs (a new queue, a skip, Next, Previous, a restore).
     */
    private var failuresInARow = 0
    /** Waiting for the network with the current song ([NetworkWait]), and how often it did while the network was said to be there. */
    private var netWait: NetworkWait? = null
    private var onlineWaits = 0
    /** Where the current song last failed: 5 s further on, its tries and waits start afresh. */
    private var lastFailMs = -1L
    /** [error] says the computer is offline: gone once a song opens. */
    private var offlineSaid = false
    private var positionMs = 0L
    private var durationMs = 0L
    private var format: String? = null
    private var error: String? = null
    /** [PlayerState.playKey]: one more for each new listen. */
    private var playKey = 0L

    /** The next song, opened ahead: joined gaplessly on the deck playing, or with [blend], crossfaded in from the other deck. */
    private class Prepared(val uid: Long, val key: Long, val blend: EndPlan? = null) { var track: Track? = null; var failed = false }

    /** "Blend when I skip": the song left plays on (on the other deck) while the chosen one loads, until it's heard. */
    private class SkipRun(val fromKey: Long, val toKey: Long, val fromDeck: Int, val song: Song)
    private var skipRun: SkipRun? = null
    /** No crossfade after song [Pair.first] as things stood [Pair.second] ms into it (the phone's Refusal, #432). */
    private var refusal: Refusal? = null
    /** No crossfade after song [uid] as things stood [atMs] into it, with [nextUid] up next (the phone's Refusal, #432). */
    private class Refusal(val uid: Long, val atMs: Long, val nextUid: Long?)

    /**
     * Blends wait (the phone's maySkipBlend and mayBlend): while casting (the speaker plays, this player is the silent
     * clock: a blend here would cut the speaker's song short) and while singing along (each song whole, its voice out).
     */
    private val blendsHeld: Boolean get() = engine.silent || runCatching { singing() }.getOrDefault(false)
    /** Why the last two songs didn't blend (null once one does). */
    private var mixWhy: MixWhy? = null
    /** The blend planned into the next song: where it starts in the song playing. */
    private var blendAtMs = -1L
    /** Automix's moves as heard, oldest first (the phone's recentMoves): no effect a third time running. */
    private val recentMoves = ArrayList<com.prism.music.playback.Move>()
    /** The blend being heard (or armed): its plan, the deck coming in and that song's own speed, to go back to after it. */
    private var blendPlan: EndPlan? = null
    private var blendSpeed = 1.0
    private var prepared: Prepared? = null

    // Settings: the ones last applied, and the queue's source (Keep shuffle on, Played songs, Albums as they are).
    /** Read on the deck's thread too (what skip silence does to each song). */
    @Volatile private var applied = PlayerPrefs()
    private var source = QueueSource.NONE

    // Smart Shuffle (the phone's PlaybackService.smartAhead): turned on per queue, its picks from [smartSource].
    private var smart = false
    /** Recommendations ready to slip in, for [smartPoolFor] (the queue they were found for). */
    private val smartPool = ArrayDeque<Song>()
    private var smartPoolFor: QueueSource? = null
    private var smartAsking = false
    /** The song (uid) whose places were last looked at: each song playing looks once, so it never asks in a loop. */
    private var smartLookedAt = -1L
    /** Smart Shuffle asks for recommendations here (a radio of a song can take a few seconds), not on the player's thread. */
    private val smartThread = Executors.newSingleThreadExecutor { r -> Thread(r, "prism-smart").apply { isDaemon = true } }
    /** Where Smart Shuffle's recommendations come from (Made for you sets it once it's up); none: it adds nothing. */
    @Volatile var smartSource: SmartSource? = null
    /** Each key's song (read on the deck's thread: skip silence asks what a song is, and how long). */
    private val keySong = ConcurrentHashMap<Long, Song>()
    /** The song a deck's [key] is (a [SongStage] asks: Sing), or null. Any thread. */
    fun songOfKey(key: Long): Song? = keySong[key]
    private val keyLengthUs = ConcurrentHashMap<Long, Long>()
    /** The speed the current song plays at. */
    private var speedNow = 1.0
    /** Each key's leveling gain (dB), as last set. */
    private val keyGainDb = HashMap<Long, Float>()

    /** Each music video's song as looked up (null: it has none), so a video is asked about once. */
    private val videoSongs = ConcurrentHashMap<String, java.util.Optional<Song>>()

    // Fade on pause, the sleep timer, pause on mute.
    private var fadeToken = 0L
    private var pausedByMute = false
    @Volatile private var sleepAt = 0L
    private var sleepFuture: ScheduledFuture<*>? = null
    /** The sleep timer's fade is under way (the sound is going down for it). */
    private var sleepFading = false
    /** The sleep timer's "End of song": pause when the song playing ends (the phone's pauseAtEndOfMediaItems). */
    @Volatile private var sleepEndOfSong = false

    // Metrics
    @Volatile private var startNs = 0L
    @Volatile private var seekNs = 0L
    @Volatile private var firstSoundMs: Double? = null
    @Volatile private var seekMs: Double? = null

    /** The last lines of what the player did, for a diagnostics log. */
    val log = java.util.concurrent.ConcurrentLinkedDeque<String>()
    private fun diag(line: String) {
        log.addLast("${java.time.LocalTime.now().withNano(0)} $line")
        while (log.size > 300) log.pollFirst()
        if (System.getProperty("prism.playerLog") != null) System.err.println("player: $line")
    }

    private val watcher = if (watch) OutputWatch(engine, ::diag) else null

    init {
        engine.volume = initialVolume
        applied = prefs()
        applyEffects(applied)
        for (d in engine.decks) {
            d.trim.kindOf = { key -> keySong[key]?.let { applied.silenceOf(it) } ?: SilenceTrim.Kind.NONE }
            d.trim.lengthUsOf = { key -> keyLengthUs[key] ?: 0L }
            d.setSilence(applied.silenceOn)
        }
        engine.listener = object : EngineListener {
            override fun onOutputReopened(reason: String, at: Pair<Long, Double>?) = post { outputReopened(reason, at) }
            override fun onUnderrun(at: Pair<Long, Double>?) = post {
                lastUnderrunNs = System.nanoTime()
                diag("sound ran out at ${at?.let { (it.second / 1000).toLong() }} ms (ready ${deck.readyFrames} frames)")
            }
            override fun onOutputFailed(error: Exception) = post {
                this@DesktopPlayer.error = tr(R.string.d_override_sound_output_not_responding); diag("sound output: ${error.message}"); publish()
            }
            override fun onBlendStarted(fromKey: Long, toKey: Long, toDeck: Int, lateFrames: Long) = post { blendStarted(fromKey, toKey, toDeck, lateFrames) }
            override fun onBlendEnded(fromDeck: Int, fromKey: Long) = post { blendEnded(fromDeck, fromKey) }
            override fun onBlendDropped(fromKey: Long, toKey: Long) = post { blendDropped(fromKey, toKey) }
        }
        val deckListener = object : DeckListener {
            override fun onNextTaken(deck: Deck, key: Long) = post { diag("decoding the next song (key $key)") }
            override fun onDecodeError(deck: Deck, key: Long, error: Exception, decodedUs: Long) = post { decodeFailed(deck, key, error, decodedUs) }
            override fun onMeasured(deck: Deck, key: Long, loudness: Measured) {
                val song = keySong[key] ?: return
                if (song.isLive || song.id.isBlank()) return
                this@DesktopPlayer.loudness.putMeasured(song.id, loudness)
                post { diag("measured ${song.id}: %.1f LUFS, peak %s dBFS".format(loudness.lufs, loudness.peakDb?.let { "%.1f".format(it) } ?: "?")) }
            }
        }
        engine.decks.forEach { it.listener = deckListener }
        ticker = control.scheduleWithFixedDelay({ runCatching { tick() }.onFailure { diag("tick: $it") } }, tickMs, tickMs, TimeUnit.MILLISECONDS)
    }

    private fun post(block: () -> Unit) {
        if (control.isShutdown) return
        control.execute { runCatching(block).onFailure { diag("error: $it") } }
    }

    // ---------------------------------------------------------------- PlayerController

    override fun playQueue(songs: List<Song>, startIndex: Int, startMs: Long) = post { newQueue { startList(songs, startIndex, startMs, QueueSource.NONE, asked = false) } }

    // Mac port: the last queue back, paused, only when nothing was started meanwhile (a link or file opened at launch).
    override fun restoreQueue(songs: List<Song>, index: Int, startMs: Long) = post {
        if (songs.isEmpty() || queue.current != null) return@post
        source = QueueSource.NONE
        queue.set(songs, index.coerceIn(0, songs.lastIndex), false)
        startCurrent(startMs.coerceAtLeast(0), play = false)
    }

    override fun playList(songs: List<Song>, startIndex: Int, source: QueueSource, shuffle: Boolean) =
        post { newQueue { startList(songs, startIndex, 0, source, asked = shuffle) } }

    /** A new queue: with "Blend when I skip" the music playing fades out over 200 ms first (the phone's). */
    private fun newQueue(start: () -> Unit) {
        val mix = freshPrefs().mix
        if (mix.skipBlend && queue.current != null && !blendsHeld) fadeOutThen(start) else start()
    }

    override fun playTapped(songs: List<Song>, index: Int, source: QueueSource) = post {
        val pr = freshPrefs()
        val song = songs.getOrNull(index)
        // Nothing playing: there's no queue to keep, so the list plays as it always did.
        if (song == null || pr.tapSong != TapSong.KEEPS_THE_QUEUE || queue.current == null) {
            // I96: with "Keep the order", a song already played of the list playing shuffled just plays again.
            val played = song?.let { playedAgain(it, source, pr) }
            if (played != null) skipToLocked(played) else newQueue { startList(songs, index, 0, source, asked = false) }
            return@post
        }
        val allowed = playable(listOf(song), pr) ?: return@post
        if (queue.current?.song?.id == song.id) { if (!playWhenReady) playLocked(); return@post }
        // "Plays it now, keeps your queue": it goes next, and plays.
        queue.insertNext(allowed)
        queue.nextIndex(auto = false)?.let { skipToLocked(it) }
    }

    override fun playNext(songs: List<Song>) = post {
        val allowed = playable(songs, freshPrefs()) ?: return@post
        val wasEmpty = queue.current == null
        if (wasEmpty) failuresInARow = 0
        queue.insertNext(allowed)
        if (wasEmpty && queue.current != null) startCurrent(0, play = true) else { refreshNext(); publish() }
    }

    override fun addToQueue(songs: List<Song>) = post {
        val pr = freshPrefs()
        val allowed = playable(songs, pr) ?: return@post
        val wasEmpty = queue.current == null
        if (wasEmpty) failuresInARow = 0
        if (pr.addToQueue == AddToQueue.NEXT_IN_ORDER) queue.addInOrder(allowed) else queue.add(allowed)
        if (wasEmpty && queue.current != null) startCurrent(0, play = true) else { refreshNext(); publish() }
    }

    override fun addAutoplay(songs: List<Song>) = post {
        val wasEmpty = queue.current == null
        queue.addAutoplay(songs)
        if (wasEmpty && queue.current != null) startCurrent(0, play = true) else { refreshNext(); publish() }
    }

    override fun removeAt(index: Int) = post {
        when (queue.removeAt(index)) {
            QueueModel.Removed.NOT_PLAYING -> { refreshNext(); publish() }
            QueueModel.Removed.PLAYING_MOVED_ON -> { failuresInARow = 0; startCurrent(0, play = playWhenReady) }
            QueueModel.Removed.PLAYING_WAS_LAST -> if (queue.current == null) stopAll() else startCurrent(0, play = false)
        }
    }

    override fun move(from: Int, to: Int) = post { queue.move(from, to); refreshNext(); publish() }

    override fun skipTo(index: Int) = post { skipToLocked(index) }

    override fun play() = post { playLocked() }

    override fun pause() = post {
        playWhenReady = false
        pausedByMute = false
        pauseSound(prefs().pauseFade)
        publish()
    }

    override fun next() = post {
        val i = queue.nextIndex(auto = false) ?: return@post
        val from = queue.current
        queue.moveTo(i)
        failuresInARow = 0
        startSkipped(from)
    }

    override fun previous() = post {
        val pos = positionNowLocked()
        val before = queue.previousIndex()
        if (pos > restartAfterMs || before == null) seekLocked(0)
        else { val from = queue.current; queue.moveTo(before); failuresInARow = 0; startSkipped(from) }
    }

    /**
     * The queue moved on by a skip (Next, Previous, a click in the queue) from [from]: "Blend when I skip" (the phone's
     * SkipFadeRules.choose) blends into the chosen song, Performance mode fades out over 200 ms and cuts; otherwise, and
     * for a second skip during one (it cuts to the newest), as before.
     */
    private fun startSkipped(from: QueueEntry?) {
        val to = queue.current ?: return
        val mix = freshPrefs().mix
        val ask = com.prism.music.playback.SkipAsk(
            on = mix.skipBlend, underWay = skipRun != null, mixHeard = engine.blendHeard,
            playing = playWhenReady && engine.isPlaying && currentTrack != null, sameSong = from?.uid == to.uid,
            allowed = from != null && MixRules.maySkipBlend(from.song, to.song) && !blendsHeld, light = mix.light,
        )
        // Casting or singing: a plain skip (no blend, and no fade-out either).
        if (blendsHeld) { startCurrent(0, play = playWhenReady); return }
        when (com.prism.music.playback.SkipFadeRules.choose(ask)) {
            com.prism.music.playback.SkipChoice.BLEND -> startCurrent(0, play = true, blendIn = true)
            com.prism.music.playback.SkipChoice.FADE_OUT -> fadeOutThen { startCurrent(0, play = playWhenReady) }
            else -> startCurrent(0, play = playWhenReady)
        }
    }

    /**
     * A short fade-out (the phone's FADE_OUT_MS, 200 ms) before [then]: a skip in Performance mode, a new queue with "Blend
     * when I skip". Another command meanwhile ([fadeToken]) takes over.
     */
    private fun fadeOutThen(then: () -> Unit) {
        if (!playWhenReady || !engine.isPlaying) { then(); return }
        val t = ++fadeToken
        engine.fadeTo(0f, com.prism.music.playback.SkipFadeRules.FADE_OUT_MS, squared = false)
        val heardAfter = com.prism.music.playback.SkipFadeRules.FADE_OUT_MS + engine.outputLatencyMs().toLong()
        control.schedule({ runCatching { if (fadeToken == t) then() } }, heardAfter, TimeUnit.MILLISECONDS)
    }

    override fun seekTo(ms: Long) = post { seekLocked(ms) }

    override fun reloadCurrent(expectedSongId: String?) = post {
        val cur = queue.current ?: return@post
        if (expectedSongId != null && cur.song.id != expectedSongId) return@post
        cancelPrepared()
        startCurrent(positionNowLocked(), play = playWhenReady, newPlay = false)
    }

    override fun setCastSilent(on: Boolean) { engine.silent = on }

    override fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        val was = engine.volume
        engine.volume = v
        post {
            // "Volume at zero pauses" (the phone's pause_on_mute, for the player's own volume): turning it down to
            // nothing pauses, turning it back up plays on, but only when it was the mute that paused it.
            if (prefs().pauseOnMute) when (muteStep(was, v, playWhenReady, pausedByMute)) {
                MuteStep.PAUSE -> {
                    playWhenReady = false
                    pausedByMute = true
                    pauseSound(fade = false)
                    diag("paused: the volume went to 0")
                }
                MuteStep.PLAY -> {
                    pausedByMute = false
                    if (queue.current != null) { playLocked(); diag("playing on: the volume came back") }
                }
                MuteStep.FORGET -> pausedByMute = false
                MuteStep.NONE -> {}
            }
            publish()
        }
    }

    override fun setDjMode(on: Boolean) = post {
        if (djOn == on) return@post
        djOn = on
        djLead = null
        djLookedAt = -1
        diag("DJ mode ${if (on) "on" else "off"}")
        if (on) {
            // A DJ set is in order: shuffle goes off (the phone's).
            smartOff()
            queue.setShuffle(false)
            djLook()
        }
        // The next song is got ready again: it blends now (or no longer has to).
        cancelPrepared()
        refreshNext(); publish()
    }

    /** A song's scan came in ([SongScanner.onScanned]): DJ mode may order it in now. */
    fun scanLanded() = post {
        if (!djOn) return@post
        djResequence()
        publish()
    }

    /** DJ mode: the playing song and those ahead asked to be scanned, and put in order as far as they're known. */
    private fun djLook() {
        djLookedAt = currentUid
        val i = queue.index
        if (i < 0) return
        val ahead = queue.entries.drop(i + 1).take(DjSet.WINDOW + 2).map { it.song }
        runCatching { scans?.want(listOfNotNull(queue.current?.song) + ahead, false) }
        djResequence()
    }

    private fun djResequence() {
        val sc = scans ?: return
        if (queue.shuffle) return
        val (base, desired) = DjSet.resequence(queue.entries, queue.index, sc, applied.djFlow, djLead) ?: return
        queue.reorder(base, desired)
        diag("DJ mode: ${desired.size} songs ahead put in order")
    }

    /** Shuffle with DJ mode on (#374): a new set, another song next. */
    private fun djNewSet() {
        val sc = scans ?: return
        val (base, desired) = DjSet.newSet(queue.entries, queue.index, sc, applied.djFlow, java.util.Random()) ?: return
        queue.reorder(base, desired)
        djLead = queue.entries[base].uid
        diag("DJ mode: a new set, ${queue.entries[base].song.id} next")
        cancelPrepared()
        refreshNext()
    }

    /** Crossfade's settings as they work now: DJ mode blends, beat-matched, at a worked-out length unless one is set (DjBlend). */
    private fun mixNow(): MixSettings {
        val m = applied.mix
        if (!djOn) return m
        return m.copy(on = true, auto = com.prism.music.playback.DjBlend.automatic(m.on, m.auto, true), beatMatch = true)
    }

    /** How far DJ mode has got reading the songs ahead (the phone's DjProgress), for the queue's line. */
    private fun djProgress(): com.prism.music.playback.DjProgress? {
        if (!djOn) return null
        val sc = scans ?: return com.prism.music.playback.DjProgress(0, 0, 0)
        val i = queue.index
        val songs = (listOfNotNull(queue.current?.song) + queue.entries.drop(i + 1).take(DjSet.WINDOW + 1).map { it.song })
            .filter { !it.isLive && !it.isEpisode }.distinctBy { it.id }
        val looked = songs.count { runCatching { sc.scanned(it.id) }.getOrDefault(false) }
        val keyed = songs.count { runCatching { sc.key(it.id) }.getOrNull() != null }
        return com.prism.music.playback.DjProgress(looked, songs.size, keyed)
    }

    override fun setShuffle(on: Boolean) = post {
        if (on && djOn) { djNewSet(); publish(); return@post }
        if (!on) smartOff()
        queue.setShuffle(on)
        refreshNext(); publish()
    }

    /** Shuffle's button, as the phone's toggleShuffle: off → shuffle → Smart Shuffle (where allowed) → off. */
    override fun toggleShuffle() = post {
        if (djOn) { djNewSet(); publish(); return@post }
        val pr = freshPrefs()
        when (nextShuffle(shuffleMode(), pr.shuffleButton, source.smartAllowed)) {
            ShuffleMode.SHUFFLE -> { smartOff(); queue.setShuffle(true) }
            ShuffleMode.SMART -> { smart = true; smartLookedAt = -1; smartAhead() }
            ShuffleMode.OFF -> { smartOff(); queue.setShuffle(false) }
        }
        refreshNext(); publish()
    }

    private fun shuffleMode(): ShuffleMode = when { !queue.shuffle -> ShuffleMode.OFF; smart -> ShuffleMode.SMART; else -> ShuffleMode.SHUFFLE }

    /** Smart Shuffle off: its picks still to come leave the queue (the one playing stays). */
    private fun smartOff() {
        smart = false
        queue.dropSmart()
    }

    /**
     * Smart Shuffle's picks for the songs coming up ([QueueModel.smartAnchors]): from the pool, which is filled from
     * [smartSource] off the player's thread when it runs short (the picks go in when they come).
     */
    private fun smartAhead() {
        val cur = queue.current ?: return
        smartLookedAt = cur.uid
        if (!smart || !queue.shuffle || !source.smartAllowed) return
        val anchors = queue.smartAnchors()
        if (anchors.isEmpty()) return
        if (smartPoolFor !== source) { smartPool.clear(); smartPoolFor = source }
        if (smartPool.size < anchors.size) fillSmartPool()
        var added = false
        // Highest index first, so the other places' indices stay put.
        for (a in anchors.sortedDescending()) {
            val song = smartPool.removeFirstOrNull() ?: break
            queue.insertSmart(a, song)
            added = true
        }
        if (added) { refreshNext(); publish() }
    }

    /** More recommendations, from the queue's own songs; less what's queued or already waiting, and what may not play. */
    private fun fillSmartPool() {
        val from = smartSource ?: return
        if (smartAsking) return
        smartAsking = true
        val forSource = source
        val own = queue.entries.filter { !it.smart }.map { it.song }.filter { !it.isEpisode && !it.isLive && it.id.isNotBlank() }
        val exclude = queue.entries.mapTo(HashSet()) { it.song.id } + smartPool.map { it.id }
        smartThread.execute {
            val got = runCatching { from.more(own, exclude) }.onFailure { diag("smart shuffle: $it") }.getOrDefault(emptyList())
            post {
                smartAsking = false
                if (forSource !== source || !smart) return@post
                val pr = prefs()
                val have = queue.entries.mapTo(HashSet()) { it.song.id } + smartPool.map { it.id }
                val before = smartPool.size
                got.filter { it.id !in have && !it.isLive && ExplicitFilter.plays(pr.explicit, it) }.distinctBy { it.id }.forEach { smartPool += it }
                // Only when it found something: an answer with nothing new doesn't ask again for this song.
                if (smartPool.size > before) smartAhead()
            }
        }
    }

    /**
     * The sleep timer: in [minutes] (0 or less: off) the music pauses, fading out over the last seconds first as
     * Settings → Playback's "Sleep timer fade" says.
     */
    override fun setSleepTimer(minutes: Int) = sleepAfterMs(minutes * 60_000L)

    /** [setSleepTimer] in milliseconds (tests). */
    fun sleepAfterMs(ms: Long) = post {
        cancelSleepTimer()
        sleepEndOfSong = false
        if (ms <= 0) { publish(); return@post }
        val at = System.currentTimeMillis() + ms
        sleepAt = at
        val fadeMs = prefs().sleepFadeSeconds * 1000L
        sleepFuture = control.schedule({ runCatching { sleepFade(at) } }, (ms - fadeMs).coerceAtLeast(0), TimeUnit.MILLISECONDS)
        publish()
    }

    /**
     * "End of song" (the phone's): the music pauses when the song playing ends, at the next song's start, so Play goes
     * on from there. The next song isn't joined on gaplessly meanwhile. Turning it on ends a timer set in minutes.
     */
    override fun setSleepEndOfSong(on: Boolean) = post {
        if (on) cancelSleepTimer()
        sleepEndOfSong = on
        // A next song already on the deck would be joined without an end: it is let go, and opened afresh after the pause.
        if (on) cancelPrepared() else refreshNext()
        publish()
    }

    /** No timer in minutes any more: one fading out brings the sound back up. */
    private fun cancelSleepTimer() {
        sleepFuture?.cancel(false)
        sleepFuture = null
        sleepAt = 0
        if (sleepFading) {
            sleepFading = false
            fadeToken++
            if (playWhenReady) engine.fadeTo(1f, PAUSE_FADE_MS)
        }
    }

    override fun setRepeat(mode: RepeatMode) = post { queue.repeat = mode; refreshNext(); publish() }

    override fun positionNow(): Long {
        val p = engine.position() ?: return _state.value.positionMs
        return if (p.first == currentKey) (p.second / 1000).toLong() else _state.value.positionMs
    }

    // ---------------------------------------------------------------- extras

    /** What to save to pick up where the listener left off. */
    @Volatile var resumeInfo: ResumeInfo? = null; private set

    /** Puts a saved queue back, at its position, without playing. */
    fun restore(info: ResumeInfo) = post {
        queue.restore(info.songs, info.index, info.shuffle, info.order)
        source = QueueSource.NONE
        smart = false
        queue.repeat = info.repeat
        failuresInARow = 0
        engine.volume = info.volume.coerceIn(0f, 1f)
        if (queue.current == null) stopAll() else startCurrent(info.positionMs, play = false)
    }

    fun stats() = PlayerStats(
        timeToFirstSoundMs = firstSoundMs,
        lastSeekMs = seekMs,
        outputLatencyMs = engine.outputLatencyMs(),
        framesRendered = engine.framesRendered,
        underruns = engine.underruns,
        outputReopens = engine.reopens,
    )

    /** Opens the sound device again (a "sound output" button; the watch does it by itself when the device goes). */
    fun reopenOutput() { engine.dropOutput(); post { if (playWhenReady) engine.play() } }

    override fun upcoming(n: Int): List<Song> {
        if (n <= 0) return emptyList()
        val read = { queue.ahead().take(n).map { queue.entries[it].song } }
        return if (Thread.currentThread().name == "prism-player") read() else runCatching { callOnPlayer(read) }.getOrDefault(emptyList())
    }

    /** The play order as queue indices (tests). */
    fun playOrder(): List<Int> = callOnPlayer { queue.playOrder() }

    /** Runs [block] on the player's thread and waits for it (tests, and saving). */
    fun <T> callOnPlayer(block: () -> T): T = control.submit<T> { block() }.get(10, TimeUnit.SECONDS)

    override fun close() {
        // The song scan made for this player (createPlayerController's) stops with it.
        (scans as? Closeable)?.let { runCatching { it.close() } }
        watcher?.close()
        ticker.cancel(false)
        runCatching { control.submit { currentTrack = null; prepared = null }.get(2, TimeUnit.SECONDS) }
        control.shutdownNow()
        loader.shutdownNow()
        extras.shutdownNow()
        smartThread.shutdownNow()
        engine.close()
    }

    // ---------------------------------------------------------------- on the player's thread

    /** A song is being opened for [startCurrent]. */
    @Volatile private var opening = false
    @Volatile private var lastUnderrunNs = 0L
    /** DJ mode ([setDjMode]); a new set's first song ([djNewSet]), which keeps its place; the song it last looked ahead from. */
    private var djOn = false
    private var djLead: Long? = null
    private var djLookedAt = -1L

    /** The song asked to be scanned with its next ([SongScans.want]), by queue entry. */
    private var scanAskedFor = -1L

    /**
     * The listener is waiting on the player now (the phone's scans step aside for this, MixTempo.ease): a song is opening,
     * or the sound ran dry in the last 4 s. Read from the song scan's thread.
     */
    val busy: Boolean get() = opening || lastUnderrunNs != 0L && System.nanoTime() - lastUnderrunNs < 4_000_000_000L

    private fun newKey(uid: Long): Long = keySeq.getAndIncrement().also { key ->
        keyUid[key] = uid
        queue.entries.getOrNull(queue.indexOf(uid))?.song?.let { s ->
            keySong[key] = s
            if (s.durationSec > 0) keyLengthUs[key] = s.durationSec * 1_000_000L
        }
    }

    private fun playLocked() {
        if (queue.current == null) return
        playWhenReady = true
        when {
            ended -> { ended = false; startCurrent(0, play = true) }
            // Stopped after a song failed (or before one opened): Play opens it again where it stood, afresh.
            currentTrack == null && !opening -> { retries.clear(); lastFailMs = -1; failuresInARow = 0; startCurrent(positionMs, play = true, newPlay = false) }
            else -> resumeSound(prefs().pauseFade)
        }
        publish()
    }

    /**
     * "Songs instead of videos everywhere" (the phone's songFor and songForNextVideo): a music video plays as its song,
     * looked up as it comes up; one with no song plays as it is. On a loader thread.
     */
    private fun asSong(song: Song, everywhere: Boolean): Song {
        if (!everywhere || !song.isVideo || song.isLive || song.isEpisode || song.isLocal) return song
        val found = videoSongs.getOrPut(song.id) { java.util.Optional.ofNullable(runCatching { songForVideo(song) }.getOrNull()?.takeIf { !it.isVideo }) }
        return found.orElse(song)
    }

    /** [uid]'s video gave way to its song [song]: the queue shows it and the key is it. */
    private fun swapped(uid: Long, key: Long, song: Song) {
        queue.replaceSong(uid, song)
        keySong[key] = song
        if (song.durationSec > 0 && !keyLengthUs.containsKey(key)) keyLengthUs[key] = song.durationSec * 1_000_000L
        diag("playing the song ${song.id} for its video")
        publish()
    }

    private fun forgetKeysBut(vararg keep: Long?) {
        val k = keep.filterNotNull().toSet()
        keySong.keys.retainAll(k); keyLengthUs.keys.retainAll(k); keyGainDb.keys.retainAll(k)
        engine.keepSongGains(k)
    }

    /** Sends sound again: faded in from where the fade stands with [fade] (fade on pause and play), else at once. */
    private fun resumeSound(fade: Boolean) {
        fadeToken++
        if (fade) {
            if (!engine.isPlaying) engine.fadeTo(0f, 0)
            engine.play()
            engine.fadeTo(1f, PAUSE_FADE_MS)
        } else {
            engine.fadeTo(1f, 0)
            engine.play()
        }
    }

    /**
     * Stops the sound: with [fade] (fade on pause and play, the phone's quarter of a second), it fades out first and
     * stops once that has been heard; a play meanwhile takes it back up from there.
     */
    private fun pauseSound(fade: Boolean, fadeMs: Long = PAUSE_FADE_MS) {
        val t = ++fadeToken
        if (!fade || !engine.isPlaying) { engine.pause(); return }
        engine.fadeTo(0f, fadeMs)
        val heardAfter = fadeMs + engine.outputLatencyMs().toLong()
        control.schedule({ runCatching { if (fadeToken == t && !playWhenReady) engine.pause() } }, heardAfter, TimeUnit.MILLISECONDS)
    }

    /** The sleep timer's end: the fade over its last seconds, then the pause. */
    private fun sleepFade(at: Long) {
        if (sleepAt != at) return
        val fadeMs = prefs().sleepFadeSeconds * 1000L
        if (fadeMs <= 0 || !playWhenReady) { sleepNow(at); return }
        val t = ++fadeToken
        sleepFading = true
        engine.fadeTo(0f, fadeMs)
        diag("sleep timer: fading out over ${fadeMs / 1000} s")
        sleepFuture = control.schedule({ runCatching { if (fadeToken == t) sleepNow(at) else if (sleepAt == at) { sleepAt = 0; sleepFading = false; publish() } } },
            fadeMs + engine.outputLatencyMs().toLong(), TimeUnit.MILLISECONDS)
    }

    private fun sleepNow(at: Long) {
        if (sleepAt != at) return
        sleepAt = 0
        sleepFuture = null
        sleepFading = false
        if (playWhenReady) {
            playWhenReady = false
            pausedByMute = false
            fadeToken++
            engine.pause()
            diag("sleep timer: paused")
        }
        publish()
    }

    private fun skipToLocked(index: Int) {
        if (index !in 0 until queue.size) return
        val pr = prefs()
        val from = queue.current
        val wasPlaying = playWhenReady
        queue.skipTo(index, tapSkips = pr.queueTapSkips, playedNewShuffle = pr.playedTap == PlayedTap.NEW_SHUFFLE,
            carryQueued = pr.addToQueue == AddToQueue.NEXT_IN_ORDER)
        failuresInARow = 0
        // A click on a song plays it: blended in only while music plays (from a pause it just starts).
        if (wasPlaying) startSkipped(from) else startCurrent(0, play = true)
    }

    /**
     * A new queue from a list: the phone's playQueue. "No repeats this session" leaves what's been heard out of a radio's
     * start; the explicit filter leaves explicit songs out (saying so); the shuffle carries on from the last list with
     * "Keep shuffle on" (a list, not a single song or a radio), or is its own Shuffle ([asked]).
     */
    private fun startList(listed: List<Song>, startIndex: Int, startMs: Long, source: QueueSource, asked: Boolean) {
        val pr = freshPrefs()
        // DJ mode is for the queue it was turned on in.
        djOn = false; djLead = null
        var songs = listed
        var start = startIndex
        if (songs.isEmpty()) { queue.set(songs, 0); this.source = source; stopAll(); return }
        if (source.kind == QueueSource.Kind.RADIO && pr.noRepeats) heard?.radioStart(songs, start)?.let { (k, at) -> songs = k; start = at }
        var note: String? = null
        if (pr.explicit != ExplicitContent.SHOW && songs.any { it.explicit }) {
            val (kept, at) = ExplicitFilter.queue(pr.explicit, songs, start) ?: run { error = tr(R.string.explicit_none_left); publish(); return }
            if (!asked && songs.getOrNull(start)?.explicit == true) note = tr(R.string.explicit_skipped)
            songs = kept; start = at
        }
        val mode = carryShuffleMode(
            shuffleMode(), pr.keepShuffle || source.sameList(this.source), startKind(source, songs, start), asked, pr.shuffleButton, source.smartAllowed,
        )
        val shuffled = mode != ShuffleMode.OFF
        if (asked) start = songs.indices.random()
        this.source = source
        // A new queue starts as plain shuffle (or none); Smart Shuffle carries over only with "Keep shuffle on".
        smart = mode == ShuffleMode.SMART
        smartLookedAt = -1
        failuresInARow = 0
        queue.set(songs, start, shuffled)
        if (note != null) error = note
        if (queue.current == null) stopAll() else startCurrent(startMs, play = true)
    }

    /** I96: the queue index of [song] among the songs already played, when a click on it keeps the shuffled order. */
    private fun playedAgain(song: Song, source: QueueSource, pr: PlayerPrefs): Int? {
        if (pr.playedTap != PlayedTap.KEEP_ORDER || !queue.shuffle || !this.source.sameList(source)) return null
        return queue.playedIndexOf(song.id)
    }

    /** #216: [songs] without the explicit ones when the filter is on (saying so); null, having said so, when none is left. */
    private fun playable(songs: List<Song>, pr: PlayerPrefs): List<Song>? {
        val avail = songs.filter { !it.unavailable }.ifEmpty { songs }
        val kept = avail.filter { ExplicitFilter.plays(pr.explicit, it) }
        if (kept.isEmpty()) { error = tr(R.string.explicit_none_left); publish(); return null }
        if (kept.size < avail.size) error = tr(R.string.explicit_skipped)
        return kept
    }

    /** Puts the settings for [song] on the deck (before it loads: a load starts the chain afresh). */
    private fun chainFor(song: Song) {
        chainFor(deck, song)
        speedNow = applied.speedOf(song).first
    }

    /** [song]'s speed, pitch and skip silence on deck [d] (before it loads). */
    private fun chainFor(d: Deck, song: Song) {
        val (speed, pitch) = applied.speedOf(song)
        d.setSpeedPitch(speed, pitch)
        d.setSilence(applied.silenceOn)
    }

    /** Settings changed: what changes the sound now is put on it (speed, pitch, silence: from where it is). */
    private fun settingsChanged(old: PlayerPrefs, now: PlayerPrefs) {
        applied = now
        if (old.eq != now.eq || old.spatial != now.spatial || old.spatialAmount != now.spatialAmount) applyEffects(now)
        val song = queue.current?.song
        val chain = old.speedOf(song) != now.speedOf(song) || old.silenceOn != now.silenceOn || old.skipSilence != now.skipSilence ||
            old.skipSilenceEpisodes != now.skipSilenceEpisodes
        if (chain) {
            diag("speed ${now.speedOf(song)}, skip silence ${now.skipSilence}/${now.skipSilenceEpisodes}")
            // The next song was got ready for the old settings.
            cancelPrepared()
            if (song != null) {
                chainFor(song)
                if (currentTrack != null && deck.currentKey == currentKey) seekLocked(positionNowLocked())
            }
        }
        // Crossfade's settings: the next song is got ready again for them (a blend being heard plays on as it is).
        val m0 = old.mix; val m1 = now.mix
        if (m0.copy(skipBlend = false, light = false) != m1.copy(skipBlend = false, light = false)) {
            diag("crossfade ${if (m1.on) "on" else "off"}${if (m1.on) (if (m1.automixOn) ", Automix" else if (m1.auto) ", automatic" else ", ${m1.seconds} s") else ""}")
            refusal = null
            cancelPrepared()
        }
        if (old.normalize != now.normalize || old.normalizeTarget != now.normalizeTarget || old.normalizeAlbums != now.normalizeAlbums) {
            if (currentKey >= 0) applyLevel(currentKey, midSong = true)
            prepared?.let { applyLevel(it.key, midSong = false) }
        }
    }

    /**
     * Volume leveling for [key] (its song): the phone's normalizationGain. [midSong]: once the song is under way, a
     * change eases in over two seconds, and one under 1.5 dB isn't made at all.
     */
    private fun applyLevel(key: Long, midSong: Boolean) {
        val song = keySong[key] ?: return
        val pr = applied
        val album = if (pr.normalizeAlbums && source.kind == QueueSource.Kind.ALBUM) song.album?.id?.let { id ->
            Leveling.album(queue.entries.map { it.song }.filter { it.album?.id == id }.map { loudness.measured(it.id) })
        } else null
        val db = Leveling.gainDb(pr.normalize, pr.normalizeTarget.toFloat(), loudness.measured(song.id), loudness.youtube(song.id), album)
        val underWay = midSong && key == currentKey && playWhenReady && positionNowLocked() > 400
        val was = keyGainDb[key]
        if (underWay && was != null && kotlin.math.abs(db - was) < MIN_MIDSONG_CHANGE_DB) return
        keyGainDb[key] = db
        engine.setSongGain(key, db, if (underWay) 2f else 0.1f)
        if (db != was) diag("leveling ${song.id}: %.1f dB".format(db))
    }

    /** Asks YouTube's loudness figure for [key]'s song when leveling needs one; it's put on while the song is still starting. */
    private fun askLoudness(key: Long) {
        val song = keySong[key] ?: return
        if (!applied.normalize || song.isLive || song.id.isBlank() || loudness.measured(song.id) != null || loudness.youtube(song.id) != null) return
        extras.execute {
            val db = runCatching { youtubeLoudness(song) }.getOrNull() ?: return@execute
            loudness.putYouTube(song.id, db)
            post {
                // A song well under way keeps its level (the phone's SETTLE_MS).
                if (key == currentKey && positionNowLocked() > SETTLE_MS) return@post
                if (key == currentKey || key == prepared?.key) applyLevel(key, midSong = key == currentKey)
            }
        }
    }

    /**
     * Starts the queue's current song at [asked] ms (the old sound stops at once). [newPlay] false: the same listen goes on
     * (a retry, a seek that had to open the song again, the output reopening), unless it is another song.
     */
    private fun startCurrent(asked: Long, play: Boolean, newPlay: Boolean = true, blendIn: Boolean = false) {
        val e = queue.current ?: return stopAll()
        if (blendIn) return startBlended(e)
        // An episode started afresh picks up where it was left (the phone does the same as it comes up).
        val startMs = if (newPlay && asked == 0L && e.song.isEpisode) runCatching { resumeAt(e.song) }.getOrDefault(0L).coerceAtLeast(0) else asked
        val myToken = ++token
        if (newPlay || e.uid != currentUid) { playKey++; heard?.note(e.song) }
        if (e.uid != currentUid) { retries.clear(); lastFailMs = -1 }
        failing = null; ended = false; recovering = false; netWait = null
        playWhenReady = play
        val key = newKey(e.uid)
        // Next pressed (or the song ended) while the next song was already open: it plays at once.
        // Taken back off the deck in one step, so a deck that just took it as its next song keeps it.
        val reuse = prepared?.takeIf { it.uid == e.uid && it.track != null && startMs == 0L }
            ?.takeIf { p -> deck.detachNext()?.let { t -> if (t === p.track) true else { deck.setNext(t); false } } == true }
        if (reuse != null) prepared = null
        cancelPrepared()
        currentUid = e.uid; currentKey = key
        currentTrack = null
        positionMs = startMs
        durationMs = e.song.durationSec * 1000L
        format = null
        startNs = System.nanoTime(); firstSoundMs = null
        // A skip-blend's chosen song was still loading on this deck while the song left played on the other: that one
        // goes now (a second skip cuts to the newest, as on the phone). A blend being heard lets its outgoing song go
        // over a moment (the engine's flush).
        skipRun = null
        refusal = null
        engine.deckFx.forEach { it.disarm() }
        blendPlan = null
        if (engine.lead != cur) { engine.switchTo(cur); spare.clear() }
        cutHeardBlend()
        deck.clear()
        // Nothing of the songs before is on the deck any more: only the new one's figures are kept.
        forgetKeysBut(key, reuse?.key)
        chainFor(e.song)
        engine.flush(key, startMs * 1000.0)
        if (play) resumeSound(fade = false) else { fadeToken++; engine.pause() }
        diag("start ${e.song.id} \"${e.song.title}\" at ${startMs} ms${if (reuse != null) " (already open)" else ""}")
        opening = false
        if (reuse != null) {
            keyUid[reuse.key] = e.uid
            currentKey = reuse.key
            keySong[reuse.key] = e.song
            engine.flush(reuse.key, 0.0)
            opened(myToken, e.uid, reuse.key, Result.success(reuse.track!!), startMs)
            return
        }
        opening = true
        publish()
        val everywhere = applied.songsEverywhere
        loader.execute {
            val play = asSong(e.song, everywhere)
            val r = runCatching { opener.open(play, startMs, key) }
            post {
                if (myToken == token && play !== e.song) swapped(e.uid, key, play)
                opened(myToken, e.uid, key, r, startMs)
            }
            if (control.isShutdown) r.getOrNull()?.close()
        }
    }

    private fun opened(myToken: Long, uid: Long, key: Long, r: Result<Track>, startMs: Long, blend: Boolean = false) {
        if (myToken != token) { r.getOrNull()?.close(); return }
        opening = false
        r.onSuccess { t ->
            currentTrack = t
            format = t.format
            if (offlineSaid) { offlineSaid = false; error = null }
            t.decoder.durationUs.takeIf { it > 0 }?.let { durationMs = it / 1000; keyLengthUs[key] = it }
            applyLevel(key, midSong = false)
            askLoudness(key)
            deck.load(t)
            val run = skipRun
            if (blend && run != null && run.toKey == key) {
                // The song left plays on until the chosen one has sound; then they cross over (BlendLaws.Skip).
                val ok = engine.armBlend(BlendPlan(run.fromKey, key, -1.0, SkipFadeRules.FADE_MS * engine.rate / 1000, BlendLaws.Skip(applied.mix.curve)))
                if (!ok) skipTimedOut(key)
            } else if (playWhenReady) engine.play()
            diag("opened $uid: ${t.format}, ${durationMs} ms")
        }.onFailure { e ->
            diag("couldn't open $uid: $e")
            // A skip-blend's chosen song didn't open: the song left stops here (it'd never be let go, and the end of the
            // queue would never be reached), and what follows is as for any song that won't open.
            skipRun?.takeIf { it.toKey == key }?.let { endSkipRun(it) }
            tryAgainOrSkip(uid, key, e as? Exception ?: RuntimeException(e), startMs, midSong = false)
        }
        publish()
    }

    /**
     * "Blend when I skip" (the phone's SkipFade, on the desktop's two decks): the chosen song [e] opens on the other deck
     * at its music's first sound while the song left plays on; once it has sound the two cross over
     * [SkipFadeRules.FADE_MS] ([BlendLaws.Skip]). The player shows the chosen song from the press. Not heard within
     * [SkipFadeRules.LOAD_LIMIT_MS], it's a plain skip.
     */
    private fun startBlended(e: QueueEntry) {
        val myToken = ++token
        // (The play is counted when the chosen song is heard, or the skip turns plain: [countSkipPlay].)
        retries.clear(); lastFailMs = -1
        failing = null; ended = false; recovering = false; netWait = null
        playWhenReady = true
        // (A fade on its way, a short skip fade-out's, is over: the song left plays on at full.)
        resumeSound(fade = false)
        cancelPrepared()
        val fromDeck = cur
        val fromKey = currentKey
        val key = newKey(e.uid)
        cur = 1 - cur
        deck.clear()
        currentUid = e.uid; currentKey = key
        currentTrack = null
        val startMs = runCatching { scans?.cached(e.song.id) }.getOrNull()?.firstSoundMs?.coerceIn(0, 10_000) ?: 0L
        positionMs = startMs
        durationMs = e.song.durationSec * 1000L
        format = null
        startNs = System.nanoTime(); firstSoundMs = null
        forgetKeysBut(key, fromKey)
        chainFor(e.song)
        skipRun = SkipRun(fromKey, key, fromDeck, e.song)
        refusal = null
        diag("skip blend into ${e.song.id} \"${e.song.title}\" from $startMs ms")
        opening = true
        publish()
        val everywhere = applied.songsEverywhere
        loader.execute {
            val play = asSong(e.song, everywhere)
            val r = runCatching { opener.open(play, startMs, key) }
            post {
                if (myToken == token && play !== e.song) swapped(e.uid, key, play)
                opened(myToken, e.uid, key, r, startMs, blend = true)
            }
            if (control.isShutdown) r.getOrNull()?.close()
        }
        control.schedule({ runCatching { skipTimedOut(key) } }, SkipFadeRules.LOAD_LIMIT_MS, TimeUnit.MILLISECONDS)
    }

    /** The chosen song of a skip-blend isn't heard by now ([key]'s run): a plain skip to it (its sound starts when it can). */
    private fun skipTimedOut(key: Long) {
        val run = skipRun ?: return
        if (run.toKey != key) return
        diag("skip blend: the chosen song wasn't ready in time: a plain skip")
        endSkipRun(run)
        countSkipPlay(run)
        engine.flush(key, positionMs * 1000.0)
        if (playWhenReady) engine.play()
        publish()
    }

    /** A skip-blend over without its blend: the song left stops, the chosen song's deck alone. */
    private fun endSkipRun(run: SkipRun) {
        skipRun = null
        engine.switchTo(cur)
        if (spare.currentKey == run.fromKey) spare.clear()
    }

    /** A skip-blend's chosen song counts as played (history, "heard this session") once it's heard, or the skip turns plain. */
    private fun countSkipPlay(run: SkipRun) {
        if (currentKey != run.toKey) return
        playKey++
        heard?.note(run.song)
    }

    /**
     * A blend being heard stops here, at once (a skip, a seek, the device opened again): the deck heard alone, the
     * other emptied, its effects and beat-matched speed let go. Let go over a moment instead, the outgoing song's sound
     * (dropped with the rest at the flush) would come back over the new sound as a burst.
     */
    private fun cutHeardBlend() {
        if (!engine.blendHeard) return
        val plan = blendPlan
        engine.switchTo(cur)
        spare.clear()
        engine.deckFx.forEach { it.disarm() }
        blendPlan = null
        if (plan != null && plan.beats && plan.ratio != 1f) queue.current?.song?.let { deck.setSpeedPitch(blendSpeed, applied.speedOf(it).second) }
        diag("the blend under way stops here")
    }

    // ---------------------------------------------------------------- blends (the engine's events)

    private fun blendStarted(fromKey: Long, toKey: Long, toDeck: Int, lateFrames: Long) {
        if (lateFrames > 0) diag("the blend started ${lateFrames * 1000 / engine.rate} ms late")
        mixWhy = null
        val run = skipRun
        if (run != null && run.toKey == toKey) {
            skipRun = null
            countSkipPlay(run)
            diag("skip blend: the chosen song is heard")
            publish()
            return
        }
        // A saved transition played: in use (the phone's yearly prune leaves it).
        if (blendPlan?.style != null) {
            val from = keySong[fromKey]?.id; val to = keySong[toKey]?.id; val pid = source.id
            if (from != null && to != null && pid != null) loader.execute { transitions?.used(pid, from, to) }
        }
        blendPlan?.move?.let { m ->
            recentMoves += m
            while (recentMoves.size > com.prism.music.playback.MixEngine.RECENT_MOVES) recentMoves.removeAt(0)
        }
        val uid = keyUid[toKey] ?: return
        if (prepared?.key == toKey) advanced(toKey, uid)
    }

    private fun blendEnded(fromDeck: Int, fromKey: Long) {
        val d = engine.decks[fromDeck]
        // Automix's effects fade back to the dry sound; a beat-matched song goes back to its own tempo.
        engine.deckFx.forEach { it.disarm() }
        val plan = blendPlan
        blendPlan = null
        // Eased back over the phone's settle time, in place (nothing buffered dropped, no jump in tempo).
        if (plan != null && plan.beats && plan.ratio != 1f) queue.current?.song?.let { deck.glideSpeed(blendSpeed, applied.speedOf(it).second, BEAT_SETTLE_MS) }
        // (Unless the deck has another song by now: the next one already loaded on it.)
        if (fromDeck != cur && d.currentKey == fromKey) d.clear()
        diag("blend done (key $fromKey let go)")
        publish()
    }

    private fun blendDropped(fromKey: Long, toKey: Long) {
        val p = prepared ?: return
        if (p.key != toKey) return
        diag("no blend after this song: too late to start it")
        if (fromKey == currentKey) { mixWhy = MixWhy.TOO_LATE; refusal = Refusal(currentUid, positionNowLocked(), p.uid) }
        cancelPrepared()
        publish()
    }

    /** A song failed while playing, [decodedUs] in. */
    private fun decodeFailed(d: Deck, key: Long, e: Exception, decodedUs: Long) {
        if (d !== deck) {
            // The other deck: a blend's incoming song (it opens afresh at its turn instead) or its outgoing one (let go).
            if (prepared?.key == key) { diag("the next song failed before its blend: $e"); cancelPrepared() }
            else if (engine.blendHeard) engine.cancelBlend()
            return
        }
        val uid = keyUid[key] ?: return
        if (deck.currentKey != key) return
        // Not known when it failed before decoding anything of a song opened part-way in: where it was to start.
        val atMs = if (decodedUs >= 0) decodedUs / 1000 else positionMs
        diag("song $uid failed at $atMs ms: $e")
        tryAgainOrSkip(uid, key, e, atMs, midSong = true)
    }

    /**
     * As Android: a song that failed is tried again from where it stopped with its link looked up afresh (once after a
     * refusal, whose link the reader already renewed; twice after network trouble), then skipped with the reason.
     */
    private fun tryAgainOrSkip(uid: Long, key: Long, e: Exception, atMs: Long, midSong: Boolean) {
        val i = queue.indexOf(uid)
        val entry = queue.entries.getOrNull(i) ?: return
        if (uid == currentUid) {
            if (lastFailMs < 0 || atMs > lastFailMs + 5_000) { onlineWaits = 0; if (lastFailMs >= 0) retries.remove(uid) }
            lastFailMs = atMs
        }
        val tries = retries[uid] ?: 0
        val limit = if (e is StreamRefusedException) 1 else 2
        if (tries < limit) {
            retries[uid] = tries + 1
            val code = (e as? StreamRefusedException)?.code
            if (e !is LinkChangedException) opener.forget(entry.song, refused = code == 403, unavailable = code != null && code in 500..599)
            diag("trying $uid again from $atMs ms (${tries + 1} of $limit)")
            if (!midSong) {
                if (uid == currentUid) startCurrent(atMs, playWhenReady, newPlay = false)
                return
            }
            playOnFrom(entry, key, atMs)
            return
        }
        waitOrSkip(entry, key, e, atMs, midSong)
    }

    /** Opens the current song again at [atMs], where its stream broke off; what the deck still has plays meanwhile. */
    private fun playOnFrom(entry: QueueEntry, key: Long, atMs: Long) {
        val uid = entry.uid
        recovering = true
        val myToken = token
        loader.execute {
            val r = runCatching { opener.open(entry.song, atMs, key) }
            post {
                if (myToken != token || deck.currentKey != key) { r.getOrNull()?.close(); return@post }
                recovering = false
                r.onSuccess { t ->
                    if (uid == currentUid) { currentTrack = t; format = t.format }
                    if (offlineSaid) { offlineSaid = false; error = null }
                    deck.continueWith(t)
                }.onFailure { e2 -> tryAgainOrSkip(uid, key, e2 as? Exception ?: RuntimeException(e2), atMs, midSong = true) }
            }
        }
    }

    /**
     * [entry]'s tries are used up. The network is looked at now (off this thread: a moment's connection); away, or with
     * an error that says so, the song stays and plays on from [atMs] once it's back ([lookAtNetwork]); else it's skipped.
     * Before (W7), a Wi-Fi drop of a minute ran through the whole queue, every song failing in turn, and the music stayed
     * stopped after it. The error alone can't tell: a song only an account can play says "couldn't load" offline too.
     */
    private fun waitOrSkip(entry: QueueEntry, key: Long, e: Exception, atMs: Long, midSong: Boolean) {
        val n = network
        if (n == null || entry.uid != currentUid || entry.song.isLocal || e is StreamRefusedException) return failAndSkip(entry, e)
        // The next song is already being heard over this one's end: that one goes on.
        if (engine.blendHeard) { diag("${entry.song.id} broke off in its blend: the next song goes on"); return }
        // (Mid-song the deck has nothing more to come: not the song's end. Nor does the next song come in early.)
        recovering = midSong
        cancelPrepared()
        val myToken = token
        loader.execute {
            val there = runCatching { n.lookNow() }.getOrDefault(true)
            post {
                if (myToken != token || entry.uid != currentUid || midSong && deck.currentKey != key) return@post
                val waitMs = when {
                    !there -> NetworkWait.BACK_ONLINE_MS
                    n.noNetwork(e) -> onlineWaitsMs.getOrNull(onlineWaits++)
                    else -> null
                } ?: return@post failAndSkip(entry, e)
                val w = NetworkWait(entry.uid, key, atMs, midSong, System.nanoTime(), waitMs)
                if (!there) sayOffline(w)
                netWait = w
                if (!midSong) positionMs = atMs
                diag("${entry.song.id}: no network at $atMs ms (${if (there) "said to be there, waiting $waitMs ms" else "offline, waiting for it"}): $e")
                publish()
            }
        }
    }

    /** The network is away ([w] waits for it): said once, and after it's back it gets a moment to settle. */
    private fun sayOffline(w: NetworkWait) {
        w.offline = true
        w.backNs = 0
        error = tr(R.string.you_re_offline_check_your_connection)
        offlineSaid = true
    }

    /** Waiting for the network: plays on once it's back; while it stays away, on to the next song on this computer. */
    private fun lookAtNetwork() {
        val w = netWait ?: return
        val n = network ?: return
        val entry = queue.current
        if (entry == null || entry.uid != w.uid || w.uid != currentUid) { netWait = null; return }
        val now = System.nanoTime()
        fun since(ns: Long) = (now - ns) / 1_000_000
        if (n.online()) {
            if (w.offline && w.backNs == 0L) w.backNs = now
            if (since(if (w.offline) w.backNs else w.sinceNs) < w.waitMs) return
            netWait = null
            diag("${entry.song.id}: the network is there: playing on from ${w.atMs} ms")
            if (w.midSong && deck.currentKey == w.key) playOnFrom(entry, w.key, w.atMs)
            else startCurrent(positionMs, playWhenReady, newPlay = false)
            return
        }
        if (!w.offline) sayOffline(w)
        w.backNs = 0
        // The check looks less and less often while offline; somebody is waiting to hear music, so it's asked to.
        if (since(w.askedNs) >= NetworkWait.ASK_AGAIN_MS) { w.askedNs = now; n.lookAgain() }
        // As the phone (C27): not while paused, casting or on Repeat one; and what the deck still has is heard out first.
        if (since(w.sinceNs) < moveOnMs || !playWhenReady || engine.silent || queue.repeat == RepeatMode.ONE) return
        if (w.midSong && deck.readyFrames > 0) return
        if (w.lookedNs != 0L && since(w.lookedNs) < NetworkWait.LOOK_HERE_AGAIN_MS) return
        w.lookedNs = now
        val order = queue.ahead() + if (queue.repeat == RepeatMode.ALL) queue.playOrder().takeWhile { it != queue.index } else emptyList()
        val ahead = order.take(LOOK_AHEAD_HERE).mapNotNull { queue.entries.getOrNull(it) }
        loader.execute {
            val to = ahead.firstOrNull { runCatching { n.here(it.song) }.getOrDefault(false) } ?: return@execute
            post {
                val i = queue.indexOf(to.uid)
                if (netWait !== w || i < 0 || !playWhenReady || n.online()) return@post
                diag("${entry.song.id}: still offline: on to ${to.song.id}, which is on this computer")
                queue.moveTo(i)
                startCurrent(0, play = true)
            }
        }
    }

    private fun failAndSkip(entry: QueueEntry, e: Exception) {
        recovering = false
        val why = friendly(e).trimEnd('.', ' ')
        val title = entry.song.title
        diag("${entry.song.id} won't play: $e")
        if (entry.uid != currentUid) return // the song after this one; its turn opens it again
        failuresInARow++
        // Repeat all wraps: a whole round of songs failing (or a lone song) stops instead of going round forever.
        val next = queue.nextIndex(auto = false)
        val hasNext = next != null && next != queue.index && failuresInARow < queue.size
        if (hasNext) {
            error = tr(R.string.moving_on_after_refusal, title, why)
            failing = entry.uid
            control.schedule({
                runCatching {
                    if (failing == entry.uid && queue.current?.uid == entry.uid) {
                        // (Paused meanwhile, the next song waits paused.)
                        queue.nextIndex(auto = false)?.let { queue.moveTo(it); startCurrent(0, play = playWhenReady) }
                    }
                }
            }, skipAfterFailureMs, TimeUnit.MILLISECONDS)
        } else {
            error = tr(R.string.stopped_after_refusal, title, why)
            // Stopped where it was heard; the failed song is let go, so Play opens it again from there.
            positionMs = positionNowLocked()
            playWhenReady = false
            fadeToken++
            engine.pause()
            currentTrack = null
            deck.clear()
        }
        publish()
    }

    private fun seekLocked(ms: Long) {
        val e = queue.current ?: return
        val target = ms.coerceIn(0, if (durationMs > 0) durationMs else Long.MAX_VALUE)
        val t = currentTrack
        seekNs = System.nanoTime(); seekMs = null
        ended = false
        // (Broken off, its stream being opened again or waiting for the network: the place to go on from is the new one.)
        if (t == null || deck.currentKey != currentKey || recovering) { startCurrent(target, playWhenReady, newPlay = false); return }
        positionMs = target
        cutHeardBlend()
        deck.seek(target * t.decoder.sampleRate / 1000)
        engine.flush(currentKey, target * 1000.0)
        if (playWhenReady) engine.play()
        diag("seek ${e.song.id} to $target ms")
        publish()
    }

    private fun cancelPrepared() {
        val p = prepared ?: return
        prepared = null
        blendAtMs = -1
        if (p.blend != null) {
            // Its blend won't come; the other deck lets the song go (unless a blend's own outgoing song is still on it).
            engine.cancelBlend()
            engine.deckFx.forEach { it.disarm() }
            blendPlan = null
            if (spare.currentKey == p.key) spare.clear() else p.track?.takeIf { spare.currentTrack !== it }?.close()
            return
        }
        val t = p.track ?: return // still opening: its result is dropped when it comes
        // Taken off the deck in one step. One the deck already took (decoding it behind the playing song) is the
        // deck's to close; it's stopped before, so it isn't heard, and the song's end starts what is next now.
        when {
            deck.detachNext() === t -> t.close()
            deck.currentKey == p.key -> deck.stopBefore(p.key)
            else -> t.close()
        }
    }

    /**
     * After the queue changed: a prepared next song that isn't next any more is let go, also when the deck already took
     * it (onNextTaken arrives later than the deck takes it, so the deck itself is asked).
     */
    private fun refreshNext() {
        val p = prepared ?: return
        val wanted = queue.nextIndex(auto = true)?.let { queue.entries[it].uid }
        if (p.uid != wanted) cancelPrepared()
    }

    private fun prepareNext() {
        // "End of song": the song ends on its own; the next one opens after the pause.
        if (sleepEndOfSong) return
        val i = queue.nextIndex(auto = true) ?: return
        val e = queue.entries[i]
        // Another speed or pitch (an episode after a song): it starts afresh at its end, not gaplessly.
        if (applied.speedOf(e.song) != applied.speedOf(queue.current?.song)) return
        // An episode left part-way starts where it was, not at its start: afresh at the end of this one.
        if (e.song.isEpisode && runCatching { resumeAt(e.song) }.getOrDefault(0L) > 0) return
        val plan = queue.current?.let { endPlanFor(it, e) }
        val key = newKey(e.uid)
        val p = Prepared(e.uid, key, plan)
        prepared = p
        val myToken = token
        diag("preparing the next song ${e.song.id}" + (plan?.let { " for a blend at ${it.startMs} ms (${it.lengthMs} ms, from ${it.inMs} ms in)" } ?: ""))
        val everywhere = applied.songsEverywhere
        loader.execute {
            val play = asSong(e.song, everywhere)
            val r = runCatching { opener.open(play, plan?.inMs ?: 0, key) }
            post {
                if (myToken != token || prepared !== p) { r.getOrNull()?.close(); return@post }
                if (play !== e.song) swapped(e.uid, key, play)
                r.onSuccess { t ->
                    p.track = t
                    t.decoder.durationUs.takeIf { it > 0 }?.let { keyLengthUs[key] = it }
                    applyLevel(key, midSong = false)
                    askLoudness(key)
                    if (plan != null) armEndBlend(p, t, plan) else deck.setNext(t)
                }
                    .onFailure { ex -> p.failed = true; diag("couldn't prepare ${e.song.id}: $ex") }
            }
        }
    }

    /**
     * The crossfade from [now] into [next] (the phone's makePlan with its mayBlend), or null for none: Crossfade off,
     * the same song again, the album rule, a blend refused for this song as it stands, or the songs too short for one.
     */
    private fun endPlanFor(now: QueueEntry, next: QueueEntry): EndPlan? {
        // Casting or singing: the songs join gaplessly, as on the phone.
        if (blendsHeld) return null
        // The listener's own transition for this pair of the playlist comes before anything automatic, and plays with
        // Crossfade off too (the phone's).
        savedFor(now, next)?.let { t ->
            diag("a saved transition (${t.style.key}, ${t.lengthMs} ms)")
            val beat = runCatching { scans?.cached(now.song.id) }.getOrNull()?.takeIf { it.steady }?.periodMs ?: 0.0
            return MixPlanner.saved(t, durationMs, (next.song.durationSec * 1000L).takeIf { it > 0 }, beat)
        }
        val mix = mixNow()
        if (!mix.on) return null
        val why: MixWhy? = when {
            next.uid == now.uid -> if (queue.repeat == RepeatMode.ONE) MixWhy.REPEAT_ONE else MixWhy.SAME_SONG
            next.song.id == now.song.id -> MixWhy.SAME_SONG
            !MixRules.mayBlend(now.song, next.song, source.kind == QueueSource.Kind.ALBUM, mix.keepAlbums, dj = djOn) -> MixRules.whyNot(now.song, next.song)
            else -> null
        }
        if (why != null) { noBlend(why); return null }
        refusal?.let { r ->
            if (r.uid == now.uid && com.prism.music.playback.MixEngine.stillRefused(r.atMs, r.nextUid?.toString(), positionNowLocked(), next.uid.toString())) return null
            refusal = null
        }
        val a = runCatching { scans?.cached(now.song.id) }.getOrNull()
        val b = runCatching { scans?.cached(next.song.id) }.getOrNull()
        val nextMs = next.song.durationSec * 1000L
        if (mix.automixOn) {
            val ka = runCatching { scans?.key(now.song.id) }.getOrNull()
            val kb = runCatching { scans?.key(next.song.id) }.getOrNull()
            if (durationMs < 30_000) { noBlend(MixWhy.SHORT); return null }
            MixPlanner.automix(durationMs, nextMs.takeIf { it > 0 }, a, b, ka, kb, recentMoves)?.let { return it }
        }
        // DJ mode: keys that clash shorten a worked-out blend, keys that agree lengthen it (the phone's harmonic length).
        val harmonic = if (djOn && com.prism.music.playback.DjBlend.keysSetLength(true, mix.auto)) com.prism.music.playback.MixMoves.clash(
            runCatching { scans?.key(now.song.id) }.getOrNull(), runCatching { scans?.key(next.song.id) }.getOrNull()) else null
        return when (val r = MixPlanner.plan(durationMs, nextMs.takeIf { it > 0 }, a, b, mix, harmonic)) {
            is MixPlanner.Blend -> r.plan
            is MixPlanner.No -> { noBlend(r.why); null }
        }
    }

    /** The transition saved for [now] into [next] in the playlist playing (Mix it yourself), or null. */
    private fun savedFor(now: QueueEntry, next: QueueEntry): com.prism.music.playback.Transition? {
        val book = transitions ?: return null
        if (source.kind != QueueSource.Kind.PLAYLIST || queue.repeat == RepeatMode.ONE) return null
        if (next.uid == now.uid || next.song.id == now.song.id || !MixRules.maySkipBlend(now.song, next.song)) return null
        val id = source.id?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { book.cached(id, now.song.id, next.song.id) }.getOrNull()
    }

    private fun noBlend(why: MixWhy) {
        if (mixWhy != why) diag("no blend after this song: ${why.name.lowercase().replace('_', ' ')}")
        mixWhy = why
    }

    /** The next song opened for a blend: on the other deck, at its way in, the blend armed at its moment. */
    private fun armEndBlend(p: Prepared, t: Track, plan: EndPlan) {
        val sp = spare
        val song = keySong[p.key]
        song?.let { chainFor(sp, it) }
        // Beat matching: the next song at the ending one's tempo while they cross (its pitch kept), its own after.
        blendSpeed = song?.let { applied.speedOf(it) }?.first ?: 1.0
        if (plan.beats && plan.ratio != 1f) song?.let { sp.setSpeedPitch(blendSpeed * plan.ratio, applied.speedOf(it).second) }
        sp.load(t)
        val rate = engine.rate
        val curve = applied.mix.curve
        val law = plan.style?.let { BlendLaws.style(it, plan.pivot, curve) } ?: plan.move?.let { BlendLaws.move(it, plan.pivot, curve) } ?: BlendLaws.curve(curve)
        val ok = engine.armBlend(BlendPlan(
            currentKey, p.key, plan.startMs * 1000.0, (plan.lengthMs * rate / 1000).coerceAtLeast(1), law,
            minFrames = com.prism.music.playback.MixEngine.LATE_MIN_MS * rate / 1000,
        ))
        if (!ok) { diag("the blend couldn't be armed"); cancelPrepared(); return }
        // Automix's effects, each in its own song's time: the ending song's on its deck, the next one's on the other.
        plan.fx?.let { (out, inn) -> engine.deckFx[cur].arm(out); engine.deckFx[1 - cur].arm(inn) }
        blendPlan = plan
        plan.move?.let { diag("Automix: ${com.prism.music.playback.MixEngine.moveName(it)} at ${plan.startMs} ms" + (if (plan.beats) ", beats matched (x%.3f)".format(plan.ratio) else "")) }
        blendAtMs = plan.startMs
    }

    private fun outputReopened(reason: String, at: Pair<Long, Double>?) {
        diag("sound output reopened: $reason")
        // A blend under way can't be kept in step: what both decks had queued is gone, and only the song heard goes back.
        cutHeardBlend()
        if (at == null || at.first != currentKey) return
        val t = currentTrack ?: return
        if (deck.currentKey == currentKey) {
            deck.seek((at.second * t.decoder.sampleRate / 1e6).toLong())
            engine.flush(currentKey, at.second)
        } else startCurrent((at.second / 1000).toLong(), playWhenReady, newPlay = false)
    }

    private fun positionNowLocked(): Long {
        val p = engine.position()
        return if (p != null && p.first == currentKey) (p.second / 1000).toLong() else positionMs
    }

    /** The equalizer and Prism Spatial as [pr] has them (they ease in on the sound by themselves, so no click). */
    private fun applyEffects(pr: PlayerPrefs) {
        effects.setEq(pr.eq)
        effects.setSpatial(pr.spatial, pr.spatialAmount)
    }

    /** The settings as they are now, applied first if they changed since the last tick (a command right after a change). */
    private fun freshPrefs(): PlayerPrefs {
        val pr = prefs()
        if (pr != applied) settingsChanged(applied, pr)
        return pr
    }

    private fun tick() {
        freshPrefs()
        // Smart Shuffle looks ahead once for each song that plays.
        if (smart && queue.current != null && queue.current?.uid != smartLookedAt) smartAhead()
        correction().let { (profile, strength) -> effects.setCorrection(profile, strength) }
        val p = engine.position()
        if (p != null) {
            val uid = keyUid[p.first]
            if (p.first != currentKey && uid != null && p.first == prepared?.key) advanced(p.first, uid)
            if (p.first == currentKey) positionMs = (p.second / 1000).toLong()
        }
        // Metrics: when the new sound went out.
        val soundAt = engine.soundStartNs
        if (firstSoundMs == null && startNs > 0 && soundAt > startNs) firstSoundMs = (soundAt - startNs) / 1e6 + engine.outputLatencyMs()
        if (seekMs == null && seekNs > 0 && soundAt > seekNs) seekMs = (soundAt - seekNs) / 1e6 + engine.outputLatencyMs()

        // Sound of the current song went out: songs failing in a row start counting again.
        if (p != null && p.first == currentKey && soundAt > startNs) failuresInARow = 0
        lookAtNetwork()

        val t = currentTrack
        if (t != null && !recovering && failing == null && !ended && playWhenReady && engine.allPlayed() && deck.currentKey != null) onEnded()
        // Crossfade (or a skip's blend) places itself by the songs' scans: the playing one and the next, once per song.
        val mixNow = mixNow()
        if ((mixNow.on || mixNow.skipBlend) && !mixNow.light && currentUid != scanAskedFor && t != null) {
            scanAskedFor = currentUid
            val songs = listOfNotNull(queue.current?.song, queue.nextIndex(auto = true)?.let { queue.entries.getOrNull(it)?.song })
            runCatching { scans?.want(songs, false) }
        }
        // Casting or Sing came on with a blend armed and not yet heard: it won't be (the next song opens afresh, gapless).
        if (blendsHeld && prepared?.blend != null && !engine.blendHeard) { diag("no blend: casting or singing"); cancelPrepared() }
        // DJ mode looks at the songs ahead again for each new song (the window moves on).
        if (djOn && t != null && currentUid != djLookedAt) djLook()
        // A saved transition may start up to 90 s before the end: the next song is got ready in time for it.
        val savedAhead = queue.current?.let { c -> queue.nextIndex(auto = true)?.let { queue.entries.getOrNull(it) }?.let { n -> savedFor(c, n) } }
            ?.let { durationMs - it.outMs + MixPlanner.PREPARE_MS } ?: 0L
        val ahead = maxOf(prepareNextBeforeEndMs, MixPlanner.prepareAheadMs(mixNow), savedAhead)
        if (t != null && prepared == null && failing == null && !recovering && !ended && skipRun == null && !engine.blendHeard && durationMs > 0 &&
            durationMs - positionMs <= ahead) prepareNext()
        publish()
    }

    /** The next song is being heard now (it joined gaplessly). */
    private fun advanced(key: Long, uid: Long) {
        val p = prepared
        val i = queue.indexOf(uid)
        if (i < 0) return
        // Whatever the song before was waiting for is over with it.
        recovering = false; netWait = null
        // Come in by a blend: its deck is the current one from now on.
        if (spare.currentKey == key) cur = 1 - cur
        blendAtMs = -1
        queue.moveTo(i)
        if (uid != currentUid) { retries.clear(); lastFailMs = -1 }
        playKey++ // the next song, or Repeat one coming round
        queue.current?.song?.let { heard?.note(it) }
        currentUid = uid; currentKey = key
        currentTrack = p?.track
        // Where the song came in (a blend's way in, else its start): the tick's "near the end" reads this until its sound is heard.
        positionMs = p?.blend?.inMs ?: 0L
        prepared = null
        format = currentTrack?.format
        durationMs = currentTrack?.decoder?.durationUs?.takeIf { it > 0 }?.div(1000) ?: (queue.current!!.song.durationSec * 1000L)
        error = null
        diag("now playing ${queue.current?.song?.id} (gapless)")
    }

    /** Everything was played and nothing follows on the deck. */
    private fun onEnded() {
        val i = queue.nextIndex(auto = true)
        // The sleep timer's "End of song": paused at the next song's start (Play goes on from there), and done.
        if (sleepEndOfSong) {
            sleepEndOfSong = false
            diag("sleep timer: paused at the end of the song")
            if (i != null) { queue.moveTo(i); startCurrent(0, play = false); return }
        }
        if (i != null) { queue.moveTo(i); startCurrent(0, play = true); return }
        ended = true
        playWhenReady = false
        fadeToken++
        engine.pause()
        // Where the sound really ended (a WebM's stated length is rounded; its end padding is what's exact).
        positionMs = engine.position()?.takeIf { it.first == currentKey }?.let { (it.second / 1000).toLong() } ?: durationMs
        durationMs = positionMs
        diag("end of the queue")
    }

    private fun stopAll() {
        token++
        cancelPrepared()
        skipRun = null
        engine.switchTo(cur)
        spare.clear()
        deck.clear()
        fadeToken++
        engine.pause()
        currentTrack = null; currentKey = -1; currentUid = -1
        playWhenReady = false; positionMs = 0; durationMs = 0; format = null
        publish()
    }

    private fun publish() {
        // (While a skip-blend's chosen song loads, the song left is heard: that's music playing, not loading.)
        val buffering = playWhenReady && !ended && failing == null && (currentTrack == null || engine.position()?.first != currentKey ||
            deck.readyFrames == 0 && (recovering || !deck.drained))
        val blendNow = engine.blendNow
        _state.value = PlayerState(
            queue = queue.entries.map { it.song },
            index = queue.index,
            playing = playWhenReady,
            buffering = buffering,
            positionMs = positionMs,
            durationMs = durationMs,
            volume = engine.volume,
            shuffle = queue.shuffle,
            repeat = queue.repeat,
            error = error,
            format = format,
            playKey = playKey,
            skipping = failing != null,
            remaining = queue.remaining(),
            smartShuffle = smart,
            smartPicks = if (smart || queue.entries.any { it.smart }) queue.entries.indices.filterTo(HashSet()) { queue.entries[it].smart } else emptySet(),
            speed = speedNow.toFloat(),
            sleepAtMs = sleepAt,
            sleepEndOfSong = sleepEndOfSong,
            crossfadeAtMs = if (prepared?.blend != null) blendAtMs else -1,
            blendProgress = blendNow?.second ?: -1f,
            mixWhy = mixWhy,
            djOn = djOn,
            djProgress = djProgress(),
        )
        resumeInfo = ResumeInfo(queue.entries.map { it.song }, queue.index, positionMs, queue.shuffle, queue.playOrder(), queue.repeat, engine.volume)
    }

    companion object {
        enum class MuteStep { NONE, PAUSE, PLAY, FORGET }

        /** How many songs ahead are looked at for one on this computer while offline ([lookAtNetwork]). */
        private const val LOOK_AHEAD_HERE = 200

        /**
         * "Volume at zero pauses" (the phone's MuteWatch, for the player's own volume going from [was] to [now]): to
         * zero while playing pauses; back up plays on, only when it was the mute that paused it ([pausedByMute]) and
         * nothing has played since; anything else ends the mute's claim.
         */
        fun muteStep(was: Float, now: Float, playing: Boolean, pausedByMute: Boolean): MuteStep = when {
            now == was -> MuteStep.NONE
            now == 0f && was > 0f && playing -> MuteStep.PAUSE
            now > 0f && was == 0f && pausedByMute -> if (playing) MuteStep.FORGET else MuteStep.PLAY
            now > 0f -> MuteStep.FORGET
            else -> MuteStep.NONE
        }

        /** Fade on pause and play: the phone's 8 steps of 30 ms. */
        const val PAUSE_FADE_MS = 240L
        /** A song's level can still be set this far into it (the phone's SETTLE_MS). */
        const val SETTLE_MS = 2_000L
        /** A beat-matched song eases back to its own tempo over this long after its blend (the phone's settle). */
        const val BEAT_SETTLE_MS = 4_000L
        /** Mid-song, a smaller change of level isn't worth one heard (the phone's MIN_MIDSONG_CHANGE_DB). */
        const val MIN_MIDSONG_CHANGE_DB = 1.5f

        /** What a new queue is, for [carryShuffle] (the phone's StartKind, without DJ sets and videos). */
        enum class StartKind { LIST, SINGLE, RADIO, SPOKEN }

        fun startKind(source: QueueSource, songs: List<Song>, start: Int): StartKind {
            val first = songs.getOrNull(start)
            return when {
                source.kind == QueueSource.Kind.RADIO -> StartKind.RADIO
                first?.isEpisode == true || first?.isLive == true -> StartKind.SPOKEN
                source.kind == QueueSource.Kind.SINGLE || songs.size < 2 -> StartKind.SINGLE
                else -> StartKind.LIST
            }
        }

        /**
         * The phone's carryShuffle (no Smart Shuffle on the desktop): on when the list's own Shuffle was pressed, else
         * off; with "Keep shuffle on" a list keeps the last queue's shuffle. Radios, single songs and episodes are left alone.
         */
        fun carryShuffle(was: Boolean, keep: Boolean, kind: StartKind, asked: Boolean): Boolean = when {
            !keep || kind != StartKind.LIST -> asked
            !asked && !was -> false
            else -> true
        }

        /**
         * The phone's carryShuffle with Smart Shuffle: as [carryShuffle], and a list taking over a queue in Smart Shuffle
         * stays in it when the Shuffle button offers it ([button]) and the new list allows it ([smartAllowed]).
         */
        fun carryShuffleMode(was: ShuffleMode, keep: Boolean, kind: StartKind, asked: Boolean, button: ShuffleButton, smartAllowed: Boolean): ShuffleMode = when {
            !keep || kind != StartKind.LIST -> if (asked) ShuffleMode.SHUFFLE else ShuffleMode.OFF
            !asked && was == ShuffleMode.OFF -> ShuffleMode.OFF
            was == ShuffleMode.SMART && button == ShuffleButton.SHUFFLE_AND_SMART && smartAllowed -> ShuffleMode.SMART
            else -> ShuffleMode.SHUFFLE
        }

        /**
         * Shuffle's button (the phone's nextShuffle): off → shuffle → Smart Shuffle (where the queue allows it) → off;
         * with "Shuffle only" off → on → off, and someone still in Smart Shuffle goes to off.
         */
        fun nextShuffle(now: ShuffleMode, button: ShuffleButton, smartAllowed: Boolean): ShuffleMode = when (now) {
            ShuffleMode.OFF -> ShuffleMode.SHUFFLE
            ShuffleMode.SHUFFLE -> if (button == ShuffleButton.SHUFFLE_AND_SMART && smartAllowed) ShuffleMode.SMART else ShuffleMode.OFF
            ShuffleMode.SMART -> ShuffleMode.OFF
        }
    }

    /** The listener's words for what went wrong (Prism's own messages, as Android's friendlyMessage). */
    private fun friendly(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.take(8).toList()
        return when {
            chain.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException } -> tr(R.string.you_re_offline_check_your_connection)
            chain.any { it is SocketTimeoutException } -> tr(R.string.prism_music_took_too_long_to)
            chain.any { it is SSLException } -> tr(R.string.couldn_t_connect_securely_on_public)
            else -> chain.firstOrNull { it is StreamException }?.message?.takeIf { it.isNotBlank() }
                ?: chain.mapNotNull { it.message }.firstOrNull { it.isNotBlank() && it.length <= 160 && !it.contains("Exception") && !it.startsWith("java.") }
                ?: tr(R.string.playback_failed)
        }
    }
}
