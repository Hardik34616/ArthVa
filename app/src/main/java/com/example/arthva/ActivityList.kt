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

import android.app.DatePickerDialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalContext
import java.time.ZoneId

@Composable
internal fun ActivityList(engine: FinanceEngine, details: (Payment) -> Unit, go: (Destination) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val rows = engine.profile.ledger.sortedByDescending { it.review.isNotEmpty() }.filter {
        (filter == 0 || it.credit == (filter == 1)) &&
            (it.label.contains(query.trim(), true) || it.category.title.contains(query.trim(), true))
    }
    Column(Modifier.fillMaxSize()) {
        Space()
        Input(query, "Search merchants or categories", icon = R.drawable.search) { query = it }
        Space()
        Options(listOf("All", "Income", "Expenses"), filter) { filter = it }
        Space(8)
        key(query, filter) {
            LazyColumn(Modifier.weight(1f)) {
                if (rows.isEmpty()) item { Note("No matching transactions.") }
                items(rows, key = { it.id }) { row ->
                    PaymentRow(row, (if (row.review.isNotEmpty()) "Review duplicate" else row.category.title) + " · " + row.date.shortDate()) { details(row) }
                    HorizontalDivider(color = Rule)
                }
            }
        }
        Space(6)
        Primary("Add personal transaction") { go(Destination.Add) }
        Space()
    }
}

@Composable
internal fun NewPayment(engine: FinanceEngine, existing: Payment?, owner: String? = null, save: (Payment) -> Unit) {
    var credit by rememberSaveable { mutableStateOf(existing?.credit ?: false) }
    var raw by rememberSaveable { mutableStateOf(existing?.let { abs(it.amount).editableRupees() }.orEmpty()) }
    var merchant by rememberSaveable { mutableStateOf(existing?.label.orEmpty()) }
    var date by rememberSaveable { mutableStateOf(existing?.date ?: engine.today) }
    var updateBalance by rememberSaveable { mutableStateOf(existing?.adjusted ?: true) }
    var override by rememberSaveable { mutableStateOf(existing?.category?.takeIf { it != Category.Income }) }
    var choosing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val profile = engine.profile
    val amount = parsePaise(raw)
    val signed = if (credit) amount ?: 0 else -(amount ?: 0L)
    val category = if (credit) Category.Income else override ?: owner?.let { MerchantMemory.classify(context, it, merchant, false) } ?: Category.classify(merchant, false)
    val validName = merchant.isNotBlank() && merchant.length <= 70
    val validAmount = amount != null && amount in 1..99_999_999_999L
    val canAdjust = profile.balance != null && (existing == null || existing.recordedAt > profile.balanceSince)
    val prior = if (existing?.adjusted == true) existing.amount else 0L
    val updated = if (canAdjust) profile.balance?.minus(prior)?.plus(if (updateBalance) signed else 0L) else profile.balance
    val inRange = updated == null || updated in -99_999_999_999_999L..99_999_999_999_999L
    Column(Modifier.fillMaxSize().imePadding()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Space(8)
            Copy(if (existing == null) "Record a payment or income on this device." else "Update this manual entry.", 15, Slate)
            Space(18)
            Options(listOf("Expense", "Income"), if (credit) 1 else 0) { credit = it == 1 }
            Space(20)
            Copy("Amount", 15)
            Space(7)
            Input(raw, "Enter amount", money = true) { raw = it }
            if (raw.isNotEmpty() && !validAmount) Note("Enter a positive amount below ₹1,00,00,00,000 with up to two decimals.", true)
            Space(16)
            Copy(if (credit) "Received from" else "Paid to")
            Space(7)
            Input(merchant, if (credit) "Employer or sender" else "Merchant or payee") { merchant = it; override = null }
            if (merchant.length > 70) Note("Use up to 70 characters.", true)
            Space(14)
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(14.dp)).clickable {
                DatePickerDialog(context, { _, y, m, d ->
                    date = LocalDate.of(y, m + 1, d)
                    if (existing == null) updateBalance = date == engine.today
                }, date.year, date.monthValue - 1, date.dayOfMonth).apply {
                    datePicker.maxDate = engine.today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
                }.show()
            }, verticalAlignment = Alignment.CenterVertically) {
                Glyph(R.drawable.calendar, Forest)
                Copy("Date", modifier = Modifier.weight(1f).padding(start = 10.dp))
                Copy(date.shortDate() + " " + date.year, 15, Forest)
                Glyph(R.drawable.down, Forest, 18)
            }
            Space()
            Panel(tint = Leaf) {
                Copy(if (override != null && !credit) "Category" else "Automatic category", 14, Slate)
                Space(6)
                Box {
                    Row(Modifier.fillMaxWidth().clickable(enabled = validName && !credit) { choosing = true },
                        verticalAlignment = Alignment.CenterVertically) {
                        Copy(if (validName) category.title else "Enter a name to categorize", 17, Forest, FontWeight.Medium,
                            modifier = Modifier.weight(1f))
                        if (validName && !credit) Glyph(R.drawable.down, Forest, 17)
                    }
                    CategoryMenu(choosing, { choosing = false }) { override = it }
                }
            }
            if (canAdjust) {
                Space()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Copy("Adjust my available balance", 15, modifier = Modifier.weight(1f))
                    Switch(updateBalance, { updateBalance = it })
                }
                if (!inRange) Note("Balance exceeds the supported range.", true)
                else Stat("Balance after saving", updated.inr())
            } else Note(if (profile.balance == null) "No starting balance yet. Set one in Profile to track your remaining funds." else "Your last balance update already covers this entry.")
            Space(18)
        }
        Primary(if (existing == null) "Save transaction" else "Save changes", validName && validAmount && inRange) {
            val item = existing ?: Payment(date, merchant.trim(), signed)
            save(item.copy(date = date, label = merchant.trim(), amount = signed, category = category,
                adjusted = canAdjust && updateBalance))
        }
        Space(8)
    }
}

