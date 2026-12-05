package com.jemcik.jemrec.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeContentTestRule

/**
 * The activity made again - the phone turned, or the process ended in the
 * background - in the order Android takes it: what the screen's
 * rememberSaveables hold is saved with the old screen still drawn, the
 * change comes while nothing is drawn, and the screen is drawn again from
 * what was saved.
 *
 * Compose's own StateRestorationTester saves inside runOnIdle, so a change
 * made before it is drawn first, and the screen of before is never what is
 * saved: a field gone from the turned layout had left the composition and
 * taken its value with it. The test of 1.14's C-M1 - a saveable search field
 * bringing back the words of before the turn - passed with the bug in (review
 * round 2, C L1; ui-test-junit4 1.12.0, StateRestorationTester). The restored
 * registry is Compose's own, which carries a value nothing took back into the
 * next save (runtime-saveable 1.12.0, SaveableStateRegistryImpl.performSave),
 * as an activity's does.
 */
class Recreation(private val compose: ComposeContentTestRule) {
    private var drawn by mutableStateOf(true)
    private var current: SaveableStateRegistry? = null

    /** What the screen saves to: the registry of the time. One object
     *  throughout, so the screen is drawn again at the same place and its
     *  rememberSaveables find their keys - a key() around it would change
     *  them all. */
    private val registry = object : SaveableStateRegistry {
        private val now get() = checkNotNull(current)
        override fun canBeSaved(value: Any) = now.canBeSaved(value)
        override fun consumeRestored(key: String) = now.consumeRestored(key)
        override fun registerProvider(key: String, valueProvider: () -> Any?) = now.registerProvider(key, valueProvider)
        override fun performSave() = now.performSave()
    }

    fun setContent(content: @Composable () -> Unit) {
        compose.setContent {
            val activity = requireNotNull(LocalSaveableStateRegistry.current) { "no registry to save to" }
            if (current == null) current = SaveableStateRegistry(emptyMap()) { activity.canBeSaved(it) }
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                if (drawn) content()
            }
        }
    }

    /** Saved as drawn now, [change] made while nothing is drawn, and drawn
     *  again from the save. */
    fun recreate(change: () -> Unit) {
        lateinit var saved: Map<String, List<Any?>>
        compose.runOnIdle {
            saved = registry.performSave()
            drawn = false
            change()
        }
        compose.runOnIdle {
            val before = checkNotNull(current)
            current = SaveableStateRegistry(saved) { before.canBeSaved(it) }
            drawn = true
        }
        compose.waitForIdle()
    }
}
