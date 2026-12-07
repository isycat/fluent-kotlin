package com.isycat.fluent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundleTest {
    private fun bundle(src: String, locale: String = "en-US", isolate: Boolean = false): FluentBundle =
        FluentBundle(locale, useIsolating = isolate).also { assertEquals(emptyList(), it.addResource(src)) }

    @Test
    fun plainAndVariables() {
        val b = bundle(
            """
            hello = Hello, world!
            greet = Hello, { ${'$'}name }!
            multi =
                First line
                second line
            """.trimIndent(),
        )
        assertEquals("Hello, world!", b.format("hello"))
        assertEquals("Hello, Ada!", b.format("greet", FluentArgs.of("name" to "Ada")))
        assertEquals("First line\nsecond line", b.format("multi"))
        assertNull(b.format("missing"))
    }

    @Test
    fun missingVariableFallsBack() {
        val b = bundle("greet = Hello, { ${'$'}name }!")
        val errors = ArrayList<FluentError>()
        assertEquals("Hello, {\$name}!", b.format("greet", null, errors))
        assertEquals(FluentError.Kind.REFERENCE, errors.single().kind)
    }

    @Test
    fun isolationMarks() {
        val b = bundle("greet = Hi { ${'$'}name }\nonly = { ${'$'}name }", isolate = true)
        assertEquals("Hi ⁨Ada⁩", b.format("greet", FluentArgs.of("name" to "Ada")))
        assertEquals("Ada", b.format("only", FluentArgs.of("name" to "Ada")))
    }

    @Test
    fun pluralsAndExactNumbers() {
        val b = bundle(
            """
            emails = { ${'$'}n ->
                [0] No emails
                [one] One email
               *[other] { ${'$'}n } emails
            }
            """.trimIndent(),
        )
        val args = FluentArgs()
        fun f(n: Any) = b.format("emails", args.clear().also { it["n"] = n })
        assertEquals("No emails", f(0))
        assertEquals("One email", f(1))
        assertEquals("2 emails", f(2))
        assertEquals("1,234 emails", f(1234))
        assertEquals("1.5 emails", f(1.5))
    }

    @Test
    fun pluralRulesOfOtherLanguages() {
        val src = """
            n = { ${'$'}n ->
                [one] one
                [few] few
                [many] many
               *[other] other
            }
        """.trimIndent()
        val ru = bundle(src, "ru")
        val args = FluentArgs()
        fun ru(n: Any) = ru.format("n", args.clear().also { it["n"] = n })
        assertEquals("one", ru(1))
        assertEquals("one", ru(21))
        assertEquals("few", ru(3))
        assertEquals("many", ru(5))
        assertEquals("many", ru(11))
        assertEquals("other", ru(1.5))
        val pl = bundle(src, "pl")
        assertEquals("few", pl.format("n", FluentArgs.of("n" to 22)))
        assertEquals("many", pl.format("n", FluentArgs.of("n" to 25)))
    }

    @Test
    fun numberFunctionOptionsAffectPlurals() {
        val b = bundle(
            """
            a = { NUMBER(${'$'}n, minimumFractionDigits: 1) ->
                [one] one
               *[other] other
            }
            b = { NUMBER(${'$'}n, minimumFractionDigits: 2) }
            ord = { NUMBER(${'$'}n, type: "ordinal") ->
                [one] {${'$'}n}st
                [two] {${'$'}n}nd
                [few] {${'$'}n}rd
               *[other] {${'$'}n}th
            }
            pct = { NUMBER(${'$'}n, style: "percent") }
            """.trimIndent(),
        )
        assertEquals("other", b.format("a", FluentArgs.of("n" to 1)))
        assertEquals("3.10", b.format("b", FluentArgs.of("n" to 3.1)))
        assertEquals("1,234.50", b.format("b", FluentArgs.of("n" to 1234.5)))
        assertEquals("21st", b.format("ord", FluentArgs.of("n" to 21)))
        assertEquals("22nd", b.format("ord", FluentArgs.of("n" to 22)))
        assertEquals("13th", b.format("ord", FluentArgs.of("n" to 13)))
        assertEquals("45%", b.format("pct", FluentArgs.of("n" to 0.45)))
    }

    @Test
    fun termsAndReferences() {
        val b = bundle(
            """
            -brand = { ${'$'}case ->
               *[nominative] Firefox
                [genitive] Firefoxu
            }
            -brand-attr = Aurora
                .gender = feminine
            about = About { -brand }
            update = Updates of { -brand(case: "genitive") }
            outer = { inner } and more
            inner = Inner { ${'$'}x }
            pick = { -brand-attr.gender ->
                [feminine] she
               *[other] it
            }
            title =
                .label = The label
            uses-attr = { title.label }!
            """.trimIndent(),
        )
        assertEquals("About Firefox", b.format("about"))
        assertEquals("Updates of Firefoxu", b.format("update", FluentArgs.of("case" to "nominative")))
        assertEquals("Inner 5 and more", b.format("outer", FluentArgs.of("x" to 5)))
        assertEquals("she", b.format("pick"))
        assertEquals("The label!", b.format("uses-attr"))
        assertNull(b.format("title"))
        assertEquals("The label", b.format(b.getMessage("title")!!.attribute("label")!!))
    }

    @Test
    fun missingReferencesAndCycles() {
        val b = bundle(
            """
            a = { b }
            b = { a }
            m = { nope } { -nope } { NOPE() }
            """.trimIndent(),
        )
        val errors = ArrayList<FluentError>()
        assertEquals("{???}", b.format("a", null, errors))
        assertTrue(errors.isNotEmpty())
        assertEquals("{nope} {-nope} {NOPE()}", b.format("m"))
    }

    @Test
    fun billionLaughsIsCapped() {
        val src = buildString {
            appendLine("lol0 = LOL")
            for (i in 1..10) {
                append("lol$i =")
                repeat(10) { append(" {lol${i - 1}}") }
                appendLine()
            }
        }
        val b = bundle(src)
        val errors = ArrayList<FluentError>()
        assertEquals("{???}", b.format("lol10", null, errors))
        assertEquals(FluentError.Kind.RANGE, errors.last().kind)
    }

    @Test
    fun customFunctionsAndValues() {
        val upper = FluentFunction { call ->
            val sb = StringBuilder()
            call.formatArgument(0, sb)
            call.returnString(sb.toString().uppercase())
        }
        val b = FluentBundle("en", useIsolating = false, functions = mapOf("UPPER" to upper))
        b.addResource(
            """
            shout = { UPPER(${'$'}w) }!
            nested = { UPPER(greeting) }
            greeting = hi { ${'$'}w }
            gender = { ${'$'}who ->
                [feminine] her
               *[other] their
            }
            """.trimIndent(),
        )
        assertEquals("HEY!", b.format("shout", FluentArgs.of("w" to "hey")))
        assertEquals("HI YOU", b.format("nested", FluentArgs.of("w" to "you")))
        val she = object : FluentValue {
            override fun format(out: StringBuilder, formatter: FluentFormatter) {
                out.append("Ada")
            }

            override fun matches(key: String) = key == "feminine"
        }
        assertEquals("her", b.format("gender", FluentArgs.of("who" to she)))
    }

    @Test
    fun stringSelectorsAndLiterals() {
        val b = bundle(
            """
            s = { ${'$'}k ->
                [a] A
               *[b] B
            }
            lit = { "x" } { 1.50 } { -3 } { "A\\" }
            """.trimIndent(),
        )
        assertEquals("A", b.format("s", FluentArgs.of("k" to "a")))
        assertEquals("B", b.format("s", FluentArgs.of("k" to "zzz")))
        assertEquals("B", b.format("s"))
        assertEquals("x 1.50 -3 A\\", b.format("lit"))
    }

    @Test
    fun overridesAndSyntaxErrors() {
        val b = FluentBundle("en")
        assertEquals(emptyList(), b.addResource("a = 1"))
        assertEquals(FluentError.Kind.OVERRIDE, b.addResource("a = 2").single().kind)
        assertEquals("1", b.format("a"))
        assertEquals(emptyList(), b.addResource("a = 2", allowOverrides = true))
        assertEquals("2", b.format("a"))
        assertEquals(FluentError.Kind.SYNTAX, b.addResource("b = {").single().kind)
    }

    @Test
    fun referencesSeeMessagesAddedLater() {
        val b = bundle("a = see { b }")
        assertEquals("see {b}", b.format("a"))
        b.addResource("b = bee")
        assertEquals("see bee", b.format("a"))
    }
}
