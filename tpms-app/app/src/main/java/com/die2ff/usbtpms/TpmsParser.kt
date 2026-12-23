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
    /**
     * When the receiver last re-broadcast this reading. It is ALWAYS ~now and is NOT a
     * measurement time: the receiver replays its cache every couple of seconds.
     */
    val lastUpdatedMs: Long = System.currentTimeMillis(),
    /** True when the receiver flags this sensor as "no signal" (status bit 0x20). */
    val noSignal: Boolean = false,
    /**
     * When the values actually changed while we were listening, or `null` if we have only
     * ever seen the receiver replay the reading it already had when we connected.
     *
     * The 8-byte protocol carries no timestamp, so this is the only honest "measurement
     * time" we can offer: a non-null value proves the sensor transmitted *after* we
     * connected. A non-existent sensor (stale entry left in the receiver's memory) keeps
     * this null forever, which is exactly how it can be told apart from a live one.
     */
    val lastChangeMs: Long? = null,
    /** True while no value change has been observed since we connected (cached replay). */
    val cached: Boolean = true,
    /**
     * When the receiver last heard this sensor awake (no-signal bit clear), even if the
     * values did not change. Kept for diagnostics only: on the TY05/TY06 firmware seen in
     * the field the no-signal bit is never raised, so this value is always ~now and cannot
     * be used to decide whether data is real.
     */
    val lastHeardMs: Long = System.currentTimeMillis(),
    /** When this position was first seen in the current USB session. */
    val firstSeenMs: Long = System.currentTimeMillis()
) {
    /**
     * Age of the newest proven measurement. Falls back to the moment we first saw the
     * position, so a receiver that only ever replays its cache keeps ageing instead of
     * looking permanently "live".
     */
    fun measurementAgeMs(now: Long = System.currentTimeMillis()): Long =
        now - (lastChangeMs ?: firstSeenMs)
}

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

    /**
     * Drops everything we know about the tyres.
     *
     * Must be called every time the USB link is (re)established: the receiver replays its
     * memory as soon as it is opened, and without this reset the previous session's
     * timestamps and "verified" flags would leak into the new one.
     */
    fun reset() {
        buffer.clear()
        _tpmsState.value = TpmsState()
    }

    /** Forgets one position only, leaving the other tyres untouched. */
    fun clearPosition(positionCode: Int) {
        _tpmsState.update { current ->
            when (positionCode) {
                0x00 -> current.copy(frontLeft = null)
                0x01 -> current.copy(frontRight = null)
                0x10 -> current.copy(rearLeft = null)
                0x11 -> current.copy(rearRight = null)
                0x05 -> current.copy(spare = null)
                else -> current
            }
        }
    }

    /**
     * Swaps the cached readings of two positions, mirroring the receiver's "exchange tyres"
     * command. The receiver re-assigns the sensor IDs internally; we do the same with what we
     * have in memory so the dashboard does not show the old tyre in the old slot until the
     * next frame arrives.
     */
    fun swapPositions(positionA: Int, positionB: Int) {
        val current = _tpmsState.value
        fun get(code: Int): TireData? = when (code) {
            0x00 -> current.frontLeft
            0x01 -> current.frontRight
            0x10 -> current.rearLeft
            0x11 -> current.rearRight
            0x05 -> current.spare
            else -> null
        }
        val a = get(positionA)
        val b = get(positionB)
        fun set(state: TpmsState, code: Int, value: TireData?): TpmsState = when (code) {
            0x00 -> state.copy(frontLeft = value?.copy(position = 0x00))
            0x01 -> state.copy(frontRight = value?.copy(position = 0x01))
            0x10 -> state.copy(rearLeft = value?.copy(position = 0x10))
            0x11 -> state.copy(rearRight = value?.copy(position = 0x11))
            0x05 -> state.copy(spare = value?.copy(position = 0x05))
            else -> state
        }
        var next = current
        next = set(next, positionA, b)
        next = set(next, positionB, a)
        _tpmsState.value = next
    }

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
                // The receiver repeats its cached state forever and the frame itself carries
                // no timestamp. The only evidence that a sensor is really transmitting is a
                // CHANGE in its values (or the no-signal flag clearing). The very first frame
                // after connecting proves nothing: it is whatever the receiver had in memory,
                // possibly from a sensor that was removed months ago. It is therefore marked
                // as cached until the first real change is observed.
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
                // "Fresh" only counts once the sensor itself changed something. The first
                // frame we ever see for a position is the receiver's cache, not a measurement.
                val sawChange = previous != null && hasFreshValues
                val cached = if (sawChange) false else previous?.cached ?: true
                val lastChangeMs = if (sawChange) now else previous?.lastChangeMs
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
                    lastChangeMs = lastChangeMs,
                    cached = cached,
                    lastHeardMs = lastHeardMs,
                    firstSeenMs = previous?.firstSeenMs ?: now
                )

                val sensorName = com.die2ff.usbtpms.i18n.TireNames.forPosition(position)
                if (sensorName != null) {
                    TpmsLog.frame(
                        "RX", position, hex(frame),
                        changed = sawChange && !noSignal
                    )
                    if (sawChange && !noSignal) {
                        TpmsLog.i("RX", "${com.die2ff.usbtpms.i18n.positionLabel(position)}: " +
                            "${"%.1f".format(pressurePsi)} psi, ${temperatureC}°C, status=0x${status.toString(16).padStart(2, '0')}")
                    } else if (previous == null) {
                        TpmsLog.i("RX", "${com.die2ff.usbtpms.i18n.positionLabel(position)}: " +
                            "first frame is the receiver's cache (${"%.1f".format(pressurePsi)} psi, " +
                            "${temperatureC}°C) — waiting for the sensor to change a value")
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
