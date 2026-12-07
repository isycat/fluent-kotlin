package com.isycat.fluent.syntax

/**
 * A Fluent 1.0 parser. It produces the reference AST of the specification, recovering from errors by
 * turning the broken entry into [Junk] and carrying on at the next line that looks like an entry start.
 *
 * Parsing is a one-off cost: load or bake a resource once, then format from the compiled bundle.
 */
public class FluentParser(
    /** When false, [Junk] entries carry no annotations (cheaper; the runtime does not need them). */
    private val withAnnotations: Boolean = true,
) {
    public fun parse(source: String): Resource = ParserState(source, withAnnotations).resource()

    public companion object {
        private val default = FluentParser()

        /** Parses [source] with a shared default parser. */
        public fun parseResource(source: String): Resource = default.parse(source)
    }
}

/** A syntax error. Caught inside the parser and stored as a Junk [Annotation]. */
internal class ParseError(val code: String, val args: List<String>, val position: Int) : Exception() {
    override val message: String get() = errorMessage(code, args)
}

private const val EOF = -1
private const val EOL = '\n'.code

internal fun errorMessage(code: String, args: List<String>): String {
    fun a(i: Int) = args.getOrElse(i) { "" }
    return when (code) {
        "E0001" -> "Generic error"
        "E0002" -> "Expected an entry start"
        "E0003" -> "Expected token: \"${a(0)}\""
        "E0004" -> "Expected a character from range: \"${a(0)}\""
        "E0005" -> "Expected message \"${a(0)}\" to have a value or attributes"
        "E0006" -> "Expected term \"-${a(0)}\" to have a value"
        "E0007" -> "Keyword cannot end with a whitespace"
        "E0008" -> "The callee has to be an upper-case identifier or a term"
        "E0009" -> "The argument name has to be a simple identifier"
        "E0010" -> "Expected one of the variants to be marked as default (*)"
        "E0011" -> "Expected at least one variant after \"->\""
        "E0012" -> "Expected value"
        "E0013" -> "Expected variant key"
        "E0014" -> "Expected literal"
        "E0015" -> "Only one variant can be marked as default (*)"
        "E0016" -> "Message references cannot be used as selectors"
        "E0017" -> "Terms cannot be used as selectors"
        "E0018" -> "Attributes of messages cannot be used as selectors"
        "E0019" -> "Attributes of terms cannot be used as placeables"
        "E0020" -> "Unterminated string expression"
        "E0021" -> "Positional arguments must not follow named arguments"
        "E0022" -> "Named arguments must be unique"
        "E0024" -> "Cannot access variants of a message."
        "E0025" -> "Unknown escape sequence: \\${a(0)}."
        "E0026" -> "Invalid Unicode escape sequence: ${a(0)}."
        "E0027" -> "Unbalanced closing brace in TextElement."
        "E0028" -> "Expected an inline expression"
        "E0029" -> "Expected simple expression as selector"
        else -> code
    }
}

/** Intermediate pattern element for indentation, removed by [ParserState.dedent]. */
private class Indent(val value: String, val start: Int, val end: Int)

private class ParserState(private val src: String, private val withAnnotations: Boolean) {
    var index = 0
    var peekOffset = 0

    // ---- stream -------------------------------------------------------------------------------------------

    /** The character at [offset], with CRLF read as a single LF. */
    fun charAt(offset: Int): Int {
        if (offset >= src.length) return EOF
        val c = src[offset]
        if (c == '\r' && offset + 1 < src.length && src[offset + 1] == '\n') return EOL
        return c.code
    }

    /** Width of the character at [offset]: 2 for CRLF, else 1. */
    fun width(offset: Int): Int =
        if (offset < src.length && src[offset] == '\r' && offset + 1 < src.length && src[offset + 1] == '\n') 2 else 1

    val current: Int get() = charAt(index)
    val currentPeek: Int get() = charAt(index + peekOffset)

    fun next(): Int {
        peekOffset = 0
        if (index < src.length) index += width(index)
        return current
    }

    fun peek(): Int {
        val at = index + peekOffset
        if (at < src.length) peekOffset += width(at)
        return currentPeek
    }

    fun resetPeek(offset: Int = 0) {
        peekOffset = offset
    }

    fun skipToPeek() {
        index += peekOffset
        peekOffset = 0
    }

