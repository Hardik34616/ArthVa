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

import kotlinx.coroutines.delay

internal enum class Destination(val title: String, val icon: Int) {
    Home("Home", R.drawable.house), Insights("Insights", R.drawable.pie),
    Ask("Ask Arthu", R.drawable.spark), Twin("What if", R.drawable.sim),
    Profile("Profile", R.drawable.person), History("Activity", R.drawable.wallet),
    Alerts("Alerts", R.drawable.bell), Add("Add transaction", R.drawable.plus)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Dashboard(profile: FinancialProfile, model: ProfileViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val owner = model.owner
    // Earlier builds stored notification consent without a per-app selection.
    var needsSelection by remember(owner) { mutableStateOf(CaptureRoute.needsAppSelection(context, owner)) }
    if (needsSelection) {
        PaymentAppPicker(owner, emptySet(), { needsSelection = false }) { needsSelection = false }
    }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) { delay(60000); today = LocalDate.now() }
    }
    val engine = remember(profile, today) { FinanceEngine(profile, today) }
    var page by rememberSaveable { mutableStateOf(Destination.Home) }
    var previous by rememberSaveable { mutableStateOf(Destination.Home) }
    var days by rememberSaveable { mutableIntStateOf(30) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    fun openPayment(item: Payment) { selected = item.id }
    val go: (Destination) -> Unit = {
        if (it == Destination.Profile) model.navigate(Stage.Profile)
        else {
            if (it == Destination.Add) editing = null
            previous = if (it in listOf(Destination.Add, Destination.Alerts, Destination.History)) page else Destination.Home
            page = it
        }
    }
    val back: () -> Unit = {
        page = previous
        previous = Destination.Home
    }
    BackHandler(page != Destination.Home) { back() }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
        0f to Color.White, .38f to Color(0xFFE5F7EE), 1f to Color.White, endY = with(androidx.compose.ui.platform.LocalDensity.current) { 285.dp.toPx() }
    )), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 570.dp).fillMaxSize().padding(horizontal = 18.dp)) {
            if (page == Destination.Home) {
                HomeHeader(profile, engine, go)
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundAction(R.drawable.arrow, "Back", 180f, action = back)
                    Copy(if (page == Destination.Add && editing != null) "Edit transaction" else page.title, 22, weight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 9.dp))
                }
            }
            AnimatedContent(page, Modifier.weight(1f), transitionSpec = {
                (fadeIn(tween(210, 85)) + slideInVertically(tween(260)) { it / 35 })
                    .togetherWith(fadeOut(tween(100)))
            }, label = "Dashboard tab") { screen ->
                when (screen) {
                    Destination.Home, Destination.History -> {
                        val pullState = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
                        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                            isRefreshing = model.refreshing,
                            onRefresh = model::refreshLedger,
                            state = pullState,
                            modifier = Modifier.fillMaxSize(),
                            indicator = {
                                androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                                    modifier = Modifier.align(Alignment.TopCenter),
                                    isRefreshing = model.refreshing,
                                    state = pullState,
                                    containerColor = Color.White,
                                    color = Emerald
                                )
                            }
                        ) {
                            if (screen == Destination.Home) HomeFeed(engine, days, { days = it }, hidden,
                                { hidden = !hidden }, go, ::openPayment)
                            else ActivityList(engine, ::openPayment, go)
                        }
                    }
                    Destination.Insights -> Insights(engine, days, { days = it }, go, model)
                    Destination.Alerts -> AlertFeed(engine)
                    Destination.Twin -> Simulator(engine)
                    Destination.Ask -> AskArthu(engine, model, go)
                    Destination.Add -> {
                        val existing = engine.history.find { it.id == editing }
                        if (existing != null) {
                            NewPayment(engine, existing, owner) { payment ->
                                model.write(payment, true) { back() }
                            }
                        } else {
                            var uploadMode by rememberSaveable { mutableStateOf(false) }
                            Column(Modifier.fillMaxSize()) {
                                Space(4)
                                Options(listOf("Manual entry", "Upload statement"), if (uploadMode) 1 else 0) {
                                    uploadMode = it == 1
                                }
                                Space(8)
                                if (uploadMode) {
                                    StatementUploadSection(engine, owner) { entries, closing ->
                                        model.importStatement(entries, closing) { back() }
                                    }
                                } else {
                                    NewPayment(engine, null, owner) { payment ->
                                        model.write(payment, false) { back() }
                                    }
                                }
                            }
                        }
                    }
                    Destination.Profile -> Unit
                }
            }
            if (page !in listOf(Destination.Add, Destination.History, Destination.Alerts)) Dock(page, go)
        }
    }
    engine.profile.ledger.firstOrNull { it.id == selected }?.let { payment ->
        PaymentDetails(engine, payment, close = { selected = null },
            resolve = { target -> model.resolve(payment.id, target) { selected = null } },
            edit = {
                selected = null
                go(Destination.Add)
                editing = payment.id
            },
            delete = { model.delete(payment) { selected = null } },
            save = { model.write(it, true) { selected = null } })
    }
}

