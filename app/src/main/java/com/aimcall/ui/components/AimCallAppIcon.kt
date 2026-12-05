package com.aimcall.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AimCallAppIcon(
    modifier: Modifier = Modifier,
    size: Dp = 120.dp,
    showLabel: Boolean = true
) {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF022ECF),
            Color(0xFF0122B3),
            Color(0xFF0120AB)
        )
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.22f))
            .background(bgBrush)
            .padding(size * 0.14f),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Canvas(
                modifier = Modifier.size(if (showLabel) size * 0.44f else size * 0.58f)
            ) {
                val w = this.size.width
                val h = this.size.height

                val handsetPath = Path().apply {
                    moveTo(w * 0.18f, h * 0.16f)
                    cubicTo(w * 0.23f, h * 0.10f, w * 0.31f, h * 0.11f, w * 0.35f, h * 0.18f)
                    lineTo(w * 0.43f, h * 0.31f)
                    cubicTo(w * 0.46f, h * 0.36f, w * 0.45f, h * 0.42f, w * 0.40f, h * 0.46f)
                    lineTo(w * 0.35f, h * 0.50f)
                    cubicTo(w * 0.40f, h * 0.60f, w * 0.48f, h * 0.68f, w * 0.58f, h * 0.73f)
                    lineTo(w * 0.62f, h * 0.68f)
                    cubicTo(w * 0.66f, h * 0.63f, w * 0.72f, h * 0.62f, w * 0.77f, h * 0.65f)
                    lineTo(w * 0.90f, h * 0.73f)
                    cubicTo(w * 0.97f, h * 0.77f, w * 0.98f, h * 0.85f, w * 0.92f, h * 0.90f)
                    lineTo(w * 0.84f, h * 0.96f)
                    cubicTo(w * 0.77f, h * 1.01f, w * 0.67f, h * 1.02f, w * 0.58f, h * 0.98f)
                    cubicTo(w * 0.32f, h * 0.86f, w * 0.14f, h * 0.68f, w * 0.02f, h * 0.42f)
                    cubicTo(-w * 0.02f, h * 0.33f, -w * 0.01f, h * 0.23f, w * 0.04f, h * 0.16f)
                    close()
                }
                drawPath(path = handsetPath, color = Color.White)

                val strokeWidth = w * 0.095f

                drawArc(
                    color = Color.White,
                    startAngle = -90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.48f, h * 0.22f),
                    size = Size(w * 0.56f, h * 0.56f),
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                drawArc(
                    color = Color.White,
                    startAngle = -90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.34f, h * 0.04f),
                    size = Size(w * 0.92f, h * 0.92f),
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }

            if (showLabel) {
                Spacer(modifier = Modifier.height(size * 0.05f))
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = Color.White)) {
                            append("Aim")
                        }
                        withStyle(SpanStyle(color = Color(0xFF59D0FD))) {
                            append("Call")
                        }
                    },
                    fontSize = (size.value * 0.165f).sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
            }
        }
    }
}