    fun peekBlankInline(): Int {
        val start = index + peekOffset
        while (currentPeek == ' '.code) peek()
        return index + peekOffset - start
    }

    fun skipBlankInline(): Int {
        val n = peekBlankInline()
        skipToPeek()
        return n
    }

    /** Peeks blank lines; returns the number of line ends seen. */
    fun peekBlankBlock(): Int {
        var lines = 0
        while (true) {
            val lineStart = peekOffset
            peekBlankInline()
            if (currentPeek == EOL) {
                lines++
                peek()
                continue
            }
            if (currentPeek == EOF) return lines
            resetPeek(lineStart)
            return lines
        }
    }

    fun skipBlankBlock(): Int {
        val n = peekBlankBlock()
        skipToPeek()
        return n
    }

    fun peekBlank() {
        while (currentPeek == ' '.code || currentPeek == EOL) peek()
    }

    fun skipBlank() {
        peekBlank()
        skipToPeek()
    }

    fun error(code: String, vararg args: String): Nothing = throw ParseError(code, args.toList(), index)

    fun expectChar(c: Char) {
        if (current == c.code) {
            next()
            return
        }
        error("E0003", c.toString())
    }

    fun expectLineEnd() {
        if (current == EOF) return
        if (current == EOL) {
            next()
            return
        }
        error("E0003", "␤")
    }

    private fun isIdStart(c: Int) = c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code
    private fun isDigit(c: Int) = c in '0'.code..'9'.code
    private fun isIdChar(c: Int) = isIdStart(c) || isDigit(c) || c == '_'.code || c == '-'.code
    private fun isHex(c: Int) = isDigit(c) || c in 'a'.code..'f'.code || c in 'A'.code..'F'.code

    fun isNumberStart(): Boolean {
        val c = if (current == '-'.code) peek() else current
        resetPeek()
        return isDigit(c)
    }

    fun isCharPatternContinuation(c: Int): Boolean =
        c != EOF && c != '}'.code && c != '.'.code && c != '['.code && c != '*'.code

    fun isValueStart(): Boolean {
        val c = currentPeek
        return c != EOL && c != EOF
    }

    fun isValueContinuation(): Boolean {
        val column1 = peekOffset
        peekBlankInline()
        if (currentPeek == '{'.code) {
            resetPeek(column1)
            return true
        }
        if (peekOffset - column1 == 0) return false
        if (isCharPatternContinuation(currentPeek)) {
            resetPeek(column1)
            return true
        }
        return false
    }

    fun isNextLineComment(level: Int): Boolean {
        if (current != EOL) return false
        var i = 0
        while (i <= level || (level == -1 && i < 3)) {
            if (peek() != '#'.code) {
                if (i <= level && level != -1) {
                    resetPeek()
                    return false
                }
                break
            }
            i++
        }
        val c = peek()
        if (c == ' '.code || c == EOL) {
            resetPeek()
            return true
        }
        resetPeek()
        return false
    }

    fun isVariantStart(): Boolean {
        val currentPeekOffset = peekOffset
        if (currentPeek == '*'.code) peek()
        if (currentPeek == '['.code) {
            resetPeek(currentPeekOffset)
            return true
        }
        resetPeek(currentPeekOffset)
        return false
    }

    fun skipToNextEntryStart(junkStart: Int) {
        val lastNewline = src.lastIndexOf('\n', index)
        if (junkStart < lastNewline) {
            // The newline is after the junk start: rewinding there cannot resume at the same broken entry.
            index = lastNewline
            peekOffset = 0
        }
        while (current != EOF) {
            if (current != EOL) {
                next()
                continue
            }
            val first = next()
            if (isIdStart(first) || first == '-'.code || first == '#'.code) break
        }
    }

    // ---- grammar -------------------------------------------------------------------------------------------

    fun resource(): Resource {
        skipBlankBlock()
        val entries = ArrayList<Entry>()
        var lastComment: Comment? = null
        while (current != EOF) {
            val entry = entryOrJunk()
            val blankLines = skipBlankBlock()
            // A comment directly followed by a message or term belongs to it; only attach it once the
            // following entry parsed, so a comment before junk stays standalone.
            if (entry is Comment && blankLines == 0 && current != EOF) {
                lastComment = entry
                continue
            }
            var e = entry
            if (lastComment != null) {
                if (entry is Message || entry is Term) {
                    e = withComment(entry, lastComment)
                } else {
                    entries.add(lastComment)
                }
                lastComment = null
            }
            entries.add(e)
        }
        return Resource(entries)
    }

