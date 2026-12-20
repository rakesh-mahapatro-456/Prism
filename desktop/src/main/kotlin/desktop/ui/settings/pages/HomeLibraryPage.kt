package desktop.ui.settings.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.prism.music.R
import kotlinx.coroutines.launch
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.FullWidthPictures
import com.prism.music.data.prefs.HomeHeader
import com.prism.music.data.prefs.HomeHeaderHeight
import com.prism.music.data.prefs.HomeSectionConfig
import com.prism.music.data.prefs.HomeSections
import com.prism.music.data.prefs.HomeShortcut
import com.prism.music.data.prefs.LibraryColumns
import com.prism.music.data.prefs.LibraryTile
import com.prism.music.data.prefs.LibraryView
import com.prism.music.data.prefs.ListRows
import com.prism.music.data.prefs.QuickPicksSource
import com.prism.music.data.prefs.RecentShows
import com.prism.music.data.prefs.SearchSection
import com.prism.music.data.prefs.SettingsRepository
import com.prism.music.tr
import com.prism.music.ui.screens.HomeChoices
import com.prism.music.ui.screens.ShowOption
import com.prism.music.ui.screens.TopButtons
import com.prism.music.ui.screens.settings.ChoiceRow
import com.prism.music.ui.screens.settings.LinkRow
import com.prism.music.ui.screens.settings.PickCardsRow
import com.prism.music.ui.screens.settings.PickListRow
import com.prism.music.ui.screens.settings.PickRow
import com.prism.music.ui.screens.settings.ShowChipsRow
import com.prism.music.ui.screens.settings.SliderRow
import com.prism.music.ui.screens.settings.SwitchRow
import com.prism.music.ui.theme.PrismIcons
import desktop.ui.settings.DesktopWords
import desktop.ui.settings.Group
import desktop.ui.settings.OrderRow
import desktop.ui.settings.PageContext
import desktop.ui.settings.PageSpec
import desktop.ui.settings.SettingsPage
import desktop.ui.settings.SettingsPageFrame
import desktop.ui.settings.SheetOfRows
import desktop.ui.settings.TextRow
import kotlin.math.roundToInt

/** Library's tabs, by the name each is stored under (the phone's libraryTabs). */
private val libraryTabs: List<Pair<String, String>>
    get() = listOf(
        "PLAYLISTS" to tr(R.string.playlists), "SONGS" to tr(R.string.songs), "ALBUMS" to tr(R.string.albums), "ARTISTS" to tr(R.string.artists),
        "HISTORY" to tr(R.string.history), "DOWNLOADS" to tr(R.string.downloads),
    )

/** The three tabs that can be a grid or a list: stored name, row name, stored view. */
private val viewTabs: List<Triple<String, Int, (AppSettings) -> LibraryView>> = listOf(
    Triple("PLAYLISTS", R.string.playlists_as) { s -> s.library.views["PLAYLISTS"] ?: s.library.view },
    Triple("ALBUMS", R.string.albums_as) { s -> s.library.views["ALBUMS"] ?: s.library.view },
    Triple("ARTISTS", R.string.artists_as) { s -> s.library.views["ARTISTS"] ?: s.library.view },
)

private fun viewsText(s: AppSettings): String {
    val v = viewTabs.map { it.third(s) }
    return if (v.distinct().size == 1) v.first().label
    else listOf(R.string.playlists, R.string.albums, R.string.artists).zip(v).joinToString(" · ") { (name, view) -> tr(R.string.hl_view_tab, tr(name), view.label) }
}

/** The search chips in their order: the saved ones, then the rest (the phone's chipOrder; "PHONE" is on-this-phone). */
private fun chipOrder(saved: List<String>): List<String> {
    val all = SearchFilter.entries.map { it.name }
    val picked = saved.filter { it in all }.distinct()
    return picked + all.filter { it !in picked }
}

private fun chipLabel(name: String): String = SearchFilter.entries.firstOrNull { it.name == name }?.label ?: name

/**
 * Settings → Home & library, as on the phone: Home (with Customize Home in a sheet: the top of Home, sections,
 * shortcut tiles, options) · Search · Library · Lists · Artist pages. The Replay card, the search keyboard and local
 * files are phone-only or wait for those screens.
 */
