package com.isycat.fluent

/**
 * Formats patterns of one [FluentBundle], owning every scratch buffer the resolver needs so formatting
 * allocates nothing on the common paths. Not thread safe: use one per thread ([FluentBundle.newFormatter]).
 */
public class FluentFormatter internal constructor(public val bundle: FluentBundle) {
    /** Number formatting and plural rules of the bundle's locale. */
    public val numbers: NumberFormatter = NumberFormatter(bundle.locale)

    /** Work counters, for benchmarks and tests that count work instead of timing it. */
    public val stats: FluentStats = FluentStats()

    internal var busy = false

    private var slots = Array(16) { Slot() }
    private var slotTop = 0
    private var scratch = Array(4) { StringBuilder(64) }
    private var scratchTop = 0
    private var dirty = arrayOfNulls<FluentPattern>(16)
    private var dirtyTop = 0
    private var args: FluentArgs? = null
    private var errors: MutableList<FluentError>? = null
    private var placeables = 0
    private val call = FluentCall(this)

    public fun format(pattern: FluentPattern, args: FluentArgs? = null, errors: MutableList<FluentError>? = null): String {
        pattern.plain?.let {
            stats.patterns++
            return it
        }
        val sb = StringBuilder()
        formatTo(sb, pattern, args, errors)
        return sb.toString()
    }

    /** Appends [pattern] to [out]. */
    public fun formatTo(
        out: StringBuilder,
        pattern: FluentPattern,
        args: FluentArgs? = null,
        errors: MutableList<FluentError>? = null,
    ) {
        stats.patterns++
        val plain = pattern.plain
        if (plain != null) {
            out.append(plain)
            return
        }
        this.args = args
        this.errors = errors
        placeables = 0
        slotTop = 0
        scratchTop = 0
        dirtyTop = 0
        val start = out.length
        try {
            resolvePattern(pattern, out)
        } catch (e: TooManyPlaceables) {
            out.setLength(start)
            out.append("{???}")
        } finally {
            this.args = null
            this.errors = null
        }
    }

    /**
     * Appends [pattern] to any [Appendable] (a game's text buffer, a writer). Formats into a buffer the
     * formatter owns and copies the characters across, so a warm call allocates nothing. A [StringBuilder]
     * goes straight to the [StringBuilder] overload.
     */
    public fun formatTo(
        out: Appendable,
        pattern: FluentPattern,
        args: FluentArgs? = null,
        errors: MutableList<FluentError>? = null,
    ) {
        if (out is StringBuilder) return formatTo(out, pattern, args, errors)
        val plain = pattern.plain
        if (plain != null) {
            stats.patterns++
            out.append(plain)
            return
        }
        val buffer = appendBuffer ?: StringBuilder(64).also { appendBuffer = it }
        buffer.setLength(0)
        formatTo(buffer, pattern, args, errors)
        out.append(buffer, 0, buffer.length)
    }

    private var appendBuffer: StringBuilder? = null

    /** Formats message [id] of this formatter's bundle; `null` when it is missing or has no value. */
    public fun format(id: String, args: FluentArgs? = null, errors: MutableList<FluentError>? = null): String? {
        val p = bundle.messages[id]?.value ?: return null
        return format(p, args, errors)
    }

    internal fun report(kind: FluentError.Kind, message: String) {
        stats.errors++
        errors?.add(FluentError(kind, message))
    }

    internal fun slotAt(i: Int): Slot = slots[i]

    private fun pushSlot(): Slot {
        if (slotTop == slots.size) {
            val old = slots
            slots = Array(old.size * 2) { if (it < old.size) old[it] else Slot() }
        }
        val s = slots[slotTop++]
        s.scratch = 0
        s.kind = KIND_NONE
        return s
    }

    private fun popSlot() {
        val s = slots[--slotTop]
        if (s.scratch != 0) {
            scratchTop = s.scratch - 1
            s.scratch = 0
        }
        s.text = null
        s.obj = null
    }

    private fun pushScratch(): StringBuilder {
        if (scratchTop == scratch.size) {
            val old = scratch
            scratch = Array(old.size * 2) { if (it < old.size) old[it] else StringBuilder(64) }
        }
        val sb = scratch[scratchTop++]
        sb.setLength(0)
        return sb
    }

    // ---- resolution ----------------------------------------------------------------------------------------

