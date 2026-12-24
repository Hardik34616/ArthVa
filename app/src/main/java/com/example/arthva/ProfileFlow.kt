package com.example.arthva

import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.arthva.ui.theme.*
import kotlinx.coroutines.delay

internal val AccentGreen = Color(0xFF00734F)
internal val Hairline = Color(0xFFD7DEDA)
internal val Leaf = Color(0xFFEDF9F2)
internal val DarkInk = Color(0xFF16221D)
internal val Danger = Color(0xFFAB3434)

@Composable
fun SessionFeedback(model: ProfileViewModel) {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(model.busy) {
        show = false
        if (model.busy) { delay(240); show = true }
    }
    if (show && model.busy) Dialog({}, DialogProperties(false, false)) {
        Surface(shape = CircleShape) { CircularProgressIndicator(Modifier.padding(20.dp).size(30.dp)) }
    }
    model.error?.let {
        AlertDialog(onDismissRequest = model::clearError, containerColor = Color.White,
            text = { Text(it, fontFamily = GoogleSans, fontSize = 16.sp) },
            confirmButton = { TextButton(onClick = model::clearError) { Text("OK") } })
    }
}

@Composable
fun ProfileFlow(model: ProfileViewModel) {
    val base = model.profile ?: return
    val payments by model.transactions.collectAsStateWithLifecycle()
    val saved = remember(base, payments) { base.withLedger(payments) }
    val account = model.owner
    val focus = LocalFocusManager.current
    BackHandler(model.stage != Stage.Dashboard) { model.back() }
    AnimatedContent(model.stage, transitionSpec = {
        val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
        (fadeIn(tween(260, 70)) + slideInHorizontally(tween(340)) { direction * it / 7 })
            .togetherWith(fadeOut(tween(150)))
    }, label = "Profile navigation") { stage ->
        if (stage == Stage.Dashboard) {
            Dashboard(saved, model)
            return@AnimatedContent
        }
        val profile = remember(stage) { saved }
        val edit = profile.completed
        val save: (FinancialProfile) -> Unit = {
            focus.clearFocus()
            if (stage == model.stage && model.profile != null) model.advance(it, profile.balance)
        }
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val height = minOf(maxHeight, 980.dp)
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).heightIn(min = height)
                .padding(horizontal = 23.dp).padding(top = 8.dp, bottom = 16.dp)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {

                    IconButton({ model.back() }, Modifier.align(Alignment.CenterStart)) {
                        Box(Modifier.size(40.dp).background(Color(0xFFF3F6F4), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.arrow), "Back", Modifier.rotate(180f).size(22.dp))
                        }
                    }

                    Wordmark(Modifier.width(78.dp))
                }
                if (!edit) Progress(stage.ordinal + 1)
                Spacer(Modifier.height(((height - 690.dp) / 6).coerceIn(14.dp, 42.dp)))
                when (stage) {
                    Stage.Occupation -> OccupationStep(profile, save)
                    Stage.Money -> MoneyStep(profile, save)
                    Stage.Goals -> GoalsStep(profile, save)
                    Stage.Tracking -> {
                        Intro("Enable smart", "tracking", R.drawable.arthu_shield)
                        Tracking(account)
                        Actions(if (edit) "Done" else "Continue",
                            skip = if (!edit) ({ save(profile) }) else null) { save(profile) }
                    }
                    Stage.Ready -> Completion(profile, save)
                    Stage.Dashboard -> Unit
                    Stage.Profile -> ProfileDetails(profile, model)
                    Stage.Intelligence -> ArthuIntelligenceScreen(model)
                }
            }
        }
    }
}

@Composable
private fun Progress(step: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$step of 5", color = Emerald, fontSize = 13.sp)
        Spacer(Modifier.width(14.dp))
        repeat(5) { index ->
            val color by animateColorAsState(if (index < step) AccentGreen else Color(0xFFE1EFE7))
            Spacer(Modifier.weight(1f).padding(horizontal = 2.dp).height(5.dp).background(color, CircleShape))
        }
    }
}

