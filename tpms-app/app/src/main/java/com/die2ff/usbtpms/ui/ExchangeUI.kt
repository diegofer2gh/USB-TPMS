package com.die2ff.usbtpms.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.die2ff.usbtpms.R
import com.die2ff.usbtpms.TpmsManager
import com.die2ff.usbtpms.i18n.TireNames
import com.die2ff.usbtpms.i18n.tireLabel

private val Surface0    = Color(0xFF0B0D14)
private val Surface1    = Color(0xFF161A24)
private val Surface2    = Color(0xFF1E2330)
private val Accent      = Color(0xFF4A90FF)
private val AccentGreen = Color(0xFF00E676)

/**
 * "Move sensors": tells the USB receiver that the sensors of two tyre positions have been
 * swapped (typically after rotating the wheels, e.g. the front wheels moved to the rear).
 *
 * The receiver keeps the sensor IDs, so nothing has to be removed, re-paired or unscrewed:
 * the command just re-assigns the two stored IDs to the new positions
 * (`55 AA 07 03 <pos1> <pos2>`), exactly like the original app did.
 */
@Composable
fun ExchangeUI(onBack: () -> Unit) {
    val sensorIds by TpmsManager.sensorIds.collectAsState()
    val isConnected by TpmsManager.isConnected.collectAsState()
    var first by remember { mutableStateOf<Int?>(null) }
    var second by remember { mutableStateOf<Int?>(null) }

    val positions = listOf(0x00, 0x01, 0x10, 0x11, 0x05)

    // Tapping a card fills the first free slot, tapping the selected one clears it.
    val onPick: (Int) -> Unit = { code ->
        when (code) {
            first -> first = null
            second -> second = null
            else -> if (first == null) first = code
                    else if (second == null) second = code
                    else { first = code; second = null }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize()
            .background(Surface0)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(16.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.exchange_title), color = Color.White,
                fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            Text(stringResource(R.string.exchange_help), color = Color(0xFF9999AA), fontSize = 15.sp)
            if (!isConnected) {
                Text(stringResource(R.string.exchange_not_connected), color = Color(0xFFFFD600),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }

            Text(stringResource(R.string.exchange_current_ids), color = Color(0xFF7788AA),
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            Column(
                modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                positions.forEach { code ->
                    val name = TireNames.forPosition(code) ?: return@forEach
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(TireNames.shortLabelRes(name)), color = Accent, fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(44.dp))
                        Text(tireLabel(name), color = Color(0xFFCCCCDD), fontSize = 15.sp,
                            modifier = Modifier.weight(1f))
                        Text(sensorIds[code] ?: "—", color = Color(0xFF88AACC), fontSize = 15.sp,
                            fontWeight = FontWeight.Medium)
                    }
                }
            }

            Text(stringResource(R.string.exchange_pick_two), color = Color(0xFF7788AA),
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    positions.filterIndexed { i, _ -> i % 2 == 0 }.forEach { code ->
                        ExchangeCard(code, sensorIds[code],
                            isSelected = code == first || code == second, onClick = { onPick(code) })
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    positions.filterIndexed { i, _ -> i % 2 == 1 }.forEach { code ->
                        ExchangeCard(code, sensorIds[code],
                            isSelected = code == first || code == second, onClick = { onPick(code) })
                    }
                }
            }

            val firstName = first?.let { TireNames.forPosition(it) }
            val secondName = second?.let { TireNames.forPosition(it) }
            Text(
                stringResource(R.string.exchange_selection,
                    firstName?.let { tireLabel(it) } ?: "—",
                    secondName?.let { tireLabel(it) } ?: "—"),
                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold
            )

            val canExchange = first != null && second != null && first != second && isConnected
            Button(
                onClick = {
                    val a = first
                    val b = second
                    if (a != null && b != null && a != b && TpmsManager.exchangeTyres(a, b)) {
                        first = null
                        second = null
                    }
                },
                enabled = canExchange,
                colors = ButtonDefaults.buttonColors(containerColor = Accent.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                Text(stringResource(R.string.exchange_confirm), color = Color.White,
                    fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }

            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = Surface2),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) { Text(stringResource(R.string.back_to_settings), color = Color.White, fontSize = 17.sp) }
        }
    }
}

@Composable
private fun ExchangeCard(
    positionCode: Int,
    sensorId: String?,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val name = TireNames.forPosition(positionCode) ?: return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) Accent.copy(alpha = 0.22f) else Surface1,
        border = androidx.compose.foundation.BorderStroke(
            1.5.dp, if (isSelected) AccentGreen else Color(0x22FFFFFF)),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(stringResource(TireNames.shortLabelRes(name)),
                color = if (isSelected) AccentGreen else Accent, fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Text(tireLabel(name), color = Color(0xFFCCCCDD), fontSize = 14.sp,
                textAlign = TextAlign.Center, maxLines = 1)
            Text(sensorId ?: "—", color = Color(0xFF88AACC), fontSize = 13.sp, maxLines = 1)
        }
    }
}
