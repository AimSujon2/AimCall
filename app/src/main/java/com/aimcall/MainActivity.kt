package com.aimcall

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF0B1220)
private val Panel = Color(0xFF151F30)
private val Mint = Color(0xFF20D6B5)
private val Muted = Color(0xFF91A0B5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Ink, surface = Panel, primary = Mint,
                onBackground = Color.White, onSurface = Color.White
            )) {
                DialerScreen()
            }
        }
    }
}

@Composable
private fun DialerScreen() {
    var number by remember { mutableStateOf("") }
    val keys = listOf("1" to "", "2" to "ABC", "3" to "DEF",
        "4" to "GHI", "5" to "JKL", "6" to "MNO",
        "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
        "*" to "", "0" to "+", "#" to "")

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("AimCall", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("SIP SOFTPHONE", fontSize = 11.sp, color = Muted, letterSpacing = 2.sp)
                }
                Text("NOT CONNECTED", color = Muted, fontSize = 10.sp,
                    modifier = Modifier.padding(top = 10.dp))
            }
            Spacer(Modifier.height(46.dp))
            Text(if (number.isEmpty()) "Enter a number" else number,
                fontSize = 27.sp, color = if (number.isEmpty()) Muted else Color.White)
            Spacer(Modifier.height(22.dp))
            keys.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { (digit, letters) ->
                        Button(
                            onClick = { number += digit },
                            modifier = Modifier.padding(5.dp).weight(1f).height(68.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Panel)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(digit, fontSize = 25.sp, color = Color.White)
                                if (letters.isNotEmpty()) Text(letters, fontSize = 9.sp, color = Muted)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { if (number.isNotEmpty()) number = number.dropLast(1) },
                    modifier = Modifier.weight(1f).height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Panel)) {
                    Text("⌫", fontSize = 22.sp)
                }
                Button(onClick = { /* SIP calling will be connected in the SIP milestone. */ },
                    modifier = Modifier.weight(2f).height(54.dp), shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Mint)) {
                    Text("Call", color = Ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                Button(onClick = { number = "" },
                    modifier = Modifier.weight(1f).height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Panel)) {
                    Text("Clear", fontSize = 12.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            Text("Dialer preview • SIP engine not connected yet", color = Muted, fontSize = 11.sp)
        }
    }
}
