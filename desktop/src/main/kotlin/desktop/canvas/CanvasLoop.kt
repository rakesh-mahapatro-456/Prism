package desktop.canvas

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.prism.music.data.canvas.CanvasArtwork
import com.prism.music.data.prefs.AppSettings
import com.prism.music.ui.components.LocalHiddenByPlayer
import com.prism.music.ui.theme.LocalAppSettings
import desktop.video.LoopClock
import desktop.video.VideoFit
import desktop.video.VideoImage
import desktop.video.VideoSource
import desktop.video.VideoStream
import desktop.video.rememberVideoPicture
import kotlinx.coroutines.delay

/** Where a canvas shows: in the cover's place, or behind the whole player window. */
enum class CanvasPlace { COVER, WINDOW }

/**
 * Whether the canvas fills the player window (the phone's canvasFillsPlayer and canvasFullScreen, for a window):
 * Canvas's "Full screen" is picked and the picture is a loop cut from the music video or Spotify's canvas. An animated
 * cover always plays in the cover's place (owner, 2026-11-13: it "should never have the full screen canvas look").
 */
fun canvasFillsWindow(settings: AppSettings, art: CanvasArtwork?): Boolean =
    art != null && settings.behavior.canvas.fillsBackground && (art.clip != null || (art.spotify && settings.behavior.canvas.enabled))

/**
 * Whether the canvas moves now (the phone's canvasMoves, on a computer): the window can be seen ([shown]: not minimized,
 * not hidden to the tray), nothing holds it ([hold]: a sheet over it), Reduce motion is off, and the song hasn't been
 * paused for long ([pausedLong]: [PAUSED_HOLD_MS]). Otherwise it holds its frame and nothing is decoded. Performance
 * mode turns Canvas off before it gets here (its settings read Canvas as off).
 */
fun canvasMoves(shown: Boolean, hold: Boolean, reduceMotion: Boolean, pausedLong: Boolean): Boolean =
    shown && !hold && !reduceMotion && !pausedLong

/** A song paused this long holds its canvas still (the phone's PAUSED_HOLD_MS). */
const val PAUSED_HOLD_MS = 30_000L

/**
 * A picture narrower than this share of its window's shape is square or upright for it: filling the window would cut
 * away most of it, so it shows whole beside a blurred, darkened copy of itself ([CanvasLoop] in [CanvasPlace.WINDOW]).
 */
fun narrowInWindow(pictureAspect: Float, windowAspect: Float): Boolean = pictureAspect < windowAspect * 0.75f

/**
 * The darkening over a canvas behind the player (the phone's canvasScrim, for the controls up or away): top, middle
 * and bottom alphas. [brightness] is Canvas's brightness (0.5..1.5, 1 as Prism comes).
 */
fun canvasScrim(controls: Float, brightness: Float = 1f): FloatArray {
    val c = controls.coerceIn(0f, 1f)
    val scale = 2f - brightness.coerceIn(0.5f, 1.5f)
    val top = ((0.12f + 0.21f * c) * scale).coerceIn(0.2f * c, 0.92f)
    val mid = ((0.18f + 0.35f * c) * scale).coerceIn(0f, 0.92f)
    val bottom = ((0.6f + 0.23f * c) * scale).coerceIn(0.55f, 0.92f)
    return floatArrayOf(top, mid, bottom)
}

/**
 * A song's canvas, looping (B29): its animated cover (Apple's HLS, Tidal's MP4, the community list's), Spotify's
 * canvas, or its loop from the music video. Silent: only the picture is read. It fades in over whatever is under it
 * (the still cover) once its first frame is up, and tells [onReady] (false: it couldn't play, the cover stays).
 *
 * In [CanvasPlace.COVER] it fills the cover's box (cropped to it). In [CanvasPlace.WINDOW] a picture as wide as the
 * window fills it; a square or upright one shows whole, full height, at [panelX] (0: the left edge, 1: the right),
 * over a blurred, darkened copy of itself filling the rest; [controls] (1: up, 0: faded) and [brightness] set the wash.
 */
