package io.github.ottershelf.feature.nextread

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import io.github.ottershelf.R
import io.github.ottershelf.feature.wanttoread.BookLength
import io.github.ottershelf.ui.components.AccentButton
import io.github.ottershelf.ui.components.BookCoverPlaceholder
import io.github.ottershelf.ui.components.SecondaryButton
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.theme.OttershelfTheme
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * The cover wheel, full screen: up to [Wheel.MAX_SLICES] of [books] (a random handful when there are
 * more) as slices of a wheel, each filled with its cover. The user flicks it round (or taps Spin); it
 * slows to a stop, and the book under the pointer is the pick, with Read (when a reader here opens
 * it), Details and Spin again. [onRead] and [onDetails] leave for the book. [byLength]: the user can
 * narrow the wheel to books of one length.
 */
@Composable
fun CoverWheelDialog(
    books: List<WantToReadBook>,
    onDismiss: () -> Unit,
    onRead: (WantToReadBook) -> Unit,
    onDetails: (WantToReadBook) -> Unit,
    byLength: Boolean = false,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        CoverWheelContent(books, onClose = onDismiss, onRead = onRead, onDetails = onDetails, byLength = byLength)
    }
}

@Composable
fun CoverWheelContent(
    books: List<WantToReadBook>,
    onClose: () -> Unit,
    onRead: (WantToReadBook) -> Unit,
    onDetails: (WantToReadBook) -> Unit,
    modifier: Modifier = Modifier,
    /** Where the wheel starts, turned clockwise; with [initialPick], a spin already ended there (previews). */
    initialAngle: Float = 0f,
    initialPick: Long? = null,
    byLength: Boolean = false,
) {
    var length by rememberSaveable { mutableStateOf<BookLength?>(null) }
    val onWheel = if (byLength) Wheel.ofLength(books, length) else books
    // A wheel of its own per length: a spin going, or a pick, goes with the wheel it was on.
    key(length) {
        WheelBody(onWheel, onClose, onRead, onDetails, modifier, initialAngle, initialPick) {
            if (byLength) LengthChips(books, length, onPick = { length = it })
        }
    }
}

/** The lengths to spin for; one with too few books for a wheel is off. */
@Composable
private fun LengthChips(books: List<WantToReadBook>, selected: BookLength?, onPick: (BookLength?) -> Unit) {
    val counts = remember(books) { books.groupingBy { it.length }.eachCount() }
    FlowRow(
        Modifier.padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        (listOf(null) + BookLength.entries).forEach { length ->
            val count = if (length == null) books.size else counts[length] ?: 0
            FilterChip(
                selected = length == selected,
                onClick = { onPick(length) },
                label = { Text(stringResource(lengthLabel(length)), maxLines = 1) },
                enabled = count >= Wheel.MIN_SLICES,
                shape = RoundedCornerShape(OttershelfTheme.radii.md),
            )
        }
    }
}

private fun lengthLabel(length: BookLength?): Int = when (length) {
    null -> R.string.nextread_length_any
    BookLength.SHORT -> R.string.nextread_length_short
    BookLength.STANDARD -> R.string.nextread_length_standard
    BookLength.LONG -> R.string.nextread_length_long
    BookLength.EPIC -> R.string.nextread_length_epic
}

