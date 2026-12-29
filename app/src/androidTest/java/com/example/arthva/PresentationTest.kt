package com.example.arthva

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.arthva.ui.theme.ArthvaTheme
import org.junit.Rule
import org.junit.Test

class PresentationTest {
    @get:Rule val compose = createComposeRule()

    private fun preview(name: String) {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        java.io.File(context.cacheDir, "$name.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun cachedBriefIsReadableWithoutMarkdown() {
        compose.setContent {
            ArthvaTheme {
                Surface {
                    Column(Modifier.padding(18.dp).aiFrame().padding(16.dp)) {
                        Copy("Arthu’s AI brief", 18)
                        Space(16)
                        AiText("• You saved **₹1,250** this month.\n• Groceries rose by 12%.\n• Review your recurring payments.", brief = true)
                    }
                }
            }
        }
        compose.onNodeWithText("Cash flow").assertIsDisplayed()
        compose.onNodeWithText("You saved ₹1,250 this month.").assertIsDisplayed()
        compose.onNodeWithText("This week").assertIsDisplayed()
        preview("brief")
    }

    @Test fun askArthuAcceptsInputAndRendersReply() {
        val engine = FinanceEngine(FinancialProfile("Test", balance = 100000L), java.time.LocalDate.now())
        compose.setContent { ArthvaTheme { Surface { AskArthu(engine) } } }
        compose.onNodeWithContentDescription("Ask Arthu anything").performTextInput("What is my balance?")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.onAllNodesWithText("Offline engine").assertCountEquals(2)
        compose.onNodeWithText("What is my balance?").assertExists()
        preview("ask")
    }
}
