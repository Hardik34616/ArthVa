package com.example.arthva

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AuthTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun unconfirmedResponseCannotBecomeASession() {
        val response = JSONObject().put("user", JSONObject().put("email_confirmed_at", JSONObject.NULL))
        val error = runCatching { AuthSession.verified(response) }.exceptionOrNull()
        assertEquals("email_not_confirmed", (error as AuthError).code)
    }

    @Test fun localProfilesUseUidAcrossRestarts() = runBlocking {
        val ids = List(2) { UUID.randomUUID().toString() }
        val db = Room.inMemoryDatabaseBuilder(context, TransactionDatabase::class.java).build()
        try {
            val email = "same@example.invalid"
            suspend fun open(id: String) = ProfileRepository(context, id, email)
                .open("New", TransactionStore(db, id), null)
            assertEquals(Stage.Occupation, open(ids[0]).resumeAt)
            ProfileRepository(context, ids[0], email).save(FinancialProfile("Returning", resumeAt = Stage.Dashboard))
            assertTrue(open(ids[0]).completed)
            assertFalse(open(ids[1]).completed)
            assertEquals("New", open(ids[1]).name)
        } finally {
            db.close()
            ids.forEach { PrivateFile(context, "profile-v2-$it").delete() }
        }
    }
}
