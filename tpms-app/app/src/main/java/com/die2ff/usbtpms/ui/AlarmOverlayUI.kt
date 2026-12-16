package com.die2ff.usbtpms.ui

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.die2ff.usbtpms.R
import com.die2ff.usbtpms.TpmsManager
import com.die2ff.usbtpms.i18n.tireLabel

private val Surface2 = Color(0xFF1E2330)

/**
 * Full-screen, sticky alarm overlay.
 *
 * It is deliberately *not* a dialog that auto-dismisses: a real alarm often clears within
 * one or two frames (the sensor blips once, the receiver recovers), which used to leave the
 * driver with a beep and no explanation. This overlay keeps the tyre, the alarm type and the
 * exact readings of the moment it fired, until the user taps "Understood".
 */
@Composable
fun AlarmOverlayHost() {
    val overlay by TpmsManager.alarmOverlay.collectAsState()
    val info = overlay ?: return

    val inf = rememberInfiniteTransition(label = "alarm_overlay")
    val glow by inf.animateColor(
        initialValue = Color(0xFFE53935),
        targetValue = Color(0xFF7F0E0E),
        animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
        label = "glow"
    )

    Box(
        modifier = Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xF0200A0A), Color(0xF0080406)), radius = 1600f))
            .clickable { TpmsManager.dismissAlarmOverlay() }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = Color(0xFF1A0C0C),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(2.dp, glow),
            modifier = Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.92f)
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("⚠️", fontSize = 56.sp)
                Text(
                    stringResource(R.string.alarm_overlay_title),
                    color = Color(0xFFFF6B6B), fontSize = 26.sp, fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = tireLabel(info.tireName),
                    color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center
                )
                Surface(
                    color = Color(0x33FF5252),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x66FF5252)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = info.message,
                        color = Color(0xFFFFDAD6), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
                Text(
                    text = info.title,
                    color = Color(0xFFFFB4A9), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                Surface(color = Surface2.copy(alpha = 0.7f), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(R.string.alarm_overlay_details), color = Color(0xFF9FB0C0),
                            fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(info.details, color = Color(0xFFDDE6F0), fontSize = 14.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, lineHeight = 19.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.alarm_overlay_time, measuredAtText(info.timeMs, System.currentTimeMillis())),
                            color = Color(0xFF8899AA), fontSize = 13.sp)
                    }
                }

                Text(
                    stringResource(R.string.alarm_overlay_hint),
                    color = Color(0xFF8C7B7B), fontSize = 13.sp, textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { TpmsManager.dismissAlarmOverlay() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(0.8f).height(56.dp)
                ) {
                    Text(stringResource(R.string.alarm_overlay_dismiss), color = Color.White,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
