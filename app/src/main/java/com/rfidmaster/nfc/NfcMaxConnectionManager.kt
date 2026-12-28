package com.rfidmaster.nfc

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import java.util.UUID

sealed class NfcConnectionState {
    object Disconnected : NfcConnectionState()
    object Scanning : NfcConnectionState()
    object Connecting : NfcConnectionState()
    data class Connected(val deviceName: String) : NfcConnectionState()
    data class Error(val message: String) : NfcConnectionState()
}

data class NfcCardInfo(
    val uid: String,
    val cardType: CardType,
    val atqa: String = "",
    val sak: String = "",
    val rawData: ByteArray = byteArrayOf()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NfcCardInfo) return false
        return uid == other.uid && cardType == other.cardType
    }
    override fun hashCode() = uid.hashCode() * 31 + cardType.hashCode()
}

enum class CardType(val displayName: String) {
    IC_MIFARE_CLASSIC("Mifare Classic (IC)"),
    IC_MIFARE_ULTRALIGHT("Mifare Ultralight"),
    IC_NTAG("NTAG"),
    IC_UNKNOWN("IC 卡 (未知)"),
    ID_EM4100("EM4100 (ID)"),
    ID_T5577("T5577 (ID)"),
    ID_HID("HID (ID)"),
    ID_UNKNOWN("ID 卡 (未知)"),
    UNKNOWN("未知卡片")
}

@SuppressLint("MissingPermission")
class NfcMaxConnectionManager(private val context: Context) {

    companion object {
        private val SERVICE_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val CHAR_WRITE_UUID = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb")
        private val CHAR_NOTIFY_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private val DEVICE_NAME_KEYWORDS = listOf("NFC Max", "NFC_Max", "NFC-Max", "NFCMax", "NFC Tool", "NFC", "Rev")
        private val KNOWN_MAC_PREFIXES = listOf("A3:12:38") // Nordic Semiconductor OUI for NFC-Max
        private const val SCAN_TIMEOUT_MS = 15000L
        private const val RESPONSE_TIMEOUT_MS = 5000L
        private const val MTU_SIZE = 251
    }

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    private val _connectionState = MutableStateFlow<NfcConnectionState>(NfcConnectionState.Disconnected)
    val connectionState: StateFlow<NfcConnectionState> = _connectionState.asStateFlow()

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val statusMessage: SharedFlow<String> = _statusMessage.asSharedFlow()

    private var bluetoothGatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val responseBuffer = mutableListOf<Byte>()
    private val responseChannel = Channel<ByteArray>(Channel.BUFFERED)

    data class BleLogEntry(
        val timestamp: Long = System.currentTimeMillis(),
        val direction: String, // "TX" or "RX"
        val hex: String,
        val length: Int
    )

