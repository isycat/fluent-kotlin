package com.isycat.fluent

import com.isycat.fluent.syntax.Attribute
import com.isycat.fluent.syntax.CallArguments
import com.isycat.fluent.syntax.Expression
import com.isycat.fluent.syntax.FluentParser
import com.isycat.fluent.syntax.FunctionReference
import com.isycat.fluent.syntax.InlineExpression
import com.isycat.fluent.syntax.Junk
import com.isycat.fluent.syntax.Message
import com.isycat.fluent.syntax.MessageReference
import com.isycat.fluent.syntax.NumberLiteral
import com.isycat.fluent.syntax.Pattern
import com.isycat.fluent.syntax.Placeable
import com.isycat.fluent.syntax.Resource
import com.isycat.fluent.syntax.SelectExpression
import com.isycat.fluent.syntax.StringLiteral
import com.isycat.fluent.syntax.Term
import com.isycat.fluent.syntax.TermReference
import com.isycat.fluent.syntax.TextElement
import com.isycat.fluent.syntax.VariableReference
import com.isycat.fluent.syntax.VariantKey

/**
 * Messages of one locale, compiled for formatting. Add resources once, then format as often as needed:
 * references between messages and terms are resolved through cached slots, number options of `NUMBER()`
 * calls are built once, and formatting into a caller's [StringBuilder] allocates nothing on the common paths.
 *
 * A bundle is safe to read from several threads once loaded, as long as each thread formats through its own
 * [FluentFormatter] ([newFormatter]). The convenience `format` methods share one formatter per bundle and
 * fall back to a fresh one when it is busy.
 */
