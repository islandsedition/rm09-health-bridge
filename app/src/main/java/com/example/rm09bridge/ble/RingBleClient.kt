package com.example.rm09bridge.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import java.util.ArrayDeque
import java.util.UUID

class RingBleClient(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onLog: (String) -> Unit,
    private val onReading: (RingReading) -> Unit
) {
    companion object {
        val QRING_SERVICE_UUID: UUID = UUID.fromString("6e40fff0-b5a3-f393-e0a9-e50e24dcca9e")
        val YCBT_BE94_SERVICE: UUID = UUID.fromString("be940000-7333-be46-b7ae-689e71722bd5")
        val YCBT_DE5B_SERVICE: UUID = UUID.fromString("de5bf728-d711-4e47-af26-65e3012a5dc7")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val notifyQueue = ArrayDeque<BluetoothGattCharacteristic>()

    @SuppressLint("MissingPermission")
    fun startScan() {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val scanner = manager.adapter?.bluetoothLeScanner
        if (scanner == null) {
            onLog("Bluetooth is off or unavailable.")
            return
        }

        onStatus("Scanning...")
        onLog("Scanning for RM09 / SmartHealth ring...")

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.device.name ?: ""
                val uuids = result.scanRecord?.serviceUuids?.map { it.uuid } ?: emptyList()
                val matchesKnown = name.contains("R09", true) ||
                    name.contains("RM09", true) ||
                    uuids.any { it == QRING_SERVICE_UUID || it == YCBT_BE94_SERVICE || it == YCBT_DE5B_SERVICE }

                if (matchesKnown) {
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
        writeChar = null
        notifyQueue.clear()
        gatt?.close()
        gatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    onStatus("Connected")
                    onLog("Connected. Discovering services...")
                    g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    writeChar = null
                    notifyQueue.clear()
                    onStatus("Disconnected")
                    onLog("Disconnected from ring.")
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val customServices = g.services.filter { svc ->
                    val u = svc.uuid.toString()
                    !u.startsWith("00001800-") && !u.startsWith("00001801-") && !u.startsWith("0000180a-")
                }

                if (customServices.isEmpty()) {
                    onLog("No custom vendor services found.")
                    return
                }

                notifyQueue.clear()
                for (svc in customServices) {
                    onLog("Service: ${svc.uuid}")
                    for (ch in svc.characteristics) {
                        onLog("  Char: ${ch.uuid} (props=${ch.properties})")
                        val canNotify = (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                            (ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                        if (canNotify) {
                            notifyQueue.add(ch)
                        }
                    }
                }

                val targetService = customServices.firstOrNull {
                    it.uuid == YCBT_BE94_SERVICE || it.uuid == YCBT_DE5B_SERVICE || it.uuid == QRING_SERVICE_UUID
                } ?: customServices.first()

                writeChar = targetService.characteristics.firstOrNull { ch ->
                    (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                        (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                }

                onLog("Write char: ${writeChar?.uuid ?: "none"}")
                onLog("Notify chars queued: ${notifyQueue.size}")
                enableNextNotification(g)
            }

            @SuppressLint("MissingPermission")
            private fun enableNextNotification(g: BluetoothGatt) {
                val nextChar = notifyQueue.pollFirst()
                if (nextChar == null) {
                    onLog("All notifications enabled.")
                    requestBattery()
                    return
                }
                g.setCharacteristicNotification(nextChar, true)
                val desc = nextChar.getDescriptor(CCCD_UUID)
                if (desc != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        g.writeDescriptor(desc)
                    }
                } else {
                    onLog("No CCCD on ${nextChar.uuid.toString().take(8)}, moving on.")
                    enableNextNotification(g)
                }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                onLog("Notify sub (${descriptor.characteristic.uuid.toString().take(8)}) status=$status")
                enableNextNotification(g)
            }

            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                onLog("TX write status: $status")
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                val hex = value.joinToString(" ") { "%02X".format(it) }
                onLog("RX [${characteristic.uuid.toString().take(8)}]: $hex")
                RingProtocol.parsePacket(value)?.let(onReading)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                characteristic.value?.let { bytes ->
                    val hex = bytes.joinToString(" ") { "%02X".format(it) }
                    onLog("RX [${characteristic.uuid.toString().take(8)}]: $hex")
                    RingProtocol.parsePacket(bytes)?.let(onReading)
                }
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun send(packet: ByteArray) {
        val currentGatt = gatt
        val targetChar = writeChar
        if (currentGatt == null || targetChar == null) {
            onLog("Cannot send: GATT or write characteristic not ready.")
            return
        }

        val hex = packet.joinToString(" ") { "%02X".format(it) }
        onLog("TX: $hex")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val writeType = if ((targetChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }
            currentGatt.writeCharacteristic(targetChar, packet, writeType)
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
