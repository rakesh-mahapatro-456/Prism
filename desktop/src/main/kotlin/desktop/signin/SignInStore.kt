package desktop.signin

import com.prism.music.connect.Handoff
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.prism.music.data.prefs.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** The YouTube Music account this computer is signed in to: what the UI shows (never the cookie). */
data class Account(val name: String, val email: String, val avatar: String)

/**
 * The phone's sign-in keys (the backup's "Accounts" part, [Handoff.SIGN_IN_KEYS]), as plain values. [authUser] is the
 * Google account's place in the session (0 = the first). The cookie is never logged: [toString] leaves it out.
 */
@Serializable
data class SignIn(
    val cookie: String,
    val visitorData: String = "",
    val dataSyncId: String = "",
    val authUser: Int = 0,
    val accountName: String = "",
    val accountEmail: String = "",
    val accountAvatar: String = "",
) {
    val account: Account get() = Account(accountName, accountEmail, accountAvatar)

    override fun toString(): String = "SignIn(account=$accountName, cookie=<${cookie.length} chars>)"

    companion object {
        const val MAX_COOKIE = 16 * 1024
        const val MAX_TEXT = 4 * 1024

        /**
         * A sign-in from the phone's keys ([values]: plain values by the phone's setting names), checked the way the
         * phone's TV side does (Handoff.signIn): only the sign-in keys are read, the cookie is required. On top of that:
         * - the cookie must hold a YouTube session (a `SAPISID=` or `__Secure-3PAPISID=` pair with a value, as the
         *   phone's own sign-in looks for) and only characters a request header takes ([headerSafe]), or it's refused;
         * - the visitor id and data sync id go into headers too: one that isn't header-safe is dropped;
         * - the picture is kept only from Google's own image servers ([googleImage]);
         * - everything is cut to a sensible length.
         * Null when it isn't a sign-in.
         */
        fun from(values: Map<String, String>): SignIn? {
            val v = values.filterKeys { it in Handoff.SIGN_IN_KEYS }
            val cookie = v["cookie"]?.trim().orEmpty()
            if (cookie.isEmpty() || cookie.length > MAX_COOKIE || !headerSafe(cookie) || !hasSession(cookie)) return null
            fun text(key: String) = v[key].orEmpty().filterNot { it.isISOControl() }.trim().take(MAX_TEXT)
            fun header(key: String) = v[key].orEmpty().trim().takeIf { it.length <= MAX_TEXT && headerSafe(it) }.orEmpty()
            return SignIn(
                cookie = cookie,
                visitorData = header("visitor_data"),
                dataSyncId = header("data_sync_id"),
                authUser = v["auth_user"]?.trim()?.toIntOrNull()?.takeIf { it in 0..99 } ?: 0,
                accountName = text("account_name").take(200),
                accountEmail = text("account_email").take(320),
                accountAvatar = text("account_avatar").takeIf(::googleImage).orEmpty(),
            )
        }

        /** What OkHttp takes in a header value: a tab and printable ASCII, nothing else. */
        fun headerSafe(s: String): Boolean = s.all { it == '\t' || it in ' '..'~' }

        /** The cookie holds a YouTube session: a `SAPISID` or `__Secure-3PAPISID` pair with a value. */
        fun hasSession(cookie: String): Boolean = cookie.split(';').any { part ->
            val eq = part.indexOf('=')
            eq > 0 && part.substring(0, eq).trim() in SESSION_NAMES && part.substring(eq + 1).trim().isNotEmpty()
        }

        /**
         * A picture link from Google's own image servers (the hosts the phone allows a peer's pictures from,
         * Song.fromPeer): https, one of those hosts, no user or odd port. Anything else would have the computer fetch
         * whatever a tampered backup or phone named.
         */
        fun googleImage(url: String): Boolean {
            val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
            val host = u.host?.lowercase() ?: return false
            return u.scheme.equals("https", ignoreCase = true) && u.rawUserInfo == null && (u.port == -1 || u.port == 443) &&
                IMAGE_HOSTS.any { host.endsWith(it) }
        }

        /**
         * Whether [a] and [b] are the same Google account (and the same channel in it): by email when both have one,
         * else by the data sync id when both have one. Not knowing counts as different.
         */
        fun sameAccount(a: SignIn, b: SignIn): Boolean {
            val emails = a.accountEmail.isNotBlank() && b.accountEmail.isNotBlank()
            val syncs = a.dataSyncId.isNotBlank() && b.dataSyncId.isNotBlank()
            if (!emails && !syncs) return false
            if (emails && !a.accountEmail.equals(b.accountEmail, ignoreCase = true)) return false
            if (syncs && a.dataSyncId != b.dataSyncId) return false
            return true
        }

        private val SESSION_NAMES = setOf("SAPISID", "__Secure-3PAPISID")
        private val IMAGE_HOSTS = listOf(".googleusercontent.com", ".ggpht.com", ".ytimg.com")

        /**
         * The phone's values as it sends and backs them up: each with its kind in front ("s:…" text, "i:3" a number;
         * BackupValue on the phone). Returns plain values for [from]; a value of another kind, or with none, is left out.
         */
        fun untag(tagged: Map<String, String>): Map<String, String> = tagged.mapNotNull { (k, t) ->
            val kind = t.substringBefore(':', "")
            val text = t.substringAfter(':', "")
            when (kind) {
                "s" -> k to text
                "i", "l" -> text.toLongOrNull()?.let { k to it.toString() }
                else -> null
            }
        }.toMap()
    }
}

