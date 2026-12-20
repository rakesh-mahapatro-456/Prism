package desktop.ui.lyrics

import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.LyricWord
import com.prism.music.data.lyrics.roman.Cyrillic
import com.prism.music.data.lyrics.roman.Greek
import com.prism.music.data.lyrics.roman.Hangul
import com.prism.music.data.lyrics.roman.Japanese
import com.prism.music.data.lyrics.roman.JapaneseKanji
import com.prism.music.data.lyrics.roman.Kana
import com.prism.music.data.lyrics.roman.Script

/**
 * Local romanization for scripts covered directly by Prism's shared `roman` package
 * (Korean Hangul, Japanese Kana, Cyrillic, and Greek) without needing external downloads or network calls.
 * Preserves per-word timings on word-synced lines.
 *
 * Mac port: a Japanese song's kanji too, once Kuromoji's dictionary is on this computer (desktop.lyrics.JapaneseReadings),
 * read as on the phone: the whole song counts as Japanese when any line has kana ([isJapanese]), and its kana-and-kanji
 * lines are read word by word ("君の名は" → "kimi no na wa"). Without the dictionary, kanji stay as written.
 */
object DesktopRomanizer {
    val supportedScripts: Set<Script> = setOf(
        Script.HANGUL,
        Script.KANA,
        Script.CYRILLIC,
        Script.GREEK,
    )

    /** True if any non-gap line contains a script this romanizer can spell out in Latin letters. */
    fun canRomanize(lines: List<LyricLine>): Boolean {
        val japanese = isJapanese(lines)
        return lines.any { !it.isGap && hasSupportedScript(it.text, japanese) }
    }

    fun hasSupportedScript(text: String, japaneseSong: Boolean = false): Boolean =
        Script.foreignIn(text).any { it in supportedScripts || (it == Script.HAN && japaneseSong && desktop.lyrics.JapaneseReadings.ready) }

    /** Mac port: whether a song is Japanese, as on the phone: any kana in its lyrics, [title], [artist] or [album]. */
    fun isJapanese(lines: List<LyricLine>, title: String = "", artist: String = "", album: String = ""): Boolean =
        listOf(title, artist, album).any { Script.KANA in Script.foreignIn(it) } || lines.any { Script.KANA in Script.foreignIn(it.text) }

    /** Romanizes all supported scripts in [text] while leaving Latin and unsupported characters untouched. */
    fun romanizeText(text: String): String {
        val scripts = Script.foreignIn(text)
        if (scripts.none { it in supportedScripts }) return text
        var out = text
        if (Script.HANGUL in scripts) out = Hangul.romanize(out)
        if (Script.KANA in scripts) out = Kana.romanize(out)
        if (Script.CYRILLIC in scripts) out = Cyrillic.romanize(out)
        if (Script.GREEK in scripts) out = Greek.romanize(out)
        return out.replace(MULTI_SPACE, " ").trim()
    }

    /**
     * Romanizes a single [line], keeping word timings aligned when word-synced.
     * Returns `null` if the line is a gap or has no supported non-Latin script.
     */
    fun romanizeLine(line: LyricLine, japaneseSong: Boolean = false): LyricLine? {
        if (line.isGap || !hasSupportedScript(line.text, japaneseSong)) return null
        if (japaneseSong) japaneseLine(line)?.let { return it }
        val romanText = romanizeText(line.text)
        if (romanText.isBlank() || romanText == line.text) return null
        val romanWords = if (line.words.isEmpty()) emptyList() else romanizeWords(line.words)
        val romanBg = if (line.background.isEmpty()) emptyList() else romanizeWords(line.background)
        return line.copy(
            text = romanText,
            words = romanWords,
            background = romanBg,
        )
    }

    /** Romanizes every line in [lines]; entries that need no romanization are `null`. */
    fun romanizeLines(lines: List<LyricLine>): List<LyricLine?> {
        val japanese = isJapanese(lines)
        return lines.map { romanizeLine(it, japanese) }
    }

