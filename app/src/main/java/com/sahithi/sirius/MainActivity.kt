package com.sahithi.sirius

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    // Set when another app (e.g. WhatsApp) shares something to Polaris.
    private var pendingShare by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)   // don't re-handle the share on rotation
        setContent {
            SiriusAppTheme {
                SiriusApp(pendingShare = pendingShare, onShareHandled = { pendingShare = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND || i?.action == Intent.ACTION_SEND_MULTIPLE) pendingShare = i
    }
}

// ---------------------------------------------------------------- theme
@Composable
fun SiriusAppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF3B4CCA),
            onPrimary = Color.White,
            background = Color(0xFF0B1026),
            surface = Color(0xFF141B3A),
            onBackground = Color(0xFFEAF2FF),
            onSurface = Color(0xFFEAF2FF),
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            content()
        }
    }
}

// ---------------------------------------------------------------- helpers
data class Msg(val fromMe: Boolean, val text: String)

const val HANDLE =
    " Handle it: if it is a timetable save it with set_timetable; if it is study material save a summary note; " +
        "otherwise tell me what it is. Then tell me briefly what you did."

private const val MAX_FILE_BYTES = 25_000_000

fun readUris(ctx: Context, uris: List<Uri>): List<SiriusApi.FileData> = uris.mapNotNull { uri ->
    val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        ?: return@mapNotNull null
    if (bytes.isEmpty() || bytes.size > MAX_FILE_BYTES) return@mapNotNull null
    var name = "shared_file"
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: name
    }
    SiriusApi.FileData(name, ctx.contentResolver.getType(uri) ?: "application/octet-stream", bytes)
}

fun readShare(ctx: Context, intent: Intent): Pair<List<SiriusApi.FileData>, String?> {
    val uris = mutableListOf<Uri>()
    if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
        IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.let { uris.addAll(it) }
    } else {
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.add(it) }
    }
    return readUris(ctx, uris) to intent.getStringExtra(Intent.EXTRA_TEXT)
}

class VoiceRecorder(private val ctx: Context) {
    private var recorder: MediaRecorder? = null
    private val file = File(ctx.cacheDir, "voice.m4a")

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()

    fun start(): Boolean = try {
        val r = newRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioSamplingRate(16000)
        r.setOutputFile(file.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        true
    } catch (e: Exception) {
        recorder = null
        false
    }

    fun stop(): ByteArray? = try {
        recorder?.apply { stop(); release() }
        recorder = null
        file.readBytes()
    } catch (e: Exception) {
        runCatching { recorder?.release() }
        recorder = null
        null
    }
}

// ---------------------------------------------------------------- screens
@Composable
fun SiriusApp(pendingShare: Intent?, onShareHandled: () -> Unit) {
    val ctx = LocalContext.current
    val api = remember { SiriusApi(ctx) }
    var configured by remember { mutableStateOf(api.isConfigured) }
    if (!configured) {
        SetupScreen(api) { configured = true }
    } else {
        ChatScreen(api, pendingShare, onShareHandled, onReset = {
            api.password = ""
            configured = false
        })
    }
}

const val APP_NAME = "Polaris"

// ---------------------------------------------------------------- connect screen (Polaris night-sky design)
val JostLight = FontFamily(Font(R.font.jost_light, FontWeight.Light), Font(R.font.jost_regular, FontWeight.Normal))
val Ink = Color(0xFFDFE8FF)
val Hint = Color(0xFF7A839E)

@Composable
private fun GlassField(
    top: Dp, height: Dp, leftIcon: Int, hint: String, value: String, onValue: (String) -> Unit,
    isPassword: Boolean = false, shown: Boolean = false, onToggle: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.offset(36.5.dp, top).size(317.dp, height)
            .background(Color(0x8C02050E), shape)
            .border(1.dp, Color(0xFF5373B4), shape)
    ) {
        Image(painterResource(leftIcon), null, Modifier.align(Alignment.CenterStart).offset(12.dp))
        Box(Modifier.align(Alignment.CenterStart).offset(49.dp).size(1.dp, 20.dp).background(Color(0x527896E6)))
        BasicTextField(
            value = value, onValueChange = onValue, singleLine = true,
            textStyle = TextStyle(color = Ink, fontSize = 14.sp, fontFamily = JostLight, fontWeight = FontWeight.Light),
            cursorBrush = SolidColor(Color(0xFF8EC1FF)),
            visualTransformation = if (isPassword && !shown) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (isPassword) KeyboardType.Password else KeyboardType.Uri),
            modifier = Modifier.align(Alignment.CenterStart).offset(65.dp).width(205.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Text(hint, color = Hint, fontSize = 14.sp, fontFamily = JostLight, fontWeight = FontWeight.Light)
                    }
                    inner()
                }
            }
        )
        if (onToggle != null) {
            Image(
                painterResource(if (shown) R.drawable.ic_eye else R.drawable.ic_eye_off), "Show or hide password",
                Modifier.align(Alignment.CenterStart).offset(283.dp).size(20.dp).clickable { onToggle() }
            )
        } else {
            Image(painterResource(R.drawable.ic_chevron), null, Modifier.align(Alignment.CenterStart).offset(285.dp))
        }
    }
}

