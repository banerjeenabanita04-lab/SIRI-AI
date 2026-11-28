package com.siriai.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.siriai.app.ai.AiRepository
import com.siriai.app.ai.NetworkMonitor
import com.siriai.app.data.ChatMessage
import com.siriai.app.data.SiriDatabase
import com.siriai.app.intent.AppLauncher
import com.siriai.app.voice.VoiceManager
import kotlinx.coroutines.launch

private val DarkBg = Color(0xFF070913)
private val CardBg = Color(0xFF141A29)
private val NeonBlue = Color(0xFF38BDF8)
private val NeonPurple = Color(0xFFA855F7)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF94A3B8)

private val SiriColorScheme = darkColorScheme(
    primary = NeonBlue,
    secondary = NeonPurple,
    background = DarkBg,
    surface = CardBg,
    onPrimary = Color.Black,
    onBackground = TextPrimary,
    onSurface = TextPrimary
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = SiriDatabase.getDatabase(this)
        val chatDao = db.chatDao()
        val aiRepository = AiRepository()

        setContent {
            MaterialTheme(colorScheme = SiriColorScheme) {
                SiriAssistantScreen(
                    chatDao = chatDao,
                    aiRepository = aiRepository
                )
            }
        }
    }
}

@Composable
fun SiriAssistantScreen(
    chatDao: com.siriai.app.data.ChatDao,
    aiRepository: AiRepository
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("siri_prefs", Context.MODE_PRIVATE) }

    var languageCode by remember { mutableStateOf(prefs.getString("lang", "bn") ?: "bn") }
    var forceOffline by remember { mutableStateOf(prefs.getBoolean("force_offline", false)) }
    var backendUrl by remember { mutableStateOf(prefs.getString("backend_url", "") ?: "") }
    var voiceOutputEnabled by remember { mutableStateOf(prefs.getBoolean("voice_out", true)) }

    var isListening by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf("SIRI প্রস্তুত — কথা বলুন বা প্রশ্ন লিখুন") }
    var textInput by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }

    val messages by chatDao.getAllMessages().collectAsState(initial = emptyList())
    val listState = rememberLazyListState()

    val isDeviceOnline = remember(messages.size, forceOffline) {
        NetworkMonitor.isOnline(context)
    }
    val activeModeLabel = if (isDeviceOnline && !forceOffline && backendUrl.isNotBlank()) {
        "ONLINE"
    } else {
        "OFFLINE"
    }

    fun handleUserInput(rawText: String) {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty() || isProcessing) return

        scope.launch {
            isProcessing = true
            statusBanner = "SIRI ভাবছে..."

            chatDao.insertMessage(
                ChatMessage(
                    sender = "user",
                    text = cleaned,
                    modeUsed = activeModeLabel
                )
            )

            val appResult = AppLauncher.tryOpenFromCommand(context, cleaned)
            if (appResult.handled) {
                chatDao.insertMessage(
                    ChatMessage(
                        sender = "siri",
                        text = appResult.message,
                        modeUsed = activeModeLabel
                    )
                )
                statusBanner = appResult.message
                isProcessing = false
                return@launch
            }

            val onlineNow = NetworkMonitor.isOnline(context)
            val (reply, usedMode) = aiRepository.getReply(
                userPrompt = cleaned,
                languageCode = languageCode,
                isOnline = onlineNow,
                forceOffline = forceOffline,
                backendEndpointUrl = backendUrl
            )

            chatDao.insertMessage(
                ChatMessage(
                    sender = "siri",
                    text = reply,
                    modeUsed = usedMode
                )
            )
            statusBanner = "SIRI ($usedMode)"
            isProcessing = false
        }
    }

    val voiceManager = remember {
        VoiceManager(
            context = context,
            onResultText = { spoken ->
                statusBanner = "শুনেছি: \"$spoken\""
                handleUserInput(spoken)
            },
            onListeningChanged = { listening ->
                isListening = listening
                if (listening) {
                    statusBanner = "SIRI শুনছে... বলুন"
                }
            },
            onErrorMessage = { err ->
                statusBanner = err
            }
        )
    }

    LaunchedEffect(languageCode) {
        voiceManager.setLanguage(languageCode)
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
            val last = messages.last()
            if (last.sender == "siri" && voiceOutputEnabled) {
                voiceManager.speak(last.text)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            voiceManager.release()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceManager.startListening(preferOffline = (activeModeLabel == "OFFLINE"))
        } else {
            statusBanner = "ভয়েস কমান্ডের জন্য মাইক্রোফোন অনুমতি প্রয়োজন।"
        }
    }

    fun onMicButtonClick() {
        voiceManager.stopSpeaking()
        if (isListening) {
            voiceManager.stopListening()
            statusBanner = "শোনা বন্ধ করা হয়েছে"
            return
        }
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasPermission) {
            voiceManager.startListening(preferOffline = (activeModeLabel == "OFFLINE"))
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "siri_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = if (isListening) 1.16f else 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A0E1F), DarkBg, Color(0xFF05070E))
                )
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "SIRI AI",
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(10.dp))
                val badgeColor = if (activeModeLabel == "ONLINE") Color(0xFF22C55E) else NeonPurple
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(badgeColor.copy(alpha = 0.18f))
                        .border(1.dp, badgeColor.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = activeModeLabel,
                        color = badgeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            IconButton(onClick = { showSettings = true }) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = NeonBlue
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                ChatBubble(
                    message = msg,
                    onSpeakClick = { voiceManager.speak(msg.text) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = statusBanner,
                color = if (isListening) NeonBlue else TextMuted,
                fontSize = 13.sp,
                fontWeight = if (isListening) FontWeight.SemiBold else FontWeight.Normal
            )

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(104.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    NeonPurple.copy(alpha = 0.45f),
                                    NeonBlue.copy(alpha = 0.20f),
                                    Color.Transparent
                                )
                            )
                        )
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(NeonBlue, NeonPurple)
                            )
                        )
                        .clickable { onMicButtonClick() }
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Default.Mic else Icons.Default.MicOff,
                        contentDescription = "Microphone",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = textInput,
                onValueChange = { textInput = it },
                placeholder = { Text("SIRI-কে কিছু জিজ্ঞেস করুন...", color = TextMuted) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeonBlue,
                    unfocusedBorderColor = Color(0xFF27314F),
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg
                )
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                onClick = {
                    val toSend = textInput
                    textInput = ""
                    handleUserInput(toSend)
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(NeonBlue)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send",
                    tint = Color.Black
                )
            }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = CardBg,
            title = { Text("SIRI AI Settings", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("ভাষা (Language)", color = TextMuted, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("bn" to "বাংলা", "en" to "English", "hi" to "हिन्दी").forEach { (code, label) ->
                            FilterChip(
                                selected = languageCode == code,
                                onClick = {
                                    languageCode = code
                                    prefs.edit().putString("lang", code).apply()
                                },
                                label = { Text(label) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Force Offline Mode", color = TextPrimary, fontSize = 14.sp)
                        Switch(
                            checked = forceOffline,
                            onCheckedChange = {
                                forceOffline = it
                                prefs.edit().putBoolean("force_offline", it).apply()
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Voice Output (TTS)", color = TextPrimary, fontSize = 14.sp)
                        Switch(
                            checked = voiceOutputEnabled,
                            onCheckedChange = {
                                voiceOutputEnabled = it
                                prefs.edit().putBoolean("voice_out", it).apply()
                            }
                        )
                    }

                    OutlinedTextField(
                        value = backendUrl,
                        onValueChange = {
                            backendUrl = it
                            prefs.edit().putString("backend_url", it).apply()
                        },
                        label = { Text("Secure Backend Endpoint URL") },
                        placeholder = { Text("https://your-backend.example.com/chat") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    TextButton(
                        onClick = {
                            scope.launch {
                                chatDao.clearAllMessages()
                                aiRepository.clearSessionContext()
                            }
                        }
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = Color(0xFFF87171))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear Chat History", color = Color(0xFFF87171))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showSettings = false },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonBlue, contentColor = Color.Black)
                ) {
                    Text("Done")
                }
            }
        )
    }
}

@Composable
fun ChatBubble(
    message: ChatMessage,
    onSpeakClick: () -> Unit
) {
    val isUser = message.sender == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) NeonPurple.copy(alpha = 0.28f) else CardBg,
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            modifier = Modifier
                .widthIn(max = 300.dp)
                .border(
                    width = 1.dp,
                    color = if (isUser) NeonPurple.copy(alpha = 0.6f) else NeonBlue.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (isUser) 18.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 18.dp
                    )
                )
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = if (isUser) "আপনি" else "SIRI • ${message.modeUsed}",
                    color = if (isUser) NeonPurple else NeonBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = message.text,
                    color = TextPrimary,
                    fontSize = 15.sp,
                    lineHeight = 21.sp
                )
                if (!isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        IconButton(
                            onClick = onSpeakClick,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VolumeUp,
                                contentDescription = "Speak",
                                tint = TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
