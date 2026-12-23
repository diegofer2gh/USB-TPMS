package com.die2ff.usbtpms.ui

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.die2ff.usbtpms.R
import com.die2ff.usbtpms.TpmsManager
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

private val Surface0    = Color(0xFF0B0D14)
private val Surface1    = Color(0xFF161A24)
private val Surface2    = Color(0xFF1E2330)
private val Surface3    = Color(0xFF252A3A)
private val Accent      = Color(0xFF4A90FF)
private val AccentGreen = Color(0xFF00E676)

/**
 * Below this height the two-column settings layout does not fit on head-unit screens.
 * In that case everything is stacked into one scrollable column instead of clipping.
 */
private val CompactSettingsHeight = 620.dp

@Composable
fun SettingsUI(
    onBack: () -> Unit,
    onLogClick: () -> Unit = {},
    onPairingClick: () -> Unit = {},
    onMoveSensorsClick: () -> Unit = {}
) {
    val context      = LocalContext.current
    val useBar       by TpmsManager.useBar.collectAsState()
    val highPressure by TpmsManager.highPressurePsi.collectAsState()
    val lowPressure  by TpmsManager.lowPressurePsi.collectAsState()
    val highTemp     by TpmsManager.highTempC.collectAsState()
    val alarmSoundUri by TpmsManager.alarmSoundUri.collectAsState()
    val isTesting    by TpmsManager.isTestingSound.collectAsState()
    DisposableEffect(Unit) { onDispose { TpmsManager.setTestingSound(false) } }
    var soundName by remember { mutableStateOf("") }
    val defaultSoundName = stringResource(R.string.default_system_alarm)
    val unknownSoundName = stringResource(R.string.unknown_sound)
    LaunchedEffect(alarmSoundUri) {
        soundName = if (alarmSoundUri != null) {
            try { RingtoneManager.getRingtone(context, Uri.parse(alarmSoundUri))?.getTitle(context) ?: unknownSoundName }
            catch (_: Exception) { unknownSoundName }
        } else defaultSoundName
    }
    val soundPickerTitle = stringResource(R.string.select_alarm_sound_title)
    val soundPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri: Uri? = result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            TpmsManager.setAlarmSoundUri(uri?.toString())
        }
    }
    var displayExpanded by remember { mutableStateOf(true) }
    var soundExpanded by remember { mutableStateOf(true) }
    var calibrationExpanded by remember { mutableStateOf(true) }
    var thresholdsExpanded by remember { mutableStateOf(true) }
    var updatesExpanded by remember { mutableStateOf(true) }
    var spareExpanded by remember { mutableStateOf(true) }
    var silentSensorExpanded by remember { mutableStateOf(true) }
    var diagnosticsExpanded by remember { mutableStateOf(true) }

    val displaySection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_display), displayExpanded) { displayExpanded = !displayExpanded }
        if (displayExpanded) {
            val useFahrenheit by TpmsManager.useFahrenheit.collectAsState()
            Column(modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.pressure_unit), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(if (useBar) R.string.unit_bar else R.string.unit_psi), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Switch(checked = useBar, onCheckedChange = { TpmsManager.setUseBar(it) },
                        colors = SwitchDefaults.colors(checkedThumbColor = AccentGreen, checkedTrackColor = AccentGreen.copy(alpha = 0.4f)))
                }
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = Color(0x11FFFFFF))
                Spacer(modifier = Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.temperature_unit), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(if (useFahrenheit) R.string.unit_fahrenheit else R.string.unit_celsius), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Switch(checked = useFahrenheit, onCheckedChange = { TpmsManager.setUseFahrenheit(it) },
                        colors = SwitchDefaults.colors(checkedThumbColor = AccentGreen, checkedTrackColor = AccentGreen.copy(alpha = 0.4f)))
                }
            }
        }
    }

    val soundSection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_alarm_sound), soundExpanded) { soundExpanded = !soundExpanded }
        if (soundExpanded) {
            Column(modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.current_sound), color = Color(0xFF9999AA), fontSize = 15.sp)
                Text(soundName, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Button(
                    onClick = {
                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_NOTIFICATION)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, soundPickerTitle)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            alarmSoundUri?.let { putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it)) }
                        }
                        soundPickerLauncher.launch(intent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Surface3),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    contentPadding = PaddingValues(0.dp)
                ) { Text(stringResource(R.string.select_sound), color = Color.White, fontSize = 16.sp) }
            }
        }
    }

    val calibrationSection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_calibration), calibrationExpanded) { calibrationExpanded = !calibrationExpanded }
        if (calibrationExpanded) {
            val spareEnabled by TpmsManager.spareEnabled.collectAsState()
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CalibrationItem(stringResource(R.string.pairing_tire_short_fl), 0, useBar)
                    CalibrationItem(stringResource(R.string.pairing_tire_short_rl), 16, useBar)
                    if (spareEnabled) CalibrationItem(stringResource(R.string.pairing_tire_short_sp), 5, useBar)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CalibrationItem(stringResource(R.string.pairing_tire_short_fr), 1, useBar)
                    CalibrationItem(stringResource(R.string.pairing_tire_short_rr), 17, useBar)
                }
            }
        }
    }

    val spareSection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_spare), spareExpanded) { spareExpanded = !spareExpanded }
        if (spareExpanded) {
            val spareEnabled by TpmsManager.spareEnabled.collectAsState()
            Row(
                modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.spare_enable_label), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.spare_enable_desc), color = Color(0xFF9999AA), fontSize = 14.sp)
                }
                Switch(checked = spareEnabled, onCheckedChange = { TpmsManager.setSpareEnabled(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = AccentGreen, checkedTrackColor = AccentGreen.copy(alpha = 0.4f)))
            }
        }
    }

    val pairingSection: @Composable ColumnScope.() -> Unit = {
        SettingsStaticHeader(stringResource(R.string.section_pairing))
        Column(
            modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.pairing_section_desc), color = Color(0xFF9999AA), fontSize = 14.sp)
            Button(
                onClick = onPairingClick,
                colors = ButtonDefaults.buttonColors(containerColor = Surface3),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) { Text(stringResource(R.string.action_id_study), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
    }

    val moveSensorsSection: @Composable ColumnScope.() -> Unit = {
        SettingsStaticHeader(stringResource(R.string.section_move_sensors))
        Column(
            modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.move_sensors_desc), color = Color(0xFF9999AA), fontSize = 14.sp)
            Button(
                onClick = onMoveSensorsClick,
                colors = ButtonDefaults.buttonColors(containerColor = Surface3),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) { Text(stringResource(R.string.action_move_sensors), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
    }

    val silentSensorSection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_silent_sensor), silentSensorExpanded) { silentSensorExpanded = !silentSensorExpanded }
        if (silentSensorExpanded) {
            val offlineMinutes by TpmsManager.offlineAlarmMinutes.collectAsState()
            val offlineSound   by TpmsManager.offlineAlarmSound.collectAsState()
            Column(
                modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(R.string.silent_sensor_threshold), color = Color(0xFF9999AA), fontSize = 16.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoldButton("−") {
                        TpmsManager.setOfflineAlarmMinutes((offlineMinutes - 5).coerceAtLeast(0))
                    }
                    Text(
                        text = if (offlineMinutes == 0) stringResource(R.string.silent_sensor_disabled)
                               else stringResource(R.string.silent_sensor_minutes, offlineMinutes),
                        color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    HoldButton("+") {
                        TpmsManager.setOfflineAlarmMinutes((offlineMinutes + 5).coerceAtMost(TpmsManager.MAX_OFFLINE_MINUTES))
                    }
                }
                Text(stringResource(R.string.silent_sensor_threshold_desc), color = Color(0xFF9999AA), fontSize = 13.sp)

                HorizontalDivider(color = Color(0x11FFFFFF))

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.silent_sensor_sound), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.silent_sensor_sound_desc), color = Color(0xFF9999AA), fontSize = 13.sp)
                    }
                    Switch(checked = offlineSound, onCheckedChange = { TpmsManager.setOfflineAlarmSound(it) },
                        colors = SwitchDefaults.colors(checkedThumbColor = AccentGreen, checkedTrackColor = AccentGreen.copy(alpha = 0.4f)))
                }
                Text(stringResource(R.string.silent_sensor_note), color = Color(0xFF7788AA), fontSize = 13.sp)
            }
        }
    }

    val updatesSection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_updates), updatesExpanded) { updatesExpanded = !updatesExpanded }
        if (updatesExpanded) {
            UpdateSettingsCard()
        }
    }

    val diagnosticsSection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_diagnostics), diagnosticsExpanded) { diagnosticsExpanded = !diagnosticsExpanded }
        if (diagnosticsExpanded) {
            var confirmReset by remember { mutableStateOf(false) }
            Column(
                modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.diagnostics_desc), color = Color(0xFF9999AA), fontSize = 14.sp)
                Button(
                    onClick = onLogClick,
                    colors = ButtonDefaults.buttonColors(containerColor = Surface3),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) { Text(stringResource(R.string.open_log), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }

                HorizontalDivider(color = Color(0x11FFFFFF))

                Text(stringResource(R.string.clear_receiver_title), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.clear_receiver_desc), color = Color(0xFF9999AA), fontSize = 14.sp)
                Button(
                    onClick = { confirmReset = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7A1B1B)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text(stringResource(R.string.clear_receiver_button), color = Color.White,
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }

                if (confirmReset) {
                    AlertDialog(
                        onDismissRequest = { confirmReset = false },
                        containerColor = Surface2,
                        title = { Text(stringResource(R.string.clear_receiver_confirm_title),
                            color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) },
                        text = { Text(stringResource(R.string.clear_receiver_confirm_text),
                            color = Color(0xFFCCCCDD), fontSize = 16.sp) },
                        confirmButton = {
                            TextButton(onClick = {
                                TpmsManager.resetDevice()
                                confirmReset = false
                            }) { Text(stringResource(R.string.clear_receiver_confirm_yes),
                                color = Color(0xFFFF6B6B), fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmReset = false }) {
                                Text(stringResource(R.string.btn_cancel), fontSize = 17.sp)
                            }
                        }
                    )
                }
            }
        }
    }

    val thresholdsSection: @Composable ColumnScope.() -> Unit = {
        SettingsSectionHeader(stringResource(R.string.section_thresholds), thresholdsExpanded) { thresholdsExpanded = !thresholdsExpanded }
        if (thresholdsExpanded) {
            val useFahrenheit by TpmsManager.useFahrenheit.collectAsState()
            SettingStepper(
                title = stringResource(if (useBar) R.string.high_pressure_bar else R.string.high_pressure_psi),
                value = highPressure, useBar = useBar, isPressure = true,
                minVal = 35f, maxVal = 60f, step = 1f,
                onValueChange = { TpmsManager.setHighPressurePsi(it) }
            )
            SettingStepper(
                title = stringResource(if (useBar) R.string.low_pressure_bar else R.string.low_pressure_psi),
                value = lowPressure, useBar = useBar, isPressure = true,
                minVal = 15f, maxVal = 35f, step = 1f,
                onValueChange = { TpmsManager.setLowPressurePsi(it) }
            )
            SettingStepper(
                title = stringResource(if (useFahrenheit) R.string.high_temp_fahrenheit else R.string.high_temp_celsius),
                value = highTemp.toFloat(), useBar = false, isPressure = false,
                minVal = 0f, maxVal = 80f, step = 1f,
                onValueChange = { TpmsManager.setHighTempC(Math.round(it)) }
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    TpmsManager.setUseBar(true)
                    TpmsManager.setUseFahrenheit(false)
                    TpmsManager.setHighPressurePsi(45f)
                    TpmsManager.setLowPressurePsi(28f)
                    TpmsManager.setHighTempC(65)
                    TpmsManager.setOfflineAlarmMinutes(TpmsManager.DEFAULT_OFFLINE_MINUTES)
                    TpmsManager.setOfflineAlarmSound(false)
                    TpmsManager.setAlarmSoundUri(null)
                    TpmsManager.resetCalibration()
                },
                colors = ButtonDefaults.buttonColors(containerColor = Surface3),
                shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(52.dp),
                contentPadding = PaddingValues(0.dp)
            ) { Text(stringResource(R.string.reset_defaults), color = Color.White, fontSize = 16.sp) }
            Button(
                onClick = { TpmsManager.setTestingSound(!isTesting) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isTesting) Color(0xFFC62828) else Surface3),
                shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(52.dp),
                contentPadding = PaddingValues(0.dp)
            ) { Text(stringResource(if (isTesting) R.string.stop else R.string.test_alarm), color = Color.White, fontSize = 16.sp) }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Surface0).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompact = maxHeight < CompactSettingsHeight
        if (isCompact) {
            // One scrollable column: nothing can be clipped, the return button is part of the
            // scroll so it is reachable no matter how short the screen is.
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.settings_title), color = Color.White, fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(bottom = 2.dp))
                displaySection()
                soundSection()
                calibrationSection()
                spareSection()
                pairingSection()
                moveSensorsSection()
                silentSensorSection()
                diagnosticsSection()
                thresholdsSection()
                updatesSection()
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.buttonColors(containerColor = Surface2),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) { Text(stringResource(R.string.return_to_dashboard), color = Color.White, fontSize = 17.sp) }
            }
        } else {
            Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(stringResource(R.string.settings_title), color = Color.White, fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(bottom = 2.dp))
                    displaySection()
                    soundSection()
                    calibrationSection()
                    spareSection()
                    pairingSection()
                    moveSensorsSection()
                    silentSensorSection()
                    diagnosticsSection()
                    updatesSection()
                }
                Column(
                    modifier = Modifier.weight(1.2f).fillMaxHeight()
                        .padding(bottom = 64.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    thresholdsSection()
                }
            }
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = Surface2),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.BottomEnd).width(240.dp).height(56.dp)
            ) { Text(stringResource(R.string.return_to_dashboard), color = Color.White, fontSize = 17.sp) }
        }
        }
    }
}

