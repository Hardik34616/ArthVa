package com.example.arthva

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import java.util.UUID

enum class Category(val title: String, val terms: String) {
    Food("Food & dining", "swiggy|zomato|starbucks|cafe|coffee|restaurant|pizza|biryani|kitchen|dining|food|lunch|dinner|bakery|chai|domino"),
    Travel("Transport", "uber|ola|rapido|metro|fuel|petrol|irctc|railway|bus|flight|transport|taxi|cab|travel"),
    Grocery("Groceries", "zepto|blinkit|bigbasket|dmart|grocer|kirana|reliance smart|supermarket|fresh|instamart"),
    Home("Housing", "rent|landlord|housing|maintenance|hostel"),
    Shopping("Shopping", "amazon|myntra|flipkart|meesho|shopping|clothes|ajio|nike|ikea"),
    Bills("Bills & EMIs", "airtel|jio|electric|water bill|broadband|bescom|tata power|lic premium|emi|loan|insurance|wifi|recharge|utilities|bills"),
    Leisure("Entertainment", "spotify|netflix|hotstar|youtube|cinema|pvr|movies|entertainment|prime video|bookmyshow"),
    Health("Health", "apollo|pharmacy|doctor|clinic|hospital|medical|health|gym"),
    Contacts("Contacts", "contacts?"),
    Income("Income", "salary|stipend|income|allowance|refund"),
    Other("Other", "other|miscellaneous");

    private val keywords = Regex("""\b(?:$terms)[a-z]*\b""", RegexOption.IGNORE_CASE)
    fun matches(text: String): Boolean = keywords.containsMatchIn(text)
    companion object {
        fun classify(label: String, credit: Boolean): Category = if (credit) Income else
            when {
                label.contains("instamart", true) || label.contains("amazon fresh", true) -> Grocery
                label.contains("uber eats", true) -> Food
                else -> entries.firstOrNull { it != Income && it != Contacts && it.matches(label) } ?: Other
            }
    }
}

// Signed paise. Raw statement labels never leave the device.
data class Payment(
    val date: LocalDate, val label: String, val amount: Long,
    val category: Category = Category.classify(label, amount > 0),
    val id: String = UUID.randomUUID().toString(),
    val recordedAt: Long = System.currentTimeMillis(),
    val adjusted: Boolean = true,
    val reference: String? = null,
    val evidence: Map<String, String> = emptyMap(),
    val receivedAt: Long = recordedAt,
    val bankName: String? = null,
    val account: String? = null,
    val parsedTime: Long? = null,
    val notificationIds: Set<String> = emptySet(),
    val review: Set<String> = emptySet(),
    val lookupPhone: String? = null
) {
    val eventTime get() = parsedTime ?: receivedAt
    val manual get() = evidence.isEmpty()
    val source get() = if (manual) "Manual entry" else evidence.keys.joinToString(" + ")
    val credit get() = amount > 0
    val key get() = label.lowercase().trim().replace(Regex("""\s+"""), " ") to credit
}

fun LocalDate.shortDate(): String = format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
fun signed(amount: Long) = (if (amount < 0) "−" else if (amount > 0) "+" else "") + abs(amount).inr()

data class Totals(val income: Long, val spent: Long) {
    val net get() = income - spent
}

fun List<Payment>.totals() = Totals(sumOf { it.amount.coerceAtLeast(0) }, sumOf { (-it.amount).coerceAtLeast(0) })

fun List<Payment>.spending() = filterNot { it.credit }.groupBy { it.category }
    .mapValues { (_, rows) -> -rows.sumOf { it.amount } }.toList().sortedByDescending { it.second }

