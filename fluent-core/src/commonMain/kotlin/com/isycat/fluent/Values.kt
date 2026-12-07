package com.isycat.fluent

/**
 * A value an application passes to a message that formats itself (a date, an enum with grammatical gender,
 * a game entity name...). Implementations should append without allocating where they can.
 */
public interface FluentValue {
    /** Appends this value as text; [numbers] gives the locale and its number formatting. */
    public fun format(out: StringBuilder, numbers: NumberFormatter)

    /** Whether a select expression variant key (`[masculine]`) matches this value. Default: none does. */
    public fun matches(key: String): Boolean = false
}

/** A number with explicit display options, for arguments that need more than the locale default. */
public class FluentNumber private constructor(
    internal val long: Long,
    internal val double: Double,
    internal val isLong: Boolean,
    public val options: FluentNumberOptions,
) {
    public constructor(value: Long, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) :
        this(value, value.toDouble(), true, options)

    public constructor(value: Double, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) :
        this(0, value, false, options)

    public val value: Double get() = double

    override fun toString(): String = if (isLong) long.toString() else double.toString()
}

/** Where formatting went wrong. Formatting still produces text, with a `{fallback}` in place of the bad part. */
public class FluentError(public val kind: Kind, public val message: String) {
    public enum class Kind { REFERENCE, RANGE, TYPE, OVERRIDE, SYNTAX }

    override fun toString(): String = "$kind: $message"
}

internal const val KIND_NONE: Byte = 0
internal const val KIND_STRING: Byte = 1
internal const val KIND_LONG: Byte = 2
internal const val KIND_DOUBLE: Byte = 3
internal const val KIND_OBJECT: Byte = 4

/**
 * Arguments of one formatting call. Reusable: [clear] it and set new values instead of making a new one, and
 * formatting allocates nothing for numbers and strings. Values are stored unboxed.
 */
public class FluentArgs(capacity: Int = 4) {
    internal var size = 0
    internal var names = arrayOfNulls<String>(capacity)
    internal var kinds = ByteArray(capacity)
    internal var longs = LongArray(capacity)
    internal var doubles = DoubleArray(capacity)
    internal var objs = arrayOfNulls<Any>(capacity)
    internal var opts = arrayOfNulls<FluentNumberOptions>(capacity)

    public val count: Int get() = size

    /** Removes every argument, keeping the storage. */
    public fun clear(): FluentArgs {
        for (i in 0 until size) {
            objs[i] = null
            opts[i] = null
            names[i] = null
        }
        size = 0
        return this
    }

    private fun slot(name: String): Int {
        for (i in 0 until size) if (names[i] == name) return i
        if (size == names.size) {
            val n = maxOf(4, size * 2)
            names = names.copyOf(n)
            kinds = kinds.copyOf(n)
            longs = longs.copyOf(n)
            doubles = doubles.copyOf(n)
            objs = objs.copyOf(n)
            opts = opts.copyOf(n)
        }
        names[size] = name
        return size++
    }

    public operator fun set(name: String, value: Int): Unit = set(name, value.toLong())

    public operator fun set(name: String, value: Long) {
        val i = slot(name)
        kinds[i] = KIND_LONG
        longs[i] = value
        objs[i] = null
        opts[i] = FluentNumberOptions.DEFAULT
    }

    public operator fun set(name: String, value: Float): Unit = set(name, value.toDouble())

    public operator fun set(name: String, value: Double) {
        val i = slot(name)
        kinds[i] = KIND_DOUBLE
        doubles[i] = value
        objs[i] = null
        opts[i] = FluentNumberOptions.DEFAULT
    }

    public operator fun set(name: String, value: CharSequence) {
        val i = slot(name)
        kinds[i] = KIND_STRING
        objs[i] = value
    }

    /** A number with explicit options. */
    public fun setNumber(name: String, value: Long, options: FluentNumberOptions) {
        set(name, value)
        opts[slot(name)] = options
    }

    /** A number with explicit options. */
    public fun setNumber(name: String, value: Double, options: FluentNumberOptions) {
        set(name, value)
        opts[slot(name)] = options
    }

    /** Any value: numbers, strings, [FluentNumber], [FluentValue]; anything else formats with `toString()`. */
    public operator fun set(name: String, value: Any?) {
        when (value) {
            null -> remove(name)
            // Doubles first: on Kotlin/JS every number answers `is Int`, so a fraction would be truncated.
            is Double -> if (value == kotlin.math.floor(value) && kotlin.math.abs(value) < 9.0e15) {
                set(name, value.toLong())
            } else {
                set(name, value)
            }
            is Float -> set(name, value.toDouble() as Any)
            is Int -> set(name, value.toLong())
            is Long -> set(name, value)
            is Short -> set(name, value.toLong())
            is Byte -> set(name, value.toLong())
            is CharSequence -> set(name, value)
            is FluentNumber -> if (value.isLong) {
                setNumber(name, value.long, value.options)
            } else {
                setNumber(name, value.double, value.options)
            }
            else -> {
                val i = slot(name)
                kinds[i] = KIND_OBJECT
                objs[i] = value
            }
        }
    }

    public fun remove(name: String) {
        val i = indexOf(name)
        if (i < 0) return
        val last = size - 1
        names[i] = names[last]
        kinds[i] = kinds[last]
        longs[i] = longs[last]
        doubles[i] = doubles[last]
        objs[i] = objs[last]
        opts[i] = opts[last]
        names[last] = null
        objs[last] = null
        opts[last] = null
        size--
    }

