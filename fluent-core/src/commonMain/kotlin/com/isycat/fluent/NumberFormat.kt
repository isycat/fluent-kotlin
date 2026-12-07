package com.isycat.fluent

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/** How a number is shown. Mirrors the `NUMBER()` options of Fluent (a subset of `Intl.NumberFormat`). */
public class FluentNumberOptions(
    public val style: Style = Style.DECIMAL,
    /** ISO 4217 code, required for [Style.CURRENCY]. */
    public val currency: String? = null,
    public val currencyDisplay: CurrencyDisplay = CurrencyDisplay.SYMBOL,
    public val useGrouping: Boolean = true,
    public val minimumIntegerDigits: Int = -1,
    public val minimumFractionDigits: Int = -1,
    public val maximumFractionDigits: Int = -1,
    public val minimumSignificantDigits: Int = -1,
    public val maximumSignificantDigits: Int = -1,
    /** Which plural rules a select expression uses on this number. */
    public val type: PluralType = PluralType.CARDINAL,
) {
    public enum class Style { DECIMAL, PERCENT, CURRENCY }

    public enum class CurrencyDisplay { SYMBOL, CODE, NAME }

    /** Options of `this` with every option set in [other] taking its place. */
    public fun merge(other: FluentNumberOptions): FluentNumberOptions = FluentNumberOptions(
        style = if (other.style != Style.DECIMAL) other.style else style,
        currency = other.currency ?: currency,
        currencyDisplay = if (other.currencyDisplay != CurrencyDisplay.SYMBOL) other.currencyDisplay else currencyDisplay,
        useGrouping = other.useGrouping && useGrouping,
        minimumIntegerDigits = pick(other.minimumIntegerDigits, minimumIntegerDigits),
        minimumFractionDigits = pick(other.minimumFractionDigits, minimumFractionDigits),
        maximumFractionDigits = pick(other.maximumFractionDigits, maximumFractionDigits),
        minimumSignificantDigits = pick(other.minimumSignificantDigits, minimumSignificantDigits),
        maximumSignificantDigits = pick(other.maximumSignificantDigits, maximumSignificantDigits),
        type = if (other.type != PluralType.CARDINAL) other.type else type,
    )

    internal val usesSignificant: Boolean get() = minimumSignificantDigits >= 0 || maximumSignificantDigits >= 0

    internal fun minFraction(): Int {
        if (minimumFractionDigits >= 0) return minimumFractionDigits
        return when (style) {
            Style.CURRENCY -> currencyDigits(currency)
            else -> 0
        }
    }

    internal fun maxFraction(): Int {
        val default = when (style) {
            Style.DECIMAL -> 3
            Style.PERCENT -> 0
            Style.CURRENCY -> currencyDigits(currency)
        }
        val max = if (maximumFractionDigits >= 0) maximumFractionDigits else default
        return maxOf(max, minFraction())
    }

    public companion object {
        public val DEFAULT: FluentNumberOptions = FluentNumberOptions()

        private fun pick(a: Int, b: Int) = if (a >= 0) a else b

        private fun currencyDigits(code: String?): Int = when (code) {
            "JPY", "KRW", "VND", "CLP", "ISK", "HUF", "TWD", "UGX", "XAF", "XOF", "PYG", "IDR" -> 0
            "BHD", "KWD", "OMR", "JOD", "TND", "LYD", "IQD" -> 3
            else -> 2
        }

        /** Builds options from Fluent named arguments (`minimumFractionDigits: 2`, `style: "percent"`, ...). */
        public fun fromNamed(named: (String) -> Any?): FluentNumberOptions {
            fun int(name: String): Int = when (val v = named(name)) {
                is Number -> v.toInt()
                is String -> v.toIntOrNull() ?: -1
                else -> -1
            }
            fun str(name: String): String? = named(name)?.toString()
            return FluentNumberOptions(
                style = when (str("style")) {
                    "percent" -> Style.PERCENT
                    "currency" -> Style.CURRENCY
                    else -> Style.DECIMAL
                },
                currency = str("currency"),
                currencyDisplay = when (str("currencyDisplay")) {
                    "code" -> CurrencyDisplay.CODE
                    "name" -> CurrencyDisplay.NAME
                    else -> CurrencyDisplay.SYMBOL
                },
                useGrouping = when (val g = named("useGrouping")) {
                    null -> true
                    else -> g.toString() != "false"
                },
                minimumIntegerDigits = int("minimumIntegerDigits"),
                minimumFractionDigits = int("minimumFractionDigits"),
                maximumFractionDigits = int("maximumFractionDigits"),
                minimumSignificantDigits = int("minimumSignificantDigits"),
                maximumSignificantDigits = int("maximumSignificantDigits"),
                type = if (str("type") == "ordinal") PluralType.ORDINAL else PluralType.CARDINAL,
            )
        }
    }
}

