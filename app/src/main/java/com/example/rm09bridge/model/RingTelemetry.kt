package com.example.rm09bridge.model

data class RingTelemetry(
    val status: String = "Disconnected",
    val heartRate: String = "--",
    val spo2: String = "--",
    val battery: String = "--"
)
