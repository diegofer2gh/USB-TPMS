package com.die2ff.usbtpms.ui

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import com.die2ff.usbtpms.PairingState
import com.die2ff.usbtpms.PairingStep
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.die2ff.usbtpms.R
import com.die2ff.usbtpms.TpmsManager
import com.die2ff.usbtpms.i18n.TireNames
import com.die2ff.usbtpms.i18n.tireLabel

private val Surface0    = Color(0xFF0B0D14)
private val Surface1    = Color(0xFF161A24)
private val Surface2    = Color(0xFF1E2330)
private val Surface3    = Color(0xFF252A3A)
private val Accent      = Color(0xFF4A90FF)
private val AccentGreen = Color(0xFF00E676)

private val CompactPairingHeight = 620.dp

/** The five positions that can be paired, in on-screen order. */
private data class PairingPosition(val name: String, val code: Int)

private val TIRE_POSITIONS = listOf(
    PairingPosition(TireNames.FRONT_LEFT, 0),
    PairingPosition(TireNames.FRONT_RIGHT, 1),
    PairingPosition(TireNames.REAR_LEFT, 16),
    PairingPosition(TireNames.REAR_RIGHT, 17),
    PairingPosition(TireNames.SPARE, 5)
)

@Composable
fun PairingUI(onBack: () -> Unit, onPairPosition: (Int) -> Unit) {
    val pairingState by TpmsManager.pairingState.collectAsState()
    val sensorIds by TpmsManager.sensorIds.collectAsState()
    val scanState by TpmsManager.sensorScan.collectAsState()
    var editingPosition by remember { mutableStateOf<PairingPosition?>(null) }
    var clearingPosition by remember { mutableStateOf<PairingPosition?>(null) }

    LaunchedEffect(Unit) { TpmsManager.querySensorIds() }

    DisposableEffect(Unit) {
        TpmsManager.stopPairing()
        onDispose {
            TpmsManager.stopPairing()
            TpmsManager.stopSensorScan()
        }
    }
    Box(
        modifier = Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Surface1, Surface0), radius = 1000f))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(16.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompact = maxHeight < CompactPairingHeight
        Column(
            modifier = if (isCompact) Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                       else Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.pairing_title), color = Color.White, fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Button(
                    onClick = { TpmsManager.querySensorIds() },
                    colors = ButtonDefaults.buttonColors(containerColor = Surface3),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(44.dp)
                ) {
                    Text(stringResource(R.string.pairing_read_ids), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            WizardInstruction(pairingState)
            // Search for sensors that are present but not yet registered: we do not need
            // their ID beforehand, the receiver learns them while in pairing mode.
            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (scanState.active) TpmsManager.stopSensorScan()
                        else TpmsManager.startSensorScan()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (scanState.active) Color(0xFFC62828) else Accent.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Text(
                        if (scanState.active) stringResource(R.string.scan_stop)
                        else stringResource(R.string.scan_start),
                        color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                    )
                }
            }
            if (scanState.active) {
                val label = scanState.currentPosition?.let { pos ->
                    tireLabel(TireNames.forPosition(pos) ?: TireNames.FRONT_LEFT)
                } ?: ""
                Text(
                    stringResource(R.string.scan_progress, label, scanState.remainingSec),
                    color = Color(0xFFFFD600), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            } else if (scanState.found.isNotEmpty() || scanState.message != null) {
                Text(
                    stringResource(R.string.scan_finished, scanState.found.size),
                    color = AccentGreen, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            val handleCardClick: (Int) -> Unit = { pos ->
                if (pairingState is PairingState.Pairing && (pairingState as PairingState.Pairing).positionCode == pos)
                    TpmsManager.stopPairing()
                else
                    onPairPosition(pos)
            }
            Box(modifier = if (isCompact) Modifier.fillMaxWidth().height(330.dp)
                           else Modifier.weight(1f).fillMaxWidth()) {
                val activePos = when (pairingState) {
                    is PairingState.Pairing -> (pairingState as PairingState.Pairing).positionCode
                    is PairingState.Success -> (pairingState as PairingState.Success).positionCode
                    else -> null
                }
                val isSuccess = pairingState is PairingState.Success
                Box(modifier = Modifier.fillMaxHeight().align(Alignment.Center)) {
                    PairingCarOutline(activePositionCode = activePos, isSuccess = isSuccess)
                }
                Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PairingCard(TIRE_POSITIONS[0], sensorIds[0], pairingState, handleCardClick, { editingPosition = TIRE_POSITIONS[0] }, { clearingPosition = TIRE_POSITIONS[0] }, Modifier.weight(1f))
                        PairingCard(TIRE_POSITIONS[2], sensorIds[16], pairingState, handleCardClick, { editingPosition = TIRE_POSITIONS[2] }, { clearingPosition = TIRE_POSITIONS[2] }, Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.width(104.dp))
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PairingCard(TIRE_POSITIONS[1], sensorIds[1], pairingState, handleCardClick, { editingPosition = TIRE_POSITIONS[1] }, { clearingPosition = TIRE_POSITIONS[1] }, Modifier.weight(1f))
                        PairingCard(TIRE_POSITIONS[3], sensorIds[17], pairingState, handleCardClick, { editingPosition = TIRE_POSITIONS[3] }, { clearingPosition = TIRE_POSITIONS[3] }, Modifier.weight(1f))
                    }
                }
            }
            // Fifth (spare) position: always available for pairing, like the dashboard card.
            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
                PairingCard(TIRE_POSITIONS[4], sensorIds[5], pairingState, handleCardClick, { editingPosition = TIRE_POSITIONS[4] }, { clearingPosition = TIRE_POSITIONS[4] },
                    Modifier.fillMaxWidth(0.72f).height(128.dp), shortCard = true)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { TpmsManager.stopPairing(); onBack() },
                colors = ButtonDefaults.buttonColors(containerColor = Surface2),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                Text(stringResource(R.string.return_to_dashboard), color = Color.White, fontSize = 17.sp)
            }
        }
        }
    }

    editingPosition?.let { pos ->
        SensorIdDialog(
            position = pos,
            currentId = sensorIds[pos.code],
            onDismiss = { editingPosition = null }
        )
    }

    clearingPosition?.let { pos ->
        ClearSensorDialog(
            position = pos,
            currentId = sensorIds[pos.code],
            onDismiss = { clearingPosition = null }
        )
    }
}

