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
        compose.onNodeWithText("Save transaction").performScrollTo().performClick()
        awaitText("₹800")
        compose.onNodeWithText("Zomato").performScrollTo().performClick()
        compose.onNodeWithText("Edit transaction").performClick()
        awaitText("Save changes")
        compose.onNodeWithContentDescription("Enter amount").performTextReplacement("150")
        compose.onNodeWithText("Save changes").performScrollTo().performClick()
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
}
