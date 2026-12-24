package com.example.arthva

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arthva.ui.theme.*

@Composable
fun WelcomeScreen(open: (Page) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var toast by remember { mutableStateOf<Toast?>(null) }
    val preview: (Int) -> Unit = { id ->
        toast?.cancel()
        val message = resources.getString(R.string.unavailable, resources.getString(id))
        toast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, 480.dp)
        val scale = minOf(width / 393.dp, maxHeight / 790.dp).coerceIn(.78f, 1.12f)
        val artHeight = minOf(width * .833f, maxHeight * .414f)
        val inset = width * .064f
        Column(
            Modifier.width(width).verticalScroll(rememberScrollState())
                .heightIn(min = minOf(maxHeight, 930.dp)),
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            Spacer(Modifier.height(15.dp * scale))
            Wordmark(Modifier.padding(start = inset).width(93.dp * scale))
            Spacer(Modifier.height(12.dp * scale))
            Image(painterResource(R.drawable.welcome_art), null,
                Modifier.fillMaxWidth().height(artHeight))
            Column(Modifier.padding(horizontal = inset)) {
                Text(stringResource(R.string.headline), fontSize = (41.5f * scale).sp,
                    lineHeight = (42 * scale).sp, letterSpacing = (-1.6f * scale).sp,
                    fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp * scale))
                Text(stringResource(R.string.subtitle), color = Muted,
                    fontSize = (16.6f * scale).sp, lineHeight = (22 * scale).sp,
                    letterSpacing = (-.25).sp)
            }
            Spacer(Modifier.height(28.dp * scale))
            Column(Modifier.padding(horizontal = width * .044f),
                horizontalAlignment = Alignment.CenterHorizontally) {
                ContinueButton(R.string.google, R.drawable.google, false, scale, preview)
                Row(Modifier.heightIn(min = 50.dp * scale), verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f), color = Outline, thickness = .8.dp)
                    Text(stringResource(R.string.or_label), Modifier.padding(horizontal = 18.dp),
                        color = Muted, fontSize = 16.sp)
                    HorizontalDivider(Modifier.weight(1f), color = Outline, thickness = .8.dp)
                }
                ContinueButton(R.string.email, R.drawable.mail, true, scale) { open(Page.Register) }
                Spacer(Modifier.height(8.dp * scale))
                FlowRow(horizontalArrangement = Arrangement.Center,
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.account), fontSize = 16.sp)
                    Link(R.string.login, { open(Page.Login) }, emphasized = true)
                }
                FlowRow(horizontalArrangement = Arrangement.Center,
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Link(R.string.terms, preview)
                    Text("•", color = Muted, fontSize = 10.sp)
                    Link(R.string.privacy, preview)
                }
            }
        }
    }
}

@Composable
private fun Link(label: Int, onClick: (Int) -> Unit, emphasized: Boolean = false) {
    Box(Modifier.clickable(role = Role.Button) { onClick(label) }
        .heightIn(min = 48.dp).padding(horizontal = if (emphasized) 5.dp else 9.dp),
        contentAlignment = Alignment.Center) {
        Text(stringResource(label), color = if (emphasized) Emerald else Muted,
            fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal,
            fontSize = if (emphasized) 16.sp else 12.5.sp)
    }
}

@Composable
private fun ContinueButton(label: Int, icon: Int, filled: Boolean, scale: Float, onClick: (Int) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val zoom by animateFloatAsState(if (pressed) .978f else 1f, label = "Press")
    Surface(
        onClick = { onClick(label) },
        modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = zoom; scaleY = zoom },
        shape = RoundedCornerShape(14.dp),
        color = if (filled) Emerald else Color.White,
        contentColor = if (filled) Color.White else Color.Black,
        border = if (filled) null else BorderStroke(.9.dp, Outline),
        interactionSource = interaction
    ) {
        Row(Modifier.heightIn(min = maxOf(48.dp, 50.dp * scale)).padding(10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(icon), null, Modifier.size(24.dp))
            Spacer(Modifier.width(13.dp))
            Text(stringResource(label), fontFamily = GoogleSans, fontWeight = FontWeight.Normal,
                fontSize = 18.sp, letterSpacing = (-.2).sp)
        }
    }
}



