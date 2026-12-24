package com.example.arthva

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit.DAYS
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class StressLevel(val title: String) {
    Calm("Calm"),
    Watch("Watch"),
    High("High stress")
}

data class HealthBreakdown(
    val score: Int,
    val level: StressLevel,
    val bufferScore: Int,
    val savingsScore: Int,
    val fixedScore: Int,
    val stabilityScore: Int,
    val topDriver: String,
    val safeToSpendToday: Long?
)

data class UncertaintyForecast(
    val days: Int,
    val lowPath: List<Long>,
    val midPath: List<Long>,
    val highPath: List<Long>,
    val expectedIncome: Long,
    val expectedExpenses: Long,
    val commitments: Long,
    val shortfallDay: Int?,
    val knownBalance: Boolean,
    val methodNote: String
)

data class BacktestResult(
    val windowDays: Int,
    val predictedSpent: Long,
    val actualSpent: Long,
    val maeDailyPaise: Long,
    val accuracyPercent: Int
)

data class AnomalyInsight(
    val title: String,
    val detail: String,
    val warning: Boolean,
    val category: Category? = null,
    val amountPaise: Long? = null
)

data class ScenarioChange(
    val kind: Change,
    val amountPaise: Long,
    val startDay: Int = 0
)

data class ComparisonPlan(
    val name: String,
    val description: String,
    val changes: List<ScenarioChange>,
    val forecast: Forecast
)

private fun List<Long>.median(): Long {
    if (isEmpty()) return 0L
    val sorted = sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
}

/**
 * Exponentially weighted day-of-week averages for discretionary (non-recurring) spending.
 * Falls back cleanly to FinanceEngine.flexible when history is sparse.
 */
fun FinanceEngine.weekdayAverages(windowDays: Int = 60): Map<DayOfWeek, Double> {
    val recurringKeys = patterns.map { it.last.key }.toSet()
    val rows = last(windowDays).filter { !it.credit && it.key !in recurringKeys }
    val globalDaily = flexible / 30.0
    if (rows.size < 6) return DayOfWeek.entries.associateWith { globalDaily }

    val byDay = mutableMapOf<LocalDate, Long>()
    rows.forEach { p -> byDay[p.date] = (byDay[p.date] ?: 0L) + abs(p.amount) }

    val weightedSum = mutableMapOf<DayOfWeek, Double>()
    val weightTotal = mutableMapOf<DayOfWeek, Double>()
    for (offset in 0 until windowDays) {
        val d = today.minusDays(offset.toLong())
        val spend = (byDay[d] ?: 0L).toDouble()
        val weight = 0.96.pow(offset.toDouble())
        weightedSum[d.dayOfWeek] = (weightedSum[d.dayOfWeek] ?: 0.0) + spend * weight
        weightTotal[d.dayOfWeek] = (weightTotal[d.dayOfWeek] ?: 0.0) + weight
    }
    return DayOfWeek.entries.associateWith { dow ->
        val wt = weightTotal[dow] ?: 0.0
        val avg = if (wt > 0.0) (weightedSum[dow] ?: 0.0) / wt else globalDaily
        // Smooth toward global daily average to avoid overfitting single noisy weekdays.
        0.65 * avg + 0.35 * globalDaily
    }
}

fun FinanceEngine.spendingByWeekday(days: Int = 30): List<Pair<String, Long>> {
    val grouped = last(days).filterNot { it.credit }.groupBy { it.date.dayOfWeek }
    return listOf(
        DayOfWeek.MONDAY to "Mon",
        DayOfWeek.TUESDAY to "Tue",
        DayOfWeek.WEDNESDAY to "Wed",
        DayOfWeek.THURSDAY to "Thu",
        DayOfWeek.FRIDAY to "Fri",
        DayOfWeek.SATURDAY to "Sat",
        DayOfWeek.SUNDAY to "Sun"
    ).map { (dow, short) -> short to (grouped[dow]?.sumOf { abs(it.amount) } ?: 0L) }
}

