package example

import com.isycat.fluent.compose.LocalizedState
import example.l10n.GameStrings
import example.l10n.GameStringsEn

/** The game's current language. Composables read `CurrentStrings.value.lives(n)` and redraw on a switch. */
object CurrentStrings : LocalizedState<GameStrings>(GameStringsEn()) {
    /** Switches to [locale] when it ships, else keeps the current language. Returns whether it switched. */
    fun switchTo(locale: String): Boolean {
        value = GameStrings.forLocale(locale) ?: return false
        return true
    }
}
