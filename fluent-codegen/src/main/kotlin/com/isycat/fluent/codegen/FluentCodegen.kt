package com.isycat.fluent.codegen

import com.isycat.fluent.FluentBundle
import com.isycat.fluent.FluentError
import com.isycat.fluent.syntax.Expression
import com.isycat.fluent.syntax.FluentParser
import com.isycat.fluent.syntax.FunctionReference
import com.isycat.fluent.syntax.Identifier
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
import com.isycat.fluent.syntax.Variant
import com.isycat.fluent.syntax.VariableReference
import com.isycat.fluent.syntax.VariantKey
import com.isycat.fluent.PluralCategory

/** How generated accessors get their text. Both modes generate the same accessor signatures. */
public enum class FluentMode {
    /** One locale compiled into Kotlin code: no parsing or lookups at runtime, nothing to load. */
    BAKED,

    /** Accessors over a [com.isycat.fluent.FluentLocalization] that can load and switch locales at runtime. */
    LIVE,

    /**
     * One generated `interface` with a function per message, a compiled class per locale (`StringsEn`, `StringsDe`)
     * and a `StringsLive` class over a [com.isycat.fluent.FluentLocalization] (hot reload, user-supplied packs).
     * All implement the interface, so the language is swapped by swapping the instance.
     */
    SWAPPABLE,
}

/** One `.ftl` file. */
public class FluentSource(public val locale: String, public val name: String, public val text: String)

public class FluentCodegenConfig(
    public val packageName: String,
    public val objectName: String,
    public val mode: FluentMode,
    /** The locale whose messages define the accessors; in baked mode, the locale compiled in. */
    public val locale: String,
    public val useIsolating: Boolean = true,
    /** Live mode: embed every locale's sources in the generated code, so nothing has to be loaded from disk. */
    public val embedResources: Boolean = true,
    /** `public` or `internal`. */
    public val visibility: String = "public",
    /**
     * The locales to compile (and, in live mode, embed); `null` compiles every locale with sources. The
     * reference [locale] is always included. Naming a locale without sources fails the build.
     */
    public val locales: List<String>? = null,
)

public class FluentCodegenResult(
    /** Kotlin source files, by path relative to the source root. */
    public val files: Map<String, String>,
    public val warnings: List<String>,
)

public class FluentCodegenException(public val errors: List<String>) :
    RuntimeException("Fluent code generation failed:\n" + errors.joinToString("\n") { "  $it" })

/**
 * Generates a Kotlin object of typed accessors, one per message and attribute, from `.ftl` sources:
 *
 * ```
 * greet = Hello, { $name }!      ->   fun greet(name: Any): String / fun greet(out: StringBuilder, name: Any)
 * ```
 *
 * Variables used as numbers anywhere (selectors with plural or number keys, `NUMBER()` arguments) are
 * typed `Number`, the others `Any`. Builder variants with one number argument also get `Long` and `Double`
 * overloads, so calling them allocates nothing.
 */
public class FluentCodegen(private val config: FluentCodegenConfig) {
    private val errors = ArrayList<String>()
    private val warnings = ArrayList<String>()

    public fun generate(allSources: List<FluentSource>): FluentCodegenResult {
        val wanted = config.locales?.let { (listOf(config.locale) + it).toSet() }
        if (wanted != null) {
            val available = allSources.map { it.locale }.toSet()
            val missing = wanted.filter { it !in available }
            if (missing.isNotEmpty()) {
                throw FluentCodegenException(missing.map { "No .ftl files for locale $it (listed in locales)" })
            }
        }
        val sources = if (wanted == null) allSources else allSources.filter { it.locale in wanted }
        val byLocale = sources.groupBy { it.locale }
        val reference = byLocale[config.locale]
            ?: throw FluentCodegenException(listOf("No .ftl files for locale ${config.locale}"))
        val resources = byLocale.mapValues { (_, files) -> files.map { it to parse(it) } }
        if (errors.isNotEmpty()) throw FluentCodegenException(errors)

        val model = Model(config.locale, resources.getValue(config.locale).map { it.second })
        if (errors.isNotEmpty()) throw FluentCodegenException(errors)
        val numeric = HashSet<String>()
        for ((_, list) in resources) for ((_, r) in list) collectNumeric(r, numeric)

        if (config.mode != FluentMode.BAKED) checkTranslations(model, resources)
        if (config.mode == FluentMode.SWAPPABLE) {
            val files = generateSwappable(model, numeric, resources, byLocale)
            if (errors.isNotEmpty()) throw FluentCodegenException(errors)
            return FluentCodegenResult(files, warnings)
        }

        val accessors = buildAccessors(model, numeric)
        val code = when (config.mode) {
            FluentMode.BAKED -> BakedEmitter(config, model, numeric, errors, warnings).emit(accessors)
            FluentMode.LIVE -> emitLive(accessors, byLocale)
            FluentMode.SWAPPABLE -> error("unreachable")
        }
        if (errors.isNotEmpty()) throw FluentCodegenException(errors)
        val path = config.packageName.replace('.', '/').let { if (it.isEmpty()) "" else "$it/" } + config.objectName + ".kt"
        check(reference.isNotEmpty())
        return FluentCodegenResult(mapOf(path to code), warnings)
    }

