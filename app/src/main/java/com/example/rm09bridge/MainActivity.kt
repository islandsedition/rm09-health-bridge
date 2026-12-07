package com.example.rm09bridge

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import com.example.rm09bridge.ble.RingBleClient
import com.example.rm09bridge.ble.RingReading
import com.example.rm09bridge.health.HealthConnectSync
import com.example.rm09bridge.model.RingTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var healthSync: HealthConnectSync
    private lateinit var ringClient: RingBleClient

    private var telemetry by mutableStateOf(RingTelemetry())
    private val logs = mutableStateListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        healthSync = HealthConnectSync(this)

        ringClient = RingBleClient(
            context = this,
            onStatus = { status -> runOnUiThread { telemetry = telemetry.copy(status = status) } },
            onLog = { msg -> log(msg) },
            onReading = { reading -> handleReading(reading) }
        )

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppScreen()
                }
            }
        }
    }

    private fun handleReading(reading: RingReading) {
        when (reading) {
            is RingReading.Battery -> {
                runOnUiThread { telemetry = telemetry.copy(battery = reading.percent.toString()) }
                log("Battery: ${reading.percent}%")
            }
            is RingReading.HeartRate -> {
                runOnUiThread { telemetry = telemetry.copy(heartRate = reading.bpm.toString()) }
                log("HR: ${reading.bpm} BPM -> Saving to Health Connect...")
                lifecycleScope.launch(Dispatchers.IO) {
                    val res = healthSync.insertHeartRate(reading.bpm)
                    log(if (res.isSuccess) "Saved ${reading.bpm} BPM." else "HR save failed: ${res.exceptionOrNull()?.message}")
                }
            }
            is RingReading.SpO2 -> {
                runOnUiThread { telemetry = telemetry.copy(spo2 = reading.percent.toInt().toString()) }
                log("SpO2: ${reading.percent.toInt()}% -> Saving to Health Connect...")
                lifecycleScope.launch(Dispatchers.IO) {
                    val res = healthSync.insertSpO2(reading.percent)
                    log(if (res.isSuccess) "Saved ${reading.percent.toInt()}% SpO2." else "SpO2 save failed: ${res.exceptionOrNull()?.message}")
                }
            }
            is RingReading.RawHex -> {
                log("RX: ${reading.hex}")
            }
        }
    }

    @Composable
    private fun AppScreen() {
        val healthLauncher = rememberLauncherForActivityResult(
            PermissionController.createRequestPermissionResultContract()
        ) { granted ->
            if (granted.containsAll(healthSync.permissions)) {
                log("Health Connect permissions granted.")
            } else {
                log("Health Connect permissions missing.")
            }
        }

        val bleLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { granted ->
            if (granted.values.all { it }) {
                ringClient.startScan()
            } else {
                log("Bluetooth permissions denied.")
            }
        }

        Column(modifier = Modifier.padding(16.dp).fillMaxSize()) {
            Text("RM09 Health Bridge", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(6.dp))
            Text("Status: ${telemetry.status}")

            Spacer(modifier = Modifier.height(12.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("Heart Rate")
                        Text("${telemetry.heartRate} BPM", style = MaterialTheme.typography.titleLarge)
                    }
                    Column {
                        Text("SpO2")
                        Text("${telemetry.spo2} %", style = MaterialTheme.typography.titleLarge)
                    }
                    Column {
                        Text("Battery")
                        Text("${telemetry.battery} %", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    try {
                        healthLauncher.launch(healthSync.permissions)
                    } catch (e: Exception) {
                        log("Health Connect error: ${e.message}")
                    }
                }) {
                    Text("Health Perms")
                }
                Button(onClick = {
                    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                    } else {
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                    }
                    bleLauncher.launch(perms)
                }) {
                    Text("Connect Ring")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { ringClient.requestHeartRate() }) { Text("Read HR") }
                OutlinedButton(onClick = { ringClient.requestSpO2() }) { Text("Read SpO2") }
                OutlinedButton(onClick = { ringClient.requestBattery() }) { Text("Battery") }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("Log:")
            LazyColumn(modifier = Modifier.fillMaxSize().padding(top = 4.dp)) {
                items(logs) { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    private fun log(message: String) {
        runOnUiThread {
            logs.add(0, message)
        }
    }
}
