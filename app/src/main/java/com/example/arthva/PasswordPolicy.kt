package com.example.arthva

internal object PasswordPolicy {
    const val hint = "Use 8 or more characters with uppercase and lowercase letters, a number and a symbol."
    fun checks(value: String) = listOf(
        "8+ characters" to (value.codePointCount(0, value.length) >= 8),
        "Uppercase" to value.any { it in 'A'..'Z' },
        "Lowercase" to value.any { it in 'a'..'z' },
        "Number" to value.any { it in '0'..'9' },
        "Symbol" to value.any { it in '!'..'~' && !it.isLetterOrDigit() }
    )
    fun accepts(value: String) = checks(value).all { it.second }
}
