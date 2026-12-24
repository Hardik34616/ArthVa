package com.example.arthva

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.math.BigDecimal

private val amountPattern = Regex("""[0-9]{1,12}(\.[0-9]{0,2})?""")

fun parsePaise(raw: String): Long? {
    if (!amountPattern.matches(raw)) return null
    return BigDecimal(raw).movePointRight(2).longValueExact()
}

fun Long?.editableRupees(): String =
    this?.let { BigDecimal.valueOf(it, 2).stripTrailingZeros().toPlainString() }.orEmpty()

fun groupRupees(raw: String): String {
    val whole = raw.substringBefore('.')
    if (whole.length <= 3) return raw
    val prefix = whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
    return prefix + "," + raw.substring(whole.length - 3)
}

private fun Long.displayRupees(): String {
    val number = editableRupees()
    return groupRupees(if (number.contains('.')) number.padEnd(number.indexOf('.') + 3, '0') else number)
}

fun Long?.inr() = when {
    this == null -> "Not set"
    this < 0 -> "−₹" + (-this).displayRupees()
    else -> "₹" + displayRupees()
}

object IndianCurrency : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val grouped = groupRupees(text.text)
        val offsets = grouped.indices.filter { grouped[it] != ',' } + grouped.length
        return TransformedText(AnnotatedString(grouped), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offsets[offset]
            override fun transformedToOriginal(offset: Int) = grouped.take(offset).count { it != ',' }
        })
    }
}

fun normalizeAmount(input: String): String {
    val raw = input.trim().removePrefix("₹").trim()
    val plain = raw.replace(",", "")
    if (',' in raw && raw != groupRupees(plain)) return raw
    return plain
}


