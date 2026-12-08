package com.isycat.fluent.codegen

import com.isycat.fluent.FluentArgs
import com.isycat.fluent.FluentBundle
import org.jetbrains.kotlin.cli.common.ExitCode
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Generates accessors, compiles them with the Kotlin compiler and calls them: baked output must equal what
 * the runtime prints for the same message and arguments.
 */
class CodegenTest {
    private val en = """
        -brand = Fluent { ${'$'}case ->
           *[nominative] Kit
            [genitive] Kits
        }
        hello = Hello, world!
        about = About { -brand }
        about-of = Made of { -brand(case: "genitive") }
        greet = Hello, { ${'$'}user-name }!
        emails = { ${'$'}count ->
            [0] No new emails
            [one] One new email
           *[other] { ${'$'}count } new emails
        }
        summary = { greet } You have { emails }
        price = Costs { NUMBER(${'$'}amount, minimumFractionDigits: 2) }
        place = { NUMBER(${'$'}pos, type: "ordinal") ->
            [one] { ${'$'}pos }st
            [two] { ${'$'}pos }nd
            [few] { ${'$'}pos }rd
           *[other] { ${'$'}pos }th
        }
        gendered = { ${'$'}who ->
            [feminine] her
            [masculine] his
           *[other] their
        } turn
        literal = { "quoted" } { 1.50 } { -brand.gender ->
           *[x] static pick
            [y] never
        }
        login =
            .title = Sign in to { -brand }
            .hint = Hi { ${'$'}user-name }
        in = keyword id
        multiline =
            First
              indented
            last
    """.trimIndent()

    private val de = """
        -brand = Fluent Kit
        hello = Hallo, Welt!
        emails = { ${'$'}count ->
            [one] Eine neue E-Mail
           *[other] { ${'$'}count } neue E-Mails
        }
    """.trimIndent()

    private val sources = listOf(FluentSource("en-US", "main.ftl", en), FluentSource("de", "main.ftl", de))

    private fun compile(code: String, pkg: String, name: String): Class<*> {
        val dir = Files.createTempDirectory("fluent-codegen").toFile()
        val src = File(dir, "$name.kt").apply { writeText(code) }
        val out = File(dir, "classes").apply { mkdirs() }
        val cp = System.getProperty("java.class.path")
        val exit = K2JVMCompiler().exec(System.err, "-d", out.path, "-classpath", cp, "-no-stdlib", "-no-reflect", src.path)
        assertEquals(ExitCode.OK, exit, "generated code did not compile:\n$code")
        val loader = URLClassLoader(arrayOf(out.toURI().toURL()), javaClass.classLoader)
        return loader.loadClass("$pkg.$name")
    }

    private fun call(cls: Class<*>, method: String, vararg args: Any?): String {
        val instance = cls.getField("INSTANCE").get(null)
        val m = cls.methods.first { it.name == method && it.parameterCount == args.size && it.returnType == String::class.java &&
            it.parameterTypes.withIndex().all { (i, t) -> args[i] == null || !t.isPrimitive } }
        return m.invoke(instance, *args) as String
    }

    private fun callBuilder(cls: Class<*>, method: String, primitive: Class<*>?, vararg args: Any?): String {
        val instance = cls.getField("INSTANCE").get(null)
        val sb = StringBuilder()
        val m = cls.methods.first {
            it.name == method && it.parameterCount == args.size + 1 && it.parameterTypes[0] == StringBuilder::class.java &&
                (primitive == null || it.parameterTypes.drop(1).contains(primitive))
        }
        m.invoke(instance, sb, *args)
        return sb.toString()
    }

