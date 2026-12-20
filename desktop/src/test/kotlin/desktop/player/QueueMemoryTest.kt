package desktop.player

import com.prism.music.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Mac port: the queue kept across quits. */
class QueueMemoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun song(id: String) = Song(id = id, title = "Song $id")

    @Test fun aSavedQueueComesBackAtItsSongAndPlace() {
        val m = QueueMemory(tmp.newFile("queue.json"))
        m.save(PlayerState(queue = listOf(song("a"), song("b"), song("c")), index = 1, positionMs = 42_000), 42_000)
        val back = m.read()!!
        assertEquals(listOf("a", "b", "c"), back.songs.map { it.id })
        assertEquals(1, back.index)
        assertEquals(42_000L, back.positionMs)
    }

    @Test fun anEmptyPlayerNeverReplacesTheSavedQueue() {
        val m = QueueMemory(tmp.newFile("queue.json"))
        m.save(PlayerState(queue = listOf(song("a")), index = 0, positionMs = 5_000), 5_000)
        m.save(PlayerState(), 0)
        assertEquals(listOf("a"), m.read()!!.songs.map { it.id })
    }

    @Test fun nothingSavedIsNothingToRestore() {
        assertNull(QueueMemory(tmp.root.resolve("none.json")).read())
    }
}