@Composable
private fun WheelBody(
    books: List<WantToReadBook>,
    onClose: () -> Unit,
    onRead: (WantToReadBook) -> Unit,
    onDetails: (WantToReadBook) -> Unit,
    modifier: Modifier,
    initialAngle: Float,
    initialPick: Long?,
    above: @Composable () -> Unit,
) {
    val colors = OttershelfTheme.colors
    // Which books are on the wheel, kept across rotation (so the pick stays on its slice).
    val ids = rememberSaveable(books.map { it.bookId }) { Wheel.slices(books).map { it.bookId }.toLongArray() }
    val slices = remember(ids, books) { ids.toList().mapNotNull { id -> books.firstOrNull { it.bookId == id } } }
    if (slices.size < Wheel.MIN_SLICES) return

    var restAngle by rememberSaveable { mutableFloatStateOf(initialAngle) }
    var picked by rememberSaveable { mutableStateOf(initialPick) }
    val rotation = remember { Animatable(restAngle) }
    var turning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    // The pointer's bend (degrees, about its top): pushed by each border's peg, flicking as one passes.
    val pointer = remember { Animatable(0f) }
    var flick by remember { mutableStateOf<Job?>(null) }
    // Which way the wheel last moved, and which way the pointer last crossed a border into its slice
    // (1 clockwise, -1 the other way, 0 not yet): the peg it crossed has passed and doesn't press it.
    var direction by remember { mutableFloatStateOf(1f) }
    var entered by remember { mutableFloatStateOf(0f) }

    /**
     * The wheel coasting from [from] (degrees a second) until its momentum runs out: it slows as the
     * decay does; when it meets a peg too slowly to pass, the bent pointer throws it back with
     * [Wheel.RESTITUTION] of the speed it had left, and it coasts on from there the other way (on to
     * the peg behind, if it gets that far). Left against a peg (let go there by hand), the pointer
     * eases it off. No springs: every move is momentum running down.
     */
    suspend fun coast(from: Float) {
        var speed = from
        while (abs(speed) > Wheel.STOP_SPEED) {
            val caught = Wheel.caught(rotation.value, speed, slices.size)
            if (caught == null) {
                rotation.animateDecay(speed, exponentialDecay(Wheel.FRICTION, Wheel.STOP_SPEED))
                break
            }
            // The same slowing as the decay, up to where the peg stops it...
            val seconds = ln(abs(speed) / abs(caught.speedAt)) / Wheel.DECAY_RATE
            rotation.animateTo(caught.at, tween((seconds * 1000f).roundToInt(), easing = decayEasing(seconds)))
            // ...and back the other way with what's left.
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            speed = -caught.speedAt * Wheel.RESTITUTION
        }
        Wheel.pushOff(rotation.value, slices.size, entered)?.let {
            rotation.animateDecay(it, exponentialDecay(Wheel.FRICTION, Wheel.STOP_SPEED))
        }
        val angle = rotation.value % 360f
        rotation.snapTo(angle)
        restAngle = angle
    }

    var spinJob by remember { mutableStateOf<Job?>(null) }

    /** Spins from [speed] (degrees a second); a spin already going is taken over at its new speed. */
    fun spin(speed: Float) {
        spinJob?.cancel()
        spinJob = scope.launch {
            turning = true
            picked = null
            coast(speed)
            turning = false
            picked = slices[Wheel.sliceAt(rotation.value, slices.size)].bookId
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }

    // Each border passing the pointer: a tick and a flick. Between them, a peg coming up bends it.
    LaunchedEffect(slices.size) {
        var lastAngle = rotation.value
        var lastSlice = Wheel.sliceAt(lastAngle, slices.size)
        var lastTick = 0L
        snapshotFlow { rotation.value }.collect { angle ->
            // Spinning, the speed says which way (a fast frame can be most of a turn); dragged, the
            // finger's last step does. The settle's wrap to 0..360 isn't a turn.
            val velocity = rotation.velocity
            val moved = shortest(angle - lastAngle)
            if (rotation.isRunning && velocity != 0f) {
                direction = if (velocity > 0f) 1f else -1f
            } else if (moved != 0f) {
                direction = if (moved > 0f) 1f else -1f
            }
            // Turned back, the peg it crossed comes at the pointer again: it can press it.
            if (entered != 0f && direction != entered) entered = 0f
            val slice = Wheel.sliceAt(angle, slices.size)
            if (slice != lastSlice) {
                // At full speed borders pass every frame: a buzz, not a tick, so not every one.
                val now = SystemClock.uptimeMillis()
                if (now - lastTick >= TICK_GAP_MS) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    lastTick = now
                }
                entered = direction
                val kick = -direction * Wheel.FLICK
                flick?.cancel()
                flick = launch {
                    if (abs(pointer.value) < Wheel.FLICK / 2f) pointer.animateTo(kick, tween(30, easing = LinearOutSlowInEasing))
                    pointer.animateTo(0f, spring(dampingRatio = 0.3f, stiffness = Spring.StiffnessMediumLow))
                }
            } else if (flick?.isActive != true) {
                pointer.snapTo(Wheel.bend(angle, slices.size, entered))
            }
            lastAngle = angle
            lastSlice = slice
        }
    }

    val pick = picked?.let { id -> slices.firstOrNull { it.bookId == id } }

    Box(modifier.fillMaxSize().background(colors.background)) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
            val wheelSize = min(min(maxWidth - 48.dp, maxHeight * 0.58f), 380.dp)
            Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                above()
                Box(contentAlignment = Alignment.TopCenter) {
                    CoverWheel(
                        slices = slices,
                        rotation = { rotation.value },
                        picked = if (turning) null else pick?.bookId,
                        diameter = wheelSize,
                        modifier = Modifier
                            .padding(top = 14.dp)
                            .pointerInput(slices) {
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val dead = size.width * 0.08f
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    if (turning) {
                                        // Turning: the wheel runs on under the finger, and a flick
                                        // adds to its speed (or brakes it, flicked against the turn).
                                        val finger = VelocityTracker1D(isDataDifferential = false)
                                        var swept = 0f
                                        var from = angleOf(down.position - center)
                                        finger.addDataPoint(down.uptimeMillis, swept)
                                        while (true) {
                                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            val at = change.position - center
                                            if (hypot(at.x, at.y) > dead) {
                                                val now = angleOf(at)
                                                swept += shortest(now - from)
                                                from = now
                                                finger.addDataPoint(change.uptimeMillis, swept)
                                            }
                                            change.consume()
                                        }
                                        Wheel.boost(rotation.velocity, finger.calculateVelocity())?.let(::spin)
                                        return@awaitEachGesture
                                    }
                                    picked = null
                                    val tracker = VelocityTracker1D(isDataDifferential = false)
                                    var total = rotation.value
                                    var last = angleOf(down.position - center)
                                    tracker.addDataPoint(down.uptimeMillis, total)
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        val from = change.position - center
                                        if (hypot(from.x, from.y) > dead) {
                                            val now = angleOf(from)
                                            total += shortest(now - last)
                                            last = now
                                            scope.launch { rotation.snapTo(total) }
                                            tracker.addDataPoint(change.uptimeMillis, total)
                                        }
                                        change.consume()
                                    }
                                    val speed = Wheel.spinSpeed(tracker.calculateVelocity())
                                    if (speed != null) {
                                        spin(speed)
                                    } else {
                                        scope.launch { coast(0f) }
                                    }
                                }
                            },
                    )
                    Pointer(angle = { pointer.value }, modifier = Modifier.size(width = 26.dp, height = 30.dp))
                }
                Spacer(Modifier.height(28.dp))
                AnimatedContent(
                    targetState = if (turning) null else pick,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp),
                    contentAlignment = Alignment.TopCenter,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "wheel-pick",
                ) { shown ->
                    if (shown == null) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            if (!turning) {
                                AccentButton(
                                    stringResource(R.string.nextread_spin),
                                    onClick = { spin(randomSpeed()) },
                                    icon = "Dices",
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }
                    } else {
                        PickResult(
                            book = shown,
                            onRead = { onRead(shown) },
                            onDetails = { onDetails(shown) },
                            onAgain = { spin(randomSpeed()) },
                        )
                    }
                }
            }
        }
        CloseButton(onClose, Modifier.systemBarsPadding().align(Alignment.TopEnd).padding(8.dp))
    }
}

