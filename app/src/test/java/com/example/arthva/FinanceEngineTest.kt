package com.example.arthva

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class FinanceEngineTest {
    private val today = LocalDate.of(2026, 12, 24)
    private val profile = FinancialProfile("Riya", income = 5000000L, balance = 2500000L,
        expenses = 2000000L, commitments = 500000L, goals = setOf(Goal.Save))
    private fun manual(vararg rows: Payment) = FinanceEngine(profile.copy(ledger = rows.toList()), today)

    @Test fun merchantCategories() {
        assertEquals(Category.Food, Payment(today, "UPI / Swiggy", -21900L).category)
        assertEquals(Category.Travel, Payment(today, "UBER India", -23000L).category)
        assertEquals(Category.Income, Payment(today, "Uber refund", 1200L).category)
        assertEquals(Category.Other, Payment(today, "Unknown payee", -100L).category)
    }

    @Test fun repeatDetectionRespectsDateDirectionAndTolerance() {
        val rows = (0..2).map { Payment(today.minusMonths(it.toLong()), "Rent", -1000000L) }
        assertEquals(today.plusMonths(1), detectPatterns(rows.reversed(), today).single().next)
        assertTrue(detectPatterns(rows.drop(1), today).isEmpty())
        assertTrue(detectPatterns(rows.take(2) + rows.last().copy(amount = -1200000L), today).isEmpty())
        assertTrue(detectPatterns(rows.take(2) + rows.last().copy(amount = 1000000L), today).isEmpty())
        assertTrue(detectPatterns(rows.map { it.copy(date = it.date.minusYears(1)) }, today).isEmpty())
        val weekly = (0..2).map { Payment(today.minusWeeks(it.toLong()), "Tutor", -35000L) }
        assertTrue(detectPatterns(weekly, today).single().weekly)
        assertEquals(140000L, FinanceEngine(FinancialProfile("A", ledger = weekly), today).outlook.expenses)
    }

    @Test fun forecastUsesProfileAndAvoidsCountingTwice() {
        val payments = (0L..2L).map { Payment(today.minusDays(10).minusMonths(it), "EMI", -500000L) }
        val result = manual(*payments.toTypedArray()).outlook
        assertEquals(5000000L, result.income)
        assertEquals(2500000L, result.expenses)
        assertEquals(5000000L, result.closing)
        assertEquals(30, result.bufferDays)
        assertEquals(50, result.savingsPercent)
        assertEquals(10, result.fixedPercent)
    }

    @Test fun personalAlertsFlagShortfallsAndGoals() {
        val risky = FinanceEngine(profile.copy(income = 100L, balance = 50L), today)
        assertTrue(risky.alerts().first().warning)
        assertTrue(risky.outlook.lowest!! < 0)
        assertTrue(manual().alerts().any { "savings" in it.title })
        val slightRise = manual(Payment(today,"New",-10001),Payment(today.minusDays(30),"Old",-10000),
            Payment(today.minusDays(70), "Prior",-20))
        assertTrue(slightRise.alerts().any { it.title == "Spending is up" })
    }

    @Test fun whatIfDoesNotChangeOriginalInputs() {
        val engine = manual()
        val base = engine.forecast(90)
        val purchase = engine.forecast(90, Change.Purchase, 100000)
        assertEquals(100000L, base.net - purchase.net)
        assertEquals(profile.balance!! - 100000L, purchase.path.first())
        assertEquals(300000L, base.net - engine.forecast(90, Change.Emi, 100000).net)
        assertEquals(300000L, engine.forecast(90, Change.Cut, 100000).net - base.net)
        assertEquals(300000L, engine.forecast(90, Change.Extra, 100000).net - base.net)
        assertEquals(300000L, base.net - engine.forecast(90, Change.Loss, 100000).net)
        assertEquals(base, engine.forecast(90))
    }

    @Test fun dailySeriesReconcilesWithTotalsAndAdjustsForMissingBalance() {
        val rows = listOf(Payment(today.minusDays(1), "Salary", 10000),
            Payment(today, "Uber", -3000), Payment(today.minusDays(7), "Outside", -500000))
        val engine = FinanceEngine(FinancialProfile("A", ledger = rows), today)
        assertEquals(3000L, engine.dailySpending(7).sum())
        assertEquals(7000L, engine.trend(7).last())
        assertNull(engine.outlook.closing)
        assertEquals("−₹1,234.50", (-123450L).inr())
    }

    @Test fun noEntriesMeansNoGeneratedHistory() {
        assertTrue(manual().history.isEmpty())
        assertEquals(profile.balance, manual().balance)
        assertEquals(0L, manual().dailySpending(30).sum())
    }

    @Test fun expensesAloneDoNotEraseKnownProfileIncome() {
        val rows = List(8) { index -> Payment(today.minusDays(index * 10L), "Shop $index", -55000L) }
        val engine = manual(*rows.toTypedArray())
        assertTrue(engine.useHistory)
        assertEquals(profile.income, engine.outlook.income)
    }

    @Test fun dueTodayAndUnrecognizedRequests() {
        val rows = (1L..3L).map { Payment(today.minusMonths(it), "Broadband", -9900L) }
        val engine = manual(*rows.toTypedArray())
        assertEquals(today, engine.bills.single().next)
        assertTrue(engine.answer("What if I cut expenses by 10%?").contains("rupee amount"))
        assertTrue(engine.answer("How much did I spend at MysteryCo?").contains("couldn’t match"))
    }

    @Test fun offlineQueriesUseRecordedAmountsAndPeriods() {
        val engine = manual(Payment(today, "Zomato", -12000), Payment(today, "Uber", -10000),
            Payment(today.minusMonths(1), "Swiggy", -92300))
        assertTrue(engine.answer("What did I spend on food this month?").contains("₹120"))
        assertTrue(engine.answer("How much did I spend last month?").contains("₹923"))
        assertTrue(engine.answer("Uber today").contains("₹100"))
        assertTrue(engine.answer("What if I buy a ₹5,000 phone?").contains("₹45,000"))
        assertTrue(engine.answer("What is my balance?").contains("₹25,000"))
        assertTrue(engine.answer("Show my forecast").contains("₹50,000"))
        assertTrue(engine.answer("Where did I spend the most this month?").contains("Food"))
        assertTrue(engine.answer("Translate this").contains("Try"))
    }
}
