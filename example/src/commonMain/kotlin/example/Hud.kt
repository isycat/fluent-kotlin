package example

import example.l10n.BakedStrings
import example.l10n.Strings

/** A game HUD line built every frame into one reused builder: no allocation per frame. */
class Hud {
    private val line = StringBuilder(64)

    fun livesLine(lives: Long, baked: Boolean): CharSequence {
        line.setLength(0)
        if (baked) BakedStrings.lives(line, lives) else Strings.lives(line, lives)
        return line
    }
}
