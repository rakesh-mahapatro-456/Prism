package desktop.ui.settings.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.BehaviorPrefs
import com.prism.music.data.prefs.FontChoice
import com.prism.music.data.prefs.LyricsAhead
import com.prism.music.data.prefs.LyricsAlign
import com.prism.music.data.prefs.LyricsBackground
import com.prism.music.data.prefs.LyricsColor
import com.prism.music.data.prefs.LyricsExtraPlace
import com.prism.music.data.prefs.LyricsGapMark
import com.prism.music.data.prefs.LyricsMotion
import com.prism.music.data.prefs.LyricsPosition
import com.prism.music.data.prefs.LyricsSource
import com.prism.music.data.prefs.LyricsStyle
import com.prism.music.data.prefs.LyricsWeight
import com.prism.music.data.prefs.RomanizeMode
import com.prism.music.tr
import com.prism.music.ui.screens.ShowOption
import com.prism.music.ui.screens.settings.ChoiceRow
import com.prism.music.ui.screens.settings.LinkRow
import com.prism.music.ui.screens.settings.PickListRow
import com.prism.music.ui.screens.settings.PickRow
import com.prism.music.ui.screens.settings.ShowChipsRow
import com.prism.music.ui.screens.settings.SliderRow
import com.prism.music.ui.screens.settings.SwitchRow
import com.prism.music.ui.screens.worded
import com.prism.music.ui.theme.AppFonts
import com.prism.music.ui.theme.PrismIcons
import desktop.ui.settings.ColorPickDialog
import desktop.ui.settings.ColorRow
import desktop.ui.settings.DesktopWords
import desktop.ui.settings.Group
import desktop.ui.settings.PageContext
import desktop.ui.settings.PageSpec
import desktop.ui.settings.SettingsPage
import desktop.ui.settings.SettingsPageFrame
import desktop.ui.settings.SheetOfRows
import desktop.ui.settings.percent
import kotlin.math.roundToInt

private fun lsSpacingText(v: Float) = worded(if (v < 0.85f) tr(R.string.tight) else if (v <= 1.15f) tr(R.string.as_usual) else tr(R.string.airy), v)
private fun lsAlphaText(v: Float) = worded(if (v < 0.35f) tr(R.string.faint) else if (v < 0.75f) tr(R.string.dimmed) else tr(R.string.bright), v)
private fun lsBlurText(v: Float) = if (v < 0.05f) tr(R.string.off) else percent(v)
private fun lsBackingText(v: Float) = tr(R.string.of_the_line, (v * 100).roundToInt())
private fun lsMotionSpeedText(v: Float): String {
    val snapped = (v * 10).roundToInt() / 10f
    return if (snapped % 1f == 0f) "${snapped.toInt()}×" else "${snapped}×"
}

private fun lyricsOffsetSnap(v: Float): Int = ((v / 10f).roundToInt() * 10).coerceIn(BehaviorPrefs.LYRICS_OFFSET_MS)
private fun lyricsOffsetText(ms: Int): String = when {
    ms > 0 -> tr(R.string.ls_offset_earlier, ms)
    ms < 0 -> tr(R.string.ls_offset_later, -ms)
    else -> tr(R.string.ls_offset_none)
}

private const val TRANSLATE_OFF = "\u0000off"

/** Languages lyrics can be translated into (the phone's LS_TRANSLATE_LANGUAGES); "" is this computer's own. */
private val translateLanguages: List<Pair<String, String>> by lazy {
    listOf(
        "" to tr(R.string.d_override_system_language), "en" to tr(R.string.english), "es" to tr(R.string.spanish), "pt" to tr(R.string.portuguese), "fr" to tr(R.string.french),
        "de" to tr(R.string.german), "it" to tr(R.string.italian), "nl" to tr(R.string.dutch), "pl" to tr(R.string.polish), "tr" to tr(R.string.turkish), "ru" to tr(R.string.russian),
        "uk" to tr(R.string.ukrainian), "ar" to tr(R.string.arabic), "hi" to tr(R.string.hindi), "id" to tr(R.string.indonesian), "vi" to tr(R.string.vietnamese),
        "tl" to tr(R.string.filipino), "ja" to tr(R.string.japanese), "ko" to tr(R.string.korean), tr(R.string.zh_cn) to tr(R.string.chinese_simplified), tr(R.string.zh_tw) to tr(R.string.chinese_traditional),
    )
}

