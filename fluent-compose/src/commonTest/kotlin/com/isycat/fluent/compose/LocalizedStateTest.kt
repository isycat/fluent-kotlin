package com.isycat.fluent.compose

import androidx.compose.runtime.snapshots.Snapshot
import com.isycat.fluent.FluentLocalization
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Drives snapshot state the way the Compose recomposer does: records which state objects a read touches, then
 * checks that a change to the language reports one of those objects as changed.
 */
class LocalizedStateTest {
    private interface Words {
        fun hello(): String
    }

    private class English : Words {
        override fun hello() = "Hello"
    }

    private class German : Words {
        override fun hello() = "Hallo"
    }

    private object CurrentWords : LocalizedState<Words>(English())

    /** Runs [read] as a composable would and returns the state objects it read. */
    private fun reads(read: () -> Unit): Set<Any> {
        val seen = HashSet<Any>()
        val snapshot = Snapshot.takeSnapshot(readObserver = { seen.add(it) })
        try {
            snapshot.enter(read)
        } finally {
            snapshot.dispose()
        }
        return seen
    }

    /** Runs [change] and returns the state objects reported as changed, as the recomposer sees them. */
    private fun changes(change: () -> Unit): Set<Any> {
        val changed = HashSet<Any>()
        val handle = Snapshot.registerApplyObserver { objects, _ -> changed.addAll(objects) }
        try {
            Snapshot.withMutableSnapshot(change)
            Snapshot.sendApplyNotifications()
        } finally {
            handle.dispose()
        }
        return changed
    }

    @Test
    fun readersAreInvalidatedWhenTheLanguageChanges() {
        CurrentWords.value = English()
        var text = ""
        val read = reads { text = CurrentWords.value.hello() }
        assertEquals("Hello", text)
        assertTrue(read.isNotEmpty(), "reading the strings must be tracked")

        val changed = changes { CurrentWords.value = German() }
        assertTrue(changed.any { it in read }, "swapping the language must invalidate readers")
        assertEquals("Hallo", CurrentWords.value.hello())
    }

    @Test
    fun followsALiveLocalization() {
        val state = LocalizedState("strings")
        val localization = FluentLocalization(listOf("en"), { listOf("hello = Hello") })
        val stop = state.follow(localization)
        val read = reads { state.value }

        val changed = HashSet<Any>()
        val handle = Snapshot.registerApplyObserver { objects, _ -> changed.addAll(objects) }
        localization.setLocales("de", "en") // outside any snapshot, as a settings screen would
        Snapshot.sendApplyNotifications()
        handle.dispose()
        assertTrue(changed.any { it in read }, "a locale switch must invalidate readers")

        stop()
        changed.clear()
        val handle2 = Snapshot.registerApplyObserver { objects, _ -> changed.addAll(objects) }
        localization.setLocales("en")
        Snapshot.sendApplyNotifications()
        handle2.dispose()
        assertTrue(changed.none { it in read }, "after stopping, switches are no longer followed")
    }
}
