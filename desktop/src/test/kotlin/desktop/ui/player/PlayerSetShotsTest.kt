package desktop.ui.player

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.prism.music.data.model.AlbumRef
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.prefs.AppSettings
import com.prism.music.data.prefs.BleedFit
import com.prism.music.data.prefs.ImmersiveLyrics
import com.prism.music.data.prefs.PlayerButton
import com.prism.music.data.prefs.ScrubberStyle
import com.prism.music.data.prefs.ThemeMode
import com.prism.music.data.prefs.TransportStyle
import desktop.player.PlayerState
import desktop.ui.components.LocalDesktopImageLoader
import desktop.ui.lyrics.LyricsLoader
import desktop.ui.screens.FullPlayerView
import desktop.ui.screens.PlayerPageMemory
import desktop.ui.state.FullPlayerTab
import desktop.ui.theme.PrismDesktopTheme
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pictures of the full player in the Player settings this work reads (edge to edge, the full window view, the button
 * capsule, Up next's headings and lengths, the lyric under the cover), light and dark, for a person to look at
 * (build/shots/playerset; -Dprism.shots=<folder> puts them elsewhere).
 */
class PlayerSetShotsTest {
    private val out = File(System.getProperty("prism.shots") ?: "build/shots/playerset").apply { mkdirs() }
    private val images = PlayerTestKit.imageLoader()
    private val song = PlayerTestKit.songA.copy(
        album = AlbumRef("Made-up Album", "MPREb_album"), artists = listOf(ArtistRef("One Made-up", "UC1"), ArtistRef("Two Made-up", "UC2")),
    )
    private val st = PlayerState(
        queue = listOf(PlayerTestKit.songB, song, PlayerTestKit.songB.copy(id = "kit-c", title = "Quiet Lantern")), index = 1, playing = true,
        positionMs = 10_500, durationMs = 200_000L, format = "itag 251 opus 160 kbps 48 kHz", volume = 0f,
    )

    private fun shot(name: String, s: AppSettings, lyricsOpen: Boolean = true, height: Int = 860) {
        PlayerPageMemory.lyricsOpen = lyricsOpen
        // The controls kept on screen for the picture (by default they fade while the lyrics are open and the mouse rests).
        val kept = s.copy(view = s.view.copy(panelPlayer = com.prism.music.data.prefs.PanelPlayer.ALWAYS))
        val settings = if (lyricsOpen) kept else kept.copy(behavior = kept.behavior.copy(playerRemembersPage = true))
        val scene = ImageComposeScene(1400, height, Density(1f)) {
            CompositionLocalProvider(LocalDesktopImageLoader provides images) {
                PrismDesktopTheme(settings = settings, systemDark = settings.themeMode == ThemeMode.DARK) {
                    FullPlayerView(
                        state = st, liked = true, activeTab = FullPlayerTab.UP_NEXT, onSelectTab = {}, onClose = {}, onToggleLike = {},
                        onToggleShuffle = {}, onPrevious = {}, onTogglePlay = {}, onNext = {}, onSeek = {}, onSkipTo = {}, onRemoveAt = {},
                        onMove = { _, _ -> }, lyricsLoader = LyricsLoader { PlayerTestKit.lyrics }, positionNow = { 10_500 },
                        onAddToPlaylist = {}, onStartRadio = {}, outputDevice = { "Made-up Speakers" },
                    )
                }
            }
        }
        try {
            var t = 0L
            var img = scene.render(0)
            while (t < 2_000) { Thread.sleep(15); t += 50; img.close(); img = scene.render(t * 1_000_000L) }
            val file = File(out, "$name.png")
            file.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            img.close()
            assertTrue(file.length() > 10_000)
        } finally {
            scene.close()
            PlayerPageMemory.lyricsOpen = true
        }
    }

    @Test fun pictures() {
        listOf(ThemeMode.DARK, ThemeMode.LIGHT).forEach { mode ->
            val m = mode.name.lowercase()
            val base = AppSettings().copy(themeMode = mode)
            shot("edge-to-edge-$m", base.copy(fullBleedArtwork = true))
            shot("edge-to-edge-whole-roomy-$m", base.copy(fullBleedArtwork = true, view = base.view.copy(bleedFit = BleedFit.FIT, bleedRoomy = true)))
            shot("full-window-$m", base.copy(immersivePlayer = true, immersiveControls = true))
            shot("full-window-lyrics-full-$m", base.copy(immersivePlayer = true, immersiveLyrics = ImmersiveLyrics.FULL))
            shot(
                "pill-row-shuffle-repeat-$m",
                base.copy(
                    hideVolumeBar = false, transportStyle = TransportStyle.BUTTON, scrubberStyle = ScrubberStyle.THUMB,
                    player = base.player.copy(shuffleRepeat = true, buttons = listOf(PlayerButton.LYRICS, PlayerButton.QUEUE, PlayerButton.LIKE, PlayerButton.SHARE, PlayerButton.RADIO)),
                ),
            )
            shot("buttons-apart-$m", base.copy(view = base.view.copy(buttonsPill = false), transportStyle = TransportStyle.GLYPHS, scrubberStyle = ScrubberStyle.BOLD))
            shot("queue-headings-lengths-$m", base.copy(view = base.view.copy(queueHeadings = true, queueLengths = true)))
            shot("lyric-under-cover-$m", base, lyricsOpen = false)
            // Mac port: a short window with the lyrics closed: the cover gives way, the button row stays on screen.
            shot("short-window-lyrics-closed-$m", base, lyricsOpen = false, height = 600)
        }
    }
}
