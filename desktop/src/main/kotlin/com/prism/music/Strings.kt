package com.prism.music

import java.util.Locale
import kotlin.math.abs

/**
 * Desktop strings: reads the phone's `values[-*]/strings.xml` (English + 31 translations, copied read-only at build time)
 * alongside the desktop's own `values[-*]/desktop_strings.xml` (`d_`-prefixed ids).
 *
 * Picks the language from `-Dprism.lang` (override for tests/checks) or Windows' user UI language
 * (`Locale.getDefault(Locale.Category.DISPLAY)`), loading only the active language lazily and falling back to English
 * when a key is missing or the language isn't supported.
 */
object Strings {
    private const val STRING_BASE = 0x7f100000
    private const val PLURAL_BASE = 0x7f110000

    /**
     * Phone string ids used inside shared `app/` files (such as `Settings.kt` enum labels) whose phone wording doesn't
     * fit a computer; redirected to desktop `d_*` strings so `app/` stays untouched.
     */
    internal val DESKTOP_OVERRIDES: Map<String, String> = mapOf(
        "a_big_cover_tap_it_for" to "d_override_big_cover_click",
        "as_now_they_come_back_when" to "d_override_bars_come_back",
        "lyrics_and_the_queue_get_the" to "d_override_immersive_controls",
        "lyrics_you_synced_on_this_phone" to "d_override_lyrics_synced_here",
        "the_phone_s_volume" to "d_override_system_volume",
        // desktop/finish-m4: the self-test's words for a computer (the checks themselves are shared), Customize Home's pin hint.
        "selftest_info" to "d_override_selftest_info",
        "selftest_fix_online" to "d_override_selftest_fix_online",
        "selftest_fix_solver" to "d_override_selftest_fix_solver",
        "to_pin_an_album_playlist_artist" to "d_override_to_pin_section",
    )

    /** Supported canonical keys mapped to Android resource folder names. */
    private val FOLDER_BY_KEY: Map<String, String> = mapOf(
        "en" to "values",
        "ar" to "values-ar",
        "bn" to "values-bn",
        "cs" to "values-cs",
        "de" to "values-de",
        "el" to "values-el",
        "es" to "values-es",
        "fa" to "values-fa",
        "fil" to "values-b+fil",
        "fr" to "values-fr",
        "he" to "values-iw",
        "hi" to "values-hi",
        "hu" to "values-hu",
        "id" to "values-in",
        "it" to "values-it",
        "ja" to "values-ja",
        "ko" to "values-ko",
        "ms" to "values-ms",
        "nl" to "values-nl",
        "pl" to "values-pl",
        "pt-BR" to "values-pt-rBR",
        "pt-PT" to "values-pt-rPT",
        "ro" to "values-ro",
        "ru" to "values-ru",
        "sv" to "values-sv",
        "th" to "values-th",
        "tr" to "values-tr",
        "uk" to "values-uk",
        "ur" to "values-ur",
        "vi" to "values-vi",
        "zh-Hans" to "values-zh-rCN",
        "zh-Hant" to "values-zh-rTW",
    )

    private data class Bundle(
        val key: String,
        val folder: String,
        val locale: Locale,
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
    )

    @Volatile private var testLanguageOverride: String? = null
    @Volatile private var activeBundle: Bundle? = null
    private val englishBundle: Bundle by lazy { loadBundle("en", "values", Locale.US) }

    /** Overrides the active language for tests (pass null to restore `-Dprism.lang` / system default). */
    fun setLanguageForTest(tag: String?) {
        testLanguageOverride = tag
    }

    /** Runs [block] with the active language set to [tag], restoring the previous override afterward. */
    inline fun <T> withLanguage(tag: String?, block: () -> T): T {
        val prev = currentLanguageOverride()
        setLanguageForTest(tag)
        return try {
            block()
        } finally {
            setLanguageForTest(prev)
        }
    }

    @PublishedApi
    internal fun currentLanguageOverride(): String? = testLanguageOverride

    /** Canonical language key for the currently selected language (e.g. `"de"`, `"pt-BR"`, `"zh-Hant"`, `"en"`). */
    fun activeLanguageKey(): String = currentBundle().key

    /** Active `Locale` used for formatting numbers and strings. */
    fun activeLocale(): Locale = currentBundle().locale

