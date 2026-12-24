package com.example.arthva

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arthva.ui.theme.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun Insights(
    engine: FinanceEngine,
    days: Int,
    period: (Int) -> Unit,
    go: (Destination) -> Unit,
    model: ProfileViewModel? = null
) {
    val rows = engine.last(days)
    val categories = rows.spending()
    val total = rows.totals().spent
    val health = remember(engine) { engine.healthBreakdown() }
    val uf = remember(engine) { engine.uncertaintyForecast(30) }
    val backtest = remember(engine) { engine.backtestForecast() }
    val anomalies = remember(engine, days) { engine.anomaliesAndLeakage(days) }
    val weekdays = remember(engine, days) { engine.spendingByWeekday(days) }
    val unknownCount = remember(engine) {
        engine.history.count { !it.credit && it.category == Category.Other }
    }
    var selected by remember(engine, days) { mutableStateOf<Category?>(null) }

    val aiReady = model?.aiSettings?.isReady() == true
    val stressColor = when (health.level) {
        StressLevel.Calm -> AccentGreen
        StressLevel.Watch -> Color(0xFFB7791F)
        StressLevel.High -> Danger
    }
    val stressTint = when (health.level) {
        StressLevel.Calm -> Leaf
        StressLevel.Watch -> Color(0xFFFFF8E6)
        StressLevel.High -> Color(0xFFFFF1E9)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Space(6)

        // 1. AI Personalized Brief Card
        if (model != null) {
            Panel(tint = Color(0xFFE7F7EF), pad = 16) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(R.drawable.spark, Forest, 19)
                    Copy("Arthu’s AI Brief", 16, Forest, FontWeight.Medium, Modifier.weight(1f).padding(start = 7.dp))
                    if (aiReady) {
                        val badge = model.aiBrief?.providerTitle ?: model.aiSettings.preferred.shortTitle
                        Text(
                            badge,
                            color = Forest,
                            fontFamily = GoogleSans,
                            fontSize = 11.sp,
                            modifier = Modifier.background(Color.White, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
                Space(6)
                when {
                    !aiReady -> {
                        Copy(
                            "Connect Groq, Google AI, or OpenRouter in Profile → ArthVa Intelligence for personalized AI briefs, merchant auto-tagging, and live Q&A.",
                            13, Emerald
                        )
                        Space(8)
                        TextButton({ model.navigate(Stage.Intelligence) }, contentPadding = PaddingValues(0.dp)) {
                            Copy("Open ArthVa Intelligence →", 14, Forest, FontWeight.Medium)
                        }
                    }
                    model.aiBriefBusy -> {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = Emerald, strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Copy("Analyzing your latest cash flow…", 13, Emerald)
                        }
                    }
                    model.aiBrief != null -> {
                        AiText(model.aiBrief!!.text, 14, DarkInk)
                        Space(6)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ model.refreshAiBrief(engine) }, contentPadding = PaddingValues(0.dp)) {
                                Copy("Refresh brief", 13, Forest, FontWeight.Medium)
                            }
                            if (unknownCount > 0) {
                                Spacer(Modifier.width(12.dp))
                                TextButton(
                                    { model.categorizeUnknownMerchants() },
                                    enabled = !model.aiCategorizeBusy,
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Copy(
                                        if (model.aiCategorizeBusy) "Tagging…" else "AI tag $unknownCount unknown",
                                        13, Forest, FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Copy("Generate a personalized 3-bullet summary from your real balances, bills, and anomalies.", 13, Emerald)
                        Space(8)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = { model.refreshAiBrief(engine) },
                                colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = Color.White),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text("Generate brief", fontFamily = GoogleSans, fontSize = 13.sp)
                            }
                            if (unknownCount > 0) {
                                TextButton(
                                    { model.categorizeUnknownMerchants() },
                                    enabled = !model.aiCategorizeBusy,
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Copy(
                                        if (model.aiCategorizeBusy) "Tagging…" else "AI tag $unknownCount unknown",
                                        13, Forest, FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
                model.aiCategorizeStatus?.let {
                    Space(4)
                    Copy(it, 12, Forest)
                }
            }
            Space()
        }

        // 2. Financial Stress Radar & Safe-to-Spend Today
        if (engine.hasInputs) {
            Panel(tint = stressTint, pad = 17) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Copy("Financial Stress Radar", 15, Slate)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Copy("${health.score}", 34, DarkInk, FontWeight.Medium)
                            Copy(" / 100", 15, Slate, modifier = Modifier.padding(bottom = 5.dp, start = 2.dp))
                        }
                    }
                    Text(
                        health.level.title,
                        color = stressColor,
                        fontFamily = GoogleSans,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.background(Color.White, CircleShape)
                            .border(1.dp, stressColor.copy(alpha = 0.4f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                Space(6)
                LinearProgressIndicator(
                    progress = { health.score / 100f },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                    color = stressColor,
                    trackColor = Color.White.copy(alpha = 0.8f)
                )
                Space(8)
                Copy(health.topDriver, 13, DarkInk)
                health.safeToSpendToday?.let { safe ->
                    Space(10)
                    HorizontalDivider(color = Rule)
                    Stat("Safe to spend today", safe.inr(), if (safe < 0) Danger else Forest)
                }
                Space(4)
                ScorePillRow("Buffer", health.bufferScore, 30, "Savings", health.savingsScore, 25)
                Space(4)
                ScorePillRow("Fixed ratio", health.fixedScore, 25, "Stability", health.stabilityScore, 20)
            }
            Space()
        }

        // 3. Spending Breakdown + Weekday strip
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
            if (weekdays.any { it.second > 0L }) {
                Space(12)
                HorizontalDivider(color = Rule)
                Space(10)
                Copy("By day of week", 13, Slate)
                Space(8)
                val maxDay = weekdays.maxOf { it.second }.coerceAtLeast(1L)
                Row(
                    Modifier.fillMaxWidth().height(64.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    weekdays.forEach { (label, amt) ->
                        val frac = (amt.toFloat() / maxDay.toFloat()).coerceIn(0.08f, 1f)
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.fillMaxWidth().height((42f * frac).dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (amt == maxDay) Emerald else Jade.copy(alpha = 0.28f))
                            )
                            Spacer(Modifier.height(4.dp))
                            Copy(label, 11, Slate)
                        }
                    }
                }
            }
        }
        Space()

        // 4. 30-day Uncertainty Forecast + Backtest Check
        Group("30-day forecast", "What if") { go(Destination.Twin) }
        if (engine.hasInputs) {
            Panel {
                Copy(if (uf.knownBalance) "Projected balance (p10–p90 range)" else "Projected net flow", 14, Slate)
                Copy(
                    if (uf.knownBalance) uf.midPath.last().inr() else signed(uf.expectedIncome - uf.expectedExpenses),
                    28, Forest, FontWeight.Medium
                )
                if (uf.knownBalance) {
                    Copy("Likely range: ${uf.lowPath.last().inr()} to ${uf.highPath.last().inr()}", 13, Slate)
                }
                BalancePlot(
                    values = uf.midPath,
                    start = engine.today,
                    bandLow = uf.lowPath,
                    bandHigh = uf.highPath
                )
                Space(12)
                Stat("Expected income", uf.expectedIncome.inr(), Forest)
                Stat("Expected expenses", uf.expectedExpenses.inr())
                Stat("Of which recurring", uf.commitments.inr())
                HorizontalDivider(color = Rule)
                Stat("Net cash flow", signed(uf.expectedIncome - uf.expectedExpenses),
                    if (uf.expectedIncome - uf.expectedExpenses < 0) Danger else Forest)
                if (backtest != null) {
                    Space(6)
                    HorizontalDivider(color = Rule)
                    Space(6)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Copy("Model check (${backtest.windowDays}d backtest)", 13, Slate, modifier = Modifier.weight(1f))
                        Copy("${backtest.accuracyPercent}% · MAE ${backtest.maeDailyPaise.inr()}/day", 13, Forest, FontWeight.Medium)
                    }
                }
                Space(6)
                Copy(uf.methodNote, 12, Slate)
            }
        } else Copy("Add estimates in Profile or a transaction to see forecasts and health indicators.", 15, Slate)

        // 5. Anomalies & Money Leakage
        Space()
        Group("Anomalies & leakage")
        if (anomalies.isEmpty()) {
            Note("No spending spikes, price hikes, or micro-spend leaks detected.")
        } else {
            anomalies.forEach { item ->
                Panel(tint = if (item.warning) Color(0xFFFFF1E9) else Mist, pad = 14) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Glyph(
                            if (item.warning) R.drawable.bell else R.drawable.spark,
                            if (item.warning) Coral else Forest, 18
                        )
                        Copy(item.title, 15, weight = FontWeight.Medium, modifier = Modifier.padding(start = 8.dp))
                    }
                    Space(4)
                    Copy(item.detail, 13, Slate)
                }
                Space(8)
            }
        }

        // 6. Recurring Payments
        Space(6)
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
private fun ScorePillRow(
    labelA: String, scoreA: Int, maxA: Int,
    labelB: String, scoreB: Int, maxB: Int
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(Triple(labelA, scoreA, maxA), Triple(labelB, scoreB, maxB)).forEach { (label, score, max) ->
            Row(
                Modifier.weight(1f).background(Color.White.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Copy(label, 12, Slate, modifier = Modifier.weight(1f))
                Copy("$score/$max", 12, DarkInk, FontWeight.Medium)
            }
        }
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
        Copy("Alerts use your selected goals and your local data. Estimates update when you change the inputs.", 14, Slate)
    }
}

@Composable
internal fun Simulator(engine: FinanceEngine) {
    var compareMode by rememberSaveable { mutableStateOf(false) }
    var days by rememberSaveable { mutableIntStateOf(30) }
    var change by rememberSaveable { mutableStateOf(Change.Purchase) }
    var raw by rememberSaveable { mutableStateOf("5000") }
    var rawPlanA by rememberSaveable { mutableStateOf("24000") }
    var rawPlanB by rememberSaveable { mutableStateOf("4200") }
    var rawCutC by rememberSaveable { mutableStateOf("2500") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Space(4)
        Options(listOf("Single scenario", "Compare A · B · C"), if (compareMode) 1 else 0) {
            compareMode = it == 1
        }
        Space(12)
        if (!compareMode) {
            val value = parsePaise(raw)
            val base = engine.forecast(days)
            val error = when {
                value == null || value <= 0L -> "Enter a positive amount with up to two decimal places."
                change == Change.Cut && value > engine.flexible -> "Estimated flexible spending is " + engine.flexible.inr() + " per month."
                change == Change.Loss && value > engine.outlook.income -> "Expected monthly income is " + engine.outlook.income.inr() + "."
                else -> null
            }
            Copy("Try a change", 24, weight = FontWeight.Medium)
            Copy("Explore a scenario without changing your saved data.", 15, Slate)
            Space(14)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Change.entries.forEach { item ->
                    val active = change == item
                    Copy(item.title, 14, if (active) Color.White else DarkInk, modifier = Modifier.clip(CircleShape)
                        .background(if (active) Forest else Mist).clickable { change = item }
                        .semantics { selected = active }.padding(horizontal = 14.dp, vertical = 12.dp))
                }
            }
            Space(16)
            Copy(if (change == Change.Purchase) "Purchase amount today" else "Monthly change", 14, Slate)
            Space(7)
            Input(raw, "Enter amount", money = true) { raw = it }
            if (error != null) Note(error, true)
            else {
                val after = engine.forecast(days, change, value!!)
                val difference = after.net - base.net
                Space(16)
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
        } else {
            val buyAmt = parsePaise(rawPlanA) ?: 2400000L
            val emiAmt = parsePaise(rawPlanB) ?: 420000L
            val cutAmt = (parsePaise(rawCutC) ?: 250000L).coerceAtMost(engine.flexible.coerceAtLeast(0L))
            val horizon = days.coerceAtLeast(60)
            val planA = ComparisonPlan(
                "Plan A · Buy now",
                "One-time ${buyAmt.inr()} purchase today",
                listOf(ScenarioChange(Change.Purchase, buyAmt)),
                engine.simulateCompound(horizon, listOf(ScenarioChange(Change.Purchase, buyAmt)))
            )
            val planB = ComparisonPlan(
                "Plan B · EMI + save",
                "${emiAmt.inr()}/mo EMI + cut ${cutAmt.inr()}/mo spend",
                listOf(ScenarioChange(Change.Emi, emiAmt), ScenarioChange(Change.Cut, cutAmt)),
                engine.simulateCompound(horizon, listOf(ScenarioChange(Change.Emi, emiAmt), ScenarioChange(Change.Cut, cutAmt)))
            )
            val planC = ComparisonPlan(
                "Plan C · Income shock",
                "50% lower income stress test",
                listOf(ScenarioChange(Change.Loss, (engine.outlook.income / 2L).coerceAtLeast(0L))),
                engine.simulateCompound(horizon, listOf(ScenarioChange(Change.Loss, (engine.outlook.income / 2L).coerceAtLeast(0L))))
            )

            Copy("Financial Digital Twin", 24, weight = FontWeight.Medium)
            Copy("Compare three paths side by side over $horizon days.", 14, Slate)
            Space(10)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { Copy("Buy now", 12, Slate); Input(rawPlanA, "Amount", money = true) { rawPlanA = it } }
                Column(Modifier.weight(1f)) { Copy("EMI/mo", 12, Slate); Input(rawPlanB, "EMI", money = true) { rawPlanB = it } }
            }
            Space(8)
            Copy("Monthly spend cut for Plan B", 12, Slate)
            Input(rawCutC, "Cut/mo", money = true) { rawCutC = it }
            Space(12)
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Copy("Comparison horizon", 14, Slate, modifier = Modifier.weight(1f))
                    Period(horizon, { days = it }, true)
                }
                BalancePlot(
                    values = planB.forecast.path,
                    start = engine.today,
                    reference = planA.forecast.path,
                    secondaryReference = planC.forecast.path
                )
                Space(6)
                Copy("Green: Plan B (EMI + cut) · Grey dashed: Plan A (buy now) · Coral dashed: Plan C (50% income shock)", 12, Slate)
                Space(8)
                HorizontalDivider(color = Rule)
                listOf(planA, planB, planC).forEach { plan ->
                    Space(8)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Copy(plan.name, 14, DarkInk, FontWeight.Medium)
                            Copy(plan.description, 12, Slate)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Copy(plan.forecast.closing?.inr() ?: signed(plan.forecast.net), 15,
                                if ((plan.forecast.closing ?: plan.forecast.net) < 0) Danger else Forest,
                                FontWeight.Medium)
                            plan.forecast.lowest?.let { Copy("Low ${it.inr()}", 11, if (it < 0) Danger else Slate) }
                        }
                    }
                }
            }
        }
        Space(18)
    }
}

