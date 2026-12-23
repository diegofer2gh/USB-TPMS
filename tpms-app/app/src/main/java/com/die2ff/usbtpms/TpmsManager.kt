package com.die2ff.usbtpms

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.die2ff.usbtpms.i18n.TireNames

enum class PairingStep {
    WAITING_FOR_DROP,
    WAITING_FOR_RISE
}

sealed class PairingState {
    object Idle : PairingState()
    data class Pairing(
        val positionCode: Int,
        val timeRemainingSec: Int,
        val step: PairingStep = PairingStep.WAITING_FOR_DROP
    ) : PairingState()
    data class Success(val positionCode: Int) : PairingState()
}

/**
 * Details of an alarm that must be shown in a full-screen overlay until the user taps it.
 * The alarm itself may clear within seconds (a sensor that blips once, a pressure spike),
 * which is exactly why the overlay is sticky: the user gets to read what happened and on
 * which tyre, even after the sound stopped.
 */
data class AlarmOverlayInfo(
    val key: String,
    val tireName: String,
    val title: String,
    val message: String,
    val details: String,
    val timeMs: Long = System.currentTimeMillis()
)

/** Progress of a "search for new sensors" scan across all positions. */
data class SensorScanState(
    val active: Boolean = false,
    val currentPosition: Int? = null,
    val remainingSec: Int = 0,
    val message: String? = null,
    val found: List<ScannedSensor> = emptyList()
)

data class ScannedSensor(
    val positionCode: Int,
    val id: String,
    val timeMs: Long,
    val isNew: Boolean
)

object TpmsManager {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    val parser = TpmsParser()
    val tpmsState: StateFlow<TpmsState> = parser.tpmsState

