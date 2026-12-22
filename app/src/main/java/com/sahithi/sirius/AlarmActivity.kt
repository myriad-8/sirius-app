package com.sahithi.sirius

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen wake-up screen. The alarm only stops when she types "good morning". */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        setContent {
            SiriusAppTheme {
                AlarmScreen(onOpenApp = {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                })
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching { getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, null) }
    }
}

private fun timeNow(): String = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())

@Composable
fun AlarmScreen(onOpenApp: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { SiriusApi(ctx) }
    var text by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    var greeting by remember { mutableStateOf<String?>(null) }
    var clock by remember { mutableStateOf(timeNow()) }
    LaunchedEffect(Unit) {
        while (true) {
            clock = timeNow()
            delay(10_000)
        }
    }

    fun submit() {
        if (!Regex("morning", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            hint = "Type \"good morning\" to stop the alarm."
            return
        }
        WakeManager.markAwake(ctx)                      // stops ringing right away, even offline
        greeting = "Good morning!"
        scope.launch {
            val reply = withContext(Dispatchers.IO) { runCatching { api.chat("good morning") }.getOrNull() }
            greeting = reply ?: "Good morning! I couldn't reach Polaris for your briefing, but you're up, nice!"
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF01030B))) {
        Image(painterResource(R.drawable.login_bg), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(painterResource(R.drawable.constellation_logo), null, Modifier.size(120.dp))
            Spacer(Modifier.height(16.dp))
            Text(clock, color = Ink, fontSize = 56.sp, fontFamily = JostLight, fontWeight = FontWeight.Light)
            Spacer(Modifier.height(8.dp))
            val g = greeting
            if (g == null) {
                Text(
                    "Time to wake up!", color = Ink, fontSize = 22.sp, fontFamily = JostLight,
                    fontWeight = FontWeight.Normal, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(28.dp))
                val shape = RoundedCornerShape(24.dp)
                Box(
                    Modifier.fillMaxWidth().background(Color(0xA802050E), shape).border(1.dp, Color(0xFF5373B4), shape)
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    BasicTextField(
                        value = text, onValueChange = { text = it; hint = "" }, singleLine = true,
                        textStyle = TextStyle(color = Ink, fontSize = 18.sp, fontFamily = JostLight, fontWeight = FontWeight.Normal),
                        cursorBrush = SolidColor(Color(0xFF8EC1FF)),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            Box {
                                if (text.isEmpty()) {
                                    Text("Type: good morning", color = Hint, fontSize = 18.sp, fontFamily = JostLight, fontWeight = FontWeight.Light)
                                }
                                inner()
                            }
                        }
                    )
                }
                if (hint.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(hint, color = Color(0xFFFF9C9C), fontSize = 14.sp, fontFamily = JostLight)
                }
                Spacer(Modifier.height(20.dp))
                val pill = RoundedCornerShape(26.dp)
                Box(
                    Modifier.fillMaxWidth().height(52.dp).background(Color(0xFF06123A), pill).border(1.5.dp, Color(0xFF5F78AF), pill)
                        .clickable { submit() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("I'm awake", color = Color(0xFFEEF2FF), fontSize = 17.sp, letterSpacing = 1.5.sp, fontFamily = JostLight, fontWeight = FontWeight.Light)
                }
            } else {
                Spacer(Modifier.height(12.dp))
                Text(g, color = Ink, fontSize = 20.sp, fontFamily = JostLight, fontWeight = FontWeight.Normal, textAlign = TextAlign.Center)
                Spacer(Modifier.height(28.dp))
                val pill = RoundedCornerShape(26.dp)
                Box(
                    Modifier.fillMaxWidth().height(52.dp).background(Color(0xFF06123A), pill).border(1.5.dp, Color(0xFF5F78AF), pill)
                        .clickable { onOpenApp() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Open Polaris", color = Color(0xFFEEF2FF), fontSize = 17.sp, letterSpacing = 1.5.sp, fontFamily = JostLight, fontWeight = FontWeight.Light)
                }
            }
        }
    }
}
