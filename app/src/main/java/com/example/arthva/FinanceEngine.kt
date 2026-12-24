package com.example.arthva

import java.time.LocalDate
import java.time.temporal.ChronoUnit.DAYS
import kotlin.math.abs
import kotlin.math.roundToInt

data class Pattern(val last: Payment, val weekly: Boolean) {
    fun date(index: Long): LocalDate = if (weekly) last.date.plusWeeks(index) else last.date.plusMonths(index)
    val next get() = date(1)
    val frequency get() = if (weekly) "Weekly" else "Monthly"
}

fun detectPatterns(history: List<Payment>, today: LocalDate): List<Pattern> =
    history.filter { it.date <= today }.groupBy { it.key }.values.mapNotNull { group ->
        val recent = group.sortedByDescending { it.date }.take(3)
        if (recent.size < 3) return@mapNotNull null
        val last = recent.first()
        val gaps = recent.zipWithNext { a, b -> DAYS.between(b.date, a.date) }
        val weekly = gaps.all { it in 6..8 }
        if (!weekly && !gaps.all { it in 26..35 }) return@mapNotNull null
        if (recent.any { abs(it.amount - last.amount) * 10 > abs(last.amount) }) return@mapNotNull null
        Pattern(last, weekly).takeIf { it.next >= today }
    }.sortedBy { it.next }

enum class Change(val title: String) {
    Purchase("One-time purchase"), Emi("New monthly EMI"),
    Cut("Spend less each month"), Extra("Extra monthly income"), Loss("Lower monthly income")
}

data class Forecast(
    val income: Long, val expenses: Long, val commitments: Long,
    val path: List<Long>, val knownBalance: Boolean
) {
    val net get() = income - expenses
    val closing get() = path.last().takeIf { knownBalance }
    val lowest get() = path.min().takeIf { knownBalance }
    val savingsPercent get() = if (income == 0L) null else (100.0 * net / income).roundToInt()
    val bufferDays get() = if (expenses == 0L || !knownBalance) null else
        (path.first().coerceAtLeast(0) * (path.size - 1) / expenses).coerceAtMost(9999).toInt()
    val fixedPercent get() = if (income == 0L) null else (100.0 * commitments / income).roundToInt()
}

data class Notice(val title: String, val body: String, val warning: Boolean = false)

class FinanceEngine(val profile: FinancialProfile, val today: LocalDate) {
    val history = profile.ledger.filter { it.review.isEmpty() }.sortedByDescending { it.date }
    val balance = profile.balance
    val patterns = detectPatterns(history, today)
    val bills = patterns.filterNot { it.last.credit }
    private val recurring = patterns.map { it.last.key }.toSet()
    private val duration = history.lastOrNull()?.let { DAYS.between(it.date, today) + 1 } ?: 0L
    private val window = if (duration >= 90) 90 else 60
    val useHistory = duration >= 60 && history.count { it.date > today.minusDays(window.toLong()) } >= 6
    val hasInputs = useHistory || last(30).isNotEmpty() || patterns.isNotEmpty() || profile.income != null ||
        profile.expenses != null || profile.commitments != null
    private val estimateIncome = useHistory && last(window).any { it.credit }
    private val estimateExpenses = useHistory && last(window).any { !it.credit }

    fun last(days: Int, offset: Int = 0): List<Payment> {
        val end = today.minusDays(offset.toLong())
        val start = end.minusDays(days.toLong())
        return history.filter { it.date > start && it.date <= end }
    }

    // Reconstruct closing balances from today's snapshot. Without one, show net movement.
    fun trend(days: Int): List<Long> {
        val flows = last(days).groupBy { it.date }.mapValues { it.value.sumOf(Payment::amount) }
        var value = balance ?: flows.values.sum()
        return List(days) { index ->
            val current = value
            value -= flows[today.minusDays(index.toLong())] ?: 0
            current
        }.asReversed()
    }

    fun dailySpending(days: Int, excludeRepeats: Boolean = false): List<Long> {
        val totals = last(days).filter { !it.credit && (!excludeRepeats || it.key !in recurring) }
            .groupBy { it.date }.mapValues { -it.value.sumOf(Payment::amount) }
        return List(days) { totals[today.minusDays(days - 1L - it)] ?: 0L }
    }

