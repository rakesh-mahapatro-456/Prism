package desktop.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.R
import com.prism.music.data.lyrics.Lyrics
import com.prism.music.data.model.hiRes
import com.prism.music.tr
import com.prism.music.ui.theme.LocalArtworkColor
import com.prism.music.ui.theme.PrismTokens
import desktop.os.ScreenAwake
import desktop.player.PlayerState
import desktop.ui.components.CoverArt
import desktop.ui.components.accessibleButtonSemantics
import desktop.ui.components.desktopFocusRing
import desktop.ui.lyrics.LyricsLoader
import desktop.ui.lyrics.activeLineIndex
import desktop.ui.theme.PrismDesktopTheme
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import kotlin.math.sin

/** Test tags for [AmbientScreen]. */
object AmbientTags {
    const val SCREEN = "ambient_screen"
    const val CLOCK = "ambient_clock"
    const val COVER = "ambient_cover"
    const val TITLE = "ambient_title"
    const val ARTIST = "ambient_artist"
    const val LYRIC = "ambient_lyric"
    const val PROGRESS = "ambient_progress"
    const val EXIT = "ambient_exit"
}

private const val CLOCK_TICK_MS = 10_000L
private const val LYRIC_TICK_MS = 350L
private const val EXIT_HIDE_MS = 3_000L

/**
 * The slow drift that keeps the ambient screen burn-in safe: a few dp, one loop every several minutes
 * (the phone's `ui/tv/Ambient.kt` formula).
 */
fun ambientDrift(nowMs: Long): DpOffset {
    val t = nowMs / 1000.0
    return DpOffset(
        (14 * sin(t / 420.0 * 2 * Math.PI)).dp,
        (10 * sin(t / 300.0 * 2 * Math.PI)).dp,
    )
}

/** Formats [nowMs] as a short local clock string (e.g. "9:41 PM"). */
fun formatAmbientClock(nowMs: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(nowMs))

/**
 * Near-black radial-gradient backdrop matching `ui/tv/TvAmbient.kt` and `TvHome.tvBackdrop`:
 * a dimmed wash of the cover's accent over `#050507`.
 */
private fun Modifier.ambientBackdrop(accent: Color?, base: Color = Color(0xFF050507)): Modifier = drawBehind {
    drawRect(base)
    if (accent != null) {
        drawRect(
            Brush.radialGradient(
                listOf(accent.copy(alpha = 0.42f), accent.copy(alpha = 0.12f), Color.Transparent),
                center = Offset(size.width * 0.18f, 0f),
                radius = size.width * 0.75f,
            ),
        )
    }
}

