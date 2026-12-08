package com.isycat.fluent.syntax

/**
 * The variables (`$name`) this pattern uses directly: in placeables, selectors, every variant, function
 * arguments and term arguments, in order of first use. Variables of referenced messages are not included:
 * they belong to those messages.
 */
public fun Pattern.variableNames(): Set<String> {
    val out = LinkedHashSet<String>()
    collectVariables(this, out)
    return out
}

/** The variables used by the value and every attribute of this message or term, in order of first use. */
public fun NamedEntry.variableNames(): Set<String> {
    val out = LinkedHashSet<String>()
    value?.let { collectVariables(it, out) }
    for (a in attributes) collectVariables(a.value, out)
    return out
}

private fun collectVariables(p: Pattern, out: MutableSet<String>) {
    for (e in p.elements) if (e is Placeable) collectVariables(e.expression, out)
}

private fun collectVariables(e: Expression, out: MutableSet<String>) {
    when (e) {
        is VariableReference -> out.add(e.id.name)
        is Placeable -> collectVariables(e.expression, out)
        is SelectExpression -> {
            collectVariables(e.selector, out)
            for (v in e.variants) collectVariables(v.value, out)
        }
        is FunctionReference -> for (a in e.arguments.positional) collectVariables(a, out)
        is TermReference -> e.arguments?.positional?.forEach { collectVariables(it, out) }
        is MessageReference, is Literal -> {}
    }
}