private fun translateOf(s: AppSettings): String =
    if (!s.lyrics.translate) TRANSLATE_OFF else s.lyrics.translateTo.takeIf { code -> translateLanguages.any { it.first == code } } ?: ""

private fun translateLabel(code: String): String =
    if (code == TRANSLATE_OFF) tr(R.string.off) else translateLanguages.firstOrNull { it.first == code }?.second ?: code

/** Romanize lyrics with "my own language too" as one pick (the phone's RomanizePick). */
private data class RomanizePick(val mode: RomanizeMode, val ownLanguageToo: Boolean)

private fun romanizeOptions(all: Boolean): List<RomanizePick> =
    listOf(RomanizePick(RomanizeMode.OFF, all)) + RomanizeMode.entries.filter { it != RomanizeMode.OFF }.flatMap { listOf(RomanizePick(it, false), RomanizePick(it, true)) }

private fun romanizeLabel(pick: RomanizePick): String = when {
    pick.mode == RomanizeMode.OFF -> tr(R.string.off)
    pick.ownLanguageToo -> pick.mode.label + " · " + tr(R.string.lyrics_too, java.util.Locale.getDefault().displayLanguage)
    else -> pick.mode.label
}

/** The line on the player: where it sits and whether a long one wraps (the phone's StripLine). */
private data class StripLine(val align: LyricsAlign, val twoLines: Boolean)

private val stripLines: List<StripLine> = listOf(false, true).flatMap { two -> LyricsAlign.entries.map { StripLine(it, two) } }

private fun stripLabel(line: StripLine): String {
    val where = if (line.align == LyricsAlign.CENTER) tr(R.string.centered) else tr(R.string.left)
    return if (line.twoLines) tr(R.string.ls_two_lines, where) else where
}

/** Behind the lyrics: the backgrounds and Bold card (the phone's LsBehind). */
private data class Behind(val ground: LyricsBackground, val card: Boolean)

private val behinds: List<Behind> = listOf(Behind(LyricsBackground.PLAYER, false), Behind(LyricsBackground.PLAYER, true)) +
    LyricsBackground.entries.filter { it != LyricsBackground.PLAYER }.map { Behind(it, false) }

private fun behindLabel(b: Behind): String = if (b.card) tr(R.string.bold_card) else b.ground.label

private fun fontLabel(font: String): String = when (font) {
    "" -> tr(R.string.app_font)
    else -> FontChoice.entries.firstOrNull { it.name == font }?.label ?: tr(R.string.app_font)
}

/**
 * Settings → Lyrics & Sing, as on the phone: Style · Text · Color and effects · Language and translations · Sources and
 * timing. Picks are lists here (the phone's lyric samples need its lyrics drawing, not on the desktop yet). Sing, the
 * kanji dictionary, music files and a lyrics font file wait for those on the desktop. Floating lyrics is a small
 * window on top.
 */
