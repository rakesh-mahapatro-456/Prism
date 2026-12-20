package desktop.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/**
 * Prism's way out, in the one order that loses nothing: the phone listener and the background work stop, the music stops, the play history writes the song that was on
 * (if it counts, by the phone's rule) and waits for its writes, the database closes, and only then is the
 * single-instance lock let go, so a second Prism can't open `prism.db` while this one is still closing it.
 *
 * [run] is called once the windows are gone (and by a JVM shutdown hook, for a logoff or a kill that still runs hooks);
 * it runs once, and a second caller waits for the first to finish. A step that fails doesn't stop the ones after it.
 * The player and the history are set from the UI thread as they're made and read here, hence the atomic references.
 */
internal class AppShutdown(
    private val database: AutoCloseable?,
    private val lock: AutoCloseable,
    private val log: (String) -> Unit = { System.err.println(it) },
    /** Ends every browser Prism started for a web sign-in and deletes its profile (desktop/spotify-web). */
    private val browsers: AutoCloseable = AutoCloseable { desktop.web.EdgeBrowser.killAll() },
) {
    /** The sign-in's phone listener (its connections, its pairing code): closed first, nothing waits on it. */
    val signIn = AtomicReference<AutoCloseable?>()
    /**
     * Prism's background work (likes, mixes, radio, library import, update download): stopped next, waiting a moment
     * for it ([stopScope]), so nothing writes to the database after it closes and no installer opens after quitting.
     */
    val background = AtomicReference<AutoCloseable?>()
    val player = AtomicReference<AutoCloseable?>()
    val history = AtomicReference<AutoCloseable?>()
    private var done = false

    @Synchronized
    fun run() {
        if (done) return
        done = true
        step("stop listening for the phone") { signIn.getAndSet(null)?.close() }
        step("stop the background work") { background.getAndSet(null)?.close() }
        // A sign-in's browser may still be closing (its own goodbye takes seconds): ended now, its profile deleted.
        step("close the sign-in browsers") { browsers.close() }
        step("stop the player") { player.getAndSet(null)?.close() }
        step("save the play history") { history.getAndSet(null)?.close() }
        step("close the database") { database?.close() }
        step("let go of the single-instance lock") { lock.close() }
    }

    /** Also runs [run] when the JVM is shut down from outside (Windows logging off). */
    fun runAtJvmExit() {
        Runtime.getRuntime().addShutdownHook(Thread(::run, "prism-shutdown"))
    }

    companion object {
        /** How long the background work gets to stop at exit. */
        const val BACKGROUND_WAIT_MS = 2_000L

        /** [scope]'s work cancelled, then waited for ([BACKGROUND_WAIT_MS] at most). */
        fun stopScope(scope: CoroutineScope, waitMs: Long = BACKGROUND_WAIT_MS) = AutoCloseable {
            val job = scope.coroutineContext[Job] ?: return@AutoCloseable
            job.cancel()
            runBlocking { withTimeoutOrNull(waitMs) { job.join() } }
        }
    }

    private fun step(what: String, block: () -> Unit) {
        val start = System.nanoTime()
        runCatching(block).onFailure { log("at exit, couldn't $what: $it") }
        // Mac port: each step's time, so a slow quit names the step that held it.
        val ms = (System.nanoTime() - start) / 1_000_000
        if (ms >= 200) log("at exit, $what took $ms ms")
    }
}
