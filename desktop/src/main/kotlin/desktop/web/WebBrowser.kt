package desktop.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/*
 * The embedded browser for web sign-ins (milestone 7, F4). What was tried, 13 Dec 2026, on Windows 11 with Edge and
 * the WebView2 runtime 158:
 * - Windows' WebView2 runtime: its documented entry point (CreateCoreWebView2EnvironmentWithOptions) lives only in
 *   WebView2Loader.dll, which comes with Microsoft's SDK (its own license) and not with Windows; the runtime itself
 *   exports only the undocumented CreateWebViewEnvironmentWithOptionsInternal. Driving it from the JVM would mean
 *   mapping about 25 COM interfaces by hand over JNA, with a message pump of its own. Not taken.
 * - Windows' own Edge (on every Windows 11, the same Chromium engine as WebView2), started with a profile folder of
 *   Prism's own and spoken to over the Chrome DevTools Protocol: every cookie can be read and set (the session's are
 *   HttpOnly, which a page script couldn't see), and every request can be held, answered or refused before it leaves
 *   (the Fetch domain), which is what the phone's WebView gives the Spotify sign-in. Headless, it answered on its
 *   DevTools port 2.2 s after starting on this PC; no download, no new library (OkHttp's WebSocket, kotlinx JSON).
 *   Taken. Google Chrome is used the same way where Edge was removed (allowed in the EEA).
 * - KCEF/JCEF (about 100 MB on first use): not needed while Edge or Chrome is there; not built.
 */

/** A browser Prism can start for a web sign-in, or for a page it never shows. */
interface WebBrowser {
    /** True when a browser is on this computer. */
    val available: Boolean

    /**
     * Starts one with an empty profile of its own ([visible]: a small window of its own; else headless, never shown),
     * on `about:blank`. Null when there is no browser, or it didn't answer.
     */
    suspend fun open(visible: Boolean): BrowserWindow?

    /**
     * Deletes every browser profile left on disk (a crash's, a sign-out's), when no window of this browser is open or
     * starting. False when one is (nothing is deleted then).
     */
    fun clean(): Boolean = true
}

/** A browser Prism started. [close] ends it and deletes its profile, cookies and all. */
interface BrowserWindow : AutoCloseable {
    val cdp: Cdp

    /** False once the browser has gone (the listener closed its window). */
    val alive: Boolean

    /** The browser's own user agent ("HeadlessChrome" put back as "Chrome", so a page sees an ordinary browser). */
    suspend fun userAgent(): String = cdp.call("Browser.getVersion")["userAgent"].str().orEmpty().replace("HeadlessChrome", "Chrome")

