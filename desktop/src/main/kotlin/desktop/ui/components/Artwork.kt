package desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import desktop.ui.theme.PrismDesktopTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSource
import okhttp3.Request
import org.jetbrains.skia.Image as SkiaImage
import java.util.Collections

/**
 * Simple in-memory remote image loader backed by OkHttp + Skia. Null in headless/offline tests.
 * A picture is at most [maxBytes] as read (after gzip is undone), and a redirect is followed only to https on the same
 * host (a few hops), so a picture link from a backup or a phone can't send the computer elsewhere or fill its memory.
 */
class DesktopImageLoader(http: OkHttpClient, private val maxBytes: Long = MAX_BYTES) {
    private val http: OkHttpClient = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val cache: MutableMap<String, ImageBitmap> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 120
        }
    )

    /**
     * The picture at [url]; with [squareVideo] (Settings → Text & icons → "Square covers for videos") a video's frame
     * loses its letterbox bars ([VideoCovers]).
     */
    suspend fun load(url: String, squareVideo: Boolean = false): ImageBitmap? {
        val trim = squareVideo && VideoCovers.isVideoFrame(url)
        val key = if (trim) "$url#square" else url
        cache[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                // A picture kept in Prism's own folder (a cover or photo the listener picked): read from the disk.
                // A downloaded song's cover kept on this computer (desktop/offline) comes from the disk too, offline or not.
                val kept = desktop.offline.OfflineCovers.installed?.fileFor(url)?.let { localBytes("file:" + it.path) }
                val bytes = kept ?: (if (url.startsWith("file:")) localBytes(url) else fetchSharp(url)) ?: return@runCatching null
                val image = SkiaImage.makeFromEncoded(bytes)
                (if (trim) VideoCovers.trimmed(image) else image).toComposeImageBitmap().also { cache[key] = it }
            }.getOrNull()
        }
    }

    /** A `file:` picture's bytes (at most [maxBytes] times four: a photo kept at 1600 px), or null. Blocking. */
    internal fun localBytes(url: String): ByteArray? = runCatching {
        val f = java.io.File(url.removePrefix("file:"))
        if (!f.isFile || f.length() > maxBytes * 4) null else f.readBytes()
    }.getOrNull()

    /** Fork fix: videos known to have no maxresdefault.jpg frame, so their big covers go straight to hqdefault.jpg. */
    private val noMaxRes: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /**
     * Fork fix: [fetch], but a video's maxresdefault.jpg ([com.prism.music.data.model.hiResSharp]) that isn't there
     * falls back to its hqdefault.jpg. Blocking.
     */
    internal fun fetchSharp(url: String): ByteArray? {
        val fallback = com.prism.music.data.model.videoFrameFallback(url) ?: return fetch(url)
        if (url !in noMaxRes) fetch(url)?.let { return it }
        noMaxRes += url
        return fetch(fallback)
    }

    /** The picture's bytes, or null (not found, too big, a redirect elsewhere, not reachable). Blocking. */
    internal fun fetch(url: String): ByteArray? {
        var target = url.toHttpUrlOrNull() ?: return null
        repeat(MAX_REDIRECTS + 1) {
            http.newCall(Request.Builder().url(target).build()).execute().use { resp ->
                if (resp.isRedirect) {
                    val next = resp.header("Location")?.let(target::resolve)
                    if (next == null || !redirectAllowed(target, next)) return null
                    target = next
                } else {
                    if (!resp.isSuccessful) return null
                    if (resp.body.contentLength() > maxBytes) return null
                    return readAtMost(resp.body.source(), maxBytes)
                }
            }
        }
        return null
    }

    companion object {
        /** Far over any cover or avatar YouTube serves. */
        const val MAX_BYTES = 5L * 1024 * 1024
        private const val MAX_REDIRECTS = 3

        /** A redirect is followed only to https, on the same host. */
        fun redirectAllowed(from: HttpUrl, to: HttpUrl): Boolean = to.isHttps && to.host.equals(from.host, ignoreCase = true)

        /** All of [source] if it's at most [max] bytes, else null (reading stops just past [max]). */
        internal fun readAtMost(source: BufferedSource, max: Long): ByteArray? {
            val buf = Buffer()
            while (buf.size <= max) {
                if (source.read(buf, 64 * 1024) == -1L) return buf.readByteArray()
            }
            return null
        }
    }
}