@Composable
private fun HomeHeader(profile: FinancialProfile, engine: FinanceEngine, go: (Destination) -> Unit) {
    Row(Modifier.padding(vertical = 13.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.mascot), "Your profile", Modifier.size(48.dp).clip(CircleShape)
            .background(Color.White).clickable { go(Destination.Profile) }.padding(2.dp))
        Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
            Copy("Welcome back,", 13, Slate)
            Copy(profile.name, 20, weight = FontWeight.Medium, lines = 1)
        }
        RoundAction(R.drawable.plus, "Add transaction") { go(Destination.Add) }
        RoundAction(R.drawable.bell, "Alerts", dot = engine.alerts().any { it.warning } || engine.bills.any { it.next <= engine.today.plusDays(7) }) {
            go(Destination.Alerts)
        }
    }
}

@Composable
private fun Dock(page: Destination, go: (Destination) -> Unit) {
    Row(Modifier.padding(vertical = 8.dp).fillMaxWidth().shadow(9.dp, RoundedCornerShape(32.dp),
        ambientColor = Hairline, spotColor = Hairline).background(Color.White)
        .border(1.dp, Rule, RoundedCornerShape(32.dp)).padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Destination.entries.take(5).forEach { item ->
            val current = item == page
            val center = item == Destination.Ask
            val tint by animateColorAsState(if (current) Forest else Slate)
            Column(Modifier.weight(1f).clip(RoundedCornerShape(26.dp)).clickable(role = Role.Tab) { go(item) }
                .semantics { selected = current }.heightIn(min = 55.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(if (center) 48.dp else 26.dp)
                    .background(if (center) Emerald else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (center) Icon(painterResource(item.icon), item.title, Modifier.size(26.dp), Color.White)
                    else Glyph(item.icon, tint, 22)
                }
                if (!center) Copy(item.title, 12, tint, if (current) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun Period(days: Int, change: (Int) -> Unit, future: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.clip(CircleShape).clickable { expanded = true }.heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Copy((if (future) "Next " else "Last ") + days + " days", 13, Forest, FontWeight.Medium)
            Spacer(Modifier.width(3.dp))
            Glyph(R.drawable.down, Forest, 15)
        }
        DropdownMenu(expanded, { expanded = false }, shape = RoundedCornerShape(16.dp), containerColor = Color.White) {
            (if (future) listOf(30, 60, 90) else listOf(7, 30, 90)).forEach {
                DropdownMenuItem(text = { Copy("$it days") }, onClick = { change(it); expanded = false })
            }
        }
    }
}

@Composable
private fun HomeFeed(engine: FinanceEngine, days: Int, period: (Int) -> Unit, hidden: Boolean,
                     toggle: () -> Unit, go: (Destination) -> Unit, details: (Payment) -> Unit) {
    val rows = engine.last(days)
    val totals = rows.totals()
    val top = engine.alerts().first()
    var trend by rememberSaveable { mutableIntStateOf(0) }
    var choosing by remember { mutableStateOf(false) }
    val names = listOf("All spending", "Daily purchases", if (engine.balance == null) "Net cash flow" else "Balance trend")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Space(4)
        Panel(Modifier.shadow(7.dp, RoundedCornerShape(22.dp), ambientColor = Hairline, spotColor = Hairline), pad = 19) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Copy("Available balance", 15, Slate, modifier = Modifier.weight(1f))
                Copy("My data", 13, Forest, FontWeight.Medium, modifier = Modifier.background(Leaf, CircleShape).padding(horizontal = 12.dp, vertical = 9.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Copy(if (hidden) "••••••" else engine.balance.inr(), 34, DarkInk, FontWeight.Medium,
                    Modifier.weight(1f))
                IconButton(toggle) {
                    Icon(painterResource(if (hidden) R.drawable.eye_off else R.drawable.eye),
                        if (hidden) "Show amounts" else "Hide amounts", tint = Slate)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Row(Modifier.clickable { choosing = true }.heightIn(min = 40.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Copy(names[trend], 14, Forest, FontWeight.Medium)
                        Glyph(R.drawable.down, Forest, 15)
                    }
                    DropdownMenu(choosing, { choosing = false }, shape = RoundedCornerShape(16.dp), containerColor = Color.White) {
                        names.forEachIndexed { index, label ->
                            DropdownMenuItem(text = {
                                Column {
                                    Copy(label, 15, if (trend == index) Forest else DarkInk)
                                    if (index == 1) Copy("Excludes recurring payments", 12, Slate)
                                    if (index == 0) Copy("Daily totals, including bills", 12, Slate)
                                }
                            }, onClick = { trend = index; choosing = false })
                        }
                    }
                }
                Period(days, period)
            }
            if (rows.isEmpty()) {
                Box(Modifier.fillMaxWidth().heightIn(min = 110.dp).background(Mist, RoundedCornerShape(15.dp))
                    .padding(18.dp), contentAlignment = Alignment.Center) {
                    Copy("No entries in this period. Add a transaction with + or enable tracking in Profile.", 14, Slate,
                        align = TextAlign.Center)
                }
            } else {
                val series = if (trend == 2) engine.trend(days) else engine.dailySpending(days, trend == 1)
                BalancePlot(series, engine.today.minusDays(days - 1L), hidden = hidden, height = 128)
            }
            Space(17)
            HorizontalDivider(color = Rule)
            Space(14)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                listOf("Income" to totals.income, "Expenses" to totals.spent).forEachIndexed { i, pair ->
                    if (i == 1) {
                        Box(Modifier.width(1.dp).height(34.dp).background(Rule))
                        Spacer(Modifier.width(14.dp))
                    }
                    val color = if (i == 0) Jade else Coral
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(32.dp).background(color.copy(.10f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Glyph(R.drawable.up_right, color, 18, if (i == 0) 180f else 0f)
                        }
                        Column(Modifier.padding(start = 9.dp)) {
                            Copy(pair.first, 13, Slate)
                            Copy(if (hidden) "••••" else pair.second.inr(), 16, weight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Space(17)
        Row(Modifier.fillMaxWidth().padding(3.dp).aiFrame(20).clip(RoundedCornerShape(20.dp))
            .clickable { go(Destination.Alerts) }.padding(horizontal = 15.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(R.drawable.spark, AiEmerald, 19)
                    Copy(if (top.warning && !hidden) top.title else "Arthu’s insight", 16, AiEmerald, FontWeight.Medium, Modifier.padding(start = 7.dp))
                }
                Space(5)
                Copy(if (hidden) "Tap to review your alerts." else top.body, 14, Emerald, lines = 3)
            }
            Image(painterResource(R.drawable.mascot), null, Modifier.padding(start = 9.dp).size(59.dp))
        }
        Space(13)
        if (engine.profile.ledger.any { it.review.isNotEmpty() }) {
            TextButton({ go(Destination.History) }) { Copy("Review possible duplicates", 15, Forest) }
        }
        Group("Recent activity", "See all") { go(Destination.History) }
        if (engine.history.isEmpty()) {
            Copy("Your first transaction will appear here.", 15, Slate)
            Space()
            Primary("Add transaction") { go(Destination.Add) }
        }
        engine.history.take(5).forEach { row ->
            PaymentRow(row, row.category.title + " · " + row.date.shortDate(), hidden = hidden) { details(row) }
            HorizontalDivider(color = Rule)
        }
        Space()
    }
}