public class FluentBundle(
    /** The BCP 47 locale tag used for plural rules and number formatting. */
    public val locale: String,
    /**
     * Wraps placeables in Unicode isolation marks (FSI/PDI) so right-to-left and left-to-right text mix
     * correctly. On by default as in the Fluent specification; turn off for renderers without bidi support.
     */
    public val useIsolating: Boolean = true,
    functions: Map<String, FluentFunction> = emptyMap(),
) {
    internal val messages = HashMap<String, CMessage>()
    internal val terms = HashMap<String, CMessage>()
    internal val functions: Map<String, FluentFunction> = BuiltinFunctions.ALL + functions

    /** Bumped whenever messages change, invalidating the reference caches of compiled patterns. */
    internal var version = 0

    private var shared: FluentFormatter? = null

    public fun hasMessage(id: String): Boolean = messages.containsKey(id)

    /** Ids of every message (not terms). */
    public val messageIds: Set<String> get() = messages.keys

    /** The compiled message [id], or `null`. Keep the handle to format without looking the id up again. */
    public fun getMessage(id: String): FluentMessage? = messages[id]?.handle

    /** Parses [source] and adds its messages and terms. Returns syntax errors and rejected overrides. */
    public fun addResource(source: String, allowOverrides: Boolean = false): List<FluentError> =
        addResource(FluentParser(withAnnotations = true).parse(source), allowOverrides)

    /** Adds the messages and terms of [resource]. Returns syntax errors and rejected overrides. */
    public fun addResource(resource: Resource, allowOverrides: Boolean = false): List<FluentError> {
        var errors: ArrayList<FluentError>? = null
        for (entry in resource.body) {
            when (entry) {
                is Message -> {
                    val id = entry.id.name
                    if (!allowOverrides && messages.containsKey(id)) {
                        if (errors == null) errors = ArrayList()
                        errors.add(FluentError(FluentError.Kind.OVERRIDE, "Attempt to override an existing message: \"$id\""))
                        continue
                    }
                    messages[id] = compileEntry(id, entry.value, entry.attributes, isTerm = false)
                }
                is Term -> {
                    val id = entry.id.name
                    if (!allowOverrides && terms.containsKey(id)) {
                        if (errors == null) errors = ArrayList()
                        errors.add(FluentError(FluentError.Kind.OVERRIDE, "Attempt to override an existing term: \"-$id\""))
                        continue
                    }
                    terms[id] = compileEntry(id, entry.value, entry.attributes, isTerm = true)
                }
                is Junk -> {
                    if (errors == null) errors = ArrayList()
                    val why = entry.annotations.firstOrNull()?.message ?: "Syntax error"
                    errors.add(FluentError(FluentError.Kind.SYNTAX, "$why in: ${entry.content.trimEnd()}"))
                }
                else -> {}
            }
        }
        version++
        return errors ?: emptyList()
    }

    /** A formatter of its own, for formatting from another thread or re-entrantly. */
    public fun newFormatter(): FluentFormatter = FluentFormatter(this)

    internal inline fun <T> withFormatter(block: (FluentFormatter) -> T): T {
        val f = shared?.takeIf { !it.busy } ?: FluentFormatter(this).also { if (shared == null) shared = it }
        f.busy = true
        try {
            return block(f)
        } finally {
            f.busy = false
        }
    }

    /** Formats the value of message [id]; `null` when there is no such message or it has no value. */
    public fun format(id: String, args: FluentArgs? = null, errors: MutableList<FluentError>? = null): String? {
        val msg = messages[id]?.value ?: return null
        return withFormatter { it.format(msg, args, errors) }
    }

    /** Appends the value of message [id] to [out]. Returns false when there is no such message or value. */
    public fun formatTo(
        out: StringBuilder,
        id: String,
        args: FluentArgs? = null,
        errors: MutableList<FluentError>? = null,
    ): Boolean {
        val msg = messages[id]?.value ?: return false
        withFormatter { it.formatTo(out, msg, args, errors) }
        return true
    }

    /** Formats a pattern from [getMessage] (a value or an attribute). */
    public fun format(pattern: FluentPattern, args: FluentArgs? = null, errors: MutableList<FluentError>? = null): String =
        withFormatter { it.format(pattern, args, errors) }

    /** Appends a pattern from [getMessage] (a value or an attribute) to [out]. */
    public fun formatTo(
        out: StringBuilder,
        pattern: FluentPattern,
        args: FluentArgs? = null,
        errors: MutableList<FluentError>? = null,
    ): Unit = withFormatter { it.formatTo(out, pattern, args, errors) }

    /** Appends the value of message [id] to any [Appendable]. Returns false when there is no such message or value. */
    public fun formatTo(
        out: Appendable,
        id: String,
        args: FluentArgs? = null,
        errors: MutableList<FluentError>? = null,
    ): Boolean {
        val msg = messages[id]?.value ?: return false
        withFormatter { it.formatTo(out, msg, args, errors) }
        return true
    }

    /** Appends a pattern from [getMessage] (a value or an attribute) to any [Appendable]. */
    public fun formatTo(
        out: Appendable,
        pattern: FluentPattern,
        args: FluentArgs? = null,
        errors: MutableList<FluentError>? = null,
    ): Unit = withFormatter { it.formatTo(out, pattern, args, errors) }

    // ---- compilation ---------------------------------------------------------------------------------------

    private fun compileEntry(id: String, value: Pattern?, attributes: List<Attribute>, isTerm: Boolean): CMessage {
        val attrNames = Array(attributes.size) { attributes[it].id.name }
        val attrPatterns = Array(attributes.size) { compilePattern(attributes[it].value) }
        return CMessage(id, value?.let { compilePattern(it) }, attrNames, attrPatterns, isTerm, this)
    }

    private fun compilePattern(pattern: Pattern): FluentPattern {
        val elements = pattern.elements
        if (elements.size == 1 && elements[0] is TextElement) {
            return FluentPattern(arrayOf((elements[0] as TextElement).value), this)
        }
        val out = arrayOfNulls<Any>(elements.size)
        for (i in elements.indices) {
            out[i] = when (val e = elements[i]) {
                is TextElement -> e.value
                is Placeable -> compileExpression(e.expression)
            }
        }
        @Suppress("UNCHECKED_CAST")
        return FluentPattern(out as Array<Any>, this)
    }

    private fun compileExpression(e: Expression): CExpr = when (e) {
        is SelectExpression -> compileSelect(e)
        is InlineExpression -> compileInline(e)
    }

    private fun compileInline(e: InlineExpression): CExpr = when (e) {
        is StringLiteral -> CStr(e.parsed)
        is NumberLiteral -> numberLiteral(e)
        is VariableReference -> CVar(e.id.name)
        is MessageReference -> CMsgRef(this, e.id.name, e.attribute?.name)
        is TermReference -> CTermRef(this, e.id.name, e.attribute?.name, e.arguments?.let { termArgs(it) })
        is FunctionReference -> compileCall(e)
        is Placeable -> compileExpression(e.expression)
    }

    private fun numberLiteral(e: NumberLiteral): CNum {
        val precision = e.precision
        val options = if (precision == 0) {
            FluentNumberOptions.DEFAULT
        } else {
            FluentNumberOptions(minimumFractionDigits = precision)
        }
        return if (precision == 0) {
            val l = e.value.toLongOrNull()
            if (l != null) CNum(l, l.toDouble(), true, options) else CNum(0, e.value.toDouble(), false, options)
        } else {
            CNum(0, e.value.toDouble(), false, options)
        }
    }

    private fun literalValue(e: InlineExpression): Any = when (e) {
        is StringLiteral -> e.parsed
        is NumberLiteral -> e.value.toDouble()
        else -> error("not a literal")
    }

    private fun named(args: CallArguments): NamedArgs {
        if (args.named.isEmpty()) return NamedArgs.EMPTY
        return NamedArgs(
            Array(args.named.size) { args.named[it].name.name },
            Array(args.named.size) { literalValue(args.named[it].value) },
        )
    }

    private fun termArgs(args: CallArguments): FluentArgs {
        // Terms see only their named arguments, which are literals: build them once.
        val result = FluentArgs(maxOf(1, args.named.size))
        for (a in args.named) {
            when (val v = a.value) {
                is StringLiteral -> result[a.name.name] = v.parsed
                is NumberLiteral -> {
                    val n = numberLiteral(v)
                    if (n.isLong) result.setNumber(a.name.name, n.long, n.options)
                    else result.setNumber(a.name.name, n.double, n.options)
                }
            }
        }
        return result
    }

    private fun compileCall(e: FunctionReference): CExpr {
        val name = e.id.name
        val positional = Array(e.arguments.positional.size) { compileInline(e.arguments.positional[it]) }
        val named = named(e.arguments)
        if (name == "NUMBER" && functions["NUMBER"] === BuiltinFunctions.NUMBER && positional.size == 1) {
            return CNumberCall(positional[0], FluentNumberOptions.fromNamed { named.get(it) })
        }
        return CCall(this, name, positional, named)
    }

    private fun compileSelect(e: SelectExpression): CSelect {
        val selector = compileInline(e.selector)
        val keys = Array(e.variants.size) { i ->
            when (val k = e.variants[i].key) {
                is VariantKey.Name -> CKey(false, k.identifier.name, 0.0, PluralCategory.of(k.identifier.name))
                is VariantKey.Number -> CKey(true, k.literal.value, k.literal.value.toDouble(), null)
            }
        }
        val values = Array(e.variants.size) { compilePattern(e.variants[it].value) }
        val default = e.variants.indexOfFirst { it.default }
        return CSelect(selector, keys, values, default)
    }
}

