package com.example.arthva

import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Test
import org.junit.Assert.assertEquals

class PdfImportTest {
    @Test fun firstCreditWithEmptyDebitCell() {
        PDFBoxResourceLoader.init(InstrumentationRegistry.getInstrumentation().targetContext)
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { stream ->
                fun row(y: Float, vararg cells: String) {
                    cells.forEachIndexed { i, text ->
                        if (text.isNotEmpty()) {
                            stream.beginText()
                            stream.setFont(PDType1Font.HELVETICA, 10f)
                            stream.newLineAtOffset(40f + 100 * i, y)
                            stream.showText(text)
                            stream.endText()
                        }
                    }
                }
                row(700f, "Date", "Narration", "Debit", "Credit", "Balance")
                row(680f, "01/01/2025", "Mira", "", "250.25", "500.25")
                row(660f, "02/01/2025", "Cafe", "100.25", "", "400.00")
            }
            val result = StatementParser.parsePdfLines(StatementTextStripper().getText(doc))
            assertEquals(listOf(25025L, -10025L), result.rows.map { it.amount })
            assertEquals(40000L, result.closingBalance)
        }
    }
}