@Composable
private fun PickResult(book: WantToReadBook, onRead: () -> Unit, onDetails: () -> Unit, onAgain: () -> Unit) {
    val colors = OttershelfTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            book.title ?: stringResource(R.string.nextread_untitled),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.foreground,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        book.authors?.let {
            Text(
                it,
                modifier = Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.mutedForeground,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(stringResource(R.string.nextread_spin_again), onClick = onAgain, icon = "RotateCcw")
            SecondaryButton(stringResource(R.string.nextread_details), onClick = onDetails)
            if (book.file != null) {
                AccentButton(stringResource(R.string.nextread_read), onClick = onRead, icon = "BookOpen")
            }
        }
    }
}

/**
 * The wheel at [rotation] degrees clockwise (read while drawing, so a spin redraws without
 * recomposing): a slice per book, its cover cropped to the slice, with thin rims between them and
 * a hub. Once a book is [picked], the other slices dim.
 */
@Composable
private fun CoverWheel(slices: List<WantToReadBook>, rotation: () -> Float, picked: Long?, diameter: Dp, modifier: Modifier = Modifier) {
    val colors = OttershelfTheme.colors
    val count = slices.size
    val sweep = Wheel.sweep(count)
    val wedge = remember(sweep) { wedgeShape(sweep) }
    val description = pluralStringResource(R.plurals.nextread_wheel_desc, count, count)
    Box(
        modifier
            .size(diameter)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = rotation() }
                .clip(CircleShape)
                .background(colors.coverSurface),
        ) {
            // A slice's cover fills the box around its wedge: as wide as the wedge's widest point
            // (its two corners on the rim, or the whole wheel past a half), from the rim to the centre.
            val wedgeWidth = if (sweep >= 180f) diameter else diameter * sin(Math.toRadians(sweep / 2.0)).toFloat()
            slices.forEachIndexed { i, book ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { rotationZ = i * sweep }
                        .clip(wedge),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    SliceCover(book, Modifier.size(width = wedgeWidth, height = diameter / 2))
                    if (picked != null && picked != book.bookId) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
                    }
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val c = center
                val r = size.minDimension / 2f
                val line = 2.dp.toPx()
                for (i in 0 until count) {
                    val a = Math.toRadians((i * sweep - sweep / 2f - 90f).toDouble())
                    drawLine(
                        color = colors.background,
                        start = c,
                        end = Offset(c.x + r * kotlin.math.cos(a).toFloat(), c.y + r * sin(a).toFloat()),
                        strokeWidth = line,
                    )
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(colors.primary, radius = size.minDimension / 2f - 2.dp.toPx(), style = Stroke(4.dp.toPx()))
        }
        Box(
            Modifier
                .size(44.dp)
                .background(colors.card, CircleShape)
                .border(3.dp, colors.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            LucideIcon("BookMarked", contentDescription = null, tint = colors.primary, size = 20.dp)
        }
    }
}