    private fun path(name: String) =
        config.packageName.replace('.', '/').let { if (it.isEmpty()) "" else "$it/" } + name + ".kt"

    private fun generateSwappable(
        model: Model,
        numeric: Set<String>,
        resources: Map<String, List<Pair<FluentSource, Resource>>>,
        byLocale: Map<String, List<FluentSource>>,
    ): Map<String, String> {
        val iface = config.objectName
        val accessors = buildAccessors(model, numeric)
        val files = LinkedHashMap<String, String>()
        val referenceResources = resources.getValue(config.locale).map { it.second }
        val locales = listOf(config.locale) + byLocale.keys.filter { it != config.locale }.sorted()
        val classNames = HashSet<String>()
        val classByLocale = LinkedHashMap<String, String>()
        for (locale in locales) {
            val localeModel = if (locale == config.locale) model
            else Model(locale, referenceResources + resources.getValue(locale).map { it.second })
            val own = accessors.map { a ->
                val m = localeModel.messages[a.message.id.name]
                val usable = m != null && (if (a.attribute == null) m.value != null else m.attribute(a.attribute) != null)
                if (usable) Accessor(a.name, m, a.attribute, a.params) else a
            }
            val name = iface + locale.split('-', '_').filter { it.isNotEmpty() }
                .joinToString("") { it.lowercase().replaceFirstChar { c -> c.uppercase() } }
            if (!classNames.add(name)) errors += "Locales collide on the class name $name"
            classByLocale[locale] = name
            val cfg = FluentCodegenConfig(
                config.packageName, name, FluentMode.BAKED, locale, config.useIsolating, config.embedResources, config.visibility,
            )
            files[path(name)] = BakedEmitter(cfg, localeModel, numeric, errors, warnings, iface).emit(own)
        }
        files[path(iface)] = emitInterface(accessors, classByLocale)
        files[path(iface + "Live")] = emitLiveClass(accessors, byLocale, iface)
        return files
    }

