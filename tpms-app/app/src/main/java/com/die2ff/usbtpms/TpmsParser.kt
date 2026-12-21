package com.die2ff.usbtpms

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.die2ff.usbtpms.log.TpmsLog

data class TireData(
    val position: Int,
    val pressurePsi: Double,
    val temperatureC: Int,
    val isLowBattery: Boolean,
    val status: Int = 0,
    val lastUpdatedMs: Long = System.currentTimeMillis(),
    /** True when the receiver flags this sensor as "no signal" (status bit 0x20). */
    val noSignal: Boolean = false,
    /**
     * When this sensor last reported fresh data. The receiver keeps re-broadcasting its
     * cached state, so [lastUpdatedMs] is always ~now; this timestamp only advances when
     * the sensor actually sends something (no-signal bit clear, or values changed).
     */
    val lastReportMs: Long = System.currentTimeMillis(),
    /**
     * When the receiver last heard this sensor awake (no-signal bit clear), even if the
     * values did not change. This is what the "silent sensor" alert uses: a parked car
     * legitimately repeats identical readings for hours.
     */
    val lastHeardMs: Long = System.currentTimeMillis()
)

data class TpmsState(
    val frontLeft: TireData? = null,
    val frontRight: TireData? = null,
    val rearLeft: TireData? = null,
    val rearRight: TireData? = null,
    /** Optional fifth tyre (the spare). Only shown when the user enables it. */
    val spare: TireData? = null
)

class TpmsParser {
    private val _tpmsState = MutableStateFlow(TpmsState())
    val tpmsState: StateFlow<TpmsState> = _tpmsState.asStateFlow()

    private val buffer = ArrayDeque<Byte>()

