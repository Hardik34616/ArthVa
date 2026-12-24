package com.example.arthva

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.*
import org.junit.Test

class MoneyTest {
    @Test fun unknownIsDifferentFromZero() {
        assertNull(parsePaise(""))
        assertEquals("Not set", (null as Long?).inr())
        assertEquals("₹0", parsePaise("0.00").inr())
        assertEquals(1L, parsePaise("0.01"))
    }

    @Test fun exactIndianFormattingAndRoundTrip() {
        assertEquals("₹1,23,456.78", parsePaise("123456.78").inr())
        assertEquals("₹12,34,56,789", parsePaise("123456789").inr())
        for (amount in listOf(0L, 10L, 101L, 456700L, 99999999999999L)) {
            assertEquals(amount, parsePaise(normalizeAmount(amount.inr())))
        }
    }

    @Test fun badInputsAreNeverSilentlyInterpretedAsOtherAmounts() {
        listOf("-2", "12.345", "1e4", "1,5", "1234567890123", ".", "4.1.2", "abcd").forEach {
            assertNull(it, parsePaise(normalizeAmount(it)))
        }
    }

    @Test fun cursorsStayInRangeAfterGrouping() {
        listOf("", "1", "1234.", "123456.99", "123456789012.34").forEach { value ->
            val result = IndianCurrency.filter(AnnotatedString(value))
            val offsets = result.offsetMapping
            for (i in 0..value.length) {
                assertEquals(i, offsets.transformedToOriginal(offsets.originalToTransformed(i)))
            }
            for (i in 0..result.text.length) {
                assertTrue(offsets.transformedToOriginal(i) in 0..value.length)
            }
        }
    }
}
