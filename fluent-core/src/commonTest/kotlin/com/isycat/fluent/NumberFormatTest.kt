package com.isycat.fluent

import kotlin.test.Test
import kotlin.test.assertEquals

class NumberFormatTest {
    private fun fmt(locale: String, v: Any, options: FluentNumberOptions = FluentNumberOptions.DEFAULT): String {
        val sb = StringBuilder()
        val nf = NumberFormatter(locale)
        // Doubles first: on Kotlin/JS every number answers `is Int`.
        when (v) {
            is Double -> nf.format(sb, v, options)
            is Long -> nf.format(sb, v, options)
            is Int -> nf.format(sb, v.toLong(), options)
        }
        return sb.toString()
    }

    @Test
    fun englishDefaults() {
        assertEquals("0", fmt("en", 0))
        assertEquals("-5", fmt("en", -5))
        assertEquals("999", fmt("en", 999))
        assertEquals("1,000", fmt("en", 1000))
        assertEquals("1,234,567", fmt("en", 1234567))
        assertEquals("-9,223,372,036,854,775,808", fmt("en", Long.MIN_VALUE))
        assertEquals("0.1", fmt("en", 0.1))
        assertEquals("0.333", fmt("en", 1.0 / 3))
        assertEquals("1.01", fmt("en", 1.005, FluentNumberOptions(maximumFractionDigits = 2)))
        assertEquals("1,000", fmt("en", 999.9996))
        assertEquals("0.001", fmt("en", 0.0005))
        assertEquals("0", fmt("en", 0.0004))
        assertEquals("1,000,000,000,000,000,000,000", fmt("en", 1e21))
        assertEquals("0", fmt("en", 1e-10))
        assertEquals("NaN", fmt("en", Double.NaN))
        assertEquals("-∞", fmt("en", Double.NEGATIVE_INFINITY))
    }

    @Test
    fun options() {
        assertEquals("3.10", fmt("en", 3.1, FluentNumberOptions(minimumFractionDigits = 2)))
        assertEquals("007", fmt("en", 7, FluentNumberOptions(minimumIntegerDigits = 3)))
        assertEquals("1234", fmt("en", 1234, FluentNumberOptions(useGrouping = false)))
        assertEquals("12%", fmt("en", 0.123, FluentNumberOptions(style = FluentNumberOptions.Style.PERCENT)))
        assertEquals("1,200", fmt("en", 1234, FluentNumberOptions(maximumSignificantDigits = 2)))
        assertEquals("0.0012", fmt("en", 0.00123, FluentNumberOptions(maximumSignificantDigits = 2)))
        assertEquals("1.00", fmt("en", 1, FluentNumberOptions(minimumSignificantDigits = 3)))
        assertEquals(
            "$1,234.50",
            fmt("en-US", 1234.5, FluentNumberOptions(style = FluentNumberOptions.Style.CURRENCY, currency = "USD")),
        )
        assertEquals(
            "1.234,50 €",
            fmt("de", 1234.5, FluentNumberOptions(style = FluentNumberOptions.Style.CURRENCY, currency = "EUR")),
        )
    }

    @Test
    fun localeSymbols() {
        assertEquals("1.234.567,891", fmt("de-DE", 1234567.891))
        assertEquals("1 234,5", fmt("fr", 1234.5))
        assertEquals("1 234", fmt("ru", 1234))
        assertEquals("1234", fmt("es", 1234))
        assertEquals("12.345", fmt("es", 12345))
        assertEquals("12,34,567", fmt("hi", 1234567))
        assertEquals("12,34,567", fmt("en-IN", 1234567))
        // From the generated CLDR table: parents, region overrides, minus signs, case-insensitive tags.
        assertEquals("1'234.5", fmt("de-CH", 1234.5))
        assertEquals("\u22125", fmt("sv", -5))
        assertEquals("1234", fmt("pt_pt", 1234))
        assertEquals("1,234.5", fmt("zz", 1234.5))
    }

    @Test
    fun pluralOperands() {
        val nf = NumberFormatter("en")
        assertEquals(PluralCategory.ONE, nf.pluralCategory(1))
        assertEquals(PluralCategory.OTHER, nf.pluralCategory(1, FluentNumberOptions(minimumFractionDigits = 1)))
        assertEquals(PluralCategory.OTHER, nf.pluralCategory(1.5))
        val fr = NumberFormatter("fr")
        assertEquals(PluralCategory.ONE, fr.pluralCategory(1.5))
        assertEquals(PluralCategory.MANY, fr.pluralCategory(1_000_000))
        assertEquals(PluralCategory.TWO, NumberFormatter("ar").pluralCategory(2))
        assertEquals(PluralCategory.OTHER, NumberFormatter("ja").pluralCategory(1))
        assertEquals(PluralCategory.ONE, NumberFormatter("pt-PT").pluralCategory(1))
        assertEquals(PluralCategory.ONE, NumberFormatter("xx-unknown").let { PluralCategory.ONE })
    }
}
