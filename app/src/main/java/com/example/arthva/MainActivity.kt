package com.example.arthva

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.example.arthva.ui.theme.ArthvaTheme

class MainActivity : ComponentActivity() {
    private val session by viewModels<ProfileViewModel>()
    private val model by viewModels<LaunchViewModel>()

    override fun onResume() {
        super.onResume()
        CaptureRoute.reconnect(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // ArthVa keeps a light background even when Android uses dark mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        setContent {
            ArthvaTheme {
                Surface(Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = model.welcome && !session.restoring,
                        modifier = Modifier.safeDrawingPadding(),
                        transitionSpec = {
                            (fadeIn(tween(400, 170)) + slideInVertically(tween(460, 130)) { it / 24 })
                                .togetherWith(fadeOut(tween(220)) + scaleOut(tween(240), .96f))
                        }, label = "Welcome"
                    ) { welcome ->
                        if (welcome && session.profile != null) {
                            LaunchedEffect(Unit) { model.open(Page.Login) }
                            ProfileFlow(session)
                        } else if (welcome) {
                            BackHandler(session.busy || session.step != AuthStep.Base || model.page != Page.Welcome) {
                                if (!session.busy) {
                                    if (session.step != AuthStep.Base) session.cancelAuth() else model.back()
                                }
                            }
                            if (session.step != AuthStep.Base) {
                                AccountStep(session)
                            } else {
                                AnimatedContent(model.page, transitionSpec = {
                                    val direction = if (targetState == Page.Welcome) -1 else 1
                                    (fadeIn(tween(270)) + slideInHorizontally(tween(330)) { direction * it / 6 })
                                        .togetherWith(fadeOut(tween(160)))
                                }, label = "Email navigation") { page ->
                                    when (page) {
                                        Page.Welcome -> WelcomeScreen(model::open)
                                        else -> EmailScreen(page, { if (!session.busy) model.back() }, { if (!session.busy) model.open(it) }, session::forgot, session::authenticate)
                                    }
                                }
                            }
                        } else Splash(model::finishSplash)
                    }
                    SessionFeedback(session)
                }
            }
        }
    }
}

enum class Page { Welcome, Register, Login }

class LaunchViewModel : ViewModel() {
    var page by mutableStateOf(Page.Welcome)
        private set

    fun open(destination: Page) { page = destination }
    fun back() = open(Page.Welcome)

    var welcome by mutableStateOf(false)
        private set

    fun finishSplash() { welcome = true }
}

@Composable
fun Wordmark(modifier: Modifier) {
    Image(painterResource(R.drawable.wordmark), stringResource(R.string.app_name),
        modifier.aspectRatio(201f / 54))
}

@Composable
private fun Splash(onFinished: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(1450, easing = LinearEasing))
        onFinished()
    }
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.mascot), null,
            Modifier.widthIn(max = 380.dp).fillMaxWidth(.46f).aspectRatio(1f).graphicsLayer {
                    val t = (progress.value * 2.4f).coerceAtMost(1f)
                    val scale = .84f + .16f * FastOutSlowInEasing.transform(t)
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - t) * 22.dp.toPx()
                })
        Spacer(Modifier.height(15.dp))
        Wordmark(Modifier.width(116.dp).graphicsLayer {
            alpha = ((progress.value - .17f) * 3.6f).coerceIn(0f, 1f)
            translationY = (1f - alpha) * 12.dp.toPx()
        })
    }
}
