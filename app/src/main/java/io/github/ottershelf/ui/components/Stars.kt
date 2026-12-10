package io.github.ottershelf.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.ottershelf.R
import io.github.ottershelf.ui.theme.OttershelfTheme
import kotlin.math.cos
import kotlin.math.sin

/**
 * Personal ratings as stars: whole ones, and halves on servers that keep them (3.12). The pure
 * rules are in [Stars] (unit-tested); the composables draw them.
 */
object Stars {
    /** How full each of the five stars is for [rating] (0, 0.5 or 1), rounded to the nearest half. */
    fun fills(rating: Double?): List<Float> {
        val halves = Math.round((rating ?: 0.0).coerceIn(0.0, 5.0) * 2).toInt()
        return List(5) { i -> ((halves - i * 2).coerceIn(0, 2)) / 2f }
    }

    /** The rating a tap on star [star] (1..5) sets: its first half gives the half below, where halves are kept. */
    fun tapped(star: Int, firstHalf: Boolean, halves: Boolean): Double =
        if (halves && firstHalf) star - 0.5 else star.toDouble()

    /** A rating for reading aloud and labels: `4`, `3.5`. */
    fun label(rating: Double): String = if (rating % 1.0 == 0.0) rating.toInt().toString() else rating.toString()
}

/** A five-pointed star, filled to [fill] (0..1) from the start side, its outline in [emptyColor]. */
@Composable
fun StarShape(fill: Float, color: Color, emptyColor: Color, modifier: Modifier = Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f + size.height * 0.03f
        val outer = size.minDimension / 2f * 0.95f
        val inner = outer * 0.45f
        val path = Path()
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) outer else inner
            val a = Math.toRadians(-90.0 + i * 36.0)
            val point = Offset(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat())
            if (i == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        path.close()
        when {
            fill >= 1f -> drawPath(path, color)
            fill <= 0f -> drawPath(path, emptyColor, style = Stroke(width = 1.6.dp.toPx()))
            else -> {
                drawPath(path, emptyColor, style = Stroke(width = 1.6.dp.toPx()))
                val edge = size.width * fill
                if (rtl) clipRect(left = size.width - edge) { drawPath(path, color) }
                else clipRect(right = edge) { drawPath(path, color) }
            }
        }
    }
}

/** The user's rating as five small stars, halves drawn half full; read aloud as "Rated 3.5 of 5". */
@Composable
fun RatingStars(
    rating: Double,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
    color: Color = OttershelfTheme.colors.starHighlight,
    emptyColor: Color = OttershelfTheme.colors.mutedForeground,
) {
    val description = LocalResources.current.getString(R.string.components_rated, Stars.label(rating))
    Row(modifier.clearAndSetSemantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(size * 0.12f)) {
        Stars.fills(rating).forEach { StarShape(it, color, emptyColor, Modifier.size(size)) }
    }
}

/**
 * Five stars to rate with. With [halves], a tap on a star's first half gives the half below it
 * (3.5 for the fourth star). Tapping the current rating again is the caller's to handle (it clears).
 */
@Composable
fun StarRating(
    rating: Double?,
    onRate: (Double) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    enabled: Boolean = true,
    halves: Boolean = false,
) {
    val colors = OttershelfTheme.colors
    val resources = LocalResources.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val fills = Stars.fills(rating)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (n in 1..5) {
            val fill = fills[n - 1]
            Box(
                Modifier
                    .size(size + 6.dp)
                    .clip(CircleShape)
                    .then(
                        if (!enabled) Modifier
                        else Modifier.pointerInput(halves, rtl) {
                            detectTapGestures { at ->
                                val firstHalf = if (rtl) at.x > this.size.width / 2f else at.x < this.size.width / 2f
                                onRate(Stars.tapped(n, firstHalf, halves))
                            }
                        },
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = resources.getQuantityString(R.plurals.book_stars, n, n)
                        if (enabled) onClick { onRate(n.toDouble()); true }
                    },
                contentAlignment = Alignment.Center,
            ) {
                StarShape(fill, colors.starHighlight, colors.mutedForeground, Modifier.size(size))
            }
        }
    }
}
