package com.aimcall

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaPlayer
import java.io.File
import androidx.core.content.FileProvider
import android.media.ToneGenerator
import android.media.RingtoneManager
import android.os.PowerManager
import android.media.AudioDeviceInfo
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.ui.res.stringResource
import java.io.FileOutputStream
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.linphone.core.Call
import org.linphone.core.RegistrationState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class DialContact(val name: String, val number: String)
private data class DialPalette(
    val background: Color, val surface: Color, val raised: Color, val raised2: Color,
    val accent: Color, val accentSoft: Color, val text: Color, val secondary: Color,
    val outline: Color, val danger: Color, val headerGlow: Color
)

private val LightDial = DialPalette(
    Color(0xFFF4F6FA), Color(0xFFFFFFFF), Color(0xFFEDF1F7), Color(0xFFE4EAF2),
    Color(0xFF168B78), Color(0xFFDDF4EE), Color(0xFF182331), Color(0xFF758294),
    Color(0xFFDCE2EA), Color(0xFFE05262), Color(0xFFE1F2EF)
)
private val DarkDial = DialPalette(
    Color(0xFF0D1420), Color(0xFF172232), Color(0xFF202F42), Color(0xFF293A50),
    Color(0xFF55D9BC), Color(0xFF193D3A), Color(0xFFF2F6FC), Color(0xFF9BAABD),
    Color(0xFF33465C), Color(0xFFFF7184), Color(0xFF173A40)
)

