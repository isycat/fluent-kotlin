package com.isycat.fluent

/** Supplies the `.ftl` sources of a locale. Return `null` (or nothing) when the locale is not available. */
public fun interface FluentResourceLoader {
    public fun load(locale: String): List<String>?
}

/**
 * Live localization: a chain of bundles in fallback order that can be switched at runtime. Each message is
 * taken from the first locale that has it.
 *
 * Switching ([setLocales], [reload]) builds the new bundles first and then swaps them in with one
 * assignment, so formatting never sees a half-loaded state. Every switch bumps [version] and notifies the
 * listeners; [FluentMessageHandle]s re-resolve lazily on the next format after a switch.
 */
public class FluentLocalization(
    locales: List<String>,
    private val loader: FluentResourceLoader,
    private val useIsolating: Boolean = true,
    private val functions: Map<String, FluentFunction> = emptyMap(),
    /** Receives syntax errors and rejected overrides found while loading. */
    private val onLoadError: ((locale: String, error: FluentError) -> Unit)? = null,
) {
    private class State(val locales: List<String>, val bundles: List<FluentBundle>)

    private var state: State = load(locales)

    private var listeners: List<() -> Unit> = emptyList()

    /** Incremented by every [setLocales] and [reload]. Cheap to poll, e.g. to invalidate a UI. */
    public var version: Int = 0
        private set

    /** The requested locales, in fallback order. */
    public val locales: List<String> get() = state.locales

    /** The bundles of the locales that loaded, in fallback order. */
    public val bundles: List<FluentBundle> get() = state.bundles

    private fun load(requested: List<String>): State {
        val bundles = ArrayList<FluentBundle>(requested.size)
        for (locale in requested) {
            val sources = loader.load(locale) ?: continue
            if (sources.isEmpty()) continue
            val bundle = FluentBundle(locale, useIsolating, functions)
            for (src in sources) {
                val errors = bundle.addResource(src)
                if (onLoadError != null) for (e in errors) onLoadError.invoke(locale, e)
            }
            bundles.add(bundle)
        }
        return State(requested.toList(), bundles)
    }

    /** Switches to [locales] (most preferred first). */
    public fun setLocales(locales: List<String>) {
        state = load(locales)
        changed()
    }

    public fun setLocales(vararg locales: String): Unit = setLocales(locales.toList())

    /** Loads the current locales again, e.g. after their files changed on disk. */
    public fun reload() {
        state = load(state.locales)
        changed()
    }

    private fun changed() {
        version++
        for (l in listeners) l()
    }

    /** Calls [listener] after every switch or reload. Returns a function that removes it. */
    public fun addListener(listener: () -> Unit): () -> Unit {
        listeners = listeners + listener
        return { listeners = listeners - listener }
    }

    /** The bundle that provides message [id], or `null`. */
    public fun bundleFor(id: String): FluentBundle? {
        val bundles = state.bundles
        for (i in bundles.indices) if (bundles[i].hasMessage(id)) return bundles[i]
        return null
    }

    public fun hasMessage(id: String): Boolean = bundleFor(id) != null

    /**
     * Formats message [id] (or its [attribute]) from the first locale that has it. A missing message
     * formats as its id, with an error reported.
     */
    public fun format(
        id: String,
        args: FluentArgs? = null,
        attribute: String? = null,
        errors: MutableList<FluentError>? = null,
    ): String {
        val sb = StringBuilder()
        formatTo(sb, id, args, attribute, errors)
        return sb.toString()
    }

    /** Appends message [id] (or its [attribute]) to [out]. Returns false when no locale has it. */
    public fun formatTo(
        out: StringBuilder,
        id: String,
        args: FluentArgs? = null,
        attribute: String? = null,
        errors: MutableList<FluentError>? = null,
    ): Boolean {
        val bundles = state.bundles
        for (i in bundles.indices) {
            val message = bundles[i].messages[id] ?: continue
            val pattern = if (attribute == null) message.value else message.attribute(attribute)
            if (pattern == null) continue
            bundles[i].withFormatter { it.formatTo(out, pattern, args, errors) }
            return true
        }
        errors?.add(FluentError(FluentError.Kind.REFERENCE, "Unknown message: $id"))
        out.append(id)
        if (attribute != null) out.append('.').append(attribute)
        return false
    }

    /** A handle to message [id] that caches its lookup until the next switch. Hold it in hot code. */
    public fun message(id: String, attribute: String? = null): FluentMessageHandle =
        FluentMessageHandle(this, id, attribute)

    public companion object {
        /** A localization over bundles that are already loaded; switching is not available. */
        public fun of(vararg bundles: FluentBundle): FluentLocalization {
            val byLocale = bundles.associateBy { it.locale }
            val loc = FluentLocalization(bundles.map { it.locale }, { null })
            loc.state = State(bundles.map { it.locale }, bundles.toList())
            check(byLocale.size == bundles.size) { "Two bundles of the same locale" }
            return loc
        }
    }

    /** Resolves a handle: the bundle and pattern providing it in the current state. */
    internal fun resolve(handle: FluentMessageHandle) {
        val bundles = state.bundles
        for (i in bundles.indices) {
            val message = bundles[i].messages[handle.id] ?: continue
            val pattern = if (handle.attribute == null) message.value else message.attribute(handle.attribute)
            if (pattern != null) {
                handle.bundle = bundles[i]
                handle.pattern = pattern
                return
            }
        }
        handle.bundle = null
        handle.pattern = null
    }
}

/** A message of a [FluentLocalization] whose lookup is cached until the localization switches. */
public class FluentMessageHandle internal constructor(
    private val localization: FluentLocalization,
    public val id: String,
    public val attribute: String?,
) {
    internal var bundle: FluentBundle? = null
    internal var pattern: FluentPattern? = null
    private var resolvedVersion = -1

    private fun current(): FluentPattern? {
        if (resolvedVersion != localization.version) {
            localization.resolve(this)
            resolvedVersion = localization.version
        }
        return pattern
    }

    /** Whether some locale has this message. */
    public val exists: Boolean get() = current() != null

    /** Appends the message to [out]; a missing one appends its id. Returns false when it is missing. */
    public fun formatTo(out: StringBuilder, args: FluentArgs? = null, errors: MutableList<FluentError>? = null): Boolean {
        val p = current()
        val b = bundle
        if (p == null || b == null) {
            errors?.add(FluentError(FluentError.Kind.REFERENCE, "Unknown message: $id"))
            out.append(id)
            if (attribute != null) out.append('.').append(attribute)
            return false
        }
        b.withFormatter { it.formatTo(out, p, args, errors) }
        return true
    }

    /** Appends the message to any [Appendable]; a missing one appends its id. Returns false when it is missing. */
    public fun formatTo(out: Appendable, args: FluentArgs? = null, errors: MutableList<FluentError>? = null): Boolean {
        if (out is StringBuilder) return formatTo(out, args, errors)
        val p = current()
        val b = bundle
        if (p == null || b == null) {
            errors?.add(FluentError(FluentError.Kind.REFERENCE, "Unknown message: $id"))
            out.append(id)
            if (attribute != null) out.append('.').append(attribute)
            return false
        }
        b.withFormatter { it.formatTo(out, p, args, errors) }
        return true
    }

    public fun format(args: FluentArgs? = null, errors: MutableList<FluentError>? = null): String {
        val p = current()
        val b = bundle
        if (p != null && b != null) {
            p.plain?.let { return it }
            return b.withFormatter { it.format(p, args, errors) }
        }
        val sb = StringBuilder()
        formatTo(sb, args, errors)
        return sb.toString()
    }
}