@Composable
private fun SliceCover(book: WantToReadBook, modifier: Modifier) {
    var failed by remember(book.cover) { mutableStateOf(false) }
    if (book.cover == null || failed) {
        BookCoverPlaceholder(title = book.title, authors = book.authors, seed = book.title ?: book.bookId.toString(), modifier = modifier)
    } else {
        AsyncImage(
            model = book.cover,
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
            onError = { failed = true },
        )
    }
}

/** The pointer at the top of the wheel, pointing down into it, bent [angle] degrees about its top. */
@Composable
private fun Pointer(angle: () -> Float, modifier: Modifier) {
    val colors = OttershelfTheme.colors
    Canvas(
        modifier.graphicsLayer {
            rotationZ = angle()
            transformOrigin = TransformOrigin(0.5f, 0.1f)
        },
    ) {
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width / 2f, size.height)
            close()
        }
        drawPath(path, colors.primary)
        drawPath(path, colors.background, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun CloseButton(onClose: () -> Unit, modifier: Modifier) {
    val colors = OttershelfTheme.colors
    val label = stringResource(R.string.nextread_close)
    Box(
        modifier
            .size(44.dp)
            .clip(RoundedCornerShape(OttershelfTheme.radii.md))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        LucideIcon("X", contentDescription = label, tint = colors.mutedForeground, size = 22.dp)
    }
}

/** A wedge of [sweep] degrees from the centre, centred on straight up. */
private fun wedgeShape(sweep: Float) = GenericShape { size, _ ->
    val r = size.minDimension / 2f
    val c = Offset(size.width / 2f, size.height / 2f)
    moveTo(c.x, c.y)
    arcTo(
        rect = androidx.compose.ui.geometry.Rect(c, r),
        startAngleDegrees = -90f - sweep / 2f,
        sweepAngleDegrees = sweep,
        forceMoveTo = false,
    )
    close()
}

/** Degrees clockwise from the +x axis (screen y points down). */
private fun angleOf(o: Offset): Float = Math.toDegrees(atan2(o.y, o.x).toDouble()).toFloat()

/** [delta] wrapped to -180..180, the way the finger went. */
private fun shortest(delta: Float): Float = ((delta % 360f + 540f) % 360f) - 180f

/** The Spin button's push: a few turns either way of clockwise, never the same twice. */
private fun randomSpeed(): Float = Wheel.MIN_SPEED + Random.nextFloat() * (Wheel.MAX_SPEED * 0.7f - Wheel.MIN_SPEED)

/**
 * The decay's curve over [seconds], as an easing: a tween with it slows exactly as
 * `exponentialDecay(Wheel.FRICTION)` would, so a caught spin looks like any other until the peg.
 */
private fun decayEasing(seconds: Float) = Easing { u ->
    val total = 1f - exp(-Wheel.DECAY_RATE * seconds)
    if (total <= 0f) u else (1f - exp(-Wheel.DECAY_RATE * seconds * u)) / total
}

/** The least time between two haptic ticks. */
private const val TICK_GAP_MS = 35L
