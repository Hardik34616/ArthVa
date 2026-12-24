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

@Composable
internal fun Insights(engine: FinanceEngine, days: Int, period: (Int) -> Unit, go: (Destination) -> Unit) {
    val rows = engine.last(days)
    val forecast = engine.outlook
    val categories = rows.spending()
    val total = rows.totals().spent
    var selected by remember(engine, days) { mutableStateOf<Category?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Space(6)
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Copy("Spending", 17, Slate, modifier = Modifier.weight(1f))
                Period(days, period)
            }
            Copy(total.inr(), 30, weight = FontWeight.Medium)
            Space(16)
            if (categories.isEmpty()) Copy("No expenses recorded for this period.", 14, Slate)
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                categories.forEach { (category, value) ->
                    Box(Modifier.weight(value.toFloat()).height(23.dp).clip(RoundedCornerShape(6.dp))
                        .background(category.hue).clickable { selected = if (category == selected) null else category })
                }
            }
            Space(9)
            categories.forEach { (category, amount) ->
                Row(Modifier.fillMaxWidth().clickable { selected = if (category == selected) null else category }
                    .heightIn(min = 47.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(category.hue, CircleShape))
                    Copy(category.title, 15, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                    Copy((amount * 100.0 / total).roundToInt().toString() + "%", 13, Slate, modifier = Modifier.padding(end = 12.dp))
                    Copy(amount.inr(), 15, weight = FontWeight.Medium)
                }
                AnimatedVisibility(selected == category) {
                    Column(Modifier.padding(start = 18.dp)) {
                        rows.filter { it.category == category }.forEach {
                            PaymentRow(it, it.date.shortDate())
                        }
                    }
                }
            }
        }
        Space()
        Group("30-day forecast", "What if") { go(Destination.Twin) }
        if (engine.hasInputs) {
            Panel {
                Copy(if (forecast.knownBalance) "Projected balance" else "Projected net flow", 14, Slate)
                Copy(forecast.closing?.inr() ?: signed(forecast.net), 28, Forest, FontWeight.Medium)
                BalancePlot(forecast.path, engine.today)
                Space(14)
                Stat("Expected income", forecast.income.inr(), Forest)
                Stat("Expected expenses", forecast.expenses.inr())
                Stat("Of which recurring", forecast.commitments.inr())
                HorizontalDivider(color = Rule)
                Stat("Net cash flow", signed(forecast.net), if (forecast.net < 0) Danger else Forest)
                Space(6)
                Copy(engine.method, 13, Slate)
            }
            Space()
            Group("Financial health")
            Panel {
                Stat("Projected savings rate", forecast.savingsPercent?.let { "$it%" } ?: "—")
                Stat("Cash buffer", forecast.bufferDays?.let { "$it days" } ?: "—")
                Stat("Fixed costs / income", forecast.fixedPercent?.let { "$it%" } ?: "—")
                Space(6)
                Copy("Buffer uses your current balance and projected daily expenses. Ratios need positive income.", 13, Slate)
            }
        } else Copy("Add estimates in Profile or a transaction to see forecasts and health indicators.", 15, Slate)
        Space()
        Group("Recurring payments")
        Copy("Estimated from at least three similar payments to the same merchant.", 14, Slate)
        Space(6)
        if (engine.bills.isEmpty()) Note("No recurring payments detected yet.")
        engine.bills.forEach { item ->
            PaymentRow(item.last, item.frequency + " · Next " + item.next.shortDate(), abs(item.last.amount).inr())
            HorizontalDivider(color = Rule)
        }
        Space(18)
        Primary("View alerts") { go(Destination.Alerts) }
        Space(16)
    }
}

@Composable
internal fun AlertFeed(engine: FinanceEngine) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Space(8)
        engine.alerts().forEach { notice ->
            Panel(tint = if (notice.warning) Color(0xFFFFF1E9) else Leaf) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(if (notice.warning) R.drawable.bell else R.drawable.spark,
                        if (notice.warning) Coral else Forest, 20)
                    Copy(notice.title, 17, weight = FontWeight.Medium, modifier = Modifier.padding(start = 9.dp))
                }
                Space(6)
                Copy(notice.body, 15)
            }
            Space()
        }
        Copy("Alerts use your selected goals and your local data." +
            " Estimates update when you change the inputs.", 14, Slate)
    }
}

