package com.isycat.fluent

import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hot formatting paths must not allocate. Counts bytes allocated by this thread (HotSpot's per-thread
 * allocation counter), never wall-clock time, so the result does not depend on the machine.
 */
class AllocationTest {
    private val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun allocatedBy(iterations: Int, body: () -> Unit): Long {
        repeat(20_000) { body() } // let the JIT settle (escape analysis, inlining)
        @Suppress("DEPRECATION")
        val tid = Thread.currentThread().id
        val before = mx.getThreadAllocatedBytes(tid)
        repeat(iterations) { body() }
        return mx.getThreadAllocatedBytes(tid) - before
    }

    private val source = """
        -brand = Fluent
        plain = Just some text
        greet = Hello, { ${'$'}name }!
        count = { ${'$'}n ->
            [0] Nothing in { -brand }
            [one] One item
           *[other] { ${'$'}n } items, { NUMBER(${'$'}ratio, maximumFractionDigits: 2) } full
        }
        nested = { greet } You have { count }.
        ordinal = { NUMBER(${'$'}n, type: "ordinal") ->
            [one] { ${'$'}n }st
            [two] { ${'$'}n }nd
            [few] { ${'$'}n }rd
           *[other] { ${'$'}n }th
        }
    """.trimIndent()

    @Test
    fun formattingAllocatesNothing() {
        val bundle = FluentBundle("en-US")
        assertEquals(emptyList(), bundle.addResource(source))
        val formatter = bundle.newFormatter()
        val messages = arrayOf("plain", "greet", "count", "nested", "ordinal").map { bundle.getMessage(it)!!.value!! }
            .toTypedArray()
        val args = FluentArgs()
        val name: CharSequence = "Ada"
        val out = StringBuilder(256)
        var i = 0L
        val bytes = allocatedBy(100_000) {
            i++
            args.clear()
            args["name"] = name
            args["n"] = i % 1500
            args["ratio"] = (i % 97) / 7.0
            for (k in messages.indices) {
                out.setLength(0)
                formatter.formatTo(out, messages[k], args)
            }
        }
        // 500,000 formats: anything per format would be megabytes. Allow a little for JIT/profiling noise.
        assertTrue(bytes < 16_384, "formatting allocated $bytes bytes over 500,000 formats")
    }

    /** A game-style text buffer: fixed storage, reset each frame. Not a StringBuilder. */
    private class FrameText(capacity: Int) : Appendable {
        val chars = CharArray(capacity)
        var length = 0

        override fun append(value: Char): Appendable {
            chars[length++] = value
            return this
        }

        override fun append(value: CharSequence?): Appendable = append(value, 0, value?.length ?: 4)

        override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): Appendable {
            val v = value ?: "null"
            for (i in startIndex until endIndex) chars[length++] = v[i]
            return this
        }
    }

    @Test
    fun formattingIntoAnyAppendableThroughHandlesAllocatesNothing() {
        // Message handles from a live localization: the id is looked up once, then every frame formats the
        // handle into a reused Appendable with reused args set through the primitive setters.
        val localization = FluentLocalization(listOf("en-US"), { listOf(source) })
        val handles = arrayOf("plain", "greet", "count", "nested", "ordinal").map { localization.message(it) }
            .toTypedArray()
        val bundle = FluentBundle("en-US").also { it.addResource(source) }
        val count = bundle.getMessage("count")!!.value!!
        val formatter = bundle.newFormatter()
        val args = FluentArgs()
        val name: CharSequence = "Ada"
        val out = FrameText(4096)
        var i = 0
        val bytes = allocatedBy(100_000) {
            i++
            args.clear()
            args["name"] = name
            args["n"] = i % 1500 // set(name, Int)
            args["ratio"] = (i % 97) / 7.0 // set(name, Double)
            out.length = 0
            for (k in handles.indices) handles[k].formatTo(out, args)
            formatter.formatTo(out, count, args)
        }
        assertTrue(out.length > 0)
        assertTrue(bytes < 16_384, "formatting into an Appendable allocated $bytes bytes over 600,000 formats")
    }

    @Test
    fun formattingIntoAppendableMatchesStringBuilder() {
        val bundle = FluentBundle("en-US")
        bundle.addResource(source)
        val args = FluentArgs.of("name" to "Ada", "n" to 3, "ratio" to 0.5)
        for (id in listOf("plain", "greet", "count", "nested", "ordinal")) {
            val pattern = bundle.getMessage(id)!!.value!!
            val frame = FrameText(256)
            bundle.formatTo(frame, pattern, args)
            assertEquals(bundle.format(pattern, args), frame.chars.concatToString(0, frame.length), id)
        }
    }

    @Test
    fun workIsCounted() {
        val bundle = FluentBundle("en-US")
        bundle.addResource(source)
        val f = bundle.newFormatter()
        val out = StringBuilder()
        f.formatTo(out, bundle.getMessage("nested")!!.value!!, FluentArgs.of("name" to "Ada", "n" to 3, "ratio" to 0.5))
        // nested: {greet}, {count}; greet: {$name}; count: its select, then {$n} and {NUMBER()} in the variant.
        assertEquals(6, f.stats.placeables)
        assertEquals(1, f.stats.pluralSelections)
        assertEquals(0, f.stats.errors)
    }
}