    private val variable = last(if (useHistory) window else 30).filterNot { it.key in recurring }.totals()
    private val baseIncome = if (estimateIncome) variable.income / (window / 30) else
        profile.income ?: variable.income
    val flexible = if (estimateExpenses) variable.spent / (window / 30) else profile.expenses ?: variable.spent
    private val scheduled = patterns.flatMap { pattern ->
        generateSequence(1L) { it + 1 }.map { DAYS.between(today, pattern.date(it)).toInt() }
            .takeWhile { it <= 90 }.map { it to pattern.last.amount }.toList()
    }
    private val monthlyBills = -scheduled.filter { it.first <= 30 && it.second < 0 }.sumOf { it.second }
    private val residualBills = if (estimateExpenses) 0L else ((profile.commitments ?: 0L) - monthlyBills).coerceAtLeast(0)
    private val datedIncome = estimateIncome || profile.income == null
    val method = if (useHistory)
        "Based on the last $window days. Repeat payments follow their due dates. Remaining cash flow is spread evenly. Missing history falls back to profile estimates."
    else "Uses monthly profile estimates, falling back to recorded activity over 30 days. Unknown amounts contribute ₹0. Detected bills count toward commitments."

    // Each point is the projected end-of-day balance. Day zero includes any immediate purchase.
    fun forecast(days: Int = 30, change: Change? = null, amount: Long = 0): Forecast {
        require(days in 1..90 && amount >= 0)
        fun adjustment(kind: Change) = if (change == kind) amount else 0L
        val purchase = adjustment(Change.Purchase)
        val emi = adjustment(Change.Emi)
        val extra = adjustment(Change.Extra)
        val lost = adjustment(Change.Loss)
        val spending = (flexible - adjustment(Change.Cut)).coerceAtLeast(0L)
        var scheduledIn = 0L
        var scheduledOut = 0L
        var income = 0L
        var expenses = 0L
        var fixed = 0L
        val path = List(days + 1) { day ->
            for ((due, value) in scheduled) {
                if (due != day) continue
                if (value < 0) scheduledOut -= value else if (datedIncome) scheduledIn += value
            }
            income = (scheduledIn + (baseIncome + extra - lost) * day / 30).coerceAtLeast(0)
            fixed = scheduledOut + residualBills * day / 30 + emi * (day / 30)
            expenses = purchase + fixed + spending * day / 30
            (balance ?: 0L) + income - expenses
        }
        return Forecast(income, expenses, fixed, path, balance != null)
    }

    val outlook = forecast()

    private val notices by lazy { buildAlerts() }
    fun alerts(): List<Notice> = notices

    private fun buildAlerts(): List<Notice> = buildList {
        val firstLow = outlook.path.indexOfFirst { it < 0 }
        if (balance != null && firstLow >= 0) {
            add(Notice("Balance shortfall", "Your projected balance is below zero on " +
                today.plusDays(firstLow.toLong()).shortDate() + ". The lowest estimate is ${outlook.lowest.inr()}.", true))
        }
        if (outlook.net < 0) add(Notice("Expenses exceed income",
            "Expected outflows exceed income by ${abs(outlook.net).inr()} over the next 30 days.", true))
        val due = bills.filter { it.next <= today.plusDays(7) }
        if (due.isNotEmpty()) add(Notice("Coming up this week",
            due.joinToString(" ") { "Expect a ${abs(it.last.amount).inr()} payment to ${it.last.label} on ${it.next.shortDate()}." },
            balance != null && balance < -due.sumOf { it.last.amount }))
        val current = last(30).totals().spent
        val prior = last(30, 30).totals().spent
        if (prior > 0L && current != prior && duration >= 60) {
            val delta = (current - prior) * 100.0 / prior
            add(Notice(if (current > prior) "Spending is up" else "Spending is down",
                "You spent ${abs(current - prior).inr()} ${if (current > prior) "more" else "less"} than in the previous 30 days.", delta >= 15))
        }
        if (Goal.Save in profile.goals && outlook.net > 0L)
            add(Notice("Your savings goal", "Projected income exceeds spending by ${outlook.net.inr()} in the next 30 days."))
        if (Goal.Control in profile.goals || Goal.Understand in profile.goals) {
            last(30).spending().firstOrNull()?.let { (group, amount) ->
                add(Notice("Your biggest category", "${group.title} accounts for ${amount.inr()} over the last 30 days."))
            }
        }
        if (Goal.Calm in profile.goals && (outlook.bufferDays ?: 30) < 30)
            add(Notice("Cash buffer", "Your balance covers about ${outlook.bufferDays} days of projected expenses."))
        if (Goal.Plan in profile.goals) add(Notice("Planning a purchase?", "Try a one-time purchase in What if to see how your balance changes."))
        if (Goal.Recurring in profile.goals && bills.isNotEmpty())
            add(Notice("Repeat payments", "${bills.size} recurring payments detected. Check their expected dates in Insights."))
        if (balance == null || !hasInputs) add(Notice("Complete your starting point",
            "Add your balance and monthly estimates in Profile to personalize your forecast."))
        if (isEmpty()) add(Notice("30-day outlook", "Projected cash flow is ${signed(outlook.net)}. Check Insights for the breakdown."))
    }.sortedByDescending { it.warning }
}