    @Test
    fun bakedMatchesTheRuntime() {
        for (isolating in listOf(false, true)) {
            val result = FluentCodegen(FluentCodegenConfig("gen.baked", "Strings", FluentMode.BAKED, "en-US", useIsolating = isolating))
                .generate(sources)
            val cls = compile(result.files.values.single(), "gen.baked", "Strings")
            val bundle = FluentBundle("en-US", useIsolating = isolating).also { it.addResource(en) }
            fun runtime(id: String, vararg args: Pair<String, Any?>) = bundle.format(id, FluentArgs.of(*args))!!
            fun attr(id: String, a: String, vararg args: Pair<String, Any?>) =
                bundle.format(bundle.getMessage(id)!!.attribute(a)!!, FluentArgs.of(*args))

            assertEquals(runtime("hello"), call(cls, "hello"))
            assertEquals(runtime("about"), call(cls, "about"))
            assertEquals(runtime("about-of"), call(cls, "aboutOf"))
            assertEquals(runtime("greet", "user-name" to "Ada"), call(cls, "greet", "Ada"))
            for (n in listOf(0, 1, 2, 1234, 1.5)) {
                assertEquals(runtime("emails", "count" to n), call(cls, "emails", n))
                assertEquals(runtime("summary", "user-name" to "Ada", "count" to n), call(cls, "summary", "Ada", n))
            }
            assertEquals(runtime("emails", "count" to 5), callBuilder(cls, "emails", java.lang.Long.TYPE, 5L))
            assertEquals(runtime("emails", "count" to 2.5), callBuilder(cls, "emails", java.lang.Double.TYPE, 2.5))
            assertEquals(runtime("price", "amount" to 3.1), call(cls, "price", 3.1))
            for (p in 1..24) assertEquals(runtime("place", "pos" to p), call(cls, "place", p))
            for (w in listOf("feminine", "masculine", "x")) assertEquals(runtime("gendered", "who" to w), call(cls, "gendered", w))
            assertEquals(runtime("literal"), call(cls, "literal"))
            assertEquals(attr("login", "title"), call(cls, "loginTitle"))
            assertEquals(attr("login", "hint", "user-name" to "Bo"), call(cls, "loginHint", "Bo"))
            assertEquals(runtime("in"), call(cls, "in"))
            assertEquals(runtime("multiline"), call(cls, "multiline"))
        }
    }

    @Test
    fun liveSwitchesLocales() {
        val result = FluentCodegen(FluentCodegenConfig("gen.live", "Strings", FluentMode.LIVE, "en-US", useIsolating = false))
            .generate(sources)
        assertTrue(result.warnings.single().startsWith("de is missing"), result.warnings.toString())
        val cls = compile(result.files.values.single(), "gen.live", "Strings")
        assertEquals("Hello, world!", call(cls, "hello"))
        assertEquals("1,234 new emails", call(cls, "emails", 1234))
        val instance = cls.getField("INSTANCE").get(null)
        val loc = cls.getMethod("getLocalization").invoke(instance) as com.isycat.fluent.FluentLocalization
        loc.setLocales("de", "en-US")
        assertEquals("Hallo, Welt!", call(cls, "hello"))
        assertEquals("1.234 neue E-Mails", call(cls, "emails", 1234))
        assertEquals("1.234 neue E-Mails", callBuilder(cls, "emails", java.lang.Long.TYPE, 1234L))
        assertEquals("Hello, Ada!", call(cls, "greet", "Ada"))
    }

