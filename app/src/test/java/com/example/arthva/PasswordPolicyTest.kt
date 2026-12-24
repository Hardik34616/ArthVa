package com.example.arthva

import org.junit.Assert.*
import org.junit.Test

class PasswordPolicyTest {
    @Test fun rejectsMissingClassesAndShortPasswords() {
        listOf("Abcd1!x", "abcdef1!", "ABCDEF1!", "Abcdefg!", "Abcdef12", "Abcdef1 ", "Abcdef1🙂")
            .forEach { assertFalse(PasswordPolicy.accepts(it)) }
    }

    @Test fun acceptsAllRequiredClassesAtEightCharacters() {
        for (symbol in "!@#_+~.") assertTrue(PasswordPolicy.accepts("Abcdef1$symbol"))
    }
}
