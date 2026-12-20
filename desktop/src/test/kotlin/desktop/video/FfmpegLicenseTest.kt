package desktop.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The FFmpeg Prism ships is the LGPL build (GPL-3.0-compatible), never one with GPL-only or non-free parts (no x264,
 * x265, FDK-AAC), and only its Windows x64 natives are on the classpath.
 */
class FfmpegLicenseTest {
    @Test
    fun theLgplBuild() {
        assertEquals("LGPL version 3 or later", Ffmpeg.license())
        val conf = Ffmpeg.configuration()
        assertFalse(conf, conf.contains("--enable-gpl"))
        assertFalse(conf, conf.contains("--enable-nonfree"))
        for (gplOnly in listOf("libx264", "libx265", "libfdk", "libxvid", "librubberband", "frei0r")) assertFalse(gplOnly, conf.contains(gplOnly))
    }

    @Test
    fun onlyWindowsNatives() {
        val jars = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map { java.io.File(it).name }
        val natives = jars.filter { it.startsWith("ffmpeg-") || it.startsWith("javacpp-") }
        // Mac port: a Mac build carries the Apple-silicon natives only, a Windows build the Windows x64 ones.
        val mac = System.getProperty("os.name").orEmpty().startsWith("Mac")
        assertTrue(natives.toString(), natives.any { it.endsWith(if (mac) "-macosx-arm64.jar" else "-windows-x86_64.jar") })
        assertFalse("no GPL build: $natives", natives.any { it.contains("-gpl") })
        val others = if (mac) listOf("linux", "windows", "android", "ios", "macosx-x86_64") else listOf("linux", "macosx", "android", "ios", "windows-x86.jar")
        for (other in others) assertFalse("$other: $natives", natives.any { it.contains(other) })
    }

    @Test
    fun nativesUnpackIntoTheDataFolderNotTheHome() {
        Ffmpeg.require()
        val cache = System.getProperty("org.bytedeco.javacpp.cachedir")
        assertTrue(cache, cache.startsWith(System.getProperty("prism.data")))
    }
}