object HomeLibraryPage : PageSpec {
    override val keys = listOf(
        "home_continue", "recent_shows", "home_podcasts_button", "home_customize_top_button", "speed_dial_rows",
        "home_header", "greeting_text", "greeting_show_name", "home_header_height", "home_header_picture", "home_layout", "home_shortcuts", "home_playlists",
        "home_recent_tiles", "auto_add_sections", "home_hide_kinds", "quick_picks_source", "quick_picks_radio", "speed_dial_youtube_only",
        "speed_dial_yours_first", "home_customize_button",
        "search_sections", "search_chips",
        "replay_card", "replay_card_graph",
        "library_tiles", "library_playlists_first", "library_view", "library_views", "library_columns", "library_subtitles",
        "library_hidden_tabs", "library_start_tab", "merge_liked_videos",
        "playlist_genres", "playlist_hero_cover", "album_hero_cover", "locate_playing", "list_rows",
        "artist_you", "artist_essentials", "artist_liked", "artist_bio",
    )

    override fun value(s: AppSettings): String = tr(R.string.hl_root_library, viewsText(s))

    @Composable
    override fun Content(ctx: PageContext) {
        val s = ctx.s
        val d = ctx.d
        val prefs = ctx.prefs
        var customizing by remember { mutableStateOf(false) }
        var arranging by remember { mutableStateOf(false) }
        var tiles by remember { mutableStateOf(false) }
        SettingsPageFrame(SettingsPage.HOME_LIBRARY, ctx, keys) {
            Group(tr(R.string.home)) {
                LinkRow(tr(R.string.customize_home), value = tr(R.string.sections_the_top_of_home_shortcuts), icon = PrismIcons.Customize) { customizing = true }
                SwitchRow(
                    tr(R.string.continue_line), s.home.continueLine, info = tr(R.string.d_override_last_album_info),
                    changed = s.home.continueLine != d.home.continueLine,
                ) { prefs.setHomeContinue(it) }
                ChoiceRow(
                    tr(R.string.recently_played_shows), RecentShows.entries, s.behavior.recentShows, { it.label },
                    info = tr(R.string.every_song_you_played_or_the), changed = s.behavior.recentShows != d.behavior.recentShows,
                ) { prefs.setRecentShows(it) }
                val top = HomeChoices.topButtons(s)
                PickListRow(
                    tr(R.string.buttons_at_the_top_of_home), TopButtons.entries, top, { it.label },
                    info = tr(R.string.off_podcasts_opens_from_library_playlists), changed = top != HomeChoices.topButtons(d),
                ) { HomeChoices.setTopButtons(prefs, it) }
                ChoiceRow(
                    tr(R.string.speed_dial_rows), listOf(3, 5, 6), s.home.speedDialRows, { it.toString() },
                    info = tr(R.string.speed_dial_rows_info), changed = s.home.speedDialRows != d.home.speedDialRows,
                ) { prefs.setSpeedDialRows(it) }
            }
            Group(tr(R.string.search)) {
                PickRow(
                    tr(R.string.arrange_search), tr(R.string.hl_shown_of, s.searchSections.size, SearchSection.entries.size),
                    changed = s.searchSections != d.searchSections || s.searchChips != d.searchChips,
                ) { arranging = true }
            }
            // Not "Replay card" for the row too: a group and a row never share a name (the phone's rule).
            Group(tr(R.string.replay_card)) {
                val look = com.prism.music.ui.screens.ReplayCardStyle.entries.firstOrNull { it.name == s.replayCard } ?: com.prism.music.ui.screens.ReplayCardStyle.WASH
                val lookDefault = com.prism.music.ui.screens.ReplayCardStyle.entries.firstOrNull { it.name == d.replayCard } ?: com.prism.music.ui.screens.ReplayCardStyle.WASH
                ChoiceRow(
                    tr(R.string.hl_card_style), com.prism.music.ui.screens.ReplayCardStyle.entries, look, { it.label },
                    info = tr(R.string.how_replay_looks_on_home_from, look.label, look.note), changed = look != lookDefault,
                ) { prefs.setReplayCard(it.name) }
                ChoiceRow(
                    tr(R.string.replay_card_graph), com.prism.music.data.prefs.ReplayGraph.entries, s.view.replayGraph, { it.label },
                    info = tr(R.string.replay_card_graph_info), changed = s.view.replayGraph != d.view.replayGraph,
                ) { prefs.setReplayGraph(it) }
            }
            Group(tr(R.string.library)) {
                val offerUploads = ctx.actions.hasUploads || LibraryTile.UPLOADS in s.library.tiles
                PickRow(
                    tr(R.string.library_tiles), tr(R.string.hl_shown_of, s.library.tiles.size, LibraryTile.offered(offerUploads).size),
                    changed = s.library.tiles != d.library.tiles || s.library.playlistsFirst != d.library.playlistsFirst,
                ) { tiles = true }
                LibraryViewRow(ctx)
                ChoiceRow(
                    tr(R.string.covers_across), LibraryColumns.entries, s.library.columns, { it.label },
                    info = tr(R.string.in_the_grid_auto_fits_as), changed = s.library.columns != d.library.columns,
                ) { prefs.setLibraryColumns(it) }
                SwitchRow(
                    tr(R.string.details_under_each_one), s.library.subtitles, info = tr(R.string.song_counts_owners_and_years),
                    changed = s.library.subtitles != d.library.subtitles,
                ) { prefs.setLibrarySubtitles(it) }
                val hideable = libraryTabs.filter { it.first != "PLAYLISTS" }
                ShowChipsRow(
                    tr(R.string.hl_library_tabs),
                    hideable.map { (key, label) ->
                        ShowOption(label, key !in s.library.hiddenTabs) { show ->
                            prefs.setLibraryHiddenTabs(if (show) s.library.hiddenTabs - key else s.library.hiddenTabs + key)
                        }
                    },
                    info = tr(R.string.hl_library_tabs_info), changed = s.library.hiddenTabs != d.library.hiddenTabs,
                )
                val visible = libraryTabs.filter { it.first == "PLAYLISTS" || it.first !in s.library.hiddenTabs }
                val start = s.library.startTab.takeIf { k -> visible.any { it.first == k } } ?: "PLAYLISTS"
                PickListRow(
                    tr(R.string.open_library_on), visible.map { it.first }, start, { k -> libraryTabs.firstOrNull { it.first == k }?.second ?: k },
                    changed = s.library.startTab != d.library.startTab, searchable = false,
                ) { prefs.setLibraryStartTab(it) }
                SwitchRow(
                    tr(R.string.a_song_and_its_video_as), s.mergeLikedVideos,
                    info = tr(R.string.liked_both_they_show_once_as) + ". " + tr(R.string.when_you_ve_liked_a_song),
                    changed = s.mergeLikedVideos != d.mergeLikedVideos,
                ) { prefs.setMergeLikedVideos(it) }
            }
            Group(tr(R.string.hl_lists)) {
                ShowChipsRow(
                    tr(R.string.hl_show_in_lists),
                    listOf(ShowOption(tr(R.string.hl_genres), s.behavior.playlistGenres) { prefs.setPlaylistGenres(it) }),
                    info = tr(R.string.hl_lists_show_info), changed = s.behavior.playlistGenres != d.behavior.playlistGenres,
                )
                ChoiceRow(
                    tr(R.string.hl_full_width_pictures), FullWidthPictures.entries, s.fullWidthPictures, { it.label },
                    info = tr(R.string.hl_full_width_pictures_info), changed = s.fullWidthPictures != d.fullWidthPictures,
                ) { prefs.setFullWidthPictures(it) }
                SwitchRow(
                    tr(R.string.hl_locate_button), s.behavior.locatePlaying, info = tr(R.string.hl_locate_button_info),
                    changed = s.behavior.locatePlaying != d.behavior.locatePlaying,
                ) { prefs.setLocatePlaying(it) }
                PickCardsRow(
                    tr(R.string.rows_in_lists), ListRows.entries, s.view.listRows, { it.label },
                    info = tr(R.string.rows_in_lists_info), changed = s.view.listRows != d.view.listRows, columns = 3,
                    onPick = { prefs.setListRows(it) },
                ) { ListRowsExample(it) }
            }
            Group(tr(R.string.artist_pages)) {
                val b = s.behavior
                ShowChipsRow(
                    tr(R.string.hl_show_on_artist_pages),
                    listOf(
                        ShowOption(tr(R.string.artist_you_title), b.artistYou) { prefs.setArtistYou(it) },
                        ShowOption(tr(R.string.artist_essentials_title), b.artistEssentials) { prefs.setArtistEssentials(it) },
                        ShowOption(tr(R.string.artist_liked_title), b.artistLiked) { prefs.setArtistLiked(it) },
                        ShowOption(tr(R.string.artist_bio_title), b.artistBio) { prefs.setArtistBio(it) },
                    ),
                    info = tr(R.string.d_override_artist_show_info),
                    changed = b.artistYou != d.behavior.artistYou || b.artistEssentials != d.behavior.artistEssentials ||
                        b.artistLiked != d.behavior.artistLiked || b.artistBio != d.behavior.artistBio,
                )
            }
        }
        if (customizing) CustomizeHomeSheet(ctx) { customizing = false }
        if (arranging) SheetOfRows(tr(R.string.arrange_search), { arranging = false }) {
            OrderRow(tr(R.string.arrange_search), SearchSection.entries, s.searchSections, { it.label }, changed = s.searchSections != d.searchSections, min = 1) {
                prefs.setSearchSections(it)
            }
            val chips = chipOrder(s.searchChips)
            OrderRow(
                tr(R.string.search_chips), chips, chips, ::chipLabel, info = tr(R.string.search_opens_on_the_first_one),
                changed = s.searchChips.isNotEmpty() && s.searchChips != d.searchChips, min = chips.size,
            ) { prefs.setSearchChips(it) }
        }
        if (tiles) SheetOfRows(tr(R.string.library_tiles), { tiles = false }) {
            OrderRow(
                tr(R.string.library_tiles), LibraryTile.offered(ctx.actions.hasUploads || LibraryTile.UPLOADS in s.library.tiles), s.library.tiles, { it.label }, changed = s.library.tiles != d.library.tiles,
            ) { prefs.setLibraryTiles(it) }
            ChoiceRow(
                tr(R.string.where_your_playlists_go), listOf(false, true), s.library.playlistsFirst,
                { if (it) tr(R.string.playlists_first) else tr(R.string.tiles_first) },
                changed = s.library.playlistsFirst != d.library.playlistsFirst,
            ) { prefs.setLibraryPlaylistsFirst(it) }
        }
    }
}

