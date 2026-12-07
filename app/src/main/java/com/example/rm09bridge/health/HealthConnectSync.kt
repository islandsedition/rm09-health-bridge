package com.example.rm09bridge.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.units.Percentage
import java.time.Instant
import java.time.ZoneOffset

class HealthConnectSync(private val context: Context) {

    val permissions = setOf(
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(StepsRecord::class)
    )

    private val client: HealthConnectClient? by lazy {
        if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(context)
        } else {
            null
        }
    }

    suspend fun insertHeartRate(bpm: Long): Result<Unit> {
        val hc = client ?: return Result.failure(IllegalStateException("Health Connect unavailable"))
        return runCatching {
            val now = Instant.now()
            val zone = ZoneOffset.systemDefault().rules.getOffset(now)
            val record = HeartRateRecord(
                startTime = now.minusSeconds(1),
                startZoneOffset = zone,
                endTime = now,
                endZoneOffset = zone,
                samples = listOf(HeartRateRecord.Sample(time = now, beatsPerMinute = bpm))
            )
            hc.insertRecords(listOf(record))
        }
    }

    suspend fun insertSpO2(percentage: Double): Result<Unit> {
        val hc = client ?: return Result.failure(IllegalStateException("Health Connect unavailable"))
        return runCatching {
            val now = Instant.now()
            val zone = ZoneOffset.systemDefault().rules.getOffset(now)
            val record = OxygenSaturationRecord(
                time = now,
                zoneOffset = zone,
                percentage = Percentage(percentage)
            )
            hc.insertRecords(listOf(record))
        }
    }
}
