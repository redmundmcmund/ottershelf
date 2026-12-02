package io.github.ottershelf.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ottershelf.R
import io.github.ottershelf.ui.theme.OttershelfTheme

internal interface PinchListener {
    fun onPinchStart()

    /** [scale]: the fingers' span now over their span when the pinch began. */
    fun onPinch(scale: Float)

    fun onPinchEnd()
}

/** The text size the book opened at and the one the pinch is at now, at the top of the page while pinching. */
@Composable
internal fun PinchSizesPill(pinch: PinchSizes?, modifier: Modifier = Modifier) {
    // The last sizes stay on while it fades out.
    var shown by remember { mutableStateOf(pinch) }
    if (pinch != null) shown = pinch
    val colors = OttershelfTheme.colors
    AnimatedVisibility(visible = pinch != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        val sizes = shown ?: return@AnimatedVisibility
        Text(
            text = if (sizes.from == sizes.to) stringResource(R.string.reader_text_size_value, sizes.to)
            else stringResource(R.string.reader_pinch_sizes, sizes.from, sizes.to),
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            color = colors.background,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = 28.dp)
                .background(colors.foreground.copy(alpha = 0.88f), RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
