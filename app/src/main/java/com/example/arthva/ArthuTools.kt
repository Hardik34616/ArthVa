package com.example.arthva

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.math.abs

/**
 * Local exact-paise tool definitions & executors for the Arthu AI Copilot.
 * Outputs intentionally strip sensitive identifiers (account numbers, UTR/ref IDs, phone numbers, raw SMS).
 */
internal object ArthuTools {

    private fun rupees(paise: Long): String =
        BigDecimal.valueOf(paise, 2).stripTrailingZeros().toPlainString()

    private fun fn(name: String, description: String, props: JSONObject = JSONObject(), required: List<String> = emptyList()): JSONObject =
        JSONObject()
            .put("type", "function")
            .put("function", JSONObject()
                .put("name", name)
                .put("description", description)
                .put("parameters", JSONObject()
                    .put("type", "object")
                    .put("properties", props)
                    .apply { if (required.isNotEmpty()) put("required", JSONArray(required)) }))

    private fun prop(type: String, desc: String, enumValues: List<String>? = null): JSONObject =
        JSONObject().put("type", type).put("description", desc).apply {
            if (enumValues != null) put("enum", JSONArray(enumValues))
        }

    fun declarations(): JSONArray = JSONArray().apply {
        put(fn(
            "get_account_summary",
            "Returns user's profile (occupation, goals), current available balance, monthly estimates, health score (0-100), stress level, top stress driver, safe-to-spend today, and 30-day totals."
        ))
        put(fn(
            "query_transactions",
            "Search sanitized transactions by date range, category, merchant keyword, type, or amount range (in INR).",
            JSONObject()
                .put("start_date", prop("string", "Start date YYYY-MM-DD (optional, defaults to 30 days ago)"))
                .put("end_date", prop("string", "End date YYYY-MM-DD (optional, defaults to today)"))
                .put("category", prop("string", "Category name filter (optional)", Category.entries.map { it.name }))
                .put("merchant", prop("string", "Case-insensitive merchant substring filter (optional)"))
                .put("type", prop("string", "Filter by debit or credit (optional)", listOf("debit", "credit", "all")))
                .put("min_amount", prop("number", "Minimum absolute amount in INR (optional)"))
                .put("max_amount", prop("number", "Maximum absolute amount in INR (optional)"))
                .put("limit", prop("integer", "Max rows to return (1-40, default 20)"))
        ))
        put(fn(
            "get_spending_breakdown",
            "Aggregates spending over a date range grouped by category, merchant, or weekday.",
            JSONObject()
                .put("start_date", prop("string", "Start date YYYY-MM-DD (optional, defaults to 30 days ago)"))
                .put("end_date", prop("string", "End date YYYY-MM-DD (optional, defaults to today)"))
                .put("group_by", prop("string", "Grouping mode", listOf("category", "merchant", "weekday"))),
            required = listOf("group_by")
        ))
        put(fn(
            "get_recurring_and_bills",
            "Lists detected recurring payments/subscriptions and upcoming due dates within the next N days.",
            JSONObject().put("days", prop("integer", "Lookahead days (7-90, default 30)"))
        ))
        put(fn(
            "get_anomalies_and_leakage",
            "Detects spending spikes, recurring bill price hikes, small-payment leakage, and unusually large expenses.",
            JSONObject().put("days", prop("integer", "Lookback days (7-90, default 30)"))
        ))
        put(fn(
            "run_forecast",
            "Runs the weekday-weighted cash-flow forecast with p10/p50/p90 uncertainty bounds and chronological backtest accuracy.",
            JSONObject().put("days", prop("integer", "Horizon days (30, 60, or 90, default 30)"))
        ))
        put(fn(
            "simulate_plan",
            "Simulates one or more compound financial changes against the current plan without modifying saved data.",
            JSONObject()
                .put("days", prop("integer", "Horizon days (1-90, default 30)"))
                .put("changes", JSONObject()
                    .put("type", "array")
                    .put("description", "List of hypothetical changes")
                    .put("items", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject()
                            .put("kind", prop("string", "Change type", Change.entries.map { it.name }))
                            .put("amount_rupees", prop("number", "Positive INR amount"))
                            .put("start_day", prop("integer", "Days from today to apply (0 = today)")))
                        .put("required", JSONArray(listOf("kind", "amount_rupees"))))),
            required = listOf("changes")
        ))
    }

    fun readableLabel(name: String): String = when (name) {
        "get_account_summary" -> "account summary"
        "query_transactions" -> "transactions"
        "get_spending_breakdown" -> "spending breakdown"
        "get_recurring_and_bills" -> "recurring bills"
        "get_anomalies_and_leakage" -> "anomalies"
        "run_forecast" -> "forecast"
        "simulate_plan" -> "what-if simulator"
        else -> name
    }

    fun execute(engine: FinanceEngine, name: String, rawArgs: String): String = runCatching {
        val args = if (rawArgs.isBlank()) JSONObject() else JSONObject(rawArgs)
        when (name) {
            "get_account_summary" -> accountSummary(engine)
            "query_transactions" -> queryTransactions(engine, args)
            "get_spending_breakdown" -> spendingBreakdown(engine, args)
            "get_recurring_and_bills" -> recurringBills(engine, args)
            "get_anomalies_and_leakage" -> anomalies(engine, args)
            "run_forecast" -> forecastTool(engine, args)
            "simulate_plan" -> simulateTool(engine, args)
            else -> JSONObject().put("error", "Unknown tool: $name")
        }.toString()
    }.getOrElse { err ->
        JSONObject().put("error", "Invalid tool arguments: ${err.message ?: "parse error"}").toString()
    }

    private fun parseDateArg(raw: String?, fallback: LocalDate): LocalDate =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: fallback

    private fun accountSummary(engine: FinanceEngine): JSONObject {
        val health = engine.healthBreakdown()
        val totals30 = engine.last(30).totals()
        val prior30 = engine.last(30, 30).totals()
        return JSONObject().apply {
            put("today", engine.today.toString())
            put("name", engine.profile.name)
            put("occupation", engine.profile.occupation ?: "Not specified")
            put("goals", JSONArray(engine.profile.goals.map { it.title }))
            put("available_balance_inr", engine.balance?.let(::rupees) ?: "Not set")
            put("monthly_income_estimate_inr", engine.profile.income?.let(::rupees) ?: "Not set")
            put("monthly_expenses_estimate_inr", engine.profile.expenses?.let(::rupees) ?: "Not set")
            put("monthly_commitments_estimate_inr", engine.profile.commitments?.let(::rupees) ?: "Not set")
            put("health_score", health.score)
            put("stress_level", health.level.title)
            put("top_stress_driver", health.topDriver)
            put("safe_to_spend_today_inr", health.safeToSpendToday?.let(::rupees) ?: "Not available")
            put("last_30d_income_inr", rupees(totals30.income))
            put("last_30d_spent_inr", rupees(totals30.spent))
            put("last_30d_net_inr", rupees(totals30.net))
            put("prev_30d_spent_inr", rupees(prior30.spent))
            put("total_transactions_recorded", engine.history.size)
            put("recurring_bills_count", engine.bills.size)
            put("savings_rate_pct", engine.outlook.savingsPercent ?: JSONObject.NULL)
            put("buffer_days", engine.outlook.bufferDays ?: JSONObject.NULL)
        }
    }

    private fun queryTransactions(engine: FinanceEngine, args: JSONObject): JSONObject {
        val start = parseDateArg(args.optString("start_date"), engine.today.minusDays(29))
        val end = parseDateArg(args.optString("end_date"), engine.today)
        val catName = args.optString("category").takeIf { it.isNotBlank() }
        val category = catName?.let { n -> Category.entries.firstOrNull { it.name.equals(n, true) } }
        val merchant = args.optString("merchant").trim().takeIf { it.isNotBlank() }
        val type = args.optString("type", "all").lowercase()
        val minPaise = if (args.has("min_amount") && !args.isNull("min_amount")) (args.optDouble("min_amount", 0.0) * 100).toLong() else null
        val maxPaise = if (args.has("max_amount") && !args.isNull("max_amount")) (args.optDouble("max_amount", 0.0) * 100).toLong() else null
        val limit = args.optInt("limit", 20).coerceIn(1, 40)

        val matched = engine.history.filter { p ->
            p.date in start..end &&
                (category == null || p.category == category) &&
                (merchant == null || p.label.contains(merchant, true)) &&
                (type == "all" || (type == "credit" && p.credit) || (type == "debit" && !p.credit)) &&
                (minPaise == null || abs(p.amount) >= minPaise) &&
                (maxPaise == null || abs(p.amount) <= maxPaise)
        }
        val rows = JSONArray()
        matched.take(limit).forEach { p ->
            rows.put(JSONObject()
                .put("date", p.date.toString())
                .put("merchant", p.label)
                .put("category", p.category.title)
                .put("type", if (p.credit) "credit" else "debit")
                .put("amount_inr", rupees(abs(p.amount))))
        }
        return JSONObject()
            .put("start_date", start.toString())
            .put("end_date", end.toString())
            .put("matched_count", matched.size)
            .put("total_credit_inr", rupees(matched.filter { it.credit }.sumOf { it.amount }))
            .put("total_debit_inr", rupees(matched.filterNot { it.credit }.sumOf { abs(it.amount) }))
            .put("transactions", rows)
    }

    private fun spendingBreakdown(engine: FinanceEngine, args: JSONObject): JSONObject {
        val start = parseDateArg(args.optString("start_date"), engine.today.minusDays(29))
        val end = parseDateArg(args.optString("end_date"), engine.today)
        val groupBy = args.optString("group_by", "category").lowercase()
        val debits = engine.history.filter { !it.credit && it.date in start..end }
        val total = debits.sumOf { abs(it.amount) }
        val items = JSONArray()
        when (groupBy) {
            "merchant" -> debits.groupBy { it.label }
                .mapValues { (_, list) -> list.sumOf { abs(it.amount) } to list.size }
                .entries.sortedByDescending { it.value.first }.take(12).forEach { (label, pair) ->
                    items.put(JSONObject().put("name", label).put("spent_inr", rupees(pair.first)).put("count", pair.second))
                }
            "weekday" -> {
                val grouped = debits.groupBy { it.date.dayOfWeek }
                java.time.DayOfWeek.entries.forEach { dow ->
                    val list = grouped[dow].orEmpty()
                    items.put(JSONObject().put("name", dow.name.lowercase().replaceFirstChar { it.uppercase() })
                        .put("spent_inr", rupees(list.sumOf { abs(it.amount) })).put("count", list.size))
                }
            }
            else -> debits.spending().forEach { (cat, amt) ->
                val pct = if (total == 0L) 0 else (amt * 100.0 / total).toInt()
                items.put(JSONObject().put("name", cat.title).put("spent_inr", rupees(amt)).put("share_pct", pct))
            }
        }
        return JSONObject()
            .put("start_date", start.toString())
            .put("end_date", end.toString())
            .put("group_by", groupBy)
            .put("total_spent_inr", rupees(total))
            .put("items", items)
    }

    private fun recurringBills(engine: FinanceEngine, args: JSONObject): JSONObject {
        val days = args.optInt("days", 30).coerceIn(7, 90)
        val horizon = engine.today.plusDays(days.toLong())
        val items = JSONArray()
        engine.patterns.forEach { pattern ->
            if (pattern.next <= horizon) {
                items.put(JSONObject()
                    .put("name", pattern.last.label)
                    .put("category", pattern.last.category.title)
                    .put("type", if (pattern.last.credit) "income" else "bill")
                    .put("amount_inr", rupees(abs(pattern.last.amount)))
                    .put("frequency", pattern.frequency)
                    .put("next_due", pattern.next.toString()))
            }
        }
        return JSONObject().put("days", days).put("items", items)
    }

    private fun anomalies(engine: FinanceEngine, args: JSONObject): JSONObject {
        val days = args.optInt("days", 30).coerceIn(7, 90)
        val items = JSONArray()
        engine.anomaliesAndLeakage(days).forEach { a ->
            items.put(JSONObject()
                .put("title", a.title)
                .put("detail", a.detail)
                .put("warning", a.warning))
        }
        return JSONObject().put("days", days).put("anomalies", items)
    }

    private fun forecastTool(engine: FinanceEngine, args: JSONObject): JSONObject {
        val days = args.optInt("days", 30).coerceIn(7, 90)
        val uf = engine.uncertaintyForecast(days)
        val bt = engine.backtestForecast()
        return JSONObject().apply {
            put("days", days)
            put("expected_income_inr", rupees(uf.expectedIncome))
            put("expected_expenses_inr", rupees(uf.expectedExpenses))
            put("recurring_commitments_inr", rupees(uf.commitments))
            put("projected_net_inr", rupees(uf.expectedIncome - uf.expectedExpenses))
            if (uf.knownBalance) {
                put("closing_low_p10_inr", rupees(uf.lowPath.last()))
                put("closing_expected_p50_inr", rupees(uf.midPath.last()))
                put("closing_high_p90_inr", rupees(uf.highPath.last()))
                put("shortfall_day", uf.shortfallDay?.let { engine.today.plusDays(it.toLong()).toString() } ?: JSONObject.NULL)
            }
            if (bt != null) {
                put("backtest_window_days", bt.windowDays)
                put("backtest_accuracy_pct", bt.accuracyPercent)
                put("backtest_daily_mae_inr", rupees(bt.maeDailyPaise))
            }
        }
    }

    private fun simulateTool(engine: FinanceEngine, args: JSONObject): JSONObject {
        val days = args.optInt("days", 30).coerceIn(1, 90)
        val arr = args.optJSONArray("changes") ?: JSONArray()
        val changes = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val kind = Change.entries.firstOrNull { it.name.equals(obj.optString("kind"), true) } ?: continue
                val amtPaise = runCatching {
                    BigDecimal.valueOf(obj.optDouble("amount_rupees", 0.0)).movePointRight(2).longValueExact()
                }.getOrNull()?.takeIf { it > 0L } ?: continue
                add(ScenarioChange(kind, amtPaise, obj.optInt("start_day", 0).coerceIn(0, days)))
            }
        }
        val base = engine.forecast(days)
        val after = engine.simulateCompound(days, changes)
        val shortfall = if (after.knownBalance) after.path.indexOfFirst { it < 0 }.takeIf { it >= 0 } else null
        return JSONObject().apply {
            put("days", days)
            put("baseline_net_inr", rupees(base.net))
            put("scenario_net_inr", rupees(after.net))
            put("net_difference_inr", rupees(after.net - base.net))
            if (after.knownBalance) {
                put("baseline_closing_inr", rupees(base.path.last()))
                put("scenario_closing_inr", rupees(after.path.last()))
                put("scenario_lowest_inr", rupees(after.path.min()))
                put("shortfall_date", shortfall?.let { engine.today.plusDays(it.toLong()).toString() } ?: JSONObject.NULL)
            }
        }
    }

    /** Compact PII-free snapshot used for AI Weekly Brief and non-tool-calling fallback models. */
    fun buildCompactSnapshot(engine: FinanceEngine): JSONObject = JSONObject().apply {
        put("summary", accountSummary(engine))
        put("top_categories_30d", spendingBreakdown(engine, JSONObject().put("group_by", "category")).getJSONArray("items"))
        put("weekday_spending_30d", spendingBreakdown(engine, JSONObject().put("group_by", "weekday")).getJSONArray("items"))
        put("upcoming_bills", recurringBills(engine, JSONObject().put("days", 30)).getJSONArray("items"))
        put("anomalies", anomalies(engine, JSONObject().put("days", 30)).getJSONArray("anomalies"))
        put("forecast_30d", forecastTool(engine, JSONObject().put("days", 30)))
    }
}
