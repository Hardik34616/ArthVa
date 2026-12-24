package com.example.arthva

import android.util.Patterns
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.example.arthva.ui.theme.*

private val Ink = Color(0xFF16221D)
private val Accent = Color(0xFF00734F)
private val Line = Color(0xFFD7DEDA)
private val ErrorRed = Color(0xFFAB3434)

@Composable
fun EmailScreen(page: Page, back: () -> Unit, open: (Page) -> Unit, forgot: (String) -> Unit, onValid: (String, String, String?) -> Unit) {
    val register = page == Page.Register
    val action = if (register) "Create account" else "Log in"
    val focus = LocalFocusManager.current
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }

    val nameError = register && name.isBlank()
    val emailError = !Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val passwordError = if (register) !PasswordPolicy.accepts(password) else password.isEmpty()
    val submit = {
        focus.clearFocus()
        submitted = true
        if (!nameError && !emailError && !passwordError) onValid(email, password, name.takeIf { register })
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val gap = ((maxHeight - 550.dp) / 10).coerceIn(10.dp, 28.dp)
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(horizontal = 23.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                IconButton(back, Modifier.align(Alignment.CenterStart)) {
                    Box(Modifier.size(40.dp).background(Color(0xFFF3F6F4), CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.arrow), "Back", Modifier.rotate(180f).size(22.dp))
                    }
                }
                Wordmark(Modifier.width(78.dp))
            }
            Spacer(Modifier.height(if (register) gap else gap * 2))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(buildAnnotatedString {
                        append(if (register) "Let’s get\n" else "Welcome\n")
                        withStyle(SpanStyle(color = Accent)) { append(if (register) "started." else "back.") }
                    }, color = Ink, fontSize = 42.sp, lineHeight = 45.sp,
                        letterSpacing = (-1.6).sp, modifier = Modifier.semantics { heading() })
                    Spacer(Modifier.height(10.dp))
                    Text(if (register) "Create your account for a clearer view of your money." else
                        "Enter your details to log in to ArthVa.", color = Muted, fontSize = 16.sp, lineHeight = 22.sp)
                }
                Image(painterResource(R.drawable.arthu_mail), null,
                    Modifier.fillMaxWidth(.39f).aspectRatio(342f / 450))
            }
            Spacer(Modifier.height(gap + 6.dp))
            if (register) {
                Entry("Full name", "Your full name", R.drawable.person, name, { name = it },
                    issue = if (submitted && nameError) "Enter your name." else null)
                Spacer(Modifier.height(gap))
            }
            Entry("Email address", "you@example.com", R.drawable.mail, email, { email = it },
                KeyboardType.Email, if (submitted && emailError) "Enter a valid email address." else null)
            Spacer(Modifier.height(gap))
            Entry("Password", if (register) "Create a password" else "Your password",
                R.drawable.lock, password, { password = it }, KeyboardType.Password,
                if (submitted && passwordError) {
                    if (register) "Complete the requirements below." else "Enter your password."
                } else null, submit)
            if (!register) {
                TextButton({ focus.clearFocus(); forgot(email) }, Modifier.align(Alignment.End)) {
                    Text("Forgot password?", fontFamily = GoogleSans, color = Accent)
                }
            }
            if (register) PasswordChecklist(password, submitted)
            Spacer(Modifier.height(gap + 9.dp))
            Surface(onClick = submit, color = Emerald, contentColor = Color.White,
                shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(action, Modifier.weight(1f), fontSize = 18.sp)
                    Icon(painterResource(R.drawable.arrow), null)
                }
            }
            Spacer(Modifier.height(gap / 2))
            FlowRow(horizontalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
                Text(if (register) "Already have an account?" else "New to ArthVa?", fontSize = 15.sp, color = Muted)
                Box(Modifier.clickable(role = Role.Button) {
                    focus.clearFocus()
                    open(if (register) Page.Login else Page.Register)
                }.heightIn(min = 48.dp).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Text(if (register) "Log in" else "Create account", color = Accent, fontSize = 16.sp)
                }
            }
            Spacer(Modifier.height(gap))
        }
    }

}

