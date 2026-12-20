package desktop.os

import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * This computer's own name, as its owner sees it: Windows' COMPUTERNAME; on a Mac (Mac port) the name in System Settings
 * → General → Sharing ("Rakesh's MacBook Air", by `scutil --get ComputerName`), not the network host name
 * ("Rakeshs-MacBook-Air.local"); else the host name. Null when none is known.
 */
object ComputerName {
    val value: String? by lazy {
        System.getenv("COMPUTERNAME")?.trim()?.takeIf { it.isNotEmpty() }
            ?: (if (MacWindow.isMac) macName() else null)
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun macName(): String? = runCatching {
        val p = ProcessBuilder("/usr/sbin/scutil", "--get", "ComputerName").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0) out.takeIf { it.isNotEmpty() } else null
    }.getOrNull()
}
