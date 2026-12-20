package com.prism.music.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.prism.music.data.lyrics.roman.Script
import java.util.Locale
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.prefs.RomanizeMode
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Desktop stand-in for the phone's RomanLyrics.kt (its romanizer asks Google and a downloaded dictionary): the same two
// functions, with the same rules for when lyrics are romanized (Settings → Lyrics, or the listener's pick for this song),
// done by the desktop's own romanizer (desktop.ui.lyrics.DesktopRomanizer). For `:core-ui`: a Romanizer interface the
// phone and the desktop each supply would let the phone's file be shared as is.

/** How the playing song's lyrics are romanized: Settings → Lyrics, or the listener's pick for this song (the phone's rule). */
@Composable
fun romanizeMode(songId: String): RomanizeMode {
    val c = LocalContainer.current
    val settings = LocalAppSettings.current
    val overrides by c.romanizer.overrides.collectAsState()
    return when (overrides[songId]) {
        false -> RomanizeMode.OFF
        true -> if (settings.romanize == RomanizeMode.OFF) RomanizeMode.UNDER else settings.romanize
        null -> settings.romanize
    }
}

/** [state]'s lines in Latin letters, line for line (null for lines that need none), or null while off or being worked out. */
@Composable
fun rememberRomanized(state: LyricsState): List<LyricLine?>? {
    val c = LocalContainer.current
    val settings = LocalAppSettings.current
    val overrides by c.romanizer.overrides.collectAsState()
    val mode = romanizeMode(state.song.id)
    val lines = state.lines
    // Scripts of the computer's own language are left as they are, unless asked for (all songs, or this one): the phone's rule.
    val skip = remember(settings.romanizeAll, overrides[state.song.id]) {
        if (settings.romanizeAll || overrides[state.song.id] == true) emptySet() else Script.native(Locale.getDefault().language)
    }
    // Mac port: worked out again when the Japanese dictionary arrives or goes.
    val jaState = desktop.lyrics.JapaneseReadings.model?.state?.collectAsState()?.value
    val roman by produceState<List<LyricLine?>?>(null, state.song.id, lines, skip, mode == RomanizeMode.OFF, jaState is desktop.sing.SingModel.State.Ready) {
        value = null
        if (mode == RomanizeMode.OFF || lines.isEmpty()) return@produceState
        if (lines.none { (Script.foreignIn(it.text) - skip).isNotEmpty() }) return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching {
                // Mac port: a Japanese song (kana in its lyrics, title, artist or album) has its kanji read too, once the
                // dictionary is here (desktop.lyrics.JapaneseReadings).
                val song = state.song
                val japanese = desktop.ui.lyrics.DesktopRomanizer.isJapanese(lines, song.title, song.artists.joinToString { it.name }, song.album?.title.orEmpty())
                lines.map { l -> if ((Script.foreignIn(l.text) - skip).isEmpty()) null else desktop.ui.lyrics.DesktopRomanizer.romanizeLine(l, japanese) }
            }.getOrNull()
        }?.takeIf { r -> r.any { it != null } }
    }
    return roman
}

/** Whether [state]'s lyrics have any line the desktop can romanize. */
fun hasForeignScript(state: LyricsState): Boolean = desktop.ui.lyrics.DesktopRomanizer.canRomanize(state.lines)