@Composable
private fun SettingsStaticHeader(title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Text(title, color = Color(0xFF7788AA), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.width(8.dp))
        HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0x22FFFFFF))
    }
}

@Composable
private fun SettingsSectionHeader(title: String, isExpanded: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 4.dp)
    ) {
        Text(title, color = Color(0xFF7788AA), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.width(8.dp))
        HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0x22FFFFFF))
        Spacer(modifier = Modifier.width(8.dp))
        Text(if (isExpanded) "▲" else "▼", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SettingStepper(
    title: String, value: Float, useBar: Boolean, isPressure: Boolean,
    minVal: Float, maxVal: Float, step: Float, onValueChange: (Float) -> Unit
) {
    val useFahrenheit by TpmsManager.useFahrenheit.collectAsState()

    val displayValue = if (isPressure) {
        if (useBar) stringResource(R.string.display_value_bar, value / 14.5038f)
        else stringResource(R.string.display_value_psi, value.toInt())
    } else {
        if (useFahrenheit) stringResource(R.string.display_value_fahrenheit, Math.round(value * 9f / 5f + 32f))
        else stringResource(R.string.display_value_celsius, value.toInt())
    }

    val fraction = ((value - minVal) / (maxVal - minVal)).coerceIn(0f, 1f)

    val onStepClick: (Boolean) -> Unit = { isIncrement ->
        val nextVal: Float
        if (isPressure) {
            if (useBar) {
                val currentBar = value / 14.5038f
                val roundedBar = Math.round(currentBar * 10f) / 10f
                val nextBar = if (isIncrement) roundedBar + 0.1f else roundedBar - 0.1f
                val nextPsi = nextBar * 14.5038f
                nextVal = nextPsi.coerceIn(minVal - 2f, maxVal + 2f)
            } else {
                val roundedPsi = Math.round(value)
                val nextPsi = if (isIncrement) roundedPsi + 1 else roundedPsi - 1
                nextVal = nextPsi.toFloat().coerceIn(minVal, maxVal)
            }
        } else {
            if (useFahrenheit) {
                val tempF = value * 9f / 5f + 32f
                val roundedF = Math.round(tempF)
                val nextF = if (isIncrement) roundedF + 1 else roundedF - 1
                var nextC = Math.round((nextF - 32f) * 5f / 9f)
                if (isIncrement && nextC <= value.toInt()) nextC = value.toInt() + 1
                if (!isIncrement && nextC >= value.toInt()) nextC = value.toInt() - 1
                nextVal = nextC.toFloat().coerceIn(minVal, maxVal)
            } else {
                val roundedC = Math.round(value)
                val nextC = if (isIncrement) roundedC + 1 else roundedC - 1
                nextVal = nextC.toFloat().coerceIn(minVal, maxVal)
            }
        }
        onValueChange(nextVal)
    }

    Column(modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color(0xFF9999AA), fontSize = 16.sp)
                Spacer(modifier = Modifier.height(2.dp))
                Text(displayValue, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HoldButton("-") { onStepClick(false) }
                HoldButton("+") { onStepClick(true) }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        // Idea D: arc gauge with speedometer needle
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.width(140.dp).height(75.dp)) {
                val sw = 5.dp.toPx()
                val pad = sw / 2f
                val w = size.width
                val h = size.height
                val radius = w / 2f - pad
                val cx = w / 2f
                val cy = h - pad

                val arcRect = Size(radius * 2, radius * 2)
                val topLeft = Offset(pad, cy - radius)

                // 1. Draw track
                drawArc(
                    color = Color(0x25FFFFFF),
                    startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = topLeft, size = arcRect,
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )

                // 2. Draw filled portion
                val arcColor = when {
                    fraction > 0.8f -> Color(0xFFFF5555)
                    fraction > 0.5f -> Color(0xFFFFAA00)
                    else            -> Accent
                }
                drawArc(
                    color = arcColor.copy(alpha = 0.85f),
                    startAngle = 180f, sweepAngle = 180f * fraction, useCenter = false,
                    topLeft = topLeft, size = arcRect,
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )

                // 3. Draw needle
                val needleAngleRad = Math.toRadians((180f + 180f * fraction).toDouble())
                val needleLength = radius - 6.dp.toPx()
                val tx = cx + needleLength * Math.cos(needleAngleRad).toFloat()
                val ty = cy + needleLength * Math.sin(needleAngleRad).toFloat()

                // Draw needle line
                drawLine(
                    color = Color(0xFFFF3D00), // Neon orange-red for needle
                    start = Offset(cx, cy),
                    end = Offset(tx, ty),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // 4. Draw center pivot pin
                drawCircle(
                    color = Color.White,
                    radius = 5.dp.toPx(),
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = Color(0xFF1E2330),
                    radius = 2.dp.toPx(),
                    center = Offset(cx, cy)
                )
            }
        }
    }
}