    private fun withComment(entry: NamedEntry, comment: Comment): Entry {
        val result = when (entry) {
            is Message -> Message(entry.id, entry.value, entry.attributes, comment)
            is Term -> Term(entry.id, entry.value, entry.attributes, comment)
        }
        result.span = Span(comment.span!!.start, entry.span!!.end)
        return result
    }

    fun entryOrJunk(): Entry {
        val start = index
        try {
            val entry = entry()
            expectLineEnd()
            entry.span = Span(start, index)
            return entry
        } catch (e: ParseError) {
            var errorIndex = index
            skipToNextEntryStart(start)
            val nextEntryStart = index
            if (nextEntryStart < errorIndex) errorIndex = nextEntryStart
            val annotations = if (withAnnotations) {
                listOf(Annotation(e.code, e.args, e.message, Span(errorIndex, errorIndex)))
            } else {
                emptyList()
            }
            val junk = Junk(src.substring(start, nextEntryStart), annotations)
            junk.span = Span(start, nextEntryStart)
            return junk
        }
    }

    fun entry(): Entry {
        val c = current
        if (c == '#'.code) return comment()
        if (c == '-'.code) return term()
        if (isIdStart(c)) return message()
        error("E0002")
    }

    fun comment(): Entry {
        // -1: unknown yet, 0: comment, 1: group comment, 2: resource comment.
        var level = -1
        val content = StringBuilder()
        while (true) {
            var i = -1
            while (current == '#'.code && i < (if (level == -1) 2 else level)) {
                next()
                i++
            }
            if (level == -1) level = i
            if (current != EOL) {
                expectChar(' ')
                val start = index
                while (current != EOL && current != EOF) next()
                content.append(src, start, index)
            }
            if (isNextLineComment(level)) {
                content.append('\n')
                next()
            } else {
                break
            }
        }
        val text = content.toString()
        return when (level) {
            0 -> Comment(text)
            1 -> GroupComment(text)
            else -> ResourceComment(text)
        }
    }

    fun message(): Message {
        val id = identifier()
        skipBlankInline()
        expectChar('=')
        val value = maybePattern()
        val attrs = attributes()
        if (value == null && attrs.isEmpty()) error("E0005", id.name)
        return Message(id, value, attrs)
    }

    fun term(): Term {
        expectChar('-')
        val id = identifier()
        skipBlankInline()
        expectChar('=')
        val value = maybePattern() ?: error("E0006", id.name)
        return Term(id, value, attributes())
    }

    fun attribute(): Attribute {
        expectChar('.')
        val key = identifier()
        skipBlankInline()
        expectChar('=')
        val value = maybePattern() ?: error("E0012")
        return Attribute(key, value)
    }

    fun attributes(): List<Attribute> {
        var attrs: ArrayList<Attribute>? = null
        while (true) {
            val before = index
            peekBlank()
            if (currentPeek == '.'.code) {
                skipToPeek()
                // As in the reference grammar, a broken attribute ends the entry before it; the attribute's
                // lines then become junk of their own.
                val attr = try {
                    attribute()
                } catch (e: ParseError) {
                    index = before
                    peekOffset = 0
                    break
                }
                if (attrs == null) attrs = ArrayList()
                attrs.add(attr)
            } else {
                resetPeek()
                break
            }
        }
        return attrs ?: emptyList()
    }

    fun identifier(): Identifier {
        val start = index
        if (!isIdStart(current)) error("E0004", "a-zA-Z")
        next()
        while (isIdChar(current)) next()
        return Identifier(src.substring(start, index))
    }

    fun variantKey(): VariantKey {
        if (current == EOF) error("E0013")
        if (isNumberStart()) return VariantKey.Number(number())
        return VariantKey.Name(identifier())
    }

    fun variant(hasDefault: Boolean): Variant {
        var isDefault = false
        if (current == '*'.code) {
            if (hasDefault) error("E0015")
            next()
            isDefault = true
        }
        expectChar('[')
        skipBlank()
        val key = variantKey()
        skipBlank()
        expectChar(']')
        val value = maybePattern() ?: error("E0012")
        return Variant(key, value, isDefault)
    }

