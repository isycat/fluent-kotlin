package com.isycat.fluent

/** The functions every bundle has: `NUMBER` and `DATETIME`. */
public object BuiltinFunctions {
    /**
     * `NUMBER($n, minimumFractionDigits: 2, ...)`: a number with formatting options. Calls whose options are
     * literals (all of them, in valid Fluent) are compiled to a direct form that never reaches this function.
     */
    public val NUMBER: FluentFunction = FluentFunction { call ->
        if (call.positionalCount < 1 || call.isMissing(0)) {
            call.fail("NUMBER() needs a number")
            return@FluentFunction
        }
        if (!call.isNumber(0)) {
            call.fail("Invalid argument to NUMBER")
            return@FluentFunction
        }
        val options = call.numberOptions(0).merge(FluentNumberOptions.fromNamed { call.named(it) })
        val v = call.number(0)
        if (v == kotlin.math.floor(v) && kotlin.math.abs(v) < 9.0e15) {
            call.returnNumber(call.long(0), options)
        } else {
            call.returnNumber(v, options)
        }
    }

    /**
     * `DATETIME($t)`: shows a timestamp (milliseconds since 1970, UTC) as an ISO 8601 date, with the time when
     * any of `hour`, `minute`, `second` or `timeStyle` is given. Register your own `DATETIME` for localized
     * dates; [FluentValue] arguments format themselves.
     */
    public val DATETIME: FluentFunction = FluentFunction { call ->
        if (call.positionalCount < 1 || call.isMissing(0)) {
            call.fail("DATETIME() needs a timestamp")
            return@FluentFunction
        }
        val v = call.value(0)
        if (v is FluentValue) {
            call.returnArgument(0)
            return@FluentFunction
        }
        if (!call.isNumber(0)) {
            call.fail("Invalid argument to DATETIME")
            return@FluentFunction
        }
        val withTime = call.named("hour") != null || call.named("minute") != null ||
            call.named("second") != null || call.named("timeStyle") != null
        call.returnValue(IsoTimestamp(call.long(0), withTime))
    }

    internal val ALL: Map<String, FluentFunction> = mapOf("NUMBER" to NUMBER, "DATETIME" to DATETIME)
}

private class IsoTimestamp(val millis: Long, val withTime: Boolean) : FluentValue {
    override fun format(out: StringBuilder, formatter: FluentFormatter) {
        val days = floorDiv(millis, 86_400_000L)
        val ms = millis - days * 86_400_000L
        // Civil date from days since the epoch (Howard Hinnant's algorithm).
        val z = days + 719_468
        val era = floorDiv(z, 146_097)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        pad(out, y, 4)
        out.append('-')
        pad(out, m, 2)
        out.append('-')
        pad(out, d, 2)
        if (withTime) {
            out.append(' ')
            pad(out, ms / 3_600_000, 2)
            out.append(':')
            pad(out, ms / 60_000 % 60, 2)
        }
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if ((a % b != 0L) && ((a < 0) != (b < 0))) q - 1 else q
    }

    private fun pad(out: StringBuilder, v: Long, width: Int) {
        var p = 1L
        repeat(width - 1) { p *= 10 }
        var x = v
        if (x < 0) {
            out.append('-')
            x = -x
        }
        while (p > 1 && x < p) {
            out.append('0')
            p /= 10
        }
        out.append(x)
    }
}