object LyricsSingPage : PageSpec {
    override val keys = listOf(
        "lyrics_style", "lyrics_motion", "lyrics_motion_speed", "lyrics_word_by_word", "lyrics_background", "lyrics_card",
        "lyrics_bg_color", "lyrics_bg_color2", "lyrics_strip_align", "lyrics_strip_two_lines", "lyrics_gap_mark",
        "lyrics_font", "lyrics_scale", "lyrics_align", "lyrics_weight", "lyrics_bold_lines", "lyrics_spacing", "lyrics_uppercase", "lyrics_position",
        "lyrics_sung_color", "lyrics_sung_custom", "lyrics_other_color", "lyrics_other_custom", "lyrics_others_alpha", "lyrics_blur", "lyrics_blur_amount",
        "lyrics_ahead", "lyrics_halo", "lyrics_shadow", "lyrics_progress_line", "lyrics_backing_size",
        "lyrics_translate", "lyrics_translate_to", "lyrics_translate_only", "romanize_lyrics", "romanize_all",
        "lyrics_extra_place", "lyrics_extra_size", "lyrics_extra_color", "lyrics_extra_italic",
        "prefer_synced", "skip_censored", "lyrics_order", "lyrics_off", "embedded_lyrics", "lyrics_source_button", "lyrics_offset_ms", "floating_lyrics",
        // desktop/sing (B44).
        "lyrics_sing_button", "sing_always_ready", "sing_cache_mb",
        // desktop/picture (B28).
        "lyrics_on_videos",
    )

    override fun value(s: AppSettings): String =
        listOfNotNull(tr(R.string.style_2, s.lyricsStyle.label, s.lyricsPosition.label), if (s.lyrics.translate) tr(R.string.translated) else null).joinToString(" · ")