@Composable
internal fun AskArthu(
    engine: FinanceEngine,
    model: ProfileViewModel? = null,
    go: ((Destination) -> Unit)? = null
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    var input by rememberSaveable { mutableStateOf("") }
    val localReplies = remember { mutableStateListOf<ArthuMessage>() }
    val messages = model?.chatMessages ?: localReplies
    val busy = model?.chatBusy == true
    val aiReady = model?.aiSettings?.isReady() == true
    val language = model?.aiSettings?.language ?: ArthuLanguage.English

    var listening by remember { mutableStateOf(false) }
    var voiceNote by remember { mutableStateOf<String?>(null) }
    var speakReplies by rememberSaveable { mutableStateOf(false) }
    var ttsReady by remember { mutableStateOf(false) }

    val tts = remember(context) {
        TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
        }
    }
    DisposableEffect(tts) {
        onDispose {
            runCatching { tts.stop(); tts.shutdown() }
        }
    }

    val recognizer = remember(context) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null
    }
    DisposableEffect(recognizer) {
        onDispose { runCatching { recognizer?.destroy() } }
    }

    fun send(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        input = ""
        focus.clearFocus()
        if (model != null) {
            model.askArthu(engine, clean)
        } else {
            localReplies.add(ArthuMessage(fromUser = true, text = clean))
            localReplies.add(ArthuMessage(fromUser = false, text = engine.answer(clean), providerBadge = "Offline engine"))
        }
    }

    fun startListening() {
        val sr = recognizer
        if (sr == null) {
            voiceNote = "Voice recognition isn’t available on this device."
            return
        }
        voiceNote = null
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listening = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listening = false }
            override fun onError(error: Int) {
                listening = false
                voiceNote = "Couldn’t hear that clearly. Try again."
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!spoken.isNullOrBlank()) send(spoken)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            listening = false
            voiceNote = "Voice input couldn’t start on this device."
        }
    }

    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else voiceNote = "Microphone permission is off."
    }

    val lastMessage = messages.lastOrNull()
    LaunchedEffect(lastMessage?.id, speakReplies, ttsReady) {
        if (speakReplies && ttsReady && lastMessage != null && !lastMessage.fromUser) {
            runCatching {
                tts.language = Locale.forLanguageTag(language.localeTag)
                tts.speak(stripAiMarkdown(lastMessage.text), TextToSpeech.QUEUE_FLUSH, null, lastMessage.id)
            }
        }
    }

    LaunchedEffect(messages.size, busy) {
        if (messages.isNotEmpty()) scroll.animateScrollTo(scroll.maxValue)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                if (aiReady) "${model?.aiSettings?.preferred?.shortTitle} · Live AI" else "Offline engine",
                color = if (aiReady) AccentGreen else Slate,
                fontFamily = GoogleSans,
                fontSize = 12.sp,
                modifier = Modifier.clip(CircleShape)
                    .background(if (aiReady) Leaf else Mist)
                    .clickable { model?.navigate(Stage.Intelligence) }
                    .padding(horizontal = 11.dp, vertical = 5.dp)
            )
            Text(
                language.title,
                color = Forest,
                fontFamily = GoogleSans,
                fontSize = 12.sp,
                modifier = Modifier.clip(CircleShape)
                    .background(Mist)
                    .clickable {
                        if (model != null) {
                            val next = ArthuLanguage.entries[(language.ordinal + 1) % ArthuLanguage.entries.size]
                            model.saveAiSettings(model.aiSettings.copy(language = next))
                        }
                    }
                    .padding(horizontal = 11.dp, vertical = 5.dp)
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (speakReplies) "Voice ON" else "Read aloud",
                color = if (speakReplies) Color.White else Forest,
                fontFamily = GoogleSans,
                fontSize = 12.sp,
                modifier = Modifier.clip(CircleShape)
                    .background(if (speakReplies) Emerald else Mist)
                    .clickable {
                        speakReplies = !speakReplies
                        if (!speakReplies) runCatching { tts.stop() }
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
            if (messages.isNotEmpty() && model != null) {
                Text(
                    "Clear",
                    color = Slate,
                    fontFamily = GoogleSans,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { model.clearChat() }.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
        }

        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)) {
            if (messages.isEmpty()) {
                Space(12)
                Image(painterResource(R.drawable.mascot), null, Modifier.align(Alignment.CenterHorizontally).height(104.dp))
                Space(8)
                Copy("What’s on your mind?", 24, weight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth(), align = TextAlign.Center)
                Space(4)
                Copy(
                    if (aiReady) "Arthu uses live local tools on your real data to answer anything accurately."
                    else "Offline answers from your entries. Connect a free key in Profile → ArthVa Intelligence for full AI.",
                    14, Slate, modifier = Modifier.fillMaxWidth(), align = TextAlign.Center
                )
                Space(14)
                listOf(
                    "Give me a full check-up of my finances",
                    "Where did I spend the most this month?",
                    "Any unusual spikes or upcoming bills?",
                    "Can I afford a ₹15,000 phone right now?"
                ).forEach { prompt ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Mist)
                        .clickable { send(prompt) }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Copy(prompt, 14, Forest, modifier = Modifier.weight(1f))
                        Glyph(R.drawable.up_right, Forest, 18)
                    }
                    Space(7)
                }
            } else {
                messages.forEach { msg ->
                    Space(10)
                    if (msg.fromUser) {
                        Copy(msg.text, 15, Color.White,
                            modifier = Modifier.align(Alignment.End).padding(start = 36.dp)
                                .background(Forest, RoundedCornerShape(19.dp)).padding(14.dp))
                    } else {
                        Column(
                            Modifier.padding(end = 22.dp)
                                .background(Leaf, RoundedCornerShape(19.dp))
                                .padding(14.dp)
                        ) {
                            if (msg.providerBadge != null || msg.toolsUsed.isNotEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    msg.providerBadge?.let { badge ->
                                        Copy(badge, 11, Forest, FontWeight.Medium)
                                    }
                                    if (msg.toolsUsed.isNotEmpty()) {
                                        Copy(" · Used: ${msg.toolsUsed.joinToString()}", 11, Slate, lines = 1)
                                    }
                                }
                                Space(5)
                            }
                            AiText(msg.text, 15, DarkInk)
                            if (msg.suggestSimulator && go != null) {
                                Space(8)
                                Text(
                                    "Open What-If Simulator →",
                                    color = Forest,
                                    fontFamily = GoogleSans,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable { go(Destination.Twin) }
                                )
                            }
                        }
                    }
                }
                if (busy) {
                    Space(10)
                    Row(
                        Modifier.background(Leaf, RoundedCornerShape(19.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Emerald, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Copy("Checking your account…", 14, Forest)
                    }
                }
            }
            Space()
        }

        voiceNote?.let { Note(it, true) }
        Space(6)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Input(input, if (listening) "Listening…" else "Ask Arthu anything", send = { if (!busy) send(input) }) {
                    input = it
                }
            }
            IconButton(
                onClick = {
                    if (listening) {
                        listening = false
                        runCatching { recognizer?.stopListening() }
                    } else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        startListening()
                    } else {
                        micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier.size(50.dp).semantics { contentDescription = "Voice input" }
                    .background(if (listening) Coral else Emerald, CircleShape)
            ) {
                Glyph(R.drawable.pulse, Color.White, 22)
            }
        }
    }
}

