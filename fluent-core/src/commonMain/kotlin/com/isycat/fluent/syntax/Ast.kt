package com.isycat.fluent.syntax

/**
 * The Fluent 1.0 syntax tree, as produced by [FluentParser]. Shapes follow the reference AST of the Fluent
 * specification (https://github.com/projectfluent/fluent/blob/master/spec/fluent.ebnf).
 *
 * Nodes are plain immutable values. The runtime never walks this tree while formatting: a
 * [com.isycat.fluent.FluentBundle] compiles it once into its own resolved form.
 */
public sealed class SyntaxNode

/** A whole `.ftl` file. */
public class Resource(public val body: List<Entry>) : SyntaxNode() {
    /** Every [Junk] entry: the parts of the source that failed to parse. */
    public val junk: List<Junk> get() = body.filterIsInstance<Junk>()
}

/** A top-level item of a [Resource]. */
public sealed class Entry : SyntaxNode() {
    /** Start and end offsets of this entry in the parsed source, or `null` when the node was built by hand. */
    public var span: Span? = null
        internal set
}

/** A message or a term: an entry with an id, an optional value and attributes. */
public sealed class NamedEntry : Entry() {
    public abstract val id: Identifier
    public abstract val value: Pattern?
    public abstract val attributes: List<Attribute>
    public abstract val comment: Comment?

    /** The attribute called [name], or `null`. */
    public fun attribute(name: String): Attribute? = attributes.firstOrNull { it.id.name == name }
}

public class Message(
    override val id: Identifier,
    override val value: Pattern?,
    override val attributes: List<Attribute> = emptyList(),
    override val comment: Comment? = null,
) : NamedEntry()

/** A term (`-brand-name = ...`). Terms are private to the localization and always have a value. */
public class Term(
    override val id: Identifier,
    override val value: Pattern,
    override val attributes: List<Attribute> = emptyList(),
    override val comment: Comment? = null,
) : NamedEntry()

/** A `#`, `##` or `###` comment. */
public sealed class BaseComment : Entry() {
    public abstract val content: String
}

public class Comment(override val content: String) : BaseComment()

public class GroupComment(override val content: String) : BaseComment()

public class ResourceComment(override val content: String) : BaseComment()

/** Source text that could not be parsed, with what was wrong in [annotations]. */
public class Junk(public val content: String, public val annotations: List<Annotation>) : Entry()

/** A parse error inside a [Junk] entry. */
public class Annotation(
    public val code: String,
    public val arguments: List<String>,
    public val message: String,
    public val span: Span,
)

public class Span(public val start: Int, public val end: Int) {
    override fun toString(): String = "$start..$end"
}

public class Attribute(public val id: Identifier, public val value: Pattern) : SyntaxNode()

public class Pattern(public val elements: List<PatternElement>) : SyntaxNode()

public sealed class PatternElement : SyntaxNode()

public class TextElement(public val value: String) : PatternElement()

/** `{ expression }`. A placeable nested directly in another placeable is itself the inner expression. */
public class Placeable(public val expression: Expression) : PatternElement(), InlineExpression

/** Anything that can stand inside `{ }`. A nested [Placeable] is an expression too. */
public sealed interface Expression

public sealed interface InlineExpression : Expression

public sealed class Literal : SyntaxNode(), InlineExpression {
    /** The literal as written in the source, escapes included for strings. */
    public abstract val value: String
}

/** A quoted string literal. [value] keeps escape sequences as written; [parsed] resolves them. */
public class StringLiteral(override val value: String) : Literal() {
    public val parsed: String by lazy { unescape(value) }

    internal companion object {
        fun unescape(raw: String): String {
            if (raw.indexOf('\\') < 0) return raw
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c != '\\') {
                    out.append(c)
                    i++
                    continue
                }
                val kind = raw[i + 1]
                when (kind) {
                    '\\', '"' -> {
                        out.append(kind)
                        i += 2
                    }
                    'u', 'U' -> {
                        val digits = if (kind == 'u') 4 else 6
                        val code = raw.substring(i + 2, i + 2 + digits).toInt(16)
                        appendCodePoint(out, code)
                        i += 2 + digits
                    }
                    else -> {
                        out.append(kind)
                        i += 2
                    }
                }
            }
            return out.toString()
        }

        private fun appendCodePoint(out: StringBuilder, code: Int) {
            when {
                code > 0x10FFFF || code in 0xD800..0xDFFF -> out.append('�')
                code < 0x10000 -> out.append(code.toChar())
                else -> {
                    val v = code - 0x10000
                    out.append((0xD800 + (v shr 10)).toChar())
                    out.append((0xDC00 + (v and 0x3FF)).toChar())
                }
            }
        }
    }
}

/** A number literal, kept as written (`-1.50`). */
public class NumberLiteral(override val value: String) : Literal() {
    /** Number of digits after the decimal point as written; it decides plural operands and formatting. */
    public val precision: Int get() = value.indexOf('.').let { if (it < 0) 0 else value.length - it - 1 }
}

public class MessageReference(public val id: Identifier, public val attribute: Identifier? = null) :
    SyntaxNode(), InlineExpression

public class TermReference(
    public val id: Identifier,
    public val attribute: Identifier? = null,
    public val arguments: CallArguments? = null,
) : SyntaxNode(), InlineExpression

public class VariableReference(public val id: Identifier) : SyntaxNode(), InlineExpression

public class FunctionReference(public val id: Identifier, public val arguments: CallArguments) :
    SyntaxNode(), InlineExpression

public class SelectExpression(public val selector: InlineExpression, public val variants: List<Variant>) :
    SyntaxNode(), Expression {
    public val defaultVariant: Variant get() = variants.first { it.default }
}

public class CallArguments(
    public val positional: List<InlineExpression> = emptyList(),
    public val named: List<NamedArgument> = emptyList(),
) : SyntaxNode()

public class NamedArgument(public val name: Identifier, public val value: Literal) : SyntaxNode()

/** A variant of a [SelectExpression]. Its key is an [Identifier] or a [NumberLiteral]. */
public class Variant(public val key: VariantKey, public val value: Pattern, public val default: Boolean) :
    SyntaxNode()

public sealed interface VariantKey {
    public data class Name(val identifier: Identifier) : VariantKey

    public data class Number(val literal: NumberLiteral) : VariantKey

    /** The key as written in the source. */
    public val text: String
        get() = when (this) {
            is Name -> identifier.name
            is Number -> literal.value
        }
}

public data class Identifier(val name: String)