@Composable
fun HoldButton(text: String, onStep: () -> Unit) {
    val currentOnStep by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    Box(
        modifier = Modifier.size(52.dp).background(Surface3, RoundedCornerShape(8.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false); down.consume()
                    view.playSoundEffect(android.view.SoundEffectConstants.CLICK); currentOnStep()
                    val job = scope.launch {
                        delay(400)
                        while (isActive) { view.playSoundEffect(android.view.SoundEffectConstants.CLICK); currentOnStep(); delay(100) }
                    }
                    waitForUpOrCancellation(); job.cancel()
                }
            },
        contentAlignment = Alignment.Center
    ) { Text(text, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun CalibrationItem(label: String, position: Int, useBar: Boolean) {
    val calPsi = when (position) {
        0 -> TpmsManager.calFl.collectAsState().value
        1 -> TpmsManager.calFr.collectAsState().value
        16 -> TpmsManager.calRl.collectAsState().value
        17 -> TpmsManager.calRr.collectAsState().value
        else -> 0f
    }
    val sign = if (calPsi > 0f) "+" else ""
    val displayText = if (useBar) {
        stringResource(R.string.calibration_value_bar, label, sign, calPsi / 14.5038f)
    } else {
        stringResource(R.string.calibration_value_psi, label, sign, calPsi)
    }
    Row(
        modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(displayText, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            HoldButtonMini("-") { TpmsManager.adjustCalibration(position, isIncrement = false) }
            HoldButtonMini("+") { TpmsManager.adjustCalibration(position, isIncrement = true) }
        }
    }
}

@Composable
fun HoldButtonMini(text: String, onStep: () -> Unit) {
    val currentOnStep by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    Box(
        modifier = Modifier.size(38.dp).background(Surface3, RoundedCornerShape(6.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false); down.consume()
                    view.playSoundEffect(android.view.SoundEffectConstants.CLICK); currentOnStep()
                    val job = scope.launch {
                        delay(400)
                        while (isActive) { view.playSoundEffect(android.view.SoundEffectConstants.CLICK); currentOnStep(); delay(100) }
                    }
                    waitForUpOrCancellation(); job.cancel()
                }
            },
        contentAlignment = Alignment.Center
    ) { Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
}