/** View: every tab at once, then each of the three its own way (the phone's LibraryViewRow). */
@Composable
private fun LibraryViewRow(ctx: PageContext) {
    val s = ctx.s
    val title = tr(R.string.hl_view)
    var open by remember { mutableStateOf(false) }
    val changed = viewTabs.any { it.third(s) != it.third(ctx.d) }
    PickRow(title, viewsText(s), info = tr(R.string.hl_view_info), changed = changed) { open = true }
    if (open) SheetOfRows(title, { open = false }) {
        val all = viewTabs.map { it.third(s) }.distinct().singleOrNull()
        ChoiceRow(DesktopWords.EVERY_TAB, LibraryView.entries, all ?: s.library.view, { it.label }) { ctx.prefs.setLibraryView(it) }
        viewTabs.forEach { (tab, name, now) ->
            ChoiceRow(tr(name), LibraryView.entries, now(s), { it.label }) { ctx.prefs.setLibraryTabView(tab, it) }
        }
    }
}

/** Customize Home (a screen of its own on the phone): the top of Home, its sections, the shortcut tiles and options. */
@Composable
private fun CustomizeHomeSheet(ctx: PageContext, onDismiss: () -> Unit) {
    val s = ctx.s
    val d = ctx.d
    val prefs = ctx.prefs
    val header = s.home.header
    SheetOfRows(tr(R.string.customize_home), onDismiss) {
        Heading(tr(R.string.top_of_home))
        ChoiceRow(tr(R.string.style), HomeHeader.entries, header, { it.label }, changed = header != d.home.header) { prefs.setHomeHeader(it) }
        if (header != HomeHeader.NONE) {
            TextRow(
                tr(R.string.headline), s.greetingText, tr(R.string.good_morning_afternoon_evening), changed = s.greetingText != d.greetingText,
            ) { prefs.setGreetingText(it) }
            SwitchRow(tr(R.string.show_your_name), s.greetingShowName, changed = s.greetingShowName != d.greetingShowName) { prefs.setGreetingShowName(it) }
        }
        if (header == HomeHeader.PICTURE) HeaderPictureRow(s, prefs, changed = s.home.headerPicture != d.home.headerPicture)
        if (header == HomeHeader.PICTURE || header == HomeHeader.NOW_PLAYING) ChoiceRow(
            tr(R.string.height), HomeHeaderHeight.entries, s.home.headerHeight, { it.label }, changed = s.home.headerHeight != d.home.headerHeight,
        ) { prefs.setHomeHeaderHeight(it) }

        Heading(tr(R.string.sections))
        SectionsRow(s.home.layout, changed = s.home.layout != d.home.layout, years = ctx.actions.playedYears) { prefs.setHomeLayout(it) }

        Heading(tr(R.string.section_shortcut_tiles))
        ShowChipsRow(
            tr(R.string.show),
            HomeShortcut.entries.map { sc ->
                val on = sc in s.home.shortcuts
                ShowOption(if (on) "${s.home.shortcuts.indexOf(sc) + 1}  ${sc.label}" else sc.label, on) {
                    prefs.setHomeShortcuts(if (on) s.home.shortcuts - sc else s.home.shortcuts + sc)
                }
            },
            info = tr(R.string.shortcuts_appear_in_the_order_you), changed = s.home.shortcuts != d.home.shortcuts,
        )
        OrderRow(
            tr(R.string.pinned_playlists), s.home.playlists, s.home.playlists, { it.title }, info = tr(R.string.shown_as_tiles_after_the_shortcuts),
            changed = s.home.playlists != d.home.playlists,
        ) { prefs.setHomePlaylists(it) }
        SliderRow(
            tr(R.string.recently_played_albums), s.home.recentTiles.toFloat(), 0f..6f, { v -> v.roundToInt().let { if (it == 0) tr(R.string.off) else "$it" } },
            steps = 5, changed = s.home.recentTiles != d.home.recentTiles,
        ) { prefs.setHomeRecentTiles(it.roundToInt()) }

        Heading(tr(R.string.options))
        SwitchRow(
            tr(R.string.add_new_sections_automatically), s.autoAddSections, info = tr(R.string.new_shelves_from_youtube_music_appear) + ".",
            changed = s.autoAddSections != d.autoAddSections,
        ) { prefs.setAutoAddSections(it) }
        ShowChipsRow(
            tr(R.string.ch_hide_from_home),
            listOf(HomeSections.KIND_VIDEOS to tr(R.string.videos), HomeSections.KIND_PODCASTS to tr(R.string.podcasts)).map { (kind, label) ->
                ShowOption(label, kind in s.home.hideKinds) { prefs.setHomeHideKind(kind, it) }
            },
            info = tr(R.string.ch_hide_from_home_info), changed = s.home.hideKinds != d.home.hideKinds, tickHides = true,
        )
        ChoiceRow(
            tr(R.string.quick_picks_from), QuickPicksSource.entries, s.behavior.quickPicksSource, { it.label },
            info = tr(R.string.quick_picks_from_info), changed = s.behavior.quickPicksSource != d.behavior.quickPicksSource,
        ) { prefs.setQuickPicksSource(it) }
        SwitchRow(
            tr(R.string.quick_picks_start_a_radio), s.quickPicksRadio,
            info = (if (s.quickPicksRadio) tr(R.string.d_override_pick_plays_similar) else tr(R.string.d_override_pick_plays_quick_picks)) + ".",
            changed = s.quickPicksRadio != d.quickPicksRadio,
        ) { prefs.setQuickPicksRadio(it) }
        SwitchRow(
            tr(R.string.speed_dial_youtube_music_s_only), s.speedDialYouTubeOnly,
            info = tr(R.string.d_override_speed_dial_ytm_info), changed = s.speedDialYouTubeOnly != d.speedDialYouTubeOnly,
        ) { prefs.setSpeedDialYouTubeOnly(it) }
        if (!s.speedDialYouTubeOnly) SwitchRow(
            tr(R.string.speed_dial_your_plays_first), s.behavior.speedDialYoursFirst,
            info = tr(R.string.d_override_speed_dial_plays_first_info), changed = s.behavior.speedDialYoursFirst != d.behavior.speedDialYoursFirst,
        ) { prefs.setSpeedDialYoursFirst(it) }
        // Mac port: both of the phone's Customize buttons, at the top of Home and at its end.
        SwitchRow(
            tr(R.string.customize_button_at_the_top), s.home.customizeTopButton, changed = s.home.customizeTopButton != d.home.customizeTopButton,
        ) { prefs.setHomeCustomizeTopButton(it) }
        SwitchRow(tr(R.string.customize_button_at_the_bottom), s.home.customizeButton, changed = s.home.customizeButton != d.home.customizeButton) { prefs.setHomeCustomizeButton(it) }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
    )
}