private val boldSpanRegex = Regex("""\*\*(.+?)\*\*""")
private val bulletPrefixRegex = Regex("""^(?:[-*])\s+""")
private val headingPrefixRegex = Regex("""^#{1,6}\s+""")

private fun normalizeAiLine(line: String): String {
    val trimmed = line.trimStart()
    val noHeading = headingPrefixRegex.replace(trimmed, "")
    return bulletPrefixRegex.replace(noHeading, "• ")
}

private fun formatAiText(raw: String): AnnotatedString = buildAnnotatedString {
    val lines = raw.replace("\r\n", "\n").split('\n')
    lines.forEachIndexed { lineIdx, rawLine ->
        if (lineIdx > 0) append('\n')
        val line = normalizeAiLine(rawLine)
        var cursor = 0
        boldSpanRegex.findAll(line).forEach { match ->
            append(line.substring(cursor, match.range.first).replace("**", ""))
            val start = length
            append(match.groupValues[1].replace("**", ""))
            addStyle(SpanStyle(fontWeight = FontWeight.Medium), start, length)
            cursor = match.range.last + 1
        }
        append(line.substring(cursor).replace("**", ""))
    }
}

private fun stripAiMarkdown(raw: String): String =
    formatAiText(raw).text

@Composable
private fun AiText(value: String, size: Int = 15, color: Color = DarkInk, modifier: Modifier = Modifier) {
    val formatted = remember(value) { formatAiText(value) }
    Text(
        text = formatted,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        fontFamily = GoogleSans,
        letterSpacing = (-.12f).sp,
        lineHeight = (size * 1.34f).sp
    )
}
