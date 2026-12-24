package com.example.arthva

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

// Explicit integration check against the configured project. Never signs up or sends mail.
class AuthNetworkTest {
    @Test fun rejectedCredentials() = runBlocking {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveAuth") == "true")
        val auth = SupabaseAuth(InstrumentationRegistry.getInstrumentation().targetContext)
        val error = runCatching {
            auth.login("${UUID.randomUUID()}@example.invalid", UUID.randomUUID().toString())
        }.exceptionOrNull()
        assertEquals("invalid_credentials", (error as? AuthError)?.code)
    }
}
