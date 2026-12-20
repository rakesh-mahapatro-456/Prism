package desktop.lyrics

import com.prism.music.data.lyrics.roman.Japanese
import desktop.sing.SingModel
import okhttp3.OkHttpClient
import java.io.File

/**
 * Mac port: Japanese lyrics' kanji in Latin letters, as on the phone. Kuromoji's IPADIC dictionary is the phone's own
 * download (ModelStore.Model.JAPANESE: the same file and checksum from Prism's `models-v1` release), unpacked into
 * `<data>/models/ja-ipadic` the first time the listener asks for it (Settings → Lyrics & Sing, or under the lyrics).
 * Without it, kana are still spelled out and kanji stay as written. The reader takes a second or two to load and is
 * kept while Prism runs.
 */
object JapaneseReadings {
    /** The phone's ModelStore.Model.JAPANESE: the same file, checksum and sizes. */
    val IPADIC = SingModel.Spec(
        "ja-ipadic", "ja-ipadic-0.9.0.zip",
        "286c372433219548c20fed47f813a84b334a68a7eb694787369789d8008f0b2a", 13_331_021, 33_443_143,
    )

    /** The download, set by the app (desktop.app's Main); null in tests and previews. */
    @Volatile var model: SingModel? = null
        private set

    /** A reader to use without the download (tests read from Kuromoji's own jar). */
    @Volatile var forTests: Japanese? = null

    @Volatile private var reader: Japanese? = null
    private val lock = Any()

    /** Sets up the download in [dataDir]'s `models` folder. */
    fun install(dataDir: File, http: OkHttpClient): SingModel = SingModel(dataDir, http, IPADIC).also { model = it }

    /** Whether kanji can be read here (the dictionary is on this computer). */
    val ready: Boolean get() = forTests != null || model?.ready() == true

    /** The reader, loading it the first time (blocking: call it off the main thread); null without the dictionary. */
    fun reader(): Japanese? {
        forTests?.let { return it }
        val m = model?.takeIf { it.ready() } ?: return null
        reader?.let { return it }
        return synchronized(lock) {
            reader ?: runCatching { Japanese.load(m.dir) }
                .onFailure { System.err.println("Prism: couldn't load the Japanese dictionary: $it") }
                .getOrNull()?.also { reader = it }
        }
    }

    /** Removes the dictionary (to free the space) and lets go of the reader. */
    fun delete() {
        synchronized(lock) { reader = null }
        model?.delete()
    }
}
