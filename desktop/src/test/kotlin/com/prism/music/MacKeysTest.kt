package com.prism.music

import org.junit.Assert.assertEquals
import org.junit.Test

/** Mac port: shortcut names read as a Mac writes them. */
class MacKeysTest {
    @Test fun ctrlBecomesCommand() {
        assertEquals("Space play/pause · ⌘→ next · ⌘L lyrics", Strings.macKeys("Space play/pause · Ctrl → next · Ctrl L lyrics"))
        assertEquals("⌘⇧A", Strings.macKeys("Ctrl+⇧A"))
    }

    @Test fun altBeforeAnArrowBecomesOption() {
        assertEquals("⌥← back", Strings.macKeys("Alt ← back"))
    }

    @Test fun wordsThatOnlyStartLikeTheKeysStay() {
        assertEquals("Alternative mixes", Strings.macKeys("Alternative mixes"))
        assertEquals("Alt rock", Strings.macKeys("Alt rock"))
    }
}