    private fun emitInterface(accessors: List<Accessor>, classByLocale: Map<String, String>): String {
        val v = config.visibility
        val o = StringBuilder()
        header(o)
        o.appendLine("/**")
        o.appendLine(" * The messages of `${config.locale}` as functions. Implemented by one compiled class per locale and by a")
        o.appendLine(" * live class over `.ftl` files; swap the instance to switch language.")
        o.appendLine(" */")
        o.appendLine("$v interface ${config.objectName} {")
        o.appendLine("    /** The locale this instance formats in. */")
        o.appendLine("    $v val locale: String")
        for (a in accessors) {
            o.appendLine()
            doc(o, a)
            if (a.params.isEmpty()) {
                o.appendLine("    $v fun ${a.name}(): String")
                o.appendLine("    $v fun ${a.name}(out: StringBuilder)")
                continue
            }
            val sig = a.params.joinToString { "${it.kotlin}: ${if (it.numeric) "Number" else "Any"}" }
            o.appendLine("    $v fun ${a.name}($sig): String")
            for (types in builderVariants(a)) {
                val bsig = a.params.withIndex().joinToString { (i, p) -> "${p.kotlin}: ${types[i]}" }
                o.appendLine("    $v fun ${a.name}(out: StringBuilder, $bsig)")
            }
        }
        o.appendLine()
        val iface = config.objectName
        o.appendLine("    $v companion object {")
        o.appendLine("        /** The locales compiled into this build, the reference locale first. */")
        o.appendLine("        $v val locales: List<String> = listOf(${classByLocale.keys.joinToString { lit(it) }})")
        o.appendLine()
        o.appendLine("        /**")
        o.appendLine("         * A new instance of the compiled class for [locale], or `null` when it is not compiled in. Tries the")
        o.appendLine("         * whole tag, then shorter ones (`de-AT` finds `de`); case and `_` versus `-` do not matter. No")
        o.appendLine("         * reflection, so it works on every platform.")
        o.appendLine("         */")
        o.appendLine("        $v fun forLocale(locale: String): $iface? {")
        o.appendLine("            var tag = locale.replace('_', '-').lowercase()")
        o.appendLine("            while (true) {")
        o.appendLine("                when (tag) {")
        for ((locale, cls) in classByLocale) {
            o.appendLine("                    ${lit(locale.replace('_', '-').lowercase())} -> return $cls()")
        }
        o.appendLine("                }")
        o.appendLine("                val dash = tag.lastIndexOf('-')")
        o.appendLine("                if (dash < 0) return null")
        o.appendLine("                tag = tag.substring(0, dash)")
        o.appendLine("            }")
        o.appendLine("        }")
        o.appendLine("    }")
        o.appendLine()
        o.appendLine("    /** Message ids, for code that formats by id. */")
        o.appendLine("    $v object Ids {")
        val used = HashSet<String>()
        for (msg in accessors.map { it.message }.distinct()) {
            val name = unique(msg.id.name.uppercase().replace('-', '_'), used)
            o.appendLine("        $v const val $name: String = ${lit(msg.id.name)}")
        }
        o.appendLine("    }")
        o.appendLine("}")
        return o.toString()
    }

    private fun emitLiveClass(accessors: List<Accessor>, byLocale: Map<String, List<FluentSource>>, iface: String): String {
        val v = config.visibility
        val cls = iface + "Live"
        val o = StringBuilder()
        header(o)
        o.appendLine("import com.isycat.fluent.FluentArgs")
        o.appendLine("import com.isycat.fluent.FluentLocalization")
        o.appendLine("import com.isycat.fluent.FluentMessageHandle")
        o.appendLine("import com.isycat.fluent.FluentResourceLoader")
        o.appendLine()
        o.appendLine("/**")
        o.appendLine(" * [$iface] over a live [FluentLocalization]: load `.ftl` from anywhere, reload on change, supply packs at")
        o.appendLine(" * runtime. Builder variants reuse one argument holder: call them from one thread at a time.")
        o.appendLine(" */")
        o.appendLine("$v class $cls($v var localization: FluentLocalization) : $iface {")
        o.appendLine("    $v companion object {")
        o.appendLine("        $v const val DEFAULT_LOCALE: String = ${lit(config.locale)}")
        val locales = listOf(config.locale) + byLocale.keys.filter { it != config.locale }.sorted()
        o.appendLine("        /** Every locale with sources at build time. */")
        o.appendLine("        $v val availableLocales: List<String> = listOf(${locales.joinToString { lit(it) }})")
        if (config.embedResources) {
            o.appendLine("        /** Loads the `.ftl` sources embedded at build time. */")
            o.appendLine("        $v val resources: FluentResourceLoader = FluentResourceLoader { locale ->")
            o.appendLine("            when (locale) {")
            for (locale in locales) {
                o.appendLine("                ${lit(locale)} -> listOf(")
                for (f in byLocale.getValue(locale)) o.appendLine("                    ${chunked(f.text)},")
                o.appendLine("                )")
            }
            o.appendLine("                else -> null")
            o.appendLine("            }")
            o.appendLine("        }")
            o.appendLine("        /** The embedded sources, switchable at runtime through [localization]. */")
            o.appendLine("        $v fun embedded(locales: List<String> = listOf(DEFAULT_LOCALE)): $cls =")
            o.appendLine("            $cls(FluentLocalization(locales, resources" +
                (if (config.useIsolating) "" else ", useIsolating = false") + "))")
        }
        o.appendLine("    }")
        o.appendLine()
        o.appendLine("    override val locale: String get() = localization.locales.firstOrNull() ?: DEFAULT_LOCALE")
        o.appendLine()
        o.appendLine("    private var handlesFor: FluentLocalization = localization")
        o.appendLine("    private var handles = Handles(localization)")
        o.appendLine("    private fun h(): Handles {")
        o.appendLine("        if (handlesFor !== localization) {")
        o.appendLine("            handlesFor = localization")
        o.appendLine("            handles = Handles(localization)")
        o.appendLine("        }")
        o.appendLine("        return handles")
        o.appendLine("    }")
        val maxParams = accessors.maxOfOrNull { it.params.size } ?: 0
        o.appendLine("    private val args = FluentArgs(${maxOf(1, maxParams)})")
        o.appendLine()
        o.appendLine("    private class Handles(l: FluentLocalization) {")
        for (a in accessors) {
            val attr = if (a.attribute == null) "" else ", ${lit(a.attribute)}"
            o.appendLine("        val ${a.name}: FluentMessageHandle = l.message(${lit(a.message.id.name)}$attr)")
        }
        o.appendLine("    }")
        for (a in accessors) {
            o.appendLine()
            doc(o, a)
            val h = "h().${a.name}"
            if (a.params.isEmpty()) {
                o.appendLine("    $v override fun ${a.name}(): String = $h.format()")
                o.appendLine("    $v override fun ${a.name}(out: StringBuilder) {")
                o.appendLine("        $h.formatTo(out)")
                o.appendLine("    }")
                continue
            }
            val sig = a.params.joinToString { "${it.kotlin}: ${if (it.numeric) "Number" else "Any"}" }
            o.appendLine("    $v override fun ${a.name}($sig): String {")
            o.appendLine("        val a = FluentArgs(${a.params.size})")
            for (p in a.params) o.appendLine("        a[${lit(p.name)}] = ${p.kotlin}")
            o.appendLine("        return $h.format(a)")
            o.appendLine("    }")
            for (types in builderVariants(a)) {
                val bsig = a.params.withIndex().joinToString { (i, p) -> "${p.kotlin}: ${types[i]}" }
                o.appendLine("    $v override fun ${a.name}(out: StringBuilder, $bsig) {")
                o.appendLine("        val a = args.clear()")
                for (p in a.params) o.appendLine("        a[${lit(p.name)}] = ${p.kotlin}")
                o.appendLine("        $h.formatTo(out, a)")
                o.appendLine("    }")
            }
        }
        o.appendLine("}")
        return o.toString()
    }

