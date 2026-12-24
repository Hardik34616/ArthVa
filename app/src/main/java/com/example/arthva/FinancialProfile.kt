package com.example.arthva

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class Occupation(val title: String, val icon: Int) {
    Student("Student", R.drawable.school),
    Salaried("Salaried employee", R.drawable.work),
    Independent("Self-employed", R.drawable.laptop),
    Other("Other", R.drawable.dots)
}

enum class Goal(val title: String, val icon: Int) {
    Control("Control unnecessary spending", R.drawable.bars),
    Save("Increase savings", R.drawable.coins),
    Calm("Avoid financial stress", R.drawable.shield),
    Understand("Understand spending habits", R.drawable.pie),
    Plan("Plan future purchases", R.drawable.bag),
    Recurring("Manage recurring payments", R.drawable.calendar)
}

enum class Stage { Occupation, Money, Goals, Tracking, Ready, Dashboard, Profile, Intelligence }

// All amounts are paise. Unknown and zero are distinct. Expenses exclude commitments.
data class FinancialProfile(
    val name: String,
    val job: Occupation? = null,
    val customJob: String = "",
    val income: Long? = null,
    val balance: Long? = null,
    val expenses: Long? = null,
    val commitments: Long? = null,
    val goals: Set<Goal> = emptySet(),
    val resumeAt: Stage = Stage.Occupation,
    val ledger: List<Payment> = emptyList(),
    val balanceSince: Long = 0
) {
    // The encrypted profile holds the balance at the last manual reconciliation.
    // Room owns every subsequent delta. Imported entries already contributed to the old balance.
    fun withLedger(rows: List<Payment>): FinancialProfile {
        val net = rows.sumOf { if (it.review.isEmpty() && it.adjusted && it.recordedAt > balanceSince) it.amount else 0L }
        return copy(balance = balance?.plus(net), ledger = rows)
    }

    val occupation get() = if (job == Occupation.Other) customJob else job?.title
    val amounts get() = listOf(income, balance, expenses, commitments)
    val completed get() = resumeAt == Stage.Dashboard

    internal fun encode() = JSONObject().apply {
        put("name", name)
        put("job", job?.name)
        put("other", customJob)
        put("income", income)
        put("balance", balance)
        put("expenses", expenses)
        put("commitments", commitments)
        put("goals", JSONArray(goals.map { it.name }))
        put("stage", resumeAt.name)
        put("balanceSince", balanceSince)
    }.toString().toByteArray()

    companion object {
        internal fun decode(bytes: ByteArray) = with(JSONObject(bytes.decodeToString())) {
            val items = getJSONArray("goals")
            FinancialProfile(
                getString("name"), optString("job").takeIf { it.isNotEmpty() }?.let(Occupation::valueOf),
                getString("other"), amount("income"), amount("balance"), amount("expenses"),
                amount("commitments"), (0 until items.length()).map { Goal.valueOf(items.getString(it)) }.toSet(),
                Stage.valueOf(getString("stage")),
                optJSONArray("ledger")?.let { rows ->
                    List(rows.length()) { i ->
                        with(rows.getJSONObject(i)) {
                            Payment(LocalDate.parse(getString("date")), getString("label"),
                                getLong("amount"), Category.valueOf(getString("category")))
                        }
                    }
                }.orEmpty(), optLong("balanceSince", 0L)
            )
        }
        private fun JSONObject.amount(key: String) = if (isNull(key)) null else getLong(key)
    }
}

class AccountError(message: String) : Exception(message)

// The file name and Keystore alias are scoped to a verified Supabase UUID.
internal class PrivateFile(context: Context, name: String) {
    private val file = AtomicFile(File(context.noBackupFilesDir, name))
    private val key by lazy { LocalKeys.load("private.$name") }
    fun exists() = file.baseFile.exists()
    fun delete() = file.delete()

    fun write(bytes: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val data = cipher.iv + cipher.doFinal(bytes)
        val stream = file.startWrite()
        try {
            stream.write(data)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    fun read(): ByteArray {
        val data = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12)
    }
}

internal class ProfileRepository(private val context: Context, val owner: String, email: String) {
    private val file = PrivateFile(context, "profile-v2-$owner")
    private val hash = MessageDigest.getInstance("SHA-256").digest(email.trim().lowercase().toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val legacy = AtomicFile(File(context.noBackupFilesDir, "profile-v1-$hash"))
    fun needsUnlock() = !file.exists() && legacy.baseFile.exists()
    fun save(profile: FinancialProfile) = file.write(profile.encode())

    suspend fun open(name: String, db: TransactionStore, oldPassword: String?): FinancialProfile {
        require(db.owner == owner)
        if (file.exists()) return FinancialProfile.decode(file.read())
        if (!legacy.baseFile.exists() || oldPassword == null) return FinancialProfile(name).also(::save)
        val data = legacy.readFully()
        val salt = data.copyOf(16)
        val spec = PBEKeySpec(oldPassword.toCharArray(), salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        val previous = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data, 16, 12))
            FinancialProfile.decode(cipher.doFinal(data, 28, data.size - 28))
        } catch (_: javax.crypto.BadPaddingException) {
            throw AccountError("Enter the old ArthVa password used on this device.")
        } finally { key.fill(0) }
        val oldOwner = salt.joinToString("") { "%02x".format(it) }
        db.importAccount(oldOwner)
        db.importLegacy(previous.ledger)
        CaptureRoute.migrate(context, oldOwner, owner)
        val migrated = previous.copy(ledger = emptyList())
        save(migrated)
        legacy.delete()
        return migrated
    }
}