fun FinanceEngine.uncertaintyForecast(days: Int = 30): UncertaintyForecast {
    require(days in 1..90)
    val recurringKeys = patterns.map { it.last.key }.toSet()
    val dowAvg = weekdayAverages(if (useHistory) 90 else 60)
    val dailyRows = last(if (useHistory) 90 else 30)
        .filter { !it.credit && it.key !in recurringKeys }
        .groupBy { it.date }
        .mapValues { (_, list) -> list.sumOf { abs(it.amount) } }

    val nonZeroDays = List(if (useHistory) 60 else 30) { idx ->
        dailyRows[today.minusDays(idx.toLong())] ?: 0L
    }
    val mean = if (nonZeroDays.isEmpty()) 0.0 else nonZeroDays.average()
    val variance = if (nonZeroDays.size < 5) (mean * 0.25).pow(2) else {
        nonZeroDays.sumOf { (it - mean).pow(2) } / nonZeroDays.size
    }
    val dailyStd = sqrt(variance).coerceAtLeast(mean * 0.12)

    val scheduled = patterns.flatMap { pattern ->
        generateSequence(1L) { it + 1 }.map { DAYS.between(today, pattern.date(it)).toInt() }
            .takeWhile { it <= days }.map { it to pattern.last.amount }.toList()
    }
    val monthlyBills = -scheduled.filter { it.first <= 30 && it.second < 0 }.sumOf { it.second }
    val residualBillsPerDay = if (useHistory && last(60).any { !it.credit }) 0.0
        else ((profile.commitments ?: 0L) - monthlyBills).coerceAtLeast(0L) / 30.0
    val baseIncomePerDay = (if (useHistory && last(60).any { it.credit })
        last(60).filter { it.key !in recurringKeys }.totals().income / 60.0
    else (profile.income ?: 0L) / 30.0)
    val datedIncome = useHistory || profile.income == null

    val startBalance = balance ?: 0L
    val lowPath = mutableListOf<Long>()
    val midPath = mutableListOf<Long>()
    val highPath = mutableListOf<Long>()
    var cumIn = 0.0
    var cumOut = 0.0
    var cumFixed = 0.0

    for (day in 0..days) {
        if (day > 0) {
            val d = today.plusDays(day.toLong())
            var dueIn = 0L
            var dueOut = 0L
            for ((due, amt) in scheduled) {
                if (due != day) continue
                if (amt < 0) dueOut -= amt else if (datedIncome) dueIn += amt
            }
            cumIn += dueIn + baseIncomePerDay
            cumFixed += dueOut + residualBillsPerDay
            cumOut += dueOut + residualBillsPerDay + (dowAvg[d.dayOfWeek] ?: (flexible / 30.0))
        }
        val spread = (1.28 * dailyStd * sqrt(day.toDouble())).toLong()
        val mid = (startBalance + cumIn - cumOut).toLong()
        midPath.add(mid)
        // High expense uncertainty produces the lower (p10) balance bound.
        lowPath.add(mid - spread)
        highPath.add(mid + spread)
    }

    val shortfall = if (balance != null) midPath.indexOfFirst { it < 0 }.takeIf { it >= 0 } else null
    val note = if (useHistory) {
        "Recency-weighted weekday forecast + scheduled bills. Shaded band shows likely p10–p90 balance range from spending volatility."
    } else {
        "Uses profile estimates + detected bills. Add more transactions for weekday-weighted volatility bands."
    }
    return UncertaintyForecast(
        days = days,
        lowPath = lowPath,
        midPath = midPath,
        highPath = highPath,
        expectedIncome = cumIn.toLong(),
        expectedExpenses = cumOut.toLong(),
        commitments = cumFixed.toLong(),
        shortfallDay = shortfall,
        knownBalance = balance != null,
        methodNote = note
    )
}

/**
 * Chronological holdout backtest (TimeSeriesSplit-style) on the last 14 days
 * when at least 35 days of history exist.
 */
