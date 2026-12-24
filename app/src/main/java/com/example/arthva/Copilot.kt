package com.example.arthva

import kotlin.math.abs

/** Offline intent matching. Unsupported requests get examples instead of invented answers. */
fun FinanceEngine.answer(question: String): String {
    val q = question.lowercase().trim()
    fun has(expression: String) = Regex("\\b($expression)\\b").containsMatchIn(q)
    val amountText = Regex("""(?:₹|rs\.?|inr)?\s*([\d,]+(?:\.\d{1,2})?)\s*(k|lakh|lakhs)?\b""")
        .find(q)
    val amount = amountText?.let {
        val factor = when (it.groupValues[2]) { "k" -> 1000L; "lakh", "lakhs" -> 100000L; else -> 1L }
        parsePaise(normalizeAmount(it.groupValues[1]))?.takeIf { n -> n <= 99_999_999_999_999L / factor }?.times(factor)
    }
    if (has("afford|what if|buy|spend an extra|can i spend") || (amount != null && has("purchase"))) {
        if (has("percent") || "%" in q) return "Use a rupee amount for this scenario, for example “What if I cut spending by ₹2,000?”"
        if (amount == null || amount == 0L) return "Include a positive amount, for example “What if I buy a ₹5,000 phone?”"
        val change = when {
            has("emi|subscription") -> Change.Emi
            has("income drops|pay cut|salary drops|earn less|lower income") -> Change.Loss
            has("cut|reduce|less spending|spend less|save more") -> Change.Cut
            has("raise|extra income|earn more") -> Change.Extra
            else -> Change.Purchase
        }
        if (!hasInputs) return "Add income or expenses in Profile before running a projection."
        if (change == Change.Cut && amount > flexible) return "Estimated flexible spending is " + flexible.inr() + " per month. Try a smaller cut."
        if (change == Change.Loss && amount > outlook.income) return "That exceeds the projected monthly income of " + outlook.income.inr() + "."
        val result = forecast(30, change, amount)
        return change.title + " of " + amount.inr() + " would put projected 30-day cash flow at " +
            signed(result.net) + " instead of " + signed(outlook.net) +
            if (balance != null) ". Estimated closing balance is " + result.closing.inr() +
                " and the lowest balance is " + result.lowest.inr() + "."
            else ". Set your balance in Profile to see how much would remain."
    }
    if (has("recurring|subscriptions?|upcoming|due|repeats?|fixed payments|autopay")) {
        val items = if (has("subscriptions?")) bills.filter { it.last.category == Category.Leisure } else bills
        return if (items.isEmpty()) "No matching repeat payments detected. I look for three consistent payments."
        else "Next expected payments\n" + items.joinToString("\n") {
            it.last.label + " · " + abs(it.last.amount).inr() + " · " + it.next.shortDate()
        }
    }
    if (has("alerts?|risk|warnings?")) return alerts().take(3).joinToString("\n\n") { it.body }
    if (has("financial health|health score|buffer|runway|how long") || q == "health") {
        if (!hasInputs) return "Add monthly estimates or transactions to calculate your indicators."
        return "Projected savings rate: " + (outlook.savingsPercent?.let { "$it%" } ?: "unavailable") +
            ". Cash buffer: " + (outlook.bufferDays?.let { "$it days" } ?: "unavailable") +
            ". Expected fixed payments: " + outlook.commitments.inr() + " over 30 days."
    }
    if (has("forecast|predict|projection|next month|next (30|60|90) days|will i have|cash ?flow|in (30|60|90) days")) {
        if (!hasInputs) return "Add your income and expenses in Profile for a forecast."
        val days = when { has("90") -> 90; has("60") -> 60; else -> 30 }
        val forecast = forecast(days)
        return "Over the next $days days I estimate " + forecast.income.inr() + " in and " +
            forecast.expenses.inr() + " out. That’s " + signed(forecast.net) + " in net cash flow." +
            (forecast.closing?.let { " Projected balance: " + it.inr() + "." } ?: "")
    }
    if (has("balance|how much do i have|money left")) return balance?.let {
        "Available balance is " + it.inr() + " based on your last update."
    } ?: "Set your available balance in Profile."
    val month = today.withDayOfMonth(1)
    val range = when {
        has("yesterday") -> today.minusDays(1) to today.minusDays(1)
        has("today") -> today to today
        has("last month|previous month") -> month.minusMonths(1) to month.minusDays(1)
        has("this month|so far") -> month to today
        has("last week") -> today.minusDays(today.dayOfWeek.value + 6L) to today.minusDays(today.dayOfWeek.value.toLong())
        has("this week") -> today.minusDays(today.dayOfWeek.value - 1L) to today
        has("7 days|week") -> today.minusDays(6) to today
        has("90 days|three months|3 months") -> today.minusDays(89) to today
        else -> today.minusDays(29) to today
    }
    val period = if (range.first == range.second) range.first.shortDate() else
        range.first.shortDate() + " – " + range.second.shortDate()
    val rows = history.filter { it.date in range.first..range.second }
    val merchant = history.map { it.label.lowercase() }.distinct().sortedByDescending { it.length }
        .firstOrNull { it.length >= 3 && Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(q) }
    val category = Category.entries.firstOrNull { it != Category.Income && it.matches(q) }
    val incoming = has("income|earn|earned|received|salary|paycheck|credits?")
    val savings = has("saved|save|savings|surplus|left over")
    val ranking = has("top|biggest|most|largest|where|breakdown|categories|highest")
    if (merchant == null && category == null && has("on|at") && !has("balance|most|breakdown|categories"))
        return "I couldn’t match that merchant or category. Try its name from Activity."
    if (merchant == null && category == null && !incoming && !savings && !ranking &&
        !has("expenses?|spend|spent|spending|payments?|transactions?|outflows?"))
        return "I can check spending by category or merchant, income, recurring payments and forecasts. Try “How much did I spend on food this month?”"
    if (rows.isEmpty()) return "No transactions recorded for $period."
    val totals = rows.totals()
    if (savings && category == null && merchant == null)
        return "$period · Income of " + totals.income.inr() + " minus spending of " +
            totals.spent.inr() + " gives " + signed(totals.net) + " in net cash flow."
    if (ranking && !incoming && merchant == null && category == null && !has("transaction|payment|purchase|expense")) {
        val groups = rows.spending().take(3)
        return if (groups.isEmpty()) "No spending recorded for $period." else "Top spending for $period\n" +
            groups.joinToString("\n") { it.first.title + " · " + it.second.inr() }
    }
    val selected = rows.filter {
        when {
            merchant != null -> it.label.lowercase() == merchant
            category != null -> it.category == category
            has("salary") -> "salary" in it.label.lowercase()
            else -> it.credit == incoming
        }
    }
    val title = merchant?.replaceFirstChar { it.uppercase() } ?: category?.title ?: if (incoming) "Income" else "Spending"
    if (selected.isEmpty()) return "$title · No matching entries for $period."
    if (ranking) {
        val largest = selected.maxBy { abs(it.amount) }
        return "Largest entry for $period · " + largest.label + " on " + largest.date.shortDate() + " for " + signed(largest.amount) + "."
    }
    return "$title · $period\n" + selected.sumOf { abs(it.amount) }.inr() +
        " across " + selected.size + if (selected.size == 1) " transaction." else " transactions."
}