/**
 * Home's sections: each shown or hidden and moved up or down (the phone's list, with buttons for its drag); the
 * listener's own sections (pins and rules) can be taken off; "Add a section" brings back Prism's own and the rules.
 */
@Composable
private fun SectionsRow(
    layout: List<HomeSectionConfig>, changed: Boolean, years: suspend () -> List<Int> = { emptyList() }, onChange: (List<HomeSectionConfig>) -> Unit,
) {
    val title = tr(R.string.sections)
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    if (adding) AddSectionSheet(layout, years, { adding = false }) { cfg -> onChange(desktop.ui.screens.OwnSections.add(layout, cfg)) }
    PickRow(title, tr(R.string.hl_shown_of, layout.count { it.visible }, layout.size), info = tr(R.string.d_override_drag_section_info), changed = changed) { open = true }
    if (open) SheetOfRows(title, { open = false }) {
        layout.forEachIndexed { i, cfg ->
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SwitchRow(cfg.titled(), cfg.visible) { v -> onChange(layout.toMutableList().also { it[i] = cfg.copy(visible = v) }) }
                }
                IconButton(onClick = { onChange(layout.toMutableList().apply { add(i - 1, removeAt(i)) }) }, enabled = i > 0) {
                    Icon(PrismIcons.named("ChevronUp"), tr(R.string.move_up), Modifier.size(18.dp))
                }
                IconButton(onClick = { onChange(layout.toMutableList().apply { add(i + 1, removeAt(i)) }) }, enabled = i < layout.lastIndex) {
                    Icon(PrismIcons.named("ChevronDown"), tr(R.string.move_down), Modifier.size(18.dp))
                }
                // A pin or a rule section is the listener's own: it can go (Prism's and YouTube's are only hidden).
                if (desktop.ui.screens.OwnSections.isOwn(cfg.key)) IconButton(
                    onClick = { onChange(layout.filterNot { it.key == cfg.key }) }, modifier = Modifier.testTag("home_section_remove_${cfg.key}"),
                ) { Icon(PrismIcons.Close, tr(R.string.remove), Modifier.size(16.dp)) } else Spacer(Modifier.size(48.dp))
            }
        }
        LinkRow(tr(R.string.add_a_section), Modifier.testTag(HOME_ADD_SECTION), icon = PrismIcons.named("Add")) { adding = true }
    }
}