    /** Attaches to the first page (made if there is none); its session id, for page commands. */
    suspend fun page(): String {
        val targets = (cdp.call("Target.getTargets")["targetInfos"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val id = targets.firstOrNull { it["type"].str() == "page" }?.get("targetId").str()
            ?: cdp.call("Target.createTarget", obj("url" to "about:blank"))["targetId"].str()
            ?: throw java.io.IOException("no page")
        return cdp.call("Target.attachToTarget", obj("targetId" to id, "flatten" to true))["sessionId"].str() ?: throw java.io.IOException("no page")
    }
}

internal fun kotlinx.serialization.json.JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * Edge (or Chrome) started by Prism with a profile folder under [profilesDir] that is deleted when it closes; stale
 * ones (a crash) are deleted before the first start ([clean]). The profile shares nothing with the listener's own
 * browser: no cookies, no history, no sign-ins. Sound is muted, sync, extensions and background updates are off.
 * Every window open is known ([killAll]: Prism's exit ends them and deletes their profiles).
 */
class EdgeBrowser(
    private val profilesDir: File,
    private val find: () -> File? = ::installedBrowser,
    private val startMs: Long = 20_000,
    /** Starts the browser process (a test's own stand-in). */
    private val launch: (List<String>) -> Process = { args ->
        ProcessBuilder(args).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    },
) : WebBrowser {
    override val available: Boolean get() = find() != null

    /** Windows of this browser open or starting now; [clean] waits for none. */
    private var busy = 0
    @Volatile private var cleanedOnce = false

    @Synchronized
    override fun clean(): Boolean {
        if (busy > 0) return false
        profilesDir.listFiles()?.forEach { it.deleteRecursively() }
        cleanedOnce = true
        return true
    }

    override suspend fun open(visible: Boolean): BrowserWindow? = withContext(Dispatchers.IO) {
        val exe = find() ?: return@withContext null
        val dir: File
        synchronized(this@EdgeBrowser) {
            // A crash's profiles go before the first start, never while another window of ours is open.
            if (!cleanedOnce) clean()
            busy++
            dir = File(profilesDir, "p" + UUID.randomUUID().toString().take(8)).apply { mkdirs() }
        }
        var p: Process? = null
        var window: EdgeWindow? = null
        try {
            p = launch(arguments(exe, dir, visible))
            val started = p
            val port = withTimeoutOrNull(startMs) {
                val f = File(dir, "DevToolsActivePort")
                while (started.isAlive) {
                    val lines = runCatching { f.readLines() }.getOrNull()
                    if (lines != null && lines.size >= 2 && lines[0].toIntOrNull() != null) return@withTimeoutOrNull lines[0].trim() to lines[1].trim()
                    delay(50)
                }
                null
            } ?: return@withContext null
            val cdp = runCatching { WebSocketCdp.connect("ws://127.0.0.1:${port.first}${port.second}") }.getOrNull() ?: return@withContext null
            window = EdgeWindow(started, dir, cdp) { w -> windowGone(w) }
            OPEN.add(window)
            window
        } finally {
            // Whatever ended the start (no port, no answer, a cancel, any throwable): the browser and its profile go.
            if (window == null) {
                kill(p, dir)
                synchronized(this@EdgeBrowser) { busy-- }
            }
        }
    }

    private fun windowGone(w: EdgeWindow) {
        if (OPEN.remove(w)) synchronized(this) { busy-- }
    }

    private class EdgeWindow(private val process: Process, private val dir: File, override val cdp: Cdp, private val gone: (EdgeWindow) -> Unit) : BrowserWindow {
        override val alive: Boolean get() = process.isAlive
        override fun close() {
            runCatching { kotlinx.coroutines.runBlocking { withTimeoutOrNull(2_000) { cdp.call("Browser.close") } } }
            cdp.close()
            end(process, dir)
            gone(this)
        }

        /** Prism is quitting: no goodbye to the browser, it is ended at once. */
        fun killNow() {
            cdp.close()
            kill(process, dir)
            gone(this)
        }
    }

    companion object {
        /** Every window open now, of every [EdgeBrowser]. */
        private val OPEN: MutableSet<EdgeWindow> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** How many windows are open now (tests). */
        val openCount: Int get() = OPEN.size

        /** Prism's exit: every browser it started is ended now and its profile deleted (AppShutdown). */
        fun killAll() { OPEN.toList().forEach { runCatching { it.killNow() } } }

        fun arguments(exe: File, profile: File, visible: Boolean): List<String> = listOf(
            exe.path,
            "--user-data-dir=${profile.path}",
            "--remote-debugging-port=0",
            "--no-first-run", "--no-default-browser-check", "--disable-sync", "--disable-extensions",
            "--disable-background-networking", "--disable-component-update", "--mute-audio",
        ) + if (visible) listOf("--app=about:blank", "--window-size=500,780") else listOf("--headless=new", "about:blank")

        /** Ends the browser, given a moment to close by itself (after Browser.close), and deletes its profile. */
        private fun end(p: Process, dir: File) {
            val kids = runCatching { p.descendants().toList() }.getOrDefault(emptyList())
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                kids.forEach { it.destroyForcibly() }
                p.destroyForcibly()
                p.waitFor(3, TimeUnit.SECONDS)
            }
            kids.filter { it.isAlive }.forEach { it.destroyForcibly() }
            delete(dir)
        }

        /** Ends the browser at once (its children too) and deletes its profile. */
        private fun kill(p: Process?, dir: File) {
            if (p != null) {
                val kids = runCatching { p.descendants().toList() }.getOrDefault(emptyList())
                kids.forEach { it.destroyForcibly() }
                p.destroyForcibly()
                runCatching { p.waitFor(3, TimeUnit.SECONDS) }
                kids.filter { it.isAlive }.forEach { it.destroyForcibly() }
            }
            delete(dir)
        }

        /** Deletes [dir] once nothing holds its files (a browser's last process may take a moment to let go). */
        private fun delete(dir: File) {
            repeat(20) { if (!dir.exists() || dir.deleteRecursively()) return; Thread.sleep(100) }
        }

        /** Edge where Windows put it, else Chrome; null when neither is on this computer. */
        fun installedBrowser(): File? {
            // Mac port: Chrome, then Edge, then Brave, in /Applications or the user's own Applications folder.
            if (System.getProperty("os.name").orEmpty().startsWith("Mac")) {
                val apps = listOf("/Applications", System.getProperty("user.home", "") + "/Applications")
                val names = listOf("Google Chrome", "Microsoft Edge", "Brave Browser")
                return names.flatMap { n -> apps.map { File("$it/$n.app/Contents/MacOS/$n") } }.firstOrNull { it.canExecute() }
            }
            val roots = listOfNotNull(System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA"))
            val paths = roots.map { "$it\\Microsoft\\Edge\\Application\\msedge.exe" } + roots.map { "$it\\Google\\Chrome\\Application\\chrome.exe" }
            return paths.map(::File).firstOrNull { it.isFile }
        }
    }
}
