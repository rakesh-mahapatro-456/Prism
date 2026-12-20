package desktop.ui.about

/**
 * What the packaged desktop app ships, for the About page. [modules] are the rules that tie the runtime classpath's
 * jars to a row: "group:name" (one module), "group" (every module in that group) or "group.*" (that group and the
 * groups under it). A row with no rules is something bundled another way (inside another jar, a resource, the Java
 * runtime). LicensesTest fails, naming the module, when a shipped jar matches no rule.
 *
 * [texts] name files under resources `licenses/` (shown one after the other): the phone's own texts are copied there
 * from app/src/main/assets/licenses at build time, the desktop-only ones live in desktop/src/main/resources/licenses.
 */
class Library(
    val name: String,
    val by: String,
    val license: String,
    val texts: List<String>,
    val url: String,
    val modules: List<String> = emptyList(),
)

object Licenses {
    const val SOURCE_URL = "https://github.com/Yigder/Prism"
    const val PRISM_TEXT = "gpl-3.0"

    val libraries: List<Library> = listOf(
        Library("NewPipe Extractor", "Team NewPipe", "GPL-3.0-or-later", listOf("gpl-3.0"),
            "https://github.com/TeamNewPipe/NewPipeExtractor", listOf("com.github.TeamNewPipe:NewPipeExtractor")),
        Library("nanojson", "Matt Mastracci, Team NewPipe", "MIT or Apache-2.0", listOf("apache-2.0"),
            "https://github.com/TeamNewPipe/nanojson", listOf("com.github.TeamNewPipe:nanojson")),
        Library("Protocol Buffers (lite)", "Google", "BSD-3-Clause", listOf("protobuf"),
            "https://github.com/protocolbuffers/protobuf", listOf("com.google.protobuf")),
        Library("jsoup", "Jonathan Hedley", "MIT", listOf("jsoup"), "https://jsoup.org", listOf("org.jsoup")),
        Library("Rhino", "Mozilla", "MPL-2.0", listOf("mpl-2.0"), "https://github.com/mozilla/rhino", listOf("org.mozilla")),
        Library("EJS", "yt-dlp", "Unlicense", listOf("ejs"), "https://github.com/yt-dlp/ejs"),
        Library("meriyah (inside EJS)", "KFlash and others", "ISC", listOf("meriyah"), "https://github.com/meriyah/meriyah"),
        Library("astring (inside EJS)", "David Bonnet", "MIT", listOf("astring"), "https://github.com/davidbonnet/astring"),
        Library("Javet", "Sam Cao", "Apache-2.0", listOf("apache-2.0"), "https://github.com/caoccao/Javet",
            listOf("com.caoccao.javet:javet")),
        Library("V8 (inside Javet)", "The V8 project authors", "BSD-3-Clause", listOf("v8"), "https://v8.dev",
            listOf("com.caoccao.javet:javet-v8-windows-x86_64", "com.caoccao.javet:javet-v8-macos-arm64")),
        Library("Concentus (Opus decoder)", "Logan Stromberg, the Opus authors", "BSD-3-Clause", listOf("concentus"),
            "https://github.com/lostromb/concentus", listOf("io.github.jaredmdobson:concentus")),
        // The POM says Apache-2.0; the decoder it was forked from (JAAD by in-somnia) was given to the public domain.
        Library("JAAD (AAC decoder)", "in-somnia, Karstian Lee", "Apache-2.0", listOf("apache-2.0", "jaad-public-domain"),
            "https://github.com/DV8FromTheWorld/JAADec", listOf("com.tianscar.javasound:jaad")),
        Library("JLayer (MP3 decoder)", "JavaZoom", "LGPL-2.1", listOf("lgpl-2.1"),
            "http://www.javazoom.net/javalayer/javalayer.html", listOf("javazoom:jlayer")),
        // desktop/picture (F2): music videos, Canvas and live stations. FFmpeg's LGPL build (--enable-version3, no
        // --enable-gpl, no --enable-nonfree), Windows x64 only; the presets' Java side is Apache-2.0.
        Library("FFmpeg (video, Canvas, live stations)", "The FFmpeg developers", "LGPL-3.0-or-later",
            listOf("lgpl-3.0", "gpl-3.0", "apache-2.0"), "https://ffmpeg.org", listOf("org.bytedeco:ffmpeg")),
        Library(
            "Inside FFmpeg: OpenSSL, LAME, OpenH264, libvpx, libaom, SVT-AV1, Opus, Speex, opencore-amr, VisualOn AMR-WB, " +
                "FreeType, HarfBuzz, libxml2, SRT, libwebp, zimg, zlib, oneVPL",
            "Their authors", "Apache-2.0, LGPL-2.1, BSD, MIT, MPL-2.0, FTL, zlib", listOf("apache-2.0", "lgpl-2.1", "mpl-2.0"),
            "https://github.com/bytedeco/javacpp-presets/tree/master/ffmpeg",
        ),
        Library("JavaCPP", "Samuel Audet", "Apache-2.0", listOf("apache-2.0"), "https://github.com/bytedeco/javacpp",
            listOf("org.bytedeco:javacpp")),
        // desktop/offline: lossless and Ogg files, and your own files' tags.
        Library("JOrbis (Ogg Vorbis decoder)", "ymnk, JCraft", "LGPL-2.0-or-later (used under LGPL-2.1)", listOf("lgpl-2.1"),
            "http://www.jcraft.com/jorbis/", listOf("org.jcraft:jorbis")),
        Library("Jaudiotagger (song file tags)", "Paul Taylor and others", "LGPL-2.1", listOf("lgpl-2.1"),
            "https://bitbucket.org/ijabz/jaudiotagger", listOf("net.jthink:jaudiotagger")),
        Library("Java Apple Lossless decoder (ALAC)", "Peter McQuillan, David Hammerton", "BSD", listOf("alac-java"),
            "https://github.com/soiaf/Java-Apple-Lossless-decoder"),
        Library("kXML 2 (XML pull parser)", "Stefan Haustein", "MIT", listOf("kxml2"),
            "http://kxml.sourceforge.net", listOf("net.sf.kxml:kxml2")),
        // Dual licensed; Prism uses it under Apache-2.0.
        Library("Java Native Access (JNA)", "Timothy Wall, Matthias Bläsing and others", "Apache-2.0 (or LGPL-2.1)",
            listOf("jna", "apache-2.0"), "https://github.com/java-native-access/jna", listOf("net.java.dev.jna")),
        // The sign-in page's pairing QR code; the same library and version as on the phone.
        Library("ZXing (QR codes)", "The ZXing authors", "Apache-2.0", listOf("apache-2.0"), "https://github.com/zxing/zxing",
            listOf("com.google.zxing")),
        Library("OkHttp, Okio", "Square", "Apache-2.0", listOf("apache-2.0"), "https://square.github.io/okhttp",
            listOf("com.squareup.okhttp3", "com.squareup.okio")),
        // desktop/sing (B44): Sing's engine (only its Windows x64 library, carried in the app) and its downloaded model.
        Library("ONNX Runtime (Sing's engine)", "Microsoft", "MIT", listOf("onnxruntime-windows"), "https://github.com/microsoft/onnxruntime"),
        Library("Spleeter, 2-stem model (Sing; downloaded on first use)", "Deezer; ONNX conversion by sherpa-onnx", "MIT", listOf("spleeter"),
            "https://github.com/deezer/spleeter"),
        // Mac port: Japanese lyrics' kanji readings (Kuromoji's code ships; IPADIC is downloaded on first use).
        Library("Kuromoji (Japanese readings for romanized lyrics)", "Atilika", "Apache-2.0", listOf("apache-2.0"),
            "https://github.com/atilika/kuromoji", listOf("com.atilika.kuromoji")),
        Library("IPADIC (downloaded with the Japanese reading data)", "Nara Institute of Science and Technology", "IPADIC licence", listOf("ipadic"),
            "https://github.com/atilika/kuromoji"),
        Library("Kotlin, kotlinx coroutines, serialization, datetime, atomicfu", "JetBrains", "Apache-2.0",
            listOf("apache-2.0"), "https://kotlinlang.org", listOf("org.jetbrains.kotlin", "org.jetbrains.kotlinx")),
        Library("Compose Multiplatform", "JetBrains, the Android Open Source Project", "Apache-2.0", listOf("apache-2.0"),
            "https://github.com/JetBrains/compose-multiplatform",
            listOf("org.jetbrains.compose.*", "org.jetbrains.androidx.*")),
        Library("Material 3 for Compose", "JetBrains, the Android Open Source Project", "Apache-2.0", listOf("apache-2.0"),
            "https://github.com/JetBrains/compose-multiplatform", listOf("org.jetbrains.compose.material3")),
        Library("AndroidX (Compose runtime, lifecycle, collection)", "The Android Open Source Project", "Apache-2.0",
            listOf("apache-2.0"), "https://developer.android.com/jetpack/androidx", listOf("androidx.*")),
        Library("Room", "The Android Open Source Project", "Apache-2.0", listOf("apache-2.0"),
            "https://developer.android.com/jetpack/androidx/releases/room", listOf("androidx.room")),
        Library("AndroidX SQLite (with SQLite built in)", "The Android Open Source Project", "Apache-2.0", listOf("apache-2.0"),
            "https://developer.android.com/jetpack/androidx/releases/sqlite", listOf("androidx.sqlite")),
        // The settings' store, the phone's version (Preferences DataStore on the JVM, its protobuf inside).
        Library("DataStore", "The Android Open Source Project", "Apache-2.0", listOf("apache-2.0"),
            "https://developer.android.com/jetpack/androidx/releases/datastore", listOf("androidx.datastore")),
        Library("SQLite (inside AndroidX SQLite)", "D. Richard Hipp and the SQLite developers", "Public domain", listOf("sqlite"),
            "https://sqlite.org"),
        Library("Skiko", "JetBrains", "Apache-2.0", listOf("apache-2.0", "skiko-notice"), "https://github.com/JetBrains/skiko",
            listOf("org.jetbrains.skiko")),
        Library("Skia (inside Skiko)", "Google", "BSD-3-Clause", listOf("skia"), "https://skia.org"),
        Library("JetBrains annotations, JBR API", "JetBrains", "Apache-2.0", listOf("apache-2.0"),
            "https://github.com/JetBrains/java-annotations", listOf("org.jetbrains:annotations", "org.jetbrains.runtime")),
        // desktop/devices (F3): finding Prisms and Google Cast devices on the home network (mDNS), and its logging facade.
        Library("JmDNS", "Arthur van Hoff, Rick Blair, Jeff Sonstein, Werner Randelshofer, Pierre Frisch, Scott Lewis and others",
            "Apache-2.0", listOf("apache-2.0"), "https://github.com/jmdns/jmdns", listOf("org.jmdns")),
        Library("SLF4J API", "QOS.ch", "MIT", listOf("slf4j"), "https://www.slf4j.org", listOf("org.slf4j")),
        Library("Haze", "Chris Banes", "Apache-2.0", listOf("apache-2.0"), "https://github.com/chrisbanes/haze",
            listOf("dev.chrisbanes.haze")),
        Library("JSR 305 and JSpecify annotations", "FindBugs, the JSpecify authors", "Apache-2.0", listOf("apache-2.0"),
            "https://jspecify.dev", listOf("com.google.code.findbugs:jsr305", "org.jspecify")),
        Library("Outfit (Prism's typeface)", "The Outfit Project Authors", "SIL Open Font License 1.1", listOf("outfit"),
            "https://github.com/Outfitio/Outfit-Fonts"),
        // The phone's other typefaces (Text → Font), the same files (app/src/main/res/font).
        Library("Manrope (the clean font)", "The Manrope Project Authors", "SIL Open Font License 1.1", listOf("manrope"),
            "https://github.com/googlefonts/manrope"),
        Library("Plus Jakarta Sans (the geometric font)", "The Plus Jakarta Sans Project Authors", "SIL Open Font License 1.1",
            listOf("plus_jakarta_sans"), "https://github.com/tokotype/PlusJakartaSans"),
        Library("Urbanist (the airy font)", "The Urbanist Project Authors", "SIL Open Font License 1.1", listOf("urbanist"),
            "https://github.com/coreyhu/Urbanist"),
        Library("Nunito (the rounded font)", "The Nunito Project Authors", "SIL Open Font License 1.1", listOf("nunito"),
            "https://github.com/googlefonts/nunito"),
        Library("Fraunces (the editorial font)", "The Fraunces Project Authors", "SIL Open Font License 1.1", listOf("fraunces"),
            "https://github.com/undercasetype/Fraunces"),
        Library("Geist Mono (the mono font)", "The Geist Project Authors", "SIL Open Font License 1.1", listOf("geist_mono"),
            "https://github.com/vercel/geist-font"),
        Library("Atkinson Hyperlegible Next (the legible font)", "The Atkinson Hyperlegible Next Project Authors",
            "SIL Open Font License 1.1", listOf("atkinson_hyperlegible_next"), "https://github.com/googlefonts/atkinson-hyperlegible-next"),
        Library("OpenDyslexic (the dyslexia-friendly font)", "Abbie Gonzalez", "SIL Open Font License 1.1", listOf("opendyslexic"),
            "https://github.com/antijingoist/opendyslexic"),
        // jpackage bundles a trimmed copy of the JDK the build runs on (Eclipse Temurin 17); its third-party notices
        // stay in the installed app's runtime/legal folder.
        Library("Java runtime (OpenJDK)", "Oracle and others, built by Eclipse Adoptium", "GPL-2.0 with the Classpath Exception",
            listOf("openjdk", "openjdk-classpath-exception", "openjdk-additional-info"), "https://adoptium.net"),
    )

    /** The row a module (group:name) belongs to: an exact group:name rule wins over a group rule, which wins over group.*. */
    fun libraryFor(module: String): Library? {
        val group = module.substringBefore(':')
        fun score(rule: String): Int = when {
            rule.contains(':') -> if (rule == module) 3 else 0
            rule.endsWith(".*") -> rule.removeSuffix(".*").let { if (group == it || group.startsWith("$it.")) 1 else 0 }
            else -> if (rule == group) 2 else 0
        }
        return libraries
            .map { lib -> lib to (lib.modules.maxOfOrNull(::score) ?: 0) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
    }

    /** A license file's text from resources `licenses/<name>.txt`, or null when it is missing. */
    fun readText(name: String): String? =
        Licenses::class.java.classLoader.getResourceAsStream("licenses/$name.txt")?.use { it.readBytes().decodeToString() }

    /** License files are wrapped at ~80 columns; join each paragraph's lines so they wrap to the window instead. */
    fun reflow(text: String): String =
        text.replace("\r\n", "\n").split(Regex("\\n\\s*\\n"))
            .joinToString("\n\n") { para -> para.lines().joinToString(" ") { it.trim() }.trim() }
            .trim()
}
