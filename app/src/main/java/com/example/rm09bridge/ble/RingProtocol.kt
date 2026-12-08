package com.example.rm09bridge.ble

sealed class RingReading {
    data class Battery(val percent: Int) : RingReading()
    data class HeartRate(val bpm: Long) : RingReading()
    data class SpO2(val percent: Double) : RingReading()
    data class RawHex(val hex: String) : RingReading()
}

object RingProtocol {

    private fun crc16Modbus(bytes: ByteArray): Int {
        var crc = 0xFFFF
        for (b in bytes) {
            crc = crc xor (b.toInt() and 0xFF)
            for (i in 0 until 8) {
                crc = if ((crc and 0x0001) != 0) {
                    (crc ushr 1) xor 0xA001
                } else {
                    crc ushr 1
                }
            }
        }
        return crc and 0xFFFF
    }

    /**
     * YCBT / SmartHealth-style framed command:
     * [0xA5] [cmdHigh] [cmdLow] [lenHigh] [lenLow] [payload...] [crcLow] [crcHigh]
     */
    fun buildYcbtPacket(cmd: Int, payload: ByteArray = byteArrayOf()): ByteArray {
        val len = payload.size
        val body = ByteArray(5 + len)
        body[0] = 0xA5.toByte()
        body[1] = ((cmd ushr 8) and 0xFF).toByte()
        body[2] = (cmd and 0xFF).toByte()
        body[3] = ((len ushr 8) and 0xFF).toByte()
        body[4] = (len and 0xFF).toByte()
        for (i in payload.indices) {
            body[5 + i] = payload[i]
        }
        val crc = crc16Modbus(body)
        return body + byteArrayOf(
            (crc and 0xFF).toByte(),
            ((crc ushr 8) and 0xFF).toByte()
        )
    }

    // Common YCBT command IDs: 0x0302 battery query, 0x0610 health measurement control
    fun batteryPacket(): ByteArray = buildYcbtPacket(0x0302)
    fun heartRatePacket(): ByteArray = buildYcbtPacket(0x0610, byteArrayOf(0x01, 0x00))
    fun spo2Packet(): ByteArray = buildYcbtPacket(0x0610, byteArrayOf(0x01, 0x01))

    fun parsePacket(data: ByteArray): RingReading? {
        if (data.isEmpty()) return null
        val hex = data.joinToString(" ") { "%02X".format(it) }

        // If a YCBT response frame starts with A6 or A5 and has payload bytes, inspect command/payload
        if (data.size >= 7) {
            val header = data[0].toInt() and 0xFF
            if (header == 0xA6 || header == 0xA5) {
                val cmd = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                if (cmd == 0x0302 && data.size >= 6) {
                    val batt = data[5].toInt() and 0xFF
                    if (batt in 0..100) {
                        return RingReading.Battery(batt)
                    }
                }
            }
        }

        return RingReading.RawHex(hex)
    }
}