/** Locale symbols for numbers. A compact table covering the common languages; others use English symbols. */
internal class NumberSymbols(
    val decimal: Char,
    val group: String,
    val secondaryGroup: Int = 3,
    val minimumGrouping: Int = 1,
    val percentPrefix: String = "",
    val percentSuffix: String = "%",
    /** Currency symbol before the number (`$1.00`) or after it (`1,00 €`). */
    val currencyBefore: Boolean = true,
    val currencySpace: String = "",
) {
    companion object {
        private const val NBSP = " "
        private const val NNBSP = " "

        private val EN = NumberSymbols('.', ",")
        private val COMMA_DOT_SUFFIX = NumberSymbols(
            ',', ".", percentSuffix = "$NBSP%", currencyBefore = false, currencySpace = NBSP,
        )
        private val COMMA_SPACE_SUFFIX = NumberSymbols(
            ',', NBSP, percentSuffix = "$NBSP%", currencyBefore = false, currencySpace = NBSP,
        )

        fun forLocale(tag: String): NumberSymbols {
            val t = tag.replace('_', '-')
            val lang = t.substringBefore('-').lowercase()
            val region = t.substringAfter('-', "").substringAfterLast('-').uppercase()
            return when (lang) {
                "en" -> if (region == "IN") NumberSymbols('.', ",", secondaryGroup = 2) else EN
                "hi", "bn", "mr", "gu", "ta", "te", "kn", "ml" -> NumberSymbols('.', ",", secondaryGroup = 2)
                "de" -> when (region) {
                    "CH", "LI" -> NumberSymbols('.', "’", currencySpace = NBSP)
                    "AT" -> NumberSymbols(',', NBSP, percentSuffix = "$NBSP%", currencySpace = NBSP)
                    else -> COMMA_DOT_SUFFIX
                }
                "fr" -> if (region == "CH") {
                    NumberSymbols(',', NNBSP, percentSuffix = "%", currencyBefore = false, currencySpace = NBSP)
                } else {
                    NumberSymbols(',', NNBSP, percentSuffix = "$NNBSP%", currencyBefore = false, currencySpace = NBSP)
                }
                "es" -> if (region in setOf("MX", "US", "419")) {
                    NumberSymbols('.', ",")
                } else {
                    NumberSymbols(
                        ',', ".", minimumGrouping = 2, percentSuffix = "$NBSP%", currencyBefore = false,
                        currencySpace = NBSP,
                    )
                }
                "it", "el", "ro", "hr", "sl", "sr", "bs", "mk" ->
                    NumberSymbols(',', ".", currencyBefore = false, currencySpace = NBSP)
                "pt" -> if (region == "PT") {
                    NumberSymbols(',', NBSP, minimumGrouping = 2, currencyBefore = false, currencySpace = NBSP)
                } else {
                    NumberSymbols(',', ".", currencySpace = NBSP)
                }
                "nl" -> NumberSymbols(',', ".", currencySpace = NBSP)
                "id", "vi", "da", "is" -> COMMA_DOT_SUFFIX
                "tr" -> NumberSymbols(',', ".", percentPrefix = "%", percentSuffix = "")
                "ru", "uk", "be", "cs", "sk", "sv", "fi", "nb", "no", "nn", "hu", "bg", "lt", "lv", "et", "ka",
                "kk", "uz", "az", "hy" -> COMMA_SPACE_SUFFIX
                "pl" -> NumberSymbols(
                    ',', NBSP, minimumGrouping = 2, percentSuffix = "%", currencyBefore = false, currencySpace = NBSP,
                )
                else -> EN
            }
        }
    }
}

/**
 * A decimal number as a digit string, used to round and format without allocation. Holds [len] digits in
 * [buf], the first [intLen] of them before the decimal point.
 */
internal class DecimalDigits {
    var buf = CharArray(48)
    var len = 0
    var intLen = 0
    var negative = false

    /** 0: finite, 1: NaN, 2: infinite. */
    var special = 0

    val fracLen: Int get() = len - intLen