@Composable
private fun PasswordChecklist(password: String, submitted: Boolean) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PasswordPolicy.checks(password).forEach { (label, met) ->
            val tint = if (met) Accent else if (submitted) ErrorRed else Muted
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {
                stateDescription = if (met) "Met" else "Required"
            }) {
                Box(Modifier.size(15.dp).background(if (met) Accent else Color.Transparent, CircleShape)
                    .border(1.dp, if (met || submitted) tint else Outline, CircleShape), contentAlignment = Alignment.Center) {
                    if (met) Icon(painterResource(R.drawable.check), null, Modifier.size(13.dp), Color.White)
                }
                Text(label, Modifier.padding(start = 5.dp), color = tint, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Entry(
    title: String, hint: String, icon: Int, value: String, update: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text, issue: String? = null, done: (() -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val secret = type == KeyboardType.Password
    var visible by remember { mutableStateOf(false) }
    val border by animateColorAsState(when {
        issue != null -> ErrorRed
        focused -> Accent
        else -> Line
    }, label = "Field focus")
    val shape = RoundedCornerShape(15.dp)
    Column(Modifier.fillMaxWidth()) {
        Text(title, fontSize = 15.sp, color = Ink)
        Spacer(Modifier.height(8.dp))
        BasicTextField(
            value, update, singleLine = true, interactionSource = interaction,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = title
                if (issue != null) error(issue)
            }.background(if (focused) Color(0xFFF7FCF9) else Color.White, shape)
                .border(if (focused) 1.4.dp else 1.dp, border, shape),
            textStyle = TextStyle(fontFamily = GoogleSans, fontSize = 16.sp, color = Ink),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(
                capitalization = if (type == KeyboardType.Text) KeyboardCapitalization.Words else KeyboardCapitalization.None,
                keyboardType = type, imeAction = if (done != null) ImeAction.Done else ImeAction.Next
            ),
            keyboardActions = KeyboardActions(onDone = { done?.invoke() }),
            visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { input ->
                Row(Modifier.heightIn(min = 57.dp).padding(start = 16.dp, end = if (secret) 4.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(icon), null, Modifier.size(20.dp), if (focused) Accent else Muted)
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(hint, color = Color(0xFF747D79), fontSize = 16.sp)
                        input()
                    }
                    if (secret) IconButton({ visible = !visible }) {
                        Icon(painterResource(if (visible) R.drawable.eye_off else R.drawable.eye),
                            if (visible) "Hide password" else "Show password", Modifier.size(21.dp), Muted)
                    }
                }
            }
        )
        if (issue != null) Text(issue, Modifier.padding(top = 5.dp).semantics {
            liveRegion = LiveRegionMode.Polite
        }, color = ErrorRed, fontSize = 13.sp)
    }
}

// Keep one editable value for accessibility, keyboard deletion and pasting a whole code.
@Composable
internal fun CodeBoxes(value: String, update: (String) -> Unit, issue: String?, done: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(13.dp)
    BasicTextField(
        value = TextFieldValue(value, TextRange(value.length)),
        onValueChange = { input ->
            val digits = input.text.filter { it in '0'..'9' }
            if (digits.length <= 6 && digits != value) update(digits)
        },
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "Email code"
            stateDescription = "${value.length} of 6 digits"
            if (issue != null) error(issue)
        },
        singleLine = true,
        interactionSource = interaction,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { done() }),
        decorationBox = { input ->
            Box(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(6) { index ->
                        val active = focused && index == value.length
                        val border by animateColorAsState(when {
                            issue != null && index >= value.length -> ErrorRed
                            active -> Accent
                            index < value.length -> Color(0xFFA7CFBF)
                            else -> Line
                        }, label = "Code digit")
                        Box(Modifier.weight(1f).heightIn(min = 56.dp)
                            .background(if (active) Color(0xFFF1FAF6) else Color.White, shape)
                            .border(if (active) 1.6.dp else 1.dp, border, shape),
                            contentAlignment = Alignment.Center) {
                            if (active) Box(Modifier.width(2.dp).height(23.dp).background(Accent))
                            else Text(value.getOrNull(index)?.toString().orEmpty(), fontFamily = GoogleSans,
                                fontSize = 24.sp, color = Ink)
                        }
                    }
                }
                Box(Modifier.matchParentSize().alpha(0f), contentAlignment = Alignment.CenterStart) { input() }
            }
        }
    )
    if (issue != null) Text(issue, Modifier.padding(top = 6.dp), color = ErrorRed, fontSize = 13.sp)
}