    @Composable
    override fun Content(ctx: PageContext) {
        val s = ctx.s
        val d = ctx.d
        val prefs = ctx.prefs
        val p = s.lyricsLook
        val q = d.lyricsLook
        SettingsPageFrame(SettingsPage.LYRICS_SING, ctx, keys) {
            Group(tr(R.string.style)) {
                val startLabel: (LyricsStyle) -> String = { st ->
                    if (st == p.style && p.changedFromStart) st.label + " · " + tr(R.string.with_your_changes) else st.label
                }
                PickListRow(
                    tr(R.string.start_from), LyricsStyle.entries, p.style, startLabel, info = tr(R.string.start_from_info),
                    changed = p.style != q.style || p.changedFromStart, onRepick = { prefs.setLyricsStartFrom(p.style) },
                ) { prefs.setLyricsStartFrom(it) }
                PickListRow(
                    tr(R.string.animation), LyricsMotion.entries, p.motionNow, { it.label }, info = tr(R.string.animation_info),
                    changed = p.motionNow != q.motionNow,
                ) { prefs.setLyricsMotion(it) }
                if (p.motionNow != LyricsMotion.NONE) {
                    SliderRow(
                        tr(R.string.lyrics_motion_speed), p.motionSpeed, 0.5f..2f, ::lsMotionSpeedText,
                        steps = 14, info = tr(R.string.lyrics_motion_speed_info), changed = p.motionSpeed != q.motionSpeed,
                    ) { prefs.setLyricsMotionSpeed((it * 10).roundToInt() / 10f) }
                    SwitchRow(
                        tr(R.string.word_by_word_on_every_line), p.wordByWordNow, info = tr(R.string.word_by_word_on_every_line_info),
                        changed = p.wordByWordNow != q.wordByWordNow,
                    ) { prefs.setLyricsWordByWord(it) }
                }
                val behind = if (p.onCard) Behind(LyricsBackground.PLAYER, true) else Behind(p.background, false)
                val behindDefault = if (q.onCard) Behind(LyricsBackground.PLAYER, true) else Behind(q.background, false)
                PickListRow(
                    tr(R.string.background), behinds, behind, ::behindLabel,
                    info = if (p.background == LyricsBackground.CANVAS) tr(R.string.animated_cover_songs_without_a_moving) else null,
                    changed = behind != behindDefault,
                ) { prefs.setLyricsBehind(it.ground, it.card) }
                if (s.lyricsBackground == LyricsBackground.COLOR || s.immersiveBackground == LyricsBackground.COLOR) YourColorsRow(ctx)
                val strip = StripLine(s.lyrics.stripAlign, s.lyrics.stripTwoLines)
                PickListRow(
                    tr(R.string.the_line_on_the_player), stripLines, strip, ::stripLabel,
                    info = tr(R.string.the_lyric_over_the_progress_bar) + " " + tr(R.string.the_line_keeps_room_for_two),
                    changed = s.lyrics.stripAlign != d.lyrics.stripAlign || s.lyrics.stripTwoLines != d.lyrics.stripTwoLines,
                ) { prefs.setLyricsStripAlign(it.align); prefs.setLyricsStripTwoLines(it.twoLines) }
                ChoiceRow(
                    tr(R.string.instrumental_breaks), LyricsGapMark.entries, p.gapMark, { it.label }, info = tr(R.string.what_shows_between_lines_while_the),
                    changed = p.gapMark != q.gapMark,
                ) { prefs.setLyricsGapMark(it) }
            }
            Group(tr(R.string.text)) {
                val fonts = listOf("") + FontChoice.entries.filter { it != FontChoice.CUSTOM && AppFonts.available(it) }.map { it.name }
                PickListRow(
                    tr(R.string.lyrics_font), fonts, s.lyrics.font.takeIf { it in fonts } ?: "", ::fontLabel,
                    changed = s.lyrics.font != d.lyrics.font, searchable = false,
                ) { prefs.setLyricsFont(it) }
                SliderRow(tr(R.string.lyrics_size), s.lyrics.scale, 0.75f..1.4f, ::percent, changed = s.lyrics.scale != d.lyrics.scale) { prefs.setLyricsScale(it) }
                ChoiceRow(tr(R.string.alignment), LyricsAlign.entries, s.lyrics.align, { it.label }, changed = s.lyrics.align != d.lyrics.align) { prefs.setLyricsAlign(it) }
                ChoiceRow(tr(R.string.weight), LyricsWeight.entries, p.weightNow, { it.label }, changed = p.weightNow != q.weightNow) { prefs.setLyricsWeight(it) }
                SliderRow(tr(R.string.line_spacing), p.spacing, 0.6f..1.8f, ::lsSpacingText, changed = p.spacing != q.spacing) { prefs.setLyricsSpacing(it) }
                SwitchRow(tr(R.string.capitals), p.uppercase, changed = p.uppercase != q.uppercase) { prefs.setLyricsUppercase(it) }
                ChoiceRow(
                    tr(R.string.where_the_sung_line_sits), LyricsPosition.entries, p.position, { it.label }, changed = p.position != q.position,
                ) { prefs.setLyricsPosition(it) }
            }
            Group(tr(R.string.ls_color_and_effects)) {
                var picking by remember { mutableStateOf<Boolean?>(null) }
                ChoiceRow(
                    tr(R.string.the_line_being_sung), LyricsColor.entries, p.sungColor, { it.label },
                    changed = p.sungColor != q.sungColor || (p.sungColor == LyricsColor.CUSTOM && p.sungCustom != q.sungCustom),
                ) { if (it == LyricsColor.CUSTOM) picking = true else prefs.setLyricsSungColor(it) }
                ChoiceRow(
                    tr(R.string.the_other_lines), LyricsColor.entries.filter { it != LyricsColor.SPECTRUM }, p.otherColor, { it.label },
                    info = if (p.onCard) tr(R.string.on_bold_card_s_color_the) else null,
                    changed = p.otherColor != q.otherColor || (p.otherColor == LyricsColor.CUSTOM && p.otherCustom != q.otherCustom),
                ) { if (it == LyricsColor.CUSTOM) picking = false else prefs.setLyricsOtherColor(it) }
                picking?.let { sung ->
                    ColorPickDialog(
                        if (sung) tr(R.string.the_line_being_sung) else tr(R.string.the_other_lines),
                        if (sung) p.sungCustom else p.otherCustom, onDismiss = { picking = null },
                    ) { col ->
                        if (sung) { prefs.setLyricsSungCustom(col); prefs.setLyricsSungColor(LyricsColor.CUSTOM) }
                        else { prefs.setLyricsOtherCustom(col); prefs.setLyricsOtherColor(LyricsColor.CUSTOM) }
                    }
                }
                SliderRow(tr(R.string.other_lines_brightness), p.othersAlpha, 0.2f..1f, ::lsAlphaText, changed = p.othersAlpha != q.othersAlpha) { prefs.setLyricsOthersAlpha(it) }
                SliderRow(tr(R.string.focus_blur), p.blurAmount, 0f..2f, ::lsBlurText, changed = p.blurAmount != q.blurAmount) {
                    prefs.setLyricsBlurAmount(if (it < 0.05f) 0f else it)
                }
                ChoiceRow(
                    tr(R.string.lines_to_come), LyricsAhead.entries, p.ahead, { it.label }, info = tr(R.string.how_many_of_the_next_lines), changed = p.ahead != q.ahead,
                ) { prefs.setLyricsAhead(it) }
                ShowChipsRow(
                    tr(R.string.effects),
                    listOf(
                        ShowOption(tr(R.string.glow), p.haloNow) { prefs.setLyricsHalo(it) },
                        ShowOption(tr(R.string.shadow), p.shadow) { prefs.setLyricsShadow(it) },
                        ShowOption(tr(R.string.progress_line), s.lyrics.progressLine) { prefs.setLyricsProgressLine(it) },
                    ),
                    info = listOf(tr(R.string.glow_round_the_words), tr(R.string.helps_the_words_read_over_photos), tr(R.string.split_light_under_the_line_being)).joinToString("\n"),
                    changed = p.haloNow != q.haloNow || p.shadow != q.shadow || s.lyrics.progressLine != d.lyrics.progressLine,
                )
                SliderRow(tr(R.string.background_vocals), p.backingSize, 0.4f..0.9f, ::lsBackingText, changed = p.backingSize != q.backingSize) { prefs.setLyricsBackingSize(it) }
            }
            Group(tr(R.string.ls_language_and_translations)) {
                val translate = translateOf(s)
                PickListRow(
                    tr(R.string.translate_into), listOf(TRANSLATE_OFF) + translateLanguages.map { it.first }, translate, ::translateLabel,
                    info = tr(R.string.for_songs_in_another_language_machine), changed = translate != translateOf(d), searchable = true,
                    onPick = { code -> if (code == TRANSLATE_OFF) prefs.setLyricsTranslate(false) else { prefs.setLyricsTranslateTo(code); prefs.setLyricsTranslate(true) } },
                )
                if (s.lyrics.translate) SwitchRow(
                    tr(R.string.show_only_the_translation), s.lyrics.translateOnly, info = tr(R.string.show_only_the_translation_info),
                    changed = s.lyrics.translateOnly != d.lyrics.translateOnly,
                ) { prefs.setLyricsTranslateOnly(it) }
                val romanize = RomanizePick(s.romanize, s.romanizeAll)
                PickListRow(
                    tr(R.string.romanize_lyrics), romanizeOptions(s.romanizeAll), romanize, ::romanizeLabel,
                    info = tr(R.string.other_scripts_in_latin_letters_to) + " " + tr(R.string.d_override_romanize_info),
                    changed = romanizeLabel(romanize) != romanizeLabel(RomanizePick(d.romanize, d.romanizeAll)), searchable = false,
                ) { prefs.setRomanize(it.mode); prefs.setRomanizeAll(it.ownLanguageToo) }
                desktop.lyrics.JapaneseReadings.model?.let { JapaneseReadingsRow(it) }
                ChoiceRow(
                    tr(R.string.translation_place), LyricsExtraPlace.entries, s.lyricsExtraPlace, { it.label }, info = tr(R.string.how_a_translation_or_a_line),
                    changed = s.lyricsExtraPlace != d.lyricsExtraPlace,
                ) { prefs.setLyricsExtraPlace(it) }
                SliderRow(tr(R.string.translation_size), s.lyricsExtraSize, 0.7f..1.4f, ::percent, changed = s.lyricsExtraSize != d.lyricsExtraSize) { prefs.setLyricsExtraSize(it) }
                ChoiceRow(
                    tr(R.string.translation_color), LyricsColor.entries, s.lyricsExtraColor, { it.label },
                    info = if (s.lyricsExtraColor == LyricsColor.CUSTOM) tr(R.string.your_color_here_is_the_one) else null,
                    changed = s.lyricsExtraColor != d.lyricsExtraColor,
                ) { prefs.setLyricsExtraColor(it) }
                SwitchRow(
                    tr(R.string.translation_in_italics), s.lyricsExtraItalic, info = tr(R.string.sets_them_apart_from_the_lyrics),
                    changed = s.lyricsExtraItalic != d.lyricsExtraItalic,
                ) { prefs.setLyricsExtraItalic(it) }
            }
            Group(tr(R.string.ls_sources_and_timing)) {
                SwitchRow(tr(R.string.prefer_karaoke_synced_lyrics), s.preferSynced, info = tr(R.string.karaoke_lyrics_lit_up_word_by), changed = s.preferSynced != d.preferSynced) { prefs.setPreferSynced(it) }
                SwitchRow(tr(R.string.uncensor_lyrics), s.skipCensored, info = tr(R.string.swear_words_starred_out_f_k), changed = s.skipCensored != d.skipCensored) { prefs.setSkipCensored(it) }
                SourcesRow(ctx)
                SwitchRow(
                    tr(R.string.lyrics_source_button), s.lyrics.sourceButton, info = tr(R.string.d_override_lyrics_source_button_info),
                    changed = s.lyrics.sourceButton != d.lyrics.sourceButton,
                ) { prefs.setLyricsSourceButton(it) }
                val offset = s.behavior.lyricsOffsetMs
                SliderRow(
                    tr(R.string.ls_offset), offset.toFloat(), BehaviorPrefs.LYRICS_OFFSET_MS.first.toFloat()..BehaviorPrefs.LYRICS_OFFSET_MS.last.toFloat(),
                    { lyricsOffsetText(lyricsOffsetSnap(it)) },
                    steps = (BehaviorPrefs.LYRICS_OFFSET_MS.last - BehaviorPrefs.LYRICS_OFFSET_MS.first) / 10 - 1,
                    info = tr(R.string.d_override_lyrics_offset_info), changed = offset != d.behavior.lyricsOffsetMs,
                ) { prefs.setLyricsOffsetMs(lyricsOffsetSnap(it)) }
                SwitchRow(
                    DesktopWords.LYRICS_WINDOW, s.lyrics.floating, info = DesktopWords.ALWAYS_ON_TOP_LYRICS_INFO,
                    changed = s.lyrics.floating != d.lyrics.floating,
                ) { prefs.setFloatingLyrics(it) }
                // desktop/picture (B28): the line being sung along the bottom of a playing music video.
                SwitchRow(
                    tr(R.string.look_lyrics_on_videos), s.lyrics.onVideos, info = tr(R.string.lyrics_on_videos_info),
                    changed = s.lyrics.onVideos != d.lyrics.onVideos,
                ) { prefs.setLyricsOnVideos(it) }
            }
            // desktop/sing (B44): Sing, as on the phone (its model downloaded here; ONNX Runtime comes with Prism).
            Group(tr(R.string.sing)) {
                SwitchRow(
                    tr(R.string.ls_sing_button), s.lyrics.singButton, info = tr(R.string.ls_sing_button_info), changed = s.lyrics.singButton != d.lyrics.singButton,
                ) { prefs.setLyricsSingButton(it) }
                desktop.sing.LocalSing.current?.let { SingModelRows(it) }
                SwitchRow(
                    tr(R.string.get_songs_ready_while_sing_is), s.singAlwaysReady, info = tr(R.string.d_the_playing_song_and_the_next),
                    changed = s.singAlwaysReady != d.singAlwaysReady,
                ) { prefs.setSingAlwaysReady(it) }
                SliderRow(
                    tr(R.string.room_for_sung_songs), s.singCacheMb.toFloat().coerceAtMost(SING_ROOM_TOP), 256f..SING_ROOM_TOP, ::singRoomText, steps = 15,
                    changed = s.singCacheMb != d.singCacheMb,
                ) { prefs.setSingCacheMb(if (it >= SING_ROOM_TOP - 1f) com.prism.music.data.prefs.SING_ROOM_UNLIMITED else kotlin.math.round(it).toInt()) }
                desktop.sing.LocalSing.current?.let { SingClearRow(it) }
            }
        }
    }
}