    private fun parse(source: FluentSource): Resource {
        val r = FluentParser.parseResource(source.text)
        for (j in r.body.filterIsInstance<Junk>()) {
            val line = source.text.substring(0, j.span?.start ?: 0).count { it == '\n' } + 1
            val why = j.annotations.firstOrNull()?.message ?: "syntax error"
            errors += "${source.locale}/${source.name}:$line: $why"
        }
        return r
    }

    private fun checkTranslations(model: Model, resources: Map<String, List<Pair<FluentSource, Resource>>>) {
        for ((locale, list) in resources) {
            if (locale == config.locale) continue
            val ids = list.flatMap { (_, r) -> r.body.filterIsInstance<Message>().map { it.id.name } }.toSet()
            val missing = model.messages.keys.filter { it !in ids }
            if (missing.isNotEmpty()) {
                warnings += "$locale is missing ${missing.size} message(s), shown from fallback locales: " +
                    missing.take(10).joinToString() + if (missing.size > 10) ", ..." else ""
            }
        }
    }

    private fun buildAccessors(model: Model, numeric: Set<String>): List<Accessor> {
        val used = HashSet<String>(RESERVED)
        val result = ArrayList<Accessor>()
        for (msg in model.messages.values) {
            if (msg.value != null) {
                val name = unique(camel(msg.id.name), used)
                result += Accessor(name, msg, null, model.variables(msg.value!!, numeric))
            }
            for (attr in msg.attributes) {
                val name = unique(camel(msg.id.name + "-" + attr.id.name), used)
                result += Accessor(name, msg, attr.id.name, model.variables(attr.value, numeric))
            }
        }
        return result
    }

    private fun unique(base: String, used: MutableSet<String>): String {
        var name = base
        var n = 2
        while (!used.add(name)) name = base + n++
        return name
    }