    /** Normalizes any BCP-47, Java, or Android qualifier tag into Prism's canonical language key. */
    internal fun canonicalKey(tag: String): String {
        val cleaned = tag.trim()
            .let { if (it.startsWith("b+")) it.drop(2).replace('+', '-') else it }
            .replace('_', '-')
            .replace(Regex("^([A-Za-z]{2,3})-r([A-Za-z]{2})$"), "$1-$2")
        if (cleaned.isEmpty()) return "en"
        val l = Locale.forLanguageTag(cleaned)
        val lang = when (val x = l.language.lowercase(Locale.ROOT)) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            "tl" -> "fil"
            else -> x
        }
        val region = l.country.uppercase(Locale.ROOT)
        return when (lang) {
            "zh" -> "zh-" + when {
                l.script.isNotEmpty() -> l.script.lowercase(Locale.ROOT).replaceFirstChar { it.uppercaseChar() }
                region in setOf("TW", "HK", "MO") -> "Hant"
                else -> "Hans"
            }
            "pt" -> if (region.isEmpty() || region == "BR") "pt-BR" else "pt-PT"
            else -> lang.ifEmpty { "en" }
        }
    }

    /** Maps a language tag to its Android resource folder (`values`, `values-de`, `values-b+fil`, etc.). */
    internal fun folderFor(tag: String): String = FOLDER_BY_KEY[canonicalKey(tag)] ?: "values"

    private fun desiredTag(): String {
        testLanguageOverride?.let { return it }
        System.getProperty("prism.lang")?.takeIf { it.isNotBlank() }?.let { return it }
        return Locale.getDefault(Locale.Category.DISPLAY).toLanguageTag()
    }

    private fun currentBundle(): Bundle {
        val tag = desiredTag()
        val key = canonicalKey(tag)
        val folder = FOLDER_BY_KEY[key] ?: "values"
        val resolvedKey = if (folder == "values") "en" else key
        if (folder == "values") return englishBundle
        activeBundle?.takeIf { it.folder == folder }?.let { return it }
        val locale = Locale.forLanguageTag(resolvedKey)
        return loadBundle(resolvedKey, folder, locale).also { activeBundle = it }
    }

    private fun loadBundle(key: String, folder: String, locale: Locale): Bundle {
        val strings = LinkedHashMap<String, String>()
        val plurals = LinkedHashMap<String, Map<String, String>>()
        readXml("/$folder/strings.xml")?.let { parseXml(it, strings, plurals) }
        readXml("/$folder/desktop_strings.xml")?.let { parseXml(it, strings, plurals) }
        return Bundle(key, folder, locale, strings, plurals)
    }

    private fun readXml(resourcePath: String): String? =
        Strings::class.java.getResourceAsStream(resourcePath)?.use { it.readBytes().decodeToString() }

    private val STRING_TAG = Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
    private val PLURALS_TAG = Regex("<plurals name=\"([^\"]+)\"[^>]*>(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL)
    private val ITEM_TAG = Regex("<item quantity=\"(\\w+)\">(.*?)</item>", RegexOption.DOT_MATCHES_ALL)

    internal fun parseXml(
        xml: String,
        stringsOut: MutableMap<String, String>,
        pluralsOut: MutableMap<String, Map<String, String>>,
    ) {
        for (m in STRING_TAG.findAll(xml)) {
            stringsOut[m.groupValues[1]] = unescape(m.groupValues[2])
        }
        for (p in PLURALS_TAG.findAll(xml)) {
            val forms = LinkedHashMap<String, String>()
            for (item in ITEM_TAG.findAll(p.groupValues[2])) {
                forms[item.groupValues[1]] = unescape(item.groupValues[2])
            }
            if (forms.isNotEmpty()) pluralsOut[p.groupValues[1]] = forms
        }
    }

    /** Unescapes XML entities and Android resource escapes as `aapt2` does. */
    internal fun unescape(raw: String): String {
        val decoded = raw
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\\\"")
            .replace("&apos;", "\\'")
            .replace("&amp;", "&")
        return compile(decoded)
    }

    /**
     * Android `aapt2` string compilation: unescapes `\'`, `\"`, `\n`, `\t`, `\uXXXX`, `\\`; preserves whitespace inside
     * `"quoted"` spans while collapsing unquoted whitespace runs to a single space and trimming edges.
     */
    internal fun compile(raw: String): String {
        val out = StringBuilder(raw.length)
        var quoted = false
        var space = false
        fun put(c: Char) {
            if (space && out.isNotEmpty()) out.append(' ')
            space = false
            out.append(c)
        }
        var i = 0
        while (i < raw.length) {
            val c = raw[i++]
            when {
                !quoted && c in " \t\n\u000B\u000C\r" -> space = true
                c == '"' -> quoted = !quoted
                c == '\\' && i < raw.length -> when (val e = raw[i++]) {
                    'n' -> put('\n')
                    't' -> put('\t')
                    'u' -> {
                        val hex = raw.substring(i, minOf(i + 4, raw.length)).takeWhile { it.isLetterOrDigit() }
                        hex.toIntOrNull(16)?.let { put(it.toChar()); i += hex.length } ?: put('u')
                    }
                    else -> put(e)
                }
                c == '\\' -> Unit
                else -> put(c)
            }
        }
        return out.toString()
    }

    /** CLDR cardinal plural category for integer [count] in Prism's canonical language [langKey]. */
    internal fun pluralCategory(langKey: String, count: Int): String {
        val n = abs(count)
        val n10 = n % 10
        val n100 = n % 100
        return when (langKey) {
            "ja", "ko", "zh-Hans", "zh-Hant", "th", "vi", "id", "ms" -> "other"
            "ar" -> when {
                n == 0 -> "zero"
                n == 1 -> "one"
                n == 2 -> "two"
                n100 in 3..10 -> "few"
                n100 in 11..99 -> "many"
                else -> "other"
            }
            "he" -> when (n) {
                1 -> "one"
                2 -> "two"
                else -> "other"
            }
            "fr", "pt-BR", "hi", "bn", "fa" -> if (n == 0 || n == 1) "one" else "other"
            "fil" -> if (n in 0..3 || (n10 != 4 && n10 != 6 && n10 != 9)) "one" else "other"
            "cs" -> when {
                n == 1 -> "one"
                n in 2..4 -> "few"
                else -> "other"
            }
            "pl" -> when {
                n == 1 -> "one"
                n10 in 2..4 && n100 !in 12..14 -> "few"
                (n != 1 && n10 in 0..1) || n10 in 5..9 || n100 in 12..14 -> "many"
                else -> "other"
            }
            "ro" -> when {
                n == 1 -> "one"
                n == 0 || n100 in 1..19 -> "few"
                else -> "other"
            }
            "ru", "uk" -> when {
                n10 == 1 && n100 != 11 -> "one"
                n10 in 2..4 && n100 !in 12..14 -> "few"
                n10 == 0 || n10 in 5..9 || n100 in 11..14 -> "many"
                else -> "other"
            }
            else -> if (n == 1) "one" else "other"
        }
    }

    /** The plural [id] for [n] in the active language (falling back to English), with [args] substituted. */
    fun plural(id: Int, n: Int, args: Array<out Any?>): String {
        val name = PLURAL_NAMES.getOrNull(id - PLURAL_BASE) ?: return "$n"
        val bundle = currentBundle()
        val forms = bundle.plurals[name]
        val (resolvedForms, langKey, locale) = if (forms != null) {
            Triple(forms, bundle.key, bundle.locale)
        } else {
            val enForms = englishBundle.plurals[name] ?: return "$n"
            Triple(enForms, "en", englishBundle.locale)
        }
        val cat = pluralCategory(langKey, n)
        val template = resolvedForms[cat] ?: resolvedForms["other"] ?: resolvedForms.values.firstOrNull() ?: return "$n"
        val formatArgs: Array<out Any?> = if (args.isEmpty()) arrayOf(n) else args
        return runCatching { String.format(locale, template, *formatArgs) }.getOrDefault(template)
    }

    /** The string [id] in the active language (falling back to English), with optional [args] substituted. */
    fun get(id: Int, args: Array<out Any?> = emptyArray()): String {
        val rawName = STRING_NAMES.getOrNull(id - STRING_BASE) ?: return "#$id"
        val name = DESKTOP_OVERRIDES[rawName] ?: rawName
        val bundle = currentBundle()
        val fromActive = bundle.strings[name]
        val (template, locale) = if (fromActive != null) {
            fromActive to bundle.locale
        } else {
            (englishBundle.strings[name] ?: name) to englishBundle.locale
        }
        val text = if (args.isEmpty()) template else runCatching { String.format(locale, template, *args) }.getOrDefault(template)
        return if (desktop.os.MacWindow.isMac) macKeys(text) else text
    }

    /** Mac port: shortcut names as a Mac writes them (Ctrl → ⌘, Alt+/Alt ← → ⌥), as the shortcuts listen for them there. */
    internal fun macKeys(text: String): String {
        if (!text.contains("Ctrl") && !text.contains("Alt")) return text
        return text
            .replace(Regex("""\bCtrl\s*\+\s*"""), "⌘")
            .replace(Regex("""\bCtrl\s"""), "⌘")
            .replace(Regex("""\bCtrl\b"""), "⌘")
            .replace(Regex("""\bAlt\s*\+\s*"""), "⌥")
            .replace(Regex("""\bAlt\s(?=[←→↑↓])"""), "⌥")
    }
}

