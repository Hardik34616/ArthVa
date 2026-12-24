package com.example.arthva

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

internal class AuthError(val code: String) : Exception(code)

internal fun authMessage(code: String) = when (code) {
    "invalid_credentials", "invalid_grant" -> "Check your email and password. If you used ArthVa before email verification, create an account with the same email first."
    "user_already_exists", "email_exists" -> "Try logging in or resetting your password."
    "otp_expired", "otp_disabled", "invalid_otp" -> "The code is invalid or expired. Try the latest code."
    "weak_password" -> PasswordPolicy.hint
    "same_password" -> "Choose a different password from the previous one."
    "email_address_invalid", "validation_failed" -> "Check the email address and details you entered."
    "over_request_rate_limit", "over_email_send_rate_limit", "429" -> "Too many attempts. Please wait before trying again."
    "email_not_confirmed" -> "Verify your email before logging in."
    "session_expired", "401", "403" -> "Your session expired. Please sign in again."
    "email_delivery_failed" -> "The email service couldn’t send your code. Contact ArthVa support if this continues."
    "signup_failed" -> "The registration service couldn’t create your account. Please try again later."
    "email_address_not_authorized" -> "This email address isn’t authorized by the email service."
    "signup_disabled" -> "New registrations are currently disabled."
    else -> "ArthVa couldn’t complete this request. Please try again later."
}

internal class AuthSession private constructor(
    val uid: String, val email: String, val name: String, val access: String, val refresh: String, val expires: Long
) {
    fun encode(): ByteArray = JSONObject().put("uid", uid).put("email", email).put("name", name)
        .put("access", access).put("refresh", refresh).put("expires", expires).toString().toByteArray()

    companion object {
        fun verified(json: JSONObject): AuthSession {
            val user = json.getJSONObject("user")
            if (user.isNull("email_confirmed_at") || user.optString("email_confirmed_at").isBlank())
                throw AuthError("email_not_confirmed")
            val email = user.getString("email")
            val name = user.optJSONObject("user_metadata")?.optString("full_name")?.trim()
                ?.takeIf { it.isNotBlank() } ?: email.substringBefore('@')
            return AuthSession(UUID.fromString(user.getString("id")).toString(), email, name,
                json.getString("access_token"), json.getString("refresh_token"),
                json.optLong("expires_at", System.currentTimeMillis() / 1000 + json.getLong("expires_in")))
        }
        fun decode(bytes: ByteArray) = with(JSONObject(bytes.decodeToString())) {
            AuthSession(UUID.fromString(getString("uid")).toString(), getString("email"),
                getString("name"), getString("access"), getString("refresh"), getLong("expires"))
        }
    }
}

// Only authentication requests go over the network. Never attach financial records or log responses.
internal class SupabaseAuth(context: Context) {
    private val file = PrivateFile(context, "auth-session-v1")
    fun load() = if (file.exists()) AuthSession.decode(file.read()) else null
    fun remember(session: AuthSession) = file.write(session.encode())
    fun clear() = file.delete()

    private suspend fun request(path: String, body: JSONObject, bearer: String? = null, method: String = "POST") =
        withContext(Dispatchers.IO) {
            val connection = URL("https://pnrbarpxdgprhaigjmrt.supabase.co/auth/v1/$path").openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = method
                connection.connectTimeout = 12000
                connection.readTimeout = 18000
                connection.useCaches = false
                connection.setRequestProperty("apikey", "sb_publishable_GCpNRabjQnPtZSu_I_xDoA_ue1AHJDA")
                connection.setRequestProperty("Content-Type", "application/json")
                if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val raw = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val response = runCatching { JSONObject(raw) }.getOrNull()
                    if (status >= 500 && path in setOf("signup", "recover", "resend")) {
                        val message = response?.optString("msg").orEmpty()
                        if (message.contains("sending", true) || path != "signup") throw AuthError("email_delivery_failed")
                        throw AuthError("signup_failed")
                    }
                    val code = response?.optString("error_code")
                    throw AuthError(code?.takeIf { it.isNotBlank() } ?: status.toString())
                }
                val raw = connection.inputStream.bufferedReader().use { it.readText() }
                if (raw.isBlank()) JSONObject() else JSONObject(raw)
            } catch (_: IOException) {
                throw AuthError("network")
            } finally { connection.disconnect() }
        }

    private fun address(email: String) = JSONObject().put("email", email)
    suspend fun register(email: String, password: String, name: String) {
        if (!PasswordPolicy.accepts(password)) throw AccountError(PasswordPolicy.hint)
        val result = request("signup", address(email).put("password", password)
            .put("data", JSONObject().put("full_name", name)))
        if (result.has("access_token")) throw AccountError("Email confirmation is disabled on this server.")
    }
    suspend fun login(email: String, password: String) = AuthSession.verified(
        request("token?grant_type=password", address(email).put("password", password)))
    suspend fun send(email: String, recovery: Boolean) {
        if (recovery) request("recover", address(email))
        else request("resend", address(email).put("type", "signup"))
    }
    suspend fun verify(email: String, code: String, recovery: Boolean): AuthSession {
        require(code.matches(Regex("[0-9]{6}")))
        return AuthSession.verified(request("verify", address(email).put("token", code)
            .put("type", if (recovery) "recovery" else "signup")))
    }
    suspend fun refresh(session: AuthSession): AuthSession {
        val result = AuthSession.verified(request("token?grant_type=refresh_token",
            JSONObject().put("refresh_token", session.refresh)))
        if (result.uid != session.uid) throw AuthError("session_expired")
        return result
    }
    suspend fun updatePassword(session: AuthSession, password: String) {
        if (!PasswordPolicy.accepts(password)) throw AccountError(PasswordPolicy.hint)
        request("user", JSONObject().put("password", password), session.access, "PUT")
    }
    suspend fun revoke(session: AuthSession, all: Boolean = false) {
        request(if (all) "logout?scope=global" else "logout?scope=local", JSONObject(), session.access)
    }
}
