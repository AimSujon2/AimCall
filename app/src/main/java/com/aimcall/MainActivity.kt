package com.aimcall

import android.os.Bundle
import android.content.ComponentName
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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

internal val Background = Color(0xFF080F1B)
internal val SurfaceColor = Color(0xFF111D2D)
internal val SurfaceRaised = Color(0xFF17263A)
internal val Accent = Color(0xFF48E0C0)
internal val TextPrimary = Color(0xFFF4F7FB)
internal val TextSecondary = Color(0xFF91A2B8)
internal val Danger = Color(0xFFFF647C)
internal val Warning = Color(0xFFFFC66D)

class MainActivity : ComponentActivity() {
    private var sipService: SipService? = null
    private var serviceBound = false
    private var callStatus by mutableStateOf("IDLE")
    private var callMessage by mutableStateOf("Ready when you are")
    private var isMuted by mutableStateOf(false)
    private var audioEndpoints by mutableStateOf<List<AudioEndpoint>>(emptyList())
    private var currentAudioEndpointId by mutableStateOf<String?>(null)
    private var registrationStatus by mutableStateOf("NOT CONNECTED")
    private var registrationMessage by mutableStateOf("Add your SIP account to get started")
    private var callHistory by mutableStateOf<List<CallHistoryEntry>>(emptyList())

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
                onCallChanged = { _, state, message ->
                    runOnUiThread {
                        callStatus = state?.name ?: "IDLE"
                        callMessage = message
                        if (state == Call.State.End || state == Call.State.Released || state == Call.State.Error) {
                            isMuted = false
                        }
                    }
                },
                onAudioEndpointsChanged = { endpoints, current ->
                    runOnUiThread {
                        audioEndpoints = endpoints
                        currentAudioEndpointId = current?.id
                    }
                },
                onHistoryChanged = { entries ->
                    runOnUiThread { callHistory = entries }
                }
            )
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            sipService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startupPermissions = buildList {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (startupPermissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(
                this,
                startupPermissions.toTypedArray(),
                REQUEST_STARTUP_PERMISSIONS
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
                AimCallScreen(
                    registrationStatus = registrationStatus,
                    registrationMessage = registrationMessage,
                    callStatus = callStatus,
                    callMessage = callMessage,
                    isMuted = isMuted,
                    audioEndpoints = audioEndpoints,
                    currentAudioEndpointId = currentAudioEndpointId,
                    callHistory = callHistory,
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
                    onSendDtmf = { digit ->
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.sendDtmf(digit)
                        } catch (error: Exception) {
                            callMessage = error.message ?: "Could not send keypad tone"
                        }
                    },
                    onRegister = { username, password, domain, port ->
                        registrationStatus = "REGISTERING"
                        registrationMessage = "Connecting securely to your SIP provider…"
                        try {
                            checkNotNull(sipService) { "SIP service is starting" }.register(username.trim(), password, domain.trim(), port)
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
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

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
        private const val REQUEST_STARTUP_PERMISSIONS = 1002
    }
}

