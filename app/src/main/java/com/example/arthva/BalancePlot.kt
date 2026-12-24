package com.example.arthva

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.example.arthva.ui.theme.*
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput

@Composable
internal fun BalancePlot(
    values: List<Long>,
    start: LocalDate,
    reference: List<Long>? = null,
    hidden: Boolean = false,
    height: Int = 130,
    bandLow: List<Long>? = null,
    bandHigh: List<Long>? = null,
    secondaryReference: List<Long>? = null
) {
    val range = values + reference.orEmpty() + bandLow.orEmpty() + bandHigh.orEmpty() + secondaryReference.orEmpty()
    val low = range.min()
    val high = range.max()
    var selected by remember(values, start) { mutableIntStateOf(-1) }
    val focus = if (selected < 0) values.lastIndex else selected
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(start, values.size) {
        selected = -1
        reveal.snapTo(0f)
        reveal.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth
            Canvas(Modifier.fillMaxWidth().height(height.dp)
                .semantics {
                    contentDescription = if (hidden) "Hidden trend" else
                        "From " + values.first().inr() + " to " + values.last().inr() +
                            ". Minimum " + low.inr() + ", maximum " + high.inr()
                }
                .pointerInput(values.size) {
                    detectTapGestures { point ->
                        val index = (point.x / size.width * values.lastIndex).roundToInt().coerceIn(values.indices)
                        selected = if (index == selected) -1 else index
                    }
                }.pointerInput(values.size) {
                    detectHorizontalDragGestures { event, _ ->
                        selected = (event.position.x / size.width * values.lastIndex).roundToInt().coerceIn(values.indices)
                    }
                }) {
                val edge = 6.dp.toPx()
                val top = 16.dp.toPx()
                val base = size.height - 9.dp.toPx()
                val lastIdx = values.lastIndex.coerceAtLeast(1)
                fun x(i: Int) = edge + (size.width - edge * 2) * i / lastIdx
                fun y(number: Long): Float {
                    val fraction = if (high == low) .5f else (number - low).toFloat() / (high - low)
                    return base - (base - top) * (.5f + (fraction - .5f) * reveal.value)
                }
                val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                for (line in 0..3) {
                    val level = top + (base - top) * line / 3
                    drawLine(Rule, Offset(0f, level), Offset(size.width, level), .9.dp.toPx(), pathEffect = dash)
                }
                fun curve(series: List<Long>): Path = Path().apply {
                    moveTo(x(0), y(series.first()))
                    for (i in 1..series.lastIndex) {
                        val middle = (x(i - 1) + x(i)) / 2
                        cubicTo(middle, y(series[i - 1]), middle, y(series[i]), x(i), y(series[i]))
                    }
                }
                if (bandLow != null && bandHigh != null && bandLow.size == values.size && bandHigh.size == values.size) {
                    val band = Path().apply {
                        moveTo(x(0), y(bandHigh.first()))
                        for (i in 1..bandHigh.lastIndex) {
                            val middle = (x(i - 1) + x(i)) / 2
                            cubicTo(middle, y(bandHigh[i - 1]), middle, y(bandHigh[i]), x(i), y(bandHigh[i]))
                        }
                        for (i in bandLow.lastIndex downTo 1) {
                            val middle = (x(i) + x(i - 1)) / 2
                            if (i == bandLow.lastIndex) lineTo(x(i), y(bandLow[i]))
                            cubicTo(middle, y(bandLow[i]), middle, y(bandLow[i - 1]), x(i - 1), y(bandLow[i - 1]))
                        }
                        close()
                    }
                    drawPath(band, Color(0x2200865F))
                }
                val active = curve(values)
                val shade = Path().apply {
                    addPath(active)
                    lineTo(x(values.lastIndex), size.height)
                    lineTo(edge, size.height)
                    close()
                }
                drawPath(shade, Brush.verticalGradient(listOf(Color(0x5543D69E), Color(0x0239CA91)), top, size.height))
                if (reference != null) drawPath(curve(reference), Color(0xFF91979F),
                    style = Stroke(1.8.dp.toPx(), pathEffect = dash))
                if (secondaryReference != null) drawPath(curve(secondaryReference), Coral,
                    style = Stroke(1.8.dp.toPx(), pathEffect = dash))
                drawPath(active, Jade, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val point = Offset(x(focus), y(values[focus]))
                if (selected >= 0) drawLine(Jade, point, Offset(point.x, size.height), 1.dp.toPx(), pathEffect = dash)
                drawCircle(Jade.copy(.12f), 9.dp.toPx(), point)
                drawCircle(Color.White, 5.6.dp.toPx(), point)
                drawCircle(Jade, 3.9.dp.toPx(), point)
            }
            if (selected >= 0 && !hidden) {
                val offset = ((width - 145.dp) * focus / values.lastIndex.coerceAtLeast(1)).coerceAtLeast(0.dp)
                val above = values[focus] < low + (high - low) / 2
                Copy(start.plusDays(focus.toLong()).shortDate() + " · " + values[focus].inr(), 12, Color.White,
                    modifier = Modifier.align(if (above) Alignment.TopStart else Alignment.BottomStart)
                        .offset(x = offset).background(Emerald, RoundedCornerShape(9.dp))
                        .padding(horizontal = 9.dp, vertical = 5.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in 0..3) Copy(start.plusDays((values.lastIndex * i / 3).toLong()).shortDate(), 12, Slate)
        }
    }
}