/** A compiled message: its value and attributes, ready to format. */
public class FluentMessage internal constructor(internal val message: CMessage) {
    public val id: String get() = message.id

    /** The value, or `null` for a message that only has attributes. */
    public val value: FluentPattern? get() = message.value

    public val attributeNames: List<String> get() = message.attrNames.asList()

    public fun attribute(name: String): FluentPattern? = message.attribute(name)
}

/** A compiled pattern: a message value or attribute. */
public class FluentPattern internal constructor(
    internal val elements: Array<Any>,
    internal val bundle: FluentBundle,
) {
    /** The whole text when the pattern is plain text with no placeables, else `null`. */
    internal val plain: String? = if (elements.size == 1 && elements[0] is String) elements[0] as String else null

    /** Whether the pattern is plain text, so formatting it is a copy. */
    public val isPlainText: Boolean get() = plain != null
}

internal class CMessage(
    val id: String,
    val value: FluentPattern?,
    val attrNames: Array<String>,
    val attrPatterns: Array<FluentPattern>,
    val isTerm: Boolean,
    bundle: FluentBundle,
) {
    val handle = FluentMessage(this)

    fun attribute(name: String): FluentPattern? {
        for (i in attrNames.indices) if (attrNames[i] == name) return attrPatterns[i]
        return null
    }
}

internal sealed class CExpr

internal class CStr(val value: String) : CExpr()

internal class CNum(val long: Long, val double: Double, val isLong: Boolean, val options: FluentNumberOptions) : CExpr()

internal class CVar(val name: String) : CExpr() {
    val fallback = "{$$name}"
}

internal class CMsgRef(val bundle: FluentBundle, val id: String, val attr: String?) : CExpr() {
    val fallback = if (attr == null) "{$id}" else "{$id.$attr}"
    private var cachedVersion = -1
    private var cached: CMessage? = null

    fun message(): CMessage? {
        if (cachedVersion != bundle.version) {
            cached = bundle.messages[id]
            cachedVersion = bundle.version
        }
        return cached
    }
}

internal class CTermRef(val bundle: FluentBundle, val id: String, val attr: String?, val args: FluentArgs?) : CExpr() {
    val fallback = if (attr == null) "{-$id}" else "{-$id.$attr}"
    private var cachedVersion = -1
    private var cached: CMessage? = null

    fun term(): CMessage? {
        if (cachedVersion != bundle.version) {
            cached = bundle.terms[id]
            cachedVersion = bundle.version
        }
        return cached
    }
}

internal class CCall(val bundle: FluentBundle, val name: String, val positional: Array<CExpr>, val named: NamedArgs) :
    CExpr() {
    val fallback = "{$name()}"
    val function: FluentFunction? = bundle.functions[name]
}

/** The built-in NUMBER() with literal options compiled once. */
internal class CNumberCall(val argument: CExpr, val options: FluentNumberOptions) : CExpr() {
    // One-entry cache of options merged with a number argument's own options.
    var lastInput: FluentNumberOptions? = null
    var lastMerged: FluentNumberOptions? = null

    fun merged(input: FluentNumberOptions): FluentNumberOptions {
        if (input === FluentNumberOptions.DEFAULT) return options
        if (input === lastInput) return lastMerged!!
        val m = input.merge(options)
        lastInput = input
        lastMerged = m
        return m
    }
}

internal class CKey(val isNumber: Boolean, val text: String, val number: Double, val category: PluralCategory?)

internal class CSelect(
    val selector: CExpr,
    val keys: Array<CKey>,
    val values: Array<FluentPattern>,
    val defaultIndex: Int,
) : CExpr()