@Composable
internal fun Intro(first: String, second: String, icon: Int, caption: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(buildAnnotatedString {
                append(first + "\n")
                withStyle(SpanStyle(color = AccentGreen)) { append(second) }
            }, Modifier.semantics { heading() }, fontSize = 31.sp, lineHeight = 34.sp,
                letterSpacing = (-1.1).sp, color = DarkInk)
            caption?.let { Note(it) }
        }
        Image(painterResource(icon), null, Modifier.fillMaxWidth(.34f).heightIn(max = 170.dp).aspectRatio(.79f))
    }
    Spacer(Modifier.height(26.dp))
}

@Composable
internal fun Note(text: String, error: Boolean = false) {
    Text(text, Modifier.padding(top = 7.dp).semantics {
        if (error) liveRegion = LiveRegionMode.Polite
    }, fontSize = 14.sp, lineHeight = 19.sp, color = if (error) Danger else Muted)
}

@Composable
internal fun ColumnScope.Actions(label: String, enabled: Boolean = true, skip: (() -> Unit)? = null, click: () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Spacer(Modifier.weight(1f))
    val fill by animateColorAsState(if (enabled) Emerald else Color(0xFFE4EDE8))
    Surface(onClick = click, enabled = enabled, color = fill,
        contentColor = if (enabled) Color.White else Color(0xFF52655B), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 18.sp)
            Icon(painterResource(R.drawable.arrow), null)
        }
    }
    if (skip != null) {
        TextButton(skip, Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
            Text("Skip for now", fontFamily = GoogleSans, fontSize = 15.sp)
        }
    }
}

@Composable
private fun ColumnScope.Completion(profile: FinancialProfile, save: (FinancialProfile) -> Unit) {
    val pop = remember { Animatable(.78f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(.57f, 160f)) }
    Spacer(Modifier.weight(1f))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.arthu_cheer), "Arthu celebrating",
            Modifier.fillMaxWidth(.85f).aspectRatio(1f).graphicsLayer { scaleX = pop.value; scaleY = pop.value })
        Spacer(Modifier.height(20.dp))
        Text("You’re all set!", fontSize = 34.sp, color = DarkInk, letterSpacing = (-1).sp)
        Text("Your profile is ready. You can update it anytime from your dashboard.",
            Modifier.padding(horizontal = 24.dp, vertical = 12.dp), textAlign = TextAlign.Center,
            color = Muted, fontSize = 16.sp, lineHeight = 23.sp)
    }
    Actions("Let’s get started") { save(profile) }
}

@Composable
private fun ColumnScope.ProfileDetails(profile: FinancialProfile, model: ProfileViewModel) {
    Intro("Your", "profile", R.drawable.arthu_mail, profile.name)
    listOf(
        Triple(Stage.Occupation, "Occupation", profile.occupation.orEmpty()),
        Triple(Stage.Money, "Financial starting point", "Income, balance, expenses and EMIs"),
        Triple(Stage.Goals, "Financial goals", profile.goals.joinToString { it.title }),
        Triple(Stage.Tracking, "Smart tracking", "Manage device permissions"),
        Triple(
            Stage.Intelligence,
            "ArthVa Intelligence",
            if (model.aiSettings.isReady()) "Cloud AI active · ${model.aiSettings.preferred.shortTitle}"
            else "Groq, Google AI & OpenRouter keys, voice language"
        )
    ).forEach { (destination, title, subtitle) ->
        Row(Modifier.fillMaxWidth().clickable { model.navigate(destination) }.padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, color = DarkInk, fontSize = 17.sp)
                Note(subtitle)
            }
            Icon(painterResource(R.drawable.arrow), "Edit $title", tint = Emerald)
        }
        HorizontalDivider(color = Hairline)
    }
    TextButton(model::logout, Modifier.padding(top = 16.dp)) {
        Text("Log out", fontFamily = GoogleSans, fontSize = 16.sp)
    }
}