/** Your colors behind the lyrics: the top color and, if set, the bottom one (0: one color). */
@Composable
private fun YourColorsRow(ctx: PageContext) {
    val s = ctx.s
    val d = ctx.d
    var open by remember { mutableStateOf(false) }
    PickRow(
        tr(R.string.your_colors), if (s.lyricsBgColor2 == 0) tr(R.string.one_color) else tr(R.string.ls_top_and_bottom),
        info = tr(R.string.kept_dark_enough_for_white_words),
        changed = s.lyricsBgColor != d.lyricsBgColor || s.lyricsBgColor2 != d.lyricsBgColor2,
    ) { open = true }
    if (open) SheetOfRows(tr(R.string.your_colors), { open = false }, info = tr(R.string.kept_dark_enough_for_white_words)) {
        ColorRow(tr(R.string.top_color), s.lyricsBgColor, changed = s.lyricsBgColor != d.lyricsBgColor) { ctx.prefs.setLyricsBgColors(it, s.lyricsBgColor2) }
        ColorRow(
            tr(R.string.bottom_color), s.lyricsBgColor2.takeIf { it != 0 } ?: s.lyricsBgColor, changed = s.lyricsBgColor2 != d.lyricsBgColor2,
            value = if (s.lyricsBgColor2 == 0) tr(R.string.one_color) else com.prism.music.ui.theme.ColorMath.toHex(s.lyricsBgColor2),
            reset = if (s.lyricsBgColor2 != 0) tr(R.string.one_color) to { ctx.prefs.setLyricsBgColors(s.lyricsBgColor, 0) } else null,
        ) { ctx.prefs.setLyricsBgColors(s.lyricsBgColor, it) }
    }
}

