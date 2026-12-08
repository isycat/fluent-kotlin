package com.isycat.fluent.compose

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import com.isycat.fluent.FluentLocalization

/**
 * The current language's strings (for example a generated `Strings`) held in Compose snapshot state. Reading
 * [value] in a composable subscribes it, so assigning a new instance (another language) redraws every reader.
 * Call sites need no CompositionLocal and no `remember`:
 *
 * ```
 * object CurrentStrings : LocalizedState<Strings>(StringsEn())
 *
 * @Composable fun Lives(n: Int) = Text(CurrentStrings.value.lives(n))
 *
 * CurrentStrings.value = Strings.forLocale("de") ?: StringsEn()   // every reader recomposes
 * ```
 *
 * Reading [value] allocates nothing. Instances that change language internally (a generated `StringsLive`
 * over a [FluentLocalization]) are followed with [follow], or [invalidate] after changing them by hand.
 */
public open class LocalizedState<S>(initial: S) {
    // Never-equal: re-assigning the same instance, or invalidate(), still marks every reader stale.
    private val state = mutableStateOf(initial, neverEqualPolicy())

    /** The current strings. Reads are tracked by Compose; writes redraw every reader. */
    public var value: S
        get() = state.value
        set(strings) {
            state.value = strings
        }

    /** Marks every reader stale without replacing the instance, e.g. after a reload. */
    public fun invalidate() {
        state.value = state.value
    }

    /**
     * Invalidates readers whenever [localization] switches locales or reloads. Returns a function that stops
     * following it.
     */
    public fun follow(localization: FluentLocalization): () -> Unit = localization.addListener { invalidate() }
}
