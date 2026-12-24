package com.example.arthva

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class IntelligenceTest {
    private val today = LocalDate.of(2026, 12, 24)

    private fun richProfile(): FinancialProfile {
        val rows = buildList {
            listOf(65L, 35L, 5L).forEach {
                add(Payment(today.minusDays(it), "Acme Corp Salary", 5000000L, Category.Income, reference = "SAL$it", account = "2294", evidence = mapOf("HDFC SMS" to "s$it")))
            }
            listOf(63L, 33L, 3L).forEach {
                add(Payment(today.minusDays(it), "Greenwood Rent", -1200000L, Category.Home, reference = "RNT$it", account = "2294", evidence = mapOf("HDFC SMS" to "r$it")))
            }
            add(Payment(today.minusDays(62), "Netflix", -49900L, Category.Leisure, reference = "NF1", evidence = mapOf("HDFC SMS" to "n1")))
            add(Payment(today.minusDays(32), "Netflix", -49900L, Category.Leisure, reference = "NF2", evidence = mapOf("HDFC SMS" to "n2")))
            add(Payment(today.minusDays(2), "Netflix", -64900L, Category.Leisure, reference = "NF3", evidence = mapOf("HDFC SMS" to "n3")))
            // Swiggy spike in recent 30 days
            listOf(50L, 43L, 36L).forEach {
                add(Payment(today.minusDays(it), "Swiggy", -30000L, Category.Food, evidence = mapOf("HDFC SMS" to "swp$it")))
            }
            listOf(22L, 17L, 12L, 8L, 4L, 1L).forEach {
                add(Payment(today.minusDays(it), "Swiggy", -65000L, Category.Food, evidence = mapOf("HDFC SMS" to "swr$it")))
            }
            // Small-payment leakage under ₹200 in last 7 days
            (0L..6L).forEach {
                add(Payment(today.minusDays(it), "Tapri Chai", -8000L, Category.Food, evidence = mapOf("HDFC SMS" to "ch$it")))
            }
            // Unusually large single debit
            add(Payment(today.minusDays(6), "Croma Electronics", -800000L, Category.Shopping, reference = "BIG999999999", account = "2294", evidence = mapOf("HDFC SMS" to "big")))
        }
        return FinancialProfile(
            name = "Test User",
            job = Occupation.Salaried,
            income = 5000000L,
            balance = 3800000L,
            expenses = 1200000L,
            commitments = 1264900L,
            goals = setOf(Goal.Save, Goal.Control),
            ledger = rows
        )
    }

    @Test fun healthBreakdownAndStressRadarRespondToBalance() {
        val healthy = FinanceEngine(richProfile(), today).healthBreakdown()
        assertTrue(healthy.score in 0..100)
        assertNotNull(healthy.safeToSpendToday)
        assertEquals(StressLevel.Calm, healthy.level)

        val stressed = FinanceEngine(richProfile().copy(balance = 500000L), today).healthBreakdown()
        assertEquals(StressLevel.High, stressed.level)
        assertTrue(stressed.score < healthy.score)
        assertTrue(stressed.topDriver.isNotBlank())
    }

    @Test fun uncertaintyForecastAndBacktestProduceValidBounds() {
        val engine = FinanceEngine(richProfile(), today)
        val uf = engine.uncertaintyForecast(30)
        assertEquals(31, uf.midPath.size)
        assertEquals(31, uf.lowPath.size)
        assertEquals(31, uf.highPath.size)
        for (i in uf.midPath.indices) {
            assertTrue(uf.lowPath[i] <= uf.midPath[i])
            assertTrue(uf.midPath[i] <= uf.highPath[i])
        }
        val bt = engine.backtestForecast()
        assertNotNull(bt)
        assertTrue(bt!!.accuracyPercent in 0..100)
        assertTrue(bt.maeDailyPaise >= 0L)
    }

    @Test fun anomaliesDetectSpikePriceHikeLeakageAndLargeDebit() {
        val anomalies = FinanceEngine(richProfile(), today).anomaliesAndLeakage(30)
        val titles = anomalies.map { it.title }
        assertTrue(titles.any { it.contains("Food", true) && it.contains("spike", true) })
        assertTrue(titles.any { it.contains("Netflix", true) && it.contains("increase", true) })
        assertTrue(titles.any { it.contains("leakage", true) })
    }

    @Test fun compoundSimulatorComparesPlansAccurately() {
        val engine = FinanceEngine(richProfile(), today)
        val base = engine.forecast(60)
        val buyNow = engine.simulateCompound(60, listOf(ScenarioChange(Change.Purchase, 2000000L)))
        assertEquals(base.path.first() - 2000000L, buyNow.path.first())
        val emiAndCut = engine.simulateCompound(
            60,
            listOf(ScenarioChange(Change.Emi, 400000L), ScenarioChange(Change.Cut, 300000L))
        )
        assertEquals(base.path.first(), emiAndCut.path.first())
        assertTrue(emiAndCut.net > buyNow.net)
    }

    @Test fun arthuToolsReturnExactDataAndStripSensitiveFields() {
        val engine = FinanceEngine(richProfile(), today)
        val summary = ArthuTools.execute(engine, "get_account_summary", "{}")
        assertTrue(summary.contains("38000"))
        assertTrue(summary.contains("health_score"))
        assertFalse(summary.contains("2294"))

        val txns = ArthuTools.execute(engine, "query_transactions", """{"merchant":"Swiggy","limit":5}""")
        assertTrue(txns.contains("Swiggy"))
        assertFalse(txns.contains("BIG999999999"))
        assertFalse(txns.contains("2294"))
        assertFalse(txns.contains("HDFC SMS"))

        val breakdown = ArthuTools.execute(engine, "get_spending_breakdown", """{"group_by":"weekday"}""")
        assertTrue(breakdown.contains("Monday"))

        val bills = ArthuTools.execute(engine, "get_recurring_and_bills", """{"days":30}""")
        assertTrue(bills.contains("Greenwood Rent"))

        val anom = ArthuTools.execute(engine, "get_anomalies_and_leakage", """{"days":30}""")
        assertTrue(anom.contains("Netflix"))

        val fc = ArthuTools.execute(engine, "run_forecast", """{"days":30}""")
        assertTrue(fc.contains("closing_low_p10_inr"))

        val sim = ArthuTools.execute(engine, "simulate_plan", """{"days":30,"changes":[{"kind":"Purchase","amount_rupees":15000}]}""")
        assertTrue(sim.contains("scenario_closing_inr"))
    }

    @Test fun aiSettingsRoundTripAndMasksKeys() {
        val original = AiSettings(
            enabled = true,
            preferred = AiProvider.OpenRouter,
            language = ArthuLanguage.Hindi,
            apiKeys = mapOf(AiProvider.Groq to "fake_test_key_1234", AiProvider.OpenRouter to "sk_test_abcd"),
            models = mapOf(AiProvider.Groq to "custom-model")
        )
        val decoded = AiSettings.decode(original.encode())
        assertEquals(original, decoded)
        assertEquals(listOf(AiProvider.OpenRouter, AiProvider.Groq), decoded.orderedConfigured())
        assertEquals("fake••••1234", decoded.maskedKey(AiProvider.Groq))
        assertEquals("Not set", decoded.maskedKey(AiProvider.GoogleAi))
    }
}
