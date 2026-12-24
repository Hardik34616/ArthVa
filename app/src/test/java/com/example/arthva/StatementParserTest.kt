package com.example.arthva

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class StatementParserTest {
    private val today = LocalDate.of(2026, 12, 24)

    @Test fun parsesHdfcStyleCsvWithMetadataAndQuotedAmounts() {
        val csv = """
            HDFC Bank Account Statement
            Account No: XXXXXXXX2345
            Statement Period: 01/12/2026 to 24/12/2026

            Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance
            20/12/2026,"UPI-SWIGGY-swiggy@ybl-YESB0000123-435512345678-Order",435512345678,20/12/2026,"450.50","","12,549.50"
            21/12/2026,"NEFT CR-HDFC0001234-ACME SALARY DEC-99887766",998877665544,21/12/2026,"","50,000.00","62,549.50"
            22/12/2026,"UPI/DR/435612340001/UBER INDIA/SBIN/uber@okaxis",435612340001,22/12/2026,"320.00","","62,229.50"
            23/12/2026,"ACH D- BESCOM ELECTRICITY BILL",1122334455,23/12/2026,"1,250.00","","60,979.50"
            Closing Balance,,,,,,60,979.50
        """.trimIndent()

        val result = StatementParser.parseCsv(csv, "hdfc_statement.csv", today)
        assertEquals("HDFC Bank", result.bankName)
        assertEquals("HDFC Bank Statement", result.sourceLabel)
        assertEquals("2345", result.account)
        assertEquals(6097950L, result.closingBalance)
        assertEquals(4, result.rows.size)

        val swiggy = result.rows[0]
        assertEquals(-45050L, swiggy.amount)
        assertEquals("Swiggy", swiggy.label)
        assertEquals(Category.Food, swiggy.category)
        assertEquals("435512345678", swiggy.reference)
        assertEquals(LocalDate.of(2026, 12, 20), swiggy.date)

        val salary = result.rows[1]
        assertEquals(5000000L, salary.amount)
        assertEquals(Category.Income, salary.category)

        val uber = result.rows[2]
        assertEquals(-32000L, uber.amount)
        assertEquals(Category.Travel, uber.category)

        val bescom = result.rows[3]
        assertEquals(-125000L, bescom.amount)
        assertEquals(Category.Bills, bescom.category)
    }

    @Test fun parsesSingleAmountPlusTypeCsvAndBomAndDescendingBalance() {
        val csv = "\uFEFF" + """
            Kotak Mahindra Bank
            Account Number: 123456789012
            Txn Date,Description,Ref No,Amount,Dr/Cr,Balance
            24-Dec-2026,UPI/DR/435900001111/BLINKIT/UTIB,435900001111,299.00,DR,14701.00
            22-Dec-2026,INT.PD SAVINGS INTEREST,INT202612,150.00,CR,15000.00
            21-Dec-2026,ATM WDL MG ROAD,ATM998877,1000.00,DR,14850.00
        """.trimIndent()

        val result = StatementParser.parseCsv(csv, "kotak.csv", today)
        assertEquals("Kotak Bank", result.bankName)
        assertEquals("9012", result.account)
        // Descending order: newest row (24-Dec) holds the closing balance.
        assertEquals(1470100L, result.closingBalance)
        assertEquals(3, result.rows.size)
        assertEquals(Category.Grocery, result.rows[0].category)
        assertEquals(-29900L, result.rows[0].amount)
        assertEquals("Bank Interest", result.rows[1].label)
        assertEquals(15000L, result.rows[1].amount)
        assertEquals("ATM Withdrawal", result.rows[2].label)
        assertEquals(-100000L, result.rows[2].amount)
    }

    @Test fun parsesSbiTabSeparatedAndSignedAmounts() {
        val tsv = listOf(
            "State Bank of India\t\t\t\t",
            "Txn Date\tParticulars\tAmount\tBalance",
            "18/12/2026\tTO TRANSFER-UPI/DR/435200001234/ZOMATO/ICIC\t-380.00\t9620.00",
            "19/12/2026\tBY TRANSFER-UPI/CR/435300005678/RAHUL SHARMA/SBIN\t+1200.00\t10820.00",
            "Total\t\t\t10820.00"
        ).joinToString("\n")

        val result = StatementParser.parseCsv(tsv, "sbi_dec.txt", today)
        assertEquals("SBI", result.bankName)
        assertEquals(1082000L, result.closingBalance)
        assertEquals(2, result.rows.size)
        assertEquals(-38000L, result.rows[0].amount)
        assertEquals(Category.Food, result.rows[0].category)
        assertEquals("Zomato", result.rows[0].label)
        assertEquals(120000L, result.rows[1].amount)
        assertEquals(Category.Income, result.rows[1].category)
        assertEquals("Rahul Sharma", result.rows[1].label)
    }

    @Test fun parsesPdfExtractedTextWithWrappedLines() {
        val text = """
            ICICI Bank Statement
            Account No: XXXXX9876
            Date Particulars Amount Balance
            20/12/2026 UPI/DR/435599887766/STARBUCKS INDIA
            YESB/starbucks@ybl 345.00 DR 10,655.00
            21/12/2026 UPI/CR/435611223344/PRIYA VERMA/HDFC 2,000.00 CR 12,655.00
            Closing Balance 12,655.00
        """.trimIndent()

        val result = StatementParser.parsePdfLines(text, "icici.pdf", today)
        assertEquals("ICICI Bank", result.bankName)
        assertEquals("9876", result.account)
        assertEquals(1265500L, result.closingBalance)
        assertEquals(2, result.rows.size)
        assertEquals(-34500L, result.rows[0].amount)
        assertEquals("Starbucks India", result.rows[0].label)
        assertEquals(Category.Food, result.rows[0].category)
        assertEquals("435599887766", result.rows[0].reference)
        assertEquals(200000L, result.rows[1].amount)
        assertEquals(Category.Income, result.rows[1].category)
    }

    @Test fun preservesDistinctSameDayRowsAndDeduplicatesReupload() {
        val csv = """
            Date,Description,Debit,Credit,Balance
            24/12/2026,Chai Point,50.00,,950.00
            24/12/2026,Chai Point,50.00,,900.00
        """.trimIndent()

        val first = StatementParser.parseCsv(csv, "bank.csv", today)
        val second = StatementParser.parseCsv(csv, "bank.csv", today)
        assertEquals(2, first.rows.size)
        // Distinct identity hashes so two same-day ₹50 purchases aren't collapsed.
        assertNotEquals(first.rows[0].evidence.values.single(), first.rows[1].evidence.values.single())
        assertNull(matchAlert(listOf(first.rows[0]), first.rows[1]).row)
        // Re-uploading the identical statement matches both rows.
        assertEquals(first.rows[0].id, matchAlert(first.rows, second.rows[0]).row?.id)
        assertEquals(first.rows[1].id, matchAlert(first.rows, second.rows[1]).row?.id)
    }

    @Test fun parsesSignedMoneyFormatsCorrectly() {
        assertEquals(12345678L, StatementParser.parseSignedMoney("1,23,456.78", allowNegative = true))
        assertEquals(-50000L, StatementParser.parseSignedMoney("(500.00)", allowNegative = true))
        assertEquals(-25025L, StatementParser.parseSignedMoney("₹250.25 DR", allowNegative = true))
        assertEquals(10000L, StatementParser.parseSignedMoney("INR 100 CR", allowNegative = true))
        assertNull(StatementParser.parseSignedMoney("-500.00", allowNegative = false))
        assertNull(StatementParser.parseSignedMoney("—", allowNegative = true))
    }
}