/**
 * Confirms removing ONE sensor from the receiver. The other tyres keep their pairings,
 * which makes it safe to test a re-pairing: if it fails, only that position is affected.
 */
@Composable
private fun ClearSensorDialog(position: PairingPosition, currentId: String?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface2,
        title = {
            Text(stringResource(R.string.clear_sensor_title, tireLabel(position.name)),
                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.clear_sensor_text, tireLabel(position.name)),
                    color = Color(0xFFCCCCDD), fontSize = 15.sp)
                if (currentId != null) {
                    Text(stringResource(R.string.sensor_id_value, currentId),
                        color = Color(0xFF88AACC), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                TpmsManager.clearSensor(position.code)
                onDismiss()
            }) { Text(stringResource(R.string.clear_sensor_confirm), color = Color(0xFFFF6B6B),
                fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.btn_cancel), fontSize = 17.sp) }
        }
    )
}

/**
 * Lets the user type the hardware ID of a replacement sensor and write it straight
 * to the receiver, so a broken sensor can be swapped for a new one (with a different
 * ID) without the unscrew/screw pairing dance.
 */
@Composable
private fun SensorIdDialog(position: PairingPosition, currentId: String?, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(currentId ?: "") }
    val isValid = text.length == 8 && text.all { it in "0123456789ABCDEFabcdef" }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface2,
        title = {
            Text(stringResource(R.string.sensor_id_dialog_title, tireLabel(position.name)),
                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.sensor_id_dialog_help),
                    color = Color(0xFFCCCCDD), fontSize = 15.sp)
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        text = input.uppercase().filter { it in "0123456789ABCDEF" }.take(8)
                    },
                    singleLine = true,
                    label = { Text(stringResource(R.string.sensor_id_label), fontSize = 15.sp) },
                    placeholder = { Text("99D1127C", fontSize = 17.sp) },
                    textStyle = androidx.compose.material3.LocalTextStyle.current.copy(fontSize = 22.sp, letterSpacing = 2.sp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrect = false
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (text.isNotEmpty() && !isValid) {
                    Text(stringResource(R.string.sensor_id_invalid),
                        color = Color(0xFFFF8C00), fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (TpmsManager.writeSensorId(position.code, text)) onDismiss()
                },
                enabled = isValid
            ) { Text(stringResource(R.string.sensor_id_write), fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.btn_cancel), fontSize = 17.sp) }
        }
    )
}