    fun processBytes(bytes: ByteArray) {
        buffer.addAll(bytes.toList())

        while (buffer.size >= 5) {
            // Find frame header 0x55 0xAA
            if (buffer[0] != 0x55.toByte() || buffer[1] != 0xAA.toByte()) {
                buffer.removeFirst()
                continue
            }

            val length = buffer[2].toInt() and 0xFF
            if (length < 5 || length > 20) {
                // Invalid length byte, remove the first header to search again
                TpmsLog.warnRateLimited("len$length", "Parser", "Invalid frame length $length — resyncing")
                buffer.removeFirst()
                continue
            }

            if (buffer.size < length) {
                // Not enough bytes yet for the full frame
                break
            }

            val frame = ByteArray(length)
            for (i in 0 until length) {
                frame[i] = buffer[i]
            }

            // Verify XOR Checksum (all bytes from 0 up to length-2)
            var checksum = frame[0].toInt() and 0xFF
            for (i in 1 until length - 1) {
                checksum = checksum xor (frame[i].toInt() and 0xFF)
            }
            val frameChecksum = frame[length - 1].toInt() and 0xFF

            if (checksum != frameChecksum) {
                TpmsLog.warnRateLimited(
                    "chk${hex(frame)}", "Parser",
                    "Checksum mismatch (calculated 0x${checksum.toString(16)}, frame 0x${frameChecksum.toString(16)}): ${hex(frame)}"
                )
                buffer.removeFirst() // Remove first byte and try parsing again
                continue
            }

            // Frame is valid, process it based on length
            if (length == 8) {
                val position = frame[3].toInt() and 0xFF
                val pressureHex = frame[4].toInt() and 0xFF
                val tempHex = frame[5].toInt() and 0xFF
                val status = frame[6].toInt() and 0xFF

                // Formulas:
                // Pressure: Value * 0.5 = PSI (or Value * 0.0345 = BAR)
                val calOffset = when (position) {
                    0x00 -> TpmsManager.calFl.value
                    0x01 -> TpmsManager.calFr.value
                    0x10 -> TpmsManager.calRl.value
                    0x11 -> TpmsManager.calRr.value
                    0x05 -> TpmsManager.calSpare.value
                    else -> 0f
                }
                val pressurePsi = maxOf(0.0, (pressureHex * 0.5) + calOffset)
                // Temperature: Value - 50 = °C
                val temperatureC = tempHex - 50
                // Low battery: check status bit 0x01
                val isLowBattery = (status and 0x01) != 0
                // No signal: the receiver flags it in status bit 0x20 (TY05/TY06 family).
                val noSignal = (status and 0x20) != 0

                val now = System.currentTimeMillis()
                // The receiver repeats its cached state forever, so we only consider the
                // sensor "fresh" when it is not flagged as no-signal and its values changed
                // since the previous frame (or it is the very first frame we see).
                val previous = when (position) {
                    0x00 -> _tpmsState.value.frontLeft
                    0x01 -> _tpmsState.value.frontRight
                    0x10 -> _tpmsState.value.rearLeft
                    0x11 -> _tpmsState.value.rearRight
                    0x05 -> _tpmsState.value.spare
                    else -> null
                }
                val hasFreshValues = previous == null ||
                    previous.pressurePsi != pressurePsi ||
                    previous.temperatureC != temperatureC ||
                    previous.status != status
                val lastReportMs = if (!noSignal && hasFreshValues) now
                                   else previous?.lastReportMs ?: now
                // "Heard" advances whenever the sensor is awake, even if the readings are the
                // same as before (a parked car). This is what the silent-sensor alert uses.
                val lastHeardMs = if (!noSignal) now
                                  else previous?.lastHeardMs ?: now

                val tireData = TireData(
                    position = position,
                    pressurePsi = pressurePsi,
                    temperatureC = temperatureC,
                    isLowBattery = isLowBattery,
                    status = status,
                    lastUpdatedMs = now,
                    noSignal = noSignal,
                    lastReportMs = lastReportMs,
                    lastHeardMs = lastHeardMs
                )

                val sensorName = com.die2ff.usbtpms.i18n.TireNames.forPosition(position)
                if (sensorName != null) {
                    TpmsLog.frame(
                        "RX", position, hex(frame),
                        changed = hasFreshValues && !noSignal
                    )
                    if (hasFreshValues && !noSignal) {
                        TpmsLog.i("RX", "${com.die2ff.usbtpms.i18n.positionLabel(position)}: " +
                            "${"%.1f".format(pressurePsi)} psi, ${temperatureC}°C, status=0x${status.toString(16).padStart(2, '0')}")
                    }
                } else {
                    TpmsLog.warnRateLimited("pos$position", "RX", "Unknown position 0x${position.toString(16)}: ${hex(frame)}")
                }

                // Handle pairing success (multi-step drop and rise check)
                val pState = TpmsManager.pairingState.value
                if (pState is PairingState.Pairing && pState.positionCode == position) {
                    if (pState.step == PairingStep.WAITING_FOR_DROP) {
                        // Phase 1: Wait for pressure drop (unscrewing sensor)
                        if ((status and 0x08) != 0 || pressurePsi < 5.0) {
                            TpmsManager.updatePairingStep(position, PairingStep.WAITING_FOR_RISE)
                            TpmsLog.i("Pair", "Position $position: pressure drop detected (${"%.1f".format(pressurePsi)} psi) — waiting for rise")
                        }
                    } else if (pState.step == PairingStep.WAITING_FOR_RISE) {
                        // Phase 2: Wait for pressure rise (screwing sensor back on)
                        if (pressurePsi >= 15.0 && (status and 0x08) == 0) {
                            TpmsManager.pairingSuccess(position)
                            TpmsLog.i("Pair", "Position $position: pressure rise detected (${"%.1f".format(pressurePsi)} psi) — pairing successful")
                        }
                    }
                }

                _tpmsState.update { current ->
                    when (position) {
                        0x00 -> current.copy(frontLeft = tireData)
                        0x01 -> current.copy(frontRight = tireData)
                        0x10 -> current.copy(rearLeft = tireData)
                        0x11 -> current.copy(rearRight = tireData)
                        0x05 -> current.copy(spare = tireData)
                        else -> current
                    }
                }
                // Record pressure for trend arrow (Idea J)
                sensorName?.let { TpmsManager.recordPressure(it, pressurePsi) }
            } else if (length == 6) {
                // Command response or state notification from dongle
                val command = frame[3].toInt() and 0xFF
                val position = frame[4].toInt() and 0xFF
                TpmsLog.i("RX", "Command frame: command=0x${command.toString(16).padStart(2, '0')}, " +
                    "position=0x${position.toString(16).padStart(2, '0')}: ${hex(frame)}")
                if (command == 0x02) { // 0x02 is pairing success!
                    TpmsManager.pairingSuccess(position)
                    TpmsLog.i("Pair", "Hardware pairing success ACK for position 0x${position.toString(16)}")
                } else if (command == 0x18) {
                    TpmsLog.i("Pair", "Pairing success response (0x18) for position 0x${position.toString(16)}")
                }
            } else if (length == 9) {
                // Query ID response. Positions are numbered 1..5 here (spare = 5),
                // NOT with the 0x00/0x01/0x10/0x11 tyre-state codes.
                val queryPosition = frame[3].toInt() and 0xFF
                val position = com.die2ff.usbtpms.i18n.TireNames.positionCodeFromQueryId(queryPosition)
                val id = String.format("%02X%02X%02X%02X", frame[4], frame[5], frame[6], frame[7])
                TpmsLog.i("RX", "Query-ID response: queryPos=$queryPosition -> " +
                    "${com.die2ff.usbtpms.i18n.positionLabel(position)}, id=$id: ${hex(frame)}")
                if (com.die2ff.usbtpms.i18n.TireNames.forPosition(position) != null) {
                    TpmsManager.recordSensorId(position, id)
                }
            } else if (length == 10 && (frame[3].toInt() and 0xFF) == 0x05) {
                // Write-sensor-ID acknowledgement (55 AA 0A 05 <pos> <id0..3> <chk>).
                // Position uses the same codes as tyre-state frames. Not all firmwares
                // answer this, so the manager already stores the ID optimistically.
                val position = frame[4].toInt() and 0xFF
                val id = String.format("%02X%02X%02X%02X", frame[5], frame[6], frame[7], frame[8])
                TpmsLog.i("RX", "Write-ID ACK: ${com.die2ff.usbtpms.i18n.positionLabel(position)} = $id: ${hex(frame)}")
                TpmsManager.onSensorIdWritten(position, id)
            } else {
                TpmsLog.warnRateLimited("len${length}f${hex(frame)}", "RX", "Unhandled ${length}-byte frame: ${hex(frame)}")
            }

            // Discard the processed frame
            repeat(length) { buffer.removeFirst() }
        }
    }

    /** Formats a frame as hex for the diagnostic log. */
    fun hex(frame: ByteArray): String = frame.joinToString(" ") { "%02X".format(it) }
}