    private fun ensure(capacity: Int) {
        if (capacity > buf.size) buf = buf.copyOf(maxOf(capacity, buf.size * 2))
    }

    fun setLong(value: Long) {
        special = 0
        negative = value < 0
        // Digits of |value|, computed on the negative side so Long.MIN_VALUE works.
        var v = if (value < 0) value else -value
        var n = 0
        if (v == 0L) {
            buf[n++] = '0'
        }
        while (v != 0L) {
            buf[n++] = ('0'.code - (v % 10).toInt()).toChar()
            v /= 10
        }
        var a = 0
        var b = n - 1
        while (a < b) {
            val t = buf[a]
            buf[a] = buf[b]
            buf[b] = t
            a++
            b--
        }
        len = n
        intLen = n
    }

    fun setDouble(value: Double) {
        if (value.isNaN()) {
            special = 1
            negative = false
            return
        }
        if (value.isInfinite()) {
            special = 2
            negative = value < 0
            return
        }
        val neg = value < 0 || (value == 0.0 && 1.0 / value < 0)
        val a = abs(value)
        if (a == floor(a) && a < 9.0e18) {
            setLong(a.toLong())
            negative = neg
            return
        }
        // The shortest decimal (fewest fraction digits) that reads back as the same double.
        var k = 1
        while (k <= 17) {
            val scaled = a * POW10[k]
            if (scaled >= 9.0e18) break
            val m = scaled.roundToLong()
            if (m.toDouble() / POW10[k] == a) {
                setLong(m)
                negative = neg
                if (len <= k) {
                    // 0.00ddd: move the digits right and put zeros in front.
                    val zeros = k - len + 1
                    ensure(len + zeros)
                    for (i in len - 1 downTo 0) buf[i + zeros] = buf[i]
                    for (i in 0 until zeros) buf[i] = '0'
                    len += zeros
                }
                intLen = len - k
                return
            }
            k++
        }
        if (a >= 1e-7 && a < 1e15) {
            // Needs 16-17 significant digits: take 17, always enough to tell doubles apart, and skip the
            // allocating slow path. Only the 17th digit can differ from the shortest form.
            var intDigits = 0
            var p = 1.0
            while (p <= a) {
                p *= 10.0
                intDigits++
            }
            val digitsAfter = (17 - intDigits).coerceIn(1, 17)
            setLong((a * POW10[digitsAfter]).roundToLong())
            negative = neg
            if (len <= digitsAfter) {
                val zeros = digitsAfter - len + 1
                ensure(len + zeros)
                for (i in len - 1 downTo 0) buf[i + zeros] = buf[i]
                for (i in 0 until zeros) buf[i] = '0'
                len += zeros
            }
            intLen = len - digitsAfter
            while (len > intLen && buf[len - 1] == '0') len--
            return
        }
        setFromString(a.toString())
        negative = neg
    }

    /** Slow path for very large or very small doubles: reads Kotlin's shortest representation. */
    private fun setFromString(s: String) {
        special = 0
        val ePos = s.indexOfFirst { it == 'E' || it == 'e' }
        val mantissa = if (ePos < 0) s else s.substring(0, ePos)
        val exp = if (ePos < 0) 0 else s.substring(ePos + 1).toInt()
        val dot = mantissa.indexOf('.')
        val digits = mantissa.replace(".", "")
        var point = (if (dot < 0) mantissa.length else dot) + exp
        ensure(digits.length + abs(point) + 2)
        len = 0
        if (point <= 0) {
            buf[len++] = '0'
            repeat(-point) { buf[len++] = '0' }
            for (c in digits) buf[len++] = c
            intLen = 1
            point = 1
        } else {
            for (c in digits) buf[len++] = c
            while (len < point) buf[len++] = '0'
            intLen = point
        }
        stripLeadingZeros()
    }

    private fun stripLeadingZeros() {
        var lead = 0
        while (lead < intLen - 1 && buf[lead] == '0') lead++
        if (lead > 0) {
            for (i in lead until len) buf[i - lead] = buf[i]
            len -= lead
            intLen -= lead
        }
    }

    /** Multiplies by 10^[places] exactly, by moving the decimal point. */
    fun shiftPoint(places: Int) {
        if (special != 0) return
        ensure(len + places + 1)
        while (fracLen < places) buf[len++] = '0'
        intLen += places
        stripLeadingZeros()
    }

