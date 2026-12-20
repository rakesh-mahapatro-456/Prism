package desktop.signin.connect

import com.prism.music.R
import com.prism.music.connect.HMsg
import com.prism.music.connect.HWire
import com.prism.music.connect.Handoff
import com.prism.music.connect.HandoffPeer
import com.prism.music.connect.Lan
import com.prism.music.connect.LinkGate
import com.prism.music.connect.LinkKeys
import com.prism.music.connect.PairingCode
import com.prism.music.connect.Passkey
import com.prism.music.connect.SealedChannel
import com.prism.music.connect.X25519
import com.prism.music.tr
import desktop.signin.Account
import desktop.signin.SignIn
import desktop.signin.SignInResult
import desktop.signin.SignInStore
import desktop.signin.SignInStrings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** What happened on the link lately, for the sign-in page. */
sealed interface ConnectNote {
    /** Paired; with [sync], for sync alone (Settings → Sync's pairing): no sign-in follows. */
    data class Paired(val from: String, val sync: Boolean = false) : ConnectNote
    data class SignedIn(val from: String, val account: Account) : ConnectNote
    data class Refused(val from: String, val reason: String) : ConnectNote
    /** A phone whose Prism can't send a sign-in to a computer yet: it was told to update. */
    data class PhoneTooOld(val from: String) : ConnectNote
}

/** A paired phone's sign-in was kept, and its link asked for sync (HMsg.SignIn.sync): a sync pairing on both sides. */
data class PeerDone(val device: String, val name: String, val from: InetAddress? = null)

/**
 * A phone asked, inside the sealed session, to mark its pairing for sync (HMsg.SyncMark): [fresh] it paired with the
 * code on this very connection (never an older key only proved); [verdict] the account check of this session
 * (SyncAccountCheck); [here] this computer's name, for the words the phone shows.
 */
data class SyncAsk(
    val device: String, val name: String, val fresh: Boolean, val verdict: com.prism.music.sync.control.SyncAccountCheck.Verdict, val here: String,
    /** The address the phone's pairing connection came from (its first address for sync). */
    val from: InetAddress? = null,
)

/**
 * A paired phone wants to sign this computer in to another account than the one it's signed in to: the page asks
 * ([ConnectReceiver.answerSwitch]) before anything is replaced.
 */
class PendingSwitch(val from: String, val current: Account, val incoming: Account) {
    internal val answer = CompletableFuture<Boolean>()
}

/**
 * The computer's side of Prism Connect, for signing in from the phone (plan D5). While the sign-in page is open it
 * listens on the Connect port and takes, from a phone on this network:
 * - a pairing, with the six-digit code shown here (in the QR link too), checked in the protocol's twenty rounds; one
 *   at a time;
 * - then the phone's sign-in, only from a phone that proved its pairing, every line sealed (the shared link code:
 *   [LinkKeys], [Passkey], [SealedChannel], [X25519]; the connection itself is the desktop's own [DesktopLink]).
 * Nothing else: a move, a remote's button, a Look, "Bring your Prism" are all turned down.
 *
 * It never says it is a TV. Its challenge carries `"kind":"computer"`, a field today's phones skip (their JSON ignores
 * unknown keys), and it asks the phone for its own kind: a phone that sends none has a Prism that can't send a sign-in
 * to a computer, and is told to update ([SignInStrings.PHONE_TOO_OLD]) instead of pairing to no end; anything but a
 * phone is turned away. When both sides say a kind, the kinds are bound into the handshake's transcript (see
 * [transcript]), the way the TV flags are.
 *
 * [stop] ends the listener, every connection being served and a question on the page; a sign-in that arrives after it
 * is not taken. One already taken still gets its answer ([finishing]): the sign-in page puts its panel away, and stops
 * listening, the moment the account is there. Every connection has a deadline, also after the phone proved its pairing.
 */