@Composable
fun AimCallScreenModern(
    registrationStatus: String, registrationMessage: String, callStatus: String, callMessage: String,
    isMuted: Boolean, isSpeakerOn: Boolean, isHeld: Boolean, audioEndpoints: List<com.aimcall.telecom.AudioEndpoint>, currentAudioEndpointId: String?,
    callHistory: List<CallHistoryEntry>, currentCallNote: String, isRecording: Boolean, recordingFilePath: String,
    onToggleRecording: () -> Unit, onSaveCallNote: (String) -> Unit,
    onCopyCallAddress: (String) -> Unit, onExportCallHistory: () -> Unit,
    onClearCallHistory: () -> Unit, onDeleteCallHistoryEntry: (Int) -> Unit,
    onSelectAudioEndpoint: (String) -> Unit, onToggleMute: () -> Unit, onToggleSpeaker: () -> Unit, onCall: (String) -> Unit,
    onAnswer: () -> Unit, onHangUp: () -> Unit, onToggleHold: () -> Unit, onSendDtmf: (Char) -> Unit,
    onRegister: (String, String, String, Int, Boolean, Boolean, Boolean, Boolean, String) -> Unit, onReconnectAccount: () -> Unit,
    onDisconnect: () -> Unit, onForgetAccount: () -> Unit, onSetRingtone: (String?) -> Unit
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf("dial") }
    var number by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var contacts by remember { mutableStateOf<List<DialContact>>(emptyList()) }
    var favoriteNumbers by remember { mutableStateOf(context.getSharedPreferences("aimcall_favorites", Context.MODE_PRIVATE).getStringSet("numbers", emptySet())?.toSet() ?: emptySet()) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var showContactsRationale by remember { mutableStateOf(false) }
    var callWaitingEnabled by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE).getBoolean("call_waiting", false)) }
    var dndEnabled by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE).getBoolean("dnd", false)) }
    var blockedNumberInput by rememberSaveable { mutableStateOf("") }
    var blockedNumbers by remember { mutableStateOf(context.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE).getStringSet("blocked_numbers", emptySet())?.toSet() ?: emptySet()) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var server by rememberSaveable { mutableStateOf("") }
    var tlsEnabled by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_security", Context.MODE_PRIVATE).getBoolean("tls", false)) }
    var srtpEnabled by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_security", Context.MODE_PRIVATE).getBoolean("srtp", false)) }
    var stunEnabled by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_network", Context.MODE_PRIVATE).getBoolean("stun", false)) }
    var iceEnabled by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_network", Context.MODE_PRIVATE).getBoolean("ice", false)) }
    var stunServer by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_network", Context.MODE_PRIVATE).getString("stun_server", "") ?: "") }
    var savedAccounts by remember { mutableStateOf(SecureSipAccountStore(context).loadAll()) }
    var port by rememberSaveable { mutableStateOf("5060") }
    var showFields by rememberSaveable { mutableStateOf(true) }
    var forgetConfirm by remember { mutableStateOf(false) }
    var clearConfirm by remember { mutableStateOf(false) }
    var lightTheme by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).getBoolean("light_theme", true)) }
    var languageCode by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).getString("language", "en") ?: "en") }
    var banglaDigits by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).getBoolean("bangla_digits", false)) }
    var ringtonePath by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).getString("ringtone_path", "") ?: "") }
    var ringtoneLabel by rememberSaveable { mutableStateOf(context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).getString("ringtone_label", "System default") ?: "System default") }
    var elapsed by remember { mutableIntStateOf(0) }
    var callNote by rememberSaveable { mutableStateOf(currentCallNote) }
    LaunchedEffect(currentCallNote) { callNote = currentCallNote }
    LaunchedEffect(registrationStatus) { savedAccounts = SecureSipAccountStore(context).loadAll() }
    var showCallKeypad by rememberSaveable { mutableStateOf(false) }
    val p = if (lightTheme) LightDial else DarkDial
    val inCall = callStatus == Call.State.StreamsRunning.name
    DisposableEffect(inCall, isSpeakerOn) {
        val power = context.getSystemService(PowerManager::class.java)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val externalOutput = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_USB_HEADSET || device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_HEARING_AID || device.type == AudioDeviceInfo.TYPE_USB_DEVICE || device.type == AudioDeviceInfo.TYPE_LINE_ANALOG
        }
        val proximity = if (inCall && !isSpeakerOn && !externalOutput && power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            runCatching { power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "AimCall:Proximity").apply { setReferenceCounted(false); acquire() } }.getOrNull()
        } else null
        onDispose { runCatching { if (proximity?.isHeld == true) proximity.release() } }
    }
    val ringtonePicker = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            runCatching {
                val dir = File(context.filesDir, "ringtones").apply { mkdirs() }
                val target = File(dir, "incoming_custom.wav")
                context.contentResolver.openInputStream(uri).use { input ->
                    require(input != null) { "Cannot read selected ringtone" }
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                val wavHeader = target.inputStream().use { input -> ByteArray(44).also { require(input.read(it) == 44) { "WAV file is incomplete" } } }
                val isRiffWave = String(wavHeader, 0, 4, Charsets.US_ASCII) == "RIFF" && String(wavHeader, 8, 4, Charsets.US_ASCII) == "WAVE"
                val pcmFormat = (wavHeader[20].toInt() and 0xff) or ((wavHeader[21].toInt() and 0xff) shl 8)
                val bitsPerSample = (wavHeader[34].toInt() and 0xff) or ((wavHeader[35].toInt() and 0xff) shl 8)
                require(isRiffWave && pcmFormat == 1 && bitsPerSample == 16) { "Linphone requires 16-bit PCM WAV for a custom ringtone. Choose a 16-bit PCM WAV file." }
                ringtonePath = target.absolutePath
                ringtoneLabel = uri.lastPathSegment ?: "Custom WAV"
                context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putString("ringtone_path", ringtonePath).putString("ringtone_label", ringtoneLabel).apply()
                onSetRingtone(ringtonePath)
            }.onFailure { android.widget.Toast.makeText(context, it.message ?: "Could not set ringtone", android.widget.Toast.LENGTH_LONG).show() }
        }
    }
    val connected = registrationStatus == RegistrationState.Ok.name
    val active = callStatus !in listOf("IDLE", Call.State.End.name, Call.State.Released.name, Call.State.Error.name)
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 72) }.getOrNull() }
    DisposableEffect(tone) { onDispose { tone?.release() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) contacts = loadDialContacts(context)
    }
    LaunchedEffect(tab) {
        if ((tab == "contacts" || tab == "recents") && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            contacts = loadDialContacts(context)
        }
    }
    LaunchedEffect(callStatus) {
        if (inCall) { elapsed = 0; while (true) { kotlinx.coroutines.delay(1000); elapsed++ } } else elapsed = 0
    }
    fun pressKey(digit: Char) {
        val sound = when (digit) {
            '0' -> ToneGenerator.TONE_DTMF_0; '1' -> ToneGenerator.TONE_DTMF_1
            '2' -> ToneGenerator.TONE_DTMF_2; '3' -> ToneGenerator.TONE_DTMF_3
            '4' -> ToneGenerator.TONE_DTMF_4; '5' -> ToneGenerator.TONE_DTMF_5
            '6' -> ToneGenerator.TONE_DTMF_6; '7' -> ToneGenerator.TONE_DTMF_7
            '8' -> ToneGenerator.TONE_DTMF_8; '9' -> ToneGenerator.TONE_DTMF_9
            '*' -> ToneGenerator.TONE_DTMF_S; else -> ToneGenerator.TONE_DTMF_P
        }
        tone?.startTone(sound, 105)
        if (inCall) onSendDtmf(digit) else number += digit
    }
    val matchingContacts = remember(number, contacts) {
        if (number.isBlank()) emptyList() else contacts.filter {
            normalizeDial(it.number).contains(normalizeDial(number)) ||
                it.name.contains(number, ignoreCase = true)
        }.take(4)
    }

    Surface(Modifier.fillMaxSize(), color = p.background) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).background(
                Brush.verticalGradient(listOf(p.headerGlow, p.background, p.background))
            )
        ) {
            // Header and quick theme control
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 15.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("AimCall", color = p.text, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.7).sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (connected) p.accent else p.secondary))
                        Spacer(Modifier.width(6.dp))
                        Text(if (connected) "SIP CONNECTED" else "SMART SIP DIALER", color = p.secondary, fontSize = 9.sp, letterSpacing = 1.7.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(shape = RoundedCornerShape(30.dp), color = p.surface, tonalElevation = 1.dp) {
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { lightTheme = true; context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putBoolean("light_theme", true).apply() }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.LightMode, "Light theme", tint = if (lightTheme) p.accent else p.secondary)
                        }
                        IconButton(onClick = { lightTheme = false; context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putBoolean("light_theme", false).apply() }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.DarkMode, "Dark theme", tint = if (!lightTheme) p.accent else p.secondary)
                        }
                    }
                }
            }

            if (active) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)
                        .clip(RoundedCornerShape(20.dp)).background(p.surface).padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(38.dp).clip(CircleShape).background(p.accentSoft), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PhoneInTalk, null, tint = p.accent)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (inCall) "Call connected" else if (callStatus == Call.State.IncomingReceived.name) "Incoming call" else "Calling…", color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(if (inCall) showDuration(elapsed) else callMessage, color = p.secondary, fontSize = 11.sp)
                    }
                    if (callStatus == Call.State.IncomingReceived.name) IconButton(onClick = onAnswer) { Icon(Icons.Default.Call, "Answer", tint = p.accent) }
                    IconButton(onClick = onHangUp) { Icon(Icons.Default.CallEnd, "End call", tint = p.danger) }
                }
                if (inCall) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = isMuted, onClick = onToggleMute, label = { Text(if (isMuted) "Muted" else "Mute") }, leadingIcon = { Icon(if (isMuted) Icons.Default.MicOff else Icons.Default.Mic, null) })
                        audioEndpoints.forEach { ep -> FilterChip(selected = ep.id == currentAudioEndpointId, onClick = { onSelectAudioEndpoint(ep.id) }, label = { Text(ep.name.take(12)) }) }
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (active) {
                    InCallPanel(
                        p = p, inCall = inCall, incoming = callStatus == Call.State.IncomingReceived.name,
                        elapsed = elapsed, isMuted = isMuted, isSpeakerOn = isSpeakerOn, isHeld = isHeld,
                        isRecording = isRecording, recordingFilePath = recordingFilePath, onToggleRecording = onToggleRecording, banglaDigits = banglaDigits,
                        showKeypad = showCallKeypad, note = callNote,
                        audioEndpoints = audioEndpoints, currentAudioEndpointId = currentAudioEndpointId,
                        onAnswer = onAnswer, onHangUp = onHangUp, onToggleMute = onToggleMute, onToggleSpeaker = onToggleSpeaker,
                        onToggleHold = onToggleHold, onToggleKeypad = { showCallKeypad = !showCallKeypad },
                        onDigit = ::pressKey, onNoteChange = { callNote = it; onSaveCallNote(it) },
                        onSelectAudioEndpoint = onSelectAudioEndpoint
                    )
                } else when (tab) {
                "dial" -> Column(Modifier.fillMaxSize()) {
                    // Number field and live contact suggestions stay above the keypad.
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp)) {
                        Text(if (inCall) "IN-CALL KEYPAD" else "DIAL A NUMBER", color = p.secondary, fontSize = 10.sp, letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(7.dp))
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(p.surface)
                                .padding(start = 17.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(if (number.isBlank()) "Who do you want to call?" else if (banglaDigits) toBanglaDigits(number) else number, color = if (number.isBlank()) p.secondary else p.text, fontSize = if (number.length > 15) 22.sp else 28.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text(if (number.isBlank()) "Enter a number or search your contacts" else "Phone number", color = p.secondary, fontSize = 10.sp)
                            }
                            if (number.isNotEmpty()) {
                                IconButton(onClick = { number = number.dropLast(1) }) { Icon(Icons.Default.Backspace, "Delete last digit", tint = p.secondary) }
                                IconButton(onClick = { number = "" }) { Icon(Icons.Default.Close, "Clear number", tint = p.secondary) }
                            }
                        }
                        if (number.isNotBlank()) {
                            Spacer(Modifier.height(7.dp))
                            Surface(
                                Modifier.fillMaxWidth().heightIn(max = 128.dp),
                                shape = RoundedCornerShape(18.dp), color = p.surface, tonalElevation = 1.dp
                            ) {
                                if (matchingContacts.isNotEmpty()) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
                                        matchingContacts.forEach { person ->
                                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Box(Modifier.size(32.dp).clip(CircleShape).background(p.accentSoft), contentAlignment = Alignment.Center) {
                                                    Text(person.name.take(1).uppercase(), color = p.accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                                }
                                                Spacer(Modifier.width(9.dp))
                                                Column(Modifier.weight(1f)) {
                                                    Text(person.name, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                                                    Text(person.number, color = p.secondary, fontSize = 10.sp, maxLines = 1)
                                                }
                                                IconButton(onClick = { if (connected && !active) onCall(toE164Bangladesh(person.number)) else number = person.number }, modifier = Modifier.size(36.dp)) {
                                                    Icon(Icons.Default.Call, "Call ${person.name}", tint = p.accent, modifier = Modifier.size(19.dp))
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Search, null, tint = p.secondary, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) "No matching contact. You can call this number." else "Allow Contacts access to see matching names.",
                                            color = p.secondary, fontSize = 11.sp, modifier = Modifier.weight(1f)
                                        )
                                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                                            TextButton(onClick = { showContactsRationale = true }, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("Allow", color = p.accent, fontSize = 11.sp) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val keySize = maxOf(48.dp, minOf(84.dp, (maxWidth - 32.dp) / 3, (maxHeight - 112.dp) / 4))
                        Column(
                            Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                        listOf("123", "456", "789", "*0#").forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
                                row.forEach { digit ->
                                    val letters = when (digit) { '2' -> "ABC"; '3' -> "DEF"; '4' -> "GHI"; '5' -> "JKL"; '6' -> "MNO"; '7' -> "PQRS"; '8' -> "TUV"; '9' -> "WXYZ"; '0' -> "+"; else -> "" }
                                    val keyTint = if (lightTheme) {
                                        when (digit) {
                                            '1', '4' -> Color(0xFFD8EFE5)
                                            '2', '5', '8' -> Color(0xFFD7E8F7)
                                            '3', '6' -> Color(0xFFE6DFF5)
                                            '7', '*' -> Color(0xFFF5EBD6)
                                            else -> Color(0xFFF5E2E2)
                                        }
                                    } else p.raised
                                    Column(
                                        Modifier.size(keySize).clip(CircleShape)
                                            .background(keyTint)
                                            .clickable { pressKey(digit) },
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(if (banglaDigits) toBanglaDigits(digit.toString()) else digit.toString(), color = if (lightTheme) Color(0xFF26343D) else p.text, fontSize = 24.sp, fontWeight = FontWeight.Medium, lineHeight = 25.sp)
                                        if (letters.isNotEmpty()) Text(letters, color = if (lightTheme) Color(0xFF52616A) else p.secondary, fontSize = 8.sp, letterSpacing = 1.4.sp, lineHeight = 10.sp)
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            Spacer(Modifier.weight(1f))
                            Box(
                                Modifier.size(minOf(72.dp, keySize)).clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(Color(0xFF28B99B), Color(0xFF087C6A))))
                                    .clickable(enabled = if (inCall) true else connected && number.isNotBlank() && !active) {
                                        if (inCall) onHangUp() else onCall(toE164Bangladesh(number.trim()))
                                    },
                                contentAlignment = Alignment.Center
                            ) { Icon(if (inCall) Icons.Default.CallEnd else Icons.Default.Call, if (inCall) "End call" else "Call", tint = Color.White, modifier = Modifier.size(26.dp)) }
                            Spacer(Modifier.weight(1f))
                        }
                        }
                    }
                }
                "contacts" -> {
                    val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
                    val filteredContacts = contacts.filter { (it.name.contains(search, true) || it.number.contains(search, true)) && (!favoritesOnly || favoriteNumbers.contains(normalizeDial(it.number))) }
                        .sortedBy { it.name.lowercase(Locale.ROOT) }
                    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Contacts", color = p.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text(if (allowed) "${filteredContacts.size} contacts on this device" else "Your phone contacts", color = p.secondary, fontSize = 12.sp)
                            }
                            Surface(shape = CircleShape, color = p.accentSoft) {
                                Icon(Icons.Default.Contacts, null, tint = p.accent, modifier = Modifier.padding(11.dp).size(22.dp))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search contacts") },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            singleLine = true, shape = RoundedCornerShape(24.dp), colors = dialFieldColors(p)
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(selected = !favoritesOnly, onClick = { favoritesOnly = false }, label = { Text("All") })
                            Spacer(Modifier.width(7.dp))
                            FilterChip(selected = favoritesOnly, onClick = { favoritesOnly = true }, label = { Text("Favorites") }, leadingIcon = { Icon(Icons.Default.Star, null) })
                        }
                        if (!allowed) {
                            Surface(shape = RoundedCornerShape(22.dp), color = p.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Icon(Icons.Default.Contacts, null, tint = p.accent, modifier = Modifier.size(30.dp))
                                    Text("Allow contacts access", color = p.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("AimCall reads names and phone numbers locally to show caller names and let you dial saved contacts. Your contacts are not uploaded.", color = p.secondary, fontSize = 12.sp)
                                    Button(onClick = { showContactsRationale = true }, colors = ButtonDefaults.buttonColors(containerColor = p.accent)) { Text("Allow contacts") }
                                }
                            }
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (filteredContacts.isEmpty()) {
                                    item {
                                        Text(if (search.isBlank()) "No contacts found." else "No matching contacts.", color = p.secondary, modifier = Modifier.padding(16.dp))
                                    }
                                }
                                filteredContacts.groupBy { it.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#" }.toSortedMap().forEach { (letter, group) ->
                                    item(key = "contact_header_$letter") {
                                        Text(letter, color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 5.dp, top = 9.dp, bottom = 2.dp))
                                    }
                                    items(group, key = { it.number }) { person ->
                                        ContactRow(
                                            person, p,
                                            isFavorite = favoriteNumbers.contains(normalizeDial(person.number)),
                                            onToggleFavorite = {
                                                val key = normalizeDial(person.number)
                                                favoriteNumbers = if (favoriteNumbers.contains(key)) favoriteNumbers - key else favoriteNumbers + key
                                                context.getSharedPreferences("aimcall_favorites", Context.MODE_PRIVATE).edit().putStringSet("numbers", favoriteNumbers).apply()
                                            },
                                            onPick = { number = person.number; tab = "dial" },
                                            onCall = { if (connected && !active) onCall(toE164Bangladesh(person.number)) else { number = person.number; tab = "dial" } }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                "recordings" -> RecordingLibraryScreen(p, context)
                "recents" -> Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Recent calls", color = p.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                            Text("${callHistory.size} saved calls", color = p.secondary, fontSize = 11.sp)
                        }
                        TextButton(onClick = onExportCallHistory) { Text("EXPORT", color = p.accent) }
                    }
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search name or number") },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        singleLine = true,
                        colors = dialFieldColors(p)
                    )
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(callHistory.filter { entry ->
                            val displayName = contacts.firstOrNull { normalizeDial(it.number) == normalizeDial(entry.address.substringAfter(":").substringBefore("@")) }?.name ?: entry.address
                            displayName.contains(search, ignoreCase = true) || entry.address.contains(search, ignoreCase = true)
                        }) { entry ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(p.surface).padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(contacts.firstOrNull { normalizeDial(it.number) == normalizeDial(entry.address.substringAfter(":").substringBefore("@")) }?.name ?: entry.address, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text(entry.direction + " • " + entry.result + " • " + showDuration(entry.durationSeconds.toInt()), color = p.secondary, fontSize = 10.sp)
                                    Text(SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(entry.timestamp)), color = p.secondary, fontSize = 10.sp)
                                }
                                IconButton(onClick = { number = entry.address.substringAfter(':').substringBefore('@'); tab = "dial" }) { Icon(Icons.Default.Call, "Call back", tint = p.accent) }
                                IconButton(onClick = { onCopyCallAddress(entry.address) }) { Icon(Icons.Default.ContentCopy, "Copy", tint = p.secondary) }
                            }
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings), color = p.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.settings_subtitle), color = p.secondary, fontSize = 12.sp)
                        }
                        Surface(shape = CircleShape, color = p.accentSoft) {
                            Icon(Icons.Default.Settings, null, tint = p.accent, modifier = Modifier.padding(11.dp).size(22.dp))
                        }
                    }
                    Surface(shape = RoundedCornerShape(22.dp), color = p.surface, tonalElevation = 1.dp) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text("Appearance", color = p.text, fontWeight = FontWeight.SemiBold); Text("Choose your preferred theme", color = p.secondary, fontSize = 11.sp) }
                            FilterChip(selected = lightTheme, onClick = { lightTheme = true; context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putBoolean("light_theme", true).apply() }, label = { Text("Light") }, leadingIcon = { Icon(Icons.Default.LightMode, null) })
                            Spacer(Modifier.width(5.dp))
                            FilterChip(selected = !lightTheme, onClick = { lightTheme = false; context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putBoolean("light_theme", false).apply() }, label = { Text("Dark") }, leadingIcon = { Icon(Icons.Default.DarkMode, null) })
                        }
                    }
                    Surface(shape = RoundedCornerShape(18.dp), color = p.surface) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(stringResource(R.string.language), color = p.text, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = languageCode == "en", onClick = {
                                    languageCode = "en"
                                    context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putString("language", "en").apply()
                                    (context as? android.app.Activity)?.recreate()
                                }, label = { Text(stringResource(R.string.language_english)) })
                                FilterChip(selected = languageCode == "bn", onClick = {
                                    languageCode = "bn"
                                    context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putString("language", "bn").apply()
                                    (context as? android.app.Activity)?.recreate()
                                }, label = { Text(stringResource(R.string.language_bangla)) })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.bangla_digits), color = p.text, modifier = Modifier.weight(1f))
                                Switch(banglaDigits, { banglaDigits = it; context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().putBoolean("bangla_digits", it).apply() })
                            }
                            Text(stringResource(R.string.font_note), color = p.secondary, fontSize = 10.sp)
                            Divider(color = p.outline)
                            Text(stringResource(R.string.ringtone), color = p.text, fontWeight = FontWeight.SemiBold)
                            Text(ringtoneLabel, color = p.secondary, fontSize = 11.sp)
                            OutlinedButton(onClick = {
                                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = "audio/*"
                                }
                                ringtonePicker.launch(intent)
                            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.choose_ringtone)) }
                            Text("Select a 16-bit PCM WAV file. Other audio formats are not supported by Linphone.", color = p.secondary, fontSize = 10.sp)
                            OutlinedButton(onClick = {
                                ringtonePath = ""
                                ringtoneLabel = context.getString(R.string.default_ringtone)
                                context.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).edit().remove("ringtone_path").putString("ringtone_label", ringtoneLabel).apply()
                                onSetRingtone(null)
                            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.default_ringtone)) }
                        }
                    }
                    Surface(shape = RoundedCornerShape(18.dp), color = p.surface) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("SIP ACCOUNT", color = p.accent, fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
                            Text(registrationMessage, color = p.secondary, fontSize = 12.sp)
                            TextButton(onClick = { showFields = !showFields }) { Text(if (showFields) "Hide account details" else "Edit account details", color = p.accent) }
                            if (showFields) {
                                OutlinedTextField(username, { username = it }, label = { Text("SIP username") }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = dialFieldColors(p))
                                OutlinedTextField(password, { password = it }, label = { Text("SIP password") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(), colors = dialFieldColors(p))
                                OutlinedTextField(server, { server = it }, label = { Text("SIP server") }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = dialFieldColors(p))
                                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("SIP port") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = dialFieldColors(p))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("SIP over TLS", color = p.text, fontWeight = FontWeight.SemiBold)
                                        Text("Enable only if your provider supports TLS and the selected port.", color = p.secondary, fontSize = 10.sp)
                                    }
                                    Switch(checked = tlsEnabled, onCheckedChange = {
                                        tlsEnabled = it
                                        context.getSharedPreferences("aimcall_security", Context.MODE_PRIVATE).edit().putBoolean("tls", it).apply()
                                    })
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("SRTP media encryption", color = p.text, fontWeight = FontWeight.SemiBold)
                                        Text("Enable only if your provider negotiates SRTP.", color = p.secondary, fontSize = 10.sp)
                                    }
                                    Switch(checked = srtpEnabled, onCheckedChange = {
                                        srtpEnabled = it
                                        context.getSharedPreferences("aimcall_security", Context.MODE_PRIVATE).edit().putBoolean("srtp", it).apply()
                                    })
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("STUN / ICE", color = p.text, fontWeight = FontWeight.SemiBold)
                                        Text("Optional NAT traversal. Use the STUN server supplied by your provider.", color = p.secondary, fontSize = 10.sp)
                                    }
                                }
                                OutlinedTextField(stunServer, { stunServer = it; context.getSharedPreferences("aimcall_network", Context.MODE_PRIVATE).edit().putString("stun_server", it).apply() }, label = { Text("STUN server (e.g. stun.example.com:3478)") }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = dialFieldColors(p))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Enable STUN", color = p.text, modifier = Modifier.weight(1f))
                                    Switch(stunEnabled, { stunEnabled = it; context.getSharedPreferences("aimcall_network", Context.MODE_PRIVATE).edit().putBoolean("stun", it).apply() })
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Enable ICE", color = p.text, modifier = Modifier.weight(1f))
                                    Switch(iceEnabled, { iceEnabled = it; context.getSharedPreferences("aimcall_network", Context.MODE_PRIVATE).edit().putBoolean("ice", it).apply() })
                                }
                                Button(onClick = { port.toIntOrNull()?.let { onRegister(username.trim(), password, server.trim(), it, tlsEnabled, srtpEnabled, stunEnabled, iceEnabled, stunServer.trim()) } }, enabled = !connected && username.isNotBlank() && password.isNotBlank() && server.isNotBlank() && (port.toIntOrNull()?.let { it in 1..65535 } == true), modifier = Modifier.fillMaxWidth()) { Text("Connect / Save account") }
                            }
                            if (savedAccounts.isNotEmpty()) {
                                Text("SAVED SIP ACCOUNTS", color = p.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                savedAccounts.forEach { saved ->
                                    OutlinedButton(
                                        onClick = {
                                            username = saved.username; password = saved.password; server = saved.domain; port = saved.port.toString()
                                            tlsEnabled = saved.tlsEnabled; srtpEnabled = saved.srtpEnabled; stunEnabled = saved.stunEnabled
                                            iceEnabled = saved.iceEnabled; stunServer = saved.stunServer
                                            if (!active) onRegister(saved.username, saved.password, saved.domain, saved.port, saved.tlsEnabled, saved.srtpEnabled, saved.stunEnabled, saved.iceEnabled, saved.stunServer)
                                        },
                                        enabled = !active, modifier = Modifier.fillMaxWidth()
                                    ) { Text("Use ${saved.username}@${saved.domain}") }
                                }
                            }
                            OutlinedButton(onClick = onReconnectAccount, enabled = !active, modifier = Modifier.fillMaxWidth()) { Text("Reconnect saved account") }
                            OutlinedButton(onClick = onDisconnect, enabled = connected && !active, modifier = Modifier.fillMaxWidth()) { Text("Disconnect account") }
                            OutlinedButton(onClick = { forgetConfirm = true }, enabled = !active, modifier = Modifier.fillMaxWidth()) { Text("Forget saved account", color = p.danger) }
                        }
                    }
                    Surface(shape = RoundedCornerShape(18.dp), color = p.surface) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("CALL HANDLING", color = p.accent, fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text("Call waiting", color = p.text, fontWeight = FontWeight.SemiBold); Text("Allow a second incoming call if your SIP provider supports it.", color = p.secondary, fontSize = 10.sp) }
                                Switch(callWaitingEnabled, { callWaitingEnabled = it; context.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE).edit().putBoolean("call_waiting", it).apply() })
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text("Do Not Disturb", color = p.text, fontWeight = FontWeight.SemiBold); Text("Automatically reject incoming calls while enabled.", color = p.secondary, fontSize = 10.sp) }
                                Switch(dndEnabled, { dndEnabled = it; context.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE).edit().putBoolean("dnd", it).apply() })
                            }
                            Text("BLOCKED NUMBERS", color = p.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(blockedNumberInput, { blockedNumberInput = it }, modifier = Modifier.weight(1f), label = { Text("Phone number") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), colors = dialFieldColors(p))
                                TextButton(onClick = { val value = normalizeDial(blockedNumberInput); if (value.isNotBlank()) { blockedNumbers = blockedNumbers + value; context.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE).edit().putStringSet("blocked_numbers", blockedNumbers).apply(); blockedNumberInput = "" } }) { Text("Block", color = p.accent) }
                            }
                            blockedNumbers.forEach { blocked -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(blocked, color = p.text, modifier = Modifier.weight(1f)); TextButton(onClick = { blockedNumbers = blockedNumbers - blocked; context.getSharedPreferences("aimcall_call_policies", Context.MODE_PRIVATE).edit().putStringSet("blocked_numbers", blockedNumbers).apply() }) { Text("Remove", color = p.danger) } } }
                        }
                    }
                    Surface(shape = RoundedCornerShape(18.dp), color = p.surface) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("PRIVACY & DATA", color = p.accent, fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
                            Text("Account credentials, notes and call history are stored locally. SIP signalling and call audio are sent to your configured provider.", color = p.secondary, fontSize = 12.sp)
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aimsujon2.github.io/AimCall/privacy-policy.html")))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("View Privacy Policy") }
                            OutlinedButton(onClick = { clearConfirm = true }, enabled = callHistory.isNotEmpty()) { Text("Clear call history") }
                        }
                    }
                }
                }
            }

            // Keep navigation out of the way while the dedicated call screen is open.
            if (!active) Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(24.dp)).background(p.surface).padding(vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
            ) {
                DialNav("dial", "Keypad", Icons.Default.Dialpad, tab, p) { tab = it }
                DialNav("contacts", stringResource(R.string.contacts), Icons.Default.Contacts, tab, p) { tab = it }
                DialNav("recents", stringResource(R.string.recents), Icons.Default.History, tab, p) { tab = it }
                DialNav("recordings", stringResource(R.string.recordings), Icons.Default.LibraryMusic, tab, p) { tab = it }
                DialNav("settings", stringResource(R.string.settings), Icons.Default.Settings, tab, p) { tab = it }
            }
        }
    }

    if (showContactsRationale) AlertDialog(onDismissRequest = { showContactsRationale = false }, title = { Text("Allow contacts access?") }, text = { Text("AimCall reads contact names and phone numbers only to match caller IDs and let you dial people saved on this phone. Contacts are processed locally and are not uploaded.") }, confirmButton = { TextButton(onClick = { showContactsRationale = false; permission.launch(Manifest.permission.READ_CONTACTS) }) { Text("Continue") } }, dismissButton = { TextButton(onClick = { showContactsRationale = false }) { Text("Not now") } })
    if (forgetConfirm) AlertDialog(
        onDismissRequest = { forgetConfirm = false }, title = { Text("Forget SIP account?") },
        text = { Text("Remove the saved SIP login from this device?") },
        confirmButton = { TextButton(onClick = { onForgetAccount(); username = ""; password = ""; forgetConfirm = false }) { Text("Forget", color = p.danger) } },
        dismissButton = { TextButton(onClick = { forgetConfirm = false }) { Text("Cancel") } }
    )
    if (clearConfirm) AlertDialog(
        onDismissRequest = { clearConfirm = false }, title = { Text("Clear call history?") },
        confirmButton = { TextButton(onClick = { onClearCallHistory(); clearConfirm = false }) { Text("Clear", color = p.danger) } },
        dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("Cancel") } }
    )
}