/** How a sign-in went: [Done] with the account, or [Refused] with why, in words for the listener. */
sealed interface SignInResult {
    data class Done(val account: Account) : SignInResult
    data class Refused(val reason: String) : SignInResult
}

/**
 * The computer's YouTube Music sign-in: kept sealed with Windows' per-user protection ([Protector], DPAPI) in
 * `sign-in.bin` in the data folder, and put into [settings] so the shared InnerTube code makes signed-in requests.
 * [account] is what the UI shows. Sign out wipes the file and the values.
 */
class SignInStore(
    private val settings: SettingsRepository,
    dataDir: File = SignInPaths.dataDir(),
    protector: Protector = platformProtector("sign-in"),
) {
    private val sealed = SealedFile(File(dataDir, FILE), MAGIC, protector)
    private val _account = MutableStateFlow<Account?>(null)
    /** The account signed in here, or null. */
    val account: StateFlow<Account?> = _account.asStateFlow()

    val signedIn: Boolean get() = _account.value != null

    val file: File get() = sealed.file

    /** At start: the kept sign-in, if there's one this user can open, into [settings]. Whether there was. */
    @Synchronized fun load(): Boolean {
        val s = sealed.read()?.let { runCatching { json.decodeFromString(SignIn.serializer(), it.decodeToString()) }.getOrNull() }
            ?.let { kept -> SignIn.from(kept.asValues()) }
        if (s == null) { apply(null); return false }
        apply(s)
        return true
    }

    /** Signs this computer in with the phone's keys ([values], plain: see [SignIn.from]); kept sealed on disk. */
    @Synchronized fun signInFrom(values: Map<String, String>): SignInResult {
        val s = SignIn.from(values) ?: return SignInResult.Refused(SignInStrings.NO_SIGN_IN)
        return runCatching {
            sealed.write(json.encodeToString(SignIn.serializer(), s).toByteArray())
            apply(s)
            SignInResult.Done(s.account)
        }.getOrElse { SignInResult.Refused(SignInStrings.COULD_NOT_SAVE) }
    }

    /** Signs in with [s] (checked again on the way in, as [signInFrom]). */
    fun signIn(s: SignIn): SignInResult = signInFrom(s.asValues())

    /** The same from values as the phone sends and backs them up ("s:…", "i:…"). */
    fun signInFromTagged(tagged: Map<String, String>): SignInResult = signInFrom(SignIn.untag(tagged))

    /**
     * What the phone does after a fresh sign-in: the visitor id and data sync id from YouTube's page for this cookie
     * ([sessionInfo], InnerTube.sessionInfo) when the phone didn't send them, and the account's name, email and picture
     * ([accountInfo], YouTubeMusic.accountInfo) when they're missing. Saved when anything changed. Network; call it
     * off the UI thread. A failure leaves the sign-in as it is.
     */
    suspend fun fillIn(
        sessionInfo: suspend (cookie: String) -> Pair<String?, String?>,
        accountInfo: suspend () -> Account?,
    ) {
        val start = current() ?: return
        var s = start
        if (s.visitorData.isBlank() || s.dataSyncId.isBlank()) {
            val (visitor, dataSync) = runCatching { sessionInfo(s.cookie) }.getOrDefault(null to null)
            s = s.copy(
                visitorData = s.visitorData.ifBlank { visitor.orEmpty() },
                dataSyncId = s.dataSyncId.ifBlank { dataSync.orEmpty() },
            )
        }
        if (s.accountName.isBlank()) {
            runCatching { accountInfo() }.getOrNull()?.let { a ->
                s = s.copy(accountName = a.name, accountEmail = s.accountEmail.ifBlank { a.email }, accountAvatar = s.accountAvatar.ifBlank { a.avatar })
            }
        }
        if (s == start) return
        synchronized(this) {
            // Signed out, or signed in again, meanwhile: leave it.
            if (current()?.cookie != start.cookie) return
            signInFrom(s.asValues())
        }
    }

    /** Signs out: the file is wiped and the values leave [settings]. True when nothing is left behind. */
    @Synchronized fun signOut(): Boolean {
        apply(null)
        return sealed.delete()
    }

    @Volatile private var kept: SignIn? = null

    /** The sign-in in force here, or null. Never shown or logged (it holds the cookie). */
    internal fun current(): SignIn? = kept

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(SignIn?, SignIn?) -> Unit>()

    /**
     * Calls [listener] with each change of the sign-in (before, after), in order, as it happens and before [account]
     * shows it: none is skipped, so a sign-out between two sign-ins is always seen. Called with this store held: keep it
     * short, and don't sign in or out from it.
     */
    fun onChange(listener: (previous: SignIn?, now: SignIn?) -> Unit) { listeners += listener }

    /**
     * Puts [s] into [settings] under the phone's own key names (or takes the sign-in out of them), and waits until the
     * settings read it, so a request right after is signed in (or not). The settings' store keeps these keys in memory
     * only, never in its file (androidx.datastore.preferences.SecretKeys): this sealed file is where they live.
     */
    private fun apply(s: SignIn?) {
        val before = kept
        kept = s
        // A listener that fails doesn't stop the sign-in (nothing is printed here: the sign-in code never prints).
        if (before != s) listeners.forEach { l -> runCatching { l(before, s) } }
        runBlocking {
            settings.editNow { p ->
                if (s == null) {
                    SIGN_IN_KEYS.forEach { p.remove(it) }
                    p.remove(AUTH_USER)
                } else {
                    p[COOKIE] = s.cookie
                    p[VISITOR_DATA] = s.visitorData
                    p[DATA_SYNC_ID] = s.dataSyncId
                    p[AUTH_USER] = s.authUser
                    p[ACCOUNT_NAME] = s.accountName
                    p[ACCOUNT_EMAIL] = s.accountEmail
                    p[ACCOUNT_AVATAR] = s.accountAvatar
                }
            }
            withTimeoutOrNull(LANDS_MS) {
                settings.flow.first { it.cookie == s?.cookie.orEmpty() && it.authUser == (s?.authUser ?: 0) && it.dataSyncId == s?.dataSyncId.orEmpty() }
            }
        }
        _account.value = s?.account
    }

    private fun SignIn.asValues(): Map<String, String> = mapOf(
        "cookie" to cookie, "visitor_data" to visitorData, "data_sync_id" to dataSyncId, "auth_user" to authUser.toString(),
        "account_name" to accountName, "account_email" to accountEmail, "account_avatar" to accountAvatar,
    )

    companion object {
        const val FILE = "sign-in.bin"
        private const val MAGIC = "PRSI"
        /** How long a sign-in waits for the settings to read it back (they do in a moment; a stopped app never). */
        private const val LANDS_MS = 5_000L

        // The phone's setting names for the sign-in (Settings.kt's K; Handoff.SIGN_IN_KEYS).
        private val COOKIE = stringPreferencesKey("cookie")
        private val VISITOR_DATA = stringPreferencesKey("visitor_data")
        private val DATA_SYNC_ID = stringPreferencesKey("data_sync_id")
        private val AUTH_USER = intPreferencesKey("auth_user")
        private val ACCOUNT_NAME = stringPreferencesKey("account_name")
        private val ACCOUNT_EMAIL = stringPreferencesKey("account_email")
        private val ACCOUNT_AVATAR = stringPreferencesKey("account_avatar")
        private val SIGN_IN_KEYS = listOf(COOKIE, VISITOR_DATA, DATA_SYNC_ID, ACCOUNT_NAME, ACCOUNT_EMAIL, ACCOUNT_AVATAR)
        private val json = Json { ignoreUnknownKeys = true }
    }
}