@Composable
fun CanvasLoop(
    art: CanvasArtwork,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    place: CanvasPlace = CanvasPlace.COVER,
    panelX: Float = 0f,
    controls: Float = 1f,
    brightness: Float = 1f,
    hold: Boolean = false,
    onReady: (Boolean) -> Unit = {},
) {
    val settings = LocalAppSettings.current
    val hidden = LocalHiddenByPlayer.current
    var url by remember(art.url) { mutableStateOf(art.url) }
    var failed by remember(art.url) { mutableStateOf(false) }
    val clip = art.clip
    val stream = remember(url) {
        // B30: a loop from a music video plays only its part of the kept file, round and round.
        // FFmpeg's own decoder: loops are short and small, and Windows' decoder has only a few sessions to give (a music
        // video playing beside a canvas keeps one; loops opened one after another kept the GPU's sessions busy in tests).
        if (clip != null) VideoStream(VideoSource.Link(clipFile(url), name = "clip"), loop = true, hardware = false, part = clipPart(clip))
        else VideoStream(VideoSource.Link(url, name = "canvas"), loop = true, hardware = false)
    }
    // A loop's black bars stay out of the picture, and its crop follows the scene playing (the phone's cropTransform).
    val bars = remember(clip) { clip?.bars?.takeIf { it.any }?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) } }
    val focusAt: ((Long) -> Float)? = remember(clip) { clip?.let { c -> { ms: Long -> c.cropAt(c.startMs + ms.coerceAtLeast(0) % c.lengthMs.coerceAtLeast(1)) } } }
    DisposableEffect(stream) { onDispose { stream.close() } }
    val ready by rememberUpdatedState(onReady)
    // The square picture failed (a link gone): the upright one, else the still cover stays.
    LaunchedEffect(stream) {
        while (stream.failure == null && stream.info == null) delay(150)
        if (stream.failure != null) {
            CanvasLoopStats.lastError = "${stream.failure}"
            val other = art.fallbackUrl
            if (other != null && url != other) url = other else { failed = true; ready(false) }
        }
    }
    var pausedLong by remember { mutableStateOf(false) }
    LaunchedEffect(isPlaying) {
        pausedLong = false
        if (!isPlaying) { delay(PAUSED_HOLD_MS); pausedLong = true }
    }
    val moving = canvasMoves(shown = !hidden(), hold = hold, reduceMotion = settings.reduceMotion, pausedLong = pausedLong)
    val clock = remember(art.url) { LoopClock() }
    val picture = rememberVideoPicture(stream, clock::timeMs, running = moving)
    // Held: the clock stops and nothing more is decoded once a frame is up (a first frame is still decoded to show).
    LaunchedEffect(moving, picture.ready) {
        if (moving) clock.run() else clock.hold()
        stream.setPaused(!moving && picture.ready)
    }
    LaunchedEffect(picture.ready) { if (picture.ready) ready(true) }
    if (failed) return
    val shownAlpha by animateFloatAsState(if (picture.ready) 1f else 0f, tween(if (settings.reduceMotion) 0 else 450), label = "canvasIn")
    Box(modifier.graphicsLayer { alpha = shownAlpha }.testTag("canvas_loop_${place.name.lowercase()}")) {
        when (place) {
            CanvasPlace.COVER -> VideoImage(picture, Modifier.fillMaxSize(), VideoFit.CROP, bars = bars, focusAt = focusAt)
            CanvasPlace.WINDOW -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val windowAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
                if (!narrowInWindow(picture.aspect, windowAspect)) {
                    VideoImage(picture, Modifier.fillMaxSize(), VideoFit.CROP, bars = bars, focusAt = focusAt)
                } else {
                    // The blurred surround: the same frame, filling and softened (no larger decode for it).
                    VideoImage(picture, Modifier.fillMaxSize().blur(48.dp).testTag("canvas_surround"), VideoFit.CROP, sizesStream = false)
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
                    val panelW = maxHeight * picture.aspect
                    val x = (maxWidth - panelW) * panelX.coerceIn(0f, 1f)
                    // Mac port: a side of the panel not at the window's edge fades into the surround (with the player at
                    // the left, its right edge cut across the title in a hard line).
                    val fadeLeft = x.value > 1f
                    val fadeRight = (x + panelW).value < maxWidth.value - 1f
                    VideoImage(
                        picture,
                        Modifier.fillMaxHeight().width(panelW).offset(x = x)
                            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                if (fadeLeft || fadeRight) drawRect(
                                    Brush.horizontalGradient(
                                        0f to (if (fadeLeft) Color.Transparent else Color.Black), 0.18f to Color.Black,
                                        0.82f to Color.Black, 1f to (if (fadeRight) Color.Transparent else Color.Black),
                                    ),
                                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                                )
                            }
                            .testTag("canvas_panel"),
                        VideoFit.FIT,
                    )
                }
                val (top, mid, bottom) = canvasScrim(controls, brightness).let { Triple(it[0], it[1], it[2]) }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(0f to Color.Black.copy(alpha = top), 0.5f to Color.Black.copy(alpha = mid), 1f to Color.Black.copy(alpha = bottom)),
                    ),
                )
            }
        }
    }
}

/** The kept file of a loop from a music video, from its address ("file://" + path + "#start-end", the phone's fileUrl). */
fun clipFile(url: String): String = url.removePrefix("file://").substringBeforeLast('#')

/** The loop's part of its kept file, in the file's own time (the phone's loopCut, without its key-frame slack). */
fun clipPart(clip: com.prism.music.data.canvas.VideoClip): LongRange {
    val start = (clip.startMs - clip.fileStartMs).coerceAtLeast(0)
    return start..(clip.endMs - clip.fileStartMs).coerceAtLeast(start + 1)
}

/** What went wrong with the last canvas that couldn't play (diagnostics, tests). */
object CanvasLoopStats {
    @Volatile var lastError: String? = null
}