/**
 * The lyric sources in the order they're asked, each with its switch (the phone's LsSourceOrder, with buttons for its
 * drag). Your music files isn't offered: a computer has none of Prism's yet.
 */
@Composable
private fun SourcesRow(ctx: PageContext) {
    val s = ctx.s
    val d = ctx.d
    val prefs = ctx.prefs
    val title = tr(R.string.ls_source_order)
    var open by remember { mutableStateOf(false) }
    // desktop/offline (B27): "In your files" is a source where this run reads your files.
    val withFiles = desktop.offline.LocalOffline.current != null
    val order = s.lyrics.order.filter { it != LyricsSource.EMBEDDED || withFiles }
    PickRow(
        title, order.firstOrNull(s::lyricsSourceOn)?.label.orEmpty(), info = tr(R.string.tried_top_to_bottom_hold_one),
        changed = s.lyrics.order != d.lyrics.order || s.lyrics.off != d.lyrics.off || s.behavior.embeddedLyrics != d.behavior.embeddedLyrics,
    ) { open = true }
    if (open) SheetOfRows(title, { open = false }) {
        order.forEachIndexed { i, src ->
            val on = s.lyricsSourceOn(src)
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SwitchRow("${i + 1}. ${src.label}", on, value = src.detail, enabled = !on || order.count(s::lyricsSourceOn) > 1) { v ->
                        if (src == LyricsSource.EMBEDDED) prefs.setEmbeddedLyrics(v) else prefs.setLyricsOff(if (v) s.lyrics.off - src else s.lyrics.off + src)
                    }
                }
                fun move(to: Int) {
                    val all = s.lyrics.order.toMutableList()
                    val a = all.indexOf(src); val b = all.indexOf(order[to])
                    all[a] = order[to]; all[b] = src
                    prefs.setLyricsOrder(all)
                }
                IconButton(onClick = { move(i - 1) }, enabled = i > 0) { Icon(PrismIcons.named("ChevronUp"), tr(R.string.move_up), Modifier.size(18.dp)) }
                IconButton(onClick = { move(i + 1) }, enabled = i < order.lastIndex) { Icon(PrismIcons.named("ChevronDown"), tr(R.string.move_down), Modifier.size(18.dp)) }
            }
        }
    }
}

