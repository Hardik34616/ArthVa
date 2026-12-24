package com.example.arthva

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.example.arthva.ui.theme.*

private val FinancialProfile.button get() = if (completed) "Save changes" else "Continue"

@Composable
private fun Choice(title: String, icon: Int, checked: Boolean, multi: Boolean, click: () -> Unit) {
    val background by animateColorAsState(if (checked) Leaf else Color.White)
    val border by animateColorAsState(if (checked) AccentGreen else Hairline)
    val size by animateFloatAsState(if (checked) 1f else .88f)
    val shape = RoundedCornerShape(16.dp)
    val indicator = if (multi) RoundedCornerShape(6.dp) else CircleShape
    val input = if (multi) Modifier.toggleable(checked, role = Role.Checkbox) { click() }
        else Modifier.selectable(checked, role = Role.RadioButton, onClick = click)
    Row(Modifier.fillMaxWidth().clip(shape).background(background).border(1.dp, border, shape)
        .then(input).heightIn(min = if (multi) 62.dp else 74.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), Emerald)
        Text(title, Modifier.weight(1f).padding(horizontal = 14.dp), color = DarkInk,
            fontSize = if (multi) 15.5.sp else 17.sp, lineHeight = 21.sp)
        Box(Modifier.size(22.dp).graphicsLayer { scaleX = size; scaleY = size }
            .background(if (checked) AccentGreen else Color.Transparent, indicator)
            .border(1.2.dp, if (checked) AccentGreen else Color(0xFFAAB5B0), indicator),
            contentAlignment = Alignment.Center) {
            if (checked) Icon(painterResource(R.drawable.check), null, Modifier.size(18.dp), Color.White)
        }
    }
}

@Composable
internal fun ColumnScope.OccupationStep(profile: FinancialProfile, save: (FinancialProfile) -> Unit) {
    var job by rememberSaveable { mutableStateOf(profile.job) }
    var other by rememberSaveable { mutableStateOf(profile.customJob) }
    var requestFocus by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Intro("Tell us about", "yourself", R.drawable.arthu_wave, "What do you do?")
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Occupation.entries.forEach {
            Choice(it.title, it.icon, it == job, false) {
                if (it != Occupation.Other) focus.clearFocus()
                requestFocus = it == Occupation.Other
                job = it
            }
        }
    }
    AnimatedVisibility(job == Occupation.Other) {
        val requester = remember { FocusRequester() }
        Column(Modifier.padding(top = 13.dp)) {
            ProfileField("Your occupation", "e.g. Research fellow", other,
                { other = it }, requester = requester, issue = if (other.length > 80) "Use 80 characters or fewer." else null)
        }
        LaunchedEffect(requestFocus) { if (requestFocus) requester.requestFocus() }
    }
    val valid = job != null && (job != Occupation.Other || (other.isNotBlank() && other.length <= 80))
    Actions(profile.button, valid) {
        save(profile.copy(job = job, customJob = if (job == Occupation.Other) other.trim() else ""))
    }
}

@Composable
internal fun ColumnScope.GoalsStep(profile: FinancialProfile, save: (FinancialProfile) -> Unit) {
    var goals by rememberSaveable { mutableStateOf(profile.goals) }
    Intro("What are your", "financial goals?", R.drawable.arthu_goal, "Select all that apply.")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Goal.entries.forEach { goal ->
            Choice(goal.title, goal.icon, goal in goals, true) {
                goals = if (goal in goals) goals - goal else goals + goal
            }
        }
    }
    Actions(profile.button, goals.isNotEmpty()) { save(profile.copy(goals = goals)) }
}

internal fun amountLabels(profile: FinancialProfile) = listOf(
    if (profile.job == Occupation.Student) "Monthly allowance or income" else "Monthly income or allowance",
    "Current available balance", "Monthly expenses, excluding commitments", "Monthly EMIs or recurring commitments"
)

@Composable
internal fun ColumnScope.MoneyStep(profile: FinancialProfile, save: (FinancialProfile) -> Unit) {
    var entries by rememberSaveable { mutableStateOf(profile.amounts.map { it.editableRupees() }) }
    val errors = entries.mapIndexed { index, it ->
        when {
            it.isEmpty() -> null
            index == 1 && it == profile.balance.editableRupees() -> null
            "," in it -> "Use Indian digit grouping, for example 1,25,000."
            it.substringBefore('.').length > 12 -> "Enter up to 12 digits before the decimal point."
            parsePaise(it) == null -> "Enter a non-negative amount with up to 2 decimal places."
            else -> null
        }
    }
    Intro("Your financial", "starting point", R.drawable.arthu_coin,
        "Use estimates or leave amounts blank.")
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        amountLabels(profile).forEachIndexed { index, label ->
            ProfileField(label, "Enter amount", entries[index], { input ->
                entries = entries.toMutableList().apply { set(index, normalizeAmount(input)) }
            }, money = true, last = index == 3, issue = errors[index])
        }
    }
    Actions(profile.button, errors.all { it == null }, skip = if (profile.completed) null else ({ save(profile) })) {
        val amounts = entries.mapIndexed { index, text ->
            if (index == 1 && text == profile.balance.editableRupees()) profile.balance else parsePaise(text)
        }
        save(profile.copy(income = amounts[0], balance = amounts[1], expenses = amounts[2], commitments = amounts[3]))
    }
}

@Composable
private fun ProfileField(
    title: String, hint: String, value: String, change: (String) -> Unit,
    money: Boolean = false, last: Boolean = true, issue: String? = null, requester: FocusRequester? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focus = LocalFocusManager.current
    val edge by animateColorAsState(if (issue != null) Danger else if (focused) AccentGreen else Hairline)
    val shape = RoundedCornerShape(15.dp)
    Column {
        Text(title, fontSize = 15.sp, lineHeight = 19.sp, color = DarkInk)
        Spacer(Modifier.height(7.dp))
        BasicTextField(value, change, Modifier.fillMaxWidth()
            .then(if (requester == null) Modifier else Modifier.focusRequester(requester))
            .semantics {
                contentDescription = title
                if (issue != null) error(issue)
            }.background(if (focused) Color(0xFFF7FCF9) else Color.White, shape)
            .border(if (focused) 1.4.dp else 1.dp, edge, shape),
            interactionSource = interaction, singleLine = true, cursorBrush = SolidColor(AccentGreen),
            textStyle = TextStyle(fontFamily = GoogleSans, color = DarkInk, fontSize = 17.sp),
            keyboardOptions = KeyboardOptions(keyboardType = if (money) KeyboardType.Decimal else KeyboardType.Text,
                imeAction = if (last) ImeAction.Done else ImeAction.Next),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            visualTransformation = if (money && issue == null && !value.startsWith("-")) IndianCurrency else VisualTransformation.None,
            decorationBox = { input ->
                Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (money) Text("₹", Modifier.padding(end = 12.dp), color = Emerald, fontSize = 19.sp)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(hint, color = Muted, fontSize = 16.sp)
                        input()
                    }
                }
            })
        if (issue != null) Note(issue, true)
    }
}