/** Customize Home's "Add a section" row's tag. */
internal const val HOME_ADD_SECTION = "home_add_section"

/** The phone's "Add a section" sheet: your own sections from your listening, then Prism's own not on Home yet. */
@Composable
private fun AddSectionSheet(layout: List<HomeSectionConfig>, years: suspend () -> List<Int>, onDismiss: () -> Unit, onAdd: (HomeSectionConfig) -> Unit) {
    val played by androidx.compose.runtime.produceState(emptyList<Int>(), years) { value = runCatching { years() }.getOrDefault(emptyList()) }
    val addable = remember(layout, played) { desktop.ui.screens.OwnSections.addable(layout, played) }
    SheetOfRows(tr(R.string.add_a_section), onDismiss) {
        Heading(tr(R.string.your_own))
        addable.own.forEach { cfg ->
            LinkRow(cfg.title, Modifier.testTag("home_add_${cfg.key}")) { onAdd(cfg); onDismiss() }
        }
        Text(
            tr(R.string.to_pin_an_album_playlist_artist), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Heading(tr(R.string.from_prism))
        if (addable.prism.isEmpty()) Text(
            tr(R.string.everything_s_already_on_home), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        addable.prism.forEach { cfg ->
            LinkRow(cfg.title, Modifier.testTag("home_add_${cfg.key}")) { onAdd(cfg); onDismiss() }
        }
    }
}

/** "Rows in lists"' card: four rows of a song list drawn the way [rows] sets them apart (the phone's ListRowsExample). */
@Composable
private fun ListRowsExample(rows: ListRows) {
    val ink = MaterialTheme.colorScheme.onSurface
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        repeat(4) { i ->
            val look = when {
                rows == ListRows.LINES -> Modifier.drawBehind {
                    val stroke = maxOf(1f, 0.6.dp.toPx())
                    drawLine(ink.copy(alpha = 0.14f), Offset(34.dp.toPx(), size.height - stroke / 2f), Offset(size.width, size.height - stroke / 2f), stroke)
                }
                rows == ListRows.ALTERNATING && i % 2 == 1 -> Modifier.background(ink.copy(alpha = 0.06f))
                else -> Modifier
            }
            Row(Modifier.fillMaxWidth().then(look).padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(ink.copy(alpha = 0.22f)))
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(0.8f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(ink.copy(alpha = 0.5f)))
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth(0.5f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(ink.copy(alpha = 0.28f)))
                }
            }
        }
    }
}