val LocalDesktopImageLoader = staticCompositionLocalOf<DesktopImageLoader?> { null }

/** Prism's rainbow spectrum badge used in the title bar and tray. */
@Composable
fun PrismLogo(size: Dp = 16.dp, modifier: Modifier = Modifier) {
    val colors = PrismDesktopTheme.colors
    val shapes = PrismDesktopTheme.shapes
    val sweep = remember(colors.spectrum) { colors.spectrum + colors.spectrum.first() }
    Canvas(modifier.size(size).clip(shapes.rounded(4.dp))) {
        drawRect(brush = Brush.sweepGradient(sweep))
    }
}

/**
 * Displays remote artwork when [thumbnail] loads, or a deterministic gradient swatch from
 * [PrismDesktopTheme.colors.placeholderSwatches] while loading / offline / in placeholder views.
 */
@Composable
fun CoverArt(
    thumbnail: String?,
    seedKey: String,
    shape: Shape = PrismDesktopTheme.shapes.smallArt,
    modifier: Modifier = Modifier,
    useSpectrumSwatch: Boolean = false,
    contentDescription: String? = null,
) {
    val colors = PrismDesktopTheme.colors
    val loader = LocalDesktopImageLoader.current
    var bitmap by remember(thumbnail) { mutableStateOf<ImageBitmap?>(null) }
    val squareVideo = PrismDesktopTheme.settings.squareVideoCovers

    LaunchedEffect(thumbnail, loader, squareVideo) {
        bitmap = if (!thumbnail.isNullOrBlank() && (thumbnail.startsWith("http") || thumbnail.startsWith("file:")) && loader != null) {
            loader.load(thumbnail, squareVideo)
        } else null
    }

    val brush = remember(seedKey, useSpectrumSwatch, colors) {
        if (useSpectrumSwatch) {
            Brush.sweepGradient(colors.spectrum + colors.spectrum.first())
        } else {
            val palette = colors.placeholderSwatches
            val idx = (seedKey.hashCode().and(0x7fffffff)) % palette.size
            Brush.linearGradient(palette[idx])
        }
    }

    Box(modifier.clip(shape).background(brush)) {
        bitmap?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Interactive horizontal progress / volume bar. */
@Composable
fun InteractiveBar(
    fraction: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    trackColor: Color = PrismDesktopTheme.colors.trackUnfilled,
    fillColor: Color? = null,
    useSpectrumFill: Boolean = false,
    barHeight: Dp = 4.dp,
    /** The played part in this brush (the player bar's progress color); before [useSpectrumFill] and [fillColor]. */
    fillBrush: Brush? = null,
) {
    val colors = PrismDesktopTheme.colors
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .height(20.dp)
            .pointerInput(onChange) {
                detectTapGestures { offset ->
                    if (size.width > 0) onChange((offset.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(onChange) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) onChange((change.position.x / size.width).coerceIn(0f, 1f))
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val h = barHeight.toPx()
            val top = (size.height - h) / 2f
            val radius = CornerRadius(h / 2f, h / 2f)
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, top),
                size = Size(size.width, h),
                cornerRadius = radius,
            )
            val fillW = size.width * clamped
            if (fillW > 0f) {
                if (fillBrush != null) {
                    drawRoundRect(brush = fillBrush, topLeft = Offset(0f, top), size = Size(fillW, h), cornerRadius = radius)
                } else if (useSpectrumFill) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(colors.spectrum, endX = size.width.coerceAtLeast(1f)),
                        topLeft = Offset(0f, top),
                        size = Size(fillW, h),
                        cornerRadius = radius,
                    )
                } else {
                    drawRoundRect(
                        color = fillColor ?: colors.volumeFilled,
                        topLeft = Offset(0f, top),
                        size = Size(fillW, h),
                        cornerRadius = radius,
                    )
                }
            }
        }
    }
}

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