    /** Rounds half away from zero to at most [maxFraction] fraction digits, then trims to [minFraction]. */
    fun round(minFraction: Int, maxFraction: Int) {
        if (special != 0) return
        if (fracLen > maxFraction) roundAt(intLen + maxFraction)
        while (fracLen > minFraction && buf[len - 1] == '0') len--
        ensure(intLen + minFraction)
        while (fracLen < minFraction) buf[len++] = '0'
    }

    /** Rounds to [maxSignificant] significant digits, keeping at least [minSignificant]. */
    fun roundSignificant(minSignificant: Int, maxSignificant: Int) {
        if (special != 0) return
        var first = 0
        while (first < len && buf[first] == '0') first++
        val maxSig = if (maxSignificant > 0) maxSignificant else 21
        val minSig = if (minSignificant > 0) minSignificant else 1
        if (first == len) {
            // Zero: "0" with min - 1 fraction zeros.
            len = 1
            intLen = 1
            buf[0] = '0'
            ensure(minSig + 1)
            while (len < minSig) buf[len++] = '0'
            return
        }
        val cut = first + maxSig
        if (len > cut) {
            roundAt(cut)
            // Rounded inside the integer part: the dropped integer digits become zeros.
            ensure(intLen)
            while (len < intLen) buf[len++] = '0'
        }
        // Trailing fraction zeros go, down to the minimum significant digits.
        first = 0
        while (first < len && buf[first] == '0' && first < intLen - 1) first++
        while (fracLen > 0 && buf[len - 1] == '0' && len - first > minSig) len--
        ensure(first + minSig + 1)
        while (len - first < minSig) buf[len++] = '0'
    }

    /** Keeps the digits before [position], rounding half away from zero. */
    private fun roundAt(position: Int) {
        if (position >= len) return
        val up = buf[position] >= '5'
        len = position
        if (!up) {
            if (len == 0) {
                buf[0] = '0'
                len = 1
            }
            return
        }
        var i = len - 1
        while (i >= 0) {
            if (buf[i] == '9') {
                buf[i] = '0'
                i--
            } else {
                buf[i] = buf[i] + 1
                return
            }
        }
        // Carried past the first digit: 999.9 -> 1000.
        ensure(len + 1)
        for (j in len - 1 downTo 0) buf[j + 1] = buf[j]
        buf[0] = '1'
        len++
        intLen++
    }

    fun padInteger(minInteger: Int) {
        if (special != 0 || intLen >= minInteger) return
        val add = minInteger - intLen
        ensure(len + add)
        for (i in len - 1 downTo 0) buf[i + add] = buf[i]
        for (i in 0 until add) buf[i] = '0'
        len += add
        intLen += add
    }

    fun isZero(): Boolean {
        for (i in 0 until len) if (buf[i] != '0') return false
        return true
    }

    fun operandsTo(o: PluralOperands) {
        var i = 0L
        val intStart = maxOf(0, intLen - 18)
        for (k in intStart until intLen) i = i * 10 + (buf[k] - '0')
        val v = minOf(fracLen, 18)
        var f = 0L
        for (k in intLen until intLen + v) f = f * 10 + (buf[k] - '0')
        var w = v
        var t = f
        while (w > 0 && t % 10 == 0L) {
            t /= 10
            w--
        }
        o.i = i
        o.v = v
        o.f = f
        o.w = w
        o.t = t
        o.e = 0
        o.n = if (v == 0) i.toDouble() else i.toDouble() + f.toDouble() / POW10[v]
    }

    fun appendTo(out: StringBuilder, symbols: NumberSymbols, grouping: Boolean) {
        when (special) {
            1 -> {
                out.append("NaN")
                return
            }
            2 -> {
                if (negative) out.append('-')
                out.append('∞')
                return
            }
        }
        if (negative) out.append('-')
        val primary = 3
        val secondary = symbols.secondaryGroup
        val group = grouping && intLen >= primary + symbols.minimumGrouping
        for (k in 0 until intLen) {
            out.append(buf[k])
            val rest = intLen - k - 1
            if (group && rest > 0 && (rest == primary || (rest > primary && (rest - primary) % secondary == 0))) {
                out.append(symbols.group)
            }
        }
        if (len > intLen) {
            out.append(symbols.decimal)
            for (k in intLen until len) out.append(buf[k])
        }
    }

    companion object {
        val POW10 = DoubleArray(19).also {
            var p = 1.0
            for (i in it.indices) {
                it[i] = p
                p *= 10.0
            }
        }
    }
}

