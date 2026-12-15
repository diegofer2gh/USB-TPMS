package com.die2ff.usbtpms

import android.content.Context
import android.content.SharedPreferences
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log

/**
 * Keeps track of the user's answer to the Android "allow this USB device" dialog.
 *
 * Android normally re-asks every time the dongle is re-plugged or the head unit reboots,
 * which is very annoying in a car. We remember the decision in SharedPreferences and,
 * once the user has granted access once, we stop showing the dialog and open the device
 * directly.
 *
 * Important limitation: the USB permission itself is granted by the Android framework
 * per device *and per process lifetime*. The framework can revoke it after a reboot even
 * if we remember "granted", so [shouldAutoRequest] must also verify with
 * [UsbManager.hasPermission] before relying on the stored answer. What we guarantee is
 * that a **denied** answer is never asked again, and that a **granted** answer triggers
 * an automatic, dialog-free reconnect whenever the framework still holds the grant.
 */
object UsbPermissionStore {
    private const val PREFS = "tpms_usb"
    private const val KEY_DECISION = "usb_permission_decision"   // "granted" | "denied" | null
    private const val KEY_DEVICE = "usb_permission_device"       // deviceName the decision was for

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun deviceKey(device: UsbDevice): String =
        "${device.vendorId}:${device.productId}:${device.deviceName}"

    fun recordDecision(context: Context, device: UsbDevice?, granted: Boolean) {
        prefs(context).edit()
            .putString(KEY_DECISION, if (granted) "granted" else "denied")
            .putString(KEY_DEVICE, device?.let { deviceKey(it) } ?: "")
            .apply()
        Log.i("UsbPermissionStore", "USB permission decision stored: granted=$granted")
    }

    fun wasDenied(context: Context, device: UsbDevice): Boolean {
        val p = prefs(context)
        val decision = p.getString(KEY_DECISION, null)
        val forDevice = p.getString(KEY_DEVICE, null)
        return decision == "denied" && (forDevice.isNullOrEmpty() || forDevice == deviceKey(device))
    }

    fun wasGranted(context: Context, device: UsbDevice): Boolean {
        val p = prefs(context)
        val decision = p.getString(KEY_DECISION, null)
        val forDevice = p.getString(KEY_DEVICE, null)
        return decision == "granted" && (forDevice.isNullOrEmpty() || forDevice == deviceKey(device))
    }

    fun forgetDecision(context: Context) {
        prefs(context).edit().remove(KEY_DECISION).remove(KEY_DEVICE).apply()
    }

    /** Whether the framework already holds the grant for this device. */
    fun hasFrameworkPermission(manager: UsbManager, device: UsbDevice): Boolean =
        manager.hasPermission(device)

    /** Builds the flags needed for the USB permission PendingIntent on this API level. */
    fun pendingIntentFlags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // Explicit package is set by the caller, so MUTABLE is safe and required on 12+.
        android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
    } else {
        android.app.PendingIntent.FLAG_UPDATE_CURRENT
    }
}
