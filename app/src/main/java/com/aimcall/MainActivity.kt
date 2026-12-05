package com.aimcall

import android.os.Bundle
import android.content.ComponentName
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.SettingsVoice
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimcall.SipService
import com.aimcall.telecom.AudioEndpoint
import androidx.core.telecom.CallEndpointCompat
import org.linphone.core.Call
import org.linphone.core.RegistrationState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Background = Color(0xFF080F1B)
private val SurfaceColor = Color(0xFF111D2D)
private val SurfaceRaised = Color(0xFF17263A)
private val Accent = Color(0xFF48E0C0)
private val TextPrimary = Color(0xFFF4F7FB)
private val TextSecondary = Color(0xFF91A2B8)
private val Danger = Color(0xFFFF647C)
private val Warning = Color(0xFFFFC66D)

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val language = newBase.getSharedPreferences("aimcall_preferences", Context.MODE_PRIVATE).getString("language", "en") ?: "en"
        val configuration = Configuration(newBase.resources.configuration)
        configuration.setLocale(Locale.forLanguageTag(language))
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    private fun shareDiagnosticLogs() {
        Thread {
            try {
                val command = arrayOf(
                    "logcat", "-d", "-v", "threadtime", "-s",
                    "AimCall-Audio:I", "AimCall-SIP:I", "AimCall-TelecomAudio:I", "*:S"
                )
                val raw = ProcessBuilder(*command).redirectErrorStream(true).start().inputStream.bufferedReader().use { it.readText() }
                val secretPatterns = listOf(
                    Regex("(?i)(password|passwd|authorization|proxy-authorization|auth[_ -]?info|access[_ -]?token|refresh[_ -]?token)\\s*[:=]\\s*[^\\s,;]+"),
                    Regex("(?i)(sip:[^\\s:@]+:)[^\\s@]+@")
                )
                val safe = secretPatterns.fold(raw) { text, regex -> regex.replace(text) { "<redacted>" } }
                val directory = File(cacheDir, "diagnostics").apply { mkdirs() }
                val file = File(directory, "AimCall_Diagnostics_${System.currentTimeMillis()}.log")
                file.writeText("AimCall diagnostic export (passwords and authorization values filtered)\n\n$safe")
                runOnUiThread {
                    val uri = FileProvider.getUriForFile(this, packageName + ".fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, getString(R.string.diagnostics_subject))
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, getString(R.string.send_diagnostics)))
                }
            } catch (error: Exception) {
                runOnUiThread { callMessage = "Could not export diagnostics: ${error.message ?: "unknown error"}" }
            }
        }.start()
    }
    private var sipService: SipService? = null
    private var serviceBound = false
    private var callStatus by mutableStateOf("IDLE")
    private var callMessage by mutableStateOf("Ready when you are")
    private var isMuted by mutableStateOf(false)
    private var isSpeakerOn by mutableStateOf(false)
    private var isHeld by mutableStateOf(false)
    private var audioEndpoints by mutableStateOf<List<AudioEndpoint>>(emptyList())
    private var currentAudioEndpointId by mutableStateOf<String?>(null)
    private var registrationStatus by mutableStateOf("NOT CONNECTED")
    private var registrationMessage by mutableStateOf("Add your SIP account to get started")
    private var callHistory by mutableStateOf<List<CallHistoryEntry>>(emptyList())
    private var currentCallAddress by mutableStateOf("")
    private var currentCallNote by mutableStateOf("")
    private var isRecording by mutableStateOf(false)
    private var recordingFilePath by mutableStateOf("")
    private val callNotesStore by lazy { CallNotesStore(this) }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? SipService.LocalBinder ?: return
            sipService = localBinder.service()
            serviceBound = true
            sipService?.setCallbacks(
                onRegistrationChanged = { state, message ->
                    runOnUiThread {
                        registrationStatus = if (state == RegistrationState.Progress) "REGISTERING" else state.name
                        registrationMessage = message
                    }
                },
                onCallChanged = { call, state, message ->
                    runOnUiThread {
                        if (call != null) {
                            val address = runCatching { call.remoteAddress?.asStringUriOnly().orEmpty() }.getOrDefault("")
                            if (address.isNotBlank() && address != currentCallAddress) {
                                currentCallAddress = address
                                currentCallNote = runCatching { callNotesStore.getNote(address) }.getOrDefault("")
                                recordingFilePath = ""
                                isRecording = false
                            }
                        }
                        callStatus = state?.name ?: "IDLE"
                        callMessage = message
                        isHeld = state == Call.State.Paused
                        if (state == Call.State.End || state == Call.State.Released || state == Call.State.Error) {
                            isRecording = false
                            isMuted = false
                            isSpeakerOn = false
                            isHeld = false
                        }
                    }
                },
                onAudioEndpointsChanged = { endpoints, current ->
                    runOnUiThread {
                        audioEndpoints = endpoints
                        currentAudioEndpointId = current?.id
                    }
                },
                onSpeakerStateChanged = { enabled ->
                    runOnUiThread { isSpeakerOn = enabled }
                },
                onHistoryChanged = { entries ->
                    runOnUiThread { callHistory = entries }
                }
            )
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                sipService?.prepareForExternalCalls()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            sipService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (FirebaseApp.getApps(this).isNotEmpty()) {
            FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(true)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
                REQUEST_BLUETOOTH_CONNECT
            )
        }
        startService(Intent(this, SipService::class.java))
        serviceBound = bindService(
            Intent(this, SipService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Background,
                    surface = SurfaceColor,
                    primary = Accent,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                AimCallScreenModern(
                    registrationStatus = registrationStatus,
                    registrationMessage = registrationMessage,
                    callStatus = callStatus,
                    callMessage = callMessage,
                    isMuted = isMuted,
                    isSpeakerOn = isSpeakerOn,
                    isHeld = isHeld,
                    audioEndpoints = audioEndpoints,
                    currentAudioEndpointId = currentAudioEndpointId,
                    callHistory = callHistory,
                    currentCallNote = currentCallNote,
                    isRecording = isRecording,
                    recordingFilePath = recordingFilePath,
                    onToggleRecording = {
                        try {
                            if (isRecording) {
                                recordingFilePath = checkNotNull(sipService) { "SIP service is starting" }.stopCallRecording().orEmpty()
                                isRecording = false
                            } else {
                                recordingFilePath = checkNotNull(sipService) { "SIP service is starting" }.startCallRecording()
                                isRecording = true
                            }
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not change recording state"
                        }
                    },
                    onSaveCallNote = { note ->
                        currentCallNote = note
                        runCatching { callNotesStore.saveNote(currentCallAddress, note) }
                            .onFailure { callMessage = it.message ?: "Could not save call note securely" }
                    },
                    onCopyCallAddress = { address ->
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Call address", address))
                        callMessage = "Number copied"
                    },
                    onExportCallHistory = {
                        if (callHistory.isEmpty()) {
                            callMessage = "There is no call history to export"
                        } else {
                            fun csv(value: String) = "\"${value.replace("\"", "\"\"")}\""
                            val rows = buildList {
                                add("Direction,Address,Date and time,Duration seconds,Result")
                                callHistory.forEach { entry ->
                                    val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(entry.timestamp))
                                    add(listOf(entry.direction, entry.address, date, entry.durationSeconds.toString(), entry.result).joinToString(",") { csv(it) })
                                }
                            }
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/csv"
                                putExtra(Intent.EXTRA_SUBJECT, "AimCall call history")
                                putExtra(Intent.EXTRA_TEXT, rows.joinToString("\n"))
                            }
                            startActivity(Intent.createChooser(shareIntent, "Export call history"))
                        }
                    },
                    onClearCallHistory = {
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.clearCallHistory()
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not clear call history"
                        }
                    },
                    onDeleteCallHistoryEntry = { index ->
                        try {
                            val removed = checkNotNull(sipService) { "SIP service is starting" }
                                .deleteCallHistoryEntry(index)
                            if (!removed) callMessage = "This call record is no longer available"
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not delete call record"
                        }
                    },
                    onSelectAudioEndpoint = { endpointId ->
                        try {
                            val selected = checkNotNull(sipService) { "SIP service is starting" }
                                .selectAudioEndpoint(endpointId)
                            if (!selected) callMessage = "Audio route is not ready yet. Try again."
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not change audio route"
                        }
                    },
                    onToggleMute = {
                        try {
                            val next = !isMuted
                            checkNotNull(sipService) { "SIP service is starting" }.setMuted(next)
                            isMuted = next
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not change microphone state"
                        }
                    },
                    onToggleSpeaker = {
                        try {
                            val next = !isSpeakerOn
                            checkNotNull(sipService) { "SIP service is starting" }.setSpeakerEnabled(next)
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not change speaker output"
                        }
                    },
                    onCall = { destination ->
                        if (!hasMicrophonePermission()) {
                            ActivityCompat.requestPermissions(
                                this,
                                arrayOf(Manifest.permission.RECORD_AUDIO),
                                REQUEST_MICROPHONE
                            )
                        } else {
                            try {
                                checkNotNull(sipService) { "SIP service is starting" }.makeCall(destination)
                                callStatus = Call.State.OutgoingInit.name
                                callMessage = "Starting your call…"
                            } catch (error: Exception) {
                                callStatus = "ERROR"
                                callMessage = error.message ?: "Call could not be started"
                            }
                        }
                    },
                    onAnswer = {
                        if (!hasMicrophonePermission()) {
                            ActivityCompat.requestPermissions(
                                this,
                                arrayOf(Manifest.permission.RECORD_AUDIO),
                                REQUEST_MICROPHONE
                            )
                        } else {
                            try {
                                checkNotNull(sipService) { "SIP service is starting" }.answerCall()
                            } catch (error: Exception) {
                                callStatus = "ERROR"
                                callMessage = error.message ?: "Could not answer the call"
                            }
                        }
                    },
                    onHangUp = {
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.declineOrHangUp()
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not end the call"
                        }
                    },
                    onToggleHold = {
                        try {
                            val next = !isHeld
                            checkNotNull(sipService) { "SIP service is starting" }.setCallHeld(next)
                            isHeld = next
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not change hold state"
                        }
                    },
                    onSendDtmf = { digit ->
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.sendDtmf(digit)
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not send keypad tone"
                        }
                    },
                    onRegister = { username, password, domain, port, tlsEnabled, srtpEnabled, stunEnabled, iceEnabled, stunServer ->
                        registrationStatus = "REGISTERING"
                        registrationMessage = "Connecting securely to your SIP provider…"
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.register(username.trim(), password, domain.trim(), port, tlsEnabled, srtpEnabled, stunEnabled, iceEnabled, stunServer)
                        } catch (error: Exception) {
                            registrationStatus = "ERROR"
                            registrationMessage = error.message ?: "SIP connection failed"
                        }
                    },
                    onReconnectAccount = {
                        registrationStatus = "REGISTERING"
                        registrationMessage = "Reconnecting to your saved SIP account…"
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.reconnectSavedAccount()
                        } catch (error: Exception) {
                            registrationStatus = "ERROR"
                            registrationMessage = error.message ?: "Could not reconnect SIP account"
                        }
                    },
                    onDisconnect = {
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.unregister()
                            registrationStatus = "DISCONNECTED"
                            registrationMessage = "SIP account disconnected"
                            callStatus = "IDLE"
                            callMessage = "Ready when you are"
                            isMuted = false
                        } catch (error: Exception) {
                            registrationMessage = error.message ?: "Could not disconnect SIP account"
                        }
                    },
                    onShareDiagnostics = { shareDiagnosticLogs() },
                    onSetRingtone = { path -> runCatching { sipService?.setCustomRingtone(path) } },
                    onForgetAccount = {
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.forgetAccount()
                            registrationStatus = "DISCONNECTED"
                            registrationMessage = "Saved SIP account removed from this device"
                            callStatus = "IDLE"
                            callMessage = "Ready when you are"
                            isMuted = false
                        } catch (error: Exception) {
                            registrationMessage = error.message ?: "Could not remove saved SIP account"
                        }
                    }
                )
            }
        }
        maybePromptBatteryOptimizationExemption()
    }

    private fun maybePromptBatteryOptimizationExemption() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) return
        val prefs = getSharedPreferences("aimcall_first_run", Context.MODE_PRIVATE)
        if (prefs.getBoolean("battery_prompt_shown", false)) return
        prefs.edit().putBoolean("battery_prompt_shown", true).apply()
        if (getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return

        android.app.AlertDialog.Builder(this)
            .setTitle("Allow background call delivery")
            .setMessage("For more reliable incoming SIP calls, exclude AimCall from battery optimization. Xiaomi, OPPO and Samsung devices may also require Auto-start or Unrestricted battery use to be enabled manually.")
            .setNegativeButton("Not now", null)
            .setNeutralButton("OEM autostart") { _, _ -> openOemBackgroundSettings() }
            .setPositiveButton("Battery exemption") { _, _ ->
                val request = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = android.net.Uri.parse("package:$packageName")
                }
                runCatching { startActivity(request) }.onFailure {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
            }
            .show()
    }

    private fun openOemBackgroundSettings() {
        val manufacturer = android.os.Build.MANUFACTURER.lowercase(Locale.ROOT)
        val intent = when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") ->
                Intent("miui.intent.action.OP_AUTO_START").setPackage("com.miui.securitycenter")
            manufacturer.contains("oppo") || manufacturer.contains("realme") ->
                Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"))
            manufacturer.contains("samsung") ->
                Intent("android.settings.APP_BATTERY_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", packageName)
            else -> Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$packageName")
            }
        }
        runCatching { startActivity(intent) }.onFailure {
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = android.net.Uri.parse("package:$packageName")
                })
            }
        }
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        if (serviceBound) sipService?.prepareForExternalCalls()
    }

    override fun onDestroy() {
        sipService?.setCallbacks(null, null, null, null)
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_MICROPHONE = 1001
        private const val REQUEST_BLUETOOTH_CONNECT = 1002
    }
}

