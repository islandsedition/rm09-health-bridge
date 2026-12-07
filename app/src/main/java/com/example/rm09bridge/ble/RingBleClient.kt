package com.example.rm09bridge.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import java.util.UUID

class RingBleClient(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onLog: (String) -> Unit,
    private val onReading: (RingReading) -> Unit
) {
    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("6e40fff0-b5a3-f393-e0a9-e50e24dcca9e")
        val WRITE_CHAR_UUID: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val NOTIFY_CHAR_UUID: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null

    @SuppressLint("MissingPermission")
    fun startScan() {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val scanner = manager.adapter?.bluetoothLeScanner
        if (scanner == null) {
            onLog("Bluetooth is off or unavailable.")
            return
        }

        onStatus("Scanning...")
        onLog("Scanning for RM09 / R09 ring...")

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.device.name ?: ""
                val matchesUuid = result.scanRecord?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true
                if (name.contains("R09", true) || name.contains("RM09", true) || matchesUuid) {
                    scanner.stopScan(this)
                    onLog("Found ${name.ifEmpty { result.device.address }}. Connecting...")
                    connect(result.device)
                }
            }
        }
        scanner.startScan(callback)
    }

    @SuppressLint("MissingPermission")
    private fun connect(device: BluetoothDevice) {
        onStatus("Connecting...")
        gatt?.close()
        gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    onStatus("Connected")
                    onLog("Connected. Discovering services...")
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    onStatus("Disconnected")
                    onLog("Disconnected from ring.")
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val service = g.getService(SERVICE_UUID)
                if (service == null) {
                    onLog("UART service not found on this ring.")
                    return
                }
                writeChar = service.getCharacteristic(WRITE_CHAR_UUID)
                val notifyChar = service.getCharacteristic(NOTIFY_CHAR_UUID)
                if (notifyChar != null) {
                    g.setCharacteristicNotification(notifyChar, true)
                    notifyChar.getDescriptor(CCCD_UUID)?.let { desc ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            g.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        } else {
                            @Suppress("DEPRECATION")
                            desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            g.writeDescriptor(desc)
                        }
                    }
                    onLog("Notifications enabled.")
                }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                requestBattery()
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                RingProtocol.parsePacket(value)?.let(onReading)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                characteristic.value?.let { RingProtocol.parsePacket(it)?.let(onReading) }
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun send(packet: ByteArray) {
        val currentGatt = gatt ?: return
        val targetChar = writeChar ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            currentGatt.writeCharacteristic(targetChar, packet, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        } else {
            @Suppress("DEPRECATION")
            targetChar.value = packet
            @Suppress("DEPRECATION")
            currentGatt.writeCharacteristic(targetChar)
        }
    }

    fun requestBattery() {
        onLog("Requesting battery...")
        send(RingProtocol.batteryPacket())
    }

    fun requestHeartRate() {
        onLog("Measuring heart rate (hold still ~15s)...")
        send(RingProtocol.heartRatePacket())
    }

    fun requestSpO2() {
        onLog("Measuring SpO2 (hold still ~20s)...")
        send(RingProtocol.spo2Packet())
    }
}
