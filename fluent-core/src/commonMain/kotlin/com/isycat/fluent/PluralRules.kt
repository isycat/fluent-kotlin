package com.isycat.fluent

/** CLDR plural categories. [keyword] is the variant key Fluent uses (`[one]`, `[few]`, ...). */
public enum class PluralCategory(public val keyword: String) {
    ZERO("zero"),
    ONE("one"),
    TWO("two"),
    FEW("few"),
    MANY("many"),
    OTHER("other"),
    ;

    public companion object {
        /** The category whose keyword is [keyword], or `null`. */
        public fun of(keyword: CharSequence): PluralCategory? = when {
            keyword.contentEquals("zero") -> ZERO
            keyword.contentEquals("one") -> ONE
            keyword.contentEquals("two") -> TWO
            keyword.contentEquals("few") -> FEW
            keyword.contentEquals("many") -> MANY
            keyword.contentEquals("other") -> OTHER
            else -> null
        }

        private fun CharSequence.contentEquals(s: String): Boolean {
            if (length != s.length) return false
            for (i in s.indices) if (this[i] != s[i]) return false
            return true
        }
    }
}

public enum class PluralType { CARDINAL, ORDINAL }

/**
 * CLDR plural operands (https://unicode.org/reports/tr35/tr35-numbers.html#Operands) of a number as it is
 * displayed. Mutable so one instance can be reused for every selection.
 */
public class PluralOperands {
    /** Absolute value. */
    public var n: Double = 0.0

    /** Integer digits. */
    public var i: Long = 0

    /** Number of visible fraction digits, with trailing zeros. */
    public var v: Int = 0

    /** Number of visible fraction digits, without trailing zeros. */
    public var w: Int = 0

    /** Visible fraction digits, with trailing zeros, as an integer. */
    public var f: Long = 0

    /** Visible fraction digits, without trailing zeros, as an integer. */
    public var t: Long = 0

    /** Compact decimal exponent (always 0: compact notation is not supported). */
    public var e: Int = 0

    /** Sets the operands of an integer. */
    public fun setInteger(value: Long): PluralOperands {
        val abs = if (value < 0) -value else value
        n = abs.toDouble()
        i = abs
        v = 0
        w = 0
        f = 0
        t = 0
        e = 0
        return this
    }

    /** Sets the operands of [value] shown with exactly [fractionDigits] fraction digits (at most 18). */
    public fun setDecimal(value: Double, fractionDigits: Int): PluralOperands {
        val digits = DecimalDigits()
        digits.setDouble(value)
        digits.round(fractionDigits, fractionDigits)
        digits.operandsTo(this)
        return this
    }
}

/** A plural rule of one language: maps operands to a category. */
public fun interface PluralRule {
    public fun select(operands: PluralOperands): PluralCategory
}

/** Looks up CLDR plural rules by BCP 47 locale tag. */
public object PluralRules {
    /** The CLDR release the rules were generated from. */
    public val cldrVersion: String get() = PluralRulesData.CLDR_VERSION

    private val otherOnly = PluralRule { PluralCategory.OTHER }

    /**
     * The rule for [locale] (for example `en-US`, `pt-PT`, `sr-Latn`), trying the full tag, then shorter ones,
     * then the language. Unknown languages get a rule that always answers [PluralCategory.OTHER].
     */
    public fun forLocale(locale: String, type: PluralType = PluralType.CARDINAL): PluralRule {
        var tag = locale.replace('_', '-')
        while (true) {
            val rule = when (type) {
                PluralType.CARDINAL -> PluralRulesData.cardinal(tag) ?: PluralRulesData.cardinal(tag.lowercase())
                PluralType.ORDINAL -> PluralRulesData.ordinal(tag) ?: PluralRulesData.ordinal(tag.lowercase())
            }
            if (rule != null) return rule
            val dash = tag.lastIndexOf('-')
            if (dash < 0) return otherOnly
            tag = tag.substring(0, dash)
        }
    }
}
