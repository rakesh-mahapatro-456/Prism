package desktop.signin

import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Mac port: the Mac's stand-in for [Dpapi]. One random 256-bit key lives in the user's login Keychain (a generic
 * password, service [SERVICE]); files are sealed with AES-GCM under it, [purpose] mixed in as associated data, so a blob
 * sealed for one Prism file can't be passed off as another. Like DPAPI, only this user on this Mac can open them.
 *
 * The Keychain is reached through Apple's own `/usr/bin/security` tool, so no native code of our own.
 */
class MacKeychain(private val purpose: String) : Protector {
    private val aad = "Prism desktop · $purpose".toByteArray()

    override fun protect(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key(create = true), "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        return iv + cipher.doFinal(plain)
    }

    override fun unprotect(sealed: ByteArray): ByteArray? = runCatching {
        if (sealed.size <= IV_BYTES) return null
        val key = key(create = false) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        cipher.updateAAD(aad)
        cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }.getOrNull()

    companion object {
        const val SERVICE = "Prism desktop"
        private const val ACCOUNT = "data-key"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private val random = SecureRandom()
        private val lock = Any()
        @Volatile private var cached: ByteArray? = null

        /** The key from the Keychain, made and stored on first use when [create]; null when there's none to open with. */
        private fun key(create: Boolean): ByteArray? {
            cached?.let { return it }
            synchronized(lock) {
                cached?.let { return it }
                val found = security("find-generic-password", "-s", SERVICE, "-a", ACCOUNT, "-w")
                    ?.trim()?.takeIf { it.length == 64 }?.let(::fromHex)
                if (found != null) return found.also { cached = it }
                if (!create) return null
                val made = ByteArray(32).also { random.nextBytes(it) }
                // -U updates an item left half-made; the key is hex, as `security -w` reads and prints text.
                security("add-generic-password", "-U", "-s", SERVICE, "-a", ACCOUNT, "-w", toHex(made))
                    ?: throw IllegalStateException("The Keychain refused Prism's key")
                return made.also { cached = it }
            }
        }

        /** Runs Apple's `security` tool; its output, or null when it failed. */
        private fun security(vararg args: String): String? = runCatching {
            val p = ProcessBuilder(listOf("/usr/bin/security") + args).redirectErrorStream(false).start()
            val out = p.inputStream.bufferedReader().readText()
            p.errorStream.close()
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
            if (p.exitValue() == 0) out else null
        }.getOrNull()

        private fun toHex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        private fun fromHex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}

/** The protector for this computer: the Keychain on a Mac, DPAPI on Windows. */
fun platformProtector(purpose: String): Protector =
    if (System.getProperty("os.name").orEmpty().startsWith("Mac")) MacKeychain(purpose) else Dpapi(purpose)
