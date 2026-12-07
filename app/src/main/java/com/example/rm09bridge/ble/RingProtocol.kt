package com.example.rm09bridge.ble

sealed class RingReading {
    data class Battery(val percent: Int) : RingReading()
    data class HeartRate(val bpm: Long) : RingReading()
    data class SpO2(val percent: Double) : RingReading()
    data class RawHex(val hex: String) : RingReading()
}

object RingProtocol {
    fun buildPacket(cmd: Int, payload: ByteArray = byteArrayOf()): ByteArray {
        val packet = ByteArray(16)
        packet[0] = cmd.toByte()
        for (i in payload.indices) {
            if (i + 1 < 15) packet[i + 1] = payload[i]
        }
        var sum = 0
        for (i in 0 until 15) {
            sum += (packet[i].toInt() and 0xFF)
        }
        packet[15] = (sum and 0xFF).toByte()
        return packet
    }

    fun batteryPacket(): ByteArray = buildPacket(0x03)
    fun heartRatePacket(): ByteArray = buildPacket(0x69, byteArrayOf(0x01, 0x01))
    fun spo2Packet(): ByteArray = buildPacket(0x69, byteArrayOf(0x03, 0x01))

    fun parsePacket(data: ByteArray): RingReading? {
        if (data.size < 16) return null
        val cmd = data[0].toInt() and 0xFF

        return when (cmd) {
            0x03 -> RingReading.Battery(data[1].toInt() and 0xFF)
            0x69 -> {
                val sensorType = data[1].toInt() and 0xFF
                val errorCode = data[2].toInt() and 0xFF
                val reading = data[3].toInt() and 0xFF
                if (errorCode == 0 && reading > 0) {
                    when (sensorType) {
                        0x01 -> RingReading.HeartRate(reading.toLong())
                        0x03 -> RingReading.SpO2(reading.toDouble())
                        else -> null
                    }
                } else {
                    null
                }
            }
            else -> RingReading.RawHex(data.joinToString(" ") { "%02X".format(it) })
        }
    }
}