fun FinanceEngine.backtestForecast(): BacktestResult? {
    val earliest = history.lastOrNull()?.date ?: return null
    val span = DAYS.between(earliest, today) + 1
    if (span < 35) return null
    val holdout = 14
    val cutoff = today.minusDays(holdout.toLong())
    val trainRows = history.filter { it.date <= cutoff }
    val testRows = history.filter { it.date > cutoff && it.date <= today }
    if (trainRows.size < 6 || testRows.isEmpty()) return null

    val trainDuration = (DAYS.between(earliest, cutoff) + 1).coerceAtLeast(1)
    val trainDailyAvg = trainRows.filterNot { it.credit }.sumOf { abs(it.amount) }.toDouble() / trainDuration
    val predictedTotal = (trainDailyAvg * holdout).toLong()
    val actualByDay = testRows.filterNot { it.credit }.groupBy { it.date }
        .mapValues { (_, list) -> list.sumOf { abs(it.amount) } }
    val actualTotal = actualByDay.values.sum()
    val maeDaily = (1..holdout).map { step ->
        val daySpend = actualByDay[cutoff.plusDays(step.toLong())] ?: 0L
        abs(daySpend - trainDailyAvg.toLong())
    }.average().toLong()

    val base = max(actualTotal, predictedTotal).coerceAtLeast(1L)
    val errorRatio = abs(actualTotal - predictedTotal).toDouble() / base.toDouble()
    val accuracy = ((1.0 - errorRatio) * 100.0).roundToInt().coerceIn(0, 100)
    return BacktestResult(
        windowDays = holdout,
        predictedSpent = predictedTotal,
        actualSpent = actualTotal,
        maeDailyPaise = maeDaily,
        accuracyPercent = accuracy
    )
}

fun FinanceEngine.safeToSpendToday(): Long? {
    val current = balance ?: return null
    val nextIncome = patterns.filter { it.last.credit }.minByOrNull { it.next }?.next
    val horizon = nextIncome?.let { DAYS.between(today, it).toInt().coerceIn(1, 30) } ?: 30
    val billsDue = bills.sumOf { bill ->
        generateSequence(1L) { it + 1 }.map { bill.date(it) }
            .takeWhile { it <= today.plusDays(horizon.toLong()) }
            .count() * abs(bill.last.amount)
    }
    // Reserve a modest 10% safety cushion when income/horizon is known.
    val buffer = (current.coerceAtLeast(0L) * 10L) / 100L
    val spendable = current - billsDue - buffer
    return spendable / horizon
}