fun tr(id: Int): String = Strings.get(id)
fun tr(id: Int, vararg args: Any?): String = Strings.get(id, args)

/** Plural [id] for [n] in the active language (all 32 languages supported, falling back to English). */
fun trp(id: Int, n: Int, vararg args: Any?): String = Strings.plural(id, n, args)

object BuildConfig {
    const val VERSION_CODE = 90; const val VERSION_NAME = "1.9.0-desktop-spike"; const val DEBUG = true
    /** No Last.fm key on the desktop (the phone reads one from local.properties): its extra genre tags are skipped, as on a phone built without one. */
    const val LASTFM_API_KEY = ""
    /** The phone's Last.fm secret's name, for the shared LastFm's defaults; the desktop hands its client the keys itself (desktop.services). */
    const val LASTFM_SECRET = ""
}

/** A number in the digits the language writes (Arabic's own), as a %d in a string comes out (the phone's localNumber). */
fun localNumber(n: Number): String = String.format(java.util.Locale.getDefault(), "%d", n.toLong())

/** [text] with its 0–9 in the language's digits (the phone's localDigits). */
fun localDigits(text: String): String {
    val zero = java.text.DecimalFormatSymbols.getInstance(java.util.Locale.getDefault()).zeroDigit
    return if (zero == '0') text else text.map { if (it in '0'..'9') zero + (it - '0') else it }.joinToString("")
}

