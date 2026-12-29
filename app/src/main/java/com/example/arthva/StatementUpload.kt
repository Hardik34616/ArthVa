package com.example.arthva

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arthva.ui.theme.Emerald
import com.example.arthva.ui.theme.GoogleSans
import com.example.arthva.ui.theme.Muted
import kotlinx.coroutines.launch

private enum class StatementBalanceMode { Closing, AdjustNet, HistoryOnly }

private data class StatementItemState(
    val payment: Payment,
    val duplicate: Boolean,
    val selected: Boolean,
    val category: Category
)

@Composable
internal fun StatementUploadSection(
    engine: FinanceEngine,
    owner: String? = null,
    onImport: (entries: List<Payment>, newClosingBalance: Long?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var parsing by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var passwordTarget by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var wrongPassword by remember { mutableStateOf(false) }
    var statement by remember { mutableStateOf<ParsedStatement?>(null) }
    var fileName by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<StatementItemState>>(emptyList()) }
    var balanceMode by remember { mutableStateOf(StatementBalanceMode.AdjustNet) }
    var categoryIndex by remember { mutableStateOf<Int?>(null) }

    fun load(uri: Uri, password: String? = null) {
        parsing = true
        parseError = null
        scope.launch {
            when (val result = StatementReader.read(context, uri, password, engine.today)) {
                is StatementReadResult.NeedsPassword -> {
                    passwordTarget = uri to result.fileName
                    wrongPassword = result.wrongPassword
                }
                is StatementReadResult.Error -> {
                    passwordTarget = null
                    wrongPassword = false
                    parseError = result.message
                }
                is StatementReadResult.Success -> {
                    passwordTarget = null
                    wrongPassword = false
                    val parsed = result.statement
                    val existing = engine.profile.ledger
                    val matched = parsed.rows.map { row ->
                        val isDup = matchAlert(existing, row).row != null
                        val learned = if (owner != null && !row.credit) MerchantMemory.classify(context, owner, row.label, false) else row.category
                        StatementItemState(
                            payment = row,
                            duplicate = isDup,
                            selected = !isDup,
                            category = learned
                        )
                    }
                    statement = parsed
                    fileName = result.fileName
                    items = matched
                    balanceMode = when {
                        parsed.closingBalance != null -> StatementBalanceMode.Closing
                        engine.profile.balance != null -> StatementBalanceMode.AdjustNet
                        else -> StatementBalanceMode.HistoryOnly
                    }
                }
            }
            parsing = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load(uri)
    }

    fun openPicker() {
        picker.launch(
            arrayOf(
                "application/pdf",
                "text/csv",
                "text/comma-separated-values",
                "text/tab-separated-values",
                "text/plain",
                "application/vnd.ms-excel",
                "*/*"
            )
        )
    }

    passwordTarget?.let { (uri, name) ->
        PdfPasswordDialog(
            fileName = name,
            wrongPassword = wrongPassword,
            dismiss = {
                passwordTarget = null
                wrongPassword = false
            },
            submit = { pwd -> load(uri, pwd) }
        )
    }

    val current = statement
    if (current == null) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Space(4)
            Copy("Import payments from a bank statement on this device.", 15, Slate)
            Panel(tint = Leaf, pad = 20) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).background(Color.White, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) { Glyph(R.drawable.wallet, Forest, 22) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Copy("PDF, CSV, TSV, or TXT", 17, DarkInk, FontWeight.Medium)
                        Copy("Auto-detects debits, credits, categories & duplicates", 13, Slate)
                    }
                }
                Space(14)
                Copy(
                    "Supports statements from HDFC, SBI, ICICI, Axis, Kotak, BoB, PNB, Canara, IDFC FIRST, Paytm, and other banks. Password-protected PDFs are supported.",
                    13, Slate
                )
                Space(16)
                if (parsing) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Emerald, strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp))
                        Copy("Reading statement on device…", 15, Forest)
                    }
                } else {
                    Primary("Choose statement file") { openPicker() }
                }
            }
            parseError?.let { Note(it, error = true) }
            Row(Modifier.padding(top = 2.dp)) {
                Icon(painterResource(R.drawable.shield), null, Modifier.size(18.dp), Emerald)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Your statement is parsed locally on your phone—no API key needed and no raw bank data leaves this device. Scanned image PDFs aren't supported yet; download the digital PDF or CSV export from your bank app.",
                    color = Muted, fontSize = 13.sp, lineHeight = 18.sp
                )
            }
            Space()
        }
        return
    }

    // Preview & Review state
    val selectedItems = items.filter { it.selected }
    val selectedIncome = selectedItems.sumOf { it.payment.amount.coerceAtLeast(0L) }
    val selectedSpent = selectedItems.sumOf { (-it.payment.amount).coerceAtLeast(0L) }
    val selectedNet = selectedIncome - selectedSpent
    val duplicateCount = items.count { it.duplicate }
    val minDate = items.minOfOrNull { it.payment.date }
    val maxDate = items.maxOfOrNull { it.payment.date }
    val currentBalance = engine.profile.balance
    val projectedBalance = when (balanceMode) {
        StatementBalanceMode.Closing -> current.closingBalance
        StatementBalanceMode.AdjustNet -> currentBalance?.plus(selectedNet)
        StatementBalanceMode.HistoryOnly -> currentBalance
    }
    val inRange = projectedBalance == null || projectedBalance in -99_999_999_999_999L..99_999_999_999_999L

    val availableModes = buildList {
        if (current.closingBalance != null) add(StatementBalanceMode.Closing)
        if (currentBalance != null) add(StatementBalanceMode.AdjustNet)
        add(StatementBalanceMode.HistoryOnly)
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                Space(6)
                Panel(tint = Color.White, pad = 16) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Copy(
                                listOfNotNull(
                                    current.bankName ?: "Bank statement",
                                    current.account?.let { "•••• $it" }
                                ).joinToString(" · "),
                                17, DarkInk, FontWeight.Medium
                            )
                            Copy(
                                fileName + (if (minDate != null && maxDate != null) " · ${minDate.shortDate()} – ${maxDate.shortDate()}" else ""),
                                12, Slate, lines = 1
                            )
                        }
                        TextButton({ openPicker() }, enabled = !parsing) {
                            Copy("Change", 14, Forest, FontWeight.Medium)
                        }
                    }
                    Space(8)
                    HorizontalDivider(color = Rule)
                    Stat("Transactions found", "${items.size}" + if (duplicateCount > 0) " ($duplicateCount already saved)" else "")
                    Stat("Selected income", "+${selectedIncome.inr()}", Forest)
                    Stat("Selected expenses", "−${selectedSpent.inr()}", DarkInk)
                    current.closingBalance?.let { Stat("Statement closing balance", it.inr(), Forest) }
                    if (current.skippedRows > 0) {
                        Note("${current.skippedRows} non-transaction line(s) skipped.")
                    }
                }
                Space(12)
                Copy("Balance update", 15, DarkInk, FontWeight.Medium)
                Space(6)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    availableModes.forEach { mode ->
                        val active = mode == balanceMode
                        val label = when (mode) {
                            StatementBalanceMode.Closing -> "Set balance to statement closing balance"
                            StatementBalanceMode.AdjustNet -> "Adjust current balance by ${signed(selectedNet)}"
                            StatementBalanceMode.HistoryOnly -> "Import history only (keep current balance)"
                        }
                        val sub = when (mode) {
                            StatementBalanceMode.Closing -> current.closingBalance.inr() + " (recommended baseline)"
                            StatementBalanceMode.AdjustNet -> "Updates ${currentBalance.inr()} → ${projectedBalance.inr()}"
                            StatementBalanceMode.HistoryOnly -> "Adds records without changing available balance"
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .clickable { balanceMode = mode },
                            shape = RoundedCornerShape(14.dp),
                            color = if (active) Leaf else Color.White,
                            border = BorderStroke(1.dp, if (active) AccentGreen else Rule)
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = active, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Copy(label, 14, DarkInk, FontWeight.Medium)
                                    Copy(sub, 12, Slate)
                                }
                            }
                        }
                    }
                }
                if (!inRange) Note("Projected balance exceeds the supported range.", true)
                Space(10)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Copy("Review transactions (${selectedItems.size}/${items.size})", 15, DarkInk, FontWeight.Medium, Modifier.weight(1f))
                    TextButton({
                        val allNewSelected = items.filterNot { it.duplicate }.all { it.selected }
                        items = items.map { item ->
                            if (item.duplicate) item else item.copy(selected = !allNewSelected)
                        }
                    }) {
                        val allNewSelected = items.filterNot { it.duplicate }.all { it.selected }
                        Copy(if (allNewSelected) "Clear new" else "Select new", 13, Forest)
                    }
                }
            }
            itemsIndexed(items, key = { idx, it -> "${it.payment.id}-$idx" }) { idx, state ->
                val p = state.payment
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = state.selected,
                        onCheckedChange = { checked ->
                            items = items.toMutableList().apply { set(idx, state.copy(selected = checked)) }
                        }
                    )
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Copy(p.label, 15, if (state.selected) DarkInk else Slate, FontWeight.Medium, lines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Copy(p.date.shortDate() + if (state.duplicate) " · Already saved" else "", 12, if (state.duplicate) Coral else Slate)
                            Spacer(Modifier.width(6.dp))
                            Box {
                                Text(
                                    state.category.title,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                        .background(state.category.hue.copy(alpha = 0.12f))
                                        .clickable { categoryIndex = idx }
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                    color = state.category.hue,
                                    fontFamily = GoogleSans,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                DropdownMenu(
                                    expanded = categoryIndex == idx,
                                    onDismissRequest = { categoryIndex = null },
                                    containerColor = Color.White
                                ) {
                                    DropdownMenuItem(
                                        text = { Copy(if (p.credit) "Change to debit" else "Change to credit", 14, Forest, FontWeight.Medium) },
                                        onClick = {
                                            val category = Category.classify(p.label, !p.credit)
                                            val corrected = p.copy(amount = -p.amount, category = category)
                                            val duplicate = matchAlert(engine.profile.ledger, corrected).row != null
                                            items = items.toMutableList().apply {
                                                set(idx, StatementItemState(corrected, duplicate, !duplicate, category))
                                            }
                                            categoryIndex = null
                                        }
                                    )
                                    HorizontalDivider(color = Rule)
                                    Category.entries.filter {
                                        if (p.credit) it == Category.Income || it == Category.Contacts
                                        else it != Category.Income
                                    }.forEach { choice ->
                                        DropdownMenuItem(
                                            text = { Copy(choice.title) },
                                            onClick = {
                                                items = items.toMutableList().apply {
                                                    set(idx, state.copy(category = choice))
                                                }
                                                categoryIndex = null
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Copy(
                        signed(p.amount),
                        14,
                        if (p.credit) Forest else DarkInk,
                        FontWeight.Medium,
                        align = TextAlign.End
                    )
                }
                HorizontalDivider(color = Rule)
            }
            item { Space(8) }
        }
        Space(6)
        Primary(
            label = if (selectedItems.isEmpty()) "Select transactions to import"
            else "Import ${selectedItems.size} transaction${if (selectedItems.size == 1) "" else "s"}",
            enabled = selectedItems.isNotEmpty() && inRange && !parsing
        ) {
            val adjust = balanceMode == StatementBalanceMode.AdjustNet
            val toSave = selectedItems.map { state ->
                state.payment.copy(category = state.category, adjusted = adjust)
            }
            val closing = if (balanceMode == StatementBalanceMode.Closing) current.closingBalance else null
            onImport(toSave, closing)
        }
        Space(10)
    }
}

@Composable
private fun PdfPasswordDialog(
    fileName: String,
    wrongPassword: Boolean,
    dismiss: () -> Unit,
    submit: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = Color.White,
        title = { Copy("Password-protected PDF", 21, weight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Copy("Enter the password for $fileName (often your date of birth or customer ID). It stays on this device and is never saved.", 14, Slate)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    placeholder = { Copy("PDF password", 15, Slate) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                if (wrongPassword) Note("Incorrect password. Please try again.", error = true)
            }
        },
        confirmButton = {
            TextButton({ submit(password) }, enabled = password.isNotEmpty()) {
                Copy("Unlock", 15, Forest, FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(dismiss) { Copy("Cancel", 15, Slate) }
        }
    )
}
