package com.example.arthva

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ParserTest {
    private val day = LocalDate.of(2026,12,24)
    private val time = day.atTime(12,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val pkg = "com.google.android.apps.nbu.paisa.user"
    private fun sms(text: String) = TransactionParser.sms("AX-HDFCBK-S", text, time)
    private fun alert(text: String, delta: Long = 0) = TransactionParser.notification(pkg, text, time + delta, "notice")

    @Test fun debitParsesMerchantAndReferenceNotBalance() {
        val p = sms("Rs. 1,234.50 debited from A/c XX2345 to Swiggy on 23-12-26. UPI Ref No. 123456789012. Avl Bal INR 43,000.00")!!
        assertEquals(-123450L, p.amount)
        assertEquals("Swiggy", p.label)
        assertEquals(Category.Food, p.category)
        assertEquals("123456789012", p.reference)
        assertEquals(day.minusDays(1), p.date)
        assertEquals("HDFC SMS", p.source)
    }

    @Test fun standardBankFormats() {
        val credit = TransactionParser.sms("VM-SBIINB",
            "Your A/C X9012 is credited by INR 1,20,000.00 on 21-Dec-26 from ACME Salary UTR HDFC6078901122", time)!!
        assertTrue(credit.credit)
        assertEquals("ACME Salary", credit.label)
        assertEquals(12000000L, credit.amount)
        assertEquals(day.minusDays(3), credit.date)
        assertEquals("HDFC6078901122", credit.reference)
        val icici = TransactionParser.sms("AD-ICICIB", "ICICI Bank Acct XX125 debited for Rs 499.00 on 22/12/2026 UPI/DR/123456789111/NETFLIX/YESB/abc", time)!!
        assertEquals("NETFLIX", icici.label)
        assertEquals(Category.Leisure, icici.category)
        assertEquals("123456789111", icici.reference)
        assertEquals("Myntra", sms("INR 899 spent on card XX7211 at Myntra on 22/12/2026.")!!.label)
    }

    @Test fun supportsAlternateDebitAndCreditPhrasing() {
        val sbi = TransactionParser.sms("AD-SBIUPI", "A/c X8765 debited by 150.00 on 22-12-2026 trf to Blinkit Refno 654321234567", time)!!
        assertEquals(-15000L, sbi.amount)
        assertEquals("Blinkit", sbi.label)
        assertEquals("654321234567", sbi.reference)
        assertEquals("Mira", alert("Mira paid you ₹730")!!.label)
        assertEquals(73000L, alert("Mira paid you ₹730")!!.amount)
        assertEquals(-12550L, sms("Rs.125.50, debited from account at Swiggy")!!.amount)
        assertNull(alert("Your payment is on hold. Paid ₹500 to merchant"))
        assertNull(alert("Payment processing. You paid ₹150 to Amazon"))
    }

    @Test fun upiNotifications() {
        val debit = alert("You paid ₹315 to Uber. UPI transaction ID: 905612340001")!!
        assertEquals("Uber", debit.label)
        assertEquals(-31500L, debit.amount)
        assertEquals(Category.Travel, debit.category)
        assertEquals("905612340001", debit.reference)
        assertEquals("Google Pay", debit.source)
        assertEquals(day, debit.date)
        val p = TransactionParser.notification("com.phonepe.app", "Mira sent you ₹1,200", time, "a")!!
        assertEquals("Mira", p.label)
        assertEquals(120000L, p.amount)
        val received = TransactionParser.notification("net.one97.paytm", "Payment received ₹245.15 from Nisha via UPI", time, "b")!!
        assertEquals(24515L, received.amount)
        assertEquals("Nisha", received.label)
    }

    @Test fun rejectsNonPaymentsAndUntrustedOrigins() {
        val text = "Paid ₹399 to Zomato"
        assertNull(TransactionParser.sms("9999999999", text, time))
        assertNull(TransactionParser.notification("example.chat", text, time, "a"))
        listOf("OTP 321456", "Your one-time password", "Verification code 456789", "payment failed",
            "Pending", "declined", "request", "reversed", "processing", "Cashback offer", "will be debited",
            "unsuccessful", "reward", "not successful", "scheduled").forEach {
            assertNull(it, sms("$text. $it"))
            assertNull(it, alert("$text. $it"))
        }
        listOf("Avl balance INR 100.00", "Pay ₹200 to continue", "Payment of Rs 300 required",
            "Paid ₹-30", "Paid ₹0", "Paid ₹10.456", "Paid 234", "Debited. Available balance INR 1,500").forEach {
            assertNull(it, sms(it))
        }
    }

    @Test fun dedupMatchesEachDirectionAndPreservesLegitimateRepeats() {
        val a = sms("A/c debited INR 250 to VPA swiggy@bank UPI ref 123456780001")!!
        val b = alert("Paid ₹250 to Swiggy. UPI ref 123456780001", 550000)!!
        assertEquals(a, findDuplicate(listOf(a), b))
        assertEquals(b, findDuplicate(listOf(b), a))
        assertEquals(a, findDuplicate(listOf(a), a))
        assertNull(findDuplicate(listOf(a), b.copy(reference = "123456780002")))
        assertNull(findDuplicate(listOf(a), b.copy(amount = -25100)))
        assertNull(findDuplicate(listOf(a), b.copy(amount = 25000)))
        val noRef = alert("Paid ₹250 to Swiggy", 35000)!!
        assertEquals(a, findDuplicate(listOf(a), noRef))
        assertNull(findDuplicate(listOf(a), noRef.copy(receivedAt = time + 130000)))
        assertNull(findDuplicate(listOf(a), noRef.copy(label = "Uber")))
        val replay = a.copy(evidence = mapOf(a.source to "another"))
        assertEquals(a, findDuplicate(listOf(a), replay))
        assertNull(findDuplicate(listOf(a.copy(reference = null)), replay.copy(reference = null)))
        assertNull(findDuplicate(listOf(a.copy(evidence = emptyMap())), b))
    }

    @Test fun adjustmentsSurviveEditsAndRespectBalanceResets() {
        val profile = FinancialProfile("Test", balance = 100000, balanceSince = time)
        val row = Payment(day, "Store", -10000, recordedAt = time + 100)
        assertEquals(90000L, profile.withLedger(listOf(row)).balance)
        assertEquals(80000L, profile.withLedger(listOf(row.copy(amount = -20000))).balance)
        assertEquals(100000L, profile.withLedger(listOf(row.copy(adjusted = false))).balance)
        assertEquals(100000L, profile.copy(balanceSince = time + 500).withLedger(listOf(row)).balance)
        assertNull(profile.copy(balance = null).withLedger(listOf(row)).balance)
    }

    @Test fun paytmDepositAndProviderVariants() {
        val p = TransactionParser.notification("net.one97.paytm",
            "Received ₹1 from Pushkar Deposited in your Bank of India - 2294 on 24 December at 9:13 PM.", time, "pt")!!
        assertEquals("Pushkar", p.label)
        assertEquals(100L, p.amount)
        assertEquals("Paytm", p.source)
        assertEquals("2294", p.account)
        assertEquals("Bank of India", p.bankName)
        assertEquals(day.atTime(21, 13).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), p.eventTime)
        assertEquals("Mira", alert("You paid Mira ₹250")!!.label)
        assertEquals("Vikas", TransactionParser.notification("com.phonepe.app","Payment successful ₹89 to Vikas",time,"a")!!.label)
        assertEquals(-9900L, TransactionParser.notification("in.org.npci.upiapp","UPI transaction successful: ₹99 transferred to Mira",time,"a")!!.amount)
        assertNull(alert("You paid ₹45…"))
        assertNull(alert("Received ₹400 from Riya. Payment request"))
    }

    @Test fun maskedAccountAndAmbiguity() {
        val a = sms("Rs 300 debited from A/c XX2345 to Mira")!!
        val b = sms("Rs 300 debited from A/c XX1111 to Mira")!!
        val upi = alert("Paid ₹300 to Mira")!!
        assertEquals(setOf(a.id,b.id),matchAlert(listOf(a,b),upi).review)
        assertEquals(b,findDuplicate(listOf(a,b),upi.copy(account = "1111")))
        assertNull(findDuplicate(listOf(a),upi.copy(account = "0001")))
        assertEquals(upi,findDuplicate(listOf(upi),alert("Paid ₹300 to Mira UTR 123456789012",5000)!!))
    }

    @Test fun contactTransfersBothDirectionsRespectPermission() {
        listOf("Paid ₹80 to Mira","Received ₹80 from Mira").forEach { text ->
            val payment = alert(text)!!
            assertEquals(Category.Contacts, categorizeContact(payment, true) { _, label -> label }.category)
            assertNotEquals(Category.Contacts, categorizeContact(payment, false) { _, _ -> error("denied") }.category)
        }
        val phone = alert("Paid ₹10 to 9876543210@upi")!!
        val contact = categorizeContact(phone, true) { digits, _ -> if (digits == "9876543210") "Mira" else null }
        assertEquals(Category.Contacts, contact.category)
        assertNull(contact.lookupPhone)
    }

    @Test fun upiNotificationLayouts() {
        for (pkg in listOf("net.one97.paytm", "com.phonepe.app", "com.google.android.apps.nbu.paisa.user")) {
            fun parse(text: String) = TransactionParser.notification(pkg, text, time, "n")
            assertEquals(12500L, parse("Payment successful! ₹125 from Mira")!!.amount)
            assertEquals(-12500L, parse("₹125 to Mira Payment successful")!!.amount)
            assertEquals("Mira", parse("Transaction successful! ₹125 sent to Mira")!!.label)
            assertEquals(12500L, parse("Received ₹\u200e\u00a0125 from Mira")!!.amount)
            assertNull(parse("₹125 to Mira"))
            assertNull(parse("Payment successful! ₹125 from Mira pending"))
            assertNull(parse("Payment successful! ₹125 from Mira O\u200bTP 123456"))
        }
    }

    @Test fun expandedUpiFormats() {
        fun result(pkg: String, body: String, expected: Long) {
            val payment = requireNotNull(TransactionParser.notification(pkg, body, time, "alert"))
            assertEquals(expected, payment.amount)
            assertEquals("Mira", payment.label)
        }
        result("net.one97.paytm", "Money received from Mira INR 1.50", 150)
        result("com.phonepe.app", "Payment successful! Rs. 2,000.15 to Mira", -200015)
        result(pkg, "Mira has paid you 300.25 INR", 30025)
        result("in.org.npci.upiapp", "Sent to Mira ₹45.20", -4520)
        result(pkg, "GPay: ₹450 sent to you by Mira", 45000)
        result("net.one97.paytm", "Paytm UPI · ₹180 paid to Mira", -18000)
        result("com.phonepe.app", "₹99.50 transferred to Mira", -9950)
        result("com.phonepe.app", "₹320 deposited from Mira", 32000)
        assertNull(alert("Payment pending Rs. 200 to Mira"))
        assertNull(alert("Mira requested ₹300"))
    }

    @Test fun creditsAreNotFlippedByGenericPaymentSuccessfulHeader() {
        val a = TransactionParser.notification("com.phonepe.app",
            "Payment successful · ₹500 received from Rahul", time, "c1")!!
        assertEquals(50000L, a.amount)
        assertEquals("Rahul", a.label)
        val b = TransactionParser.notification(pkg,
            "Payment successful. Money received ₹1,250.50 from Priya", time, "c2")!!
        assertEquals(125050L, b.amount)
        assertEquals("Priya", b.label)
        val c = TransactionParser.notification("net.one97.paytm",
            "Payment successful! ₹300 credited from Amit", time, "c3")!!
        assertEquals(30000L, c.amount)
        assertEquals("Amit", c.label)
        val d = TransactionParser.notification("com.phonepe.app",
            "Payment successful! Refund of ₹249 processed from Swiggy", time, "c4")!!
        assertEquals(24900L, d.amount)
        assertNull(alert("Refund of ₹249 initiated"))
        val e = TransactionParser.notification("net.one97.paytm",
            "Paid ₹500 to Swiggy. Amount credited to Swiggy's account.", time, "d1")!!
        assertEquals(-50000L, e.amount)
        assertEquals("Swiggy", e.label)
        val f = TransactionParser.notification(pkg,
            "Payment successful | ₹120 paid to Swiggy", time, "d2")!!
        assertEquals(-12000L, f.amount)
        assertEquals("Swiggy", f.label)
    }

    @Test fun handlesRealWorldSuffixesAndCounterpartyCleanup() {
        val repeat = alert("Paid ₹250 to Swiggy · Pay again")!!
        assertEquals(-25000L, repeat.amount)
        assertEquals("Swiggy", repeat.label)
        val scratch = alert("Paid ₹250 to Zomato. Scratch card unlocked!")!!
        assertEquals(-25000L, scratch.amount)
        assertEquals("Zomato", scratch.label)
        assertNull(alert("You unlocked a ₹50 scratch card"))
        val pinMerchant = alert("Paid ₹180 to Pin Code Cafe")!!
        assertEquals(-18000L, pinMerchant.amount)
        assertEquals("Pin Code Cafe", pinMerchant.label)
        val done = alert("Payment of ₹199 to Netflix done")!!
        assertEquals(-19900L, done.amount)
        assertEquals("Netflix", done.label)
        val distant = alert("Payment successful on your linked bank account ending with digits for this quick transfer update now: Paid ₹75 to Chai")!!
        assertEquals(-7500L, distant.amount)
        assertEquals("Chai", distant.label)
        assertEquals("Swiggy", TransactionParser.cleanCounterparty("Swiggy"))
        assertNull(TransactionParser.cleanCounterparty("Google Pay"))
        assertNull(TransactionParser.cleanCounterparty("Payment successful"))
        assertNull(TransactionParser.cleanCounterparty("Money received"))
        assertNull(TransactionParser.cleanCounterparty("Paid ₹250"))
    }

    @Test fun handlesAddedToBankDisclaimersAndPaymentComplete() {
        val added = TransactionParser.notification("net.one97.paytm",
            "₹500 added to your Bank of India - 2294 from Rahul", time, "a1")!!
        assertEquals(50000L, added.amount)
        assertEquals("Rahul", added.label)
        assertEquals("2294", added.account)
        val addedPrefix = TransactionParser.notification("net.one97.paytm",
            "Added ₹250 to your account from Mira", time, "a2")!!
        assertEquals(25000L, addedPrefix.amount)
        assertEquals("Mira", addedPrefix.label)
        assertNull(TransactionParser.notification("net.one97.paytm",
            "Added ₹500 to your UPI Lite", time, "a3"))
        val sentDeposited = TransactionParser.notification("net.one97.paytm",
            "Pushkar sent ₹1 Deposited in your Bank of India - 2294", time, "a4")!!
        assertEquals(100L, sentDeposited.amount)
        assertEquals("Pushkar", sentDeposited.label)
        val disclaimer = TransactionParser.notification("com.phonepe.app",
            "Paid ₹200 to Swiggy. If not paid by you, call bank.", time, "a5")!!
        assertEquals(-20000L, disclaimer.amount)
        assertEquals("Swiggy", disclaimer.label)
        val complete = TransactionParser.notification(pkg,
            "Payment complete! ₹120 to Swiggy", time, "a6")!!
        assertEquals(-12000L, complete.amount)
        assertEquals("Swiggy", complete.label)
        val verified = TransactionParser.notification("net.one97.paytm",
            "Paid ₹150 to Zomato via UPI authentication", time, "a7")!!
        assertEquals(-15000L, verified.amount)
        assertEquals("Zomato", verified.label)
        assertTrue(isSystemRedacted("Sensitive notification content hidden"))
        assertFalse(isSystemRedacted("Paid ₹150 to Zomato"))
    }

    @Test fun localModelRequiresSettlementAndUserApprovedSource() {
        val incoming = "Incoming UPI transfer completed ₹1,250.75 from Mira"
        val outgoing = "Outgoing UPI transfer settled INR 250.50 to Mira"
        assertEquals(125075L, alert(incoming)!!.amount)
        assertEquals(-25050L, alert(outgoing)!!.amount)
        assertNull(alert("Inward transfer pending ₹500"))
        assertNull(alert("Inward transfer completed ₹200 OTP 123456"))
        assertNull(alert("Outgoing UPI transfer settled ₹100 ₹200"))
        assertNull(TransactionParser.notification("other.app", incoming, time, "a"))
        assertEquals(125075L, TransactionParser.notification("additional.upi", incoming, time, "a", approvedHandler = true)!!.amount)
    }
}
