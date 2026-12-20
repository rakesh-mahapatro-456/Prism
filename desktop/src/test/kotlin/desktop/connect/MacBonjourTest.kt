package desktop.connect

import org.junit.Assert.assertEquals
import org.junit.Test

/** Mac port: dns-sd's TXT lines, as it printed them for a real phone and Cast device. */
class MacBonjourTest {
    @Test fun readsAPhonesRecord() {
        assertEquals(
            mapOf("a" to "192.168.0.102", "v" to "2", "id" to "06e03636-989c-4d2a-9732-5aab6b894fa0"),
            MacBonjour.txt(" a=192.168.0.102 v=2 id=06e03636-989c-4d2a-9732-5aab6b894fa0"),
        )
    }

    @Test fun keepsSpacesAndBytesInsideValues() {
        assertEquals(mapOf("fn" to "Family room TV", "md" to "BRAVIA 4K"), MacBonjour.txt(" fn=Family\\ room\\ TV md=BRAVIA\\0324K"))
        assertEquals(mapOf("n" to "Rakesh’s"), MacBonjour.txt("n=Rakesh\\226\\128\\153s"))
    }
}
