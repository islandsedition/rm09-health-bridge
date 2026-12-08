package com.example.rm09bridge.ble

import java.nio.charset.StandardCharsets

sealed class RingReading {
    data class Battery(val percent: Int) : RingReading()
    data class HeartRate(val bpm: Long) : RingReading()
    data class SpO2(val percent: Double) : RingReading()
    data class RawHex(val hex: String) : RingReading()
}

object RingProtocol {

    fun batteryPacket(): ByteArray = "BAT\n".toByteArray(StandardCharsets.US_ASCII)
    fun heartRatePacket(): ByteArray = "HR\n".toByteArray(StandardCharsets.US_ASCII)
    fun spo2Packet(): ByteArray = "SPO2\n".toByteArray(StandardCharsets.US_ASCII)

    fun parsePacket(data: ByteArray): RingReading? {
        if (data.isEmpty()) return null
        val hex = data.joinToString(" ") { "%02X".format(it) }

        // Check if the bytes form readable ASCII text (such as "samp:2168,samp1:2161,VOL: 3912mV ,68% 62")
        val text = String(data, StandardCharsets.US_ASCII).trim()
        val isPrintableAscii = text.isNotEmpty() && text.all { ch ->
            ch.code in 0x20..0x7E || ch == '\r' || ch == '\n'
        }

        if (isPrintableAscii) {
            // Match battery percentage like "68%"
            val pctMatch = Regex("""\b(100|[1-9]?\d)%""").find(text)
            if (pctMatch != null) {
                val pct = pctMatch.groupValues[1].toIntOrNull()
                if (pct != null && pct in 0..100) {
                    return RingReading.Battery(pct)
                }
            }

            // Match trailing BPM / HR value after "%" or at end of a "samp:" line, e.g. "... 68% 62"
            if (text.contains("samp:", ignoreCase = true)) {
                val tailNumbers = Regex("""\b(\d{2,3})\b""").findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
                val candidateHr = tailNumbers.lastOrNull { it in 35..220 }
                if (candidateHr != null) {
                    return RingReading.HeartRate(candidateHr.toLong())
                }
            }
        }

        return RingReading.RawHex(hex)
    }
}