    private val _bleLog = MutableStateFlow<List<BleLogEntry>>(emptyList())
    val bleLog: StateFlow<List<BleLogEntry>> = _bleLog.asStateFlow()

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _statusMessage.tryEmit("已連接，正在探索服務...")
                    gatt.requestMtu(MTU_SIZE)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    _connectionState.value = NfcConnectionState.Disconnected
                    _statusMessage.tryEmit("BLE 連接已斷開")
                    cleanup()
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                gatt.discoverServices()
            } else {
                gatt.discoverServices()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = NfcConnectionState.Error("服務探索失敗: $status")
                return
            }

            val service = gatt.getService(SERVICE_UUID)
            if (service == null) {
                _connectionState.value = NfcConnectionState.Error("找不到 NFC-Max 服務 (FFE0)")
                return
            }

            writeCharacteristic = service.getCharacteristic(CHAR_WRITE_UUID)
            notifyCharacteristic = service.getCharacteristic(CHAR_NOTIFY_UUID)

            if (writeCharacteristic == null || notifyCharacteristic == null) {
                _connectionState.value = NfcConnectionState.Error("找不到通訊特徵值")
                return
            }

            gatt.setCharacteristicNotification(notifyCharacteristic, true)
            val descriptor = notifyCharacteristic!!.getDescriptor(CCCD_UUID)
            if (descriptor != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(descriptor)
                }
            }

            val deviceName = gatt.device.name ?: "NFC Max"
            _connectionState.value = NfcConnectionState.Connected(deviceName)
            _statusMessage.tryEmit("NFC-Max 已就緒")
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleNotification(value)
        }

        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            handleNotification(characteristic.value)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _statusMessage.tryEmit("寫入失敗: $status")
            }
        }
    }

    private fun addLog(direction: String, data: ByteArray) {
        val hex = data.joinToString(" ") { String.format("%02X", it) }
        val entry = BleLogEntry(direction = direction, hex = hex, length = data.size)
        val current = _bleLog.value.toMutableList()
        current.add(0, entry)
        if (current.size > 500) current.removeAt(current.size - 1)
        _bleLog.value = current
    }

    fun clearLog() {
        _bleLog.value = emptyList()
    }

    private fun handleNotification(data: ByteArray) {
        addLog("RX", data)
        synchronized(responseBuffer) {
            responseBuffer.addAll(data.toList())
            val frame = tryParseFrame(responseBuffer)
            if (frame != null) {
                responseBuffer.clear()
                responseChannel.trySend(frame)
            }
        }
    }

    private fun tryParseFrame(buffer: List<Byte>): ByteArray? {
        if (buffer.size < 3) return null
        return buffer.toByteArray()
    }

    private fun isNfcMaxDevice(device: BluetoothDevice): Boolean {
        val name = device.name ?: ""
        if (DEVICE_NAME_KEYWORDS.any { name.contains(it, ignoreCase = true) }) return true
        if (KNOWN_MAC_PREFIXES.any { device.address.uppercase().startsWith(it) }) return true
        return false
    }

    fun getBondedNfcDevices(): List<BluetoothDevice> {
        val bonded = bluetoothAdapter?.bondedDevices ?: return emptyList()
        return bonded.filter { isNfcMaxDevice(it) }
    }

    fun getAllBondedDevices(): List<BluetoothDevice> {
        return bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
    }

    private val _discoveredDevices = MutableStateFlow<List<BluetoothDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BluetoothDevice>> = _discoveredDevices.asStateFlow()

    fun startScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {
            _connectionState.value = NfcConnectionState.Error("請先開啟藍牙")
            return
        }

        _connectionState.value = NfcConnectionState.Scanning
        _discoveredDevices.value = emptyList()

        // 1) Check bonded devices — name or MAC match
        val bondedNfc = getBondedNfcDevices()
        if (bondedNfc.isNotEmpty()) {
            val device = bondedNfc.first()
            _statusMessage.tryEmit("找到已配對設備: ${device.name ?: device.address}，正在連接...")
            connectToDevice(device)
            return
        }

        // 2) Try ALL bonded BLE devices — NFC-Max might be bonded under a different name
        val allBonded = getAllBondedDevices().filter {
            it.type == BluetoothDevice.DEVICE_TYPE_LE || it.type == BluetoothDevice.DEVICE_TYPE_DUAL
        }
        if (allBonded.isNotEmpty()) {
            _statusMessage.tryEmit("未找到名稱匹配，嘗試 ${allBonded.size} 個已配對 BLE 設備...")
            // Try the first one; if it doesn't have FFE0 service, onServicesDiscovered will catch it
            scope.launch {
                for (device in allBonded) {
                    if (_connectionState.value is NfcConnectionState.Connected) break
                    _statusMessage.tryEmit("嘗試連接: ${device.name ?: device.address}...")
                    connectToDevice(device)
                    delay(4000) // Wait for connection attempt
                    if (_connectionState.value is NfcConnectionState.Connected) break
                    // If not connected, try next
                    bluetoothGatt?.disconnect()
                    cleanup()
                }
                if (_connectionState.value !is NfcConnectionState.Connected) {
                    startBleScan()
                }
            }
            return
        }

        // 3) BLE scan as last resort
        startBleScan()
    }

    private fun startBleScan() {
        _statusMessage.tryEmit("搜尋 BLE 設備中...（請確認 NFC-Max 已開機且未被微信佔用）")

        bleScanner = bluetoothAdapter?.bluetoothLeScanner
        if (bleScanner == null) {
            _connectionState.value = NfcConnectionState.Error("BLE 掃描器不可用")
            return
        }

        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val deviceName = device.name ?: ""
                val addr = device.address

                // Track discovered devices
                if (deviceName.isNotBlank() || KNOWN_MAC_PREFIXES.any { addr.uppercase().startsWith(it) }) {
                    val current = _discoveredDevices.value.toMutableList()
                    if (current.none { it.address == addr }) {
                        current.add(device)
                        _discoveredDevices.value = current
                        _statusMessage.tryEmit("發現: ${deviceName.ifBlank { addr }}")
                    }
                }

                // Auto-connect on match
                val nameMatch = DEVICE_NAME_KEYWORDS.any { deviceName.contains(it, ignoreCase = true) }
                val macMatch = KNOWN_MAC_PREFIXES.any { addr.uppercase().startsWith(it) }
                val serviceUuids = result.scanRecord?.serviceUuids
                val uuidMatch = serviceUuids?.any { it.uuid == SERVICE_UUID } == true

                if (nameMatch || macMatch || uuidMatch) {
                    _statusMessage.tryEmit("找到 ${deviceName.ifBlank { addr }}，正在連接...")
                    stopScan()
                    connectToDevice(device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                _connectionState.value = NfcConnectionState.Error("掃描失敗: $errorCode")
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        bleScanner?.startScan(null, settings, scanCallback)

        scope.launch {
            delay(SCAN_TIMEOUT_MS)
            if (_connectionState.value is NfcConnectionState.Scanning) {
                stopScan()
                val found = _discoveredDevices.value
                if (found.isEmpty()) {
                    _connectionState.value = NfcConnectionState.Error(
                        "搜尋逾時。請確認：\n1. NFC-Max 已開機（藍色燈閃爍）\n2. 微信小程序已完全關閉\n3. 藍牙已開啟"
                    )
                } else {
                    val names = found.joinToString("\n") { "• ${it.name ?: "?"} (${it.address})" }
                    _connectionState.value = NfcConnectionState.Error("發現 ${found.size} 個設備但無 NFC-Max:\n$names")
                }
            }
        }
    }

    fun connectToKnownDevice(address: String) {
        if (bluetoothAdapter == null) {
            _connectionState.value = NfcConnectionState.Error("藍牙不可用")
            return
        }
        try {
            val device = bluetoothAdapter.getRemoteDevice(address)
            connectToDevice(device)
        } catch (e: IllegalArgumentException) {
            _connectionState.value = NfcConnectionState.Error("無效的藍牙地址")
        }
    }

    private fun connectToDevice(device: BluetoothDevice) {
        _connectionState.value = NfcConnectionState.Connecting
        bluetoothGatt = device.connectGatt(
            context,
            false,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE
        )
    }

    private fun stopScan() {
        scanCallback?.let { bleScanner?.stopScan(it) }
        scanCallback = null
    }

    fun disconnect() {
        bluetoothGatt?.disconnect()
        cleanup()
        _connectionState.value = NfcConnectionState.Disconnected
    }

    private fun cleanup() {
        bluetoothGatt?.close()
        bluetoothGatt = null
        writeCharacteristic = null
        notifyCharacteristic = null
        responseBuffer.clear()
    }

    private suspend fun sendCommand(data: ByteArray): ByteArray? {
        val gatt = bluetoothGatt ?: return null
        val characteristic = writeCharacteristic ?: return null

        responseChannel.tryReceive()

        addLog("TX", data)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                characteristic,
                data,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            )
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = data
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }

        return withTimeoutOrNull(RESPONSE_TIMEOUT_MS) {
            responseChannel.receive()
        }
    }

    suspend fun sendRawCommand(hexString: String): ByteArray? {
        val bytes = hexString.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return sendCommand(bytes)
    }

    suspend fun runProbeSequence(): List<Pair<String, ByteArray?>> {
        val results = mutableListOf<Pair<String, ByteArray?>>()
        val probes = listOf(
            "DeviceInfo [AB 01 00 AA]" to "AB010000AA",
            "DeviceInfo [AB 01 00 AB]" to "AB010000AB",
            "ReadIC [AB 10 00 BB]" to "AB100000BB",
            "ReadID [AB 20 00 8B]" to "AB200000",
            "Beep [AB 06 00 AD]" to "AB060000AD",
            // Try different headers
            "Alt: [BA 01 00 BB]" to "BA010000BB",
            "Alt: [AA 01 00 AB]" to "AA010000AB",
            // Try 6-byte frames (matches logcat length=6)
            "6B: [AB 01 00 00 00 AA]" to "AB01000000AA",
            "6B: [AB 10 00 00 00 BB]" to "AB10000000BB",
            "6B: [AB 20 00 00 00 8B]" to "AB20000000",
            // Try without header - raw APDU style
            "Raw: [00 A4 04 00]" to "00A40400",
            // Try simple single-byte commands
            "Simple: [01]" to "01",
            "Simple: [10]" to "10",
            "Simple: [20]" to "20",
        )

        for ((name, hex) in probes) {
            _statusMessage.tryEmit("探測: $name")
            try {
                val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val response = sendCommand(bytes)
                results.add(name to response)
                delay(300)
            } catch (e: Exception) {
                results.add(name to null)
            }
        }
        return results
    }

    suspend fun readIcCard(): NfcCardInfo? {
        _statusMessage.tryEmit("正在讀取 IC 卡...")
        val cmd = NfcMaxProtocol.cmdReadIcCard()
        val response = sendCommand(cmd) ?: run {
            _statusMessage.tryEmit("讀取 IC 卡逾時")
            return null
        }
        return NfcMaxProtocol.parseIcCardResponse(response)
    }

    suspend fun readIdCard(): NfcCardInfo? {
        _statusMessage.tryEmit("正在讀取 ID 卡...")
        val cmd = NfcMaxProtocol.cmdReadIdCard()
        val response = sendCommand(cmd) ?: run {
            _statusMessage.tryEmit("讀取 ID 卡逾時")
            return null
        }
        return NfcMaxProtocol.parseIdCardResponse(response)
    }

    suspend fun writeIcCard(uid: ByteArray): Boolean {
        _statusMessage.tryEmit("正在寫入 IC 卡...")
        val cmd = NfcMaxProtocol.cmdWriteIcCard(uid)
        val response = sendCommand(cmd) ?: run {
            _statusMessage.tryEmit("寫入 IC 卡逾時")
            return false
        }
        return NfcMaxProtocol.isWriteSuccess(response)
    }

    suspend fun writeIdCard(data: ByteArray): Boolean {
        _statusMessage.tryEmit("正在寫入 ID 卡...")
        val cmd = NfcMaxProtocol.cmdWriteIdCard(data)
        val response = sendCommand(cmd) ?: run {
            _statusMessage.tryEmit("寫入 ID 卡逾時")
            return false
        }
        return NfcMaxProtocol.isWriteSuccess(response)
    }

    suspend fun getDeviceInfo(): String? {
        val cmd = NfcMaxProtocol.cmdGetDeviceInfo()
        val response = sendCommand(cmd) ?: return null
        return NfcMaxProtocol.parseDeviceInfo(response)
    }

    fun destroy() {
        stopScan()
        disconnect()
        scope.cancel()
    }
}