    /**
     * Mac port: a Japanese song's line of kana and kanji (and Latin) read with Kuromoji, as the phone's Romanizer does
     * (its localSpelling): kanji in their Chinese forms read as the Japanese ones, word timings kept. Null without the
     * dictionary, or when the line has other scripts too (they go the usual way).
     */
    private fun japaneseLine(line: LyricLine): LyricLine? {
        val scripts = Script.foreignIn(line.text)
        if (Script.HAN !in scripts || scripts.any { it != Script.KANA && it != Script.HAN }) return null
        val ja = desktop.lyrics.JapaneseReadings.reader() ?: return null
        val text = spell(ja, line.text, emptyList()).first.takeIf { it.isNotBlank() && it != line.text } ?: return null
        fun timed(words: List<LyricWord>): List<LyricWord> =
            if (words.isEmpty()) words else spell(ja, line.text, words).second.let { sp -> words.mapIndexed { k, w -> w.copy(text = sp[k]) }.filter { it.text.isNotEmpty() } }
        return line.copy(text = text, words = timed(line.words), background = timed(line.background))
    }

    /** [text] (or [words], joined) read by [ja]: the line, and each word's spelling lined up with [words]. */
    private fun spell(ja: Japanese, text: String, words: List<LyricWord>): Pair<String, List<String>> {
        if (words.isEmpty()) return ja.pieces(JapaneseKanji.fromChinese(text)).joinToString("").replace(MULTI_SPACE, " ").trim() to emptyList()
        val joined = words.joinToString("") { it.text }
        val pieces = ja.pieces(JapaneseKanji.fromChinese(joined))
        val out = ArrayList<String>(words.size)
        var at = 0
        for (w in words) {
            val end = (at + w.text.length).coerceAtMost(pieces.size)
            out += if (at < end) pieces.subList(at, end).joinToString("") else ""
            at += w.text.length
        }
        // A word whose spelling starts with the space that separates it from the one before: the space goes on that one.
        for (k in 1 until out.size) if (out[k].startsWith(" ")) {
            out[k] = out[k].trimStart()
            if (!out[k - 1].endsWith(" ")) out[k - 1] = out[k - 1] + " "
        }
        return out.joinToString("").replace(MULTI_SPACE, " ").trim() to out
    }

    private fun romanizeWords(words: List<LyricWord>): List<LyricWord> {
        val joined = words.joinToString("") { it.text }
        val scripts = Script.foreignIn(joined)
        if (scripts.none { it in supportedScripts }) return words
        // When a single supported script is present, use pieces() on the joined text so cross-word
        // boundary rules (e.g. Hangul assimilation or Kana small-tsu) stay aligned to each word span.
        val supportedPresent = scripts.filter { it in supportedScripts }
        if (supportedPresent.size == 1) {
            val pieces = when (supportedPresent.first()) {
                Script.HANGUL -> Hangul.pieces(joined)
                Script.KANA -> Kana.pieces(joined)
                Script.CYRILLIC -> Cyrillic.pieces(joined)
                Script.GREEK -> Greek.pieces(joined)
                else -> return words
            }
            val out = ArrayList<LyricWord>(words.size)
            var at = 0
            for (w in words) {
                val end = (at + w.text.length).coerceAtMost(pieces.size)
                val spelled = if (at < end) pieces.subList(at, end).joinToString("") else w.text
                out += w.copy(text = spelled)
                at += w.text.length
            }
            return out
        }
        // Mixed supported scripts in one line: romanize each word independently, preserving trailing space.
        return words.map { w ->
            val trailingSpace = if (w.text.endsWith(' ')) " " else ""
            val core = romanizeText(w.text)
            w.copy(text = if (core.isEmpty()) w.text else core + trailingSpace)
        }
    }

    private val MULTI_SPACE = Regex(" {2,}")
}
