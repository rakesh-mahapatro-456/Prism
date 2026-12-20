package desktop.data

import java.io.File

/**
 * Where Prism Desktop keeps its data: `%LOCALAPPDATA%\Prism` on Windows (not Roaming: a play history and caches don't
 * belong on a roaming profile). The system property `prism.data` overrides it, and the test task always sets it, so a
 * test never writes to the real folder.
 */
object DesktopPaths {
    const val DATA_PROPERTY = "prism.data"

    /** The data folder, made if missing. */
    val dataDir: File get() = resolve().apply { mkdirs() }

    /** The database, the phone's file name (`prism.db`), with its -wal and -shm beside it. */
    val databaseFile: File get() = File(dataDir, "prism.db")

    /** Copies kept before anything replaces the database (a phone library brought in). */
    val keptDir: File get() = File(dataDir, "kept").apply { mkdirs() }

    /** Scratch space (a backup being read), emptied by whoever made it. */
    val workDir: File get() = File(dataDir, "work").apply { mkdirs() }

    /**
     * The folder for [property] (`-Dprism.data`), else [localAppData] (`%LOCALAPPDATA%`), else a folder in [home] (a
     * system without it; the desktop is Windows-only for now).
     */
    internal fun resolve(
        property: String? = System.getProperty(DATA_PROPERTY),
        localAppData: String? = System.getenv("LOCALAPPDATA"),
        home: String = System.getProperty("user.home", "."),
        os: String = System.getProperty("os.name").orEmpty(),
    ): File = when {
        !property.isNullOrBlank() -> File(property)
        // Mac port: the Mac's place for an app's own data (kept by Time Machine, not shown in the home folder).
        os.startsWith("Mac") -> File(home, "Library/Application Support/Prism")
        !localAppData.isNullOrBlank() -> File(localAppData, "Prism")
        else -> File(home, ".prism")
    }
}
