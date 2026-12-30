package com.die2ff.usbtpms

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.die2ff.usbtpms.i18n.TireNames
import com.die2ff.usbtpms.i18n.tireLabel
import com.die2ff.usbtpms.log.TpmsLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

class TpmsService : Service() {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.die2ff.usbtpms.USB_PERMISSION_SVC"
        private const val ALARM_REPEAT_MS = 60_000L  // repeat sound every 60 seconds
        /** How often the offline/silent-sensor check is re-evaluated (the threshold itself is user-set). */
        private const val OFFLINE_CHECK_TICK_MS = 15_000L
    }

    private val serviceScope = CoroutineScope(CoroutineName("TpmsServiceScope") + Job())

    private var usbPort: UsbSerialPort? = null
    @Volatile private var isConnected = false
    private var readJob: Job? = null
    private var writeJob: Job? = null
    private var alarmJob: Job? = null

    // The USB permission dialog is a system dialog we cannot suppress. We only show it
    // once per service lifetime (and never again after the user denied it) so the head
    // unit does not keep popping it up at every retry / boot.
    @Volatile private var permissionRequestedThisSession = false

    private val mainHandler = Handler(Looper.getMainLooper())
    // Alarm state
    @Volatile private var isAlarmActive = false
    private var lastActiveAlarmKey: String? = null
    /** Last silent-sensor notice shown in the notification, to avoid re-posting it every frame. */
    private var lastQuietNoticeKey: String? = null
    private var savedAlarmVolume: Int = -1 // saved original volume to restore on stop

    // Repeating sound runnable - fires every ALARM_REPEAT_MS while alarm is active
    private val alarmSoundRunnable = object : Runnable {
        override fun run() {
            if (!isAlarmActive) return
            playAlarmSound(boostVolume = false)
            mainHandler.postDelayed(this, ALARM_REPEAT_MS)
        }
    }

    // Track initial ping callbacks so they can be cancelled on re-trigger
    private val initialPingRunnable1 = Runnable {
        if (isAlarmActive) playAlarmSound(boostVolume = false)
    }
    private val initialPingRunnable2 = Runnable {
        if (isAlarmActive) playAlarmSound(boostVolume = false)
    }

    // Data class for tracking history
    private data class TireHistory(val time: Long, val pressure: Float, val temp: Int)

    // Tracks pressure/temp history for slow leak detection (thread-safe)
    private val pressureHistory = java.util.concurrent.ConcurrentHashMap<String, MutableList<TireHistory>>()

    // -----------------------------------------------------------------------
    // USB permission receiver (lives inside the service — works without UI)
    // -----------------------------------------------------------------------
    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (ACTION_USB_PERMISSION != intent.action) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            if (granted) {
                TpmsLog.i("Usb", "Permission granted for ${device?.deviceName}")
                UsbPermissionStore.recordDecision(this@TpmsService, device, granted = true)
                connectUsb()
            } else {
                TpmsLog.w("Usb", "Permission denied for ${device?.deviceName} — will not ask again")
                // Remember the denial so the service does not keep re-opening the dialog
                // on every retry, every boot and every app launch.
                UsbPermissionStore.recordDecision(this@TpmsService, device, granted = false)
            }
        }
    }

    // -----------------------------------------------------------------------
    // USB attach/detach receiver
    // -----------------------------------------------------------------------
    private val usbAttachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                "com.die2ff.usbtpms.ACTION_CONNECT_USB" -> {
                    TpmsLog.i("Usb", "Device attached — connecting")
                    // A fresh plug-in is an explicit user action: allow one new prompt.
                    permissionRequestedThisSession = false
                    connectUsb()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    TpmsLog.w("Usb", "Device detached")
                    disconnectUsb()
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------------
    override fun onCreate() {
        super.onCreate()
        TpmsLog.init(this)
        TpmsLog.i("Service", "Monitoring service started")
        TpmsManager.init(this)
        createNotificationChannel()
        startForeground(1, createNotification())

        // Register receivers
        val attachFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction("com.die2ff.usbtpms.ACTION_CONNECT_USB")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbPermissionReceiver, IntentFilter(ACTION_USB_PERMISSION), Context.RECEIVER_NOT_EXPORTED)
            registerReceiver(usbAttachReceiver, attachFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbPermissionReceiver, IntentFilter(ACTION_USB_PERMISSION))
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbAttachReceiver, attachFilter)
        }

        // Start monitoring
        startAlarmMonitor()

        // Try to connect immediately; if no permission, request it.
        // Also start a retry loop for the first 3 minutes after boot.
        connectUsb()
        startConnectionRetryLoop()

        serviceScope.launch {
            TpmsManager.isTestingSound.collect { testing ->
                if (testing) {
                    startTestSoundLoop()
                } else {
                    stopTestSoundLoop()
                }
            }
        }

        serviceScope.launch {
            TpmsManager.alarmSnoozedEvent.collect {
                evaluateAlarms(TpmsManager.tpmsState.value)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "com.die2ff.usbtpms.ACTION_SNOOZE") {
            val key = intent.getStringExtra("ALARM_KEY")
            if (key != null) {
                val tireName = key.substringBefore(":")
                TpmsManager.snoozeTireAlarms(tireName, 10 * 60_000L)
                TpmsLog.i("Alarm", "Snoozed 10 min from notification: $key")
            }
        }
        connectUsb()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(usbPermissionReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(usbAttachReceiver) } catch (_: Exception) {}
        disconnectUsb()
        serviceScope.cancel()
        stopAlarmSound()
        stopTestSoundLoop()
    }

    // -----------------------------------------------------------------------
    // Connection retry loop — critical for background / boot startup
    // After boot the USB permission dialog may need a moment to be shown and
    // accepted. We retry every 5 s for the first 3 minutes (asking for permission),
    // then keep retrying every 15 s for as long as the service runs — but only
    // silently, so a transient read error never leaves monitoring dead.
    // -----------------------------------------------------------------------
    private fun startConnectionRetryLoop() {
        serviceScope.launch {
            var attempt = 0
            while (isActive) {
                val boostPhase = attempt < 36   // 36 × 5 s = 3 minutes
                delay(if (boostPhase) 5_000 else 15_000)
                if (!isConnected) {
                    Log.d("TpmsService", "Retry connect attempt $attempt")
                    connectUsb(requestPermission = boostPhase)
                }
                attempt++
            }
        }
    }

    // -----------------------------------------------------------------------
    // USB helpers
    // -----------------------------------------------------------------------
    @Synchronized
    private fun connectUsb(requestPermission: Boolean = true) {
        if (isConnected) return
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        if (drivers.isEmpty()) {
            TpmsLog.d("Usb", "No USB serial driver found")
            return
        }

        val driver = drivers.firstOrNull {
            it.device.vendorId == 0x1A86 &&
                    (it.device.productId == 0x7523 || it.device.productId == 0x5523)
        } ?: drivers.first()

        val device = driver.device

        // *** KEY FIX: if we don't have permission, REQUEST it from the service ***
        if (!manager.hasPermission(device)) {
            if (!requestPermission) return
            // Respect a previous "deny": never show the USB dialog again.
            if (UsbPermissionStore.wasDenied(this, device)) {
                TpmsLog.d("Usb", "Permission was denied previously — not asking again")
                return
            }
            // Ask at most once per service session. Android re-revokes the grant on reboot,
            // so after a reboot we must ask again — but we must not spam the dialog on every
            // 5-second retry while the user has not answered yet.
            if (permissionRequestedThisSession) return
            permissionRequestedThisSession = true
            TpmsLog.i("Usb", "Requesting USB permission (${device.deviceName})")
            val flags = UsbPermissionStore.pendingIntentFlags()
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
            val pi = PendingIntent.getBroadcast(this, 2, intent, flags)
            manager.requestPermission(device, pi)
            return
        }

        try {
            val connection = manager.openDevice(device) ?: return
            val port = driver.ports[0]
            port.open(connection)
            port.setParameters(19200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            usbPort = port
            isConnected = true
            // The receiver replays its cache as soon as the port opens. Start from a clean
            // slate so no timestamp or "verified" flag survives from the previous session.
            TpmsManager.parser.reset()
            TpmsManager.setConnected(true)
            TpmsLog.i("Usb", "Connected at 19200 8N1 (${device.deviceName})")
            startCommunicationLoops()
        } catch (e: Exception) {
            TpmsLog.e("Usb", "Connection failed: ${e.message}")
            disconnectUsb()
        }
    }

    @Synchronized
    private fun disconnectUsb() {
        readJob?.cancel()
        writeJob?.cancel()
        try { usbPort?.close() } catch (_: Exception) {}
        usbPort = null
        isConnected = false
        TpmsManager.setConnected(false)
        TpmsLog.w("Usb", "Disconnected")
    }

    private fun startCommunicationLoops() {
        readJob?.cancel()
        writeJob?.cancel()

        readJob = serviceScope.launch(Dispatchers.IO) {
            val buffer = ByteArray(1024)
            while (isActive && isConnected) {
                val port = usbPort ?: break
                try {
                    val n = port.read(buffer, 1000)
                    if (n > 0) TpmsManager.parser.processBytes(buffer.copyOf(n))
                } catch (e: Exception) {
                    TpmsLog.e("Usb", "Read error: ${e.message}")
                    mainHandler.post { disconnectUsb() }
                    break
                }
                delay(10)
            }
        }

        writeJob = serviceScope.launch(Dispatchers.IO) {
            TpmsManager.commandsToSend.collect { bytes ->
                if (isConnected) {
                    try {
                        usbPort?.write(bytes, 1000)
                        TpmsLog.d("Usb", "TX ${TpmsManager.hex(bytes)}")
                    } catch (e: Exception) {
                        TpmsLog.e("Usb", "Write error: ${e.message}")
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Alarm monitor — re-evaluates on EVERY new TPMS packet AND on threshold
    // changes (so sound plays immediately when user tweaks settings in UI)
    // -----------------------------------------------------------------------
    private fun startAlarmMonitor() {
        alarmJob?.cancel()
        alarmJob = serviceScope.launch {
            combine(
                TpmsManager.tpmsState,
                TpmsManager.lowPressurePsi,
                TpmsManager.highPressurePsi,
                TpmsManager.highTempC
            ) { state, _, _, _ -> state }
                .collectLatest { state ->
                    evaluateAlarms(state)
                }
        }
        serviceScope.launch {
            merge(
                TpmsManager.tpmsState.map { Unit },
                TpmsManager.activeAlarms.map { Unit },
                TpmsManager.lowPressurePsi.map { Unit },
                TpmsManager.highPressurePsi.map { Unit },
                TpmsManager.highTempC.map { Unit },
                TpmsManager.spareEnabled.map { Unit }
            ).collect {
                TpmsWidgetProvider.updateAll(this@TpmsService)
            }
        }
        // Also re-evaluate on a plain timer. If the USB link drops entirely (cable knocked
        // loose, receiver dies), tpmsState stops changing and the collector above never
        // re-fires — without this, a full signal loss would never trigger the offline alarm.
        serviceScope.launch {
            while (isActive) {
                delay(OFFLINE_CHECK_TICK_MS)
                evaluateAlarms(TpmsManager.tpmsState.value)
                TpmsWidgetProvider.updateAll(this@TpmsService)
            }
        }
    }

    private fun alarmSeverity(key: String): Int = when {
        key.endsWith(":FastLeak") -> 100
        key.endsWith(":Low")      -> 80
        key.endsWith(":High")     -> 70
        key.endsWith(":Temp")     -> 60
        key.endsWith(":SlowLeak") -> 50
        key.endsWith(":Batt")     -> 30
        key.endsWith(":Offline")  -> 20
        else                      -> 0
    }

    private val evaluateLock = Any()

    /** Last alarm key reported per tyre, so transitions are logged once and not every frame. */
    private val lastAlarmPerTire = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Human-readable silence duration for the offline alert ("12 min", "1 h 05 min"). */
    private fun formatSilence(ageMs: Long): String {
        val totalMin = (ageMs / 60_000L).toInt()
        return if (totalMin < 60) getString(R.string.silence_minutes, totalMin)
               else getString(R.string.silence_hours, totalMin / 60, totalMin % 60)
    }

    private fun alarmKindLabel(key: String): String = when {
        key.endsWith(":FastLeak") -> getString(R.string.alarm_kind_fast_leak)
        key.endsWith(":Low")      -> getString(R.string.alarm_kind_low)
        key.endsWith(":High")     -> getString(R.string.alarm_kind_high)
        key.endsWith(":Temp")     -> getString(R.string.alarm_kind_temp)
        key.endsWith(":SlowLeak") -> getString(R.string.alarm_kind_slow_leak)
        key.endsWith(":Batt")     -> getString(R.string.alarm_kind_batt)
        key.endsWith(":Offline")  -> getString(R.string.alarm_kind_offline)
        else                      -> key
    }

    /** Human-readable, localised snapshot of the tyre that raised the alarm (log + overlay). */
    private fun tireDetails(name: String, tire: TireData?): String {
        val sb = StringBuilder()
        if (tire != null) {
            sb.appendLine(getString(R.string.detail_pressure,
                "${"%.2f".format(tire.pressurePsi / 14.5038)} bar (${"%.1f".format(tire.pressurePsi)} psi)"))
            sb.appendLine(getString(R.string.detail_temperature, "${tire.temperatureC} °C"))
            sb.appendLine(getString(R.string.detail_status,
                "0x${tire.status.toString(16).uppercase().padStart(2, '0')}",
                if (tire.noSignal) getString(R.string.detail_status_no_signal) else "",
                if (tire.isLowBattery) getString(R.string.detail_status_low_battery) else ""))
            val lastReading = tire.measurementAgeMs() / 1000
            sb.appendLine(getString(R.string.detail_last_reading, lastReading))
            if (tire.cached) sb.appendLine(getString(R.string.detail_cached))
        } else {
            sb.appendLine(getString(R.string.detail_no_data))
        }
        val positionCode = TireNames.positionCode(name)
        val id = TpmsManager.sensorIds.value[positionCode]
        sb.appendLine(getString(R.string.detail_sensor_id, id ?: getString(R.string.value_unknown)))
        sb.append(getString(R.string.detail_thresholds,
            "${"%.2f".format(TpmsManager.lowPressurePsi.value / 14.5038)} bar",
            "${"%.2f".format(TpmsManager.highPressurePsi.value / 14.5038)} bar",
            TpmsManager.highTempC.value))
        return sb.toString()
    }

    // Called concurrently from the state collector, the offline timer and snooze events.
    private fun evaluateAlarms(state: TpmsState) = synchronized(evaluateLock) {
        evaluateAlarmsLocked(state)
    }

    private fun evaluateAlarmsLocked(state: TpmsState) {
        if (!isConnected) {
            // When USB is disconnected, clear active alarm state and do not sound false offline alarms
            mainHandler.post {
                if (isAlarmActive) {
                    stopAlarmSound()
                    lastActiveAlarmKey = null
                    updateNotification(null, null)
                }
            }
            return
        }

        val tires = buildList {
            add(TireNames.FRONT_LEFT to state.frontLeft)
            add(TireNames.FRONT_RIGHT to state.frontRight)
            add(TireNames.REAR_LEFT to state.rearLeft)
            add(TireNames.REAR_RIGHT to state.rearRight)
            // The fifth (spare) tyre is only monitored when the user enables it.
            if (TpmsManager.spareEnabled.value) add(TireNames.SPARE to state.spare)
        }

        val lowPsi        = TpmsManager.lowPressurePsi.value
        val highPsi       = TpmsManager.highPressurePsi.value
        val highTmp       = TpmsManager.highTempC.value
        val useBar        = TpmsManager.useBar.value
        val useFahrenheit = TpmsManager.useFahrenheit.value
        val offlineMinutes = TpmsManager.offlineAlarmMinutes.value
        val offlineThresholdMs = offlineMinutes * 60_000L
        val offlineAlarmSound = TpmsManager.offlineAlarmSound.value
        val now           = System.currentTimeMillis()

        var globalActiveAlarmMsg: String? = null
        var globalActiveAlarmKey: String? = null
        var highestSeverity = -1
        // Alarms that went from "none" to "raised" in this very evaluation. They always get
        // an overlay, even if a higher-severity alarm was already active.
        var newlyRaisedMsg: String? = null
        var newlyRaisedKey: String? = null
        var newlyRaisedTire: String? = null
        var newlyRaisedSeverity = -1
        // A silent sensor is not a safety emergency by default: it is reported on the tyre
        // card and as a quiet notification, without sound or full-screen overlay.
        var silentInfoMsg: String? = null
        var silentInfoKey: String? = null

        val pState = TpmsManager.pairingState.value
        val pairingPositionCode = if (pState is PairingState.Pairing) pState.positionCode else null

        for ((name, tire) in tires) {
            if (tire == null) {
                TpmsManager.updateActiveAlarm(name, null)
                continue
            }

            // 1. Skip sensor if it is currently in pairing mode
            val positionCode = TireNames.positionCode(name)
            if (pairingPositionCode != null && pairingPositionCode == positionCode) {
                TpmsManager.updateActiveAlarm(name, null)
                continue // Do not check alarms for this tire while it is pairing!
            }

            // Thread-safe slow-leak history
            val history = pressureHistory.getOrPut(name) { mutableListOf() }
            synchronized(history) {
                history.add(TireHistory(now, tire.pressurePsi.toFloat(), tire.temperatureC))
                history.removeAll { it.time < now - 900_000 }
            }

            var tireAlarmKey: String? = null
            var tireAlarmMsg: String? = null

            // Prioritized per-tire evaluations:
            // 1. Fast Leak / Hardware Error Alarm (0x08 bitmask) - highest safety priority
            if ((tire.status and 0x08) != 0) {
                tireAlarmKey = "$name:FastLeak"
                tireAlarmMsg = getString(R.string.alarm_fast_leak, tireLabel(name))
            }
            // 2. Low Pressure Alarm
            else if (tire.pressurePsi < lowPsi) {
                tireAlarmKey = "$name:Low"
                tireAlarmMsg = if (useBar) getString(R.string.alarm_low_bar, tireLabel(name), tire.pressurePsi / 14.5038)
                               else        getString(R.string.alarm_low_psi, tireLabel(name), tire.pressurePsi)
            }
            // 3. High Pressure Alarm
            else if (tire.pressurePsi > highPsi) {
                tireAlarmKey = "$name:High"
                tireAlarmMsg = if (useBar) getString(R.string.alarm_high_bar, tireLabel(name), tire.pressurePsi / 14.5038)
                               else        getString(R.string.alarm_high_psi, tireLabel(name), tire.pressurePsi)
            }
            // 4. High Temperature Alarm (respects useFahrenheit)
            else if (tire.temperatureC > highTmp) {
                tireAlarmKey = "$name:Temp"
                tireAlarmMsg = if (useFahrenheit) getString(R.string.alarm_temp_fahrenheit, tireLabel(name), Math.round(tire.temperatureC * 9f / 5f + 32f))
                               else               getString(R.string.alarm_temp_celsius, tireLabel(name), tire.temperatureC)
            }
            // 5. Slow Leak Alarm
            //    The spare sensor only wakes up sporadically, so its history is too sparse
            //    to detect a slow leak reliably: skip that check for the spare only.
            else {
                val hasSlowLeak = name != TireNames.SPARE && synchronized(history) {
                    history.size >= 2 && run {
                        val oldData = history.first()
                        val timeDelta = now - oldData.time
                        if (timeDelta < 300_000) return@run false
                        val rawPressureDrop = oldData.pressure - tire.pressurePsi
                        if (rawPressureDrop <= 2.0f) return@run false
                        val tempDrop = oldData.temp - tire.temperatureC
                        if (tempDrop > 5) return@run false
                        val expectedPressureDrop = tempDrop * 0.16f
                        val adjustedOldPressure = oldData.pressure - expectedPressureDrop
                        (adjustedOldPressure - tire.pressurePsi) > 2.0f
                    }
                }
                if (hasSlowLeak) {
                    tireAlarmKey = "$name:SlowLeak"
                    tireAlarmMsg = if (useBar) getString(R.string.alarm_slow_leak_bar, tireLabel(name), tire.pressurePsi / 14.5038)
                                   else        getString(R.string.alarm_slow_leak_psi, tireLabel(name), tire.pressurePsi)
                }
                // 6. Low Battery Alarm
                else if (tire.isLowBattery) {
                    tireAlarmKey = "$name:Batt"
                    tireAlarmMsg = getString(R.string.alarm_low_battery, tireLabel(name))
                }
                // 7. Sensor silent / Offline Alarm (only when USB is connected and this specific
                // sensor dropped). The threshold and whether it is audible are user settings: a
                // silent sensor (dead battery, receiver out of range) is a different problem from
                // a tyre losing pressure, so by default it only shows on the card/notification.
                // The spare sensor only transmits when its pressure changes or the wheel turns,
                // so it is normal for it to stay silent for long periods: never alarm on it.
                //
                // The age is measured from the last PROVEN measurement, not from the last
                // re-broadcast: the receiver replays its cache every couple of seconds and the
                // no-signal bit is never set by this firmware, so anything based on "when did
                // a frame arrive" would always look live, even for a sensor that does not exist.
                else if (name != TireNames.SPARE && offlineMinutes > 0) {
                    val ageMs = tire.measurementAgeMs(now)
                    if (ageMs > offlineThresholdMs) {
                        tireAlarmKey = "$name:Offline"
                        tireAlarmMsg = getString(
                            if (tire.cached) R.string.alarm_offline_cached else R.string.alarm_offline,
                            tireLabel(name), formatSilence(ageMs)
                        )
                    }
                }
            }

            // A silent sensor (offline) is informational by default: it does not play the
            // loud alarm nor pop the full-screen overlay, it only updates the tyre card and
            // a low-priority notification. The user can promote it to a real alarm in Settings.
            val isSilentInfo = tireAlarmKey?.endsWith(":Offline") == true && !offlineAlarmSound

            TpmsManager.updateActiveAlarm(name, tireAlarmKey)

            // Log each alarm transition exactly once (this runs on every frame).
            val previousKey = lastAlarmPerTire[name]
            if (tireAlarmKey != previousKey) {
                if (tireAlarmKey != null) {
                    lastAlarmPerTire[name] = tireAlarmKey
                    TpmsLog.w("Alarm", "RAISED ${tireLabel(name)} [${alarmKindLabel(tireAlarmKey)}] $tireAlarmMsg | " +
                        "psi=${"%.1f".format(tire.pressurePsi)} temp=${tire.temperatureC}C " +
                        "status=0x${tire.status.toString(16).uppercase().padStart(2, '0')}")
                    // A snoozed alarm must not pop the overlay (the user silenced it).
                    val snoozeUntil = TpmsManager.snoozedAlarms[tireAlarmKey] ?: 0L
                    val severity = alarmSeverity(tireAlarmKey)
                    if (!isSilentInfo && now >= snoozeUntil && severity > newlyRaisedSeverity) {
                        newlyRaisedSeverity = severity
                        newlyRaisedKey = tireAlarmKey
                        newlyRaisedMsg = tireAlarmMsg
                        newlyRaisedTire = name
                    }
                } else {
                    lastAlarmPerTire.remove(name)
                    if (previousKey != null) {
                        TpmsLog.i("Alarm", "CLEARED ${tireLabel(name)} [${alarmKindLabel(previousKey)}]")
                    }
                }
            }

            if (tireAlarmKey != null) {
                val snoozeTime = TpmsManager.snoozedAlarms[tireAlarmKey] ?: 0L
                if (now >= snoozeTime) {
                    if (isSilentInfo) {
                        // Keep the quiet notice; a real safety alarm always wins over it.
                        if (silentInfoMsg == null) {
                            silentInfoMsg = tireAlarmMsg
                            silentInfoKey = tireAlarmKey
                        }
                    } else {
                        val severity = alarmSeverity(tireAlarmKey)
                        if (severity > highestSeverity) {
                            highestSeverity = severity
                            globalActiveAlarmKey = tireAlarmKey
                            globalActiveAlarmMsg = tireAlarmMsg
                        }
                    }
                }
            }
        }

        // Snapshot the tyre that produced the alarm, so the overlay keeps its details even
        // if the condition clears a second later (that is exactly what the user complained
        // about: the alert sounded and vanished before it could be read).
        val overlayKey = newlyRaisedKey ?: globalActiveAlarmKey
        val overlayMsg = newlyRaisedMsg ?: globalActiveAlarmMsg
        val alarmTireName = (newlyRaisedTire ?: overlayKey?.substringBefore(":"))
        val alarmTire = when (alarmTireName) {
            TireNames.FRONT_LEFT -> state.frontLeft
            TireNames.FRONT_RIGHT -> state.frontRight
            TireNames.REAR_LEFT -> state.rearLeft
            TireNames.REAR_RIGHT -> state.rearRight
            TireNames.SPARE -> state.spare
            else -> null
        }
        val overlayInfo = if (overlayKey != null && overlayMsg != null && alarmTireName != null) {
            AlarmOverlayInfo(
                key = overlayKey,
                tireName = alarmTireName,
                title = alarmKindLabel(overlayKey),
                message = overlayMsg,
                details = tireDetails(alarmTireName, alarmTire)
            )
        } else null

        // Post to main thread
        mainHandler.post {
            if (globalActiveAlarmMsg != null && globalActiveAlarmKey != null) {
                val isNewAlarmType = globalActiveAlarmKey != lastActiveAlarmKey
                if (!isAlarmActive || isNewAlarmType) {
                    startAlarmSound()
                    lastActiveAlarmKey = globalActiveAlarmKey
                    updateNotification(globalActiveAlarmMsg, globalActiveAlarmKey)
                }
                // Sticky overlay for every alarm that has just been raised (and for the
                // highest one while it stays active). Only a user tap dismisses it.
                if (newlyRaisedKey != null || !isAlarmActive) {
                    overlayInfo?.let { TpmsManager.showAlarmOverlay(it) }
                }
            } else if (silentInfoMsg != null) {
                // Sensor-silent notice: never sounds and never covers the screen. It just
                // updates the persistent notification so the driver can see it at a glance.
                if (isAlarmActive) {
                    stopAlarmSound()
                    lastActiveAlarmKey = null
                }
                // Re-post only when the notice changes, so a silent tyre does not rewrite the
                // notification on every frame.
                if (silentInfoKey != lastQuietNoticeKey) {
                    lastQuietNoticeKey = silentInfoKey
                    updateNotification(silentInfoMsg, silentInfoKey, quiet = true)
                }
            } else {
                if (isAlarmActive) {
                    stopAlarmSound()
                    lastActiveAlarmKey = null
                }
                if (lastQuietNoticeKey != null) {
                    lastQuietNoticeKey = null
                    updateNotification(null, null)
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Audio Sound Test Loop Helpers
    // -----------------------------------------------------------------------
    private var testSoundJob: Job? = null

    private fun startTestSoundLoop() {
        testSoundJob?.cancel()
        // Save current volume before test boost
        if (savedAlarmVolume < 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                savedAlarmVolume = am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)
            } catch (_: Exception) {}
        }
        testSoundJob = serviceScope.launch {
            while (isActive) {
                val isPlaying = synchronized(this@TpmsService) {
                    activeMediaPlayer?.isPlaying == true
                }
                if (!isPlaying) {
                    playAlarmSound(boostVolume = true)
                }
                delay(1000)
            }
        }
    }

    private fun stopTestSoundLoop() {
        testSoundJob?.cancel()
        testSoundJob = null
        stopCurrentSound()
        // Restore original volume after test
        if (savedAlarmVolume >= 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, savedAlarmVolume, 0)
            } catch (_: Exception) {}
            savedAlarmVolume = -1
        }
    }

    // -----------------------------------------------------------------------
    // Alarm sound — 3 quick pings on first trigger, then repeat every 60 s
    // Stops on snooze or when alarm condition clears naturally.
    // Volume is boosted for first ping only, original volume restored on stop.
    // -----------------------------------------------------------------------
    private fun startAlarmSound() {
        isAlarmActive = true
        mainHandler.removeCallbacks(alarmSoundRunnable)
        mainHandler.removeCallbacks(initialPingRunnable1)
        mainHandler.removeCallbacks(initialPingRunnable2)
        // Save original volume once, before any boost
        if (savedAlarmVolume < 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                savedAlarmVolume = am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)
            } catch (_: Exception) {}
        }
        // Play 3 immediate pings (t=0, t=800ms, t=1600ms) — first one boosted
        playAlarmSound(boostVolume = true)
        mainHandler.postDelayed(initialPingRunnable1, 800)
        mainHandler.postDelayed(initialPingRunnable2, 1600)
        // Then begin the 60-second repeating cycle (no boost)
        mainHandler.postDelayed(alarmSoundRunnable, ALARM_REPEAT_MS)
    }

    private fun stopAlarmSound() {
        isAlarmActive = false
        mainHandler.removeCallbacks(alarmSoundRunnable)
        mainHandler.removeCallbacks(initialPingRunnable1)
        mainHandler.removeCallbacks(initialPingRunnable2)
        stopCurrentSound()
        // Restore original alarm volume
        if (savedAlarmVolume >= 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, savedAlarmVolume, 0)
            } catch (_: Exception) {}
            savedAlarmVolume = -1
        }
    }

    private var activeMediaPlayer: MediaPlayer? = null
    private var audioFocusRequest: android.media.AudioFocusRequest? = null

    @Synchronized
    private fun abandonAudioFocus() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus { }
            }
        } catch (e: Exception) {
            Log.e("TpmsService", "Error abandoning audio focus: ${e.message}")
        }
    }

    @Synchronized
    private fun playAlarmSound(boostVolume: Boolean = false) {
        stopCurrentSound()
        
        val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        
        // Request audio focus to duck music
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val focusRequest = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { }
                .build()
            audioFocusRequest = focusRequest
            am.requestAudioFocus(focusRequest)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus({ }, android.media.AudioManager.STREAM_ALARM, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }

        if (boostVolume) {
            try {
                val maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM)
                am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, maxVol, 0)
            } catch (e: Exception) {
                Log.e("TpmsService", "Failed to set stream max volume: ${e.message}")
            }
        }
        try {
            val mp = MediaPlayer()
            activeMediaPlayer = mp
            val uriStr = TpmsManager.alarmSoundUri.value
            if (uriStr != null) {
                mp.setDataSource(this, Uri.parse(uriStr))
            } else {
                val afd = resources.openRawResourceFd(R.raw.alarm_ping)
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
            }

            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setOnCompletionListener { 
                it.release() 
                synchronized(this) {
                    if (activeMediaPlayer == it) {
                        activeMediaPlayer = null
                    }
                }
                abandonAudioFocus() // Restore ducked car music volume immediately
            }
            mp.prepare()
            mp.start()
            Log.d("TpmsService", "🔔 Alarm sound played (custom: ${uriStr != null})")
        } catch (e: Exception) {
            Log.e("TpmsService", "Sound playback failed: ${e.message}", e)
            try { activeMediaPlayer?.release() } catch (_: Exception) {}
            activeMediaPlayer = null
            try {
                val mp = MediaPlayer()
                activeMediaPlayer = mp
                val afd = resources.openRawResourceFd(R.raw.alarm_ping)
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                mp.setOnCompletionListener { 
                    it.release() 
                    synchronized(this) {
                        if (activeMediaPlayer == it) {
                            activeMediaPlayer = null
                        }
                    }
                    abandonAudioFocus()
                }
                mp.prepare()
                mp.start()
                Log.d("TpmsService", "🔔 Fallback alarm sound played")
            } catch (e2: Exception) {
                Log.e("TpmsService", "Fallback sound playback also failed: ${e2.message}", e2)
            }
        }
    }

    @Synchronized
    private fun stopCurrentSound() {
        abandonAudioFocus()
        try {
            activeMediaPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.release()
            }
        } catch (e: Exception) {
            Log.e("TpmsService", "Error stopping sound: ${e.message}")
        }
        activeMediaPlayer = null
    }

    // -----------------------------------------------------------------------
    // Notification helpers
    // -----------------------------------------------------------------------
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            
            // Standard persistent notification channel (silent/minimized)
            val ch = NotificationChannel(
                "TPMS_CHANNEL", getString(R.string.channel_monitoring), NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.channel_monitoring_desc) }
            nm.createNotificationChannel(ch)

            // Dedicated alert channel with high importance so heads-up banners & fullScreenIntent work
            val alertCh = NotificationChannel(
                "TPMS_ALERT_CHANNEL", getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.channel_alerts_desc)
                enableVibration(true)
            }
            nm.createNotificationChannel(alertCh)
        }
    }

    private fun createNotification(alertMsg: String? = null, alertKey: String? = null, quiet: Boolean = false): Notification {
        val isAlert = alertMsg != null && alertKey != null
        // A quiet alert (silent sensor) stays on the low-importance channel: no heads-up
        // banner, no sound, no full-screen intent. It is informative, not an emergency.
        val channelId = if (isAlert && !quiet) "TPMS_ALERT_CHANNEL" else "TPMS_CHANNEL"
        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOnlyAlertOnce(true)

        val appFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val appIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (isAlert && !quiet) putExtra("TRIGGER_ALARM", true)
        }
        val appPi = PendingIntent.getActivity(this, 102, appIntent, appFlags)
        builder.setContentIntent(appPi)

        if (alertMsg != null && alertKey != null) {
            builder.setContentTitle(getString(if (quiet) R.string.notif_notice_title else R.string.notif_alert_title))
                .setContentText(alertMsg)
                .setPriority(if (quiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
                .setCategory(if (quiet) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_ALARM)
                .setColor(if (quiet) Color.rgb(255, 170, 0) else Color.RED)

            if (quiet) {
                // Informative only: no full-screen intent, no wake-up, no sound.
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(alertMsg))
                return builder.build()
            }

            // Wake the screen and bring the app to front even when the phone is locked
            // or fully backgrounded.
            val canFullScreen = if (Build.VERSION.SDK_INT >= 34) {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent()
            } else true
            if (canFullScreen) {
                builder.setFullScreenIntent(appPi, true)
            } else {
                Log.w("TpmsService", "Full-screen intent not permitted by system; alert will only show as a notification")
            }

            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val snoozeIntent = Intent(this, TpmsService::class.java).apply {
                action = "com.die2ff.usbtpms.ACTION_SNOOZE"
                putExtra("ALARM_KEY", alertKey)
            }
            val snoozePi = PendingIntent.getService(this, 101, snoozeIntent, flags)
            builder.addAction(android.R.drawable.ic_lock_silent_mode, getString(R.string.notif_snooze_action), snoozePi)
        } else {
            builder.setContentTitle(getString(R.string.notif_monitoring_title))
                .setContentText(getString(R.string.notif_monitoring_text))
                .setPriority(NotificationCompat.PRIORITY_LOW)
        }

        return builder.build()
    }

    private fun updateNotification(alertMsg: String? = null, alertKey: String? = null, quiet: Boolean = false) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(1, createNotification(alertMsg, alertKey, quiet))
    }
}