@Composable
private fun InCallPanel(
    p: DialPalette, inCall: Boolean, incoming: Boolean, elapsed: Int,
    isMuted: Boolean, isSpeakerOn: Boolean, isHeld: Boolean, isRecording: Boolean, recordingFilePath: String,
    onToggleRecording: () -> Unit, banglaDigits: Boolean, showKeypad: Boolean, note: String,
    audioEndpoints: List<com.aimcall.telecom.AudioEndpoint>, currentAudioEndpointId: String?,
    onAnswer: () -> Unit, onHangUp: () -> Unit, onToggleMute: () -> Unit, onToggleSpeaker: () -> Unit,
    onToggleHold: () -> Unit, onToggleKeypad: () -> Unit, onDigit: (Char) -> Unit,
    onNoteChange: (String) -> Unit, onSelectAudioEndpoint: (String) -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .background(if (p === LightDial) Brush.verticalGradient(listOf(Color(0xFFE2F4EA), Color(0xFFECE8F6))) else Brush.verticalGradient(listOf(p.background, p.surface)))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(88.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.78f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Person, null, tint = p.accent, modifier = Modifier.size(46.dp))
        }
        Text(
            if (incoming) stringResource(R.string.incoming_call) else if (isHeld) stringResource(R.string.on_hold) else if (inCall) stringResource(R.string.call_connected) else stringResource(R.string.calling),
            color = p.text, fontSize = 22.sp, fontWeight = FontWeight.Bold
        )
        Surface(shape = RoundedCornerShape(20.dp), color = Color.White.copy(alpha = 0.62f)) {
            Text(
                if (inCall) showDuration(elapsed, banglaDigits) else stringResource(R.string.sip_audio_call),
                color = p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)
            )
        }
        if (incoming) {
            Button(onClick = onAnswer, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E8E5A))) {
                Icon(Icons.Default.Call, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.answer))
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CallControlTile(stringResource(if (isMuted) R.string.unmute else R.string.mute), if (isMuted) Icons.Default.MicOff else Icons.Default.Mic, isMuted, p, onToggleMute, Modifier.weight(1f))
                    CallControlTile(stringResource(R.string.keypad), Icons.Default.Dialpad, showKeypad, p, onToggleKeypad, Modifier.weight(1f))
                    CallControlTile(stringResource(R.string.speaker), Icons.Default.VolumeUp, isSpeakerOn, p, onToggleSpeaker, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CallControlTile(stringResource(if (isHeld) R.string.resume else R.string.hold), Icons.Default.Pause, isHeld, p, onToggleHold, Modifier.weight(1f))
                    Column(Modifier.weight(2f).clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.72f)).padding(horizontal = 12.dp, vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.VolumeUp, null, tint = p.accent, modifier = Modifier.size(21.dp))
                        Text(stringResource(R.string.audio_route), color = p.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        if (audioEndpoints.isNotEmpty()) {
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) {
                                    Text(audioEndpoints.firstOrNull { it.id == currentAudioEndpointId }?.name ?: stringResource(R.string.select), color = p.accent, maxLines = 1, fontSize = 11.sp)
                                }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    audioEndpoints.forEach { endpoint ->
                                        DropdownMenuItem(text = { Text(endpoint.name) }, onClick = { onSelectAudioEndpoint(endpoint.id); expanded = false })
                                    }
                                }
                            }
                        } else {
                            Text(if (isSpeakerOn) stringResource(R.string.speaker) else "Phone", color = p.secondary, fontSize = 10.sp)
                        }
                    }
                }
            }
            if (showKeypad) {
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = Color.White.copy(alpha = 0.65f)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("123", "456", "789", "*0#").forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { digit ->
                                    Box(Modifier.weight(1f).height(48.dp).clip(CircleShape).background(p.accentSoft).clickable { onDigit(digit) }, contentAlignment = Alignment.Center) {
                                        Text(if (banglaDigits) toBanglaDigits(digit.toString()) else digit.toString(), color = p.text, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Surface(
                Modifier.fillMaxWidth().clickable(enabled = inCall || isRecording, onClick = onToggleRecording),
                shape = RoundedCornerShape(18.dp), color = Color.White.copy(alpha = 0.68f)
            ) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FiberManualRecord, null, tint = if (isRecording) p.danger else p.secondary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("Call recording", color = p.text, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text(if (isRecording) "RECORDING • STOP" else "START RECORDING", color = if (isRecording) p.danger else p.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        if (isRecording) "Recording is active. Tap here to stop and save the file."
                        else if (recordingFilePath.isNotBlank()) "Saved locally: " + recordingFilePath.substringAfterLast('/')
                        else "Tap to record this call. The recording is stored in AimCall's app-specific Music folder. Get the other party's consent before recording.",
                        color = p.secondary, fontSize = 10.sp
                    )
                    if (!inCall && !isRecording) Text("Recording becomes available after the call connects.", color = p.secondary, fontSize = 10.sp)
                }
            }
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = Color.White.copy(alpha = 0.68f)) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Notes, null, tint = p.accent)
                        Spacer(Modifier.width(7.dp))
                        Text("Call notes", color = p.text, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(value = note, onValueChange = onNoteChange, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Write something about this call…") }, minLines = 2, maxLines = 4,
                        colors = dialFieldColors(p))
                }
            }
        }
        Button(onClick = onHangUp, modifier = Modifier.fillMaxWidth().height(58.dp),
            shape = RoundedCornerShape(30.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD93025), contentColor = Color.White)) {
            Icon(Icons.Default.CallEnd, null, modifier = Modifier.size(23.dp))
            Spacer(Modifier.width(9.dp)); Text(stringResource(R.string.end_call).uppercase(), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CallControlTile(
    label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean,
    p: DialPalette, onClick: () -> Unit, modifier: Modifier = Modifier
) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(if (selected) p.accentSoft else p.surface)
        .clickable(onClick = onClick).padding(vertical = 23.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = if (selected) p.accent else p.text, modifier = Modifier.size(31.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, color = if (selected) p.accent else p.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ContactRow(person: DialContact, p: DialPalette, isFavorite: Boolean, onToggleFavorite: () -> Unit, onPick: () -> Unit, onCall: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(p.surface).clickable { onPick() }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(39.dp).clip(CircleShape).background(p.accentSoft), contentAlignment = Alignment.Center) {
            Text(person.name.take(1).uppercase(), color = p.accent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(person.name, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(person.number, color = p.secondary, fontSize = 11.sp)
        }
        IconButton(onClick = onToggleFavorite) { Icon(Icons.Default.Star, "Toggle favorite", tint = if (isFavorite) p.accent else p.secondary) }
        IconButton(onClick = onCall) { Icon(Icons.Default.Call, "Call ${person.name}", tint = p.accent) }
    }
}

@Composable
private fun DialNav(id: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, current: String, p: DialPalette, onClick: (String) -> Unit) {
    val selected = id == current
    Column(Modifier.width(76.dp).clip(RoundedCornerShape(17.dp)).clickable { onClick(id) }.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected) p.accentSoft else Color.Transparent).padding(horizontal = 15.dp, vertical = 4.dp)
        ) { Icon(icon, null, tint = if (selected) p.accent else p.secondary, modifier = Modifier.size(19.dp)) }
        Text(label, color = if (selected) p.accent else p.secondary, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun dialFieldColors(p: DialPalette) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = p.accent, unfocusedBorderColor = p.outline, focusedLabelColor = p.accent,
    unfocusedLabelColor = p.secondary, cursorColor = p.accent, focusedTextColor = p.text,
    unfocusedTextColor = p.text, focusedContainerColor = p.surface, unfocusedContainerColor = p.surface
)

private fun loadDialContacts(context: Context): List<DialContact> {
    val values = linkedMapOf<String, DialContact>()
    runCatching {
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberColumn = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameColumn).orEmpty().ifBlank { "Unknown" }
                val number = cursor.getString(numberColumn).orEmpty()
                if (number.isNotBlank()) values.putIfAbsent(number, DialContact(name, number))
            }
        }
    }
    return values.values.toList()
}
private fun normalizeDial(value: String) = value.filter(Char::isDigit).let { digits -> if (digits.startsWith("880")) "0" + digits.drop(3) else digits }
private fun toE164Bangladesh(value: String): String {
    val digits = value.filter(Char::isDigit)
    return when {
        digits.startsWith("880") && digits.length >= 12 -> "+$digits"
        digits.startsWith("0") && digits.length == 11 -> "+88$digits"
        digits.startsWith("1") && digits.length == 10 -> "+880$digits"
        else -> value.trim()
    }
}
private fun showDuration(total: Int, bangla: Boolean = false): String {
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    val value = if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
    return if (bangla) toBanglaDigits(value) else value
}
private fun toBanglaDigits(value: String): String = value.map { ch ->
    if (ch in '0'..'9') (ch.code + 0x09E6 - 0x30).toChar() else ch
}.joinToString("")

