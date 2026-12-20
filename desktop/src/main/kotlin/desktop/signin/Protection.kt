package desktop.signin

import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import java.io.File

/**
 * Where the sign-in lives: the data folder `%LOCALAPPDATA%\Prism`, or `-Dprism.data=<folder>` (tests, checks).
 * A tiny resolver of this branch's own; the orchestrator merges it with the shared `DesktopPaths` (same rule).
 */
internal object SignInPaths {
    fun dataDir(): File {
        System.getProperty("prism.data")?.takeIf { it.isNotBlank() }?.let { return File(it) }
        // Mac port: the same folder as everything else (desktop.data.DesktopPaths), never a Windows-style AppData.
        if (System.getProperty("os.name").orEmpty().startsWith("Mac")) return desktop.data.DesktopPaths.resolve()
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home", "."), "AppData/Local").path
        return File(local, "Prism")
    }
}

/** Seals bytes so only this Windows user can open them again. */
interface Protector {
    fun protect(plain: ByteArray): ByteArray
    /** The plain bytes, or null when [sealed] isn't ours (another user's, another PC's, altered or not sealed at all). */
    fun unprotect(sealed: ByteArray): ByteArray?
}

/**
 * Windows' own per-user protection (DPAPI, `CryptProtectData` in the current user's scope) through JNA. [purpose] is
 * mixed in as extra entropy, so a blob sealed for one Prism file can't be passed off as another.
 */
class Dpapi(private val purpose: String) : Protector {
    private val entropy = "Prism desktop · $purpose".toByteArray()

    override fun protect(plain: ByteArray): ByteArray =
        Crypt32Util.cryptProtectData(plain, entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, "Prism", null)

    override fun unprotect(sealed: ByteArray): ByteArray? =
        runCatching { Crypt32Util.cryptUnprotectData(sealed, entropy, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, null) }.getOrNull()
}

/**
 * A small file sealed with a [Protector]: a fixed header ([magic] and a version byte) and the sealed bytes. Written
 * to a side file and moved into place, so a crash never leaves half a file.
 */
internal class SealedFile(val file: File, private val magic: String, private val protector: Protector) {
    private val header = magic.toByteArray() + byteArrayOf(VERSION)

    fun write(plain: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(header + protector.protect(plain))
        runCatching {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }.getOrElse {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** The plain bytes; null when there's no file, or it isn't one of ours that opens for this user. */
    fun read(): ByteArray? {
        if (!file.isFile || file.length() > MAX_BYTES) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.size <= header.size || !bytes.copyOfRange(0, header.size).contentEquals(header)) return null
        return protector.unprotect(bytes.copyOfRange(header.size, bytes.size))
    }

    /** Gone, the side file too. True when nothing is left. */
    fun delete(): Boolean {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.delete()
        file.delete()
        return !file.exists() && !tmp.exists()
    }

    companion object {
        const val VERSION: Byte = 1
        /** Far over what a sign-in or a list of pairings takes. */
        const val MAX_BYTES = 1L shl 20
    }
}
