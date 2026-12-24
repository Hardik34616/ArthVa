package com.example.arthva

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.room.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec

// Only opaque identifiers and authenticated ciphertext are visible to SQLite and its WAL.
@Entity(tableName = "payments", primaryKeys = ["owner", "id"], indices = [Index("owner", "matchTag")])
data class StoredPayment(val owner: String, val id: String, val payload: ByteArray, val matchTag: ByteArray? = null)

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payments WHERE owner = :owner")
    fun observe(owner: String): Flow<List<StoredPayment>>

    @Query("SELECT * FROM payments WHERE owner = :owner")
    suspend fun rows(owner: String): List<StoredPayment>

    @Query("SELECT * FROM payments WHERE owner = :owner AND id = :id")
    suspend fun row(owner: String, id: String): StoredPayment?

    // Existing unindexed v1 records remain eligible until updated.
    @Query("SELECT * FROM payments WHERE owner = :owner AND (matchTag = :tag OR matchTag IS NULL)")
    suspend fun candidates(owner: String, tag: ByteArray): List<StoredPayment>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: StoredPayment): Long

    @Update
    suspend fun update(row: StoredPayment): Int

    @Query("DELETE FROM payments WHERE owner = :owner AND id = :id")
    suspend fun delete(owner: String, id: String): Int
}

@Database(entities = [StoredPayment::class], version = 2, exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)])
abstract class TransactionDatabase : RoomDatabase() {
    abstract fun payments(): PaymentDao
    companion object {
        @Volatile private var instance: TransactionDatabase? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                TransactionDatabase::class.java, "transactions.db").build().also { instance = it }
        }
    }
}

internal object LocalKeys {
    @Synchronized fun matching(owner: String): SecretKey {
        val alias = "arthva.match.v1.$owner"
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).setKeySize(256).build())
            generateKey()
        }
    }

    @Synchronized fun load(owner: String): SecretKey {
        val alias = "arthva.payments.v1.$owner"
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
}

class TransactionStore(private val db: TransactionDatabase, val owner: String) {
    private val dao = db.payments()
    private val paymentKey by lazy { LocalKeys.load(owner) }
    // Limit background decryption to equal signed amounts, without storing amounts in plaintext.
    private val indexKey by lazy { LocalKeys.matching(owner) }
    private fun tag(payment: Payment) = if (payment.manual) byteArrayOf() else
        Mac.getInstance("HmacSHA256").run {
            init(indexKey)
            doFinal(payment.amount.toString().toByteArray())
        }