    private fun emitLive(accessors: List<Accessor>, byLocale: Map<String, List<FluentSource>>): String {
        val v = config.visibility
        val o = StringBuilder()
        header(o)
        o.appendLine("import com.isycat.fluent.FluentArgs")
        o.appendLine("import com.isycat.fluent.FluentLocalization")
        o.appendLine("import com.isycat.fluent.FluentMessageHandle")
        o.appendLine("import com.isycat.fluent.FluentResourceLoader")
        o.appendLine()
        o.appendLine("/**")
        o.appendLine(" * Typed accessors for the messages of `${config.locale}`, over a live [FluentLocalization].")
        o.appendLine(" * Switch languages with `localization.setLocales(...)`. Builder variants reuse one argument holder:")
        o.appendLine(" * call them from one thread at a time.")
        o.appendLine(" */")
        o.appendLine("$v object ${config.objectName} {")
        o.appendLine("    $v const val DEFAULT_LOCALE: String = ${lit(config.locale)}")
        o.appendLine()
        val locales = listOf(config.locale) + byLocale.keys.filter { it != config.locale }.sorted()
        o.appendLine("    /** Every locale with sources at build time. */")
        o.appendLine("    $v val availableLocales: List<String> = listOf(${locales.joinToString { lit(it) }})")
        o.appendLine()
        if (config.embedResources) {
            o.appendLine("    /** Loads the `.ftl` sources embedded at build time. */")
            o.appendLine("    $v val resources: FluentResourceLoader = FluentResourceLoader { locale ->")
            o.appendLine("        when (locale) {")
            for (locale in locales) {
                val files = byLocale.getValue(locale)
                o.appendLine("            ${lit(locale)} -> listOf(")
                for (f in files) o.appendLine("                ${chunked(f.text)},")
                o.appendLine("            )")
            }
            o.appendLine("            else -> null")
            o.appendLine("        }")
            o.appendLine("    }")
            o.appendLine()
            o.appendLine("    /** The localization the accessors read. Replace it to load from elsewhere. */")
            o.appendLine("    $v var localization: FluentLocalization = FluentLocalization(listOf(DEFAULT_LOCALE), resources" +
                (if (config.useIsolating) "" else ", useIsolating = false") + ")")
        } else {
            o.appendLine("    /** The localization the accessors read. Set it before formatting. */")
            o.appendLine("    $v var localization: FluentLocalization = FluentLocalization(emptyList(), { null })")
        }
        o.appendLine("        set(value) {")
        o.appendLine("            field = value")
        o.appendLine("            handles = Handles(value)")
        o.appendLine("        }")
        o.appendLine()
        o.appendLine("    private var handles = Handles(localization)")
        val maxParams = accessors.maxOfOrNull { it.params.size } ?: 0
        o.appendLine("    private val args = FluentArgs(${maxOf(1, maxParams)})")
        o.appendLine()
        o.appendLine("    private class Handles(l: FluentLocalization) {")
        for (a in accessors) {
            val attr = if (a.attribute == null) "" else ", ${lit(a.attribute)}"
            o.appendLine("        val ${a.name}: FluentMessageHandle = l.message(${lit(a.message.id.name)}$attr)")
        }
        o.appendLine("    }")
        for (a in accessors) {
            o.appendLine()
            doc(o, a)
            val h = "handles.${a.name}"
            if (a.params.isEmpty()) {
                o.appendLine("    $v fun ${a.name}(): String = $h.format()")
                o.appendLine()
                o.appendLine("    $v fun ${a.name}(out: StringBuilder) {")
                o.appendLine("        $h.formatTo(out)")
                o.appendLine("    }")
                continue
            }
            val sig = a.params.joinToString { "${it.kotlin}: ${if (it.numeric) "Number" else "Any"}" }
            o.appendLine("    $v fun ${a.name}($sig): String {")
            o.appendLine("        val a = FluentArgs(${a.params.size})")
            for (p in a.params) o.appendLine("        a[${lit(p.name)}] = ${p.kotlin}")
            o.appendLine("        return $h.format(a)")
            o.appendLine("    }")
            val variants = builderVariants(a)
            for (types in variants) {
                o.appendLine()
                val bsig = a.params.withIndex().joinToString { (i, p) -> "${p.kotlin}: ${types[i]}" }
                o.appendLine("    $v fun ${a.name}(out: StringBuilder, $bsig) {")
                o.appendLine("        val a = args.clear()")
                for (p in a.params) o.appendLine("        a[${lit(p.name)}] = ${p.kotlin}")
                o.appendLine("        $h.formatTo(out, a)")
                o.appendLine("    }")
            }
        }
        ids(o, accessors)
        o.appendLine("}")
        return o.toString()
    }

