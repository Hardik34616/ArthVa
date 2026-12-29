package com.example.arthva

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arthva.ui.theme.ArthvaTheme
import org.junit.*
import java.util.concurrent.atomic.AtomicInteger

class ProviderCardTest {
    @get:Rule val compose = createComposeRule()

    private fun appears(label: String, deadline: Long = 5000L) {
        compose.waitUntil(deadline) {
            compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun timeoutCanRetryAndEditsInvalidateSuccess() {
        val count = AtomicInteger()
        compose.setContent {
            ArthvaTheme {
                ProviderKeyCard(AiProvider.OpenRouter, "", "", "openrouter/free",
                    onSave = { _, _ -> }, onClear = {}, timeoutMillis = 300L) { _, _, _ ->
                    if (count.incrementAndGet() == 1) Thread.sleep(1600)
                    ProviderTestResult(true, "Connected")
                }
            }
        }
        val key = compose.onNodeWithContentDescription("OpenRouter API key")
        key.performTextInput("test-fixture")
        compose.onNodeWithText("Test").performClick()
        appears("Retry")
        compose.onNodeWithText("Retry").performClick()
        appears("✓ Connected")
        compose.onNodeWithText("Tap Save", substring = true).assertIsDisplayed()
        key.performTextReplacement("changed")
        compose.onNodeWithText("✓ Connected").assertDoesNotExist()
    }

    @Test fun liveSavedOpenRouter() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveProvider") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = SupabaseAuth(app).load()?.uid ?: throw AssumptionViolatedException("No signed-in account")
        val settings = AiSettingsStore.load(app, owner)
        val provider = AiProvider.OpenRouter
        val key = settings.keyFor(provider)
        Assume.assumeTrue("No saved OpenRouter key", key.isNotBlank())
        compose.setContent {
            ArthvaTheme {
                ProviderKeyCard(provider, key, "••••", settings.modelFor(provider), onSave = { _, _ -> }, onClear = {})
            }
        }
        compose.onNodeWithText("Test").performClick()
        compose.waitUntil(20000) {
            compose.onAllNodesWithText("✓ Connected").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty()) {
            val reason = listOf(
                "Rate limit", "Access denied", "Empty response", "No reply", "Provider timed out",
                "Couldn’t reach", "Provider unavailable", "Check the model", "Couldn’t verify"
            ).firstOrNull { compose.onAllNodesWithText(it, substring = true).fetchSemanticsNodes().isNotEmpty() }
            Assert.fail("OpenRouter check failed: $reason")
        }
        compose.onNodeWithText("✓ Connected").assertIsDisplayed()
        if (settings.modelFor(provider) == provider.defaultModel) {
            compose.onNodeWithText("API key verified", substring = true).assertIsDisplayed()
        }
    }
}