fun FinanceEngine.healthBreakdown(): HealthBreakdown {
    val forecast = outlook
    val bufferDays = forecast.bufferDays ?: if (balance != null && forecast.expenses == 0L) 60 else 0
    val bufferScore = when {
        balance == null -> 15
        bufferDays >= 60 -> 30
        bufferDays >= 30 -> 24
        bufferDays >= 14 -> 16
        bufferDays >= 7 -> 9
        else -> 3
    }

    val savingsPct = forecast.savingsPercent
    val savingsScore = when {
        savingsPct == null -> 12
        savingsPct >= 25 -> 25
        savingsPct >= 15 -> 20
        savingsPct >= 5 -> 14
        savingsPct >= 0 -> 8
        else -> 2
    }

    val fixedPct = forecast.fixedPercent
    val fixedScore = when {
        fixedPct == null -> 15
        fixedPct <= 25 -> 25
        fixedPct <= 40 -> 20
        fixedPct <= 55 -> 13
        fixedPct <= 75 -> 7
        else -> 2
    }

    val daily = dailySpending(14)
    val avgDaily = if (daily.isEmpty()) 0.0 else daily.average()
    val std = if (daily.size < 3 || avgDaily <= 0.0) 0.0 else
        sqrt(daily.sumOf { (it - avgDaily).pow(2) } / daily.size)
    val cv = if (avgDaily <= 0.0) 0.0 else std / avgDaily
    val due7 = bills.filter { it.next <= today.plusDays(7) }.sumOf { abs(it.last.amount) }
    val billRisk = balance != null && balance < due7
    val stabilityScore = when {
        billRisk -> 4
        cv <= 0.8 -> 20
        cv <= 1.3 -> 15
        cv <= 2.0 -> 10
        else -> 5
    }

    val total = (bufferScore + savingsScore + fixedScore + stabilityScore).coerceIn(0, 100)
    val level = when {
        billRisk || (forecast.lowest != null && forecast.lowest!! < 0L) || total < 45 -> StressLevel.High
        total < 72 || (forecast.net < 0L) -> StressLevel.Watch
        else -> StressLevel.Calm
    }

    val driver = when {
        billRisk -> "Upcoming bills this week (${due7.inr()}) exceed your current balance (${balance.inr()})."
        forecast.lowest != null && forecast.lowest!! < 0L ->
            "Projected balance dips below zero (${forecast.lowest.inr()}) within 30 days."
        savingsPct != null && savingsPct < 0 ->
            "Expected expenses exceed income by ${abs(forecast.net).inr()} over the next 30 days."
        fixedPct != null && fixedPct > 55 ->
            "Fixed commitments consume $fixedPct% of expected income."
        balance != null && bufferDays < 14 ->
            "Your cash buffer covers only $bufferDays days of projected spending."
        cv > 1.5 ->
            "Recent daily spending swings sharply; smoothing discretionary spend will lower risk."
        else ->
            "Cash flow looks steady with healthy coverage of upcoming bills."
    }
    return HealthBreakdown(
        score = total,
        level = level,
        bufferScore = bufferScore,
        savingsScore = savingsScore,
        fixedScore = fixedScore,
        stabilityScore = stabilityScore,
        topDriver = driver,
        safeToSpendToday = safeToSpendToday()
    )
}

fun FinanceEngine.anomaliesAndLeakage(days: Int = 30): List<AnomalyInsight> = buildList {
    val recent = last(days)
    val prior = last(days, days)

    // 1. Category spending spikes vs previous window.
    if (prior.isNotEmpty()) {
        val priorByCat = prior.spending().toMap()
        for ((cat, currAmt) in recent.spending()) {
            val prevAmt = priorByCat[cat] ?: continue
            if (prevAmt <= 0L) continue
            val delta = currAmt - prevAmt
            if (delta >= 30_000L && currAmt * 100 >= prevAmt * 160) {
                val ratio = (currAmt.toDouble() / prevAmt.toDouble())
                add(
                    AnomalyInsight(
                        title = "${cat.title} spend spike",
                        detail = "${currAmt.inr()} in the last $days days (${"%.1f".format(ratio)}× your previous ${prevAmt.inr()}).",
                        warning = true,
                        category = cat,
                        amountPaise = currAmt
                    )
                )
            }
        }
    }

    // 2. Recurring bill price hikes (> 5% vs prior occurrence).
    for (group in history.filterNot { it.credit }.groupBy { it.key }.values) {
        val sorted = group.sortedByDescending { it.date }.take(3)
        if (sorted.size < 3) continue
        val latest = abs(sorted[0].amount)
        val prevMedian = sorted.drop(1).map { abs(it.amount) }.median()
        val gap = DAYS.between(sorted[1].date, sorted[0].date)
        if (gap in 24..36 && prevMedian > 0L && latest > prevMedian && (latest - prevMedian) * 100 >= prevMedian * 5) {
            add(
                AnomalyInsight(
                    title = "${sorted[0].label} price increase",
                    detail = "Latest payment (${latest.inr()}) is up from ${prevMedian.inr()} previously.",
                    warning = true,
                    category = sorted[0].category,
                    amountPaise = latest - prevMedian
                )
            )
        }
    }

    // 3. Micro-spend leakage (>= 6 debits <= ₹200 in the last 7 days).
    val small = last(7).filter { !it.credit && abs(it.amount) in 1..20_000L }
    if (small.size >= 6) {
        val sum = small.sumOf { abs(it.amount) }
        add(
            AnomalyInsight(
                title = "Small-payment leakage",
                detail = "${small.size} payments under ₹200 totaled ${sum.inr()} in the last 7 days.",
                warning = sum >= 100_000L,
                amountPaise = sum
            )
        )
    }

    // 4. Unusual single large debit (>= 3× median debit of the period, min ₹1,000).
    val debits = history.filter { !it.credit && it.date > today.minusDays(60) }.map { abs(it.amount) }
    if (debits.size >= 6) {
        val med = debits.median()
        recent.filter { !it.credit && abs(it.amount) >= max(100_000L, med * 3) }
            .maxByOrNull { abs(it.amount) }?.let { big ->
                add(
                    AnomalyInsight(
                        title = "Unusually large expense",
                        detail = "${big.label} (${abs(big.amount).inr()}) on ${big.date.shortDate()} is over 3× your typical debit (${med.inr()}).",
                        warning = false,
                        category = big.category,
                        amountPaise = abs(big.amount)
                    )
                )
            }
    }
}.sortedByDescending { it.warning }.take(6)