    private fun resolvePattern(pattern: FluentPattern, out: StringBuilder) {
        val plain = pattern.plain
        if (plain != null) {
            out.append(plain)
            return
        }
        for (i in 0 until dirtyTop) {
            if (dirty[i] === pattern) {
                report(FluentError.Kind.RANGE, "Cyclic reference")
                out.append("{???}")
                return
            }
        }
        if (dirtyTop == dirty.size) dirty = dirty.copyOf(dirty.size * 2)
        dirty[dirtyTop++] = pattern
        val elements = pattern.elements
        val isolate = pattern.bundle.useIsolating && elements.size > 1
        for (el in elements) {
            if (el is String) {
                out.append(el)
                continue
            }
            if (++placeables > MAX_PLACEABLES) {
                report(FluentError.Kind.RANGE, "Too many placeables expanded: $placeables, max allowed is $MAX_PLACEABLES")
                throw TooManyPlaceables()
            }
            stats.placeables++
            if (isolate) out.append(FSI)
            appendExpr(el as CExpr, out)
            if (isolate) out.append(PDI)
        }
        dirtyTop--
    }

    private fun appendExpr(e: CExpr, out: StringBuilder) {
        when (e) {
            is CStr -> out.append(e.value)
            is CNum -> if (e.isLong) numbers.format(out, e.long, e.options) else numbers.format(out, e.double, e.options)
            is CVar -> {
                val a = args
                val i = a?.indexOf(e.name) ?: -1
                if (i < 0) {
                    report(FluentError.Kind.REFERENCE, "Unknown variable: $${e.name}")
                    out.append(e.fallback)
                    return
                }
                when (a!!.kinds[i]) {
                    KIND_LONG -> numbers.format(out, a.longs[i], a.opts[i] ?: FluentNumberOptions.DEFAULT)
                    KIND_DOUBLE -> numbers.format(out, a.doubles[i], a.opts[i] ?: FluentNumberOptions.DEFAULT)
                    KIND_STRING -> out.append(a.objs[i] as CharSequence)
                    else -> appendObject(a.objs[i], out)
                }
            }
            is CMsgRef -> {
                val p = messagePattern(e) ?: run {
                    out.append(e.fallback)
                    return
                }
                resolvePattern(p, out)
            }
            is CTermRef -> {
                val p = termPattern(e) ?: run {
                    out.append(e.fallback)
                    return
                }
                val saved = args
                args = e.args ?: EMPTY_ARGS
                resolvePattern(p, out)
                args = saved
            }
            is CSelect -> resolvePattern(e.values[selectVariant(e)], out)
            is CCall, is CNumberCall -> {
                val s = pushSlot()
                evaluate(e, s)
                appendSlot(s, out)
                popSlot()
            }
        }
    }

    private fun appendObject(obj: Any?, out: StringBuilder) {
        when (obj) {
            is FluentValue -> obj.format(out, numbers)
            null -> {}
            else -> out.append(obj.toString())
        }
    }

    internal fun appendSlot(s: Slot, out: StringBuilder) {
        when (s.kind) {
            KIND_STRING -> out.append(s.text)
            KIND_LONG -> numbers.format(out, s.long, s.options)
            KIND_DOUBLE -> numbers.format(out, s.double, s.options)
            KIND_OBJECT -> appendObject(s.obj, out)
            else -> out.append(s.fallback ?: "{???}")
        }
    }

    private fun messagePattern(e: CMsgRef): FluentPattern? {
        val msg = e.message()
        if (msg == null) {
            report(FluentError.Kind.REFERENCE, "Unknown message: ${e.id}")
            return null
        }
        if (e.attr != null) {
            return msg.attribute(e.attr) ?: run {
                report(FluentError.Kind.REFERENCE, "Unknown attribute: ${e.attr}")
                null
            }
        }
        return msg.value ?: run {
            report(FluentError.Kind.REFERENCE, "No value")
            null
        }
    }

    private fun termPattern(e: CTermRef): FluentPattern? {
        val term = e.term()
        if (term == null) {
            report(FluentError.Kind.REFERENCE, "Unknown term: -${e.id}")
            return null
        }
        if (e.attr != null) {
            return term.attribute(e.attr) ?: run {
                report(FluentError.Kind.REFERENCE, "Unknown attribute: ${e.attr}")
                null
            }
        }
        return term.value
    }

