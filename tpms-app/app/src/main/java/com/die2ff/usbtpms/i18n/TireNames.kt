package com.die2ff.usbtpms.i18n

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.die2ff.usbtpms.R

/**
 * Canonical tyre names are used as internal keys (alarm maps, snooze keys, pressure
 * history). They must never be translated: only the displayed label changes with the
 * system language, so settings and alarms stay valid after switching locale.
 */
object TireNames {
    const val FRONT_LEFT = "Front Left"
    const val FRONT_RIGHT = "Front Right"
    const val REAR_LEFT = "Rear Left"
    const val REAR_RIGHT = "Rear Right"

    val all = listOf(FRONT_LEFT, FRONT_RIGHT, REAR_LEFT, REAR_RIGHT)

    /** Maps a protocol position code to its canonical name. */
    fun forPosition(positionCode: Int): String? = when (positionCode) {
        0x00 -> FRONT_LEFT
        0x01 -> FRONT_RIGHT
        0x10 -> REAR_LEFT
        0x11 -> REAR_RIGHT
        else -> null
    }

    @StringRes
    fun labelRes(name: String): Int = when (name) {
        FRONT_LEFT -> R.string.tire_front_left
        FRONT_RIGHT -> R.string.tire_front_right
        REAR_LEFT -> R.string.tire_rear_left
        REAR_RIGHT -> R.string.tire_rear_right
        else -> R.string.tire_front_left
    }
}

/** Localised tyre label for non-Compose code (service, notifications). */
fun Context.tireLabel(name: String): String = getString(TireNames.labelRes(name))

/** Localised tyre label inside Compose. */
@Composable
fun tireLabel(name: String): String = stringResource(TireNames.labelRes(name))
