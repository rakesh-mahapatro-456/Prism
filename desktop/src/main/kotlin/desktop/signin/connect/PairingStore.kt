package desktop.signin.connect

import com.prism.music.sync.control.SyncAccount
import com.prism.music.sync.control.SyncPairings
import com.prism.music.sync.control.SyncPeer
import desktop.signin.platformProtector
import desktop.signin.Protector
import desktop.signin.SealedFile
import desktop.signin.SignInPaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * This computer's side of Prism Connect pairings: its own device id and, per paired phone, the pairing's key (as the
 * phone keeps them in its "connect_handoff" prefs). Kept sealed for this Windows user ([Protector], DPAPI) in
 * `connect-pairings.bin`; a file that doesn't open starts afresh (a new id, so phones simply pair again).
 */
class PairingStore(
    dataDir: File = SignInPaths.dataDir(),
    protector: Protector = platformProtector("connect-pairings"),
) {
    /**
     * [sync]: a sync pairing too (plan-sync.md section Q): set after the phone's sign-in, or a pairing from Settings →
     * Sync. [suspended]: found synced with another YouTube account (SyncAccountCheck); a new sync pairing lifts it.
     * [kind]: what the device said it was when it paired with its code ("phone", "tv"; "" before 1.9.0).
     */
    @Serializable
    private data class Paired(
        val name: String, val key: String, val sync: Boolean = false, val suspended: Boolean = false,
        /** The account (SyncAccount.stored) this sync mark was made under; null while the id wasn't known. */
        val account: String? = null,
        val kind: String = "",
    )

    @Serializable
    private data class Data(
        val me: String, val pairs: Map<String, Paired> = emptyMap(),
        /** Before per-mark records: the one account all marks were made under; moved onto the marks when read. */
        val syncAccount: String? = null,
    )

    private val sealed = SealedFile(File(dataDir, FILE), MAGIC, protector)
    private var data: Data = sealed.read()
        ?.let { runCatching { json.decodeFromString(Data.serializer(), it.decodeToString()) }.getOrNull() }
        ?.takeIf { it.me.isNotBlank() }
        ?.let { d -> if (d.syncAccount == null) d else d.copy(pairs = d.pairs.mapValues { (_, p) -> if (p.sync && p.account == null) p.copy(account = d.syncAccount) else p }, syncAccount = null) }
        ?: Data(UUID.randomUUID().toString()).also { fresh -> runCatching { sealed.write(json.encodeToString(Data.serializer(), fresh).toByteArray()) } }

    private val _phones = MutableStateFlow(data.pairs.mapValues { it.value.name })
    /** Paired phones (id → name) as they change, for the sign-in page's list. */
    val phones: StateFlow<Map<String, String>> = _phones.asStateFlow()

    private val _sync = MutableStateFlow(listSync())
    /** Sync pairings (by name), as they change: Settings → Sync's list. */
    val syncPeers: StateFlow<List<SyncPeer>> = _sync.asStateFlow()

    private val _suspended = MutableStateFlow(listSuspended())
    /** Sync pairings suspended (another YouTube account), as they change. */
    val suspendedPeers: StateFlow<Set<String>> = _suspended.asStateFlow()

    /** This computer's id on the link ([com.prism.music.connect.HMsg.Challenge.device]). */
    val device: String get() = data.me

    @Synchronized fun secretFor(device: String): String? = data.pairs[device]?.key

    /** Paired phones: id → name. */
    @Synchronized fun paired(): Map<String, String> = data.pairs.mapValues { it.value.name }

    @Synchronized fun save(device: String, name: String, secret: String, kind: String = "") {
        // The most a list keeps (oldest first out): a computer pairs with a few phones, not hundreds.
        // A pairing (again) under this id starts over: no sync mark (nor its suspension or account) and no kind. The id
        // is only what the device says, so whatever paired before under it doesn't hand its mark on; the setup marks it
        // again when it asked for sync (the sign-in page, Settings → Sync), under this moment's account.
        val pairs = (data.pairs - device).entries.toList().takeLast(MAX_PAIRS - 1).associate { it.key to it.value } + (device to Paired(name, secret, kind = kind))
        data = data.copy(pairs = pairs)
        write()
    }

    /**
     * Marks a paired phone as a sync pairing, made under [account] (SyncAccount.key; null while signed out or the id
     * isn't known: the mark then takes the next account that arrives, never an older one's). Nothing when it isn't paired.
     */
    @Synchronized fun markSync(device: String, account: String? = null) {
        val p = data.pairs[device] ?: return
        data = data.copy(pairs = data.pairs + (device to p.copy(sync = true, suspended = false, account = account?.let(SyncAccount::stored))))
        write()
    }

    /**
     * Takes a sync mark off again: the phone never heard that it was made. Only while the pairing is still the one it was
     * made on ([secret]); one made since keeps its own.
     */
    @Synchronized fun unmarkSync(device: String, secret: String) {
        val p = data.pairs[device]?.takeIf { it.sync && it.key == secret } ?: return
        data = data.copy(pairs = data.pairs + (device to p.copy(sync = false, suspended = false, account = null)))
        write()
    }

    /**
     * This computer's account key is now [now] (SyncAccount.key): marks made under another account are dropped (those
     * phones keep their Connect pairing but have to scan again for sync); marks made while the id wasn't known take
     * [now]. Null (signed out, or the id not known yet) changes nothing: absent to present is no change. True when
     * marks were dropped.
     */
    @Synchronized fun accountChanged(now: String?): Boolean {
        now ?: return false
        val mine = SyncAccount.stored(now)
        var dropped = false
        var changed = false
        val pairs = data.pairs.mapValues { (_, p) ->
            when {
                !p.sync -> p
                p.account == null -> { changed = true; p.copy(account = mine) }
                p.account == mine -> p
                else -> { dropped = true; changed = true; p.copy(sync = false, suspended = false, account = null) }
            }
        }
        if (changed) { data = data.copy(pairs = pairs); write() }
        return dropped
    }

    /**
     * Signed in to another account straight from the last (AccountChange.SWITCHED), even while the new id isn't known
     * yet: every sync mark goes with its account record. Marks made after it take the new account when its id arrives.
     */
    @Synchronized fun accountSwitched() {
        if (data.pairs.values.none { it.sync }) return
        data = data.copy(pairs = data.pairs.mapValues { it.value.copy(sync = false, suspended = false, account = null) })
        write()
    }

    @Synchronized fun isSync(device: String): Boolean = data.pairs[device]?.sync == true

    @Synchronized fun isSuspended(device: String): Boolean = data.pairs[device]?.let { it.sync && it.suspended } == true

    /** Suspends a sync pairing (SyncAccountCheck found another YouTube account); nothing when it isn't one. */
    @Synchronized fun suspendSync(device: String) {
        val p = data.pairs[device]?.takeIf { it.sync } ?: return
        data = data.copy(pairs = data.pairs + (device to p.copy(suspended = true)))
        write()
    }

    /** What [device] was when it paired with its code; null when nothing was kept. */
    @Synchronized fun kindOf(device: String): String? = data.pairs[device]?.kind?.takeIf { it.isNotEmpty() }

    /** Right after a code-confirmed pairing only: what [device] said it is (kept only when nothing is kept yet). */
    @Synchronized fun pairedKind(device: String, kind: String) {
        val p = data.pairs[device] ?: return
        if (p.kind.isNotEmpty() || kind.isEmpty()) return
        data = data.copy(pairs = data.pairs + (device to p.copy(kind = kind)))
        write()
    }

    /** Forgets one phone: it has to pair again (with a code shown here) before it can send a sign-in. */
    @Synchronized fun forget(device: String) {
        data = data.copy(pairs = data.pairs - device)
        write()
    }

    /** Forgets every phone. */
    @Synchronized fun forgetAll() {
        data = data.copy(pairs = emptyMap())
        write()
    }

    /** Kept sealed; the list shown follows what's in force even when the file couldn't be written. */
    private fun write() {
        _phones.value = data.pairs.mapValues { it.value.name }
        _sync.value = listSync()
        _suspended.value = listSuspended()
        sealed.write(json.encodeToString(Data.serializer(), data).toByteArray())
    }

    private fun listSuspended(): Set<String> = data.pairs.filterValues { it.sync && it.suspended }.keys

    private fun listSync(): List<SyncPeer> =
        data.pairs.filterValues { it.sync }.map { SyncPeer(it.key, it.value.name) }.sortedBy { it.name.lowercase() }

    /**
     * This store as sync's [SyncPairings] (one store, so forgetting here forgets the sign-in page's pairing too); marks
     * are made under [account] (SyncAccount.key now).
     */
    fun asSyncPairings(account: () -> String? = { null }): SyncPairings =
        object : SyncPairings {
            override val peers: StateFlow<List<SyncPeer>> get() = syncPeers
            override fun mark(peer: SyncPeer) = markSync(peer.id, account())
            override fun forget(id: String) = this@PairingStore.forget(id)
            override fun keyFor(id: String): String? = if (isSync(id) && !isSuspended(id)) secretFor(id) else null
            override val suspended: StateFlow<Set<String>> get() = suspendedPeers
            override fun suspend(id: String) = suspendSync(id)
        }

    companion object {
        const val FILE = "connect-pairings.bin"
        private const val MAGIC = "PRCP"
        private const val MAX_PAIRS = 16
        private val json = Json { ignoreUnknownKeys = true }
    }
}
