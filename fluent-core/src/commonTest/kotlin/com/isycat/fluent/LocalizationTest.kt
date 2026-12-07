package com.isycat.fluent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LocalizationTest {
    private val files = mapOf(
        "en" to listOf("hello = Hello\nbye = Bye\nitems = { \$n ->\n    [one] one item\n   *[other] { \$n } items\n}"),
        "de" to listOf("hello = Hallo\nitems = { \$n ->\n    [one] ein Ding\n   *[other] { \$n } Dinge\n}"),
    )

    @Test
    fun fallsBackPerMessageAndSwitches() {
        val loc = FluentLocalization(listOf("de", "en"), { files[it] }, useIsolating = false)
        assertEquals("Hallo", loc.format("hello"))
        assertEquals("Bye", loc.format("bye"))
        assertEquals("1.234 Dinge", loc.format("items", FluentArgs.of("n" to 1234)))
        val handle = loc.message("hello")
        assertEquals("Hallo", handle.format())
        var notified = 0
        loc.addListener { notified++ }
        loc.setLocales("en")
        assertEquals(1, notified)
        assertEquals("Hello", handle.format())
        assertEquals("1,234 items", loc.format("items", FluentArgs.of("n" to 1234)))
    }

    @Test
    fun missingMessagesShowTheirId() {
        val loc = FluentLocalization(listOf("fr", "en"), { files[it] })
        assertEquals(listOf("en"), loc.bundles.map { it.locale })
        val errors = ArrayList<FluentError>()
        assertEquals("nope", loc.format("nope", errors = errors))
        assertEquals(1, errors.size)
        assertFalse(loc.message("nope").exists)
    }
}