/**
 * Formats numbers for one locale, reusing its buffers: formatting a number allocates nothing. Not thread
 * safe; every [FluentFormatter] owns one.
 */
public class NumberFormatter(public val locale: String) {
    private val symbols = NumberSymbols.forLocale(locale)
    private val digits = DecimalDigits()
    private val cardinal = PluralRules.forLocale(locale, PluralType.CARDINAL)
    private val ordinal = PluralRules.forLocale(locale, PluralType.ORDINAL)
    private val operands = PluralOperands()

    /** Appends [value] formatted with [options]. */
    public fun format(out: StringBuilder, value: Long, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) {
        digits.setLong(value)
        write(out, options)
    }

    /** Appends [value] formatted with [options]. */
    public fun format(out: StringBuilder, value: Double, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) {
        digits.setDouble(value)
        write(out, options)
    }

    /** The plural category of [value] as it would be displayed with [options]. */
    public fun pluralCategory(value: Long, options: FluentNumberOptions = FluentNumberOptions.DEFAULT): PluralCategory {
        if (options === FluentNumberOptions.DEFAULT || (!options.usesSignificant && options.minFraction() == 0 &&
                options.style == FluentNumberOptions.Style.DECIMAL)
        ) {
            operands.setInteger(value)
            return rule(options).select(operands)
        }
        digits.setLong(value)
        prepare(options)
        digits.operandsTo(operands)
        return rule(options).select(operands)
    }

    /** The plural category of [value] as it would be displayed with [options]. */
    public fun pluralCategory(value: Double, options: FluentNumberOptions = FluentNumberOptions.DEFAULT): PluralCategory {
        digits.setDouble(value)
        if (digits.special != 0) return PluralCategory.OTHER
        prepare(options)
        digits.operandsTo(operands)
        return rule(options).select(operands)
    }

    private fun rule(options: FluentNumberOptions) =
        if (options.type == PluralType.ORDINAL) ordinal else cardinal

    private fun prepare(options: FluentNumberOptions) {
        if (options.style == FluentNumberOptions.Style.PERCENT) digits.shiftPoint(2)
        if (options.usesSignificant) {
            digits.roundSignificant(options.minimumSignificantDigits, options.maximumSignificantDigits)
        } else {
            digits.round(options.minFraction(), options.maxFraction())
        }
        if (options.minimumIntegerDigits > 0) digits.padInteger(options.minimumIntegerDigits)
    }

    private fun write(out: StringBuilder, options: FluentNumberOptions) {
        prepare(options)
        when (options.style) {
            FluentNumberOptions.Style.DECIMAL -> digits.appendTo(out, symbols, options.useGrouping)
            FluentNumberOptions.Style.PERCENT -> {
                out.append(symbols.percentPrefix)
                digits.appendTo(out, symbols, options.useGrouping)
                out.append(symbols.percentSuffix)
            }
            FluentNumberOptions.Style.CURRENCY -> {
                val code = options.currency ?: "XXX"
                val sign = when (options.currencyDisplay) {
                    FluentNumberOptions.CurrencyDisplay.SYMBOL -> currencySymbol(code)
                    else -> code
                }
                val spaced = sign.length > 1 && sign == code
                if (symbols.currencyBefore) {
                    if (digits.negative) {
                        out.append('-')
                        digits.negative = false
                    }
                    out.append(sign)
                    if (spaced || symbols.currencySpace.isNotEmpty() && sign.length > 1) out.append(' ')
                    digits.appendTo(out, symbols, options.useGrouping)
                } else {
                    digits.appendTo(out, symbols, options.useGrouping)
                    out.append(symbols.currencySpace.ifEmpty { " " })
                    out.append(sign)
                }
            }
        }
    }

    private fun currencySymbol(code: String): String = when (code) {
        "USD" -> if (locale.startsWith("en") && !locale.endsWith("CA") && !locale.endsWith("AU")) "$" else "US$"
        "EUR" -> "€"
        "GBP" -> "£"
        "JPY" -> if (locale.startsWith("ja")) "￥" else "¥"
        "CNY" -> if (locale.startsWith("zh")) "¥" else "CN¥"
        "KRW" -> "₩"
        "INR" -> "₹"
        "RUB" -> if (locale.startsWith("ru")) "₽" else "RUB"
        "PLN" -> if (locale.startsWith("pl")) "zł" else "PLN"
        "SEK" -> if (locale.startsWith("sv")) "kr" else "SEK"
        "BRL" -> "R$"
        else -> code
    }
}