@Composable
private fun AimCallScreen(
    registrationStatus: String,
    registrationMessage: String,
    callStatus: String,
    callMessage: String,
    isMuted: Boolean,
    audioEndpoints: List<AudioEndpoint>,
    currentAudioEndpointId: String?,
    callHistory: List<CallHistoryEntry>,
    onCopyCallAddress: (String) -> Unit,
    onExportCallHistory: () -> Unit,
    onClearCallHistory: () -> Unit,
    onDeleteCallHistoryEntry: (Int) -> Unit,
    onSelectAudioEndpoint: (String) -> Unit,
    onToggleMute: () -> Unit,
    onCall: (String) -> Unit,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onSendDtmf: (Char) -> Unit,
    onRegister: (String, String, String, Int) -> Unit,
    onReconnectAccount: () -> Unit,
    onDisconnect: () -> Unit,
    onForgetAccount: () -> Unit
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("103.170.231.10") }
    var portText by remember { mutableStateOf("5060") }
    var destination by remember { mutableStateOf("") }
    var showAccountFields by remember { mutableStateOf(true) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var showClearHistoryConfirmation by remember { mutableStateOf(false) }
    var showForgetAccountConfirmation by remember { mutableStateOf(false) }
    var pendingDeleteHistoryIndex by remember { mutableStateOf<Int?>(null) }
    var historySearch by remember { mutableStateOf("") }
    var historyFilter by remember { mutableStateOf("ALL") }
    var historyNewestFirst by remember { mutableStateOf(true) }

    LaunchedEffect(callStatus) {
        if (callStatus == Call.State.StreamsRunning.name) {
            elapsedSeconds = 0
            while (true) {
                delay(1_000)
                elapsedSeconds += 1
            }
        } else if (callStatus in listOf(
                "IDLE", Call.State.End.name, Call.State.Released.name, Call.State.Error.name
            )
        ) {
            elapsedSeconds = 0
        }
    }

    if (showClearHistoryConfirmation) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showClearHistoryConfirmation = false },
            title = { Text("Clear call history?") },
            text = { Text("This will permanently delete all saved recent calls from this device.") },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onClearCallHistory()
                        showClearHistoryConfirmation = false
                    }
                ) { Text("Clear", color = Danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showClearHistoryConfirmation = false }) {
                    Text("Cancel", color = Accent)
                }
            },
            containerColor = SurfaceColor,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary
        )
    }

    pendingDeleteHistoryIndex?.let { selectedIndex ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDeleteHistoryIndex = null },
            title = { Text("Delete this call?") },
            text = { Text("This call record will be permanently removed from your recent calls.") },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onDeleteCallHistoryEntry(selectedIndex)
                        pendingDeleteHistoryIndex = null
                    }
                ) { Text("Delete", color = Danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingDeleteHistoryIndex = null }) {
                    Text("Cancel", color = Accent)
                }
            },
            containerColor = SurfaceColor,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary
        )
    }

    if (showForgetAccountConfirmation) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showForgetAccountConfirmation = false },
            title = { Text("Forget SIP account?") },
            text = { Text("This will disconnect AimCall and permanently remove the encrypted SIP username, password and server details saved on this device.") },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onForgetAccount()
                        username = ""
                        password = ""
                        server = "103.170.231.10"
                        portText = "5060"
                        showAccountFields = true
                        showForgetAccountConfirmation = false
                    }
                ) { Text("Forget account", color = Danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showForgetAccountConfirmation = false }) {
                    Text("Cancel", color = Accent)
                }
            },
            containerColor = SurfaceColor,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary
        )
    }

    val connected = registrationStatus == RegistrationState.Ok.name
    val activeCall = callStatus !in listOf(
        "IDLE", Call.State.End.name, Call.State.Released.name, Call.State.Error.name
    )
    val callLabel = when (callStatus) {
        Call.State.OutgoingInit.name, Call.State.OutgoingProgress.name -> "Calling…"
        Call.State.OutgoingRinging.name -> "Ringing"
        Call.State.Connected.name -> "Connected"
        Call.State.StreamsRunning.name -> "In call"
        Call.State.IncomingReceived.name -> "Incoming call"
        Call.State.End.name, Call.State.Released.name -> "Call ended"
        Call.State.Error.name, "ERROR" -> "Call failed"
        else -> "Ready to call"
    }
    val callTint = when (callStatus) {
        Call.State.StreamsRunning.name, Call.State.Connected.name -> Accent
        Call.State.IncomingReceived.name -> Warning
        Call.State.Error.name, "ERROR" -> Danger
        else -> TextSecondary
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("AimCall", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                    Text("YOUR SIP CALLING SPACE", fontSize = 10.sp, letterSpacing = 2.sp, color = Accent, fontWeight = FontWeight.Bold)
                }
                Surface(color = if (connected) Color(0xFF123A36) else SurfaceRaised, shape = CircleShape) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier.size(7.dp),
                            color = if (connected) Accent else TextSecondary,
                            shape = CircleShape
                        ) {}
                        Spacer(Modifier.width(7.dp))
                        Text(if (connected) "ONLINE" else "OFFLINE", fontSize = 10.sp, color = if (connected) Accent else TextSecondary, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceColor)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("CALL", color = TextSecondary, fontSize = 10.sp, letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold)
                            Text(callLabel, color = callTint, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            if (callStatus == Call.State.StreamsRunning.name) {
                                Text(
                                    "Duration  ${formatCallDuration(elapsedSeconds)}",
                                    color = Accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Surface(color = SurfaceRaised, shape = CircleShape, modifier = Modifier.size(54.dp)) {
                            Icon(
                                imageVector = if (activeCall) Icons.Default.PhoneInTalk else Icons.Default.Call,
                                contentDescription = null,
                                tint = callTint,
                                modifier = Modifier.padding(15.dp)
                            )
                        }
                    }
                    Text(
                        when (callStatus) {
                            Call.State.OutgoingInit.name, Call.State.OutgoingProgress.name -> "Your call is being sent to the network."
                            Call.State.OutgoingRinging.name -> "The other phone is ringing. Waiting for an answer."
                            Call.State.Connected.name, Call.State.StreamsRunning.name -> "The call is connected. You can speak now."
                            Call.State.IncomingReceived.name -> "Someone is calling your SIP account."
                            Call.State.Error.name, "ERROR" -> callMessage.ifBlank { "Please check the connection and try again." }
                            else -> "Enter a phone number below to start a call."
                        },
                        color = TextSecondary,
                        fontSize = 13.sp
                    )
                    if (callStatus == Call.State.OutgoingInit.name || callStatus == Call.State.OutgoingProgress.name) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
                            Text("Connecting call…", color = Accent, fontSize = 12.sp)
                        }
                    }
                    OutlinedTextField(
                        value = destination,
                        onValueChange = { destination = it },
                        label = { Text("Phone number or SIP URI") },
                        placeholder = { Text("Enter destination") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = aimTextFieldColors()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { onCall(destination.trim()) },
                            enabled = connected && destination.isNotBlank() && !activeCall,
                            modifier = Modifier.weight(1f).height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Background)
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(7.dp))
                            Text("Call", fontWeight = FontWeight.Bold)
                        }
                        if (callStatus == Call.State.IncomingReceived.name) {
                            Button(
                                onClick = onAnswer,
                                modifier = Modifier.weight(1f).height(50.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16865F))
                            ) { Text("Answer", fontWeight = FontWeight.Bold) }
                        }
                        Button(
                            onClick = onHangUp,
                            enabled = activeCall,
                            modifier = Modifier.weight(1f).height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF512433), contentColor = Color(0xFFFFA2B0))
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("End", fontWeight = FontWeight.Bold)
                        }
                    }
                    if (callStatus == Call.State.StreamsRunning.name) {
                        if (audioEndpoints.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AUDIO OUTPUT", color = TextSecondary, fontSize = 10.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold)
                                audioEndpoints.forEach { endpoint ->
                                    val endpointLabel = when (endpoint.type) {
                                        CallEndpointCompat.TYPE_EARPIECE -> "Phone earpiece"
                                        CallEndpointCompat.TYPE_SPEAKER -> "Speaker"
                                        CallEndpointCompat.TYPE_BLUETOOTH -> endpoint.name.ifBlank { "Bluetooth" }
                                        CallEndpointCompat.TYPE_WIRED_HEADSET -> endpoint.name.ifBlank { "Wired headset" }
                                        CallEndpointCompat.TYPE_STREAMING -> endpoint.name.ifBlank { "External audio" }
                                        else -> endpoint.name.ifBlank { "Audio device" }
                                    }
                                    Button(
                                        onClick = { onSelectAudioEndpoint(endpoint.id) },
                                        modifier = Modifier.fillMaxWidth().height(42.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (endpoint.id == currentAudioEndpointId) Color(0xFF174B43) else SurfaceRaised,
                                            contentColor = if (endpoint.id == currentAudioEndpointId) Accent else TextPrimary
                                        )
                                    ) {
                                        Text(
                                            if (endpoint.id == currentAudioEndpointId) "✓  $endpointLabel" else endpointLabel,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                        }
                        Button(
                            onClick = onToggleMute,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isMuted) Color(0xFF573B1C) else SurfaceRaised,
                                contentColor = if (isMuted) Warning else TextPrimary
                            )
                        ) {
                            Icon(if (isMuted) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (isMuted) "Microphone muted • Tap to unmute" else "Microphone on • Tap to mute")
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("IN-CALL KEYPAD", color = TextSecondary, fontSize = 10.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold)
                            DtmfKeypad(onDigit = onSendDtmf)
                            Text("Use these tones for IVR menus and extensions.", color = TextSecondary, fontSize = 10.sp)
                        }
                    }
                    if (callMessage.isNotBlank() && callStatus !in listOf(Call.State.StreamsRunning.name, Call.State.OutgoingInit.name, Call.State.OutgoingProgress.name)) {
                        Text(callMessage, color = TextSecondary, fontSize = 11.sp)
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceColor)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("CALL HISTORY", color = TextSecondary, fontSize = 10.sp, letterSpacing = 1.7.sp, fontWeight = FontWeight.Bold)
                            Text("Recent calls", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${callHistory.size} / 200", color = TextSecondary, fontSize = 11.sp)
                            if (callHistory.isNotEmpty()) {
                                TextButtonLabel("EXPORT") { onExportCallHistory() }
                                TextButtonLabel("CLEAR") { showClearHistoryConfirmation = true }
                            }
                        }
                    }
                    if (callHistory.isEmpty()) {
                        Text("Your recent calls will appear here.", color = TextSecondary, fontSize = 12.sp)
                    } else {
                        OutlinedTextField(
                            value = historySearch,
                            onValueChange = { historySearch = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("Search name or number", color = TextSecondary) },
                            shape = RoundedCornerShape(12.dp),
                            colors = aimTextFieldColors()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("ALL" to "All", "INCOMING" to "Incoming", "OUTGOING" to "Outgoing", "MISSED" to "Missed").forEach { (filter, label) ->
                                val selected = historyFilter == filter
                                androidx.compose.material3.FilterChip(
                                    selected = selected,
                                    onClick = { historyFilter = filter },
                                    label = { Text(label, fontSize = 10.sp) },
                                    colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF123A36),
                                        selectedLabelColor = Accent,
                                        labelColor = TextSecondary
                                    )
                                )
                            }
                        }
                        val incomingCount = callHistory.count { it.direction == "INCOMING" }
                        val outgoingCount = callHistory.count { it.direction == "OUTGOING" }
                        val missedCount = callHistory.count { it.result == "MISSED" }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("In: $incomingCount   Out: $outgoingCount   Missed: $missedCount", color = TextSecondary, fontSize = 11.sp)
                            androidx.compose.material3.TextButton(
                                onClick = { historyNewestFirst = !historyNewestFirst },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text(if (historyNewestFirst) "NEWEST ↓" else "OLDEST ↑", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        val visibleHistory = callHistory.mapIndexed { originalIndex, item -> originalIndex to item }
                            .filter { (_, item) ->
                                val address = item.address.removePrefix("sip:").substringBefore("@")
                                val matchesSearch = historySearch.isBlank() || address.contains(historySearch.trim(), ignoreCase = true) || item.address.contains(historySearch.trim(), ignoreCase = true)
                                val matchesFilter = when (historyFilter) {
                                    "INCOMING" -> item.direction == "INCOMING"
                                    "OUTGOING" -> item.direction == "OUTGOING"
                                    "MISSED" -> item.result == "MISSED"
                                    else -> true
                                }
                                matchesSearch && matchesFilter
                            }
                            .let { entries ->
                                if (historyNewestFirst) entries.sortedByDescending { it.second.timestamp }
                                else entries.sortedBy { it.second.timestamp }
                            }
                        if (visibleHistory.isEmpty()) {
                            Text("No calls match your search or filter.", color = TextSecondary, fontSize = 12.sp)
                        }
                        visibleHistory.forEachIndexed { index, (originalIndex, entry) ->
                            if (index > 0) androidx.compose.material3.HorizontalDivider(color = Color(0xFF26364B))
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    val directionLabel = if (entry.direction == "INCOMING") "Incoming" else "Outgoing"
                                    val displayAddress = entry.address.removePrefix("sip:").substringBefore("@")
                                    Text(displayAddress.ifBlank { "Unknown caller" }, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("$directionLabel  •  ${formatHistoryDate(entry.timestamp)}", color = TextSecondary, fontSize = 10.sp)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        val resultLabel = when (entry.result) {
                                            "MISSED" -> "Missed"
                                            "FAILED" -> "Failed"
                                            else -> if (entry.direction == "INCOMING") "Received" else "Dialed"
                                        }
                                        Text(resultLabel, color = if (entry.result == "MISSED" || entry.result == "FAILED") Danger else Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text("Duration  ${formatCallDuration(entry.durationSeconds.toInt())}", color = TextSecondary, fontSize = 10.sp)
                                    }
                                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                        androidx.compose.material3.TextButton(
                                            onClick = { onCall(entry.address) },
                                            enabled = connected && !activeCall,
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                                        ) {
                                            Text("CALL", color = if (connected && !activeCall) Accent else TextSecondary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                        androidx.compose.material3.TextButton(
                                            onClick = { onCopyCallAddress(entry.address) },
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                                        ) {
                                            Text("COPY", color = TextSecondary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    androidx.compose.material3.TextButton(
                                        onClick = { pendingDeleteHistoryIndex = originalIndex },
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                                    ) {
                                        Text("×", color = TextSecondary, fontSize = 22.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceColor)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("SIP ACCOUNT", color = TextSecondary, fontSize = 10.sp, letterSpacing = 1.7.sp, fontWeight = FontWeight.Bold)
                            Text(if (connected) "Account connected" else "Set up your account", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextButtonLabel(if (showAccountFields) "HIDE" else "EDIT") { showAccountFields = !showAccountFields }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(color = if (connected) Color(0xFF123A36) else SurfaceRaised, shape = CircleShape) {
                            Icon(Icons.Default.SettingsVoice, contentDescription = null, tint = if (connected) Accent else TextSecondary, modifier = Modifier.padding(9.dp).size(18.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(if (connected) "Registered with provider" else registrationStatus.replace('_', ' '), color = if (connected) Accent else TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(registrationMessage, color = TextSecondary, fontSize = 11.sp)
                        }
                    }
                    if (registrationStatus == RegistrationState.Failed.name ||
                        registrationStatus == RegistrationState.Cleared.name ||
                        registrationStatus == "ERROR"
                    ) {
                        Button(
                            onClick = onReconnectAccount,
                            enabled = !activeCall,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF174B43),
                                contentColor = Accent
                            )
                        ) {
                            Text("Reconnect saved account", fontWeight = FontWeight.Bold)
                        }
                    }
                    if (registrationStatus == "REGISTERING") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(15.dp), color = Accent, strokeWidth = 2.dp)
                            Text("SIP registration in progress…", color = Accent, fontSize = 11.sp)
                        }
                    }
                    if (showAccountFields) {
                        OutlinedTextField(
                            value = username, onValueChange = { username = it },
                            label = { Text("SIP username") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp),
                            colors = aimTextFieldColors()
                        )
                        OutlinedTextField(
                            value = password, onValueChange = { password = it },
                            label = { Text("SIP password") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp),
                            colors = aimTextFieldColors()
                        )
                        OutlinedTextField(
                            value = server, onValueChange = { server = it },
                            label = { Text("SIP server") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp),
                            colors = aimTextFieldColors()
                        )
                        OutlinedTextField(
                            value = portText, onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                            label = { Text("SIP port (5060 is an unverified default)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp),
                            colors = aimTextFieldColors()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { portText.toIntOrNull()?.let { onRegister(username.trim(), password, server.trim(), it) } },
                                enabled = !connected && registrationStatus != "REGISTERING" && username.isNotBlank() && password.isNotBlank() && server.isNotBlank() && (portText.toIntOrNull()?.let { it in 1..65535 } == true),
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Background)
                            ) { Text("Connect account", fontWeight = FontWeight.Bold) }
                            Button(
                                onClick = onDisconnect,
                                enabled = connected || registrationStatus == "REGISTERING",
                                modifier = Modifier.height(48.dp),
                                shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = SurfaceRaised, contentColor = TextPrimary)
                            ) { Text("Disconnect") }
                        }
                        Button(
                            onClick = { showForgetAccountConfirmation = true },
                            enabled = registrationStatus != "REGISTERING" && !activeCall,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF3A202B),
                                contentColor = Danger,
                                disabledContainerColor = SurfaceRaised,
                                disabledContentColor = TextSecondary
                            )
                        ) { Text("Forget saved SIP account", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceColor)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Text("PRIVACY & DATA", color = TextSecondary, fontSize = 10.sp, letterSpacing = 1.7.sp, fontWeight = FontWeight.Bold)
                    Text("Your data stays on this device", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text("SIP account credentials and recent call records are encrypted using AES-256-GCM with keys protected by Android Keystore.", color = TextSecondary, fontSize = 11.sp)
                    Text("AimCall keeps up to 200 recent call records locally. Call history is shared only when you choose Export. Clearing data cannot remove records already exported or shared outside the app.", color = TextSecondary, fontSize = 11.sp)
                    androidx.compose.material3.HorizontalDivider(color = Color(0xFF26364B))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Call history", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("${callHistory.size} saved records", color = TextSecondary, fontSize = 10.sp)
                        }
                        androidx.compose.material3.TextButton(
                            onClick = { showClearHistoryConfirmation = true },
                            enabled = callHistory.isNotEmpty()
                        ) { Text("CLEAR", color = if (callHistory.isNotEmpty()) Danger else TextSecondary, fontWeight = FontWeight.Bold) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Saved SIP account", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Remove encrypted login details from this device", color = TextSecondary, fontSize = 10.sp)
                        }
                        androidx.compose.material3.TextButton(
                            onClick = { showForgetAccountConfirmation = true },
                            enabled = !activeCall && registrationStatus != "REGISTERING"
                        ) { Text("FORGET", color = if (!activeCall && registrationStatus != "REGISTERING") Danger else TextSecondary, fontWeight = FontWeight.Bold) }
                    }
                    Text("Note: exported files, screenshots and data held by your SIP provider are outside AimCall's local data controls.", color = TextSecondary, fontSize = 9.sp)
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceRaised)
            ) {
                Column(modifier = Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("CURRENT NETWORK PROFILE", color = TextSecondary, fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
                    Text("UDP  •  60-second registration  •  STUN enabled", color = TextPrimary, fontSize = 12.sp)
                    Text("The configured SIP port has not yet been confirmed by the provider.", color = TextSecondary, fontSize = 10.sp)
                }
            }
            Text("AimCall • Built for clear, reliable SIP conversations", color = TextSecondary, fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp))
        }
    }
}

private fun formatHistoryDate(timestamp: Long): String =
    SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun formatCallDuration(totalSeconds: Int): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

@Composable
private fun TextButtonLabel(text: String, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick) {
        Text(text, color = Accent, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun aimTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Accent,
    unfocusedBorderColor = Color(0xFF33445B),
    focusedLabelColor = Accent,
    unfocusedLabelColor = TextSecondary,
    cursorColor = Accent,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary
)


@Composable
private fun DtmfKeypad(onDigit: (Char) -> Unit) {
    val keys = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("*", "0", "#")
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { key ->
                    Button(
                        onClick = { onDigit(key.single()) },
                        modifier = Modifier.weight(1f).height(54.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SurfaceRaised,
                            contentColor = TextPrimary
                        )
                    ) {
                        Text(key, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