/**
 * A date or time format in the listener's language from a [skeleton] of what to show (the phone's localDates, which asks
 * Android for the language's own pattern). Java 17 has no skeletons, so the few Replay uses are written out here, day
 * before month where the language writes dates that way, and the hour in 12 or 24 as the language tells time.
 */
fun localDates(skeleton: String): java.time.format.DateTimeFormatter {
    val locale = java.util.Locale.getDefault()
    val chrono = java.time.chrono.IsoChronology.INSTANCE
    val medium = java.time.format.DateTimeFormatterBuilder.getLocalizedDateTimePattern(java.time.format.FormatStyle.MEDIUM, null, chrono, locale)
    val shortTime = java.time.format.DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, java.time.format.FormatStyle.SHORT, chrono, locale)
    val dayFirst = medium.trimStart().startsWith("d")
    val h24 = !shortTime.contains('a') && !shortTime.contains('B')
    val pattern = when (skeleton) {
        "MMMd" -> if (dayFirst) "d MMM" else "MMM d"
        "MMMMd" -> if (dayFirst) "d MMMM" else "MMMM d"
        "MMMEd" -> if (dayFirst) "EEE d MMM" else "EEE, MMM d"
        "yMMMd" -> if (dayFirst) "d MMM y" else "MMM d, y"
        "yMMMEd" -> if (dayFirst) "EEE d MMM y" else "EEE, MMM d, y"
        "MMMMy" -> "MMMM y"
        "j" -> if (h24) "HH" else "h a"
        "jmm" -> if (h24) "HH:mm" else "h:mm a"
        else -> skeleton.replace("j", if (h24) "H" else "h")
    }
    return java.time.format.DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(java.time.format.DecimalStyle.of(locale))
}