    private fun seal(payment: Payment): StoredPayment = with(payment) {
        val raw = JSONObject().put("day", date.toEpochDay()).put("merchant", label)
            .put("paise", amount).put("category", category.name).put("adjust", adjusted)
            .put("recorded", recordedAt).put("received", receivedAt).put("ref", reference)
            .put("bank", bankName).put("tail", account).put("eventTime", eventTime)
            .put("notifications", org.json.JSONArray(notificationIds.toList()))
            .put("review", org.json.JSONArray(review.toList()))
            .put("sources", JSONObject(evidence)).toString().toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, paymentKey)
        cipher.updateAAD("$owner/$id".toByteArray())
        StoredPayment(owner, id, cipher.iv + cipher.doFinal(raw), tag(payment))
    }

    private fun unseal(record: StoredPayment): Payment {
        require(record.owner == owner)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, paymentKey, GCMParameterSpec(128, record.payload, 0, 12))
        cipher.updateAAD("$owner/${record.id}".toByteArray())
        val clear = cipher.doFinal(record.payload, 12, record.payload.size - 12)
        return with(JSONObject(clear.decodeToString())) {
            val sources = getJSONObject("sources")
            fun strings(field: String) = optJSONArray(field)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
            Payment(LocalDate.ofEpochDay(getLong("day")), getString("merchant"), getLong("paise"),
                Category.valueOf(getString("category")), record.id, getLong("recorded"),
                getBoolean("adjust"), optString("ref").ifBlank { null },
                sources.keys().asSequence().associateWith { sources.getString(it) }, getLong("received"),
                optString("bank").ifBlank { null }, optString("tail").ifBlank { null },
                optLong("eventTime", getLong("received")), strings("notifications"), strings("review"))
        }
    }

    // Cache only the signed-in observer's current rows. Avoid a keystore round trip for
    // every unchanged row on each Room invalidation.
    private var cached = emptyMap<String, Pair<ByteArray, Payment>>()
    @Synchronized private fun decode(rows: List<StoredPayment>): List<Payment> {
        cached = rows.associate { row ->
            val previous = cached[row.id]
            val value = if (previous != null && previous.first.contentEquals(row.payload))
                previous else row.payload to unseal(row)
            row.id to value
        }
        return cached.values.map { it.second }
            .sortedWith(compareByDescending<Payment> { it.date }.thenByDescending { it.receivedAt })
    }

    fun observe() = dao.observe(owner).map(::decode).flowOn(Dispatchers.IO)
    suspend fun snapshot() = withContext(Dispatchers.IO) { decode(dao.rows(owner)) }

    suspend fun importAccount(previousOwner: String) = db.withTransaction {
        val old = TransactionStore(db, previousOwner)
        dao.rows(previousOwner).forEach { dao.insert(seal(old.unseal(it))) }
    }

    // Stable IDs make interrupted migrations safe to repeat before the old file is rewritten.
    suspend fun importLegacy(entries: List<Payment>) = db.withTransaction {
        entries.forEachIndexed { index, old ->
            dao.insert(seal(old.copy(id = "legacy-$index", recordedAt = 0, adjusted = false, receivedAt = -index.toLong())))
        }
    }

    suspend fun add(payment: Payment) = db.withTransaction {
        require(payment.manual && payment.amount != 0L && payment.label.isNotBlank())
        check(dao.insert(seal(payment)) != -1L)
    }

    suspend fun edit(payment: Payment) = db.withTransaction {
        val prior = unseal(checkNotNull(dao.row(owner, payment.id)))
        require(payment.amount != 0L && payment.label.isNotBlank())
        val replacement = if (prior.manual) prior.copy(date = payment.date, label = payment.label,
            amount = payment.amount, category = payment.category, adjusted = payment.adjusted)
            else prior.copy(category = payment.category)
        check(dao.update(seal(replacement)) == 1)
    }

    suspend fun applyMerchantCategories(updates: Map<String, Category>): Int = db.withTransaction {
        if (updates.isEmpty()) return@withTransaction 0
        val normalized = updates.mapKeys { MerchantMemory.normalizeKey(it.key) }
        var count = 0
        dao.rows(owner).forEach { stored ->
            val p = unseal(stored)
            if (!p.credit && p.category == Category.Other) {
                val target = normalized[MerchantMemory.normalizeKey(p.label)]
                if (target != null && target != Category.Other && target != Category.Income) {
                    if (dao.update(seal(p.copy(category = target))) == 1) count++
                }
            }
        }
        count
    }

    suspend fun seedDemo(entries: List<Payment>) = db.withTransaction {
        entries.forEach { dao.insert(seal(it)) }
    }

    suspend fun remove(id: String) = db.withTransaction {
        val prior = unseal(checkNotNull(dao.row(owner, id)))
        require(prior.manual)
        check(dao.delete(owner, id) == 1)
    }

    suspend fun importStatement(entries: List<Payment>): Int = db.withTransaction {
        var added = 0
        val cache = mutableMapOf<Long, MutableList<Payment>>()
        for (event in entries) {
            require(!event.manual && event.amount != 0L && event.label.isNotBlank())
            val candidates = cache.getOrPut(event.amount) {
                dao.candidates(owner, tag(event)).map(::unseal).toMutableList()
            }
            val match = matchAlert(candidates, event)
            if (match.row == null) {
                val saved = event.copy(review = emptySet())
                if (dao.insert(seal(saved)) != -1L) {
                    candidates.add(saved)
                    added++
                }
            } else {
                merge(match.row, event)
            }
        }
        added
    }

    // Serialize matching and insert on Room's transaction executor, even across concurrent callbacks.
    suspend fun ingest(event: Payment) = db.withTransaction {
        require(!event.manual)
        val match = matchAlert(dao.candidates(owner, tag(event)).map(::unseal), event)
        val old = match.row
        if (old == null) {
            val inserted = dao.insert(seal(event.copy(review = match.review)))
            when {
                inserted == -1L -> "Already stored"
                match.review.isNotEmpty() -> "Saved for duplicate review"
                else -> "Inserted in Room"
            }
        } else {
            merge(old, event)
            "Matched existing record"
        }
    }

    suspend fun resolve(id: String, target: String?) = db.withTransaction {
        val event = unseal(checkNotNull(dao.row(owner, id)))
        require(event.review.isNotEmpty())
        if (target == null) dao.update(seal(event.copy(review = emptySet())))
        else {
            require(target in event.review)
            merge(unseal(checkNotNull(dao.row(owner, target))), event)
            dao.delete(owner, id)
        }
        Unit
    }

    private suspend fun merge(old: Payment, event: Payment) {
            val enrich = old.genericLabel && !event.genericLabel
            val merged = old.copy(
                label = if (enrich) event.label else old.label,
                category = if (event.category == Category.Contacts || (enrich && old.category in listOf(Category.Other, Category.Income))) event.category else old.category,
                bankName = old.bankName ?: event.bankName, account = old.account ?: event.account,
                parsedTime = event.parsedTime ?: old.parsedTime,
                notificationIds = old.notificationIds + event.notificationIds,
                reference = old.reference ?: event.reference,
                evidence = old.evidence + event.evidence
            )
            if (merged != old) dao.update(seal(merged))
    }
}