    internal fun indexOf(name: String): Int {
        for (i in 0 until size) {
            val n = names[i]
            if (n === name || n == name) return i
        }
        return -1
    }

    /** The value of [name] as a boxed Kotlin value (for tests and tooling; allocates). */
    public operator fun get(name: String): Any? {
        val i = indexOf(name)
        if (i < 0) return null
        return when (kinds[i]) {
            KIND_LONG -> longs[i]
            KIND_DOUBLE -> doubles[i]
            else -> objs[i]
        }
    }

    public companion object {
        public fun of(vararg pairs: Pair<String, Any?>): FluentArgs {
            val args = FluentArgs(maxOf(1, pairs.size))
            for ((k, v) in pairs) args[k] = v
            return args
        }
    }
}

/**
 * A function callable from messages (`{ NUMBER($n, minimumFractionDigits: 2) }`). It reads arguments from the
 * [FluentCall] and writes its result back to it.
 */
public fun interface FluentFunction {
    public fun call(call: FluentCall)
}

/** One call of a [FluentFunction]: its arguments and its result. Valid only during the call. */
public class FluentCall internal constructor(private val formatter: FluentFormatter) {
    internal var base = 0
    internal var count = 0
    internal var namedArgs: NamedArgs = NamedArgs.EMPTY
    internal var result: Slot = Slot()

    /** The formatter running the call: its locale, number formatter and scratch buffers. */
    public val context: FluentFormatter get() = formatter

    public val positionalCount: Int get() = count

    private fun slot(i: Int): Slot {
        if (i < 0 || i >= count) throw IndexOutOfBoundsException("argument $i of $count")
        return formatter.slotAt(base + i)
    }

    public fun isNumber(i: Int): Boolean = slot(i).kind.let { it == KIND_LONG || it == KIND_DOUBLE }

    public fun isString(i: Int): Boolean = slot(i).kind == KIND_STRING

    /** Whether argument [i] failed to resolve (an unknown variable or message). */
    public fun isMissing(i: Int): Boolean = slot(i).kind == KIND_NONE

    public fun number(i: Int): Double = slot(i).let { if (it.kind == KIND_LONG) it.long.toDouble() else it.double }

    public fun long(i: Int): Long = slot(i).let { if (it.kind == KIND_LONG) it.long else it.double.toLong() }

    public fun numberOptions(i: Int): FluentNumberOptions = slot(i).options

    public fun text(i: Int): CharSequence = slot(i).text ?: ""

    /** The object passed for argument [i] (a [FluentValue] or any other application object), or `null`. */
    public fun value(i: Int): Any? = slot(i).obj

    /** Appends argument [i] as it would be shown in a message. */
    public fun formatArgument(i: Int, out: StringBuilder): Unit = formatter.appendSlot(slot(i), out)

    /** The named argument [name]: a String or a Double (number literals), or `null`. */
    public fun named(name: String): Any? = namedArgs.get(name)

    public fun returnString(value: CharSequence) {
        result.setString(value)
    }

    public fun returnNumber(value: Long, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) {
        result.setLong(value, options)
    }

    public fun returnNumber(value: Double, options: FluentNumberOptions = FluentNumberOptions.DEFAULT) {
        result.setDouble(value, options)
    }

    /** Returns a value that formats itself. */
    public fun returnValue(value: FluentValue) {
        result.setObject(value)
    }

    /** Copies argument [i] to the result unchanged. */
    public fun returnArgument(i: Int) {
        result.copyFrom(slot(i))
    }

    /** Reports an error and makes the call show its `{NAME()}` fallback. */
    public fun fail(message: String) {
        formatter.report(FluentError.Kind.TYPE, message)
        result.setNone(null)
    }
}

/** Named arguments of a function call or term reference; always literals, so built once when compiling. */
internal class NamedArgs(val names: Array<String>, val values: Array<Any>) {
    fun get(name: String): Any? {
        for (i in names.indices) if (names[i] == name) return values[i]
        return null
    }

    companion object {
        val EMPTY = NamedArgs(emptyArray(), emptyArray())
    }
}

/** A mutable value register of the resolver: evaluating an expression writes here instead of allocating. */
internal class Slot {
    var kind: Byte = KIND_NONE
    var text: CharSequence? = null
    var long = 0L
    var double = 0.0
    var options: FluentNumberOptions = FluentNumberOptions.DEFAULT
    var obj: Any? = null
    var fallback: String? = null

    /** Index+1 of the scratch builder this slot's text lives in, released with the slot. */
    var scratch = 0

    fun setString(value: CharSequence) {
        kind = KIND_STRING
        text = value
        obj = null
    }

    fun setLong(value: Long, opts: FluentNumberOptions) {
        kind = KIND_LONG
        long = value
        options = opts
        obj = null
        text = null
    }

    fun setDouble(value: Double, opts: FluentNumberOptions) {
        kind = KIND_DOUBLE
        double = value
        options = opts
        obj = null
        text = null
    }

    fun setObject(value: Any) {
        kind = KIND_OBJECT
        obj = value
        text = null
    }

    fun setNone(fallbackText: String?) {
        kind = KIND_NONE
        fallback = fallbackText
        obj = null
        text = null
    }

    fun copyFrom(o: Slot) {
        kind = o.kind
        text = o.text
        long = o.long
        double = o.double
        options = o.options
        obj = o.obj
        fallback = o.fallback
    }
}