@Composable
private fun CategoryMenu(open: Boolean, close: () -> Unit, credit: Boolean = false, pick: (Category) -> Unit) {
    DropdownMenu(open, close, containerColor = Color.White) {
        Category.entries.filter { if (credit) it == Category.Contacts || it == Category.Income else it != Category.Income }.forEach { item ->
            DropdownMenuItem({ Copy(item.title) }, { pick(item); close() })
        }
    }
}

@Composable
internal fun PaymentDetails(engine: FinanceEngine, payment: Payment, close: () -> Unit, edit: () -> Unit, resolve: (String?) -> Unit,
                           delete: () -> Unit, save: (Payment) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    if (confirm) {
        AlertDialog(onDismissRequest = { confirm = false }, containerColor = Color.White,
            title = { Copy("Delete transaction?", 22) },
            text = { Copy(if (payment.adjusted && payment.recordedAt > engine.profile.balanceSince)
                "This removes the entry and reverses its balance adjustment." else "This removes the entry from your history.") },
            confirmButton = { TextButton(delete) { Copy("Delete", 16, Danger) } },
            dismissButton = { TextButton({ confirm = false }) { Copy("Cancel", 16, Forest) } })
        return
    }
    var category by remember { mutableStateOf(payment.category) }
    var menu by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close, containerColor = Color.White,
        title = { Copy(payment.label, 23, weight = FontWeight.Medium, lines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Copy(signed(payment.amount), 27, if (payment.credit) Forest else DarkInk)
                Stat("Date", payment.date.shortDate() + " " + payment.date.year)
                Stat("Source", payment.source)
                if (!payment.manual) {
                    val time = java.time.Instant.ofEpochMilli(payment.eventTime).atZone(ZoneId.systemDefault())
                    Stat("Time", time.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a")))
                }
                payment.bankName?.let { Stat("Bank", it) }
                payment.account?.let { Stat("Account", "•••• $it") }
                if (payment.review.isNotEmpty()) {
                    Note("Possible duplicate. Excluded from totals until you confirm.")
                    engine.history.filter { it.id in payment.review }.forEach { other ->
                        val at = java.time.Instant.ofEpochMilli(other.eventTime).atZone(ZoneId.systemDefault())
                        TextButton({ resolve(other.id) }) {
                            Copy("Merge with " + other.label + " · " + other.source + " · " +
                                at.toLocalTime().withNano(0) + (other.reference?.let { " · $it" } ?: ""), 14, Forest)
                        }
                    }
                    TextButton({ resolve(null) }) { Copy("Keep as separate payment", 15, Forest) }
                }
                Stat("Type", if (payment.credit) "Credit" else "Debit")
                payment.reference?.let { Stat("Reference", it) }
                if (payment.manual || payment.review.isNotEmpty()) Stat("Category", category.title)
                else Box {
                    Row(Modifier.fillMaxWidth().clickable { menu = true }.heightIn(min = 46.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Copy("Category", 14, Slate, modifier = Modifier.weight(1f))
                        Copy(category.title, 15, Forest)
                        Glyph(R.drawable.down, Forest, 17)
                    }
                    CategoryMenu(menu, { menu = false }, payment.credit) { category = it }
                }
                if (payment.manual) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(edit) { Copy("Edit transaction", 15, Forest) }
                        TextButton({ confirm = true }) { Copy("Delete", 15, Danger) }
                    }
                }
                engine.patterns.find { it.last.key == payment.key }?.let { Stat(it.frequency, "Next " + it.next.shortDate()) }
            }
        },
        confirmButton = {
            TextButton({
                if (category == payment.category) close() else save(payment.copy(category = category))
            }) { Copy(if (category == payment.category) "Done" else "Save category", 15, Forest) }
        })
}
