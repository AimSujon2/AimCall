package com.aimcall

import android.Manifest
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.linphone.core.Call
import org.linphone.core.RegistrationState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DialBackground = Color(0xFF07111F)
private val DialSurface = Color(0xFF122238)
private val DialRaised = Color(0xFF1B3048)
private val DialAccent = Color(0xFF54E3C2)
private val DialText = Color(0xFFF3F7FC)
private val DialSecondary = Color(0xFF9AAEC3)
private val DialDanger = Color(0xFFFF657D)
private data class DialContact(val name: String, val number: String)

@Composable
fun AimCallScreenModern(
    registrationStatus: String, registrationMessage: String, callStatus: String, callMessage: String,
    isMuted: Boolean, audioEndpoints: List<com.aimcall.telecom.AudioEndpoint>, currentAudioEndpointId: String?,
    callHistory: List<CallHistoryEntry>, onCopyCallAddress: (String) -> Unit, onExportCallHistory: () -> Unit,
    onClearCallHistory: () -> Unit, onDeleteCallHistoryEntry: (Int) -> Unit,
    onSelectAudioEndpoint: (String) -> Unit, onToggleMute: () -> Unit, onCall: (String) -> Unit,
    onAnswer: () -> Unit, onHangUp: () -> Unit, onSendDtmf: (Char) -> Unit,
    onRegister: (String, String, String, Int) -> Unit, onReconnectAccount: () -> Unit,
    onDisconnect: () -> Unit, onForgetAccount: () -> Unit
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf("dial") }
    var number by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var contacts by remember { mutableStateOf<List<DialContact>>(emptyList()) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("103.170.231.10") }
    var port by remember { mutableStateOf("5060") }
    var showFields by remember { mutableStateOf(true) }
    var forgetConfirm by remember { mutableStateOf(false) }
    var clearConfirm by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    val connected = registrationStatus == RegistrationState.Ok.name
    val active = callStatus !in listOf("IDLE", Call.State.End.name, Call.State.Released.name, Call.State.Error.name)
    val inCall = callStatus == Call.State.StreamsRunning.name
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 75) }.getOrNull() }
    DisposableEffect(tone) { onDispose { tone?.release() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) contacts = loadDialContacts(context)
    }
    LaunchedEffect(tab) {
        if (tab == "contacts" && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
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
        tone?.startTone(sound, 110)
        if (inCall) onSendDtmf(digit) else number += digit
    }
    Surface(Modifier.fillMaxSize(), color = DialBackground) {
        Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF102B43), DialBackground, Color(0xFF080F1B))))) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("AimCall", color = DialText, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                    Text("SMART SIP DIALER", color = DialAccent, fontSize = 9.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                }
                Text(if (connected) "● ONLINE" else "● OFFLINE", color = if (connected) DialAccent else DialSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            if (active) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(17.dp)).background(DialSurface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PhoneInTalk, null, tint = DialAccent)
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (inCall) "Call connected" else if (callStatus == Call.State.IncomingReceived.name) "Incoming call" else "Calling…", color = DialText, fontWeight = FontWeight.SemiBold)
                        Text(if (inCall) showDuration(elapsed) else callMessage, color = DialSecondary, fontSize = 11.sp)
                    }
                    if (callStatus == Call.State.IncomingReceived.name) IconButton(onClick = onAnswer) { Icon(Icons.Default.Call, "Answer", tint = DialAccent) }
                    IconButton(onClick = onHangUp) { Icon(Icons.Default.CallEnd, "End call", tint = DialDanger) }
                }
                if (inCall) Row(Modifier.padding(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = isMuted, onClick = onToggleMute, label = { Text(if (isMuted) "Muted" else "Mute") }, leadingIcon = { Icon(if (isMuted) Icons.Default.MicOff else Icons.Default.Mic, null) })
                    audioEndpoints.forEach { ep -> FilterChip(selected = ep.id == currentAudioEndpointId, onClick = { onSelectAudioEndpoint(ep.id) }, label = { Text(ep.name.take(12)) }) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    "dial" -> Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(if (inCall) "IN-CALL KEYPAD" else "ENTER NUMBER", color = DialSecondary, fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(DialSurface).padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (number.isBlank()) "Enter phone number" else number, Modifier.weight(1f), color = if (number.isBlank()) DialSecondary else DialText, fontSize = 24.sp, maxLines = 1)
                            IconButton(onClick = { if (number.isNotEmpty()) number = number.dropLast(1) }) { Icon(Icons.Default.Backspace, "Delete", tint = DialSecondary) }
                        }
                        listOf("123", "456", "789", "*0#").forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                row.forEach { digit ->
                                    Column(Modifier.weight(1f).height(66.dp).clip(RoundedCornerShape(19.dp)).background(Brush.verticalGradient(listOf(DialRaised, DialSurface))).clickable { pressKey(digit) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Text(digit.toString(), color = DialText, fontSize = 25.sp, fontWeight = FontWeight.Medium)
                                        val letters = when (digit) { '2' -> "ABC"; '3' -> "DEF"; '4' -> "GHI"; '5' -> "JKL"; '6' -> "MNO"; '7' -> "PQRS"; '8' -> "TUV"; '9' -> "WXYZ"; '0' -> "+"; else -> "" }
                                        if (letters.isNotEmpty()) Text(letters, color = DialSecondary, fontSize = 8.sp, letterSpacing = 1.sp)
                                    }
                                }
                            }
                        }
                        Box(Modifier.size(66.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF65E8C7), Color(0xFF16A889)))).clickable(enabled = connected && number.isNotBlank() && !active) { onCall(number.trim()) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Call, "Call", tint = Color(0xFF06251F), modifier = Modifier.size(29.dp))
                        }
                        if (!connected) Text("Connect your SIP account in Settings to call.", color = DialSecondary, fontSize = 11.sp)
                    }
                    "contacts" -> Column(Modifier.fillMaxSize().padding(17.dp)) {
                        Text("Contacts", color = DialText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search contacts") }, singleLine = true, colors = dialFieldColors())
                        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (!allowed) {
                            Text("Allow access to browse and call your phone contacts.", color = DialSecondary, modifier = Modifier.padding(12.dp))
                            Button(onClick = { permission.launch(Manifest.permission.READ_CONTACTS) }) { Text("Allow contacts") }
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                items(contacts.filter { it.name.contains(search, true) || it.number.contains(search) }) { person ->
                                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DialSurface).clickable { number = person.number; tab = "dial" }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) { Text(person.name, color = DialText, fontWeight = FontWeight.SemiBold); Text(person.number, color = DialSecondary, fontSize = 12.sp) }
                                        IconButton(onClick = { number = person.number; tab = "dial"; if (connected && !active) onCall(person.number) }) { Icon(Icons.Default.Call, "Call contact", tint = DialAccent) }
                                    }
                                }
                            }
                        }
                    }
                    "recents" -> Column(Modifier.fillMaxSize().padding(17.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column { Text("Recent calls", color = DialText, fontSize = 23.sp, fontWeight = FontWeight.Bold); Text(callHistory.size.toString() + " saved calls", color = DialSecondary, fontSize = 11.sp) }
                            TextButton(onClick = onExportCallHistory) { Text("EXPORT", color = DialAccent) }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            items(callHistory) { entry ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DialSurface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.address, color = DialText, fontWeight = FontWeight.SemiBold)
                                        Text(entry.direction + " • " + entry.result + " • " + showDuration(entry.durationSeconds.toInt()), color = DialSecondary, fontSize = 10.sp)
                                        Text(SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(entry.timestamp)), color = DialSecondary, fontSize = 10.sp)
                                    }
                                    IconButton(onClick = { number = entry.address.substringAfter(':').substringBefore('@'); tab = "dial" }) { Icon(Icons.Default.Call, "Call back", tint = DialAccent) }
                                    IconButton(onClick = { onCopyCallAddress(entry.address) }) { Icon(Icons.Default.ContentCopy, "Copy", tint = DialSecondary) }
                                }
                            }
                        }
                    }
                    else -> Column(Modifier.fillMaxSize().padding(17.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Settings", color = DialText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Text(registrationMessage, color = if (connected) DialAccent else DialSecondary, fontSize = 12.sp)
                        OutlinedButton(onClick = { showFields = !showFields }, modifier = Modifier.fillMaxWidth()) { Text(if (showFields) "Hide SIP account" else "Edit SIP account") }
                        if (showFields) {
                            OutlinedTextField(username, { username = it }, label = { Text("SIP username") }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = dialFieldColors())
                            OutlinedTextField(password, { password = it }, label = { Text("SIP password") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(), colors = dialFieldColors())
                            OutlinedTextField(server, { server = it }, label = { Text("SIP server") }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = dialFieldColors())
                            OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("SIP port") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = dialFieldColors())
                            Button(onClick = { port.toIntOrNull()?.let { onRegister(username.trim(), password, server.trim(), it) } }, enabled = !connected && username.isNotBlank() && password.isNotBlank() && server.isNotBlank() && (port.toIntOrNull()?.let { it in 1..65535 } == true), modifier = Modifier.fillMaxWidth()) { Text("Connect account") }
                        }
                        OutlinedButton(onClick = onReconnectAccount, enabled = !active, modifier = Modifier.fillMaxWidth()) { Text("Reconnect saved account") }
                        OutlinedButton(onClick = onDisconnect, enabled = connected && !active, modifier = Modifier.fillMaxWidth()) { Text("Disconnect account") }
                        OutlinedButton(onClick = { forgetConfirm = true }, enabled = !active, modifier = Modifier.fillMaxWidth()) { Text("Forget saved account", color = DialDanger) }
                        HorizontalDivider(color = DialRaised)
                        Text("Privacy & data", color = DialText, fontWeight = FontWeight.SemiBold)
                        Text("SIP credentials and call history stay in encrypted local app storage.", color = DialSecondary, fontSize = 12.sp)
                        OutlinedButton(onClick = { clearConfirm = true }, enabled = callHistory.isNotEmpty()) { Text("Clear call history") }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().background(Color(0xF20B1726)).padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                DialNav("dial", "Dial", Icons.Default.Dialpad, tab) { tab = it }
                DialNav("contacts", "Contacts", Icons.Default.Contacts, tab) { tab = it }
                DialNav("recents", "Recents", Icons.Default.History, tab) { tab = it }
                DialNav("settings", "Settings", Icons.Default.Settings, tab) { tab = it }
            }
        }
    }
    if (forgetConfirm) AlertDialog(onDismissRequest = { forgetConfirm = false }, title = { Text("Forget SIP account?") }, text = { Text("Remove the saved SIP login from this device?") }, confirmButton = { TextButton(onClick = { onForgetAccount(); username = ""; password = ""; forgetConfirm = false }) { Text("Forget", color = DialDanger) } }, dismissButton = { TextButton(onClick = { forgetConfirm = false }) { Text("Cancel") } })
    if (clearConfirm) AlertDialog(onDismissRequest = { clearConfirm = false }, title = { Text("Clear call history?") }, confirmButton = { TextButton(onClick = { onClearCallHistory(); clearConfirm = false }) { Text("Clear", color = DialDanger) } }, dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("Cancel") } })
}

@Composable
private fun DialNav(id: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, current: String, onClick: (String) -> Unit) {
    val selected = id == current
    Column(Modifier.width(76.dp).clip(RoundedCornerShape(12.dp)).clickable { onClick(id) }.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = if (selected) DialAccent else DialSecondary, modifier = Modifier.size(21.dp))
        Text(label, color = if (selected) DialAccent else DialSecondary, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}
@Composable
private fun dialFieldColors() = OutlinedTextFieldDefaults.colors(focusedBorderColor = DialAccent, unfocusedBorderColor = DialRaised, focusedLabelColor = DialAccent, unfocusedLabelColor = DialSecondary, cursorColor = DialAccent, focusedTextColor = DialText, unfocusedTextColor = DialText)
private fun loadDialContacts(context: Context): List<DialContact> {
    val values = linkedMapOf<String, DialContact>()
    runCatching {
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")?.use { cursor ->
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
private fun showDuration(total: Int): String {
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
}
