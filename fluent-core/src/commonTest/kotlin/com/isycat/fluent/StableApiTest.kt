package com.isycat.fluent

import com.isycat.fluent.syntax.FluentParser
import com.isycat.fluent.syntax.Message
import com.isycat.fluent.syntax.Placeable
import com.isycat.fluent.syntax.SelectExpression
import com.isycat.fluent.syntax.VariableReference
import com.isycat.fluent.syntax.VariantKey
import com.isycat.fluent.syntax.variableNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * APIs that downstream build checks rely on (for example, a check that every translation uses only the variables
 * of the reference message, and that plural variants cover the locale's categories). Changing what these
 * assert is a breaking change.
 */
class StableApiTest {
    private val source = """
        greet = Hello, { ${'$'}name }!
        lives = { ${'$'}count ->
            [0] Game over, { ${'$'}player }
            [one] One life left
           *[other] { NUMBER(${'$'}count) } lives, { ${'$'}player }
        }
        menu = Menu
            .tooltip = Open the menu for { ${'$'}player }
        ref = { greet } and { -brand }
        -brand = Ditto { ${'$'}unused }
    """.trimIndent()

    @Test
    fun astExposesTheVariablesOfEachMessageAndVariant() {
        val resource = FluentParser.parseResource(source)
        val messages = resource.body.filterIsInstance<Message>().associateBy { it.id.name }

        assertEquals(setOf("name"), messages.getValue("greet").variableNames())
        assertEquals(listOf("count", "player"), messages.getValue("lives").variableNames().toList())
        assertEquals(setOf("player"), messages.getValue("menu").variableNames())
        // References are other entries: their variables are not this message's.
        assertEquals(emptySet(), messages.getValue("ref").variableNames())

        val select = assertIs<SelectExpression>(
            assertIs<Placeable>(messages.getValue("lives").value!!.elements.single()).expression,
        )
        assertEquals("count", assertIs<VariableReference>(select.selector).id.name)
        val byKey = select.variants.associate { v ->
            val key = when (val k = v.key) {
                is VariantKey.Name -> k.identifier.name
                is VariantKey.Number -> k.literal.value
            }
            key to v.value.variableNames()
        }
        assertEquals(mapOf("0" to setOf("player"), "one" to emptySet(), "other" to setOf("count", "player")), byKey)
        assertEquals(listOf(false, false, true), select.variants.map { it.default })
        assertEquals(setOf("player"), messages.getValue("menu").attribute("tooltip")!!.value.variableNames())
    }

    private fun cardinal(locale: String, n: Long) = PluralRules.forLocale(locale).select(PluralOperands().setInteger(n))

    @Test
    fun cldrPluralsIncludeFewAndMany() {
        assertEquals(PluralCategory.ONE, cardinal("ru", 21))
        assertEquals(PluralCategory.FEW, cardinal("ru", 3))
        assertEquals(PluralCategory.MANY, cardinal("ru", 5))
        assertEquals(PluralCategory.FEW, cardinal("pl", 22))
        assertEquals(PluralCategory.MANY, cardinal("pl", 12))
        assertEquals(PluralCategory.ZERO, cardinal("ar", 0))
        assertEquals(PluralCategory.TWO, cardinal("ar", 2))
        assertEquals(PluralCategory.FEW, cardinal("ar", 3))
        assertEquals(PluralCategory.MANY, cardinal("ar", 11))
        assertEquals(PluralCategory.OTHER, cardinal("ar", 100))
        assertEquals(PluralCategory.TWO, cardinal("cy", 2))
        assertEquals(PluralCategory.MANY, cardinal("cy", 6))
        assertEquals(PluralCategory.OTHER, cardinal("ja", 1))
        assertEquals(
            PluralCategory.FEW,
            PluralRules.forLocale("en", PluralType.ORDINAL).select(PluralOperands().setInteger(23)),
        )
        // Selection in a bundle uses the same rules.
        val b = FluentBundle("ru", useIsolating = false)
        assertEquals(
            emptyList(),
            b.addResource("n = { ${'$'}n ->\n  [one] one\n  [few] few\n  [many] many\n *[other] other\n}"),
        )
        assertEquals(listOf("one", "few", "many", "other"), listOf(1, 3, 5).map { b.format("n", FluentArgs.of("n" to it)) } +
            b.format("n", FluentArgs.of("n" to 1.5)))
    }

    @Test
    fun isolationIsPerBundle() {
        val ltr = FluentBundle("en", useIsolating = false).also { it.addResource(source) }
        val rtl = FluentBundle("ar", useIsolating = true).also { it.addResource(source) }
        val args = FluentArgs.of("name" to "Ada")
        assertEquals("Hello, Ada!", ltr.format("greet", args))
        assertEquals("Hello, ⁨Ada⁩!", rtl.format("greet", args))
        assertEquals(false, ltr.useIsolating)
        assertEquals(true, rtl.useIsolating)
        val live = FluentLocalization(listOf("ar"), { listOf(source) }, useIsolating = false)
        assertEquals("Hello, Ada!", live.message("greet").format(args))
    }
}
