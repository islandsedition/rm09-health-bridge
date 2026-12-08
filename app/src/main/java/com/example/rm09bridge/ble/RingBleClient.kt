override fun onCharacteristicWrite(
    g: BluetoothGatt,
    characteristic: BluetoothGattCharacteristic,
    status: Int
) {
    onLog("TX write status: $status")
}