// ---------------------------------------------------------------------------- desktop/sing (B44)

/** The room slider's top: past 4 GB it's "Unlimited" (the phone's LS_SING_ROOM_TOP). */
private const val SING_ROOM_TOP = 4096f + 256f

private fun singRoomText(mb: Float): String =
    if (mb >= SING_ROOM_TOP - 1f) tr(R.string.unlimited) else (mb / 1024f).let { gb -> if (gb >= 1) tr(R.string.t_1f_gb).format(gb) else "${kotlin.math.round(mb).toInt()} MB" }

/** Sing's voice separation: on this computer (click to remove), downloading, or needed with its size (click to download). */
@Composable
private fun SingModelRows(parts: desktop.sing.SingParts) {
    val state by parts.model.state.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LinkRow(
        tr(R.string.sing_s_voice_separation),
        value = when (val m = state) {
            desktop.sing.SingModel.State.Ready -> tr(R.string.d_on_this_computer_click_to_remove, "${parts.model.sizeOnDisk() / 1_000_000} MB")
            is desktop.sing.SingModel.State.Downloading -> tr(R.string.downloading_5, (m.fraction * 100).toInt())
            else -> tr(R.string.needed_for_sing, parts.model.sizeText())
        },
        info = tr(R.string.d_takes_the_singer_s_voice_out), action = true,
    ) {
        when (state) {
            desktop.sing.SingModel.State.Ready -> { scope.launch { parts.sing.removeModel(parts.model) } }
            is desktop.sing.SingModel.State.Downloading -> {}
            else -> scope.launch { parts.sing.downloadModel(parts.model) }
        }
    }
}