class ConnectReceiver(
    private val store: SignInStore,
    private val pairings: PairingStore,
    /** The name phones show for this computer. */
    val name: String = defaultName(),
    private val handshakeMs: Long = HandoffPeer.HANDSHAKE_MS,
    private val pairWaitMs: Int = HandoffPeer.PAIR_WAIT_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    /** A fresh sign-in arrived and was kept (the page then fills in what the phone didn't send). */
    private val onSignedIn: (Account) -> Unit = {},
    /** How long a paired phone has, once proved, to send its sign-in. */
    private val signedMs: Long = SIGNED_MS,
    /** How long the page's "Switch account?" waits for an answer. */
    private val switchWaitMs: Long = SWITCH_WAIT_MS,
    /** Connections from this computer itself: only tests take them. */
    private val allowLoopback: Boolean = false,
    /** Listening stopped on its own (the network went away under it): why, in words for the page. */
    private val onFailed: (String) -> Unit = {},
    private val openServer: (port: Int, bind: InetAddress?) -> ServerSocket = { p, b -> ServerSocket(p, 50, b) },
    private val acceptRetryMs: Long = 200,
    /** A phone's sign-in was kept and its link asked for sync: sync's setup marks the pairing (only that, for now). */
    private val onPeer: (PeerDone) -> Unit = {},
    /**
     * After a mark ([onPeer], [onSyncMark]) was answered: whether the phone heard it. Heard, both sides are marked and the
     * first sync can start; not heard, this side's mark is off again already.
     */
    private val onSyncAnswered: (PeerDone, heard: Boolean) -> Unit = { _, _ -> },
    /** How long an answer (and the phone's word that it heard it) may take once its request was taken, [stop] or not. */
    private val finishMs: Long = FINISH_MS,
    /**
     * A phone asked to mark its new pairing for sync: null when this side marked it (the phone then marks its own),
     * otherwise why not, in words for the phone. Nothing is marked by default.
     */
    private val onSyncMark: (SyncAsk) -> String? = { SignInStrings.ONLY_SIGN_IN },
    /**
     * A phone paired and what it was pairing for didn't come (its "no", or a line lost on the way): how long until the
     * page shows a fresh code again. Its sign-in is still taken after that.
     */
    private val freshCodeMs: Long = FRESH_CODE_MS,
) {
    private val code = PairingCode()
    /** The code a phone types (or reads from the QR link) to pair; null when not taking pairings. */
    val pairingCode: StateFlow<String?> = code.value

    private val _note = MutableStateFlow<ConnectNote?>(null)
    val note: StateFlow<ConnectNote?> = _note.asStateFlow()

    private val _switch = MutableStateFlow<PendingSwitch?>(null)
    /** A paired phone's sign-in to another account, waiting for the page's answer. */
    val switch: StateFlow<PendingSwitch?> = _switch.asStateFlow()

    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false
    /** The networks a phone may call from (the bound address's own), or null to fall back to the local-network check. */
    @Volatile private var admitted: List<Pair<InetAddress, Int>>? = null
    private val links = LinkGate(MAX_LINKS, MAX_LINKS_PER_ADDRESS) { s -> serve(s) }
    private val live: MutableSet<DesktopLink> = ConcurrentHashMap.newKeySet()
    /** Those of [live] whose request was taken and is being answered: [stop] leaves them, for [finishMs] at most. */
    private val finishing: MutableSet<DesktopLink> = ConcurrentHashMap.newKeySet()
    private val pairing = AtomicBoolean(false)
    private val pairAsks = HashMap<String, java.util.ArrayDeque<Long>>()
    private var tooOldAt: Long? = null
    /** Which wait for a fresh code counts ([freshCodeLater]): moved on by whatever settles or ends it. */
    private val freshCode = java.util.concurrent.atomic.AtomicInteger()

    /** The port it listens on, or null when it isn't. */
    val port: Int? get() = server?.localPort

    /** The address it listens on, or null when it isn't. */
    val boundAddress: InetAddress? get() = server?.inetAddress

    /**
     * Starts listening on [port] (the Connect port; any free one when that's taken) at [bind] (the computer's address
     * on the home network; tests pass 127.0.0.1; null: every address) and opens a pairing code. The port, or null
     * when it couldn't listen.
     */
    @Synchronized fun start(bind: InetAddress? = null, port: Int = Handoff.PORT): Int? {
        server?.let { reopen(); return it.localPort }
        val ss = runCatching { openServer(port, bind) }.getOrNull()
            ?: runCatching { openServer(0, bind) }.getOrNull()
            ?: return null
        server = ss
        admitted = bind?.takeUnless { it.isAnyLocalAddress || it.isLoopbackAddress }?.let(::networksOf)
        running = true
        code.open()
        _note.value = null
        Thread({ acceptLoop(ss) }, "prism-connect-accept").apply { isDaemon = true }.start()
        return ss.localPort
    }

    private fun acceptLoop(ss: ServerSocket) {
        var failures = 0
        while (true) {
            val s = try {
                ss.accept()
            } catch (_: Exception) {
                if (ss.isClosed || server !== ss) return
                // A passing error (the network blinking): try again shortly; one that stays ends listening, said on the page.
                if (++failures >= MAX_ACCEPT_FAILURES) { failed(ss); return }
                runCatching { Thread.sleep(acceptRetryMs * failures) }
                continue
            }
            failures = 0
            if (!admits(s.inetAddress, admitted, allowLoopback)) { runCatching { s.close() }; continue }
            links.take(s)
        }
    }

    @Synchronized private fun failed(ss: ServerSocket) {
        if (server !== ss) return
        stop()
        onFailed(SignInStrings.LINK_STOPPED)
    }

    /** A fresh code (to pair another phone, or after one paired). */
    fun reopen(): String = code.open()

    /** Takes no more pairings, but still listens for a paired phone's sign-in. */
    @Synchronized fun closePairing() { freshCode.incrementAndGet(); code.close() }

    /**
     * The code was used up by a phone that paired, and the sign-in (or sync mark) it paired for hasn't come: in
     * [freshCodeMs] there's a fresh one, so the page isn't left "waiting" with nothing to scan (1.9.0 check, Q2). Not
     * while the page asks "Switch account?".
     */
    private fun freshCodeLater() {
        val mine = freshCode.incrementAndGet()
        Thread({
            runCatching {
                var waits = true
                while (waits) {
                    Thread.sleep(freshCodeMs)
                    synchronized(this) {
                        waits = running && freshCode.get() == mine && _switch.value != null
                        if (!waits && running && freshCode.get() == mine && code.value.value == null) {
                            code.open()
                            // Not "Waiting for the sign-in…" under a code to scan: it isn't coming by itself any more.
                            if ((_note.value as? ConnectNote.Paired)?.sync == false) _note.value = null
                        }
                    }
                }
            }
        }, "prism-connect-code").apply { isDaemon = true }.start()
    }

    /**
     * Stops listening, puts the code away and ends every connection being served; a question on the page says no. A
     * request already taken still gets its answer ([finishing]), unless [all] (the app is closing).
     */
    @Synchronized fun stop(all: Boolean = false) {
        running = false
        freshCode.incrementAndGet()
        code.close()
        runCatching { server?.close() }
        server = null
        _switch.value?.answer?.complete(false)
        closeAll(if (all) live else live.filter { it !in finishing })
    }

    /** Takes [link]'s request, unless stopped meanwhile: from here on it gets its answer, within [finishMs]. */
    @Synchronized private fun take(link: DesktopLink): Boolean {
        if (!running || link.closed) return false
        finishing.add(link)
        link.deadline(finishMs)
        return true
    }

    /** The page's answer to [switch]: yes replaces the account signed in here. */
    fun answerSwitch(yes: Boolean) {
        _switch.value?.answer?.complete(yes)
    }

    /** One connection, blocking (the accept loop runs it on a thread of its own). */
    fun serve(socket: Socket) {
        runCatching { socket.tcpNoDelay = true }
        val link = DesktopLink(socket, SEALED_MAX_LINE)
        live.add(link)
        try {
            // Stopped meanwhile (stop() ends what it finds in [live]; this one came after).
            if (running) serve(link)
        } catch (_: Exception) {
            // A dropped or junk connection: nothing to do.
        } finally {
            live.remove(link)
            finishing.remove(link)
            link.close()
        }
    }

    private fun serve(link: DesktopLink) {
        link.deadline(handshakeMs)
        link.timeout(8_000)
        val helloLine = link.readLine() ?: return
        val hello = HWire.decode(helloLine) as? HMsg.Hello ?: return
        val theirKind = kindOf(helloLine)
        val theirKey = LinkKeys.unhex(hello.key)
        if (hello.version != Handoff.VERSION || theirKey?.size != 32 || !isNonce(hello.nonce) || !isDevice(hello.device)) {
            link.send(HMsg.Denied(tr(R.string.both_devices_need_the_latest_prism))); return
        }
        val them = hello.name.filterNot { it.isISOControl() }.trim().take(60).ifBlank { tr(R.string.another_device) }
        if (theirKind.isEmpty()) {
            link.send(HMsg.Denied(SignInStrings.PHONE_TOO_OLD))
            noteTooOld(them)
            return
        }
        if (theirKind != PHONE) { link.send(HMsg.Denied(SignInStrings.ONLY_PHONE)); return }
        // A phone never says it is a TV; and a device kept as something else than a phone is refused (it would have to
        // pair again, with a code, to change).
        if (hello.tv || pairings.kindOf(hello.device).let { it != null && it != PHONE }) { link.send(HMsg.Denied(SignInStrings.ONLY_PHONE)); return }
        val mine = X25519.newPrivateKey()
        val myKey = LinkKeys.hex(X25519.publicKey(mine))
        val nonce = LinkKeys.hex(LinkKeys.nonce())
        val me = pairings.device
        link.sendRaw(challengeLine(me, nonce, myKey))
        val shared = X25519.shared(mine, theirKey) ?: return
        val t = transcript(hello.device, me, hello.key, myKey, hello.nonce, nonce, hello.tv, false, theirKind, KIND)

        var fresh = false
        val pairingKey: ByteArray = when (val m = link.read()) {
            is HMsg.Auth -> {
                val key = pairings.secretFor(hello.device)?.let(LinkKeys::unhex)
                if (key == null || !LinkKeys.same(LinkKeys.proof(key, "c", t).toByteArray(), m.mac.toByteArray())) {
                    Thread.sleep(400)
                    link.send(HMsg.Denied(SignInStrings.NOT_PAIRED_ANY_MORE.format(them, name), unpaired = true))
                    return
                }
                key
            }
            HMsg.PairRequest -> (pair(link, hello.device, them, t, shared, mine, theirKey) ?: return).also { fresh = true }
            else -> return
        }
        // Proved: a paired phone. It still has only so long to send its sign-in.
        link.deadline(signedMs)
        link.send(HMsg.AuthOk(LinkKeys.proof(pairingKey, "s", t)))
        val (toReceiver, toCaller) = LinkKeys.sessionKeys(shared, pairingKey, t)
        link.channel = SealedChannel(sendKey = toCaller, receiveKey = toReceiver)
        link.timeout(20_000)
        // This phone used the code up: until what it paired for is here, a fresh one is on its way.
        if (fresh) freshCodeLater()
        when (val cmd = link.read()) {
            is HMsg.SignIn -> takeSignIn(link, hello.device, them, cmd)
            // Pairing only (the phone then sends its sign-in on a connection of its own).
            HMsg.Ok -> _note.value = ConnectNote.Paired(them)
            // Settings → Sync's pairing: the account check inside this sealed session (keyed by its key), then this
            // side marks, and only then says so; the phone marks its side on that word alone.
            is HMsg.SyncMark -> {
                if (!take(link)) return
                val key = LinkKeys.hex(pairingKey)
                val verdict = com.prism.music.sync.control.SyncAccountCheck.verify(toReceiver, identity(), cmd.acct, theyAreCaller = true)
                val before = pairings.isSync(hello.device)
                val why = runCatching { onSyncMark(SyncAsk(hello.device, them, fresh, verdict, name, link.remoteAddress)) }
                    .getOrElse { if (!before) runCatching { pairings.unmarkSync(hello.device, key) }; SignInStrings.ONLY_SIGN_IN }
                if (why == null) {
                    answered(link, PeerDone(hello.device, them, link.remoteAddress), key.takeIf { !before }, link.send(HMsg.SyncMarked), cmd.ack) {
                        // A fresh code still follows: the page says how to sign in too, by scanning it.
                        _note.value = ConnectNote.Paired(them, sync = true)
                    }
                } else {
                    link.send(HMsg.Denied(why))
                }
            }
            null -> Unit
            else -> link.send(HMsg.Denied(SignInStrings.ONLY_SIGN_IN))
        }
    }

    /**
     * A pairing: one at a time, within the tries allowed, with the code's rounds; kept only once the phone proved the
     * new key. The key, or null when it didn't pair (a code that matched but was never proved is replaced by a fresh one).
     */
    private fun pair(
        link: DesktopLink, device: String, them: String, t: String, shared: ByteArray, mine: ByteArray, theirKey: ByteArray,
    ): ByteArray? {
        val c = code.value.value ?: run { link.send(HMsg.Denied(SignInStrings.NOT_PAIRING.format(name))); return null }
        if (!pairAllowed(link.remote)) { link.send(HMsg.Denied(SignInStrings.TOO_MANY_TRIES)); return null }
        if (!pairing.compareAndSet(false, true)) { link.send(HMsg.Denied(SignInStrings.PAIRING_BUSY)); return null }
        var ended = false
        var proved = false
        try {
            link.send(HMsg.EnterCode)
            link.deadline(pairWaitMs + handshakeMs)
            link.timeout(pairWaitMs)
            val matched = confirmCode(link, c, own = X25519.publicKey(mine), other = theirKey)
            ended = true
            if (!code.ended(c, matched)) {
                // The slot is free again before the pause that slows guessing.
                pairing.set(false)
                Thread.sleep(700)
                link.send(HMsg.Denied(SignInStrings.CODE_DIDNT_MATCH))
                return null
            }
            val key = LinkKeys.pairingKey(shared, t)
            link.send(HMsg.Paired)
            link.deadline(handshakeMs)
            link.timeout(10_000)
            // The phone now proves the new key, as on any later connection; only then is the pairing kept.
            val proof = link.read() as? HMsg.Auth ?: return null
            if (!LinkKeys.same(LinkKeys.proof(key, "c", t).toByteArray(), proof.mac.toByteArray())) return null
            pairings.save(device, them, LinkKeys.hex(key), kind = PHONE)
            proved = true
            return key
        } finally {
            if (!ended) code.ended(c, false)
            // The code was used up by a phone that never proved its key: a fresh one, so the page isn't left waiting.
            else if (!proved && running && code.value.value == null) code.open()
            pairing.set(false)
        }
    }

    /**
     * A sync mark's answer went ([sent]): kept once the phone says it heard it ([acks]; a phone that never says so is
     * taken to have heard), otherwise taken off again, so one side alone never counts the two as paired for sync.
     * [key]: the pairing's, for taking the mark off; null when it was marked before this exchange (that mark stays).
     * Blocking.
     */
    private fun answered(link: DesktopLink, peer: PeerDone, key: String?, sent: Boolean, acks: Boolean, heard: () -> Unit = {}) {
        val ok = sent && (!acks || link.read() == HMsg.Ok)
        if (ok) heard() else if (key != null) runCatching { pairings.unmarkSync(peer.device, key) }
        runCatching { onSyncAnswered(peer, ok) }
    }

    /** A paired phone's sign-in: checked, asked about when it's another account, then kept (unless stopped meanwhile). */
    private fun takeSignIn(link: DesktopLink, device: String, them: String, cmd: HMsg.SignIn) {
        fun refuse(reason: String) {
            link.send(HMsg.Denied(reason))
            _note.value = ConnectNote.Refused(them, reason)
        }
        val incoming = SignIn.from(SignIn.untag(cmd.values)) ?: return refuse(SignInStrings.NO_SIGN_IN)
        val current = store.current()
        if (current != null && !SignIn.sameAccount(current, incoming)) {
            link.deadline(switchWaitMs + signedMs)
            if (!askSwitch(them, current.account, incoming.account)) return refuse(SignInStrings.SWITCH_DECLINED)
        }
        val key = pairings.secretFor(device).orEmpty()
        // Atomic with stop(): once it has run, nothing more is taken. Taken first, then kept: keeping it is what makes the
        // page go, and its stop() must find this connection taken.
        val r = synchronized(this) { if (take(link)) store.signIn(incoming) else null } ?: return
        when (r) {
            is SignInResult.Done -> {
                // The sync mark first, then the Ok the phone marks its side on; a mark that fails is said, not hidden.
                val peer = PeerDone(device, them, link.remoteAddress)
                // Read after the sign-in was kept: another account's sign-in has taken the older marks off by now.
                val before = pairings.isSync(device)
                val marked = !cmd.sync || runCatching { onPeer(peer) }.isSuccess
                if (!marked && !before) runCatching { pairings.unmarkSync(device, key) }
                val sent = link.send(if (marked) HMsg.Ok else HMsg.Denied(com.prism.music.tr(com.prism.music.R.string.d_sync_mark_failed, name)))
                freshCode.incrementAndGet()
                _note.value = ConnectNote.SignedIn(them, r.account)
                onSignedIn(r.account)
                if (cmd.sync && marked) answered(link, peer, key.takeIf { !before }, sent, cmd.ack)
            }
            is SignInResult.Refused -> refuse(r.reason)
        }
    }

    private fun askSwitch(from: String, current: Account, incoming: Account): Boolean {
        val p = PendingSwitch(from, current, incoming)
        synchronized(this) {
            if (!running) return false
            _switch.value?.answer?.complete(false)
            _switch.value = p
        }
        return try {
            p.answer.get(switchWaitMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        } finally {
            _switch.compareAndSet(p, null)
        }
    }

    /**
     * "Update Prism on your phone", from a hello anyone could send: it never covers what a proved phone did (Paired,
     * Signed in, Refused), and comes at most once every [TOO_OLD_NOTE_MS].
     */
    private fun noteTooOld(them: String) {
        synchronized(_note) {
            val shown = _note.value
            if (shown != null && shown !is ConnectNote.PhoneTooOld) return
            val now = clock()
            val last = tooOldAt
            if (last != null && now - last in 0L until TOO_OLD_NOTE_MS) return
            tooOldAt = now
            _note.value = ConnectNote.PhoneTooOld(them)
        }
    }

    /** The challenge as the phone's [HMsg.Challenge] (never a TV) plus this computer's kind. */
    private fun challengeLine(me: String, nonce: String, myKey: String): String {
        val base = HWire.json.encodeToJsonElement(HMsg.serializer(), HMsg.Challenge(name, me, nonce, myKey, tv = false)).jsonObject
        return HWire.json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), kotlinx.serialization.json.JsonObject(base + ("kind" to JsonPrimitive(KIND))))
    }

    /** The receiving half of the code's twenty rounds (HandoffPeer.confirmCode with caller = false). */
    private fun confirmCode(link: DesktopLink, code: String, own: ByteArray, other: ByteArray): Boolean {
        for (round in 0 until Passkey.ROUNDS) {
            val bit = Passkey.bit(code, round)
            val n = LinkKeys.nonce()
            val myCommit = Passkey.commit(n, "s", own, other, bit)
            val theirCommit = (link.read() as? HMsg.Commit)?.c ?: return false
            link.send(HMsg.Commit(myCommit))
            val revealed = (link.read() as? HMsg.Reveal)?.n?.let(LinkKeys::unhex) ?: return false
            if (!Passkey.opens(theirCommit, revealed, "c", other, own, bit)) return false
            link.send(HMsg.Reveal(LinkKeys.hex(n)))
        }
        return true
    }

    /** As the phone: 5 tries at a code a minute from one address, 20 from all. Counts the try. */
    private fun pairAllowed(from: String): Boolean = synchronized(pairAsks) {
        val now = clock()
        val it = pairAsks.values.iterator()
        while (it.hasNext()) {
            val q = it.next()
            while (q.isNotEmpty() && q.first < now - 60_000) q.removeFirst()
            if (q.isEmpty()) it.remove()
        }
        val mine = pairAsks[from]
        if ((mine?.size ?: 0) >= HandoffPeer.PAIR_ASKS_PER_MINUTE || pairAsks.values.sumOf { it.size } >= HandoffPeer.PAIR_ASKS_PER_MINUTE_ALL) return false
        pairAsks.getOrPut(from) { java.util.ArrayDeque() }.addLast(now)
        true
    }

    /**
     * The link a phone opens (its camera, from the QR code) to pair with this computer and then offer its sign-in:
     * the phone's own pairing link (Handoff.pairingLink): address, port, name, code and `s=1`. Spaces are %20, as the
     * phone's Uri reads them. Null when not listening or no code is open.
     *
     * [signIn]: `s=1`, the phone then offers its sign-in. `y=1` always: the pairing is for sync too (plan-sync.md
     * section Q), right away when the phone only pairs (Settings → Sync on a computer signed in already: [signIn] false),
     * otherwise once the sign-in is taken. Phones from before sync skip `y`.
     *
     * [syncPort]: the port this computer's sync listens on (`sp`), so the phone can call it straight away after pairing,
     * before any mDNS answer. Phones that don't know `sp` skip it.
     */
    fun pairingLink(host: String, signIn: Boolean = true, syncPort: Int? = null): String? {
        val p = port ?: return null
        val c = code.value.value ?: return null
        val sp = syncPort?.takeIf { it in 1_024..65_535 }?.let { "&sp=$it" }.orEmpty()
        return "prism://pair?h=${enc(host)}&p=$p&n=${enc(name)}&c=$c&${if (signIn) "s=1&" else ""}y=1$sp"
    }

    /** Where this computer stands for sync's check: signed out, signed in with the id not filled in yet, or known. */
    private fun identity(): com.prism.music.sync.control.SyncIdentity =
        com.prism.music.sync.control.SyncAccount.identity(store.current() != null, store.current()?.dataSyncId)

    companion object {
        /**
         * Closes each of [links], read as the set is now: a link that ends on its own meanwhile is skipped, never a crash
         * (a copy with toList() could count one link and then find none), and one that fails to close doesn't stop the rest.
         */
        internal fun closeAll(links: Iterable<java.io.Closeable>) {
            for (l in links) runCatching { l.close() }
        }

        /** What this side says it is in its challenge. */
        const val KIND = "computer"
        /** The only kind that may pair and send a sign-in. */
        const val PHONE = "phone"
        /** A sealed line's most: a sign-in is a few kilobytes (the phone's own links allow 4 MB, for whole queues). */
        const val SEALED_MAX_LINE = 64 * 1024
        const val SIGNED_MS = 30_000L
        const val SWITCH_WAIT_MS = 90_000L
        /** Long enough for "Send your sign-in?" to be read and answered on the phone. */
        const val FRESH_CODE_MS = 20_000L
        const val FINISH_MS = 15_000L
        const val TOO_OLD_NOTE_MS = 10_000L
        const val MAX_DEVICE = 64
        private const val MAX_ACCEPT_FAILURES = 5
        private const val MAX_LINKS = 6
        private const val MAX_LINKS_PER_ADDRESS = 3

        fun defaultName(): String {
            // Mac port: the Mac's own name (desktop.os.ComputerName), as COMPUTERNAME is on Windows.
            val pc = desktop.os.ComputerName.value
            return if (pc != null) "Prism on $pc" else "Prism on this computer"
        }

        /**
         * Whether a connection from [from] is served: never from this computer itself unless [allowLoopback] (tests);
         * from the bound address's own network ([nets]) when it listens on one address; otherwise (every address) from
         * the local network, as the phone's own server.
         */
        internal fun admits(from: InetAddress?, nets: List<Pair<InetAddress, Int>>?, allowLoopback: Boolean): Boolean {
            from ?: return false
            if (from.isLoopbackAddress) return allowLoopback
            if (nets != null) return Lan.sameNetwork(from, nets)
            return Lan.isLocal(from) || Lan.sameNetwork(from, Lan.ownNetworks())
        }

        /** [bind]'s own network (address and prefix length), or null when it can't be told. */
        private fun networksOf(bind: InetAddress): List<Pair<InetAddress, Int>>? = runCatching {
            NetworkInterface.getByInetAddress(bind)?.interfaceAddresses
                ?.filter { it.address == bind && it.networkPrefixLength > 0 }
                ?.map { it.address to it.networkPrefixLength.toInt() }
                ?.takeIf { it.isNotEmpty() }
        }.getOrNull()

        /** A hello's nonce: 16 bytes in hex. */
        internal fun isNonce(s: String): Boolean = s.length == 32 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

        /** A hello's device id: there, not too long, and nothing that could shift the transcript's fields. */
        internal fun isDevice(s: String): Boolean = s.isNotBlank() && s.length <= MAX_DEVICE && s.none { it == '|' || it.isISOControl() }

        /**
         * Everything both sides said, which every key and proof is bound to: the phone's transcript (HandoffPeer), and
         * when both sides said their kind, the kinds too (proposed for the phone in the same form, so only peers that
         * know kinds use it and older ones keep theirs).
         */
        internal fun transcript(
            callerDevice: String, receiverDevice: String, callerKey: String, receiverKey: String, callerNonce: String,
            receiverNonce: String, callerTv: Boolean, receiverTv: Boolean, callerKind: String, receiverKind: String,
        ): String {
            val base = "v${Handoff.VERSION}|$callerDevice|$receiverDevice|$callerKey|$receiverKey|$callerNonce|$receiverNonce|" +
                "${if (callerTv) 1 else 0}${if (receiverTv) 1 else 0}"
            return if (callerKind.isNotEmpty() && receiverKind.isNotEmpty()) "$base|k:$callerKind,$receiverKind" else base
        }

        /** The kind a hello says (lower-case letters only), or "" for none. */
        internal fun kindOf(line: String): String = runCatching {
            HWire.json.parseToJsonElement(line).jsonObject["kind"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.trim()?.lowercase()?.takeIf { it.length in 1..20 && it.all { ch -> ch in 'a'..'z' } }.orEmpty()

        /** One line (without its newline) read a byte at a time, so nothing past it is taken; null at the end or if too long. */
        internal fun readRawLine(input: InputStream, max: Int): String? {
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return null
                if (b == '\n'.code) return out.toString(Charsets.UTF_8.name())
                out.write(b)
                if (out.size() > max) return null
            }
        }

        private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
    }
}