    fun variants(): List<Variant> {
        val variants = ArrayList<Variant>()
        var hasDefault = false
        skipBlank()
        while (isVariantStart()) {
            val v = variant(hasDefault)
            if (v.default) hasDefault = true
            variants.add(v)
            expectLineEnd()
            skipBlank()
        }
        if (variants.isEmpty()) error("E0011")
        if (!hasDefault) error("E0010")
        return variants
    }

    fun digits(): String {
        val start = index
        while (isDigit(current)) next()
        if (start == index) error("E0004", "0-9")
        return src.substring(start, index)
    }

    fun number(): NumberLiteral {
        val start = index
        if (current == '-'.code) next()
        digits()
        if (current == '.'.code) {
            next()
            digits()
        }
        return NumberLiteral(src.substring(start, index))
    }

    fun maybePattern(): Pattern? {
        peekBlankInline()
        if (isValueStart()) {
            skipToPeek()
            return pattern(false)
        }
        peekBlankBlock()
        if (isValueContinuation()) {
            skipToPeek()
            return pattern(true)
        }
        return null
    }

    fun pattern(isBlock: Boolean): Pattern {
        val elements = ArrayList<Any>()
        var commonIndent: Int
        if (isBlock) {
            // A block pattern starts on a new line: measure the first line's indent for dedentation.
            val blankStart = index
            val firstIndent = skipBlankInline()
            elements.add(Indent(" ".repeat(firstIndent), blankStart, index))
            commonIndent = firstIndent
        } else {
            commonIndent = Int.MAX_VALUE
        }
        loop@ while (true) {
            val c = current
            when {
                c == EOF -> break@loop
                c == EOL -> {
                    val blankStart = index
                    val blankLines = peekBlankBlock()
                    if (isValueContinuation()) {
                        skipToPeek()
                        val indent = skipBlankInline()
                        commonIndent = minOf(commonIndent, indent)
                        elements.add(Indent("\n".repeat(blankLines) + " ".repeat(indent), blankStart, index))
                        continue@loop
                    }
                    // A line end not followed by a pattern continuation ends the pattern.
                    resetPeek()
                    break@loop
                }
                c == '{'.code -> elements.add(placeable())
                c == '}'.code -> error("E0027")
                else -> elements.add(textElement())
            }
        }
        return Pattern(dedent(elements, commonIndent))
    }

    fun textElement(): TextElement {
        val start = index
        while (true) {
            val c = current
            if (c == EOF || c == '{'.code || c == '}'.code || c == EOL) break
            next()
        }
        return TextElement(src.substring(start, index))
    }

    fun dedent(elements: List<Any>, commonIndent: Int): List<PatternElement> {
        val trimmed = ArrayList<PatternElement>()
        for (element in elements) {
            if (element is Placeable) {
                trimmed.add(element)
                continue
            }
            val text = when (element) {
                is Indent -> {
                    val v = element.value
                    val cut = if (commonIndent == Int.MAX_VALUE) 0 else commonIndent
                    val stripped = v.substring(0, v.length - cut)
                    if (stripped.isEmpty()) continue
                    stripped
                }
                is TextElement -> element.value
                else -> error("E0001")
            }
            val prev = trimmed.lastOrNull()
            if (prev is TextElement) {
                trimmed[trimmed.size - 1] = TextElement(prev.value + text)
                continue
            }
            trimmed.add(TextElement(text))
        }
        // Trailing whitespace of a pattern is not part of it.
        val last = trimmed.lastOrNull()
        if (last is TextElement) {
            var end = last.value.length
            while (end > 0) {
                val ch = last.value[end - 1]
                if (ch == ' ' || ch == '\n') end-- else break
            }
            if (end == 0) {
                trimmed.removeAt(trimmed.size - 1)
            } else if (end != last.value.length) {
                trimmed[trimmed.size - 1] = TextElement(last.value.substring(0, end))
            }
        }
        return trimmed
    }

    fun placeable(): Placeable {
        expectChar('{')
        skipBlank()
        val expression = expression()
        skipBlank()
        expectChar('}')
        return Placeable(expression)
    }

