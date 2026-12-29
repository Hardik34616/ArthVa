package com.example.arthva

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.LocalDate

sealed interface StatementReadResult {
    data class Success(val statement: ParsedStatement, val fileName: String) : StatementReadResult
    data class NeedsPassword(val fileName: String, val wrongPassword: Boolean) : StatementReadResult
    data class Error(val message: String) : StatementReadResult
}

internal object StatementReader {
    private const val MAX_BYTES = 25 * 1024 * 1024
    @Volatile private var pdfReady = false

    private fun ensurePdfReady(context: Context) {
        if (!pdfReady) {
            synchronized(this) {
                if (!pdfReady) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfReady = true
                }
            }
        }
    }

    suspend fun read(
        context: Context,
        uri: Uri,
        password: String? = null,
        today: LocalDate = LocalDate.now()
    ): StatementReadResult = withContext(Dispatchers.IO) {
        val fileName = resolveFileName(context, uri)
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_BYTES) return@withContext StatementReadResult.Error(
                        "File is too large. Upload a statement under 25 MB."
                    )
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            } ?: return@withContext StatementReadResult.Error("Couldn’t open the selected file.")
        } catch (_: SecurityException) {
            return@withContext StatementReadResult.Error("Permission to read this file was denied. Please pick it again.")
        } catch (_: Exception) {
            return@withContext StatementReadResult.Error("Couldn’t read the selected file.")
        }

        if (bytes.isEmpty()) return@withContext StatementReadResult.Error("The selected file is empty.")

        val isPdf = bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()

        if (isPdf) {
            ensurePdfReady(context)
            val text = try {
                PDDocument.load(ByteArrayInputStream(bytes), password.orEmpty()).use { doc ->
                    StatementTextStripper().getText(doc)
                }
            } catch (_: InvalidPasswordException) {
                return@withContext StatementReadResult.NeedsPassword(fileName, wrongPassword = !password.isNullOrEmpty())
            } catch (_: Exception) {
                return@withContext StatementReadResult.Error("Couldn’t read this PDF. Try a CSV or another digital PDF from your bank.")
            }
            if (text.isBlank()) {
                return@withContext StatementReadResult.Error(
                    "This PDF looks like a scanned image with no selectable text. Download the digital PDF or CSV statement from your bank app."
                )
            }
            val statement = StatementParser.parseStatement(text, isPdf = true, fileName = fileName, today = today)
            if (statement.rows.isEmpty()) {
                return@withContext StatementReadResult.Error(
                    "No transactions were recognized in this PDF. Try exporting a CSV statement from your bank."
                )
            }
            StatementReadResult.Success(statement, fileName)
        } else {
            val lower = fileName.lowercase()
            if (lower.endsWith(".xlsx") || lower.endsWith(".xls")) {
                return@withContext StatementReadResult.Error(
                    "Excel files aren’t supported directly yet. Save or export your statement as CSV or PDF and upload it."
                )
            }
            // Reject obvious binary files (e.g., ZIP/PNG/JPEG) renamed or picked via */*.
            val sampleLen = minOf(bytes.size, 512)
            val nulCount = (0 until sampleLen).count { bytes[it] == 0.toByte() }
            if (nulCount > sampleLen / 10) {
                return@withContext StatementReadResult.Error(
                    "Unsupported file format. Please upload a PDF, CSV, TSV, or TXT bank statement."
                )
            }
            val text = decodeText(bytes)
            val statement = StatementParser.parseStatement(text, isPdf = false, fileName = fileName, today = today)
            if (statement.rows.isEmpty()) {
                return@withContext StatementReadResult.Error(
                    "No transactions were recognized. Make sure the file has Date, Description, and Debit/Credit or Amount columns."
                )
            }
            StatementReadResult.Success(statement, fileName)
        }
    }

    private fun decodeText(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        String(bytes, Charsets.ISO_8859_1)
    }

    private fun resolveFileName(context: Context, uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "statement"
}

// PDFTextStripper normally drops empty table cells. Retain the horizontal position
// of separate transaction columns, particularly for the first row without a prior balance.
internal class StatementTextStripper : PDFTextStripper() {
    init { sortByPosition = true }
    private var debit: Float? = null
    private var credit: Float? = null
    private val cell = Regex("""(?:₹|Rs\.?|INR)?\s*[\d,]+\.\d{2}""", RegexOption.IGNORE_CASE)
    override fun writeString(text: String, positions: MutableList<TextPosition>) {
        if (positions.isEmpty()) return super.writeString(text, positions)
        val x = (positions.first().xDirAdj + positions.last().xDirAdj + positions.last().widthDirAdj) / 2f
        when (text.trim().lowercase().trimEnd('.')) {
            "debit", "withdrawal", "withdrawals" -> debit = x
            "credit", "deposit", "deposits" -> credit = x
        }
        val dr = debit
        val cr = credit
        if (dr != null && cr != null && kotlin.math.abs(dr-cr) > 26f && cell.matches(text.trim())) {
            val tolerance = kotlin.math.abs(dr-cr) * .44f
            val marker = when {
                kotlin.math.abs(x-cr) < tolerance -> " CR"
                kotlin.math.abs(x-dr) < tolerance -> " DR"
                else -> ""
            }
            super.writeString(text + marker, positions)
        } else super.writeString(text, positions)
    }
}
