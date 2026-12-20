package desktop.player

import com.prism.music.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Mac port: the queue kept across quits, as the phone keeps it (queue.json): the songs, the one playing and where in
 * it. Saved when the song changes, on pause, every [everyMs] while playing, and at exit; brought back paused at launch.
 */
class QueueMemory(private val file: File, private val everyMs: Long = 15_000) {
    @Serializable
    internal data class Saved(val songs: List<Song>, val index: Int, val positionMs: Long)

    private var lastKey: String? = null
    private var lastPlaying = false
    private var lastSavedAt = 0L

    /** The saved queue into [player] (paused); nothing when there's none or it can't be read. */
    fun restore(player: PlayerController) {
        val s = read() ?: return
        player.restoreQueue(s.songs, s.index, s.positionMs)
    }

    /** Saves as [player]'s state changes, until [scope] ends; and once more when the app exits. */
    fun follow(player: PlayerController, scope: CoroutineScope) {
        Runtime.getRuntime().addShutdownHook(Thread({ runCatching { val st = player.state.value; save(st, runCatching { player.positionNow() }.getOrDefault(0L).takeIf { it > 0 } ?: st.positionMs) } }, "prism-queue-save"))
        scope.launch {
            player.state.collect { st ->
                val key = st.current?.id + "|" + st.index + "|" + st.queue.size
                val now = System.currentTimeMillis()
                val due = key != lastKey || st.playing != lastPlaying || (st.playing && now - lastSavedAt >= everyMs)
                if (!due) return@collect
                lastKey = key; lastPlaying = st.playing; lastSavedAt = now
                runCatching { save(st, st.positionMs) }
            }
        }
    }

    @Synchronized internal fun save(st: PlayerState, positionMs: Long) {
        // Nothing playing at all (a fresh start before the restore lands) never replaces a saved queue.
        if (st.queue.isEmpty() || st.index !in st.queue.indices) return
        val text = json.encodeToString(Saved.serializer(), Saved(st.queue.take(MAX_SONGS), st.index.coerceAtMost(MAX_SONGS - 1), positionMs))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        runCatching { java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE) }
            .getOrElse { tmp.renameTo(file) }
    }

    internal fun read(): Saved? = runCatching { json.decodeFromString(Saved.serializer(), file.readText()) }.getOrNull()
        ?.takeIf { it.songs.isNotEmpty() && it.index in it.songs.indices }

    companion object {
        const val MAX_SONGS = 2_000
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