    private fun header(o: StringBuilder) {
        o.appendLine("// Generated by fluent-kotlin from .ftl files. Do not edit.")
        o.appendLine("@file:Suppress(\"ktlint\", \"RedundantVisibilityModifier\", \"unused\", \"FunctionName\", \"LocalVariableName\")")
        o.appendLine()
        if (config.packageName.isNotEmpty()) {
            o.appendLine("package ${config.packageName}")
            o.appendLine()
        }
    }

    private fun doc(o: StringBuilder, a: Accessor) {
        val id = a.message.id.name + (a.attribute?.let { ".$it" } ?: "")
        o.appendLine("    /** `${id.replace("*/", "* /")}` */")
    }

    private fun ids(o: StringBuilder, accessors: List<Accessor>) {
        o.appendLine()
        o.appendLine("    /** Message ids, for code that formats by id. */")
        o.appendLine("    ${config.visibility} object Ids {")
        val used = HashSet<String>()
        for (msg in accessors.map { it.message }.distinct()) {
            val name = unique(msg.id.name.uppercase().replace('-', '_'), used)
            o.appendLine("        ${config.visibility} const val $name: String = ${lit(msg.id.name)}")
        }
        o.appendLine("    }")
    }

    internal companion object {
        val RESERVED = setOf("localization", "resources", "availableLocales", "Ids", "DEFAULT_LOCALE", "LOCALE", "locale")

        private val KEYWORDS = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is",
            "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof",
            "val", "var", "when", "while",
        )

        fun camel(id: String): String {
            val parts = id.split('-', '_').filter { it.isNotEmpty() }
            val s = parts.mapIndexed { i, p -> if (i == 0) p.replaceFirstChar { it.lowercase() } else p.replaceFirstChar { it.uppercase() } }
                .joinToString("")
            return if (s in KEYWORDS) "`$s`" else s
        }

        /** The builder overloads' parameter types: Number, plus Long and Double for one number argument. */
        fun builderVariants(a: Accessor): List<List<String>> {
            val base = a.params.map { if (it.numeric) "Number" else "Any" }
            val numericCount = a.params.count { it.numeric }
            if (numericCount != 1) return listOf(base)
            val idx = a.params.indexOfFirst { it.numeric }
            return listOf(base, base.toMutableList().also { it[idx] = "Long" }, base.toMutableList().also { it[idx] = "Double" })
        }

        fun lit(s: String): String {
            val b = StringBuilder("\"")
            for (c in s) {
                when {
                    c == '\\' -> b.append("\\\\")
                    c == '"' -> b.append("\\\"")
                    c == '$' -> b.append("\\$")
                    c == '\n' -> b.append("\\n")
                    c == '\r' -> b.append("\\r")
                    c == '\t' -> b.append("\\t")
                    c.code < 0x20 || c.code in 0x7F..0x9F || c in ' '..' ' || c in '⁦'..'⁩' ||
                        c.isSurrogate() || c == '﻿' -> b.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    else -> b.append(c)
                }
            }
            return b.append('"').toString()
        }

        /** A long string as a runtime concatenation of literals, under the JVM's constant size limit. */
        fun chunked(s: String): String {
            if (s.length <= 8000) return lit(s)
            return s.chunked(8000).joinToString(", ", "listOf(", ").joinToString(\"\")") { lit(it) }
        }

        fun collectNumeric(r: Resource, out: MutableSet<String>) {
            fun visitPattern(p: Pattern?) {
                p ?: return
                for (e in p.elements) if (e is Placeable) visitExpr(e.expression, out)
            }
            for (entry in r.body) {
                when (entry) {
                    is Message -> {
                        visitPattern(entry.value)
                        entry.attributes.forEach { visitPattern(it.value) }
                    }
                    is Term -> {
                        visitPattern(entry.value)
                        entry.attributes.forEach { visitPattern(it.value) }
                    }
                    else -> {}
                }
            }
        }