@Composable
private fun PairingCarOutline(activePositionCode: Int?, isSuccess: Boolean) {
    val inf = rememberInfiniteTransition(label = "pairing_car")
    val pulseAlpha by inf.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "alpha"
    )
    val spareEnabled by TpmsManager.spareEnabled.collectAsState()
    val tpmsState by TpmsManager.tpmsState.collectAsState()
    val offlineMinutes by TpmsManager.offlineAlarmMinutes.collectAsState()
    // The wheel colours depend on how long ago each sensor was heard, so keep a clock
    // ticking just like the dashboard does.
    var currentTime by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); currentTime = System.currentTimeMillis() } }

    // Same car drawing as the dashboard, but highlighting the position being paired.
    // When the position is still unknown (nothing selected) the car is shown plain.
    CarDiagram(
        state = tpmsState,
        currentTime = currentTime,
        offlineMinutes = offlineMinutes,
        highlightPositionCode = activePositionCode,
        highlightColor = if (isSuccess) AccentGreen else Accent,
        highlightAlpha = if (isSuccess) 1f else pulseAlpha,
        showSpare = spareEnabled,
        modifier = Modifier.width(96.dp).fillMaxHeight(0.9f)
    )
}

@Composable
private fun WizardInstruction(state: PairingState) {
    val inf = rememberInfiniteTransition(label = "wizard")
    val spinDeg by inf.animateFloat(0f, 360f,
        infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "spin")
    val breathAlpha by inf.animateFloat(0.6f, 1f,
        infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bra")
    val (icon, message, color) = when (state) {
        is PairingState.Idle ->
            Triple("🔔", stringResource(R.string.pairing_idle), Color(0xFF9999BB))
        is PairingState.Pairing -> when (state.step) {
            PairingStep.WAITING_FOR_DROP ->
                Triple("🔩", stringResource(R.string.pairing_step_drop), Color(0xFFFFD600))
            PairingStep.WAITING_FOR_RISE ->
                Triple("✅", stringResource(R.string.pairing_step_rise), AccentGreen)
        }
        is PairingState.Success ->
            Triple("🎉", stringResource(R.string.pairing_complete), AccentGreen)
    }
    Row(
        modifier = Modifier.fillMaxWidth().background(Surface2, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(icon, fontSize = 28.sp,
            modifier = if (state is PairingState.Pairing && state.step == PairingStep.WAITING_FOR_DROP)
                Modifier.rotate(spinDeg) else Modifier)
        Text(message, color = color.copy(alpha = if (state is PairingState.Pairing) breathAlpha else 1f),
            fontSize = 16.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun PairingCard(
    position: PairingPosition,
    sensorId: String?,
    state: PairingState, onPair: (Int) -> Unit, onEditId: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    shortCard: Boolean = false
) {
    val posCode = position.code
    val isPairing = state is PairingState.Pairing && state.positionCode == posCode
    val isSuccess = state is PairingState.Success && state.positionCode == posCode
    val inf = rememberInfiniteTransition(label = "card")
    val pulseBorder by inf.animateColor(
        initialValue = AccentGreen, targetValue = AccentGreen.copy(alpha = 0.3f),
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pb")
    val bgColor     = when { isSuccess -> Color(0xCC004D22); isPairing -> Color(0xCC0E2E16); else -> Surface1 }
    val borderColor = when { isSuccess -> AccentGreen; isPairing -> pulseBorder; else -> Color(0x22FFFFFF) }
    val shortCode = stringResource(TireNames.shortLabelRes(position.name))
    val statusText = when {
        isSuccess -> stringResource(R.string.pairing_paired)
        isPairing -> {
            val p = state as PairingState.Pairing
            val stepTxt = if (p.step == PairingStep.WAITING_FOR_DROP) stringResource(R.string.pairing_unscrew)
                          else stringResource(R.string.pairing_screw_back)
            stringResource(R.string.pairing_progress, p.timeRemainingSec, stepTxt)
        }
        else -> stringResource(R.string.pairing_tap_to_pair)
    }
    val statusColor = when { isSuccess -> AccentGreen; isPairing -> AccentGreen; else -> Color(0xFF6666AA) }
    val hasSensorId = !sensorId.isNullOrEmpty()

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isPairing) 12.dp else 6.dp),
        onClick = { onPair(posCode) }
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // The spare card is short and wide, so the vertical stack used by the four wheel
            // cards overflows it (badge + name + ID + erase action + status do not fit) and the
            // bottom is clipped by the card bounds. Short cards use two columns instead.
            val isShortCard = shortCard || (maxHeight < 170.dp && maxWidth > maxHeight)

            val badge: @Composable () -> Unit = {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = when { isSuccess -> AccentGreen.copy(0.3f); isPairing -> AccentGreen.copy(0.2f); else -> Accent.copy(0.15f) },
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (isPairing || isSuccess) AccentGreen else Accent.copy(0.5f))
                ) {
                    Text(shortCode, color = if (isPairing || isSuccess) AccentGreen else Accent,
                        fontSize = if (isShortCard) 14.sp else 16.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = if (isShortCard) 10.dp else 14.dp, vertical = 3.dp))
                }
            }
            val name: @Composable () -> Unit = {
                Text(tireLabel(position.name), fontSize = if (isShortCard) 15.sp else 17.sp,
                    fontWeight = FontWeight.SemiBold, color = Color(0xFFCCCCDD), textAlign = TextAlign.Center,
                    maxLines = if (isShortCard) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
            // Sensor ID, tappable to write a replacement sensor's ID manually.
            val idChip: @Composable () -> Unit = {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0x22FFFFFF),
                    onClick = onEditId,
                    modifier = Modifier.fillMaxWidth(if (isShortCard) 1f else 0.92f)
                ) {
                    Text(
                        text = if (hasSensorId) stringResource(R.string.sensor_id_value, sensorId!!)
                               else stringResource(R.string.sensor_id_none),
                        fontSize = if (isShortCard) 13.sp else 15.sp, color = Color(0xFF88AACC),
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = if (isShortCard) 2.dp else 4.dp)
                    )
                }
            }
            // Per-sensor erase: removes this pairing only, the other tyres keep working.
            val clear: @Composable () -> Unit = {
                if (hasSensorId) {
                    TextButton(
                        onClick = onClear,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(if (isShortCard) 22.dp else 26.dp)
                    ) {
                        Text(stringResource(R.string.clear_sensor_action), color = Color(0xFFFF8A80),
                            fontSize = if (isShortCard) 11.sp else 12.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val progress: @Composable () -> Unit = {
                if (isPairing) {
                    val elapsed = 120 - (state as PairingState.Pairing).timeRemainingSec
                    LinearProgressIndicator(
                        progress = { (elapsed / 120f).coerceIn(0f, 1f) },
                        color = AccentGreen, trackColor = Color(0x33FFFFFF),
                        modifier = Modifier.fillMaxWidth(if (isShortCard) 1f else 0.85f).height(5.dp))
                }
            }
            val status: @Composable () -> Unit = {
                Text(statusText, fontSize = if (isShortCard) 13.sp else 14.sp, color = statusColor,
                    textAlign = TextAlign.Center, maxLines = if (isShortCard) 2 else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis)
            }

            if (isShortCard) {
                // Short wide card: identity on the left, ID / status / actions on the right.
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(0.45f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                        badge()
                        name()
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                        idChip()
                        progress()
                        status()
                        clear()
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                    badge()
                    name()
                    idChip()
                    clear()
                    progress()
                    status()
                }
            }
        }
    }
}