/**
 * Ambient / desk screen (B50): a calm full-window view inside Prism with a big cover, a clock,
 * and the current lyric line on a dimmed near-black background that drifts slowly to avoid burn-in.
 * Respects Reduce motion and Performance mode (stops drift and fades). Keeps the screen awake while open.
 * Esc or the exit pill closes it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AmbientScreen(
    state: PlayerState,
    lyricsLoader: LyricsLoader = LyricsLoader.None,
    positionNow: () -> Long = { state.positionMs },
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: () -> Long = { System.currentTimeMillis() },
    accentOverride: Color? = null,
) {
    val settings = PrismDesktopTheme.settings
    val still = settings.reduceMotion || settings.performanceMode
    val song = state.current
    val art = song?.let { desktop.data.extras.OwnCovers.artOf(it) }?.let { com.prism.music.data.model.hiResSharp(it, 544) ?: it } // Fork fix: sharp video frames
    val accent = (accentOverride ?: LocalArtworkColor.current)?.takeIf { !settings.performanceMode }
    val ink = Color(0xFFD8D8DE)

    DisposableEffect(Unit) {
        ScreenAwake.hold()
        onDispose { ScreenAwake.release() }
    }

    val clockMs by produceState(nowMs()) {
        while (true) {
            value = nowMs()
            delay(CLOCK_TICK_MS)
        }
    }
    val clockText = remember(clockMs / 60_000L) { formatAmbientClock(clockMs) }
    val drift = if (still) DpOffset.Zero else ambientDrift(clockMs)

    val lyrics by produceState<Lyrics?>(null, song?.id, lyricsLoader) {
        value = song?.let { runCatching { lyricsLoader.load(it) }.getOrNull() }
    }
    val lyricLines = lyrics?.takeIf { it.synced }?.lines.orEmpty()
    val activeLine by produceState<String?>(null, lyricLines, state.playing, song?.id) {
        if (lyricLines.isEmpty()) {
            value = null
            return@produceState
        }
        while (true) {
            val idx = activeLineIndex(lyricLines, positionNow())
            value = lyricLines.getOrNull(idx)?.takeIf { !it.isGap && it.text.isNotBlank() }?.text
            if (!state.playing) break
            delay(LYRIC_TICK_MS)
        }
    }

    var pointerMoves by remember { mutableIntStateOf(0) }
    var exitShown by remember { mutableStateOf(true) }
    LaunchedEffect(pointerMoves) {
        exitShown = true
        delay(EXIT_HIDE_MS)
        exitShown = false
    }

    val screenDesc = tr(R.string.tv_ambient_screen)
    Box(
        modifier = modifier
            .fillMaxSize()
            .ambientBackdrop(accent?.copy(alpha = 0.5f))
            .onPointerEvent(PointerEventType.Move) { pointerMoves++ }
            .focusable()
            .semantics { contentDescription = screenDesc }
            .testTag(AmbientTags.SCREEN),
    ) {
        // Top-right clock, drifting gently with the content.
        Text(
            text = clockText,
            style = MaterialTheme.typography.headlineMedium,
            color = ink.copy(alpha = 0.65f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 28.dp, end = 36.dp)
                .offset(drift.x, drift.y)
                .testTag(AmbientTags.CLOCK),
        )

        // Centered big cover, title, artist, and current lyric line (matching TvAmbientScreen).
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 48.dp)
                .offset(drift.x, drift.y),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CoverArt(
                thumbnail = art,
                seedKey = song?.id ?: "prism-ambient",
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .size(260.dp)
                    .testTag(AmbientTags.COVER),
                contentDescription = song?.title ?: tr(R.string.d_cover),
            )
            Spacer(Modifier.height(24.dp))
            Text(
                text = song?.title ?: tr(R.string.widget_nothing),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .testTag(AmbientTags.TITLE),
            )
            val artist = song?.artistText.orEmpty()
            if (artist.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = artist,
                    style = MaterialTheme.typography.titleLarge,
                    color = ink.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .testTag(AmbientTags.ARTIST),
                )
            }
            if (activeLine != null) {
                Spacer(Modifier.height(28.dp))
                Text(
                    text = activeLine!!,
                    style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, fontWeight = FontWeight.Medium),
                    color = ink.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .testTag(AmbientTags.LYRIC),
                )
            }
        }

        // Subtle hairline progress along the bottom.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.dp)
                .testTag(AmbientTags.PROGRESS)
                .drawBehind {
                    val d = state.durationMs.coerceAtLeast(1L)
                    drawRect(Color.White.copy(alpha = 0.10f))
                    val frac = (state.positionMs.toFloat() / d).coerceIn(0f, 1f)
                    drawRect(
                        PrismTokens.spectrum(true, 0f, size.width),
                        size = size.copy(width = size.width * frac),
                        alpha = 0.65f,
                    )
                },
        )

        // Subtle exit pill in top-start so it stays clear of the top-right clock.
        val pill = RoundedCornerShape(50)
        AnimatedVisibility(
            visible = exitShown,
            modifier = Modifier.align(Alignment.TopStart).padding(top = 20.dp, start = 24.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            val exitLabel = tr(R.string.exit_full_screen)
            Text(
                text = exitLabel,
                style = MaterialTheme.typography.labelMedium,
                color = ink.copy(alpha = 0.85f),
                modifier = Modifier
                    .clip(pill)
                    .border(1.dp, ink.copy(alpha = 0.25f), pill)
                    .desktopFocusRing(pill)
                    .accessibleButtonSemantics(exitLabel)
                    .clickable(onClick = onExit)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag(AmbientTags.EXIT),
            )
        }
    }
}
