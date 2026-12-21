package desktop.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.prism.music.R
import com.prism.music.data.model.hiRes
import com.prism.music.data.prefs.ImmersiveArt
import com.prism.music.data.prefs.ImmersiveLyrics
import com.prism.music.data.prefs.LyricsBackground
import com.prism.music.tr
import com.prism.music.ui.player.CurrentLyricStrip
import com.prism.music.ui.player.FullArtworkBlurBackdrop
import com.prism.music.ui.player.LyricsBackdrop
import com.prism.music.ui.player.rememberFullArtworkBlur
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.PrismTokens
import desktop.player.PlayerState
import desktop.ui.components.CoverArt
import desktop.ui.lyrics.FullPlayerLyricsPane
import desktop.ui.lyrics.LyricsLoader
import desktop.ui.lyrics.PlayerLyrics
import kotlinx.coroutines.delay

/**
 * Mac port: the main window's state, so the full window view can take the whole screen (macOS's own full screen) and
 * give it back when it closes. Null on Windows, where the view stays inside the window as before.
 */
val LocalFullScreenWindow = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.window.WindowState?> { null }

/** The full window view's controls hide this long after the mouse last moved (unless they're kept on screen). */
const val FULL_WINDOW_CONTROLS_MS = 3_000L

/**
 * The full window view (the phone's immersive mode, Settings → Player → Full window view): the cover fills the window as
 * Artwork picks it (filling it, zoomed out, or whole over its own blur), or the background picked for it; the lyrics a
 * line at a time high, in the middle or low, or all of them over it; a hairline of progress along the bottom; previous,
 * play and next kept on screen ("Keep controls on screen") or shown while the mouse moves. [onExit] leaves the view.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FullWindowView(
    state: PlayerState,
    lyrics: PlayerLyrics,
    lyricsLoader: LyricsLoader,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    cover: Modifier = Modifier,
) {
    val s = LocalAppSettings.current
    val song = state.current
    // Mac port: the whole screen while the view shows; the window goes back to how it was (unless it was full screen already).
    val win = LocalFullScreenWindow.current
    androidx.compose.runtime.DisposableEffect(win) {
        val before = win?.placement
        if (win != null && before != androidx.compose.ui.window.WindowPlacement.Fullscreen) win.placement = androidx.compose.ui.window.WindowPlacement.Fullscreen
        onDispose { if (win != null && before != null && before != androidx.compose.ui.window.WindowPlacement.Fullscreen) win.placement = before }
    }
    val art = song?.let { desktop.data.extras.OwnCovers.artOf(it) }?.let { com.prism.music.data.model.hiResSharp(it, 1200) ?: it } // Fork fix: sharp video frames
    val ground = s.immersiveBackground
    val coverShown = ground == LyricsBackground.PLAYER || ground == LyricsBackground.CANVAS
    val artPick = s.immersiveArt
    val blurred = rememberFullArtworkBlur(art.takeIf { coverShown && artPick != ImmersiveArt.FILL || ground == LyricsBackground.BLUR })
    var moves by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(moves, s.immersiveControls) {
        shown = true
        if (!s.immersiveControls) { delay(FULL_WINDOW_CONTROLS_MS); shown = false }
    }
    Box(
        modifier.fillMaxSize().background(Color.Black).testTag("full_window_view")
            .onPointerEvent(PointerEventType.Move) { moves++ },
    ) {
        if (!coverShown) LyricsBackdrop(ground, s, art, blurred, null, false, state.playing, Modifier.fillMaxSize().testTag("full_window_ground_${ground.name.lowercase()}"))
        if (coverShown && artPick != ImmersiveArt.FILL) FullArtworkBlurBackdrop(blurred, Modifier.fillMaxSize(), scrim = 0.8f)
        if (coverShown) BoxWithConstraints(Modifier.fillMaxSize().then(cover)) {
            val fill = artPick == ImmersiveArt.FILL
            val side = lerp(minOf(maxWidth, maxHeight), maxOf(maxWidth, maxHeight), artPick.zoom)
            val fade = if (fill) 0f else 0.3f
            // Mac port: narrower than the window, the cover's sides fade into its blur too (they met it in a hard edge).
            val sides = !fill && side < maxWidth
            Box(
                (if (fill) Modifier.fillMaxSize() else Modifier.align(Alignment.TopCenter).requiredSize(side))
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        if (fade > 0f) drawRect(
                            Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height * (1f - fade), endY = size.height),
                            blendMode = BlendMode.DstIn,
                        )
                        if (sides) drawRect(
                            Brush.horizontalGradient(0f to Color.Transparent, 0.12f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                    .testTag("full_window_cover_${artPick.name.lowercase()}"),
            ) {
                CoverArt(art, song?.id ?: "prism-full", RectangleShape, Modifier.fillMaxSize())
            }
        }
        // Mac port: the song's canvas, as on the phone's immersive player (it never showed here), over the whole screen
        // once its first frame is up: in the cover's square it moved inside a still, blurred surround, a see-through box
        // on a wide screen. A wide loop fills the screen; an upright one shows whole in the middle over a blur of itself.
        val canvasHub = desktop.canvas.LocalDesktopCanvas.current
        val canvasArt = canvasHub?.shown?.collectAsState()?.value?.takeIf { canvasHub.following?.id == song?.id }
        if (coverShown && canvasArt != null) desktop.canvas.CanvasLoop(
            canvasArt, state.playing, Modifier.fillMaxSize().then(cover).testTag("full_window_canvas"),
            desktop.canvas.CanvasPlace.WINDOW, panelX = 0.5f, controls = 0f, brightness = s.behavior.canvas.brightness,
        )
        val place = s.immersiveLyrics
        val black = { a: Float -> Color.Black.copy(alpha = a) }
        val stops = when (place) {
            ImmersiveLyrics.HIGH -> arrayOf(0f to black(0.62f), 0.42f to black(0.18f), 0.62f to Color.Transparent, 0.84f to black(0.2f), 1f to black(0.55f))
            ImmersiveLyrics.MIDDLE -> arrayOf(0f to black(0.25f), 0.28f to black(0.3f), 0.5f to black(0.5f), 0.72f to black(0.3f), 1f to black(0.55f))
            ImmersiveLyrics.LOW -> arrayOf(0f to black(0.28f), 0.16f to Color.Transparent, 0.5f to Color.Transparent, 0.78f to black(0.42f), 1f to black(0.78f))
            ImmersiveLyrics.FULL -> arrayOf(0f to black(0.5f), 0.5f to black(0.46f), 1f to black(0.66f))
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(*stops)))

        when (place) {
            ImmersiveLyrics.FULL -> FullPlayerLyricsPane(
                song, state.playing, lyricsLoader, Modifier.fillMaxSize().padding(horizontal = 80.dp, vertical = 48.dp).testTag("full_window_lyrics_full"), loaded = lyrics,
            )
            else -> {
                val align = when (place) { ImmersiveLyrics.HIGH -> Alignment.TopCenter; ImmersiveLyrics.MIDDLE -> Alignment.Center; else -> Alignment.BottomCenter }
                Box(
                    Modifier.align(align).fillMaxWidth()
                        .then(if (place == ImmersiveLyrics.MIDDLE) Modifier else Modifier.fillMaxHeight(0.5f))
                        .padding(
                            start = 80.dp, end = 80.dp,
                            top = if (place == ImmersiveLyrics.HIGH) 72.dp else 0.dp,
                            bottom = if (place == ImmersiveLyrics.LOW) 132.dp else 0.dp,
                        )
                        .testTag("full_window_lyrics_${place.name.lowercase()}"),
                    contentAlignment = align,
                ) {
                    lyrics.state?.let { ls ->
                        // The current line, big: the phone's strip in a headline's size.
                        val t = MaterialTheme.typography
                        // Centered, as the phone's line at a time.
                        val centered = s.copy(lyrics = s.lyrics.copy(stripAlign = com.prism.music.data.prefs.LyricsAlign.CENTER))
                        MaterialTheme(typography = t.copy(titleMedium = t.headlineMedium)) {
                            // Mac port: no arrow after the line (it opens nothing here, and sat alone at the window's edge).
                            androidx.compose.runtime.CompositionLocalProvider(LocalAppSettings provides centered, com.prism.music.ui.player.LocalStripArrow provides false) {
                                CurrentLyricStrip(ls, state.playing, onClick = {})
                            }
                        }
                    }
                }
            }
        }

        // How far through the song: a hairline of split light along the very bottom.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).testTag("full_window_progress").drawBehind {
                val d = state.durationMs.coerceAtLeast(1)
                drawRect(Color.White.copy(alpha = 0.12f))
                drawRect(PrismTokens.spectrum(true, 0f, size.width), size = size.copy(width = size.width * (state.positionMs.toFloat() / d).coerceIn(0f, 1f)), alpha = 0.85f)
            },
        )

        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp), enter = fadeIn(), exit = fadeOut()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.testTag("full_window_controls")) {
                Box(Modifier.width(360.dp)) {
                    TransportControls(
                        state.playing, state.shuffle, state.repeat, onPrevious, onTogglePlay, onNext, onSeekBy, {}, {}, small = true, modes = false,
                    )
                }
            }
        }
        // Mac port: what's playing, at the lower left with the controls (the view showed no title at all).
        AnimatedVisibility(shown && song != null, Modifier.align(Alignment.BottomStart).padding(start = 36.dp, bottom = 30.dp), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.widthIn(max = 420.dp).testTag("full_window_title")) {
                Text(
                    song?.title.orEmpty(), style = MaterialTheme.typography.titleLarge, color = Color.White,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    song?.artistText.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f),
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        AnimatedVisibility(shown, Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 20.dp), enter = fadeIn(), exit = fadeOut()) {
            Text(
                tr(R.string.exit_full_screen), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.clip(PlayerPill).border(1.dp, Color.White.copy(alpha = 0.25f), PlayerPill).clickable(onClick = onExit)
                    .padding(horizontal = 12.dp, vertical = 6.dp).testTag("full_window_exit"),
            )
        }
    }
}

private val PlayerPill = androidx.compose.foundation.shape.RoundedCornerShape(50)