    private val _commandsToSend = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)
    val commandsToSend: SharedFlow<ByteArray> = _commandsToSend.asSharedFlow()

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    // Live configuration states
    private val _useBar = MutableStateFlow(true)
    val useBar = _useBar.asStateFlow()

    private val _useFahrenheit = MutableStateFlow(false)
    val useFahrenheit = _useFahrenheit.asStateFlow()

    private val _highPressurePsi = MutableStateFlow(45f)
    val highPressurePsi = _highPressurePsi.asStateFlow()

    private val _lowPressurePsi = MutableStateFlow(28f)
    val lowPressurePsi = _lowPressurePsi.asStateFlow()

    private val _highTempC = MutableStateFlow(65)
    val highTempC = _highTempC.asStateFlow()

    private val _activeAlarms = MutableStateFlow<Map<String, String>>(emptyMap())
    val activeAlarms = _activeAlarms.asStateFlow()

    private val _alarmSoundUri = MutableStateFlow<String?>(null)
    val alarmSoundUri = _alarmSoundUri.asStateFlow()

    private val _calFl = MutableStateFlow(0f)
    val calFl = _calFl.asStateFlow()

    private val _calFr = MutableStateFlow(0f)
    val calFr = _calFr.asStateFlow()

    private val _calRl = MutableStateFlow(0f)
    val calRl = _calRl.asStateFlow()

    private val _calRr = MutableStateFlow(0f)
    val calRr = _calRr.asStateFlow()

    private val _calSpare = MutableStateFlow(0f)
    val calSpare = _calSpare.asStateFlow()

    /** Whether the optional fifth (spare) tyre is displayed and monitored. */
    private val _spareEnabled = MutableStateFlow(false)
    val spareEnabled = _spareEnabled.asStateFlow()

    /**
     * Minutes a sensor may stay silent (no fresh data) before an offline alert is raised.
     * A TPMS sensor legitimately sleeps for long periods (parked car, stable pressure), so a
     * few seconds of silence must never alarm. 0 disables the offline alert entirely.
     */
    private val _offlineAlarmMinutes = MutableStateFlow(DEFAULT_OFFLINE_MINUTES)
    val offlineAlarmMinutes = _offlineAlarmMinutes.asStateFlow()

    /**
     * Whether a silent sensor plays the loud alarm sound and the full-screen overlay (true)
     * or only updates the notification / tyre card (false). A silent sensor is a different
     * kind of problem from a tyre losing pressure, so it is not treated as an emergency by
     * default.
     */
    private val _offlineAlarmSound = MutableStateFlow(false)
    val offlineAlarmSound = _offlineAlarmSound.asStateFlow()

    /** Default: ten minutes of silence before an offline alert, notification only. */
    const val DEFAULT_OFFLINE_MINUTES = 10
    const val MAX_OFFLINE_MINUTES = 120

    /** Sensor hardware IDs per tyre position code, as read from / written to the receiver. */
    private val _sensorIds = MutableStateFlow<Map<Int, String>>(emptyMap())
    val sensorIds = _sensorIds.asStateFlow()

    /** All-zero ID: writing it to a position tells the receiver "no sensor here". */
    const val ZERO_SENSOR_ID = "00000000"

    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    private val _isTestingSound = MutableStateFlow(false)
    val isTestingSound = _isTestingSound.asStateFlow()

    val snoozedAlarms = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val _alarmSnoozedEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val alarmSnoozedEvent = _alarmSnoozedEvent.asSharedFlow()

    // Pressure history for trend arrows: sensor name → list of (timestamp, pressure) over last 10 minutes
    data class PressurePoint(val timestamp: Long, val pressurePsi: Double)
    private val _pressureHistory = MutableStateFlow<Map<String, List<PressurePoint>>>(emptyMap())
    val pressureHistory = _pressureHistory.asStateFlow()

    fun recordPressure(sensorName: String, pressurePsi: Double) {
        val now = System.currentTimeMillis()
        val current = _pressureHistory.value.toMutableMap()
        val history = (current[sensorName] ?: emptyList()).filter { now - it.timestamp < 600_000L }.toMutableList()
        val lastPoint = history.lastOrNull()
        // Record at most once every 20 seconds, or on significant pressure change (>= 0.3 PSI)
        if (lastPoint == null || (now - lastPoint.timestamp >= 20_000L) || Math.abs(pressurePsi - lastPoint.pressurePsi) >= 0.3) {
            history.add(PressurePoint(now, pressurePsi))
            current[sensorName] = history
            _pressureHistory.value = current
        }
    }

    fun getTrend(sensorName: String): Int {
        val history = _pressureHistory.value[sensorName] ?: return 0
        if (history.size < 2) return 0
        val recent = history.last().pressurePsi
        // Compare with reading from 2-5 minutes ago, or oldest in history if at least 1 minute old
        val now = System.currentTimeMillis()
        val olderPoint = history.firstOrNull { now - it.timestamp >= 60_000L } ?: history.first()
        if (now - olderPoint.timestamp < 30_000L) return 0 // not enough time elapsed
        val older = olderPoint.pressurePsi
        return when {
            recent > older + 0.3 -> 1   // rising ▲
            recent < older - 0.3 -> -1  // falling ▼
            else -> 0                    // stable —
        }
    }

    private val _pairingState = MutableStateFlow<PairingState>(PairingState.Idle)
    val pairingState = _pairingState.asStateFlow()

    private var pairingJob: kotlinx.coroutines.Job? = null

    // -----------------------------------------------------------------------
    // Alarm overlay + sensor scan
    // -----------------------------------------------------------------------
    private val _alarmOverlay = MutableStateFlow<AlarmOverlayInfo?>(null)
    val alarmOverlay = _alarmOverlay.asStateFlow()

    private val _sensorScan = MutableStateFlow(SensorScanState())
    val sensorScan = _sensorScan.asStateFlow()

    private var sensorScanJob: kotlinx.coroutines.Job? = null

    /** Shows the sticky alarm overlay. Only a user tap dismisses it. */
    fun showAlarmOverlay(info: AlarmOverlayInfo) {
        _alarmOverlay.value = info
    }

    fun dismissAlarmOverlay() {
        _alarmOverlay.value = null
    }

    /**
     * Sequential sensor search.
     *
     * The receiver has no "broadcast scan": a sensor is only learned while the receiver is
     * in pairing mode for a given position. So we walk all five positions, put the receiver
     * in pairing mode for [dwellSec] seconds each, query the IDs and log everything that
     * comes in. Any sensor that wakes up during its window gets registered by the hardware,
     * and the log shows which position/ID was detected even if we did not know it before.
     */
    fun startSensorScan(dwellSec: Int = 20) {
        if (sensorScanJob?.isActive == true) return
        val positions = listOf(0x00, 0x01, 0x10, 0x11, 0x05)
        val found = mutableListOf<ScannedSensor>()
        val knownAtStart = _sensorIds.value
        _sensorScan.value = SensorScanState(active = true, currentPosition = positions.first(), remainingSec = dwellSec)
        com.die2ff.usbtpms.log.TpmsLog.i("Scan", "Sensor search started (${dwellSec}s per position)")
        sensorScanJob = scope.launch {
            try {
                for ((index, pos) in positions.withIndex()) {
                    val label = positionName(pos)
                    com.die2ff.usbtpms.log.TpmsLog.i("Scan", "Searching ${label} (0x${pos.toString(16)}) — position ${index + 1}/${positions.size}")
                    startPairing(pos)
                    for (sec in dwellSec downTo 1) {
                        _sensorScan.update { it.copy(active = true, currentPosition = pos, remainingSec = sec) }
                        delay(1000)
                        // Pick up an ID as soon as the receiver reports one.
                        val id = _sensorIds.value[pos]
                        if (id != null && found.none { it.positionCode == pos }) {
                            val isNew = knownAtStart[pos] != id
                            found.add(ScannedSensor(pos, id, System.currentTimeMillis(), isNew))
                            _sensorScan.update { it.copy(found = found.toList()) }
                            com.die2ff.usbtpms.log.TpmsLog.i("Scan", "Detected sensor at ${label}: $id${if (isNew) " (new/unregistered)" else " (already registered)"}")
                        }
                    }
                    querySensorIds()
                    delay(700)
                }
                stopPairing()
                val summary = if (found.isEmpty()) "no sensors detected"
                              else found.joinToString(", ") { "${positionName(it.positionCode)}=${it.id}" }
                com.die2ff.usbtpms.log.TpmsLog.i("Scan", "Sensor search finished: $summary")
                _sensorScan.update {
                    it.copy(active = false, currentPosition = null, remainingSec = 0,
                        message = summary, found = found.toList())
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                com.die2ff.usbtpms.log.TpmsLog.e("Scan", "Sensor search failed: ${e.message}")
                _sensorScan.update { it.copy(active = false, currentPosition = null, remainingSec = 0, message = e.message) }
            }
        }
    }

    fun stopSensorScan() {
        sensorScanJob?.cancel()
        sensorScanJob = null
        stopPairing()
        com.die2ff.usbtpms.log.TpmsLog.i("Scan", "Sensor search stopped by user")
        _sensorScan.update { it.copy(active = false, currentPosition = null, remainingSec = 0) }
    }

    fun init(context: Context) {
        if (prefs == null) {
            appContext = context.applicationContext
            prefs = context.applicationContext.getSharedPreferences("tpms_prefs", Context.MODE_PRIVATE)
            loadSettings()
        }
    }

    private fun loadSettings() {
        prefs?.let { p ->
            _useBar.value = p.getBoolean("use_bar", true)
            _useFahrenheit.value = p.getBoolean("use_fahrenheit", false)
            _highPressurePsi.value = p.getFloat("high_pressure_psi", 45f)
            _lowPressurePsi.value = p.getFloat("low_pressure_psi", 28f)
            _highTempC.value = p.getInt("high_temp_c", 65)
            _alarmSoundUri.value = p.getString("alarm_sound_uri", null)
            _calFl.value = p.getFloat("cal_fl", 0f)
            _calFr.value = p.getFloat("cal_fr", 0f)
            _calRl.value = p.getFloat("cal_rl", 0f)
            _calRr.value = p.getFloat("cal_rr", 0f)
            _calSpare.value = p.getFloat("cal_spare", 0f)
            _spareEnabled.value = p.getBoolean("spare_enabled", false)
            _offlineAlarmMinutes.value = p.getInt("offline_alarm_minutes", DEFAULT_OFFLINE_MINUTES)
            _offlineAlarmSound.value = p.getBoolean("offline_alarm_sound", false)
            val savedIds = p.getString("sensor_ids", null)
            if (savedIds != null) {
                val parsed = mutableMapOf<Int, String>()
                savedIds.split(";").forEach { entry ->
                    val parts = entry.split("=")
                    if (parts.size == 2) parts[0].toIntOrNull()?.let { parsed[it] = parts[1] }
                }
                if (parsed.isNotEmpty()) _sensorIds.value = parsed
            }
        }
    }

    fun setUseBar(value: Boolean) {
        _useBar.value = value
        prefs?.edit()?.putBoolean("use_bar", value)?.apply()
    }

    fun setUseFahrenheit(value: Boolean) {
        _useFahrenheit.value = value
        prefs?.edit()?.putBoolean("use_fahrenheit", value)?.apply()
    }

    fun setHighPressurePsi(value: Float) {
        _highPressurePsi.value = value
        prefs?.edit()?.putFloat("high_pressure_psi", value)?.apply()
    }

    fun setLowPressurePsi(value: Float) {
        _lowPressurePsi.value = value
        prefs?.edit()?.putFloat("low_pressure_psi", value)?.apply()
    }

    fun setHighTempC(value: Int) {
        _highTempC.value = value
        prefs?.edit()?.putInt("high_temp_c", value)?.apply()
    }

    fun setAlarmSoundUri(uri: String?) {
        _alarmSoundUri.value = uri
        prefs?.edit()?.putString("alarm_sound_uri", uri)?.apply()
    }

    fun setSpareEnabled(enabled: Boolean) {
        _spareEnabled.value = enabled
        prefs?.edit()?.putBoolean("spare_enabled", enabled)?.apply()
    }

    fun setOfflineAlarmMinutes(minutes: Int) {
        _offlineAlarmMinutes.value = minutes.coerceIn(0, MAX_OFFLINE_MINUTES)
        prefs?.edit()?.putInt("offline_alarm_minutes", _offlineAlarmMinutes.value)?.apply()
    }

    fun setOfflineAlarmSound(enabled: Boolean) {
        _offlineAlarmSound.value = enabled
        prefs?.edit()?.putBoolean("offline_alarm_sound", enabled)?.apply()
    }

    fun positionName(positionCode: Int): String = when (positionCode) {
        0x00 -> "Front Left"
        0x01 -> "Front Right"
        0x10 -> "Rear Left"
        0x11 -> "Rear Right"
        0x05 -> "Spare"
        else -> "Sensor $positionCode"
    }

    fun recordSensorId(positionCode: Int, hexId: String) {
        val previous = _sensorIds.value[positionCode]
        if (previous != hexId) {
            com.die2ff.usbtpms.log.TpmsLog.i("Id", "Sensor ID ${positionName(positionCode)}: " +
                "${previous ?: "(none)"} -> $hexId")
        }
        _sensorIds.update { it + (positionCode to hexId) }
        prefs?.edit()?.putString("sensor_ids", serializeSensorIds(_sensorIds.value))?.apply()
    }

    fun clearSensorIds() {
        _sensorIds.value = emptyMap()
        prefs?.edit()?.remove("sensor_ids")?.apply()
    }

    private fun serializeSensorIds(ids: Map<Int, String>): String =
        ids.entries.joinToString(";") { "${it.key}=${it.value}" }

    fun getCalibrationPsi(positionCode: Int): Float {
        return when (positionCode) {
            0 -> _calFl.value
            1 -> _calFr.value
            16 -> _calRl.value
            17 -> _calRr.value
            5 -> _calSpare.value
            else -> 0f
        }
    }

    fun setCalibrationPsi(positionCode: Int, value: Float) {
        when (positionCode) {
            0 -> {
                _calFl.value = value
                prefs?.edit()?.putFloat("cal_fl", value)?.apply()
            }
            1 -> {
                _calFr.value = value
                prefs?.edit()?.putFloat("cal_fr", value)?.apply()
            }
            16 -> {
                _calRl.value = value
                prefs?.edit()?.putFloat("cal_rl", value)?.apply()
            }
            17 -> {
                _calRr.value = value
                prefs?.edit()?.putFloat("cal_rr", value)?.apply()
            }
            5 -> {
                _calSpare.value = value
                prefs?.edit()?.putFloat("cal_spare", value)?.apply()
            }
        }
    }

    fun adjustCalibration(positionCode: Int, isIncrement: Boolean) {
        val current = getCalibrationPsi(positionCode)
        val useBarVal = _useBar.value
        val next: Float
        if (useBarVal) {
            // Step is 0.01 BAR. 1 BAR = 14.5038 PSI.
            val currentBar = Math.round((current / 14.5038f) * 100f) / 100f
            var nextBar = if (isIncrement) currentBar + 0.01f else currentBar - 0.01f
            if (nextBar < -0.5f) nextBar = -0.5f
            if (nextBar > 0.5f) nextBar = 0.5f
            next = nextBar * 14.5038f
        } else {
            // Step is 0.1 PSI.
            val currentPsi = Math.round(current * 10f) / 10f
            var nextPsi = if (isIncrement) currentPsi + 0.1f else currentPsi - 0.1f
            if (nextPsi < -7.0f) nextPsi = -7.0f
            if (nextPsi > 7.0f) nextPsi = 7.0f
            next = nextPsi
        }
        setCalibrationPsi(positionCode, next)
    }

    fun resetCalibration() {
        setCalibrationPsi(0, 0f)
        setCalibrationPsi(1, 0f)
        setCalibrationPsi(16, 0f)
        setCalibrationPsi(17, 0f)
        setCalibrationPsi(5, 0f)
    }

    fun setConnected(connected: Boolean) {
        _isConnected.value = connected
    }

    fun setTestingSound(value: Boolean) {
        _isTestingSound.value = value
    }

    fun snoozeTireAlarms(name: String, durationMs: Long) {
        // FastLeak is safety-critical and intentionally omitted so sudden punctures are never silenced
        val keys = listOf("$name:Low", "$name:High", "$name:Temp", "$name:Batt", "$name:SlowLeak", "$name:Offline")
        val snoozeUntil = if (durationMs == Long.MAX_VALUE) Long.MAX_VALUE else System.currentTimeMillis() + durationMs
        keys.forEach { key ->
            snoozedAlarms[key] = snoozeUntil
        }
        scope.launch {
            _alarmSnoozedEvent.emit(Unit)
        }
    }

    fun unSnoozeTireAlarms(name: String) {
        val keys = listOf("$name:Low", "$name:High", "$name:Temp", "$name:Batt", "$name:SlowLeak", "$name:Offline")
        keys.forEach { key ->
            snoozedAlarms.remove(key)
        }
        scope.launch {
            _alarmSnoozedEvent.emit(Unit)
        }
    }

    fun updateActiveAlarm(sensorName: String, alarmKey: String?) {
        val current = _activeAlarms.value.toMutableMap()
        if (alarmKey != null) {
            current[sensorName] = alarmKey
        } else {
            current.remove(sensorName)
        }
        _activeAlarms.value = current
    }

    fun playPairingSuccessSound() {
        val ctx = appContext ?: return
        scope.launch(Dispatchers.Default) {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            var savedVol = -1
            try {
                savedVol = am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)
                val maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM)
                val targetVol = (savedVol + 2).coerceAtMost(maxVol)
                am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, targetVol, 0)

                val toneGen = android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 100)
                try {
                    repeat(3) {
                        toneGen.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 100)
                        delay(180)
                    }
                    delay(500)
                } finally {
                    toneGen.release()
                }
            } catch (e: Exception) {
                android.util.Log.e("TpmsManager", "Failed to play success tone: ${e.message}")
            } finally {
                // Always restore the original alarm volume, even if playback failed partway.
                if (savedVol >= 0) {
                    try {
                        am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, savedVol, 0)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun pairingSuccess(positionCode: Int) {
        pairingJob?.cancel()
        _pairingState.value = PairingState.Success(positionCode)
        playPairingSuccessSound()
        scope.launch {
            delay(3000)
            if (_pairingState.value is PairingState.Success) {
                _pairingState.value = PairingState.Idle
            }
        }
    }

    // Commands
    fun updatePairingStep(positionCode: Int, nextStep: PairingStep) {
        _pairingState.update { current ->
            if (current is PairingState.Pairing && current.positionCode == positionCode) current.copy(step = nextStep)
            else current
        }
    }

    fun startPairing(positionCode: Int) {
        // Frame: [0x55, 0xAA, 0x06, 0x01, position_code, checksum]
        val frame = ByteArray(6)
        frame[0] = 0x55.toByte()
        frame[1] = 0xAA.toByte()
        frame[2] = 0x06.toByte()
        frame[3] = 0x01.toByte()
        frame[4] = positionCode.toByte()
        frame[5] = calcChecksum(frame)
        com.die2ff.usbtpms.log.TpmsLog.i("Cmd", "Pairing start for ${positionName(positionCode)} (0x${positionCode.toString(16)}): ${hex(frame)}")
        _commandsToSend.tryEmit(frame)

        pairingJob?.cancel()
        pairingJob = scope.launch {
            for (i in 120 downTo 0) {
                // Atomic update: the parser may advance the step concurrently from the USB thread.
                _pairingState.update { current ->
                    val step = if (current is PairingState.Pairing) current.step else PairingStep.WAITING_FOR_DROP
                    PairingState.Pairing(positionCode, i, step)
                }
                delay(1000)
            }
            stopPairing() // Send stop pairing command to dongle so hardware exits pairing mode
        }
    }

    fun stopPairing() {
        pairingJob?.cancel()
        _pairingState.value = PairingState.Idle
        // Frame: [0x55, 0xAA, 0x06, 0x06, 0x00, checksum]
        val frame = ByteArray(6)
        frame[0] = 0x55.toByte()
        frame[1] = 0xAA.toByte()
        frame[2] = 0x06.toByte()
        frame[3] = 0x06.toByte()
        frame[4] = 0x00.toByte()
        frame[5] = calcChecksum(frame)
        com.die2ff.usbtpms.log.TpmsLog.i("Cmd", "Stop pairing: ${hex(frame)}")
        _commandsToSend.tryEmit(frame)
    }

    fun querySensorIds() {
        // Frame: [0x55, 0xAA, 0x06, 0x07, 0x00, checksum]
        val frame = ByteArray(6)
        frame[0] = 0x55.toByte()
        frame[1] = 0xAA.toByte()
        frame[2] = 0x06.toByte()
        frame[3] = 0x07.toByte()
        frame[4] = 0x00.toByte()
        frame[5] = calcChecksum(frame)
        com.die2ff.usbtpms.log.TpmsLog.d("Cmd", "Query sensor IDs: ${hex(frame)}")
        _commandsToSend.tryEmit(frame)
    }

    /**
     * Moves (exchanges) the sensors of two tyre positions in the receiver.
     *
     * Frame: [0x55, 0xAA, 0x07, 0x03, position1, position2, checksum]
     *
     * This is the "exchange tyres" command of the TY05/TY06 family. It is what the original
     * app used when the wheels are rotated (front tyres moved to the rear, etc.): the
     * receiver re-assigns the two stored sensor IDs to the new positions, so no sensor has
     * to be removed, re-paired or re-unscrewed.
     *
     * The local state is swapped optimistically as well, so the dashboard is correct
     * immediately even if the receiver is slow to confirm.
     */
    fun exchangeTyres(positionA: Int, positionB: Int): Boolean {
        if (positionA == positionB) return false
        if (TireNames.forPosition(positionA) == null || TireNames.forPosition(positionB) == null) {
            com.die2ff.usbtpms.log.TpmsLog.w("Cmd",
                "Rejected tyre exchange between invalid positions 0x${positionA.toString(16)} " +
                "and 0x${positionB.toString(16)}")
            return false
        }
        val frame = buildExchangeTyresFrame(positionA, positionB)
        com.die2ff.usbtpms.log.TpmsLog.i("Cmd",
            "Exchange tyres ${positionName(positionA)} <-> ${positionName(positionB)}: ${hex(frame)}")
        _commandsToSend.tryEmit(frame)

        // Swap the stored IDs and the cached readings so the UI follows the hardware at once.
        val ids = _sensorIds.value
        val idA = ids[positionA]
        val idB = ids[positionB]
        _sensorIds.update {
            val mutable = it.toMutableMap()
            if (idB != null) mutable[positionA] = idB else mutable.remove(positionA)
            if (idA != null) mutable[positionB] = idA else mutable.remove(positionB)
            mutable
        }
        prefs?.edit()?.putString("sensor_ids", serializeSensorIds(_sensorIds.value))?.apply()
        parser.swapPositions(positionA, positionB)
        return true
    }

    /** Builds the "exchange tyres" frame: [0x55, 0xAA, 0x07, 0x03, pos1, pos2, checksum]. */
    fun buildExchangeTyresFrame(positionA: Int, positionB: Int): ByteArray {
        val frame = ByteArray(7)
        frame[0] = 0x55.toByte()
        frame[1] = 0xAA.toByte()
        frame[2] = 0x07.toByte()
        frame[3] = 0x03.toByte()
        frame[4] = positionA.toByte()
        frame[5] = positionB.toByte()
        frame[6] = calcChecksum(frame)
        return frame
    }

    /**
     * Writes a sensor hardware ID to the receiver for a given tyre position.
     *
     * Frame: [0x55, 0xAA, 0x0A, 0x05, position_code, id0, id1, id2, id3, checksum]
     *
     * This is the "write sensor ID" command of the TY05/TY06 family (the same family
     * that answers the query-ID command with a 9-byte frame). It lets a replacement
     * sensor with a brand-new ID be registered without the unscrew/screw dance.
     * The ID must be 8 hexadecimal characters (4 bytes), e.g. "99D1127C".
     *
     * The ID is also stored locally so it is shown even if the dongle does not
     * acknowledge the write (older firmwares).
     */
    fun writeSensorId(positionCode: Int, hexId: String): Boolean {
        if (!isValidSensorId(hexId)) {            com.die2ff.usbtpms.log.TpmsLog.w("Cmd", "Rejected invalid sensor ID '$hexId' for ${positionName(positionCode)}")
            return false
        }
        val frame = buildWriteSensorIdFrame(positionCode, hexId)
        com.die2ff.usbtpms.log.TpmsLog.i("Cmd", "Write sensor ID ${normalizeSensorId(hexId)} for ${positionName(positionCode)}: ${hex(frame)}")
        _commandsToSend.tryEmit(frame)
        recordSensorId(positionCode, normalizeSensorId(hexId))
        return true
    }

    /** Called by the parser when the dongle acknowledges a write-ID command. */
    fun onSensorIdWritten(positionCode: Int, hexId: String) {
        recordSensorId(positionCode, hexId)
    }

    /**
     * Removes the sensor of ONE position from the receiver, leaving the others paired.
     *
     * The receiver's protocol has no documented "erase this sensor" command: the only
     * wipe it knows is the global reset (`55 AA 06 58 55`). Writing a zero ID to a single
     * position is therefore the per-sensor equivalent of the original app's "clear ID"
     * action: the receiver is told that no sensor is registered at that position, which
     * erases that one pairing and its cached reading while the other tyres keep working.
     *
     * Use [resetDevice] only when you really want to wipe every pairing.
     */
    fun clearSensor(positionCode: Int): Boolean {
        if (TireNames.forPosition(positionCode) == null) {
            com.die2ff.usbtpms.log.TpmsLog.w("Cmd",
                "Rejected clearing invalid position 0x${positionCode.toString(16)}")
            return false
        }
        val frame = buildWriteSensorIdFrame(positionCode, ZERO_SENSOR_ID)
        com.die2ff.usbtpms.log.TpmsLog.i("Cmd",
            "Clear sensor ${positionName(positionCode)} (write zero ID): ${hex(frame)}")
        _commandsToSend.tryEmit(frame)

        // Forget the ID and the cached reading of that position only, so the card goes back
        // to "searching" instead of showing the receiver's stale values.
        _sensorIds.update { it - positionCode }
        prefs?.edit()?.putString("sensor_ids", serializeSensorIds(_sensorIds.value))?.apply()
        parser.clearPosition(positionCode)
        com.die2ff.usbtpms.log.TpmsLog.w("Cmd",
            "Sensor ${positionName(positionCode)} removed: pair it again with Pair sensor.")
        return true
    }

    /** True when nothing is paired at this position (no ID known). */
    fun isPositionEmpty(positionCode: Int): Boolean = _sensorIds.value[positionCode] == null

    fun resetDevice() {
        // Frame: [0x55, 0xAA, 0x06, 0x58, 0x55, checksum]
        val frame = ByteArray(6)
        frame[0] = 0x55.toByte()
        frame[1] = 0xAA.toByte()
        frame[2] = 0x06.toByte()
        frame[3] = 0x58.toByte()
        frame[4] = 0x55.toByte()
        frame[5] = calcChecksum(frame)
        com.die2ff.usbtpms.log.TpmsLog.i("Cmd", "Reset device: ${hex(frame)}")
        _commandsToSend.tryEmit(frame)
        // The receiver answers by wiping its paired sensors and its cached readings, so the
        // app must forget them too. The old cached frames must not keep being shown as if
        // they were live data.
        clearSensorIds()
        parser.reset()
        com.die2ff.usbtpms.log.TpmsLog.w("Cmd",
            "Receiver reset: all paired sensors and cached readings are being erased. " +
            "Sensors must be paired again.")
    }

    /** Formats a frame as hex for the diagnostic log. */
    fun hex(frame: ByteArray): String = frame.joinToString(" ") { "%02X".format(it) }

    private fun calcChecksum(frame: ByteArray): Byte {
        val length = frame[2].toInt() and 0xFF
        var checksum = frame[0].toInt() and 0xFF
        for (i in 1 until length - 1) {
            checksum = checksum xor (frame[i].toInt() and 0xFF)
        }
        return checksum.toByte()
    }

    // -----------------------------------------------------------------------
    // Sensor-ID helpers (pure, unit-testable)
    // -----------------------------------------------------------------------

    /** Accepts "99D1127C" (any case, spaces/colons allowed). */
    fun normalizeSensorId(hexId: String): String =
        hexId.trim().replace(" ", "").replace(":", "").uppercase()

    fun isValidSensorId(hexId: String): Boolean {
        val clean = normalizeSensorId(hexId)
        return clean.length == 8 && clean.all { it in "0123456789ABCDEF" }
    }

    /**
     * Builds the "write sensor ID" frame used by the TY05/TY06 receiver family:
     * [0x55, 0xAA, 0x0A, 0x05, position_code, id0, id1, id2, id3, checksum]
     */
    fun buildWriteSensorIdFrame(positionCode: Int, hexId: String): ByteArray {
        val clean = normalizeSensorId(hexId)
        val frame = ByteArray(10)
        frame[0] = 0x55.toByte()
        frame[1] = 0xAA.toByte()
        frame[2] = 0x0A.toByte()
        frame[3] = 0x05.toByte()
        frame[4] = positionCode.toByte()
        for (i in 0 until 4) {
            frame[5 + i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        frame[9] = calcChecksum(frame)
        return frame
    }
}
