package com.isycat.fluent

import com.isycat.fluent.syntax.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Parses every fixture of the Fluent specification and compares with its reference AST. */
class ReferenceFixturesTest {
    private val dir = File(javaClass.getResource("/fixtures/messages.ftl")!!.toURI()).parentFile

    @Test
    fun everyFixtureMatchesTheReferenceAst() {
        val failures = ArrayList<String>()
        val fixtures = dir.listFiles { f -> f.name.endsWith(".ftl") }!!.sortedBy { it.name }
        assertTrue(fixtures.size > 30)
        for (ftl in fixtures) {
            val expected = MiniJson.parse(File(dir, ftl.name.removeSuffix(".ftl") + ".json").readText())
            val actual = toJson(FluentParser.parseResource(ftl.readText()))
            val diff = firstDifference(expected, actual, "")
            if (diff != null) failures += "${ftl.name}: $diff"
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }

    private fun firstDifference(e: Any?, a: Any?, path: String): String? {
        when {
            e is Map<*, *> && a is Map<*, *> -> {
                if (e["type"] == "Junk") {
                    return if (e["content"] == a["content"]) null else "$path junk ${e["content"]} != ${a["content"]}"
                }
                for (k in e.keys + a.keys) {
                    firstDifference(e[k], a[k], "$path.$k")?.let { return it }
                }
                return null
            }
            e is List<*> && a is List<*> -> {
                if (e.size != a.size) return "$path size ${e.size} != ${a.size}: expected ${e.map(::brief)} got ${a.map(::brief)}"
                for (i in e.indices) firstDifference(e[i], a[i], "$path[$i]")?.let { return it }
                return null
            }
            else -> return if (e == a) null else "$path: expected <$e> got <$a>"
        }
    }

    private fun brief(x: Any?): String = (x as? Map<*, *>)?.let { "${it["type"]}" } ?: x.toString()

    private fun toJson(node: Any?): Any? = when (node) {
        null -> null
        is Resource -> obj("Resource", "body" to node.body.map(::toJson))
        is Message -> obj(
            "Message", "id" to toJson(node.id), "value" to toJson(node.value),
            "attributes" to node.attributes.map(::toJson), "comment" to toJson(node.comment),
        )
        is Term -> obj(
            "Term", "id" to toJson(node.id), "value" to toJson(node.value),
            "attributes" to node.attributes.map(::toJson), "comment" to toJson(node.comment),
        )
        is Comment -> obj("Comment", "content" to node.content)
        is GroupComment -> obj("GroupComment", "content" to node.content)
        is ResourceComment -> obj("ResourceComment", "content" to node.content)
        is Junk -> obj("Junk", "annotations" to emptyList<Any>(), "content" to node.content)
        is Attribute -> obj("Attribute", "id" to toJson(node.id), "value" to toJson(node.value))
        is Pattern -> obj("Pattern", "elements" to node.elements.map(::toJson))
        is TextElement -> obj("TextElement", "value" to node.value)
        is Placeable -> obj("Placeable", "expression" to toJson(node.expression))
        is StringLiteral -> obj("StringLiteral", "value" to node.value)
        is NumberLiteral -> obj("NumberLiteral", "value" to node.value)
        is MessageReference -> obj("MessageReference", "id" to toJson(node.id), "attribute" to toJson(node.attribute))
        is TermReference -> obj(
            "TermReference", "id" to toJson(node.id), "attribute" to toJson(node.attribute),
            "arguments" to toJson(node.arguments),
        )
        is VariableReference -> obj("VariableReference", "id" to toJson(node.id))
        is FunctionReference -> obj("FunctionReference", "id" to toJson(node.id), "arguments" to toJson(node.arguments))
        is SelectExpression -> obj(
            "SelectExpression", "selector" to toJson(node.selector), "variants" to node.variants.map(::toJson),
        )
        is CallArguments -> obj(
            "CallArguments", "positional" to node.positional.map(::toJson), "named" to node.named.map(::toJson),
        )
        is NamedArgument -> obj("NamedArgument", "name" to toJson(node.name), "value" to toJson(node.value))
        is Variant -> obj(
            "Variant",
            "key" to when (val k = node.key) {
                is VariantKey.Name -> toJson(k.identifier)
                is VariantKey.Number -> toJson(k.literal)
            },
            "value" to toJson(node.value), "default" to node.default,
        )
        is Identifier -> obj("Identifier", "name" to node.name)
        else -> error("unknown node $node")
    }

    private fun obj(type: String, vararg fields: Pair<String, Any?>): Map<String, Any?> =
        linkedMapOf<String, Any?>("type" to type).apply { fields.forEach { put(it.first, it.second) } }
}
