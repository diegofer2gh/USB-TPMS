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
    const val SPARE = "Spare"

    val all = listOf(FRONT_LEFT, FRONT_RIGHT, REAR_LEFT, REAR_RIGHT)

    /** Four wheels plus the optional fifth (spare) tyre. */
    val allIncludingSpare = all + SPARE

    /** Maps a protocol position code to its canonical name. */
    fun forPosition(positionCode: Int): String? = when (positionCode) {
        0x00 -> FRONT_LEFT
        0x01 -> FRONT_RIGHT
        0x10 -> REAR_LEFT
        0x11 -> REAR_RIGHT
        0x05 -> SPARE
        else -> null
    }

    /**
     * Maps a canonical name to the position code used by tyre-state frames and by the
     * pairing command. Query-ID responses use a different numbering (see
     * [queryIdCode]).
     */
    fun positionCode(name: String): Int = when (name) {
        FRONT_LEFT -> 0x00
        FRONT_RIGHT -> 0x01
        REAR_LEFT -> 0x10
        REAR_RIGHT -> 0x11
        SPARE -> 0x05
        else -> -1
    }

    /**
     * Query-ID responses number the sensors 1..5 instead of using the 0x00/0x01/0x10/0x11
     * state codes (spare is 5 in both).
     */
    fun queryIdCode(positionCode: Int): Int = when (positionCode) {
        0x00 -> 1
        0x01 -> 2
        0x10 -> 3
        0x11 -> 4
        0x05 -> 5
        else -> positionCode
    }

    /** Inverse of [queryIdCode]. */
    fun positionCodeFromQueryId(queryIdCode: Int): Int = when (queryIdCode) {
        1 -> 0x00
        2 -> 0x01
        3 -> 0x10
        4 -> 0x11
        5 -> 0x05
        else -> queryIdCode
    }

    @StringRes
    fun labelRes(name: String): Int = when (name) {
        FRONT_LEFT -> R.string.tire_front_left
        FRONT_RIGHT -> R.string.tire_front_right
        REAR_LEFT -> R.string.tire_rear_left
        REAR_RIGHT -> R.string.tire_rear_right
        SPARE -> R.string.tire_spare
        else -> R.string.tire_front_left
    }

    @StringRes
    fun shortLabelRes(name: String): Int = when (name) {
        FRONT_LEFT -> R.string.pairing_tire_short_fl
        FRONT_RIGHT -> R.string.pairing_tire_short_fr
        REAR_LEFT -> R.string.pairing_tire_short_rl
        REAR_RIGHT -> R.string.pairing_tire_short_rr
        SPARE -> R.string.pairing_tire_short_sp
        else -> R.string.pairing_tire_short_fl
    }
}

/** Localised tyre label for non-Compose code (service, notifications). */
fun Context.tireLabel(name: String): String = getString(TireNames.labelRes(name))

/** Localised tyre label inside Compose. */
@Composable
fun tireLabel(name: String): String = stringResource(TireNames.labelRes(name))

/** Short technical label for logs (no context needed, never translated). */
fun positionLabel(positionCode: Int): String = when (positionCode) {
    0x00 -> "Front Left"
    0x01 -> "Front Right"
    0x10 -> "Rear Left"
    0x11 -> "Rear Right"
    0x05 -> "Spare"
    else -> "Position 0x${positionCode.toString(16).uppercase()}"
}
