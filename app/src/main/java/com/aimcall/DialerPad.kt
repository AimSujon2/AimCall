package com.aimcall

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class DialerContact(val name: String, val number: String)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DialerPad(
    callHistory: List<CallHistoryEntry>,
    registrationStatus: String,
    activeCall: Boolean,
    onCall: (String) -> Unit
) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val dialerKeySurface = if (darkTheme) Color(0xFF26364A) else Color(0xFFE8EDF4)
    val dialerText = if (darkTheme) Color(0xFFF4F7FB) else Color(0xFF172033)
    val dialerMuted = if (darkTheme) Color(0xFF9BAEC3) else Color(0xFF64748B)
    val dialerError = if (darkTheme) Color(0xFFFF7A88) else Color(0xFFB3261E)
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current
    val prefs = remember { context.getSharedPreferences("aimcall_dialer_settings", 0) }
    var number by rememberSaveable { mutableStateOf("") }
    var keypadVisible by rememberSaveable { mutableStateOf(true) }
    var showPermissionRationale by remember { mutableStateOf(false) }
    var contactsPermissionDenied by rememberSaveable { mutableStateOf(false) }
    var contactsPermissionGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) }
    var contacts by remember { mutableStateOf<List<DialerContact>>(emptyList()) }
    var showBengaliDigits by remember { mutableStateOf(prefs.getBoolean("bengali_digits", false)) }
    var keypadTones by remember { mutableStateOf(prefs.getBoolean("keypad_tones", true)) }
    var clipboardNumber by remember { mutableStateOf<String?>(null) }

    val toneGenerator = remember { runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 45) }.getOrNull() }
    androidx.compose.runtime.DisposableEffect(toneGenerator) {
        onDispose { toneGenerator?.release() }
    }

    val hasContactsPermission = contactsPermissionGranted

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        contactsPermissionDenied = !granted
        contactsPermissionGranted = granted
        if (!granted) contacts = emptyList()
    }

    LaunchedEffect(number, contactsPermissionGranted) {
        if (contactsPermissionGranted) {
            contacts = withContext(Dispatchers.IO) {
                runCatching {
                    val result = mutableListOf<DialerContact>()
                    val projection = arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    )
                    val selection = if (number.filter(Char::isDigit).isNotEmpty()) {
                        "${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
                    } else null
                    val args = if (selection != null) arrayOf("%${number.filter(Char::isDigit).takeLast(8)}%") else null
                    context.contentResolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        projection, selection, args,
                        "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE NOCASE ASC"
                    )?.use { cursor ->
                        val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                        val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                        while (cursor.moveToNext() && result.size < 40) {
                            val name = cursor.getString(nameIndex).orEmpty()
                            val phone = cursor.getString(numberIndex).orEmpty()
                            if (name.isNotBlank() && phone.isNotBlank()) result.add(DialerContact(name, phone))
                        }
                    }
                    result.distinctBy { normalizePhone(it.number) }.take(30)
                }.getOrDefault(emptyList())
            }
        }
    }

    LaunchedEffect(Unit) {
        val clip = clipboard.getText()?.text?.toString().orEmpty()
        clipboardNumber = clip.takeIf { looksLikePhone(it) }?.let(::cleanDialString)
    }

    if (showPermissionRationale) {
        AlertDialog(
            onDismissRequest = { showPermissionRationale = false },
            title = { Text("Allow contact suggestions?") },
            text = { Text("AimCall reads contact names and phone numbers only to show matching suggestions while you type. Contacts stay on this device and are not uploaded.") },
            confirmButton = {
                TextButton(onClick = {
                    showPermissionRationale = false
                    permissionLauncher.launch(android.Manifest.permission.READ_CONTACTS)
                }) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPermissionRationale = false
                    contactsPermissionDenied = true
                    contacts = emptyList()
                }) { Text("Not now") }
            }
        )
    }

    val recentNumbers = remember(callHistory) {
        callHistory.sortedByDescending { it.timestamp }
            .map { it.address }
            .filter { it.isNotBlank() && !it.startsWith("sip:", true) }
            .distinctBy(::normalizePhone)
            .take(5)
    }
    val matchingContacts = remember(contacts, number) {
        val digits = normalizePhone(number)
        if (digits.isBlank()) contacts.take(8)
        else contacts.filter { normalizePhone(it.number).contains(digits.takeLast(8)) }.take(6)
    }
    val isRegistered = registrationStatus == org.linphone.core.RegistrationState.Ok.name
    val displayNumber = formatDialerNumber(number, showBengaliDigits)
    val lastDialed = recentNumbers.firstOrNull() ?: callHistory.sortedByDescending { it.timestamp }.firstOrNull()?.address

    fun playKeyTone(key: Char) {
        if (!keypadTones) return
        val tone = when (key) {
            '0' -> ToneGenerator.TONE_DTMF_0
            '1' -> ToneGenerator.TONE_DTMF_1
            '2' -> ToneGenerator.TONE_DTMF_2
            '3' -> ToneGenerator.TONE_DTMF_3
            '4' -> ToneGenerator.TONE_DTMF_4
            '5' -> ToneGenerator.TONE_DTMF_5
            '6' -> ToneGenerator.TONE_DTMF_6
            '7' -> ToneGenerator.TONE_DTMF_7
            '8' -> ToneGenerator.TONE_DTMF_8
            '9' -> ToneGenerator.TONE_DTMF_9
            '*' -> ToneGenerator.TONE_DTMF_S
            '#' -> ToneGenerator.TONE_DTMF_P
            else -> ToneGenerator.TONE_DTMF_0
        }
        toneGenerator?.startTone(tone, 110)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Surface(color = if (isRegistered) androidx.compose.ui.graphics.Color(0xFF145A43) else dialerKeySurface, shape = CircleShape) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(if (isRegistered) androidx.compose.ui.graphics.Color(0xFF31D69A) else dialerError))
            }
            Text(if (isRegistered) "SIP registered" else "SIP not registered", color = dialerMuted, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { keypadVisible = !keypadVisible }) {
                Icon(if (keypadVisible) Icons.Default.Contacts else Icons.Default.Keyboard, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(if (keypadVisible) "Contacts" else "Keypad", fontSize = 11.sp)
            }
        }

        Text("RECENT NUMBERS", color = dialerTextVariant, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (recentNumbers.isEmpty()) {
                Text("No recent numbers", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            } else recentNumbers.forEach { recent ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = CircleShape,
                    modifier = Modifier.combinedClickable(
                        onClick = { number = recent; if (isRegistered && !activeCall) onCall(cleanDialString(recent)) },
                        onLongClick = { number = recent; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    )
                ) {
                    Text(formatDialerNumber(recent, showBengaliDigits), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BoxWithConstraints(modifier = Modifier.weight(1f).height(54.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = displayNumber.ifBlank { "Enter phone number" },
                    color = if (displayNumber.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    fontSize = if (displayNumber.isBlank()) 18.sp else (maxWidth.value / displayNumber.length.coerceAtLeast(1) * 1.65f).coerceIn(12f, 28f).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Dialed number $displayNumber" }
                )
            }
            if (clipboardNumber != null) {
                TextButton(onClick = {
                    number = clipboardNumber.orEmpty()
                    clipboardNumber = null
                }) {
                    Icon(Icons.Default.ContentPaste, contentDescription = "Paste number")
                    Text("Paste", fontSize = 11.sp)
                }
            }
        }

        if (number.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val intent = Intent(Intent.ACTION_INSERT).apply {
                        type = ContactsContract.Contacts.CONTENT_TYPE
                        putExtra(ContactsContract.Intents.Insert.PHONE, cleanDialString(number))
                    }
                    runCatching { context.startActivity(intent) }
                }) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Add to contacts", fontSize = 11.sp)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { number = "" }) { Text("Clear", fontSize = 11.sp) }
            }
        }

        if (matchingContacts.isNotEmpty() && (number.isNotBlank() || !keypadVisible)) {
            Text(if (number.isBlank()) "CONTACTS" else "MATCHING CONTACTS", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            matchingContacts.forEach { contact ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(CircleShape).combinedClickable(
                        onClick = { number = contact.number; if (isRegistered && !activeCall) onCall(cleanDialString(contact.number)) },
                        onLongClick = { number = contact.number; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    ).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(contact.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(formatDialerNumber(contact.number, showBengaliDigits), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Icon(Icons.Default.Call, contentDescription = "Call ${contact.name}", tint = androidx.compose.ui.graphics.Color(0xFF20B77B))
                }
            }
        } else if (!contactsPermissionDenied && !hasContactsPermission && (number.isNotBlank() || !keypadVisible)) {
            TextButton(onClick = { showPermissionRationale = true }) { Text("Enable contact suggestions", fontSize = 11.sp) }
        }

        if (keypadVisible) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                val gap = 10.dp
                val compactHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 520
                val keySize = minOf(if (compactHeight) 62.dp else 84.dp, (maxWidth - gap * 2) / 3).coerceAtLeast(48.dp)
                val keys = listOf(
                    listOf("1" to "", "2" to "ABC", "3" to "DEF"),
                    listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
                    listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
                    listOf("*" to "", "0" to "+", "#" to "")
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compactHeight) 5.dp else 8.dp)
                ) {
                    keys.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                            row.forEach { (digit, letters) ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f),
                                    shape = CircleShape,
                                    modifier = Modifier.size(keySize).semantics { contentDescription = "Key $digit $letters" }
                                        .combinedClickable(
                                            onClick = {
                                                number += digit
                                                playKeyTone(digit.first())
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            },
                                            onLongClick = {
                                                if (digit == "0") {
                                                    number += "+"
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                } else if (digit == "*") {
                                                    number += "*"
                                                }
                                            }
                                        )
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Text(digit, color = MaterialTheme.colorScheme.onSurface, fontSize = (keySize.value * 0.34f).sp, fontWeight = FontWeight.Medium)
                                        if (letters.isNotEmpty()) Text(letters, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 8.sp, letterSpacing = 1.sp)
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Spacer(Modifier.size(64.dp))
                        Surface(
                            color = androidx.compose.ui.graphics.Color(0xFF18A86D),
                            shape = CircleShape,
                            modifier = Modifier.size(64.dp).semantics { contentDescription = "Call number" }
                                .combinedClickable(
                                    onClick = {
                                        val target = number.ifBlank { lastDialed.orEmpty() }
                                        if (target.isNotBlank() && isRegistered && !activeCall) {
                                            number = target
                                            onCall(cleanDialString(target))
                                        }
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onLongClick = {
                                        val target = number.ifBlank { lastDialed.orEmpty() }
                                        if (target.isNotBlank() && isRegistered && !activeCall) onCall(cleanDialString(target))
                                    }
                                )
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Call, contentDescription = "Call", tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(29.dp))
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape,
                            modifier = Modifier.size(64.dp).semantics { contentDescription = "Delete last digit; long press to clear all" }
                                .combinedClickable(
                                    onClick = { if (number.isNotEmpty()) number = number.dropLast(1) },
                                    onLongClick = { number = ""; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                                )
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Backspace, contentDescription = "Backspace", tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("বাংলা সংখ্যা", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Show digits in Bengali numerals", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
            Switch(checked = showBengaliDigits, onCheckedChange = {
                showBengaliDigits = it
                prefs.edit().putBoolean("bengali_digits", it).apply()
            })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Keypad tones", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Play a soft tone when a key is pressed", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
            Switch(checked = keypadTones, onCheckedChange = {
                keypadTones = it
                prefs.edit().putBoolean("keypad_tones", it).apply()
            })
        }
    }
}

private fun cleanDialString(value: String): String {
    if (value.contains("@") || value.startsWith("sip:", true)) return value.trim()
    return value.replace(Regex("[\\s()\\-]"), "")
}

private fun normalizePhone(value: String): String = value.filter(Char::isDigit).takeLast(11)

private fun looksLikePhone(value: String): Boolean =
    value.count(Char::isDigit) >= 6 && value.none { it.isLetter() && it !in "+#" }

private fun formatDialerNumber(value: String, bengali: Boolean): String {
    val cleaned = cleanDialString(value)
    val formatted = when {
        cleaned.startsWith("+880") && cleaned.length == 14 -> "+880 ${cleaned.substring(4, 8)}-${cleaned.substring(8)}"
        cleaned.startsWith("01") && cleaned.length == 11 -> "${cleaned.substring(0, 5)}-${cleaned.substring(5)}"
        else -> cleaned
    }
    if (!bengali) return formatted
    val digits = "0123456789"
    val bn = "০১২৩৪৫৬৭৮৯"
    return formatted.map { char -> val index = digits.indexOf(char); if (index >= 0) bn[index] else char }.joinToString("")
}
