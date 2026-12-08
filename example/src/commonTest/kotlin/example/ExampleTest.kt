package example

import example.l10n.BakedStrings
import example.l10n.Strings
import kotlin.test.Test
import kotlin.test.assertEquals

class ExampleTest {
    @Test
    fun liveAndBakedAgree() {
        Strings.localization.setLocales("en")
        assertEquals("Space Cats", Strings.title())
        assertEquals(BakedStrings.title(), Strings.title())
        for (n in listOf(0, 1, 3, 1200)) assertEquals(BakedStrings.lives(n), Strings.lives(n))
        assertEquals("Score: 12345", BakedStrings.score(12345))
        assertEquals("You finished 22nd", BakedStrings.rank(22))
        assertEquals(BakedStrings.menuStartTooltip(), Strings.menuStartTooltip())
        assertEquals("Welcome back, Ada!", Strings.welcome("Ada"))
    }

    @Test
    fun switchingLanguages() {
        Strings.localization.setLocales("de", "en")
        assertEquals("Weltraumkatzen", Strings.title())
        assertEquals("1.200 Leben übrig", Strings.lives(1200))
        // Missing in German: falls back to English.
        assertEquals("You finished 3rd", Strings.rank(3))
        Strings.localization.setLocales("en")
        assertEquals("3 lives left", Hud().livesLine(3, baked = false).toString())
        assertEquals("3 lives left", Hud().livesLine(3, baked = true).toString())
    }
}

class SwappableTest {
    @Test
    fun picksTheShippedLanguageAtRuntime() {
        assertEquals(listOf("en", "de"), example.l10n.GameStrings.locales)
        assertEquals(true, CurrentStrings.switchTo("de-AT"))
        assertEquals("1.200 Leben übrig", CurrentStrings.value.lives(1200))
        assertEquals(false, CurrentStrings.switchTo("ja"))
        assertEquals(false, CurrentStrings.switchTo("fr")) // has sources, but this build does not ship it
        assertEquals("de", CurrentStrings.value.locale)
        assertEquals(true, CurrentStrings.switchTo("en"))
        assertEquals("3 lives left", CurrentStrings.value.lives(3))
    }
}
