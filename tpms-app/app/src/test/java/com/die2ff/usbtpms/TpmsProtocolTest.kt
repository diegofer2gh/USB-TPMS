package com.die2ff.usbtpms

import com.die2ff.usbtpms.i18n.TireNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Protocol-level tests for the fifth (spare) tyre and for the manual sensor-ID support.
 * These run on the JVM: they exercise the parser's byte handling and the position-code
 * mapping used by the write-ID command, without any Android or USB dependency.
 */
class TpmsProtocolTest {

    private fun frame(vararg bytes: Int): ByteArray {
        val payload = bytes.toList()
        var checksum = 0
        payload.forEach { checksum = checksum xor it }
        return (payload + checksum).map { it.toByte() }.toByteArray()
    }

    @Test
    fun `spare tyre position is parsed into state`() {
        val parser = TpmsParser()
        // 55 AA 08 05 46 46 00 -> 35 PSI, 20 C, spare
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x05, 0x46, 0x46, 0x00))
        val state = parser.tpmsState.value
        assertEquals(0x05, state.spare?.position)
        assertEquals(35.0, state.spare?.pressurePsi ?: 0.0, 0.001)
        assertEquals(20, state.spare?.temperatureC)
        assertNull(state.frontLeft)
    }

    @Test
    fun `four main tyres keep their own slots`() {
        val parser = TpmsParser()
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x01, 0x47, 0x47, 0x00))
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x10, 0x47, 0x47, 0x00))
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x11, 0x47, 0x47, 0x00))
        val state = parser.tpmsState.value
        assertEquals(0x00, state.frontLeft?.position)
        assertEquals(0x01, state.frontRight?.position)
        assertEquals(0x10, state.rearLeft?.position)
        assertEquals(0x11, state.rearRight?.position)
        assertNull(state.spare)
    }

    @Test
    fun `position names cover the spare`() {
        assertEquals(TireNames.SPARE, TireNames.forPosition(0x05))
        assertEquals(0x05, TireNames.positionCode(TireNames.SPARE))
        assertNull(TireNames.forPosition(0x02))
    }

    @Test
    fun `query id codes differ from state codes but map back correctly`() {
        // State code -> query-ID code
        assertEquals(1, TireNames.queryIdCode(0x00))
        assertEquals(2, TireNames.queryIdCode(0x01))
        assertEquals(3, TireNames.queryIdCode(0x10))
        assertEquals(4, TireNames.queryIdCode(0x11))
        assertEquals(5, TireNames.queryIdCode(0x05))
        // ...and back again
        assertEquals(0x00, TireNames.positionCodeFromQueryId(1))
        assertEquals(0x01, TireNames.positionCodeFromQueryId(2))
        assertEquals(0x10, TireNames.positionCodeFromQueryId(3))
        assertEquals(0x11, TireNames.positionCodeFromQueryId(4))
        assertEquals(0x05, TireNames.positionCodeFromQueryId(5))
    }

    @Test
    fun `write sensor id frame has the expected layout and checksum`() {
        val frame = TpmsManager.buildWriteSensorIdFrame(0x01, "99D1127C")
        assertEquals(10, frame.size)
        assertEquals(0x55.toByte(), frame[0])
        assertEquals(0xAA.toByte(), frame[1])
        assertEquals(0x0A.toByte(), frame[2])
        assertEquals(0x05.toByte(), frame[3])
        assertEquals(0x01.toByte(), frame[4])
        assertEquals(0x99.toByte(), frame[5])
        assertEquals(0xD1.toByte(), frame[6])
        assertEquals(0x12.toByte(), frame[7])
        assertEquals(0x7C.toByte(), frame[8])
        var expected = 0
        for (i in 0 until frame.size - 1) expected = expected xor (frame[i].toInt() and 0xFF)
        assertEquals(expected.toByte(), frame[9])
    }

    @Test
    fun `invalid sensor ids are rejected`() {
        assertFalse(TpmsManager.isValidSensorId("1234"))
        assertFalse(TpmsManager.isValidSensorId("ZZZZZZZZ"))
        assertFalse(TpmsManager.isValidSensorId(""))
        assertTrue(TpmsManager.isValidSensorId("99d1127c"))
        assertTrue(TpmsManager.isValidSensorId("99D1127C"))
    }

    @Test
    fun `repeated cached frame does not refresh lastReportMs`() {
        val parser = TpmsParser()
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        val first = parser.tpmsState.value.frontLeft!!
        Thread.sleep(15)
        // Same cached values re-broadcast: lastUpdatedMs moves, lastReportMs must not.
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        val second = parser.tpmsState.value.frontLeft!!
        assertTrue(second.lastUpdatedMs > first.lastUpdatedMs)
        assertEquals(first.lastReportMs, second.lastReportMs)
    }

    @Test
    fun `changed values refresh lastReportMs`() {
        val parser = TpmsParser()
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        val first = parser.tpmsState.value.frontLeft!!
        Thread.sleep(15)
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x4A, 0x47, 0x00))
        val second = parser.tpmsState.value.frontLeft!!
        assertTrue(second.lastReportMs > first.lastReportMs)
    }

    @Test
    fun `alarm overlay model keeps tyre and details`() {
        val info = AlarmOverlayInfo(
            key = "Front Left:Low",
            tireName = TireNames.FRONT_LEFT,
            title = "Low pressure",
            message = "Front Left Low: 1.80 Bar",
            details = "Pressure: 1.80 bar\nTemperature: 21 C"
        )
        assertEquals(TireNames.FRONT_LEFT, info.tireName)
        assertTrue(info.details.contains("1.80 bar"))
        assertEquals("Front Left", info.key.substringBefore(":"))
    }

    @Test
    fun `positionLabel is stable for logs`() {
        assertEquals("Front Left", com.die2ff.usbtpms.i18n.positionLabel(0x00))
        assertEquals("Rear Right", com.die2ff.usbtpms.i18n.positionLabel(0x11))
        assertEquals("Spare", com.die2ff.usbtpms.i18n.positionLabel(0x05))
        assertEquals("Position 0x7", com.die2ff.usbtpms.i18n.positionLabel(0x07))
    }

    @Test
    fun `scan state starts idle`() {
        val scan = SensorScanState()
        assertFalse(scan.active)
        assertTrue(scan.found.isEmpty())
        assertNull(scan.currentPosition)
    }

    @Test
    fun `no-signal flag keeps lastReportMs frozen`() {
        val parser = TpmsParser()
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        val first = parser.tpmsState.value.frontLeft!!
        Thread.sleep(15)
        // Status 0x20 = no signal: the sensor is not reporting.
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x20))
        val second = parser.tpmsState.value.frontLeft!!
        assertTrue(second.noSignal)
        assertEquals(first.lastReportMs, second.lastReportMs)
    }

    @Test
    fun `repeated identical readings still refresh lastHeardMs`() {
        val parser = TpmsParser()
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        val first = parser.tpmsState.value.frontLeft!!
        Thread.sleep(15)
        // A parked car repeats the very same values: lastReportMs stays frozen, but the
        // receiver did hear the sensor, so lastHeardMs must advance.
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        val second = parser.tpmsState.value.frontLeft!!
        assertEquals(first.lastReportMs, second.lastReportMs)
        assertTrue(second.lastHeardMs > first.lastHeardMs)
    }

    @Test
    fun `no-signal flag keeps lastHeardMs frozen`() {
        val parser = TpmsParser()
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x00))
        val first = parser.tpmsState.value.frontLeft!!
        Thread.sleep(15)
        parser.processBytes(frame(0x55, 0xAA, 0x08, 0x00, 0x47, 0x47, 0x20))
        val second = parser.tpmsState.value.frontLeft!!
        assertEquals(first.lastHeardMs, second.lastHeardMs)
    }

    @Test
    fun `silent sensor alert is disabled by default and generous`() {
        // The default threshold must never be a couple of minutes: a parked sensor is silent
        // for long periods by design.
        assertTrue(TpmsManager.DEFAULT_OFFLINE_MINUTES >= 10)
        assertTrue(TpmsManager.MAX_OFFLINE_MINUTES >= TpmsManager.DEFAULT_OFFLINE_MINUTES)
        // By default a silent sensor is informational (no sound / no full-screen overlay).
        assertFalse(TpmsManager.offlineAlarmSound.value)
    }
}
