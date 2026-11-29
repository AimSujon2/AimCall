package com.aimcall

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aimcall.sip.SipEngine
import org.linphone.core.RegistrationState
import org.linphone.core.Call

private val Ink = Color(0xFF0B1220)
private val Panel = Color(0xFF151F30)
private val Mint = Color(0xFF20D6B5)
private val Muted = Color(0xFF91A0B5)

class MainActivity : ComponentActivity() {
    private lateinit var sipEngine: SipEngine
    private var callStatus by mutableStateOf("IDLE")
    private var callMessage by mutableStateOf("No active call")
    private var isMuted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sipEngine = SipEngine(
            applicationContext,
            onRegistrationChanged = { state, message ->
                runOnUiThread {
                    registrationStatus = state.name
                    registrationMessage = message
                }
            },
            onCallChanged = { _, state, message ->
                runOnUiThread {
                    callStatus = state?.name ?: "IDLE"
                    callMessage = message
                    if (state == Call.State.End || state == Call.State.Released || state == Call.State.Error) isMuted = false
                }
            }
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Ink, surface = Panel, primary = Mint,
                onBackground = Color.White, onSurface = Color.White
            )) {
                SipSetupScreen(
                    status = registrationStatus,
                    message = registrationMessage,
                    callStatus = callStatus,
                    callMessage = callMessage,
                    isMuted = isMuted,
                    onToggleMute = {
                        try {
                            isMuted = !isMuted
                            sipEngine.setMuted(isMuted)
                        } catch (error: Exception) {
                            isMuted = false
                            callMessage = error.message ?: "Mute unavailable"
                        }
                    },
                    onCall = { number ->
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1001)
                        } else {
                            try { sipEngine.makeCall(number) } catch (error: Exception) {
                                callStatus = "ERROR"
                                callMessage = error.message ?: "Call failed"
                            }
                        }
                    },
                    onAnswer = {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1001)
                        } else {
                            try { sipEngine.answerCall() } catch (error: Exception) {
                                callStatus = "ERROR"
                                callMessage = error.message ?: "Could not answer"
                            }
                        }
                    },
                    onHangUp = { sipEngine.declineOrHangUp() },
                    onRegister = { username, password, domain, port ->
                        registrationStatus = "REGISTERING"
                        registrationMessage = "Contacting SIP server…"
                        try {
                            sipEngine.register(username, password, domain, port)
                        } catch (error: Exception) {
                            registrationStatus = "ERROR"
                            registrationMessage = error.message ?: "Could not start SIP registration"
                        }
                    },
                    onDisconnect = {
                        sipEngine.unregister()
                        registrationStatus = "DISCONNECTED"
                        registrationMessage = "SIP account disconnected"
                    }
                )
            }
        }
    }

    private var registrationStatus by mutableStateOf("NOT CONNECTED")
    private var registrationMessage by mutableStateOf("Enter your ISP SIP account to connect")

    override fun onDestroy() {
        if (::sipEngine.isInitialized) sipEngine.unregister()
        super.onDestroy()
    }
}

@Composable
private fun SipSetupScreen(
    status: String,
    message: String,
    callStatus: String,
    callMessage: String,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onCall: (String) -> Unit,
    onAnswer: () -> Unit,
    onHangUp: () -> Unit,
    onRegister: (String, String, String, Int) -> Unit,
    onDisconnect: () -> Unit
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("103.170.231.10") }
    var portText by remember { mutableStateOf("5060") }
    var destination by remember { mutableStateOf("") }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("AimCall", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("SIP CALLING • PRIVATE & SIMPLE", fontSize = 10.sp, color = Mint, letterSpacing = 1.8.sp)
            Spacer(Modifier.height(8.dp))
            Surface(color = Panel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("SIP account", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    OutlinedTextField(
                        value = username, onValueChange = { username = it },
                        label = { Text("SIP username") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text("SIP password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = domain, onValueChange = { domain = it },
                        label = { Text("SIP server / domain") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = portText, onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                        label = { Text("SIP port (initial test: 5060)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { portText.toIntOrNull()?.let { onRegister(username.trim(), password, domain.trim(), it) } },
                            enabled = username.isNotBlank() && password.isNotBlank() && domain.isNotBlank() && (portText.toIntOrNull()?.let { it in 1..65535 } == true),
                            modifier = Modifier.weight(1f).height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Mint),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Connect", color = Ink, fontWeight = FontWeight.Bold) }
                        Button(
                            onClick = onDisconnect,
                            modifier = Modifier.height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF29364A)),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Disconnect", color = Color.White) }
                    }
                }
            }
            Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("CONNECTION STATUS", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
                    Text(status, color = if (status == RegistrationState.Ok.name) Mint else Color.White,
                        fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(message, color = Muted, fontSize = 12.sp)
                }
            }
            Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("CALL CONTROL", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
                    OutlinedTextField(
                        value = destination, onValueChange = { destination = it },
                        label = { Text("Phone number / SIP URI") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(callStatus, color = if (callStatus == Call.State.StreamsRunning.name) Mint else Color.White,
                        fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(callMessage, color = Muted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onCall(destination) },
                            enabled = destination.isNotBlank() && status == RegistrationState.Ok.name,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Mint)
                        ) { Text("Call", color = Ink, fontWeight = FontWeight.Bold) }
                        Button(
                            onClick = onAnswer,
                            enabled = callStatus == Call.State.IncomingReceived.name,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16865F))
                        ) { Text("Answer", color = Color.White) }
                        Button(
                            onClick = onToggleMute,
                            enabled = callStatus == Call.State.StreamsRunning.name,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF29364A))
                        ) { Text(if (isMuted) "Unmute" else "Mute", color = Color.White) }
                        Button(
                            onClick = onHangUp,
                            enabled = callStatus != "IDLE" && callStatus != Call.State.End.name && callStatus != Call.State.Released.name,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB8324A))
                        ) { Text("End", color = Color.White) }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                "Transport: UDP  •  Registration expiry: 60s  •  STUN: Zoiper default",
                color = Muted, fontSize = 11.sp
            )
            Text(
                "Credentials are used in memory for this session and are not saved by this build. Port 5060 is an unverified initial test value.",
                color = Muted, fontSize = 10.sp
            )
        }
    }
}
