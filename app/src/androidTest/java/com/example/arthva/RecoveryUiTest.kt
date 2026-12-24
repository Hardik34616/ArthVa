package com.example.arthva

import androidx.compose.ui.test.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.arthva.ui.theme.ArthvaTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RecoveryUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun forgotUsesEnteredAddressWithoutRequiringPassword() {
        var address: String? = null
        compose.setContent {
            ArthvaTheme { EmailScreen(Page.Login, {}, {}, { address = it }) { _, _, _ -> fail() } }
        }
        compose.onNodeWithContentDescription("Email address").performTextInput("someone@example.invalid")
        compose.onNodeWithText("Forgot password?").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("someone@example.invalid", address) }
    }

    @Test fun registrationRequiresEveryClass() {
        var submitted = false
        compose.setContent {
            ArthvaTheme { EmailScreen(Page.Register, {}, {}, {}) { _, _, _ -> submitted = true } }
        }
        compose.onNodeWithContentDescription("Full name").performTextInput("Test User")
        compose.onNodeWithContentDescription("Email address").performTextInput("someone@example.invalid")
        val password = compose.onNodeWithContentDescription("Password")
        password.performTextInput("Abcdef12")
        compose.onNodeWithText("Create account").performScrollTo().performClick()
        compose.runOnIdle { assertFalse(submitted) }
        password.performTextReplacement("Abcdef12!")
        compose.onNodeWithText("Create account").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(submitted) }
    }

    @Test fun codeBoxesSupportFullCodeEntryAndCorrection() {
        val value = mutableStateOf("")
        compose.setContent { ArthvaTheme { CodeBoxes(value.value, { value.value = it }, null) {} } }
        val field = compose.onNodeWithContentDescription("Email code")
        field.performTextInput("0 12-345")
        compose.runOnIdle { assertEquals("012345", value.value) }
        field.performTextInput("7")
        compose.runOnIdle { assertEquals(6, value.value.length) }
        field.performTextClearance()
        field.performTextInput("12")
        field.performTextInput("3")
        compose.runOnIdle { assertEquals("123", value.value) }
    }
}
