package desktop.connect

import com.prism.music.connect.Lan
import java.io.Closeable
import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

/**
 * A service found on the home network by mDNS / DNS-SD: [type] as "_prismconnect._tcp", its instance [name], the
 * addresses it answers on, its [port] and its TXT [attrs]. Everything here comes from the network, so it is cut to
 * size ([ServiceFinder.MAX_ATTRS], [ServiceFinder.MAX_VALUE]) and only local addresses are kept.
 */
data class FoundService(
    val type: String,
    val name: String,
    val hosts: List<InetAddress>,
    val port: Int,
    val attrs: Map<String, String>,
)

/**
 * Finding and announcing services on the home network: the desktop's stand-in for Android's NsdManager, behind a door
 * tests fake ([JmdnsFinder] is the real one). Types are written without ".local." ("_prismconnect._tcp").
 */
interface ServiceFinder : Closeable {
    /** Reports services of [type] as they're found ([onFound], again when they change) and go ([onLost], by name). */
    fun browse(type: String, onFound: (FoundService) -> Unit, onLost: (String) -> Unit): Closeable

    /** Announces this computer's service; closing the result takes it back. */
    fun advertise(type: String, name: String, port: Int, attrs: Map<String, String>): Closeable

    companion object {
        const val MAX_ATTRS = 24
        const val MAX_VALUE = 256
        const val MAX_NAME = 63

        /** "_x._tcp" → "_x._tcp.local." (JmDNS's form); a full one stays. */
        fun full(type: String): String = if (type.endsWith(".local.")) type else type.trimEnd('.') + ".local."

        /** "_x._tcp.local." → "_x._tcp". */
        fun short(type: String): String = type.removeSuffix(".").removeSuffix(".local")

        /** A resolved [ServiceInfo] as a [FoundService] ([found]'s rules). */
        fun found(info: ServiceInfo): FoundService? = found(
            info.type, info.name, info.port, info.inet4Addresses.toList() + info.inet6Addresses.toList(),
            info.propertyNames.toList().take(MAX_ATTRS).map { it to info.getPropertyString(it).orEmpty() },
        )

        /**
         * A service as it was found: null without a port or a local address. Attributes past the most kept are dropped,
         * long values cut; a name is cut to a DNS label's length.
         */
        fun found(type: String, name: String, port: Int, addresses: List<InetAddress>, attrs: List<Pair<String, String>>): FoundService? {
            if (port !in 1..65_535) return null
            val hosts = addresses
                .filter { !it.isLoopbackAddress && !it.isAnyLocalAddress && !it.isMulticastAddress && Lan.isLocal(it) }
                .distinct()
            if (hosts.isEmpty()) return null
            val kept = LinkedHashMap<String, String>()
            for ((k, v) in attrs.take(MAX_ATTRS)) kept[k.take(MAX_VALUE)] = v.take(MAX_VALUE)
            return FoundService(short(type), name.filterNot { it.isISOControl() }.take(MAX_NAME), hosts, port, kept)
        }
    }
}

/**
 * mDNS on one network card ([bind]: the home card's address, [NetworkCard]) through JmDNS. Opening it opens a multicast
 * socket on that card; it isn't made until a page that finds devices is open, or "Available to other devices" is on.
 */
class JmdnsFinder(private val bind: InetAddress, hostName: String) : ServiceFinder {
    private val jmdns: JmDNS = JmDNS.create(bind, hostName.filter { it.isLetterOrDigit() || it == '-' }.take(40).ifBlank { "prism-desktop" })

    override fun browse(type: String, onFound: (FoundService) -> Unit, onLost: (String) -> Unit): Closeable {
        // Mac port: Bonjour browses too (desktop.connect.MacBonjour): JmDNS alone didn't hear the phone on a Mac.
        val bonjour = if (System.getProperty("os.name").orEmpty().startsWith("Mac")) MacBonjour.browse(type, onFound, onLost) else null
        val jm = browseJmdns(type, onFound, onLost)
        return Closeable { runCatching { bonjour?.close() }; jm.close() }
    }

    private fun browseJmdns(type: String, onFound: (FoundService) -> Unit, onLost: (String) -> Unit): Closeable {
        val full = ServiceFinder.full(type)
        val listener = object : ServiceListener {
            override fun serviceAdded(event: ServiceEvent) { jmdns.requestServiceInfo(event.type, event.name, RESOLVE_MS) }
            override fun serviceRemoved(event: ServiceEvent) { onLost(event.name) }
            override fun serviceResolved(event: ServiceEvent) { event.info?.let(ServiceFinder::found)?.let(onFound) }
        }
        jmdns.addServiceListener(full, listener)
        return Closeable { runCatching { jmdns.removeServiceListener(full, listener) } }
    }

    override fun advertise(type: String, name: String, port: Int, attrs: Map<String, String>): Closeable {
        // Mac port: macOS's own Bonjour (mDNSResponder) owns mDNS there, and JmDNS's announcements didn't reach the
        // phone; Apple's dns-sd tool registers the service with Bonjour instead. Browsing stays with JmDNS.
        if (System.getProperty("os.name").orEmpty().startsWith("Mac")) MacBonjour.advertise(type, name.take(ServiceFinder.MAX_NAME), port, attrs)?.let { return it }
        val info = ServiceInfo.create(ServiceFinder.full(type), name.take(ServiceFinder.MAX_NAME), port, 0, 0, attrs)
        jmdns.registerService(info)
        return Closeable { runCatching { jmdns.unregisterService(info) } }
    }

    override fun close() { runCatching { jmdns.close() } }

    private companion object { const val RESOLVE_MS = 3_000L }
}
