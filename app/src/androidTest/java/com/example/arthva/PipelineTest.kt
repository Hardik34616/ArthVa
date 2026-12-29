package com.example.arthva

import android.app.Application
import android.content.Intent
import android.provider.Telephony
import android.app.Notification
import android.os.Bundle
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arthva.ui.theme.ArthvaTheme
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.security.KeyStore
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PipelineTest {
    @get:Rule val compose = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val owner = "test-" + UUID.randomUUID()
    private val db = Room.inMemoryDatabaseBuilder(app, TransactionDatabase::class.java).build()
    private val store = TransactionStore(db, owner)
    private val model = ProfileViewModel(app)
    private val now = System.currentTimeMillis()
    private val bank = TransactionParser.sms("AD-HDFCBK",
        "Rs 380.50 debited from A/c X1111 to Swiggy UPI Ref No 987654321023", now)!!
    private val notification = Notification().apply {
        extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, "Payment successful")
            putCharSequence(Notification.EXTRA_TEXT, "Paid ₹380.50")
            putCharSequence(Notification.EXTRA_BIG_TEXT, "Paid ₹380.50 to Swiggy UPI ref 987654321023")
        }
    }
    private fun upi() = parseNotification("com.phonepe.app", notification, now + 100, "payment")!!

    @After fun dispose() {
        model.viewModelScope.cancel()
        db.close()
        KeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            deleteEntry("arthva.payments.v1.$owner")
            deleteEntry("arthva.payments.v1.$owner-other")
            deleteEntry("arthva.match.v1.$owner")
        }
    }

    @Test fun androidSmsDecoderHandlesMultipartBankAlerts() {
        // Local 3GPP test fixtures only. No broadcasts, SMS inbox, or device permissions.
        fun segment(body: String): ByteArray {
            val header = "00000bd048a271285c02000862214221000000"
                .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val data = body.toByteArray(Charsets.UTF_16BE)
            return header + data.size.toByte() + data
        }
        val intent = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
            .putExtra("format", "3gpp")
            .putExtra("pdus", arrayOf(segment("INR 450 debited from A/c XX1234 "),
                segment("to Zomato UPI Ref 987654321009")) as java.io.Serializable)
        val payment = checkNotNull(parseSmsIntent(intent))
        assertEquals(-45000L, payment.amount)
        assertEquals("Zomato", payment.label)
        assertEquals("HDFC SMS", payment.source)
        assertEquals("987654321009", payment.reference)
        assertNull(parseSmsIntent(Intent("ignored")))
    }

    @Test fun roomMigratesIndexedMatchingWithoutDroppingPayments() = runBlocking {
        val file = "migration-" + owner
        try {
            store.ingest(bank)
            val old = db.payments().rows(owner).single()
            app.openOrCreateDatabase(file, 0, null).use {
                it.execSQL("CREATE TABLE payments(owner TEXT NOT NULL, id TEXT NOT NULL, payload BLOB NOT NULL, PRIMARY KEY(owner, id))")
                it.execSQL("INSERT INTO payments VALUES (?, ?, ?)", arrayOf(owner, old.id, old.payload))
                it.version = 1
            }
            val upgraded = Room.databaseBuilder(app, TransactionDatabase::class.java, file).build()
            try {
                val after = TransactionStore(upgraded, owner)
                after.ingest(upi())
                assertEquals(2, after.snapshot().single().evidence.size)
                assertNotNull(upgraded.payments().rows(owner).single().matchTag)
            } finally { upgraded.close() }
        } finally { app.deleteDatabase(file) }
    }

    @Test fun concurrentAlertsAreOneEncryptedEntry() = runBlocking {
        assertNull(parseNotification("other.app", notification, now, "x"))
        assertEquals("987654321023", upi().reference)
        assertEquals("Swiggy", upi().label)
        coroutineScope {
            listOf(bank, upi(), bank, upi()).map { event ->
                launch(Dispatchers.IO) { TransactionStore(db, owner).ingest(event) }
            }.joinAll()
        }
        val row = store.snapshot().single()
        assertEquals(-38050L, row.amount)
        assertEquals(2, row.evidence.size)
        assertEquals(Category.Food, row.category)
        val data = db.payments().rows(owner).single().payload.decodeToString()
        assertFalse(data.contains("Swiggy"))
        assertFalse(data.contains("987654321023"))
        assertTrue(TransactionStore(db, "$owner-other").snapshot().isEmpty())
        notification.flags = Notification.FLAG_GROUP_SUMMARY
        assertNull(parseNotification("com.phonepe.app", notification, now, "x"))
    }

    @Test fun manualWritesRespectOwnershipAndMigration() = runBlocking {
        val manual = Payment(LocalDate.now(), "Local Cafe", -25000)
        store.importLegacy(listOf(manual))
        store.importLegacy(listOf(manual))
        assertFalse(store.snapshot().single().adjusted)
        store.add(manual)
        store.edit(manual.copy(label = "Metro", amount = -36000, category = Category.Travel))
        assertEquals("Metro", store.snapshot().first().label)
        assertEquals(-36000L, store.snapshot().first().amount)
        val another = TransactionStore(db, "$owner-other")
        another.add(manual)
        store.remove(manual.id)
        assertEquals("Local Cafe", another.snapshot().single().label)
        assertEquals(1, store.snapshot().size)
        assertEquals(0L, store.snapshot().single().recordedAt)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun manualEntryFormCanEditAndDelete() {
        val base = FinancialProfile("Test", balance = 100000L, resumeAt = Stage.Dashboard)
        runBlocking { withContext(Dispatchers.Main) { model.bindTransactions(store) } }
        compose.setContent {
            val rows = model.transactions.collectAsState().value
            ArthvaTheme { Dashboard(base.withLedger(rows), model) }
        }
        compose.onNodeWithContentDescription("Add transaction").performClick()
        awaitText("Save transaction")
        compose.onNodeWithContentDescription("Enter amount").performTextInput("200")
        compose.onNodeWithContentDescription("Merchant or payee").performTextInput("Zomato")
        compose.onNodeWithContentDescription("Merchant or payee").performImeAction()
        compose.onNodeWithText("Save transaction").assertIsEnabled().assertIsDisplayed().performClick()
        compose.waitUntil(10000) { model.transactions.value.singleOrNull()?.amount == -20000L }
        awaitText("Recent activity")
        awaitText("₹800")
        compose.waitForIdle()
        compose.onNodeWithText("Zomato").performScrollTo().performClick()
        awaitText("Edit transaction")
        compose.onNodeWithText("Edit transaction").performClick()
        awaitText("Save changes")
        compose.onNodeWithContentDescription("Enter amount").performTextReplacement("150")
        compose.onNodeWithContentDescription("Enter amount").performImeAction()
        compose.onNodeWithText("Save changes").assertIsEnabled().assertIsDisplayed().performClick()
        compose.waitUntil(10000) { model.transactions.value.singleOrNull()?.amount == -15000L }
        awaitText("Recent activity")
        awaitText("₹850")
        compose.onNodeWithText("Zomato").performScrollTo().performClick()
        compose.onNodeWithText("Delete").performClick()
        awaitText("Delete transaction?")
        compose.onNodeWithText("Delete").performClick()
        awaitText("₹1,000")
        assertTrue(model.transactions.value.isEmpty())
    }

    @Test fun roomChangesReachDashboardAndActivity() {
        val base = FinancialProfile("ArthVa Test", balance = 100000L, resumeAt = Stage.Dashboard)
        runBlocking { withContext(Dispatchers.Main) { model.bindTransactions(store) } }
        compose.setContent {
            val rows = model.transactions.collectAsState().value
            ArthvaTheme { Dashboard(base.withLedger(rows), model) }
        }
        awaitText("₹1,000")
        runBlocking { store.ingest(bank) }
        awaitText("₹619.50")
        runBlocking { store.ingest(upi()) }
        compose.waitUntil(10000) { model.transactions.value.singleOrNull()?.evidence?.size == 2 }
        compose.onNodeWithText("See all").performScrollTo().performClick()
        awaitText("Swiggy")
        val manual = Payment(LocalDate.now(), "Fresh grocery", -12000)
        runBlocking { store.add(manual) }
        awaitText("Fresh grocery")
        runBlocking { store.edit(manual.copy(label = "Blinkit")) }
        awaitText("Blinkit")
        runBlocking { store.remove(manual.id) }
        compose.waitUntil(10000) { model.transactions.value.size == 1 }
        compose.waitForIdle()
        compose.onNodeWithText("Blinkit").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        awaitText("₹619.50")
    }

    @Test fun notificationMetadataAndReview() = runBlocking {
        val notice = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Received ₹1 from Pushkar")
                putCharSequence(Notification.EXTRA_TEXT, "Deposited in your Bank of India - 2294 on 24 December at 9:13 PM.")
            }
        }
        val p = parseNotification("net.one97.paytm", notice, now, "n")!!
        store.ingest(p)
        store.ingest(p)
        assertEquals(100100L, FinancialProfile("Test", balance = 100000L).withLedger(store.snapshot()).balance)
        assertEquals("Pushkar", store.snapshot().single().label)
        assertEquals("2294", store.snapshot().single().account)
        assertEquals("Bank of India", store.snapshot().single().bankName)
        val a = bank.copy(reference = "123456789012")
        val b = bank.copy(id = "second", reference = "123456789013", evidence = mapOf(bank.source to "two"))
        store.ingest(a)
        store.ingest(b)
        store.ingest(upi().copy(reference = null))
        val rows = store.snapshot()
        val flagged = rows.single { it.review.isNotEmpty() }
        assertEquals(2, flagged.review.size)
        val base = FinancialProfile("User", balance = 100000L)
        assertEquals(24000L, base.withLedger(rows).balance)
        store.resolve(flagged.id, a.id)
        assertEquals(3, store.snapshot().size)
        assertEquals(24000L, base.withLedger(store.snapshot()).balance)
    }

    @Test fun expandedAlertUpdatesAndPrivateDiagnostics() {
        val pkg = "com.google.android.apps.nbu.paisa.user"
        val notice = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Google Pay")
                putCharSequence(Notification.EXTRA_TEXT, "Mira sent you ₹1…")
                putCharSequence(Notification.EXTRA_BIG_TEXT, "Mira sent you ₹125.50")
                putCharSequenceArray(Notification.EXTRA_TEXT_LINES, arrayOf("UPI ref 123456789011"))
            }
        }
        var report = ""
        val parsed = parseNotification(pkg, notice, now, "key") { report = it }!!
        assertEquals(12550L, parsed.amount)
        assertEquals("123456789011", parsed.reference)
        assertFalse(report.contains("Mira") || report.any(Char::isDigit))
        notice.extras.putCharSequence(Notification.EXTRA_TEXT, "Pending")
        assertNull(parseNotification(pkg, notice, now, "key"))
        notice.extras.putCharSequence(Notification.EXTRA_TEXT, "OTP 123456")
        assertNull(parseNotification(pkg, notice, now, "key") { fail() })
    }

    @Test fun splitTitleBodyMessagingStyleAndRejectSafety() {
        val gpay = "com.google.android.apps.nbu.paisa.user"
        // Merchant name in title, verb+amount in text.
        val merchantInTitle = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Swiggy")
                putCharSequence(Notification.EXTRA_TEXT, "Paid ₹249.00")
            }
        }
        val p1 = parseNotification(gpay, merchantInTitle, now, "m1")!!
        assertEquals(-24900L, p1.amount)
        assertEquals("Swiggy", p1.label)
        assertEquals(Category.Food, p1.category)

        // Status title with body-first phrasing.
        val splitBody = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Money Sent")
                putCharSequence(Notification.EXTRA_TEXT, "You paid Rahul ₹250")
            }
        }
        val p2 = parseNotification("com.phonepe.app", splitBody, now, "m2")!!
        assertEquals(-25000L, p2.amount)
        assertEquals("Rahul", p2.label)

        // Credit with generic "Payment successful" title.
        val creditSplit = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Payment successful")
                putCharSequence(Notification.EXTRA_TEXT, "₹750 received from Rahul")
            }
        }
        val p3 = parseNotification("net.one97.paytm", creditSplit, now, "m3")!!
        assertEquals(75000L, p3.amount)
        assertEquals("Rahul", p3.label)

        // BigText containing ordinary text without ellipsis still extracts bank/account/ref.
        val big = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Payment successful")
                putCharSequence(Notification.EXTRA_TEXT, "Paid ₹500 to Swiggy")
                putCharSequence(Notification.EXTRA_BIG_TEXT, "Paid ₹500 to Swiggy from HDFC Bank ••••1234. UPI Ref 123456789012.")
            }
        }
        val p4 = parseNotification("com.phonepe.app", big, now, "m4")!!
        assertEquals(-50000L, p4.amount)
        assertEquals("Swiggy", p4.label)
        assertEquals("HDFC Bank", p4.bankName)
        assertEquals("1234", p4.account)
        assertEquals("123456789012", p4.reference)

        // MessagingStyle notification with sender in message bundle.
        val msgBundle = Bundle().apply {
            putCharSequence("sender", "Mira")
            putCharSequence("text", "Sent you ₹150")
        }
        val messaging = Notification().apply {
            extras = Bundle().apply {
                putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf(msgBundle))
            }
        }
        val p5 = parseNotification(gpay, messaging, now, "m5")!!
        assertEquals(15000L, p5.amount)
        assertEquals("Mira", p5.label)

        // Reject keywords in title MUST still reject a body that looks like a payment.
        val failedTitle = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Payment failed")
                putCharSequence(Notification.EXTRA_TEXT, "You paid ₹500 to Swiggy")
            }
        }
        assertNull(parseNotification(gpay, failedTitle, now, "m6"))

        // Merchant containing "Pin" is not treated as a UPI/ATM PIN.
        val pinCafe = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Pin Code Cafe")
                putCharSequence(Notification.EXTRA_TEXT, "Paid ₹180")
            }
        }
        val p7 = parseNotification(gpay, pinCafe, now, "m7")!!
        assertEquals(-18000L, p7.amount)
        assertEquals("Pin Code Cafe", p7.label)

        // Android 15/16 redacted sensitive notification is detected explicitly.
        var sawRedacted = false
        var report = ""
        val redacted = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Paytm")
                putCharSequence(Notification.EXTRA_TEXT, "Sensitive notification content hidden")
            }
        }
        assertNull(parseNotification("net.one97.paytm", redacted, now, "m8",
            onRedacted = { sawRedacted = true }, report = { report = it }))
        assertTrue(sawRedacted)
        assertTrue(report.contains("Redacted by Android"))
    }

    @Test fun pullToRefreshUpdatesDashboardBalance() {
        val base = FinancialProfile("ArthVa Test", balance = 100000L, resumeAt = Stage.Dashboard)
        runBlocking { withContext(Dispatchers.Main) { model.bindTransactions(store) } }
        compose.setContent {
            val rows = model.transactions.collectAsState().value
            ArthvaTheme { Dashboard(base.withLedger(rows), model) }
        }
        awaitText("₹1,000")
        val credit = parseNotification("net.one97.paytm", Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, "Payment successful")
                putCharSequence(Notification.EXTRA_TEXT, "₹250 received from Rahul")
            }
        }, now + 50, "pull-credit")!!
        runBlocking { store.ingest(credit) }
        compose.onRoot().performTouchInput { swipeDown(startY = height * 0.25f, endY = height * 0.85f) }
        awaitText("₹1,250")
        awaitText("Rahul")
    }

    @Test fun statementImportDeduplicatesAndUpdatesUi() {
        val csv = """
            HDFC Bank Statement
            Account No: XX2345
            Date,Narration,Ref No,Debit,Credit,Balance
            24/12/2026,UPI/DR/435911112222/SWIGGY/YESB,435911112222,450.00,,9550.00
            24/12/2026,UPI/DR/435911112222/SWIGGY/YESB,435911112222,450.00,,9550.00
            24/12/2026,NEFT CR-SALARY,9988776655,0.00,1000.00,10550.00
        """.trimIndent()
        val parsed = StatementParser.parseCsv(csv, "hdfc.csv", LocalDate.of(2026, 12, 24))
        assertEquals(3, parsed.rows.size)
        runBlocking {
            val added = store.importStatement(parsed.rows.map { it.copy(recordedAt = now + 10L, adjusted = true) })
            assertEquals(2, added) // Duplicate Swiggy reference merged cleanly.
            val again = store.importStatement(parsed.rows.map { it.copy(recordedAt = now + 20L, adjusted = true) })
            assertEquals(0, again)
        }
        val base = FinancialProfile("ArthVa Test", balance = 1000000L, balanceSince = now, resumeAt = Stage.Dashboard)
        runBlocking { withContext(Dispatchers.Main) { model.bindTransactions(store) } }
        compose.setContent {
            val rows = model.transactions.collectAsState().value
            ArthvaTheme { Dashboard(base.withLedger(rows), model) }
        }
        awaitText("₹10,550")
        compose.onNodeWithContentDescription("Add transaction").performClick()
        awaitText("Upload statement")
        compose.onNodeWithText("Upload statement").performClick()
        awaitText("Choose statement file")
    }
}
