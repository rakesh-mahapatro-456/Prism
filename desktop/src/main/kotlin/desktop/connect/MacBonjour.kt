package desktop.connect

import java.io.Closeable
import java.util.concurrent.TimeUnit

/**
 * Mac port: a service announced through macOS's own Bonjour, by Apple's `/usr/bin/dns-sd -R` (it stays registered while
 * the tool runs). No native code of our own. The tool is ended when the announcement closes, and at exit at the latest.
 */
internal object MacBonjour {
    private val running = java.util.Collections.synchronizedSet(mutableSetOf<Process>())

    init {
        Runtime.getRuntime().addShutdownHook(Thread({ running.toList().forEach { it.destroy() } }, "prism-bonjour-exit"))
    }

    /** Registers [name] as [type] ("_x._tcp") on [port] with [attrs] as its TXT record; null when dns-sd won't start. */
    fun advertise(type: String, name: String, port: Int, attrs: Map<String, String>): Closeable? = runCatching {
        val txt = attrs.map { (k, v) -> "$k=$v" }
        val cmd = listOf("/usr/bin/dns-sd", "-R", name, ServiceFinder.short(type), "local", port.toString()) + txt
        val p = ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        // A tool that ends at once didn't register (a bad name or type): fall back to JmDNS.
        if (p.waitFor(300, TimeUnit.MILLISECONDS)) return null
        running += p
        Closeable { running -= p; p.destroy(); runCatching { p.waitFor(2, TimeUnit.SECONDS) } }
    }.getOrNull()
}