    /** Evaluates [e] into [s]: a value rather than text, for selectors and function arguments. */
    private fun evaluate(e: CExpr, s: Slot) {
        when (e) {
            is CStr -> s.setString(e.value)
            is CNum -> if (e.isLong) s.setLong(e.long, e.options) else s.setDouble(e.double, e.options)
            is CVar -> {
                val a = args
                val i = a?.indexOf(e.name) ?: -1
                if (i < 0) {
                    report(FluentError.Kind.REFERENCE, "Unknown variable: $${e.name}")
                    s.setNone(e.fallback)
                    return
                }
                when (a!!.kinds[i]) {
                    KIND_LONG -> s.setLong(a.longs[i], a.opts[i] ?: FluentNumberOptions.DEFAULT)
                    KIND_DOUBLE -> s.setDouble(a.doubles[i], a.opts[i] ?: FluentNumberOptions.DEFAULT)
                    KIND_STRING -> s.setString(a.objs[i] as CharSequence)
                    else -> {
                        val o = a.objs[i]
                        if (o == null) s.setNone(e.fallback) else s.setObject(o)
                    }
                }
            }
            is CNumberCall -> {
                val arg = pushSlot()
                evaluate(e.argument, arg)
                when (arg.kind) {
                    KIND_LONG -> s.setLong(arg.long, e.merged(arg.options))
                    KIND_DOUBLE -> s.setDouble(arg.double, e.merged(arg.options))
                    KIND_NONE -> s.setNone("{NUMBER()}")
                    else -> {
                        report(FluentError.Kind.TYPE, "Invalid argument to NUMBER")
                        s.setNone("{NUMBER()}")
                    }
                }
                popSlot()
            }
            is CCall -> call(e, s)
            is CMsgRef, is CTermRef, is CSelect -> {
                // Resolve to text in a scratch builder owned by the slot until it is popped.
                val index = scratchTop
                val sb = pushScratch()
                appendExpr(e, sb)
                s.setString(sb)
                s.scratch = index + 1
            }
        }
    }

    private fun call(e: CCall, result: Slot) {
        val fn = e.function
        if (fn == null) {
            report(FluentError.Kind.REFERENCE, "Unknown function: ${e.name}()")
            result.setNone(e.fallback)
            return
        }
        stats.calls++
        val base = slotTop
        for (p in e.positional) evaluate(p, pushSlot())
        result.setNone(e.fallback)
        val savedBase = call.base
        val savedCount = call.count
        val savedNamed = call.namedArgs
        val savedResult = call.result
        call.base = base
        call.count = e.positional.size
        call.namedArgs = e.named
        call.result = result
        fn.call(call)
        if (result.kind == KIND_NONE && result.fallback == null) result.fallback = e.fallback
        call.base = savedBase
        call.count = savedCount
        call.namedArgs = savedNamed
        call.result = savedResult
        // Pop the argument slots; a string result living in one of their scratch builders is copied first.
        if (result.kind == KIND_STRING && slotTop > base && result.text is StringBuilder) {
            for (k in base until slotTop) {
                if (slots[k].text === result.text) {
                    result.setString(result.text.toString())
                    break
                }
            }
        }
        while (slotTop > base) popSlot()
    }

    private fun selectVariant(e: CSelect): Int {
        val s = pushSlot()
        evaluate(e.selector, s)
        val index = matchVariant(e, s)
        popSlot()
        return index
    }

    private fun matchVariant(e: CSelect, s: Slot): Int {
        val keys = e.keys
        when (s.kind) {
            KIND_NONE -> return e.defaultIndex
            KIND_STRING -> {
                val text = s.text!!
                for (i in keys.indices) {
                    val k = keys[i]
                    if (!k.isNumber && contentEquals(text, k.text)) return i
                }
            }
            KIND_LONG, KIND_DOUBLE -> {
                val isLong = s.kind == KIND_LONG
                val value = if (isLong) s.long.toDouble() else s.double
                var category: PluralCategory? = null
                for (i in keys.indices) {
                    val k = keys[i]
                    if (k.isNumber) {
                        if (k.number == value) return i
                    } else if (k.category != null) {
                        if (category == null) {
                            stats.pluralSelections++
                            category = if (isLong) {
                                numbers.pluralCategory(s.long, s.options)
                            } else {
                                numbers.pluralCategory(s.double, s.options)
                            }
                        }
                        if (k.category == category) return i
                    }
                }
            }
            KIND_OBJECT -> {
                val o = s.obj
                if (o is FluentValue) {
                    for (i in keys.indices) if (!keys[i].isNumber && o.matches(keys[i].text)) return i
                }
            }
        }
        return e.defaultIndex
    }

    private fun contentEquals(a: CharSequence, b: String): Boolean {
        if (a.length != b.length) return false
        for (i in b.indices) if (a[i] != b[i]) return false
        return true
    }

    private class TooManyPlaceables : RuntimeException()

    internal companion object {
        const val MAX_PLACEABLES = 100
        const val FSI = '⁨'
        const val PDI = '⁩'
        val EMPTY_ARGS = FluentArgs(1)
    }
}

/** Counts of formatting work, reset with [reset]. Benchmarks and tests assert on these, not on time. */
public class FluentStats {
    public var patterns: Long = 0
    public var placeables: Long = 0
    public var calls: Long = 0
    public var pluralSelections: Long = 0
    public var errors: Long = 0

    public fun reset() {
        patterns = 0
        placeables = 0
        calls = 0
        pluralSelections = 0
        errors = 0
    }

    override fun toString(): String =
        "patterns=$patterns placeables=$placeables calls=$calls plurals=$pluralSelections errors=$errors"
}