        private fun visitExpr(e: Expression, out: MutableSet<String>) {
            when (e) {
                is SelectExpression -> {
                    val sel = e.selector
                    // Number keys, or plural categories only (with more than `other`): a count.
                    val categories = e.variants.map { v ->
                        when (val k = v.key) {
                            is VariantKey.Number -> PluralCategory.ZERO
                            is VariantKey.Name -> PluralCategory.of(k.identifier.name)
                        }
                    }
                    val numericKeys = categories.all { it != null } && categories.any { it != PluralCategory.OTHER }
                    if (sel is VariableReference && numericKeys) out += sel.id.name
                    visitExpr(sel, out)
                    for (v in e.variants) for (el in v.value.elements) if (el is Placeable) visitExpr(el.expression, out)
                }
                is FunctionReference -> {
                    if (e.id.name == "NUMBER") (e.arguments.positional.firstOrNull() as? VariableReference)?.let { out += it.id.name }
                    e.arguments.positional.forEach { visitExpr(it, out) }
                }
                is Placeable -> visitExpr(e.expression, out)
                else -> {}
            }
        }
    }
}

/** A generated accessor: a message value or attribute. */
internal class Accessor(val name: String, val message: Message, val attribute: String?, val params: List<Param>) {
    val pattern: Pattern get() = if (attribute == null) message.value!! else message.attribute(attribute)!!.value
}

internal class Param(val name: String, val kotlin: String, val numeric: Boolean)

/** The messages and terms of the reference locale, with variable analysis. */
internal class Model(val locale: String, resources: List<Resource>) {
    val messages = LinkedHashMap<String, Message>()
    val terms = LinkedHashMap<String, Term>()
    val resources: List<Resource> = resources

    init {
        for (r in resources) for (e in r.body) {
            when (e) {
                is Message -> messages[e.id.name] = e
                is Term -> terms[e.id.name] = e
                else -> {}
            }
        }
    }

    /** Variables a pattern reads, through the messages it references (terms see only their own arguments). */
    fun variables(p: Pattern, numeric: Set<String>): List<Param> {
        val names = LinkedHashSet<String>()
        collect(p, names, HashSet())
        return names.map { Param(it, paramName(it), it in numeric) }
    }

    private fun paramName(v: String): String {
        val c = FluentCodegen.camel(v)
        return if (c == "out" || c == "a") c + "Value" else c
    }

    fun collect(p: Pattern, out: MutableSet<String>, seen: MutableSet<Pattern>) {
        if (!seen.add(p)) return
        for (e in p.elements) if (e is Placeable) collectExpr(e.expression, out, seen)
    }

    private fun collectExpr(e: Expression, out: MutableSet<String>, seen: MutableSet<Pattern>) {
        when (e) {
            is VariableReference -> out += e.id.name
            is MessageReference -> {
                val m = messages[e.id.name] ?: return
                val p = if (e.attribute == null) m.value else m.attribute(e.attribute!!.name)?.value
                if (p != null) collect(p, out, seen)
            }
            is FunctionReference -> e.arguments.positional.forEach { collectExpr(it, out, seen) }
            is SelectExpression -> {
                collectExpr(e.selector, out, seen)
                for (v in e.variants) collect(v.value, out, seen)
            }
            is Placeable -> collectExpr(e.expression, out, seen)
            else -> {}
        }
    }

    /** A bundle of this locale for evaluating argument-free parts at build time. */
    fun bundle(useIsolating: Boolean): FluentBundle {
        val b = FluentBundle(locale, useIsolating)
        for (r in resources) b.addResource(r, allowOverrides = true)
        return b
    }
}

/** Shared helper for building synthetic patterns at build time. */
internal fun syntheticMessage(id: String, expression: Expression): Resource =
    Resource(listOf(Message(Identifier(id), Pattern(listOf(Placeable(expression))))))

internal fun formatSynthetic(bundle: FluentBundle, expression: Expression, errors: MutableList<FluentError>): String {
    bundle.addResource(syntheticMessage(SYNTHETIC_ID, expression), allowOverrides = true)
    return bundle.format(SYNTHETIC_ID, null, errors) ?: ""
}

internal const val SYNTHETIC_ID = "fluent-codegen-synthetic"

internal fun Variant.markerCopy(index: Int): Variant = Variant(key, Pattern(listOf(TextElement(index.toString()))), default)

internal fun isLiteral(e: InlineExpression) = e is StringLiteral || e is NumberLiteral

internal fun TermReference.describe(): String = "-" + id.name + (attribute?.let { ".${it.name}" } ?: "")