/** Where Customize Home's photo comes from and is kept: Windows' file dialog and the data folder (tests set their own). */
object HeaderPicturePicker {
    @Volatile var pick: () -> java.io.File? = ::pickImageFile
    @Volatile var dir: () -> java.io.File = { java.io.File(desktop.data.DesktopPaths.dataDir, "backdrops") }
    /** The name a picked photo is kept under (the phone's "home-header"). */
    const val NAME = "home-header"
}

/** What the header's picture is, in words: "Your photo" or the design's name (the phone's headerPictureLabel). */
internal fun headerPictureLabel(stored: String): String =
    com.prism.music.ui.theme.Backdrop.parse(stored).first.let { if (it == com.prism.music.ui.theme.Backdrop.PHOTO) tr(R.string.your_photo) else it.label }

/** One line of the picture's list: a design, or your photo ([design] null). */
private data class HeaderPicture(val design: com.prism.music.ui.theme.Backdrop?)

/**
 * The picture behind the greeting (the phone's HeaderPictureRow): one of the background designs, or a photo of your own
 * from Windows' file dialog, kept scaled in the data folder as Screen backgrounds keeps its photos. With a photo set,
 * picking "Your photo" again chooses another.
 */
@androidx.compose.runtime.Composable
private fun HeaderPictureRow(s: AppSettings, prefs: SettingsRepository, changed: Boolean) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val current = com.prism.music.ui.theme.Backdrop.parse(s.home.headerPicture).first
    val photo = current == com.prism.music.ui.theme.Backdrop.PHOTO
    val today = remember { com.prism.music.data.looks.Seasons.today() }
    val designs = com.prism.music.ui.theme.Backdrop.entries.filter {
        (it.group == com.prism.music.ui.theme.BackdropGroup.COLOR || it.group == com.prism.music.ui.theme.BackdropGroup.DESIGNS) &&
            (it.offeredOn(today) || it == current)
    }
    fun choosePhoto() {
        val picked = HeaderPicturePicker.pick() ?: return
        scope.launch {
            val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { saveBackdropPhoto(picked, HeaderPicturePicker.dir(), HeaderPicturePicker.NAME) }
            if (file != null) prefs.setHomeHeaderPicture(com.prism.music.ui.theme.Backdrop.photoValue(file.absolutePath))
        }
    }
    val options = listOf(HeaderPicture(null)) + designs.map { HeaderPicture(it) }
    PickListRow(
        tr(R.string.picture), options, if (photo) HeaderPicture(null) else HeaderPicture(current),
        { o -> o.design?.label ?: tr(R.string.your_photo) },
        modifier = Modifier.testTag("home_header_picture_row"),
        changed = changed,
        detail = { o -> if (o.design == null && photo) tr(R.string.ch_another_photo) else null },
        onRepick = { if (photo) choosePhoto() },
    ) { o ->
        if (o.design == null) choosePhoto() else prefs.setHomeHeaderPicture(o.design.name)
    }
}