    @Test
    fun swappableImplementationsShareOneInterface() {
        val result = FluentCodegen(FluentCodegenConfig("gen.swap", "Strings", FluentMode.SWAPPABLE, "en-US", useIsolating = false))
            .generate(sources)
        assertEquals(
            setOf("gen/swap/Strings.kt", "gen/swap/StringsEnUs.kt", "gen/swap/StringsDe.kt", "gen/swap/StringsLive.kt"),
            result.files.keys,
        )
        val dir = Files.createTempDirectory("fluent-swap").toFile()
        val srcs = result.files.map { (path, code) -> File(dir, path).apply { parentFile.mkdirs(); writeText(code) }.path }
        val out = File(dir, "classes").apply { mkdirs() }
        val exit = K2JVMCompiler().exec(
            System.err, "-d", out.path, "-classpath", System.getProperty("java.class.path"), "-no-stdlib", "-no-reflect", *srcs.toTypedArray(),
        )
        assertEquals(ExitCode.OK, exit, "generated code did not compile:\n" + result.files.values.joinToString("\n"))
        val loader = URLClassLoader(arrayOf(out.toURI().toURL()), javaClass.classLoader)
        val iface = loader.loadClass("gen.swap.Strings")
        fun instance(name: String): Any = loader.loadClass("gen.swap.$name").getConstructor().newInstance()
        fun say(o: Any, method: String, vararg args: Any?) =
            iface.methods.first { it.name == method && it.parameterCount == args.size && it.returnType == String::class.java }.invoke(o, *args)

        val en = instance("StringsEnUs")
        val de = instance("StringsDe")
        assertEquals("Hello, world!", say(en, "hello"))
        assertEquals("Hallo, Welt!", say(de, "hello"))
        assertEquals("1.234 neue E-Mails", say(de, "emails", 1234))
        // Messages the translation lacks are compiled in from the reference locale.
        assertEquals("Hello, Ada!", say(de, "greet", "Ada"))
        assertEquals("de", iface.getMethod("getLocale").invoke(de))

        // The class for a locale is picked at runtime by tag, without reflection in the generated code.
        val stringsCompanion = iface.getField("Companion").get(null)
        val forLocale = stringsCompanion.javaClass.getMethod("forLocale", String::class.java)
        assertEquals("StringsDe", forLocale.invoke(stringsCompanion, "de_AT")!!.javaClass.simpleName)
        assertEquals("StringsEnUs", forLocale.invoke(stringsCompanion, "EN-us")!!.javaClass.simpleName)
        assertEquals(null, forLocale.invoke(stringsCompanion, "fr"))
        assertEquals(listOf("en-US", "de"), stringsCompanion.javaClass.getMethod("getLocales").invoke(stringsCompanion))

        val live = loader.loadClass("gen.swap.StringsLive")
        val companion = live.getField("Companion").get(null)
        val embedded = companion.javaClass.getMethod("embedded", List::class.java).invoke(companion, listOf("de", "en-US"))
        assertEquals("Hallo, Welt!", say(embedded, "hello"))
        val loc = live.getMethod("getLocalization").invoke(embedded) as com.isycat.fluent.FluentLocalization
        loc.setLocales("en-US")
        assertEquals("Hello, world!", say(embedded, "hello"))
    }

    @Test
    fun compilesOnlyTheListedLocales() {
        val all = sources + FluentSource("fr", "main.ftl", "hello = Bonjour !")
        val result = FluentCodegen(
            FluentCodegenConfig("gen.ship", "Strings", FluentMode.SWAPPABLE, "en-US", useIsolating = false, locales = listOf("fr")),
        ).generate(all)
        assertEquals(
            setOf("gen/ship/Strings.kt", "gen/ship/StringsEnUs.kt", "gen/ship/StringsFr.kt", "gen/ship/StringsLive.kt"),
            result.files.keys,
        )
        val live = result.files.getValue("gen/ship/StringsLive.kt")
        assertTrue("Bonjour" in live && "Hallo" !in live, "only the listed locales are embedded")
        assertTrue("listOf(\"en-US\", \"fr\")" in result.files.getValue("gen/ship/Strings.kt"))

        val liveMode = FluentCodegen(
            FluentCodegenConfig("gen.ship", "Strings", FluentMode.LIVE, "en-US", locales = listOf("de")),
        ).generate(all).files.values.single()
        assertTrue("Hallo" in liveMode && "Bonjour" !in liveMode)

        val missing = assertFailsWith<FluentCodegenException> {
            FluentCodegen(FluentCodegenConfig("p", "S", FluentMode.SWAPPABLE, "en-US", locales = listOf("ja"))).generate(all)
        }
        assertTrue(missing.errors.single().contains("ja"), missing.errors.toString())
    }

    @Test
    fun reportsErrors() {
        val bad = listOf(FluentSource("en", "a.ftl", "a = { missing }\nb = {\nc = { CUSTOM(\$x) }"))
        val e = assertFailsWith<FluentCodegenException> {
            FluentCodegen(FluentCodegenConfig("p", "S", FluentMode.BAKED, "en")).generate(bad)
        }
        assertTrue(e.errors.any { "a.ftl:2" in it }, e.errors.toString())
        val e2 = assertFailsWith<FluentCodegenException> {
            FluentCodegen(FluentCodegenConfig("p", "S", FluentMode.BAKED, "en"))
                .generate(listOf(FluentSource("en", "a.ftl", "a = { missing }\nc = { CUSTOM(\$x) }")))
        }
        assertTrue(e2.errors.any { "missing" in it } && e2.errors.any { "CUSTOM" in it }, e2.errors.toString())
    }
}
