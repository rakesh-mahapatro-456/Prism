package desktop.ui.components

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

/** The image loader reads at most 5 MB (gzip undone) and follows a redirect only to https on the same host. 127.0.0.1 only. */
class DesktopImageLoaderTest {
    private lateinit var server: HttpServer
    private lateinit var base: String
    private val hits = AtomicInteger()
    private val maxResAsked = AtomicInteger()
    private val big = 6 * 1024 * 1024

    private val png: ByteArray = ByteArrayOutputStream().also {
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", it)
    }.toByteArray()

    @Before fun setUp() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        fun route(path: String, handle: (com.sun.net.httpserver.HttpExchange) -> Unit) = server.createContext(path) { ex ->
            try { handle(ex) } finally { ex.close() }
        }
        route("/ok.png") { ex -> hits.incrementAndGet(); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.write(png) }
        route("/big") { ex -> ex.sendResponseHeaders(200, big.toLong()); ex.responseBody.write(ByteArray(big)) }
        route("/big-chunked") { ex -> ex.sendResponseHeaders(200, 0); repeat(big / 65536) { ex.responseBody.write(ByteArray(65536)) } }
        route("/gzip-bomb") { ex ->
            val packed = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(ByteArray(big)) } }.toByteArray()
            ex.responseHeaders.add("Content-Encoding", "gzip")
            ex.sendResponseHeaders(200, packed.size.toLong()); ex.responseBody.write(packed)
        }
        // Fork fix: a video with a maxres frame (has) and one without (none): YouTube's paths, under this server.
        route("/i.ytimg.com/vi/has/") { ex -> hits.incrementAndGet(); ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.write(png) }
        route("/i.ytimg.com/vi/none/maxresdefault.jpg") { ex -> maxResAsked.incrementAndGet(); ex.sendResponseHeaders(404, -1) }
        route("/i.ytimg.com/vi/none/hqdefault.jpg") { ex -> ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.write(png) }
        route("/to-http") { ex -> ex.responseHeaders.add("Location", "$base/ok.png"); ex.sendResponseHeaders(302, -1) }
        route("/to-other-host") { ex -> ex.responseHeaders.add("Location", "https://example.invalid/ok.png"); ex.sendResponseHeaders(302, -1) }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After fun tearDown() { server.stop(0) }

    private val loader = DesktopImageLoader(OkHttpClient())

    @Test fun readsAPictureOfANormalSize() {
        assertArrayEquals(png, loader.fetch("$base/ok.png"))
        assertNotNull(runBlocking { loader.load("$base/ok.png") })
    }

    @Test fun aPictureOverTheCapIsNotRead() {
        assertNull(loader.fetch("$base/big"))
        assertNull("without a length", loader.fetch("$base/big-chunked"))
        assertNull("small on the wire, huge unpacked", loader.fetch("$base/gzip-bomb"))
        assertNull(runBlocking { loader.load("$base/big") })
    }

    @Test fun aRedirectElsewhereIsNotFollowed() {
        assertNull("to plain http", loader.fetch("$base/to-http"))
        assertEquals(0, hits.get())
        assertNull("to another host", loader.fetch("$base/to-other-host"))
        assertNull(runBlocking { loader.load("$base/to-http") })
        assertEquals(0, hits.get())

        assertTrue(DesktopImageLoader.redirectAllowed("https://yt3.ggpht.com/a".toHttpUrl(), "https://yt3.ggpht.com/b".toHttpUrl()))
        assertTrue(DesktopImageLoader.redirectAllowed("http://yt3.ggpht.com/a".toHttpUrl(), "https://YT3.ggpht.com/b".toHttpUrl()))
        assertFalse(DesktopImageLoader.redirectAllowed("https://yt3.ggpht.com/a".toHttpUrl(), "http://yt3.ggpht.com/b".toHttpUrl()))
        assertFalse(DesktopImageLoader.redirectAllowed("https://yt3.ggpht.com/a".toHttpUrl(), "https://evil.example/b".toHttpUrl()))
    }

    // Fork fix: a big video cover asks for maxresdefault.jpg and falls back to hqdefault.jpg when it isn't there.
    @Test fun aMissingMaxResFrameFallsBackToHqDefault() {
        assertArrayEquals(png, loader.fetchSharp("$base/i.ytimg.com/vi/has/maxresdefault.jpg"))
        assertArrayEquals(png, loader.fetchSharp("$base/i.ytimg.com/vi/none/maxresdefault.jpg"))
        assertArrayEquals("known missing: straight to hq", png, loader.fetchSharp("$base/i.ytimg.com/vi/none/maxresdefault.jpg"))
        assertEquals(1, maxResAsked.get())
        assertNull("other pictures don't fall back", loader.fetchSharp("$base/big"))
    }

    @Test fun sharpCoversOnlyForBigVideoFrames() {
        val frame = "https://i.ytimg.com/vi/abc/hqdefault.jpg?sqp=x"
        assertEquals("https://i.ytimg.com/vi/abc/maxresdefault.jpg", com.prism.music.data.model.hiResSharp(frame, 1200))
        assertEquals("https://i.ytimg.com/vi/abc/hqdefault.jpg", com.prism.music.data.model.hiResSharp(frame, 160))
        assertEquals("https://i.ytimg.com/vi/abc/hqdefault.jpg", com.prism.music.data.model.videoFrameFallback("https://i.ytimg.com/vi/abc/maxresdefault.jpg"))
        assertNull(com.prism.music.data.model.videoFrameFallback(frame))
        assertEquals(com.prism.music.data.model.hiRes("https://lh3.googleusercontent.com/x=w60-h60", 1200),
            com.prism.music.data.model.hiResSharp("https://lh3.googleusercontent.com/x=w60-h60", 1200))
    }
}