    fun expression(): Expression {
        val selector = inlineExpression()
        skipBlank()
        if (current == '-'.code) {
            if (peek() != '>'.code) {
                resetPeek()
                return selector
            }
            when (selector) {
                is MessageReference -> if (selector.attribute == null) error("E0016") else error("E0018")
                is TermReference -> if (selector.attribute == null) error("E0017")
                is Placeable -> error("E0029")
                else -> {}
            }
            next()
            next()
            skipBlankInline()
            expectLineEnd()
            return SelectExpression(selector, variants())
        }
        if (selector is TermReference && selector.attribute != null) error("E0019")
        return selector
    }

    fun inlineExpression(): InlineExpression {
        val c = current
        if (c == '{'.code) return placeable()
        if (isNumberStart()) return number()
        if (c == '"'.code) return string()
        if (c == '$'.code) {
            next()
            return VariableReference(identifier())
        }
        if (c == '-'.code) {
            next()
            val id = identifier()
            var attr: Identifier? = null
            if (current == '.'.code) {
                next()
                attr = identifier()
            }
            var args: CallArguments? = null
            peekBlank()
            if (currentPeek == '('.code) {
                skipToPeek()
                args = callArguments()
            } else {
                resetPeek()
            }
            return TermReference(id, attr, args)
        }
        if (isIdStart(c)) {
            val id = identifier()
            peekBlank()
            if (currentPeek == '('.code) {
                if (!isFunctionName(id.name)) error("E0008")
                skipToPeek()
                return FunctionReference(id, callArguments())
            }
            resetPeek()
            var attr: Identifier? = null
            if (current == '.'.code) {
                next()
                attr = identifier()
            }
            return MessageReference(id, attr)
        }
        error("E0028")
    }

    private fun isFunctionName(name: String): Boolean {
        if (name.isEmpty() || name[0] !in 'A'..'Z') return false
        for (ch in name) if (ch !in 'A'..'Z' && ch !in '0'..'9' && ch != '_' && ch != '-') return false
        return true
    }

    fun callArgument(): Any {
        val exp = inlineExpression()
        skipBlank()
        if (current != ':'.code) return exp
        if (exp is MessageReference && exp.attribute == null) {
            next()
            skipBlank()
            return NamedArgument(exp.id, literal())
        }
        error("E0009")
    }

    fun callArguments(): CallArguments {
        val positional = ArrayList<InlineExpression>()
        val named = ArrayList<NamedArgument>()
        val names = HashSet<String>()
        expectChar('(')
        skipBlank()
        while (true) {
            if (current == ')'.code) break
            val arg = callArgument()
            if (arg is NamedArgument) {
                if (!names.add(arg.name.name)) error("E0022")
                named.add(arg)
            } else if (names.isNotEmpty()) {
                error("E0021")
            } else {
                positional.add(arg as InlineExpression)
            }
            skipBlank()
            if (current == ','.code) {
                next()
                skipBlank()
                continue
            }
            break
        }
        expectChar(')')
        return CallArguments(positional, named)
    }

    fun literal(): Literal {
        if (isNumberStart()) return number()
        if (current == '"'.code) return string()
        error("E0014")
    }

    fun string(): StringLiteral {
        expectChar('"')
        val value = StringBuilder()
        while (true) {
            val c = current
            if (c == '"'.code || c == EOL || c == EOF) break
            next()
            if (c == '\\'.code) value.append(escapeSequence()) else value.append(c.toChar())
        }
        if (current == EOL) error("E0020")
        expectChar('"')
        return StringLiteral(value.toString())
    }

    fun escapeSequence(): String {
        val c = current
        if (c == '\\'.code || c == '"'.code) {
            next()
            return "\\" + c.toChar()
        }
        if (c == 'u'.code) return unicodeEscape('u', 4)
        if (c == 'U'.code) return unicodeEscape('U', 6)
        error("E0025", if (c == EOF) "" else c.toChar().toString())
    }

    fun unicodeEscape(u: Char, digits: Int): String {
        next()
        val sequence = StringBuilder()
        repeat(digits) {
            val c = current
            if (!isHex(c)) error("E0026", "\\$u$sequence${if (c == EOF) "" else c.toChar().toString()}")
            sequence.append(c.toChar())
            next()
        }
        return "\\$u$sequence"
    }
}
