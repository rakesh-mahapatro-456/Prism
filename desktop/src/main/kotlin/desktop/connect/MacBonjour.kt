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

    /**
     * Browses [type] through Bonjour (`dns-sd -B`), each new service looked up (`dns-sd -L`, its port and TXT record;
     * its addresses from the TXT's "a" and the system's lookup of its host): JmDNS on a Mac didn't hear the phone's
     * announcements while macOS itself did. [onLost] gets the service's name.
     */
    fun browse(type: String, onFound: (FoundService) -> Unit, onLost: (String) -> Unit): Closeable? = runCatching {
        val t = ServiceFinder.short(type)
        val p = ProcessBuilder("/usr/bin/dns-sd", "-B", t, "local.").redirectErrorStream(true).start()
        if (p.waitFor(300, TimeUnit.MILLISECONDS)) return null
        running += p
        Thread({
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    val m = BROWSE_LINE.find(line) ?: return@forEachLine
                    val (op, name) = m.destructured
                    if (op == "Add") Thread({ lookUp(t, name)?.let(onFound) }, "prism-bonjour-look").apply { isDaemon = true }.start()
                    else onLost(name)
                }
            }
        }, "prism-bonjour-browse").apply { isDaemon = true }.start()
        Closeable { running -= p; p.destroy() }
    }.getOrNull()

    /** One service's port, TXT record and addresses; null when it didn't answer within a few seconds. */
    private fun lookUp(type: String, name: String): FoundService? = runCatching {
        val p = ProcessBuilder("/usr/bin/dns-sd", "-L", name, type, "local.").redirectErrorStream(true).start()
        running += p
        try {
            val lines = java.util.concurrent.LinkedBlockingQueue<String>()
            Thread({ runCatching { p.inputStream.bufferedReader().forEachLine { lines.put(it) } } }, "prism-bonjour-read").apply { isDaemon = true }.start()
            val deadline = System.currentTimeMillis() + 5_000
            var host: String? = null
            var port = 0
            while (System.currentTimeMillis() < deadline) {
                val line = lines.poll(deadline - System.currentTimeMillis(), TimeUnit.MILLISECONDS) ?: break
                if (host == null) {
                    REACHED.find(line)?.let { host = it.groupValues[1].removeSuffix("."); port = it.groupValues[2].toInt() }
                    continue
                }
                // The line after "can be reached at" is the TXT record.
                val attrs = txt(line)
                val addresses = (attrs["a"]?.split(',').orEmpty().mapNotNull { a -> runCatching { java.net.InetAddress.getByName(a.trim()) }.getOrNull() } +
                    runCatching { java.net.InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList()))
                return ServiceFinder.found(type, name, port, addresses, attrs.toList())
            }
            null
        } finally { running -= p; p.destroy() }
    }.getOrNull()

    /** dns-sd's TXT line: space-separated key=value, a space inside written "\ ", other bytes as "\DDD" (decimal). */
    internal fun txt(line: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val cur = StringBuilder()
        fun flush() { cur.toString().takeIf { it.isNotEmpty() }?.let { kv -> out[kv.substringBefore('=')] = kv.substringAfter('=', "") }; cur.clear() }
        var i = 0
        val bytes = java.io.ByteArrayOutputStream()
        fun take() { if (bytes.size() > 0) { cur.append(bytes.toString(Charsets.UTF_8)); bytes.reset() } }
        while (i < line.length) {
            val c = line[i]
            when {
                c == '\\' && i + 3 < line.length && line.substring(i + 1, i + 4).all { it.isDigit() } -> { bytes.write(line.substring(i + 1, i + 4).toInt()); i += 4; continue }
                c == '\\' && i + 1 < line.length -> { take(); cur.append(line[i + 1]); i += 2; continue }
                c == ' ' -> { take(); flush() }
                else -> { take(); cur.append(c) }
            }
            i++
        }
        take(); flush()
        return out
    }

    /** "18:26:36.752  Add  2  11 local.  _prismconnect._tcp.  Prism · Rakesh's A001T" */
    private val BROWSE_LINE = Regex("""^\S+\s+(Add|Rmv)\s+\d+\s+\d+\s+\S+\s+\S+\s+(.+)$""")
    /** "… can be reached at Android_VGCQZV8I.local.:47321 (interface 11)" */
    private val REACHED = Regex("""can be reached at (\S+?):(\d+)""")
}
