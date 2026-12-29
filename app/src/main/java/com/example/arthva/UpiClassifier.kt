package com.example.arthva

import kotlin.math.ln

/**
 * Tiny on-device multinomial Naive Bayes model for alternate settlement wording.
 * Only direction is inferred. The amount must come from one literal monetary token.
 * The fixed phrase corpus contains no user data. No network access or adaptive logging.
 */
internal object UpiClassifier {
    private val words = Regex("[a-z]+")
    private val amount = Regex("""₹\s*(\d[\d,]*(?:\.\d{1,2})?)(?![\d,.]\d)""")
    private val incoming = Regex("""\b(?:inward|incoming|money in|funds added|money added|received|credited|deposited)\b""")
    private val outgoing = Regex("""\b(?:outward|outgoing|money out|deducted|debited|paid|sent|withdrawn)\b""")
    private val settled = Regex("""\b(?:successful|successfully|success|completed|settled|confirmed)\b""")
    private val excluded = Regex("""\b(?:not|never|unsuccessful|pending|expected|scheduled|failed|request|collect|refund|cashback|reward|reversed|reversal|limit|balance|available|due|otp|pin|verification|declined|cancelled|will|would|may|could|day|daily|summary|total|earned|win)\b""")
    private fun counts(corpus: String) = words.findAll(corpus).map { it.value }.groupingBy { it }.eachCount()
    private val positive = counts("incoming upi transfer completed incoming transfer from inward remittance confirmed inward payment settled money in successful funds added successfully money added received credited deposited")
    private val negative = counts("outgoing upi transfer completed outgoing transfer to outward remittance confirmed outward payment settled money out successful funds deducted successfully money deducted sent paid debited withdrawn")
    private val vocabulary = positive.keys + negative.keys
    private val weights = vocabulary.associateWith { token ->
        fun probability(histogram: Map<String,Int>) =
            ((histogram[token] ?: 0) + 1.0) / (histogram.values.sum() + vocabulary.size)
        ln(probability(positive) / probability(negative))
    }

    fun directional(text: String) = Regex("""(?i)\b(?:inward|outward|incoming|outgoing|money in|money out)\b""").containsMatchIn(text)

    fun canonical(normalized: String): String? {
        val text = normalized.lowercase()
        if (!settled.containsMatchIn(text) || excluded.containsMatchIn(text)) return null
        val credit = incoming.containsMatchIn(text)
        val debit = outgoing.containsMatchIn(text)
        if (credit == debit) return null
        val value = amount.findAll(text).singleOrNull() ?: return null
        val score = words.findAll(text).sumOf { weights[it.value] ?: 0.0 }
        if ((credit && score < 0.5) || (debit && score > -0.5)) return null
        val verb = if (credit) "Received" else "Paid"
        val party = Regex("""(?i)\b${if (credit) "from" else "to"}\s+[^₹]{2,65}""").find(normalized)?.value.orEmpty()
        return "$verb ${value.value} $party".trim()
    }
}

