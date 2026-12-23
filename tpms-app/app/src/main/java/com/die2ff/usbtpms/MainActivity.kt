package com.die2ff.usbtpms

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import com.die2ff.usbtpms.log.TpmsLog
import com.die2ff.usbtpms.ui.AlarmOverlayHost
import com.die2ff.usbtpms.ui.ExchangeUI
import com.die2ff.usbtpms.ui.LogUI
import com.die2ff.usbtpms.ui.PairingUI
import com.die2ff.usbtpms.ui.SettingsUI
import com.die2ff.usbtpms.ui.TpmsDashboard
import com.die2ff.usbtpms.ui.UpdateDialogHost
import com.die2ff.usbtpms.update.UpdateManager
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val ACTION_USB_PERMISSION = "com.die2ff.usbtpms.USB_PERMISSION"
    private val currentIntent = mutableStateOf<Intent?>(null)

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (ACTION_USB_PERMISSION == intent.action) {
                synchronized(this) {
                    val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        device?.let {
                            Log.d("MainActivity", "Permission granted for device $it")
                            UsbPermissionStore.recordDecision(context, it, granted = true)
                            sendBroadcast(Intent("com.die2ff.usbtpms.ACTION_CONNECT_USB").setPackage(packageName))
                        }
                    } else {
                        Log.d("MainActivity", "Permission denied for device $device")
                        // Remember the denial so the dialog is not shown again on every launch.
                        UsbPermissionStore.recordDecision(context, device, granted = false)
                        Toast.makeText(context, context.getString(R.string.toast_usb_permission_denied), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentIntent.value = intent
        TpmsManager.init(this)
        UpdateManager.init(this)
        TpmsLog.init(this)
        TpmsLog.i("App", "MainActivity created (v${com.die2ff.usbtpms.BuildConfig.VERSION_NAME})")

        // Register USB permission receiver. The PendingIntent broadcast is sent by the
        // system with an explicit package, so the receiver only needs to be non-exported.
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbPermissionReceiver, filter)
        }

        // Request notification permission for Android 13+
        checkNotificationPermission()

        // Scan and request USB permissions if needed
        checkUsbPermission()

        // Start background service
        val serviceIntent = Intent(this, TpmsService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        setContent {
            var currentScreen by remember { mutableStateOf("dashboard") }
            val tpmsState by TpmsManager.tpmsState.collectAsState()
            val activeIntent = currentIntent.value

            LaunchedEffect(activeIntent) {
                if (activeIntent?.getBooleanExtra("TRIGGER_ALARM", false) == true) {
                    if (currentScreen != "settings" && currentScreen != "pairing") {
                        currentScreen = "dashboard"
                    }
                }
            }

            when (currentScreen) {
                "dashboard" -> TpmsDashboard(
                    state = tpmsState,
                    onSettingsClick = { currentScreen = "settings" }
                )
                "settings" -> SettingsUI(
                    onBack = { currentScreen = "dashboard" },
                    onLogClick = { currentScreen = "log" },
                    onPairingClick = { currentScreen = "pairing" },
                    onMoveSensorsClick = { currentScreen = "exchange" }
                )
                "exchange" -> ExchangeUI(onBack = { currentScreen = "settings" })
                "log" -> LogUI(onBack = { currentScreen = "settings" })
                "pairing" -> PairingUI(
                    onBack = { currentScreen = "settings" },
                    onPairPosition = { pos ->
                        TpmsManager.startPairing(pos)
                        Toast.makeText(this, getString(R.string.toast_pairing_started, pos), Toast.LENGTH_LONG).show()
                    }
                )
            }

            UpdateDialogHost()
            // Sticky, full-screen alarm overlay: survives the alarm clearing itself.
            AlarmOverlayHost()
            // Head units often stay on this screen for hours and get online late;
            // the check itself is throttled inside UpdateManager.
            LaunchedEffect(Unit) {
                while (true) {
                    delay(5 * 60_000L)
                    UpdateManager.maybeAutoCheck(this@MainActivity)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        checkUsbPermission()
        UpdateManager.onResume(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(usbPermissionReceiver)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentIntent.value = intent
    }

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                // Android only shows this dialog a limited number of times and remembers
                // the answer, so we guard it ourselves to ask at most once per install.
                val prefs = getSharedPreferences("tpms_usb", Context.MODE_PRIVATE)
                if (!prefs.getBoolean("notification_permission_asked", false)) {
                    prefs.edit().putBoolean("notification_permission_asked", true).apply()
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
                }
            }
        }
    }

    private fun checkUsbPermission() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val availableDrivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        if (availableDrivers.isEmpty()) return

        val driver = availableDrivers.firstOrNull {
            it.device.vendorId == 0x1A86 && (it.device.productId == 0x7523 || it.device.productId == 0x5523)
        } ?: availableDrivers.first()

        val device = driver.device
        if (manager.hasPermission(device)) {
            sendBroadcast(Intent("com.die2ff.usbtpms.ACTION_CONNECT_USB").setPackage(packageName))
            return
        }

        // If the user already said "no", never nag again. If the user said "yes" before,
        // the framework grant may have been revoked by a reboot; in that case we ask once
        // more (Android requires it) but do not treat it as a new question each launch.
        if (UsbPermissionStore.wasDenied(this, device)) {
            Log.d("MainActivity", "USB permission previously denied — not asking again")
            return
        }

        val flags = UsbPermissionStore.pendingIntentFlags()
        // Explicit package: Android 14+ rejects mutable PendingIntents wrapping implicit intents.
        val permissionIntent = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName), flags
        )
        manager.requestPermission(device, permissionIntent)
    }
}