@Composable
private fun RecordingLibraryScreen(p: DialPalette, context: Context) {
    val directory = remember { File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, "Music"), "AimCall") }
    var recordings by remember { mutableStateOf(directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in setOf("wav", "mka") }?.sortedByDescending { it.lastModified() } ?: emptyList()) }
    var playingPath by remember { mutableStateOf<String?>(null) }
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(Unit) { onDispose { runCatching { player.value?.stop() }; player.value?.release(); player.value = null } }
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text("Recordings", color = p.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("${recordings.size} saved call recordings", color = p.secondary, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        if (recordings.isEmpty()) Text("No recordings yet. Start recording during a connected call.", color = p.secondary, modifier = Modifier.padding(12.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recordings, key = { it.absolutePath }) { file ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(file.nameWithoutExtension, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        Text("${file.length() / 1024} KB • ${SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(file.lastModified()))}", color = p.secondary, fontSize = 10.sp)
                    }
                    IconButton(onClick = {
                        if (playingPath == file.absolutePath) { runCatching { player.value?.stop() }; player.value?.release(); player.value = null; playingPath = null }
                        else {
                            runCatching { player.value?.release() }
                            player.value = MediaPlayer().apply { setDataSource(file.absolutePath); setOnCompletionListener { playingPath = null; release(); player.value = null }; prepare(); start() }
                            playingPath = file.absolutePath
                        }
                    }) { Icon(if (playingPath == file.absolutePath) Icons.Default.Stop else Icons.Default.PlayArrow, "Play or stop", tint = p.accent) }
                    IconButton(onClick = {
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "audio/wav"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Share recording"))
                    }) { Icon(Icons.Default.Share, "Share recording", tint = p.secondary) }
                    IconButton(onClick = { file.delete(); recordings = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in setOf("wav", "mka") }?.sortedByDescending { it.lastModified() } ?: emptyList() }) { Icon(Icons.Default.Delete, "Delete recording", tint = p.danger) }
                }
            }
        }
    }
}
