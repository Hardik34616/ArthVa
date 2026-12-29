package com.example.arthva

import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale
import kotlin.math.abs

data class ParsedStatement(
    val sourceLabel: String,
    val bankName: String? = null,
    val account: String? = null,
    val closingBalance: Long? = null,
    val rows: List<Payment> = emptyList(),
    val skippedRows: Int = 0
)

/**
 * Pure on-device bank statement parser supporting CSV/TSV/semicolon/pipe exports
 * and text extracted from digital PDF statements (HDFC, SBI, ICICI, Axis, Kotak, BoB,
 * PNB, Canara, IDFC FIRST, Yes Bank, Union Bank, Federal, IndusInd, Paytm, generic).
 * No raw statement text leaves the device.
 */
object StatementParser {
    private val maxAmountPaise = 99_999_999_999L
    private val maxBalancePaise = 99_999_999_999_999L

    private val bankRegex = Regex(
        """\b(State Bank of India|Union Bank of India|Bank of India|Bank of Baroda|Punjab National Bank|IDFC FIRST Bank|Paytm Payments Bank|Canara Bank|Kotak Mahindra Bank|IndusInd Bank|Federal Bank|Yes Bank|Indian Bank|HDFC Bank|ICICI Bank|Axis Bank|HDFC|ICICI|AXIS|KOTAK|SBI|PNB|BOB|BOI|Paytm)\b""",
        RegexOption.IGNORE_CASE
    )
    private val accountRegex = Regex(
        """(?:a/?c|acct|account|card)\s*(?:no\.?|number|#)?\s*[:\-]?\s*(?:[xX*•]+\s*)?(\d{4,18})\b""",
        RegexOption.IGNORE_CASE
    )
    private val closingLabelRegex = Regex(
        """\b(?:closing|ending|final|available)\s+bal(?:ance)?\b[^0-9\-+₹(]*([\-+]?\s*(?:₹|INR|Rs\.?)?\s*\(?[0-9][0-9,]*(?:\.\d{1,2})?\)?\s*(?:CR|DR)?)""",
        RegexOption.IGNORE_CASE
    )
    private val summaryRowRegex = Regex(
        """^\s*(?:opening\s+balance|closing\s+balance|balance\s+b/?f|balance\s+c/?f|brought\s+forward|carried\s+forward|total\s+(?:debits?|credits?|withdrawals?|deposits?|amount)?|statement\s+summary|grand\s+total|page\s+\d+|end\s+of\s+statement|generated\s+on|this\s+is\s+a\s+computer)\b""",
        RegexOption.IGNORE_CASE
    )