@Composable
fun SetupScreen(api: SiriusApi, onDone: () -> Unit) {
    var url by remember { mutableStateOf(api.baseUrl) }
    var pw by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var showServer by remember { mutableStateOf(false) }      // hidden: long-press the logo to change the server address
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun connect() {
        if (busy || pw.isBlank()) return
        busy = true
        error = ""
        scope.launch {
            if (showServer && url.isNotBlank()) api.baseUrl = url
            api.password = pw
            val ok = withContext(Dispatchers.IO) { runCatching { api.login() }.getOrDefault(false) }
            busy = false
            if (ok) onDone() else error =
                "Couldn't connect. Check the password, that $APP_NAME is running on your laptop, and that Tailscale is on."
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF01030B))) {
        Image(painterResource(R.drawable.login_bg), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        val top = (maxHeight * 0.2f).coerceAtLeast(24.dp)
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(top))
            Box(Modifier.fillMaxWidth()) {
                // the design is laid out on a 390dp-wide stage, centred on any phone
                Box(Modifier.align(Alignment.TopCenter).requiredWidth(390.dp).height(560.dp)) {
                    val dy = if (showServer) 52.2.dp else 0.dp
                    Image(
                        painterResource(R.drawable.constellation_logo), "Polaris, the North Star, in the constellation Ursa Minor",
                        Modifier.offset(120.dp, 0.dp).size(150.dp, 154.8.dp)
                            .pointerInput(Unit) { detectTapGestures(onLongPress = { showServer = !showServer }) }
                    )
                    Image(
                        painterResource(R.drawable.polaris_wordmark), "POLARIS",
                        Modifier.offset(64.dp, 177.dp).width(262.dp), contentScale = ContentScale.FillWidth
                    )
                    if (showServer) {
                        GlassField(247.4.dp, 45.2.dp, R.drawable.ic_server, "Server address", url, { url = it })
                    }
                    GlassField(
                        if (showServer) 302.1.dp else 247.4.dp, if (showServer) 42.7.dp else 45.2.dp,
                        R.drawable.ic_lock, "Password", pw, { pw = it },
                        isPassword = true, shown = shown, onToggle = { shown = !shown }
                    )
                    val pill = RoundedCornerShape(21.35.dp)
                    Box(
                        Modifier.offset(36.5.dp, 328.6.dp + dy).size(317.dp, 42.7.dp)
                            .drawBehind {
                                val r = size.height / 2
                                for ((grow, alpha) in listOf(8.dp to 0.06f, 5.dp to 0.10f, 2.5.dp to 0.16f)) {
                                    val g = grow.toPx()
                                    drawRoundRect(
                                        Color(0xFF2F5BE6).copy(alpha = alpha), topLeft = Offset(-g, -g),
                                        size = Size(size.width + 2 * g, size.height + 2 * g), cornerRadius = CornerRadius(r + g)
                                    )
                                }
                            }
                            .background(
                                Brush.horizontalGradient(
                                    0f to Color(0xFF0A1F63), 0.22f to Color(0xFF050C26), 0.5f to Color(0xFF020306),
                                    0.78f to Color(0xFF050C26), 1f to Color(0xFF0A1F63)
                                ), pill
                            )
                            .border(1.5.dp, Color(0xFF5F78AF), pill)
                            .clickable(enabled = !busy) { connect() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (busy) "Connecting..." else "Connect", color = Color(0xFFEEF2FF), fontSize = 15.5.sp,
                            letterSpacing = 1.9.sp, fontFamily = JostLight, fontWeight = FontWeight.Light
                        )
                    }
                    if (error.isNotEmpty()) {
                        Text(
                            error, color = Color(0xFFFF9C9C), fontSize = 13.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.offset(36.5.dp, 385.dp + dy).width(317.dp)
                        )
                    }
                    Box(Modifier.offset(50.dp, 435.3.dp + dy).size(47.dp, 1.dp).background(Color(0xFF27408F)))
                    Box(Modifier.offset(292.dp, 435.3.dp + dy).size(50.dp, 1.dp).background(Color(0xFF27408F)))
                    Text(
                        "INTO THE UNKNOWN", color = Color(0xFF657EAD), fontSize = 10.sp, letterSpacing = 4.5.sp,
                        fontFamily = JostLight, fontWeight = FontWeight.Light, textAlign = TextAlign.Center,
                        modifier = Modifier.offset(0.dp, 428.3.dp + dy).width(390.dp)
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun Bubble(m: Msg) {
    val shape = if (m.fromMe) RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
    val fill = if (m.fromMe) Color(0x940E2678) else Color(0xAD050C26)
    val edge = if (m.fromMe) Color(0x993D6BFF) else Color(0x805373B4)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (m.fromMe) Arrangement.End else Arrangement.Start
    ) {
        Box(
            Modifier.widthIn(max = 310.dp)
                .background(fill, shape)
                .border(1.dp, edge, shape)
                .padding(horizontal = 16.dp, vertical = 11.dp)
        ) {
            Text(m.text, color = Ink, fontSize = 16.sp, fontFamily = JostLight, fontWeight = FontWeight.Normal)
        }
    }
}

@Composable
fun ChatScreen(api: SiriusApi, pendingShare: Intent?, onShareHandled: () -> Unit, onReset: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages = remember {
        mutableStateListOf(Msg(false, "Hey! Polaris here. Message me, send a voice note, or share a file to me from WhatsApp."))
    }
    var input by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val recorder = remember { VoiceRecorder(ctx) }

    fun send(text: String, shown: String = text) {
        scope.launch {
            messages.add(Msg(true, shown))
            val slot = messages.size
            messages.add(Msg(false, "..."))
            val res = withContext(Dispatchers.IO) { runCatching { api.chatFull(text) } }
            val chat = res.getOrNull()
            messages[slot] = Msg(false, chat?.reply ?: "Network problem: ${res.exceptionOrNull()?.message}")
            chat?.actions?.forEach { WakeManager.handle(ctx, it) }     // e.g. schedule the wake-up alarm on this phone
        }
    }

    fun sendFiles(files: List<SiriusApi.FileData>, extraText: String?) {
        if (files.isEmpty() && extraText.isNullOrBlank()) return
        scope.launch {
            var names = emptyList<String>()
            if (files.isNotEmpty()) {
                names = withContext(Dispatchers.IO) { runCatching { api.upload(files) }.getOrElse { emptyList() } }
                if (names.isEmpty()) {
                    messages.add(Msg(false, "I couldn't upload that (server unreachable, or the file is too big)."))
                    return@launch
                }
            }
            var p = "[I shared something with you from another app."
            if (names.isNotEmpty()) p += " Files saved in the inbox as: ${names.joinToString(", ")}."
            if (!extraText.isNullOrBlank()) p += " Text: $extraText"
            p += "]$HANDLE"
            send(p, "\uD83D\uDCCE " + (if (names.isEmpty()) "shared text" else names.joinToString(", ")))
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val files = withContext(Dispatchers.IO) { readUris(ctx, uris) }
                sendFiles(files, null)
            }
        }
    }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) recording = recorder.start()
        else messages.add(Msg(false, "I need microphone permission for voice notes."))
    }

    fun toggleMic() {
        if (recording) {
            recording = false
            val bytes = recorder.stop()
            if (bytes == null) {
                messages.add(Msg(false, "Couldn't record that, try again?"))
                return
            }
            scope.launch {
                val slot = messages.size
                messages.add(Msg(false, "listening..."))
                val result = withContext(Dispatchers.IO) { runCatching { api.voice(bytes) } }
                result.onSuccess { t ->
                    if (t.isBlank()) {
                        messages[slot] = Msg(false, "I couldn't hear that, try again?")
                    } else {
                        messages.removeAt(slot)
                        send(t)
                    }
                }.onFailure { messages[slot] = Msg(false, "Voice failed: ${it.message}") }
            }
        } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            recording = recorder.start()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Something was shared to Polaris from another app
    LaunchedEffect(pendingShare) {
        val i = pendingShare ?: return@LaunchedEffect
        onShareHandled()
        val (files, text) = withContext(Dispatchers.IO) { readShare(ctx, i) }
        sendFiles(files, text)
    }

    // Reminders from the server
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            val items = withContext(Dispatchers.IO) { runCatching { api.notifications() }.getOrDefault(emptyList()) }
            items.forEach { messages.add(Msg(false, "\u23F0 $it")) }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF01030B))) {
        Image(painterResource(R.drawable.login_bg), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(painterResource(R.drawable.constellation_logo), null, Modifier.size(44.dp))
                Spacer(Modifier.width(10.dp))
                Image(
                    painterResource(R.drawable.polaris_wordmark), "POLARIS",
                    Modifier.height(15.dp), contentScale = ContentScale.FillHeight
                )
                Spacer(Modifier.weight(1f))
                Image(
                    painterResource(R.drawable.ic_settings), "Change server or password",
                    Modifier.size(22.dp).clickable { onReset() }
                )
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(messages) { m -> Bubble(m) }
            }
            val bar = RoundedCornerShape(26.dp)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                    .background(Color(0xA802050E), bar).border(1.dp, Color(0xFF5373B4), bar)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Box(Modifier.size(42.dp).clickable { picker.launch("*/*") }, contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_attach), "Attach files")
                }
                BasicTextField(
                    value = input, onValueChange = { input = it },
                    textStyle = TextStyle(color = Ink, fontSize = 16.sp, fontFamily = JostLight, fontWeight = FontWeight.Light),
                    cursorBrush = SolidColor(Color(0xFF8EC1FF)),
                    maxLines = 5,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 11.dp),
                    decorationBox = { inner ->
                        Box {
                            if (input.isEmpty()) {
                                Text("Message Polaris", color = Hint, fontSize = 16.sp, fontFamily = JostLight, fontWeight = FontWeight.Light)
                            }
                            inner()
                        }
                    }
                )
                Box(Modifier.size(42.dp).clickable { toggleMic() }, contentAlignment = Alignment.Center) {
                    Image(painterResource(if (recording) R.drawable.ic_mic_on else R.drawable.ic_mic), "Voice note")
                }
                val ring = RoundedCornerShape(21.dp)
                Box(
                    Modifier.size(42.dp).background(Color(0xFF06123A), ring).border(1.5.dp, Color(0xFF5F78AF), ring)
                        .clickable {
                            if (input.isNotBlank()) {
                                send(input.trim())
                                input = ""
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Image(painterResource(R.drawable.ic_send), "Send")
                }
            }
        }
    }
}

