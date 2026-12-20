package desktop.os

import java.awt.Window
import javax.swing.RootPaneContainer

/**
 * Mac port: the Mac look for Prism's windows. The window keeps macOS's own frame, made see-through, so Apple's red,
 * yellow and green buttons sit over Prism's title bar with their own behaviour (green: full screen), and the content
 * fills the whole window. On Windows Prism draws its own caption buttons instead.
 */
object MacWindow {
    val isMac: Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac")

    /** Room on the left of Prism's title bar for the three buttons. */
    const val TRAFFIC_LIGHTS_WIDTH_DP = 76

    /** Before any window: the app's name in the menu bar and the Dock (else the main class, "MainKt"). */
    fun nameTheApp() {
        if (!isMac) return
        System.setProperty("apple.awt.application.name", "Prism")
        System.setProperty("apple.awt.application.appearance", "system")
    }

    /** Makes [window]'s frame see-through, its title hidden, its content under the title bar. */
    fun useNativeFrame(window: Window) {
        if (!isMac) return
        val root = (window as? RootPaneContainer)?.rootPane ?: return
        root.putClientProperty("apple.awt.fullWindowContent", true)
        root.putClientProperty("apple.awt.transparentTitleBar", true)
        root.putClientProperty("apple.awt.windowTitleVisible", false)
    }

    /**
     * ⌘Q, the Dock's Quit and the app menu's Quit: every window is hidden at once (Prism looks gone), then [quit] runs
     * Prism's own way out (the player stops, the history and the database close), which takes a second or two.
     * Without this, macOS's default quit calls System.exit with the window still up while the closing runs.
     */
    fun quitThrough(quit: () -> Unit) {
        if (!isMac) return
        runCatching {
            java.awt.Desktop.getDesktop().setQuitHandler { _, _ ->
                Window.getWindows().forEach { it.isVisible = false }
                quit()
            }
        }.onFailure { System.err.println("mac: couldn't take over Quit: $it") }
    }
}