    private val dateTokenRegex = Regex(
        """\b(\d{4}[-/.]\d{1,2}[-/.]\d{1,2}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}[-/ ](?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*[-/ ,]+\d{2,4})\b""",
        RegexOption.IGNORE_CASE
    )
    private val dateFormatters = listOf(
        "uuuu-M-d", "d-M-uuuu", "d-M-uu", "d-MMM-uuuu", "d-MMM-uu", "d-MMMM-uuuu", "d-MMMM-uu"
    ).map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it)
            .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT)
    }

    private val amountCellRegex = Regex(
        """^\s*(?:([+\-−])\s*)?(?:(\()\s*)?(?:₹|INR\.?|Rs\.?|Rupees)?\s*([0-9][0-9,]*(?:\.\d{1,2})?)\s*(\))?\s*(CR|DR)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val trailingAmountsRegex = Regex(
        """(?:^|\s)(?:[+\-−]\s*)?(?:₹|INR|Rs\.?)?\s*[+\-−]?\s*([0-9][0-9,]*(?:\.\d{1,2})?)(?:\s*\(?(CR|DR|CREDIT|DEBIT)\)?\.?)?(?=\s|$)""",
        RegexOption.IGNORE_CASE
    )
    private val upiRefSlashRegex = Regex("""\bUPI/(?:DR|CR|P2M|P2P|REV)/(\d{8,24})/([^/]{2,65})""", RegexOption.IGNORE_CASE)
    private val upiDashRegex = Regex("""\bUPI[-/]([A-Za-z0-9 .&'_-]{2,50})[-/][^-/]*[-/][A-Z]{4}\d{7}[-/](\d{8,24})""", RegexOption.IGNORE_CASE)
    private val refExtractRegex = Regex(
        """\b(?:UPI\s*(?:ref(?:erence)?|txn|id)|ref(?:erence)?|UTR|RRN|IMPS|NEFT|CHQ|Txn)[. :#/\-]*(?:no\.?|number|id)?[. :#/\-]*([A-Z0-9]{8,24})\b""",
        RegexOption.IGNORE_CASE
    )
    private val longDigitsRegex = Regex("""\b(\d{12,18})\b""")
    private val bankBranchCodeRegex = Regex("""^[A-Z]{4}0[A-Z0-9]{6}$""", RegexOption.IGNORE_CASE)

    fun parseCsv(rawText: String, fileName: String = "", today: LocalDate = LocalDate.now()): ParsedStatement {
        val cleaned = rawText.removePrefix("\uFEFF")
        val lines = cleaned.replace("\r\n", "\n").replace("\r", "\n").lines()
        val metadata = extractMetadata(lines.take(40) + lines.takeLast(15), fileName)
        val nonEmpty = lines.filter { it.isNotBlank() }
        if (nonEmpty.isEmpty()) return ParsedStatement(metadata.sourceLabel, metadata.bankName, metadata.account)

        val delimiter = detectDelimiter(nonEmpty.take(40))
        val parsedRows = lines.map { splitDelimitedLine(it, delimiter) }
        val headerIdx = findHeaderRowIndex(parsedRows)
            ?: return parsePdfLines(cleaned, fileName, today)

        val header = parsedRows[headerIdx].map { it.trim().lowercase(Locale.ROOT) }
        val cols = mapColumns(header)
        if (cols.date < 0 || (cols.debit < 0 && cols.credit < 0 && cols.amount < 0)) {
            return parsePdfLines(cleaned, fileName, today)
        }

        data class RawEntry(val date: LocalDate, val payment: Payment, val balance: Long?)
        val entries = mutableListOf<RawEntry>()
        var skipped = 0

        for (i in (headerIdx + 1) until parsedRows.size) {
            val row = parsedRows[i]
            if (row.all { it.isBlank() }) continue
            val joined = row.joinToString(" ").trim()
            if (summaryRowRegex.containsMatchIn(joined)) continue
            val dateStr = row.getOrNull(cols.date).orEmpty().trim()
            val txDate = parseDate(dateStr, today) ?: continue
            val narration = when {
                cols.narration >= 0 -> row.getOrNull(cols.narration).orEmpty().trim()
                else -> row.filterIndexed { idx, _ ->
                    idx != cols.date && idx != cols.debit && idx != cols.credit &&
                        idx != cols.amount && idx != cols.type && idx != cols.balance && idx != cols.ref
                }.joinToString(" ").trim()
            }
            if (summaryRowRegex.containsMatchIn(narration)) continue

            val signed = extractSignedAmount(row, cols)
            if (signed == null || signed == 0L || abs(signed) > maxAmountPaise) {
                if (narration.isNotBlank()) skipped++
                continue
            }

            val refCol = row.getOrNull(cols.ref)?.trim()?.takeIf { it.length in 6..40 && it.any(Char::isDigit) }
            val (label, inferredRef) = cleanNarration(narration, signed > 0)
            val reference = refCol ?: inferredRef
            val bal = cols.balance.takeIf { it >= 0 }?.let { idx ->
                parseSignedMoney(row.getOrNull(idx).orEmpty(), allowNegative = true)
            }?.takeIf { abs(it) <= maxBalancePaise }

            val payment = buildStatementPayment(
                date = txDate,
                label = label,
                signedAmount = signed,
                reference = reference,
                sourceLabel = metadata.sourceLabel,
                bankName = metadata.bankName,
                account = metadata.account,
                balanceAfter = bal,
                rowIndex = i
            )
            entries.add(RawEntry(txDate, payment, bal))
        }

        val closing = metadata.closingBalance ?: inferClosingBalance(entries.map { it.date to it.balance })
        return ParsedStatement(
            sourceLabel = metadata.sourceLabel,
            bankName = metadata.bankName,
            account = metadata.account,
            closingBalance = closing,
            rows = entries.map { it.payment },
            skippedRows = skipped
        )
    }

    fun parsePdfLines(rawText: String, fileName: String = "", today: LocalDate = LocalDate.now()): ParsedStatement {
        val cleaned = rawText.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n")
        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val metadata = extractMetadata(lines.take(40) + lines.takeLast(25), fileName)

        // Group wrapped lines belonging to the same dated transaction entry.
        val blocks = mutableListOf<Pair<LocalDate, String>>()
        for (line in lines) {
            if (summaryRowRegex.containsMatchIn(line)) continue
            val leadingDate = dateTokenRegex.find(line)
            if (leadingDate != null && leadingDate.range.first <= 14) {
                val parsedDate = parseDate(leadingDate.value, today)
                if (parsedDate != null) {
                    val rest = line.substring(leadingDate.range.last + 1).trim()
                    blocks.add(parsedDate to rest)
                    continue
                }
            }
            if (blocks.isNotEmpty() && !isPdfHeaderLine(line)) {
                val last = blocks.last()
                // Only merge short continuation lines onto blocks that don't already end with monetary columns.
                if (last.second.length < 260 && trailingAmountsRegex.findAll(last.second).count() == 0) {
                    val joiner = if (last.second.contains("UPI/", ignoreCase = true) && !last.second.endsWith("/") &&
                        Regex("""^[A-Z]{4}/""", RegexOption.IGNORE_CASE).containsMatchIn(line)) "/" else " "
                    blocks[blocks.lastIndex] = last.first to "${last.second}$joiner$line".trim()
                }
            }
        }

        data class RawEntry(val date: LocalDate, val payment: Payment, val balance: Long?)
        val entries = mutableListOf<RawEntry>()
        var skipped = 0

        val descending = blocks.isNotEmpty() && blocks.first().first > blocks.last().first
        val opening = Regex("""(?i)\bopening\s+balance\s*[:\-]?\s*((?:₹|INR|Rs\.?)?\s*[\d,]+(?:\.\d{1,2})?)""")
            .find(cleaned)?.groupValues?.get(1)?.let { parseSignedMoney(it, true) }
        val parsedLines = blocks.map { (_, body) ->
            val rest = dateTokenRegex.find(body)?.takeIf { it.range.first <= 3 }
                ?.let { body.substring(it.range.last + 1).trim() } ?: body
            extractAmountAndBalanceFromLine(rest)
        }
        blocks.forEachIndexed { idx, (txDate, body) ->
            if (summaryRowRegex.containsMatchIn(body)) return@forEachIndexed
            val parsed = parsedLines[idx]
            val priorIndex = if (descending) idx + 1 else idx - 1
            val prior = if (priorIndex in parsedLines.indices) parsedLines[priorIndex]?.balance else opening
            val delta = if (parsed?.balance != null && prior != null) parsed.balance - prior else null
            val signed = when {
                parsed == null -> null
                parsed.explicit -> parsed.signedAmount
                delta != null && abs(delta) == abs(parsed.signedAmount) -> delta
                parsed.inferred -> parsed.signedAmount
                else -> null
            }
            if (parsed == null || signed == null || signed == 0L || abs(signed) > maxAmountPaise) {
                if (body.any(Char::isLetter)) skipped++
                return@forEachIndexed
            }

            val narration = parsed.narration.trim()
            if (summaryRowRegex.containsMatchIn(narration)) return@forEachIndexed
            val (label, ref) = cleanNarration(narration, signed > 0)
            val payment = buildStatementPayment(
                date = txDate,
                label = label,
                signedAmount = signed,
                reference = ref,
                sourceLabel = metadata.sourceLabel,
                bankName = metadata.bankName,
                account = metadata.account,
                balanceAfter = parsed.balance,
                rowIndex = idx
            )
            entries.add(RawEntry(txDate, payment, parsed.balance))
        }

        val closing = metadata.closingBalance ?: inferClosingBalance(entries.map { it.date to it.balance })
        return ParsedStatement(
            sourceLabel = metadata.sourceLabel,
            bankName = metadata.bankName,
            account = metadata.account,
            closingBalance = closing,
            rows = entries.map { it.payment },
            skippedRows = skipped
        )
    }

    fun parseStatement(text: String, isPdf: Boolean, fileName: String = "", today: LocalDate = LocalDate.now()): ParsedStatement =
        if (isPdf) parsePdfLines(text, fileName, today) else parseCsv(text, fileName, today)

    internal fun cleanNarration(raw: String, credit: Boolean): Pair<String, String?> {
        val text = raw.replace(Regex("""[\s\p{Zs}]+"""), " ").trim(' ', '-', '/', ',', ';', '|', ':')
        if (text.isBlank()) return (if (credit) "Deposit" else "Payment") to null

        // 1. UPI/DR/123456789012/SWIGGY/YESB/...
        upiRefSlashRegex.find(text)?.let { match ->
            val ref = match.groupValues[1]
            val name = tidyMerchant(match.groupValues[2])
            if (name != null) return name to ref
        }
        // 2. UPI-ZOMATO-zomato@paytm-HDFC0001234-435612345678
        upiDashRegex.find(text)?.let { match ->
            val name = tidyMerchant(match.groupValues[1])
            val ref = match.groupValues[2]
            if (name != null) return name to ref
        }

        val ref = refExtractRegex.find(text)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
            ?.takeIf { it.count(Char::isDigit) >= 4 }
            ?: longDigitsRegex.find(text)?.groupValues?.get(1)

        if (Regex("""\b(?:int\.?\s*pd|interest\s+(?:credit(?:ed)?|paid)|savings\s+interest)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return "Bank Interest" to ref
        }
        if (Regex("""\b(?:atm\s*(?:wdl|withdrawal|cash)|cash\s+withdrawal)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return "ATM Withdrawal" to ref
        }

        val stripped = text
            .replace(Regex("""^(?:TO|BY)\s+TRANSFER[-\s/:]*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^(?:UPI|NEFT|IMPS|RTGS|ACH|ECS|POS|NACH|E-PAY|MB|INB)[-\s/:]*(?:DR|CR|IN|OUT|TXN|PAYMENT|P2M|P2P|W|D)?[-\s/:]*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b\d{4,6}[xX*]{4,}\d{4}\b"""), " ")
            .replace(Regex("""\b[A-Z]{4}0[A-Z0-9]{6}\b"""), " ")
            .replace(Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\b"""), " ")
            .replace(Regex("""\b(?:Ref(?:erence)?|UTR|RRN|Txn|Chq|UPI)[. :#/\-]*(?:No\.?|ID)?[. :#/\-]*[A-Z0-9]{6,24}\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b\d{10,}\b"""), " ")
            .replace(Regex("""[/|]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', ':', ',', '.', '*', '_')

        val parts = stripped.split(Regex("""\s+-\s+|\s{2,}""")).mapNotNull(::tidyMerchant)
        val label = parts.firstOrNull { !bankBranchCodeRegex.matches(it) }
            ?: tidyMerchant(stripped)
            ?: if (credit) "Deposit" else "Payment"
        return label to ref
    }

    private fun tidyMerchant(raw: String): String? {
        val value = raw.replace(Regex("""[\s\p{Zs}]+"""), " ")
            .trim(' ', '-', ':', ',', '.', '*', '_', '/', '@')
            .replace(Regex("""\b\d{6,}\b"""), "")
            .replace(Regex("""\s+(?:YESB|SBIN|HDFC|ICIC|UTIB|KKBK|PUNB|BARB|CNRB|UBIN|IDFB|FDRL|INDB|PYTM|BKID|CBIN|IBKL|IOBA|MAHB|PSIB|UCBA|AIRP|JIOP)$""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (value.length < 2 || value.count(Char::isLetter) < 2) return null
        if (Regex("""^(?:UPI|DR|CR|P2M|P2P|PAY|PAYTM|PAYMENT|NA|NIL|NULL|XX+|TO|BY|NEFT|IMPS|RTGS|TRANSFER|REV)$""", RegexOption.IGNORE_CASE).matches(value)) return null
        val capped = value.take(65)
        // Title-case ALL-CAPS narrations for readability, preserving short acronyms like SBI/UPI/EMI.
        return if (capped == capped.uppercase(Locale.ROOT) && capped.length > 4) {
            capped.split(" ").joinToString(" ") { word ->
                if (word.length <= 3 && word.all(Char::isLetter)) word
                else word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ENGLISH) }
            }
        } else capped
    }

    private data class Metadata(
        val sourceLabel: String,
        val bankName: String?,
        val account: String?,
        val closingBalance: Long?
    )

    private fun extractMetadata(lines: List<String>, fileName: String): Metadata {
        val joined = (listOf(fileName.substringBeforeLast('.').replace('_', ' ')) + lines).joinToString("\n")
        val bankRaw = bankRegex.find(joined)?.value
        val bank = when (bankRaw?.uppercase(Locale.ROOT)) {
            "HDFC", "HDFC BANK" -> "HDFC Bank"
            "SBI", "STATE BANK OF INDIA" -> "SBI"
            "ICICI", "ICICI BANK" -> "ICICI Bank"
            "AXIS", "AXIS BANK" -> "Axis Bank"
            "KOTAK", "KOTAK MAHINDRA BANK" -> "Kotak Bank"
            "BOB", "BANK OF BARODA" -> "Bank of Baroda"
            "PNB", "PUNJAB NATIONAL BANK" -> "PNB"
            "BOI", "BANK OF INDIA" -> "Bank of India"
            "PAYTM", "PAYTM PAYMENTS BANK" -> "Paytm Bank"
            else -> bankRaw
        }
        val account = accountRegex.find(joined)?.groupValues?.get(1)?.takeLast(4)
        val closing = lines.asReversed().firstNotNullOfOrNull { line ->
            closingLabelRegex.find(line)?.groupValues?.get(1)?.let { parseSignedMoney(it, allowNegative = true) }
        }?.takeIf { abs(it) <= maxBalancePaise }
        val source = if (bank != null) "$bank Statement" else "Bank Statement"
        return Metadata(source, bank, account, closing)
    }

    private fun inferClosingBalance(dateAndBalances: List<Pair<LocalDate, Long?>>): Long? {
        val valid = dateAndBalances.filter { it.second != null }
        if (valid.isEmpty()) return null
        // Descending statements put the newest row first; ascending statements put it last.
        val firstDate = valid.first().first
        val lastDate = valid.last().first
        return when {
            firstDate.isAfter(lastDate) -> valid.first().second
            else -> valid.last().second
        }
    }

    private fun buildStatementPayment(
        date: LocalDate,
        label: String,
        signedAmount: Long,
        reference: String?,
        sourceLabel: String,
        bankName: String?,
        account: String?,
        balanceAfter: Long?,
        rowIndex: Int
    ): Payment {
        val credit = signedAmount > 0
        val category = if (label == "Bank Interest") Category.Income else Category.classify(label, credit)
        val hashInput = "$sourceLabel|$date|$signedAmount|$label|${reference.orEmpty()}|${balanceAfter ?: ""}|$rowIndex"
        val identity = MessageDigest.getInstance("SHA-256").digest(hashInput.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val eventTime = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return Payment(
            date = date,
            label = label,
            amount = signedAmount,
            category = category,
            reference = reference,
            evidence = mapOf(sourceLabel to identity),
            receivedAt = eventTime,
            bankName = bankName,
            account = account,
            parsedTime = eventTime
        )
    }

    private fun detectDelimiter(sample: List<String>): Char {
        val candidates = listOf(',', '\t', ';', '|')
        return candidates.maxByOrNull { delim ->
            sample.sumOf { line -> splitDelimitedLine(line, delim).size.takeIf { it >= 3 } ?: 0 }
        } ?: ','
    }

    internal fun splitDelimitedLine(line: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else inQuotes = !inQuotes
                }
                ch == delimiter && !inQuotes -> {
                    result.add(current.toString().trim())
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        result.add(current.toString().trim())
        return result
    }

    private data class ColumnMap(
        val date: Int = -1,
        val narration: Int = -1,
        val ref: Int = -1,
        val debit: Int = -1,
        val credit: Int = -1,
        val amount: Int = -1,
        val type: Int = -1,
        val balance: Int = -1
    )

    private fun findHeaderRowIndex(rows: List<List<String>>): Int? {
        for (i in 0 until minOf(rows.size, 40)) {
            val row = rows[i]
            if (row.size < 3) continue
            val map = mapColumns(row.map { it.trim().lowercase(Locale.ROOT) })
            val hasMoneyCol = map.debit >= 0 || map.credit >= 0 || map.amount >= 0
            if (map.date >= 0 && hasMoneyCol) return i
        }
        return null
    }

    private fun mapColumns(headers: List<String>): ColumnMap {
        var date = -1
        var narration = -1
        var ref = -1
        var debit = -1
        var credit = -1
        var amount = -1
        var type = -1
        var balance = -1
        headers.forEachIndexed { idx, raw ->
            val h = raw.replace(Regex("""\s+"""), " ").trim()
            when {
                date < 0 && (h == "date" || h.contains("txn date") || h.contains("transaction date") || h.contains("trans date") || h.contains("posting date")) -> date = idx
                narration < 0 && (h.contains("narration") || h.contains("description") || h.contains("particular") || h.contains("remarks") || h.contains("detail") || h.contains("merchant")) -> narration = idx
                ref < 0 && (h.contains("chq") || h.contains("ref") || h.contains("utr") || h.contains("txn id") || h.contains("transaction id")) -> ref = idx
                type < 0 && Regex("""\b(?:dr|cr|debit|credit)\s*[/\\-]\s*(?:dr|cr|debit|credit)\b""").containsMatchIn(h) -> type = idx
                h.contains("value date") || h == "value dt" -> Unit
                debit < 0 && (h.contains("withdrawal") || h.contains("debit") || h == "dr" || h.contains("paid out") || h.contains("dr amt") || h.contains("money out") || h.contains("dr amount")) -> debit = idx
                credit < 0 && (h.contains("deposit") || h.contains("credit") || h == "cr" || h.contains("paid in") || h.contains("cr amt") || h.contains("money in") || h.contains("cr amount")) -> credit = idx
                balance < 0 && (h.contains("closing bal") || h.contains("balance") || h == "bal") -> balance = idx
                type < 0 && (h == "type" || h.contains("dr/cr") || h.contains("cr/dr") || h.contains("txn type") || h.contains("transaction type")) -> type = idx
                amount < 0 && (h.contains("amount") || h == "amt" || h == "value") -> amount = idx
            }
        }
        if (date < 0) date = headers.indexOfFirst { it.contains("date") && !it.contains("value") }
        return ColumnMap(date, narration, ref, debit, credit, amount, type, balance)
    }

    private fun extractSignedAmount(row: List<String>, cols: ColumnMap): Long? {
        val dr = cols.debit.takeIf { it >= 0 }?.let { parseSignedMoney(row.getOrNull(it).orEmpty(), allowNegative = true)?.let { amount -> abs(amount) } }
        val cr = cols.credit.takeIf { it >= 0 }?.let { parseSignedMoney(row.getOrNull(it).orEmpty(), allowNegative = false) }
        if (dr != null && dr > 0L && (cr == null || cr == 0L)) return -dr
        if (cr != null && cr > 0L && (dr == null || dr == 0L)) return cr

        if (cols.amount >= 0) {
            val rawAmt = row.getOrNull(cols.amount).orEmpty()
            val value = parseSignedMoney(rawAmt, allowNegative = true) ?: return null
            val typeStr = cols.type.takeIf { it >= 0 }?.let { row.getOrNull(it).orEmpty().trim().uppercase(Locale.ROOT) }.orEmpty()
            return when {
                typeStr in setOf("DEBITED", "SENT", "PAID", "DR.") || typeStr == "DR" || typeStr == "DEBIT" || typeStr == "D" || typeStr == "OUT" || typeStr == "WITHDRAWAL" -> -abs(value)
                typeStr in setOf("CREDITED", "RECEIVED", "INWARD", "CR.") || typeStr == "CR" || typeStr == "CREDIT" || typeStr == "C" || typeStr == "IN" || typeStr == "DEPOSIT" -> abs(value)
                else -> value
            }
        }
        return null
    }

    private data class LineMoney(val narration: String, val signedAmount: Long, val balance: Long?, val explicit: Boolean, val inferred: Boolean)

    private fun extractAmountAndBalanceFromLine(body: String): LineMoney? {
        val matches = trailingAmountsRegex.findAll(body)
            .filter { m ->
                // Ignore pure integers longer than 8 digits (refs/phone numbers/dates) unless they have decimals or currency.
                val num = m.groupValues[1]
                num.contains('.') || num.contains(',') || m.value.contains('₹') ||
                    m.value.contains("INR", true) || m.value.contains("Rs", true) ||
                    m.groupValues[2].isNotEmpty() || num.length <= 7
            }
            .toList()
            .filter { m ->
                // Ensure the match is near the trailing portion of the line, not embedded in a narration.
                val before = body.substring(0, m.range.first).trimEnd()
                before.isNotEmpty() && !before.endsWith("/") && !before.endsWith("-")
            }
        // Look for money tokens from the end of the line (typical PDF layout: narration [ref] amount [balance]).
        val trailing = mutableListOf<MatchResult>()
        var cursor = body.length
        for (m in matches.asReversed()) {
            val gap = body.substring(m.range.last + 1, cursor).trim()
            val num = m.groupValues[1]
            val looksMonetary = num.contains('.') || num.contains(',') || m.groupValues[2].isNotEmpty() ||
                m.value.contains('₹') || m.value.contains("Rs", true) || m.value.contains("INR", true)
            if (gap.isEmpty() && (looksMonetary || num == "0" || num.length <= 6 && trailing.size < 2)) {
                trailing.add(0, m)
                cursor = m.range.first
                if (trailing.size == 3) break
            } else if (trailing.isNotEmpty()) {
                break
            }
        }
        if (trailing.isEmpty()) return null

        val balanceMatch = if (trailing.size >= 2) trailing.last() else null
        val money = trailing.dropLast(if (balanceMatch != null) 1 else 0)
        fun magnitude(m: MatchResult) = parseSignedMoney(m.groupValues[1], false)
        val split = money.size == 2 && money.count { magnitude(it) == 0L } == 1
        val amountMatch = if (split) money.first { magnitude(it) != 0L } else money.last()
        val amountAbs = magnitude(amountMatch)?.takeIf { it > 0 } ?: return null
        val balance = balanceMatch?.let { parseSignedMoney(it.value.trim(), true) }
            ?.takeIf { abs(it) <= maxBalancePaise }
        val narration = body.substring(0, (if (split) money.first() else amountMatch).range.first)
            .trim().trimEnd('-', '—').trim()
        val tag = amountMatch.groupValues[2].uppercase(Locale.ROOT)
        val explicit = when {
            tag in setOf("CR", "CREDIT") -> amountAbs
            tag in setOf("DR", "DEBIT") -> -amountAbs
            '+' in amountMatch.value -> amountAbs
            '-' in amountMatch.value || '−' in amountMatch.value -> -amountAbs
            split -> if (amountMatch == money.last()) amountAbs else -amountAbs
            Regex("""(?i)\b(?:UPI|NEFT|IMPS|RTGS)[ /-]+CR\b|\bCR$""").containsMatchIn(narration) -> amountAbs
            Regex("""(?i)\b(?:UPI|NEFT|IMPS|RTGS)[ /-]+DR\b|\bDR$""").containsMatchIn(narration) -> -amountAbs
            else -> null
        }
        val hint = when {
            Regex("""(?i)\b(?:BY\s+TRANSFER|CREDIT(?:ED)?|DEPOSIT(?:ED)?|SALARY|REFUND|INTEREST|CASHBACK|REVERSAL|RECEIVED|INWARD|MONEY IN)\b""").containsMatchIn(narration) -> amountAbs
            Regex("""(?i)\b(?:TO\s+TRANSFER|DEBIT(?:ED)?|WITHDRAWAL|POS|ATM|ACH\s*D|EMI|PAID|SENT|OUTWARD|MONEY OUT)\b""").containsMatchIn(narration) -> -amountAbs
            else -> null
        }
        return LineMoney(narration, explicit ?: hint ?: amountAbs, balance, explicit != null, hint != null)
    }

    private fun isPdfHeaderLine(line: String) =
        Regex("""^\s*(?:date|txn\s+date|value\s+date|narration|particulars|description|withdrawal|deposit|closing\s+bal|page\s+\d)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(line)

    internal fun parseDate(raw: String, today: LocalDate): LocalDate? {
        val cleaned = raw.trim().substringBefore(" ").trim(',', ';')
            .ifBlank { return null }
        val normalized = cleaned.replace(Regex("""[/., ]+"""), "-")
        for (formatter in dateFormatters) {
            val parsed = runCatching { LocalDate.parse(normalized, formatter) }.getOrNull() ?: continue
            if (parsed.year in 2000..(today.year + 1) && parsed <= today.plusDays(1)) return parsed
        }
        // Handle "24 Dec 2026" where substringBefore(" ") truncated the token.
        val fullToken = dateTokenRegex.find(raw)?.value?.replace(Regex("""[/., ]+"""), "-") ?: return null
        for (formatter in dateFormatters) {
            val parsed = runCatching { LocalDate.parse(fullToken, formatter) }.getOrNull() ?: continue
            if (parsed.year in 2000..(today.year + 1) && parsed <= today.plusDays(1)) return parsed
        }
        return null
    }

    internal fun parseSignedMoney(raw: String, allowNegative: Boolean): Long? {
        val trimmed = raw.trim().replace(Regex("""(?i)\(?(credit|debit|cr|dr)\)?\.?$""")) {
            if (it.groupValues[1].startsWith("c", true)) " CR" else " DR"
        }.replace(Regex("""^(₹|INR|Rs\.?)\s*([+\-−])""", RegexOption.IGNORE_CASE), "$2$1")
        if (trimmed.isEmpty() || trimmed == "-" || trimmed == "—") return null
        val match = amountCellRegex.matchEntire(trimmed) ?: return null
        val signPrefix = match.groupValues[1]
        val openParen = match.groupValues[2]
        val numStr = match.groupValues[3].replace(",", "")
        val closeParen = match.groupValues[4]
        val suffix = match.groupValues[5].uppercase(Locale.ROOT)
        if (openParen.isNotEmpty() != closeParen.isNotEmpty()) return null
        val paise = runCatching { BigDecimal(numStr).movePointRight(2).longValueExact() }.getOrNull() ?: return null
        val negative = signPrefix == "-" || signPrefix == "−" || openParen.isNotEmpty() || suffix == "DR"
        return when {
            negative && !allowNegative -> null
            negative -> -paise
            else -> paise
        }
    }
}
