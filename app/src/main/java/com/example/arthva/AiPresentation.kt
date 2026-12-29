package com.example.arthva

import android.graphics.Matrix
import android.graphics.SweepGradient
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arthva.ui.theme.GoogleSans

internal val AiEmerald = Color(0xFF006347)
internal val AiMint = Color(0xFFE3F6EE)
private val spectrum = intArrayOf(0xff00855f.toInt(), 0xff7cd9b0.toInt(), 0xffc7f4d9.toInt(),
    0xff3db98e.toInt(), 0xff007854.toInt(), 0xff90dfc5.toInt(), 0xff00855f.toInt())

// Only the outline moves. The card, text, focus target and corners remain stationary.
@Composable
internal fun Modifier.aiFrame(radius: Int = 22, busy: Boolean = false): Modifier {
    val cycle = rememberInfiniteTransition(label = "Arthu light")
    val angle = cycle.animateFloat(0f, 360f, infiniteRepeatable(
        tween(if (busy) 2400 else 9200, easing = LinearEasing)), label = "Outline")
    return this.drawWithCache {
        val gradient = SweepGradient(size.width / 2, size.height / 2, spectrum, null)
        val matrix = Matrix()
        val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = gradient
            style = android.graphics.Paint.Style.STROKE
        }
        val r = radius.dp.toPx()
        val edge = 0.8.dp.toPx()
        val halo = 7.dp.toPx()
        onDrawBehind {
            matrix.setRotate(angle.value, size.width / 2, size.height / 2)
            gradient.setLocalMatrix(matrix)
            drawIntoCanvas { canvas ->
                stroke.alpha = 32
                stroke.strokeWidth = halo
                canvas.nativeCanvas.drawRoundRect(edge, edge, size.width-edge, size.height-edge, r, r, stroke)
                stroke.alpha = 255
                stroke.strokeWidth = edge * 2
                canvas.nativeCanvas.drawRoundRect(edge, edge, size.width-edge, size.height-edge, r, r, stroke)
            }
        }
    }.padding(1.5.dp).background(
        Brush.verticalGradient(listOf(Color(0xFFF3FCF7), Color.White)), RoundedCornerShape((radius-1).dp))
}

private val marker = Regex("""^(?:[-*•▪–]|\d+[.)])\s+""")
private val inlineMetric = Regex("""(?:[+−-]?₹\s*[\d,]+(?:\.\d+)?|\b\d+(?:\.\d+)?(?:%|/100|[×x]\b))""")
private val emphasis = Regex("""\*\*(.+?)\*\*|__(.+?)__""")
internal data class AiLine(val text: String, val bullet: Boolean, val heading: Boolean)

internal fun aiLines(raw: String): List<AiLine> = raw.replace(Regex("""[ \t]+[•▪]\s+"""), "\n• ")
    .lineSequence().map(String::trim).filter { it.isNotBlank() && !it.startsWith("```") && it != "---" }
    .map { line ->
        val heading = line.startsWith('#') || (line.length < 65 && line.startsWith("**") && line.endsWith("**"))
        AiLine(line.trimStart('#').trim().replaceFirst(marker, "").replace("`", ""), marker.containsMatchIn(line), heading)
    }.toList()

internal fun stripAiMarkdown(raw: String) = aiLines(raw).joinToString("\n") {
    it.text.replace("**", "").replace("__", "")
}

private fun richLine(raw: String) = buildAnnotatedString {
    var pos = 0
    for (m in emphasis.findAll(raw)) {
        append(raw.substring(pos, m.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(m.value.drop(2).dropLast(2)) }
        pos = m.range.last + 1
    }
    append(raw.substring(pos))
    inlineMetric.findAll(toAnnotatedString().text).forEach {
        addStyle(SpanStyle(color = AiEmerald, fontWeight = FontWeight.Medium), it.range.first, it.range.last + 1)
    }
}

@Composable
internal fun AiText(value: String, brief: Boolean = false, language: ArthuLanguage = ArthuLanguage.English) {
    val lines = remember(value) { aiLines(value) }
    val reveal = remember(value) { Animatable(0f) }
    LaunchedEffect(value) { reveal.animateTo(1f, tween(620, easing = LinearOutSlowInEasing)) }
    val labels = when (language) {
        ArthuLanguage.English -> listOf("Cash flow", "Worth watching", "This week")
        ArthuLanguage.Hindi -> listOf("आय और खर्च", "ध्यान दें", "इस हफ़्ते")
        ArthuLanguage.Marathi -> listOf("जमा आणि खर्च", "लक्ष द्या", "या आठवड्यात")
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (brief) 16.dp else 9.dp)) {
        lines.forEachIndexed { index, line ->
            val styled = remember(line.text) { richLine(line.text) }
            Row(Modifier.fillMaxWidth().graphicsLayer {
                val progress = (reveal.value * 1.45f - index.coerceAtMost(3) * .15f).coerceIn(0f, 1f)
                alpha = progress
                translationY = (1f - progress) * 8.dp.toPx()
            }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val section = brief && lines.size == 3
                if (section) {
                    Box(Modifier.size(27.dp).background(AiMint, RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center) {
                        Glyph(listOf(R.drawable.pulse, R.drawable.bell, R.drawable.calendar)[index], AiEmerald, 15)
                    }
                } else if (line.bullet) {
                    Box(Modifier.padding(top = 9.dp).size(5.dp).background(AiEmerald, RoundedCornerShape(3.dp)))
                }
                Column(Modifier.weight(1f)) {
                    if (section) {
                        Copy(labels[index], 15, AiEmerald, FontWeight.Medium)
                        Space(3)
                    }
                    Text(styled, color = Color(0xFF192F26), fontFamily = GoogleSans,
                        fontWeight = if (line.heading) FontWeight.Medium else FontWeight.Normal,
                        fontSize = if (line.heading) 17.sp else 15.sp, lineHeight = 22.sp)
                }
            }
        }
    }
}