@Composable
internal fun AccountStep(model: ProfileViewModel) {
    val step = model.step
    val code = step == AuthStep.SignupCode || step == AuthStep.RecoveryCode
    val focus = LocalFocusManager.current
    var value by remember(step, model.resendAt) {
        mutableStateOf(if (step == AuthStep.Forgot) model.address else "")
    }
    var confirmation by remember(step) { mutableStateOf("") }
    var submitted by remember(step, model.resendAt) { mutableStateOf(false) }
    var remaining by remember(model.resendAt) { mutableLongStateOf(0L) }
    LaunchedEffect(step, model.resendAt) {
        if (code) do {
            remaining = ((model.resendAt - android.os.SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)
            if (remaining > 0) kotlinx.coroutines.delay(500)
        } while (remaining > 0)
    }
    val (title, copy, action) = when (step) {
        AuthStep.SignupCode, AuthStep.RecoveryCode -> Triple("Check your email",
            "Enter the six-digit " + (if (step == AuthStep.SignupCode) "verification" else "reset") +
                " code sent to " + model.address + ".", "Verify code")
        AuthStep.Forgot -> Triple("Forgot password?", "Enter your account email to request a six-digit reset code.", "Send reset code")
        AuthStep.Reset -> Triple("New password", "Choose a password you haven’t used before.", "Update password")
        AuthStep.Unlock -> Triple("Bring your data over", "Enter your previous device profile password to bring your ArthVa transactions and settings into this account.", "Unlock profile")
        AuthStep.Changed -> Triple("Password updated", "You can now log in with your new password.", "Back to login")
        AuthStep.Retry -> Triple("Resume your session", "Check your connection and try again, or sign out on this device.", "Try again")
        AuthStep.Base -> return
    }
    val issue = when {
        code && value.length != 6 -> "Enter all six digits."
        step == AuthStep.Forgot && !Patterns.EMAIL_ADDRESS.matcher(value.trim()).matches() -> "Enter a valid email."
        step == AuthStep.Reset && !PasswordPolicy.accepts(value) -> "Complete the requirements below."
        step == AuthStep.Unlock && value.isBlank() -> "Enter your previous password."
        else -> null
    }
    val mismatch = step == AuthStep.Reset && confirmation != value
    val submit: () -> Unit = {
        focus.clearFocus()
        submitted = true
        if (issue == null && !mismatch && !model.busy) when (step) {
            AuthStep.Forgot -> model.recover(value)
            AuthStep.SignupCode, AuthStep.RecoveryCode -> model.verify(value)
            AuthStep.Reset -> model.resetPassword(value)
            AuthStep.Unlock -> model.unlock(value)
            AuthStep.Retry -> model.restore()
            else -> model.cancelAuth()
        }
    }
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 23.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                IconButton(model::cancelAuth, Modifier.align(Alignment.CenterStart)) {
                    Icon(painterResource(R.drawable.arrow), "Back", Modifier.rotate(180f).size(22.dp))
                }
                Wordmark(Modifier.width(78.dp))
            }
            Spacer(Modifier.height(24.dp))
            Image(painterResource(if (code || step == AuthStep.Forgot) R.drawable.arthu_mail else R.drawable.arthu_shield),
                null, Modifier.height(158.dp))
            Spacer(Modifier.height(20.dp))
            Text(title, color = Emerald, fontSize = 29.sp, letterSpacing = (-.7).sp, modifier = Modifier.semantics { heading() })
            Text(copy, Modifier.padding(vertical = 16.dp), color = Muted, fontSize = 16.sp, lineHeight = 23.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            when {
                code -> CodeBoxes(value, { value = it }, if (submitted) issue else null, submit)
                step == AuthStep.Forgot -> Entry("Email address", "you@example.com", R.drawable.mail,
                    value, { value = it }, KeyboardType.Email, if (submitted) issue else null, submit)
                step == AuthStep.Reset || step == AuthStep.Unlock -> {
                    Entry(if (step == AuthStep.Reset) "New password" else "Previous local password",
                        "Password", R.drawable.lock, value, { value = it }, KeyboardType.Password,
                        if (submitted) issue else null, if (step == AuthStep.Unlock) submit else null)
                    if (step == AuthStep.Reset) {
                        PasswordChecklist(value, submitted)
                        Spacer(Modifier.height(16.dp))
                        Entry("Confirm password", "Repeat password", R.drawable.lock, confirmation,
                            { confirmation = it }, KeyboardType.Password,
                            if (submitted && mismatch) "Passwords don’t match." else null, submit)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Surface(onClick = submit, enabled = !model.busy, color = Emerald, contentColor = Color.White,
                shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(action, Modifier.weight(1f), fontSize = 18.sp)
                    Icon(painterResource(R.drawable.arrow), null)
                }
            }
            if (code) TextButton(model::resend, enabled = !model.busy && remaining == 0L) {
                Text(if (remaining > 0) "Resend code in ${remaining}s" else "Resend code", fontFamily = GoogleSans)
            }
            if (step == AuthStep.Retry) TextButton(model::cancelAuth) { Text("Sign out") }
            if (step == AuthStep.Unlock) {
                var confirm by remember { mutableStateOf(false) }
                TextButton({ confirm = true }) { Text("Start with an empty profile") }
                if (confirm) AlertDialog({ confirm = false }, containerColor = Color.White,
                    text = { Text("Your previous data will stay encrypted on this device. This account will skip the import permanently.") },
                    confirmButton = { TextButton({ confirm = false; model.unlock(null) }) { Text("Start fresh") } },
                    dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
            }
        }
    }
}
