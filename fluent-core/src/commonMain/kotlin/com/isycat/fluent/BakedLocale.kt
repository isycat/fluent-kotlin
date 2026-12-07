package com.isycat.fluent

/**
 * Runtime support for code generated in baked mode (one locale compiled into Kotlin at build time). The
 * generated code calls these helpers for the parts that depend on argument values: numbers, plural
 * categories and variant matching. Everything without arguments is already text in the generated code.
 *
 * Not thread safe (its number formatter reuses buffers); generated accessors document the same.
 */
public class BakedLocale(public val locale: String) {
    public val numbers: NumberFormatter = NumberFormatter(locale)

    /** Appends a number argument. */
    public fun number(out: StringBuilder, value: Double, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) {
        if (value == kotlin.math.floor(value) && kotlin.math.abs(value) < 9.0e15) {
            numbers.format(out, value.toLong(), options)
        } else {
            numbers.format(out, value, options)
        }
    }

    /** Appends an argument of any type: numbers, strings, [FluentNumber], [FluentValue], else `toString()`. */
    public fun value(out: StringBuilder, value: Any?, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) {
        when (value) {
            null -> {}
            is CharSequence -> out.append(value)
            is Double -> number(out, value, options)
            is Float -> number(out, value.toDouble(), options)
            is Int -> numbers.format(out, value.toLong(), options)
            is Long -> numbers.format(out, value, options)
            is Short -> numbers.format(out, value.toLong(), options)
            is Byte -> numbers.format(out, value.toLong(), options)
            is FluentNumber -> {
                val o = if (options === FluentNumberOptions.DEFAULT) value.options else value.options.merge(options)
                if (value.isLong) numbers.format(out, value.long, o) else numbers.format(out, value.double, o)
            }
            is FluentValue -> value.format(out, numbers)
            else -> out.append(value.toString())
        }
    }

    /** The plural category of a number argument displayed with [options]. */
    public fun category(value: Double, options: FluentNumberOptions = FluentNumberOptions.DEFAULT): PluralCategory =
        if (value == kotlin.math.floor(value) && kotlin.math.abs(value) < 9.0e15) {
            numbers.pluralCategory(value.toLong(), options)
        } else {
            numbers.pluralCategory(value, options)
        }

    /** The plural category of an argument, or `null` when it is not a number. */
    public fun category(value: Any?, options: FluentNumberOptions = FluentNumberOptions.DEFAULT): PluralCategory? =
        when (value) {
            is Double -> category(value, options)
            is Float -> category(value.toDouble(), options)
            is Int, is Long, is Short, is Byte -> numbers.pluralCategory((value as Number).toLong(), options)
            is FluentNumber -> {
                val o = if (options === FluentNumberOptions.DEFAULT) value.options else value.options.merge(options)
                if (value.isLong) numbers.pluralCategory(value.long, o) else numbers.pluralCategory(value.double, o)
            }
            else -> null
        }

    /** Appends `DATETIME(value)`: [FluentValue]s format themselves, numbers are UTC epoch milliseconds. */
    public fun datetime(out: StringBuilder, value: Any?, withTime: Boolean) {
        when (value) {
            is FluentValue -> value.format(out, numbers)
            is Number -> IsoTimestamp(value.toLong(), withTime).format(out, numbers)
            null -> {}
            else -> out.append(value.toString())
        }
    }

    /** Whether a number variant key (`[0]`) matches an argument. */
    public fun numberEquals(value: Any?, key: Double): Boolean = when (value) {
        is Double -> value == key
        is Number -> value.toDouble() == key
        is FluentNumber -> value.value == key
        else -> false
    }

    /** Whether a name variant key (`[masculine]`) matches an argument by string content or [FluentValue.matches]. */
    public fun matches(value: Any?, key: String): Boolean = when (value) {
        is CharSequence -> value.length == key.length && value.toString() == key
        is FluentValue -> value.matches(key)
        else -> false
    }
}