fun FinanceEngine.simulateCompound(days: Int = 30, changes: List<ScenarioChange>): Forecast {
    require(days in 1..90)
    val base = forecast(days)
    if (changes.isEmpty()) return base

    var fixedDelta = 0L
    for (c in changes) {
        if (c.kind == Change.Emi) {
            val s = c.startDay.coerceIn(0, days)
            var d = if (s == 0) 30 else s
            while (d <= days) {
                if (d <= 30) fixedDelta += c.amountPaise.coerceAtLeast(0L)
                d += 30
            }
        }
    }

    val path = List(days + 1) { day ->
        var cumPurchase = 0L
        var cumEmi = 0L
        var adjCut = 0L
        var adjExtra = 0L
        var adjLoss = 0L
        for (c in changes) {
            val amt = c.amountPaise.coerceAtLeast(0L)
            val s = c.startDay.coerceIn(0, days)
            val elapsed = (day - s).coerceAtLeast(0)
            when (c.kind) {
                Change.Purchase -> if (day >= s) cumPurchase += amt
                Change.Emi -> if (day > 0) {
                    val first = if (s == 0) 30 else s
                    if (day >= first) cumEmi += amt * (1 + (day - first) / 30)
                }
                Change.Cut -> adjCut += amt * elapsed / 30
                Change.Extra -> adjExtra += amt * elapsed / 30
                Change.Loss -> adjLoss += amt * elapsed / 30
            }
        }
        // Preserve base.path[day]'s exact scheduled recurring bill dips and income bumps.
        base.path[day] + adjExtra - adjLoss - cumPurchase - cumEmi + adjCut
    }

    val totalPurchase = changes.filter { it.kind == Change.Purchase }.sumOf { it.amountPaise.coerceAtLeast(0L) }
    val totalEmi = changes.filter { it.kind == Change.Emi }.sumOf { c ->
        val s = c.startDay.coerceIn(0, days)
        val first = if (s == 0) 30 else s
        if (days < first) 0L else c.amountPaise.coerceAtLeast(0L) * (1 + (days - first) / 30)
    }
    val totalCut = changes.filter { it.kind == Change.Cut }.sumOf { it.amountPaise.coerceAtLeast(0L) * (days - it.startDay.coerceIn(0, days)) / 30 }
    val totalExtra = changes.filter { it.kind == Change.Extra }.sumOf { it.amountPaise.coerceAtLeast(0L) * (days - it.startDay.coerceIn(0, days)) / 30 }
    val totalLoss = changes.filter { it.kind == Change.Loss }.sumOf { it.amountPaise.coerceAtLeast(0L) * (days - it.startDay.coerceIn(0, days)) / 30 }
    return Forecast(
        income = (base.income + totalExtra - totalLoss).coerceAtLeast(0L),
        expenses = (base.expenses + totalPurchase + totalEmi - totalCut).coerceAtLeast(0L),
        commitments = base.commitments + fixedDelta,
        path = path,
        knownBalance = balance != null
    )
}
