package desktop.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DesktopPathsTest {
    @Test
    fun theDataFolderIsLocalAppDataPrism() {
        assertEquals(File("C:\\Users\\someone\\AppData\\Local", "Prism"),
            DesktopPaths.resolve(property = null, localAppData = "C:\\Users\\someone\\AppData\\Local", home = "C:\\Users\\someone", os = "Windows 11"))
    }

    @Test
    fun theSystemPropertyWins() {
        assertEquals(File("D:\\elsewhere"), DesktopPaths.resolve(property = "D:\\elsewhere", localAppData = "C:\\x", home = "C:\\y"))
    }

    @Test
    fun withoutLocalAppDataItStaysInTheHomeFolder() {
        assertEquals(File("/home/someone", ".prism"), DesktopPaths.resolve(property = null, localAppData = null, home = "/home/someone", os = "Linux"))
    }

    /** The test task points prism.data into the build folder: no test writes to the real one. */
    @Test
    fun testsNeverUseTheRealFolder() {
        val real = System.getenv("LOCALAPPDATA")?.let { File(it, "Prism").canonicalPath }
        val now = DesktopPaths.dataDir.canonicalPath
        assertTrue(now, now.replace('\\', '/').contains("/build/test-data"))
        if (real != null) assertFalse(now.startsWith(real))
        assertEquals(File(DesktopPaths.dataDir, "prism.db"), DesktopPaths.databaseFile)
    }

    /**
     * Uninstalling (and so every update) deletes the whole install folder, so it can't be the data folder or hold it:
     * the installer's default for this app, `%LOCALAPPDATA%\Prism`, is where the library and the sign-in are.
     */
    @Test
    fun theInstallerNeverPutsPrismInItsDataFolder() {
        val build = File("build.gradle.kts").readText()
        val local = File("C:/Users/someone/AppData/Local")
        val named = Regex("""installationPath = "([^"]+)"""").find(build)?.groupValues?.get(1)
        val install = File(local, named ?: Regex("""packageName = "([^"]+)"""").find(build)!!.groupValues[1])
        val data = DesktopPaths.resolve(property = null, localAppData = local.path, home = "C:/Users/someone", os = "Windows 11")
        assertFalse("$install is removed on uninstall and holds $data", data.startsWith(install))
        assertFalse("$data holds the program in $install", install.startsWith(data))
    }

    @Test
    fun aMacKeepsItsDataInApplicationSupport() {
        assertEquals(
            File("/Users/someone", "Library/Application Support/Prism"),
            DesktopPaths.resolve(property = null, localAppData = null, home = "/Users/someone", os = "Mac OS X"),
        )
    }
}
