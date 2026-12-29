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

internal val Forest = Color(0xFF00563D)
internal val Jade = Color(0xFF00865F)
internal val Mist = Color(0xFFF3F7F5)
internal val Rule = Color(0xFFE4EBE7)
internal val Slate = Color(0xFF616C68)
internal val Coral = Color(0xFFD45B3B)

@Composable
internal fun Copy(value: String, size: Int = 15, color: Color = DarkInk,
                  weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier,
                  lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Start) {
    Text(value, modifier, color, fontSize = size.sp, fontFamily = GoogleSans, fontWeight = weight,
        letterSpacing = (if (size >= 25) -.035f * size else -.12f).sp,
        lineHeight = (size * 1.32f).sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
        textAlign = align)
}

@Composable
internal fun Glyph(icon: Int, tint: Color = DarkInk, size: Int = 22, rotate: Float = 0f) {
    Icon(painterResource(icon), null, Modifier.size(size.dp).rotate(rotate), tint)
}

@Composable
internal fun RoundAction(icon: Int, desc: String, rotation: Float = 0f, dot: Boolean = false,
                         action: () -> Unit) {
    IconButton(action, Modifier.semantics { contentDescription = desc }) {
        Box(Modifier.size(42.dp).background(Color.White.copy(alpha = .86f), CircleShape)
            .border(1.dp, Rule, CircleShape), contentAlignment = Alignment.Center) {
            Glyph(icon, rotate = rotation)
            if (dot) Box(Modifier.offset(7.dp, (-8).dp).size(9.dp)
                .background(Coral, CircleShape).border(1.dp, Color.White, CircleShape))
        }
    }
}

@Composable
internal fun Group(title: String, link: String? = null, action: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Copy(title, 21, weight = FontWeight.Medium, modifier = Modifier.weight(1f).semantics { heading() })
        if (link != null) Box(Modifier.clickable(role = Role.Button, onClick = action)
            .heightIn(min = 48.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Copy(link, 14, Forest, FontWeight.Medium)
        }
    }
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, tint: Color = Color.White, pad: Int = 17,
                   content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(tint)
        .border(1.dp, if (tint == Color.White) Rule else Color.Transparent, shape)
        .padding(pad.dp), content = content)
}

@Composable
internal fun Space(height: Int = 12) = Spacer(Modifier.height(height.dp))

@Composable
internal fun Options(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(16.dp)).padding(4.dp)) {
        labels.forEachIndexed { i, item ->
            val active = i == selected
            val fill by animateColorAsState(if (active) Forest else Color.Transparent)
            Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(fill)
                .clickable(role = Role.Tab) { onSelect(i) }.semantics { this.selected = active }
                .heightIn(min = 41.dp).padding(5.dp), contentAlignment = Alignment.Center) {
                Copy(item, 14, if (active) Color.White else Slate, FontWeight.Medium, align = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun Primary(label: String, enabled: Boolean = true, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 55.dp).clip(RoundedCornerShape(16.dp))
        .background(if (enabled) Emerald else Mist).clickable(enabled, role = Role.Button, onClick = action)
        .padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Copy(label, 17, if (enabled) Color.White else Slate, modifier = Modifier.weight(1f))
        Glyph(R.drawable.arrow, if (enabled) Color.White else Slate)
    }
}

@Composable
internal fun Input(value: String, hint: String, money: Boolean = false, icon: Int? = null,
                   send: (() -> Unit)? = null, update: (String) -> Unit) {
    val focus = LocalFocusManager.current
    BasicTextField(value, { if (it.length <= 180) update(if (money) normalizeAmount(it) else it) },
        Modifier.fillMaxWidth().semantics { contentDescription = hint }.then(
            if (send != null) Modifier.padding(3.dp).aiFrame(19)
            else Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White).border(1.dp, Hairline, RoundedCornerShape(16.dp))
        ),
        singleLine = true, textStyle = TextStyle(color = DarkInk, fontFamily = GoogleSans, fontSize = 16.sp),
        visualTransformation = if (money && parsePaise(value) != null) IndianCurrency else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (money) KeyboardType.Decimal else KeyboardType.Text,
            imeAction = if (send == null) ImeAction.Done else ImeAction.Send),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }, onSend = { send?.invoke() }),
        cursorBrush = SolidColor(Forest),
        decorationBox = { inner ->
            Row(Modifier.heightIn(min = 54.dp).padding(start = 15.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (money) Copy("₹", 19, Forest, modifier = Modifier.padding(end = 10.dp))
                if (icon != null) { Glyph(icon, if (send != null) AiEmerald else Slate, 19); Spacer(Modifier.width(10.dp)) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Copy(hint, 15, Slate, lines = 1)
                    inner()
                }
                if (icon == R.drawable.search && value.isNotEmpty()) {
                    IconButton({ update("") }, Modifier.semantics { contentDescription = "Clear search" }) {
                        Glyph(R.drawable.xmark, Slate, 18)
                    }
                }
                if (send != null) IconButton(send, enabled = value.isNotBlank(),
                    modifier = Modifier.semantics { contentDescription = "Send" }) {
                    Box(Modifier.size(38.dp).background(if (value.isBlank()) AiMint else AiEmerald, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Glyph(R.drawable.arrow, if (value.isBlank()) AiEmerald else Color.White, 21, -90f)
                    }
                }
            }
        })
}

internal val Category.icon: Int get() = when (this) {
    Category.Food -> R.drawable.fork
    Category.Grocery -> R.drawable.cart
    Category.Travel -> R.drawable.car
    Category.Home -> R.drawable.house
    Category.Shopping -> R.drawable.bag
    Category.Bills -> R.drawable.calendar
    Category.Health -> R.drawable.pulse
    Category.Income -> R.drawable.wallet
    Category.Leisure -> R.drawable.play
    Category.Contacts -> R.drawable.person
    Category.Other -> R.drawable.dots
}
internal val Category.hue: Color get() = when (this) {
    Category.Food -> Color(0xFFE57835)
    Category.Grocery -> Color(0xFF439B51)
    Category.Travel -> Color(0xFF4975C8)
    Category.Home -> Color(0xFF008865)
    Category.Shopping -> Color(0xFF9761C7)
    Category.Bills -> Color(0xFFDAA02D)
    Category.Health -> Color(0xFFCA4167)
    Category.Income -> Jade
    Category.Leisure -> Color(0xFF14899D)
    Category.Contacts -> Forest
    Category.Other -> Slate
}

@Composable
internal fun PaymentRow(row: Payment, caption: String, amount: String = signed(row.amount),
                        hidden: Boolean = false, click: (() -> Unit)? = null) {
    val group = row.category
    Row(Modifier.fillMaxWidth().then(if (click == null) Modifier else Modifier.clickable { click() })
        .padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(43.dp).background(group.hue.copy(.12f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center) { Glyph(group.icon, group.hue) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Copy(row.label, 16, weight = FontWeight.Medium, lines = 1)
            Copy(caption, 13, Slate, lines = 2)
        }
        Copy(if (hidden) "••••" else amount, 15, if (row.credit) AccentGreen else DarkInk, FontWeight.Medium,
            Modifier.widthIn(max = 154.dp), align = TextAlign.End)
    }
}

@Composable
internal fun Stat(label: String, amount: String, color: Color = DarkInk) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Copy(label, 14, Slate, modifier = Modifier.weight(1f).padding(end = 6.dp))
        Copy(amount, 16, color, FontWeight.Medium, Modifier.widthIn(max = 188.dp), align = TextAlign.End)
    }
}