/**
 * Mac port: Japanese kanji readings (Kuromoji's dictionary, the phone's download): on this computer (click to remove),
 * downloading, or offered with its size (click to download).
 */
@Composable
private fun JapaneseReadingsRow(model: desktop.sing.SingModel) {
    val state by model.state.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LinkRow(
        tr(R.string.japanese_kanji_readings),
        value = when (val m = state) {
            desktop.sing.SingModel.State.Ready -> tr(R.string.d_on_this_computer_click_to_remove, "${model.sizeOnDisk() / 1_000_000} MB")
            is desktop.sing.SingModel.State.Downloading -> tr(R.string.downloading_5, (m.fraction * 100).toInt())
            else -> tr(R.string.only_for_japanese_songs, model.sizeText())
        },
        action = true,
    ) {
        when (state) {
            desktop.sing.SingModel.State.Ready -> desktop.lyrics.JapaneseReadings.delete()
            is desktop.sing.SingModel.State.Downloading -> {}
            else -> scope.launch { model.download() }
        }
    }
}

/** Clear sung songs: every song's separated vocals go (worked out again the next time). */
@Composable
private fun SingClearRow(parts: desktop.sing.SingParts) {
    var used by remember { mutableStateOf(parts.sing.store.bytes()) }
    LinkRow(tr(R.string.clear_sung_songs), value = tr(R.string.using, "${used / 1_000_000} MB"), info = tr(R.string.songs_are_worked_out_again_the), action = true) {
        parts.sing.clearStore(); used = 0
    }
}