@Composable
internal fun Simulator(engine: FinanceEngine) {
    var days by rememberSaveable { mutableIntStateOf(30) }
    var change by rememberSaveable { mutableStateOf(Change.Purchase) }
    var raw by rememberSaveable { mutableStateOf("5000") }
    val value = parsePaise(raw)
    val base = engine.forecast(days)
    val error = when {
        value == null || value <= 0L -> "Enter a positive amount with up to two decimal places."
        change == Change.Cut && value > engine.flexible -> "Estimated flexible spending is " + engine.flexible.inr() + " per month."
        change == Change.Loss && value > engine.outlook.income -> "Expected monthly income is " + engine.outlook.income.inr() + "."
        else -> null
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Space()
        Copy("Try a change", 25, weight = FontWeight.Medium)
        Copy("Explore a scenario without changing your saved data.", 15, Slate)
        Space(15)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Change.entries.forEach { item ->
                val active = change == item
                Copy(item.title, 14, if (active) Color.White else DarkInk, modifier = Modifier.clip(CircleShape)
                    .background(if (active) Forest else Mist).clickable { change = item }
                    .semantics { selected = active }.padding(horizontal = 14.dp, vertical = 12.dp))
            }
        }
        Space(18)
        Copy(if (change == Change.Purchase) "Purchase amount today" else "Monthly change", 14, Slate)
        Space(7)
        Input(raw, "Enter amount", money = true) { raw = it }
        if (error != null) Note(error, true)
        else {
            val after = engine.forecast(days, change, value!!)
            val difference = after.net - base.net
            Space(17)
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Copy(if (after.knownBalance) "Projected balance" else "Net cash flow", 15, Slate,
                        modifier = Modifier.weight(1f))
                    Period(days, { days = it }, true)
                }
                Copy(after.closing?.inr() ?: signed(after.net), 29, DarkInk, FontWeight.Medium)
                Copy(signed(difference) + " vs. current plan", 15, if (difference < 0) Danger else Forest)
                Space(7)
                BalancePlot(after.path, engine.today, base.path)
                Space(10)
                Copy("Green shows your scenario. Dashes show the current plan.", 13, Slate)
                Space(9)
                HorizontalDivider(color = Rule)
                Stat("Current plan", base.closing?.inr() ?: signed(base.net))
                Stat("Scenario", after.closing?.inr() ?: signed(after.net))
                after.lowest?.let { Stat("Lowest balance", it.inr(), if (it < 0) Danger else Forest) }
                val index = after.path.indexOfFirst { it < 0 }
                if (after.knownBalance && index >= 0)
                    Note("First projected shortfall on " + engine.today.plusDays(index.toLong()).shortDate() + ".", true)
                if (change == Change.Emi) Note("First payment in 30 days, then every 30 days.")
            }
            Space()
            Copy(engine.method, 13, Slate)
        }
        Space(18)
    }
}

@Composable
internal fun AskArthu(engine: FinanceEngine) {
    var input by rememberSaveable { mutableStateOf("") }
    val replies = remember(engine) { mutableStateListOf<Pair<String, String>>() }
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    fun ask(text: String) {
        if (text.isBlank()) return
        replies.add(text.trim() to engine.answer(text))
        input = ""
        focus.clearFocus()
    }
    LaunchedEffect(scroll.maxValue) { if (replies.isNotEmpty()) scroll.animateScrollTo(scroll.maxValue) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)) {
            Space(15)
            Image(painterResource(R.drawable.mascot), null, Modifier.align(Alignment.CenterHorizontally).height(118.dp))
            Space()
            Copy("What’s on your mind?", 25, weight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth(), align = TextAlign.Center)
            Space(6)
            Copy("Offline answers about your entries" +
                ", recurring bills and forecasts.", 15, Slate, modifier = Modifier.fillMaxWidth(), align = TextAlign.Center)
            Space(18)
            listOf("Where did I spend the most this month?", "What payments are coming due?",
                "What if I buy a ₹12,000 phone?", "How much did I save last month?").forEach {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Mist)
                    .clickable { ask(it) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Copy(it, 15, Forest, modifier = Modifier.weight(1f))
                    Glyph(R.drawable.up_right, Forest, 18)
                }
                Space(8)
            }
            replies.forEach { (q, response) ->
                Space(12)
                Copy(q, 15, Color.White, modifier = Modifier.align(Alignment.End).padding(start = 36.dp)
                    .background(Forest, RoundedCornerShape(19.dp)).padding(15.dp))
                Space()
                Copy(response, 16, modifier = Modifier.padding(end = 28.dp)
                    .background(Leaf, RoundedCornerShape(19.dp)).padding(15.dp))
            }
            Space()
        }
        Space(8)
        Input(input, "Ask about your money", send = { ask(input) }) { input = it }
    }
}
