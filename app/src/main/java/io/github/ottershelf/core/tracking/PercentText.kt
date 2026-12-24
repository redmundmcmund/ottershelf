package io.github.ottershelf.core.tracking

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Reading progress as the app writes it: a percentage with one decimal, always ("3.4", "7.0"),
 * without its % sign. Sessions are shown this way and never in pages: the page counts a book
 * reports change with the device and its text size, the percentage doesn't.
 */
object PercentText {
    /** [percent] to a tenth; never -0.0. */
    fun tenths(percent: Double): Double = (percent * 10).roundToLong() / 10.0

    fun of(percent: Double): String = String.format(Locale.getDefault(), "%.1f", tenths(percent))

    /** Progress gained, with its sign ("+3.4", "-2.0"); no sign on 0.0. */
    fun signed(percent: Double): String = (if (tenths(percent) > 0) "+" else "") + of(percent)
}
