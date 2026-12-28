package com.rfidmaster.uhf

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.Ch34xSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import com.rfidmaster.protocol.ProtocolFrame
import com.rfidmaster.protocol.UhfProtocol
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentLinkedQueue

class UhfConnectionManager(private val context: Context) {

    companion object {
        const val ACTION_USB_PERMISSION = "com.rfidmaster.USB_PERMISSION"
        const val BAUD_RATE = 9600
        val SUPPORTED_VIDS = setOf(0x1A86) // WCH CH340
        val SUPPORTED_PIDS = setOf(0xE129, 0x7523, 0x5523, 0x5512, 0xFE0C)
    }

    sealed class ConnectionState {
        data object Disconnected : ConnectionState()
        data object Connecting : ConnectionState()
        data object Connected : ConnectionState()
        data class Error(val message: String) : ConnectionState()
    }

    private var serialPort: UsbSerialPort? = null
    private var ioManager: SerialInputOutputManager? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    private val _responses = MutableSharedFlow<ProtocolFrame>(extraBufferCapacity = 64)
    val responses: SharedFlow<ProtocolFrame> = _responses

    private val _inventoryResults = MutableSharedFlow<InventoryTag>(extraBufferCapacity = 256)
    val inventoryResults: SharedFlow<InventoryTag> = _inventoryResults

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 16, replay = 1)
    val statusMessage: SharedFlow<String> = _statusMessage

    private val receiveBuffer = ByteArrayOutputStream()
    private val pendingResponse = Channel<ProtocolFrame>(Channel.UNLIMITED)

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted) {
                        scope.launch { openConnection() }
                    } else {
                        _connectionState.value = ConnectionState.Error("USB 權限被拒絕")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    // Auto-connect on USB plug-in
                    scope.launch {
                        delay(500) // Brief delay for USB to settle
                        if (_connectionState.value !is ConnectionState.Connected) {
                            connect()
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    disconnect()
                    _statusMessage.tryEmit("UHF 讀寫器已拔除")
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    }

    fun autoConnect() {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        if (findUhfDevice(usbManager) != null) {
            connect()
        }
    }

    fun connect() {
        if (_connectionState.value is ConnectionState.Connected ||
            _connectionState.value is ConnectionState.Connecting) return

        _connectionState.value = ConnectionState.Connecting
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

        val device = findUhfDevice(usbManager)
        if (device == null) {
            _connectionState.value = ConnectionState.Disconnected
            return
        }

        if (usbManager.hasPermission(device)) {
            scope.launch { openConnection() }
        } else {
            val intent = PendingIntent.getBroadcast(
                context, 0,
                Intent(ACTION_USB_PERMISSION),
                PendingIntent.FLAG_MUTABLE
            )
            usbManager.requestPermission(device, intent)
        }
    }

    private fun findUhfDevice(usbManager: UsbManager): UsbDevice? {
        return usbManager.deviceList.values.firstOrNull { device ->
            device.vendorId in SUPPORTED_VIDS && device.productId in SUPPORTED_PIDS
        }
    }

    private fun openConnection() {
        try {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val device = findUhfDevice(usbManager) ?: run {
                _connectionState.value = ConnectionState.Error("設備已斷開")
                return
            }

            val prober = UsbSerialProber.getDefaultProber()
            val driver = prober.probeDevice(device) ?: Ch34xSerialDriver(device).also {
                // Fallback: create CH34x driver directly if prober doesn't recognize it
            }

            val connection = usbManager.openDevice(device) ?: run {
                _connectionState.value = ConnectionState.Error("無法開啟 USB 連線")
                return
            }

            val port = driver.ports[0]
            port.open(connection)
            port.setParameters(BAUD_RATE, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)

            // Set DTR and RTS (required for CH340 communication)
            try {
                port.dtr = true
                port.rts = true
            } catch (_: Exception) {}

            serialPort = port

            val manager = SerialInputOutputManager(port, object : SerialInputOutputManager.Listener {
                override fun onNewData(data: ByteArray) {
                    processReceivedData(data)
                }
                override fun onRunError(e: Exception) {
                    _connectionState.value = ConnectionState.Error("通訊錯誤: ${e.message}")
                    disconnect()
                }
            })
            manager.readTimeout = 100 // Poll USB every 100ms for fast response
            ioManager = manager
            manager.start()

            _connectionState.value = ConnectionState.Connected
            _statusMessage.tryEmit("USB 連線成功 (${BAUD_RATE}bps)，正在初始化...")

            // Send reset command to initialize the reader (as the original SDK does)
            scope.launch {
                delay(300)
                try {
                    val resetResult = sendAndWait(UhfProtocol.cmdReset(), 2000)
                    if (resetResult != null) {
                        _statusMessage.tryEmit("讀寫器初始化完成 (9600bps)")
                    } else {
                        _statusMessage.tryEmit("9600bps 無回應，嘗試 115200bps...")
                        try {
                            port.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                            delay(300)
                            val retryResult = sendAndWait(UhfProtocol.cmdReset(), 2000)
                            if (retryResult != null) {
                                _statusMessage.tryEmit("以 115200bps 連線成功")
                            } else {
                                // Try 57600 as last resort
                                port.setParameters(57600, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                                delay(300)
                                val lastResult = sendAndWait(UhfProtocol.cmdReset(), 2000)
                                if (lastResult != null) {
                                    _statusMessage.tryEmit("以 57600bps 連線成功")
                                } else {
                                    _statusMessage.tryEmit("讀寫器未回應，請重新插拔 USB")
                                }
                            }
                        } catch (_: Exception) {
                            _statusMessage.tryEmit("切換 baud rate 失敗")
                        }
                    }
                } catch (_: Exception) {
                    _statusMessage.tryEmit("初始化命令發送失敗")
                }
            }
        } catch (e: Exception) {
            _connectionState.value = ConnectionState.Error("連線失敗: ${e.message}")
        }
    }

    fun disconnect() {
        try {
            // Send stop inventory + reset before closing to stop the reader beeping
            serialPort?.let { port ->
                try {
                    port.write(UhfProtocol.cmdStopInventory(), 500)
                    Thread.sleep(50)
                    port.write(UhfProtocol.cmdReset(), 500)
                    Thread.sleep(50)
                } catch (_: Exception) {}
            }
            ioManager?.stop()
            ioManager = null
            serialPort?.close()
            serialPort = null
        } catch (_: Exception) {}
        _connectionState.value = ConnectionState.Disconnected
    }

    fun destroy() {
        disconnect()
        scope.cancel()
        try {
            context.unregisterReceiver(usbReceiver)
        } catch (_: Exception) {}
    }

    // ── Send / Receive ─────────────────────────────────────────────

    fun sendCommand(frame: ByteArray) {
        serialPort?.write(frame, 200)
    }

    suspend fun sendAndWait(frame: ByteArray, timeoutMs: Long = 1500): ProtocolFrame? {
        val expectedCmd = frame[3].toInt() and 0xFF

        // Clear only the pending response channel, NOT the receive buffer
        // (clearing receiveBuffer can destroy partially-received USB packets)
        while (pendingResponse.tryReceive().isSuccess) {}

        sendCommand(frame)
        return withTimeoutOrNull(timeoutMs) {
            while (true) {
                val resp = pendingResponse.receive()
                if (resp.cmd == expectedCmd) return@withTimeoutOrNull resp
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
    }

    private fun processReceivedData(data: ByteArray) {
        synchronized(receiveBuffer) {
            receiveBuffer.write(data)
            val buffer = receiveBuffer.toByteArray()
            val frames = UhfProtocol.extractFrames(buffer)

            if (frames.isNotEmpty()) {
                val lastFrameEnd = findLastFrameEnd(buffer, frames.size)
                receiveBuffer.reset()
                if (lastFrameEnd < buffer.size) {
                    receiveBuffer.write(buffer, lastFrameEnd, buffer.size - lastFrameEnd)
                }

                for (frame in frames) {
                    pendingResponse.trySend(frame)
                    scope.launch {
                        _responses.emit(frame)
                        processFrame(frame)
                    }
                }
            }
        }
    }

    private fun findLastFrameEnd(buffer: ByteArray, frameCount: Int): Int {
        var offset = 0
        var count = 0
        while (offset < buffer.size && count < frameCount) {
            if (buffer[offset] != UhfProtocol.FRAME_HEAD) {
                offset++
                continue
            }
            if (offset + 1 >= buffer.size) break
            val len = buffer[offset + 1].toInt() and 0xFF
            offset += len + 2
            count++
        }
        return offset
    }

    private val _debugFrames = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val debugFrames: SharedFlow<String> = _debugFrames

    private suspend fun processFrame(frame: ProtocolFrame) {
        val hex = frame.rawData.joinToString(" ") { "%02X".format(it) }
        _debugFrames.emit("CMD=0x${frame.cmd.toString(16).uppercase()} DATA[${frame.data.size}]=$hex")

        when (frame.cmd) {
            UhfProtocol.Cmd.INVENTORY.toInt() and 0xFF,
            UhfProtocol.Cmd.REAL_TIME_INVENTORY.toInt() and 0xFF,
            UhfProtocol.Cmd.CUSTOM_INVENTORY.toInt() and 0xFF -> {
                val tag = parseInventoryResponse(frame)
                if (tag != null) {
                    _inventoryResults.emit(tag)
                }
            }
        }
    }

    private fun parseInventoryResponse(frame: ProtocolFrame): InventoryTag? {
        val data = frame.data
        if (data.isEmpty()) return null
        // Single-byte response = status/error, not a tag
        if (data.size == 1) return null
        // Original SDK skips responses with length <= 11
        if (data.size <= 11) return null

        try {
            // Format from original SDK (RfidInventoryDataModel):
            // antenna(1) + pc(2) + epc(epcLen) + rssi(4) + freq(3)
            // epcLen = totalLen - 1 - 2 - 4 - 3 = totalLen - 10
            val antenna = data[0].toInt() and 0xFF
            val pc = data.copyOfRange(1, 3)
            val epcLen = data.size - 10
            if (epcLen <= 0 || epcLen > 62) return null
            val epc = data.copyOfRange(3, 3 + epcLen)
            val rssiBytes = data.copyOfRange(data.size - 7, data.size - 3)
            val rssi = ((rssiBytes[0].toInt() and 0xFF) shl 8) or (rssiBytes[1].toInt() and 0xFF)
            val freq = ((data[data.size - 3].toInt() and 0xFF) shl 16) or
                    ((data[data.size - 2].toInt() and 0xFF) shl 8) or
                    (data[data.size - 1].toInt() and 0xFF)

            return InventoryTag(
                epc = epc,
                pc = pc,
                rssi = rssi,
                antenna = antenna,
                frequency = freq
            )
        } catch (_: Exception) {
            return null
        }
    }

    // ── High-level Commands ────────────────────────────────────────

    // GET commands return data directly (no return code prefix).
    // SET commands return a single byte result code (0x10 = success).

    suspend fun getFirmwareVersion(): String? {
        val resp = sendAndWait(UhfProtocol.cmdGetFirmwareVersion()) ?: return null
        if (resp.data.size < 2) return null
        val major = resp.data[0].toInt() and 0xFF
        val minor = resp.data[1].toInt() and 0xFF
        return "v$major.$minor"
    }

    suspend fun getOutputPower(): Int? {
        val resp = sendAndWait(UhfProtocol.cmdGetOutputPower()) ?: return null
        if (resp.data.isEmpty()) return null
        return resp.data[0].toInt() and 0xFF
    }

    suspend fun setOutputPower(power: Int): Boolean {
        val resp = sendAndWait(UhfProtocol.cmdSetOutputPower(power.toByte()))
        return resp?.isSuccess == true
    }

    suspend fun getReaderTemperature(): Int? {
        val resp = sendAndWait(UhfProtocol.cmdGetReaderTemp()) ?: return null
        if (resp.data.isEmpty()) return null
        val temp = resp.data[0].toInt()
        return if (temp > 127) temp - 256 else temp
    }

    suspend fun startInventory() {
        sendCommand(UhfProtocol.cmdRealTimeInventory())
    }

    suspend fun stopInventory() {
        sendCommand(UhfProtocol.cmdStopInventory())
    }

    /**
     * Read EPC of a tag for card copying.
     * Response is RfidRWData format (no return code prefix for multi-byte responses):
     * tagCount(2) | dataLen(1) | pc(2) | epc(epcLen) | crc(2) | data(rwLen) | rwLen(2) | antFreq(1) | rwCount(1)
     */
    suspend fun readEpcForCopy(): ByteArray? {
        val resp = sendAndWait(UhfProtocol.cmdReadEpcForCopy(), 1500) ?: return null
        val d = resp.data
        // Single-byte response = error code
        if (d.size <= 1) return null
        // Need at least: tagCount(2) + dataLen(1) + pc(2) + trailing(4) = 9 bytes
        if (d.size < 9) return null
        val tagCount = ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
        if (tagCount == 0) return null
        val dataLen = d[2].toInt() and 0xFF
        val rwLen = ((d[d.size - 4].toInt() and 0xFF) shl 8) or (d[d.size - 3].toInt() and 0xFF)
        val epcLen = if (rwLen == 0) 12 else ((dataLen - 2) - 2) - rwLen
        if (epcLen <= 0 || 5 + epcLen + 2 + rwLen > d.size - 4) return null
        // The "data" field is the actual read-out content (rwLen bytes)
        val readDataStart = 5 + epcLen + 2
        return d.copyOfRange(readDataStart, readDataStart + rwLen)
    }

    /**
     * Write EPC to a tag for card copying.
     * Response is also RfidRWData format.
     */
    suspend fun writeEpcForCopy(epcData: ByteArray): Boolean {
        val resp = sendAndWait(UhfProtocol.cmdWriteEpcForCopy(epcData), 1500) ?: return false
        val d = resp.data
        // Single-byte response = return code
        if (d.size == 1) return d[0] == UhfProtocol.ReturnCode.SUCCESS
        // Multi-byte must be valid RfidRWData: tagCount(2)+dataLen(1)+pc(2)+...+trailing(4) = min 9
        if (d.size < 9) return false
        val tagCount = ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
        return tagCount > 0
    }
}

data class InventoryTag(
    val epc: ByteArray,
    val pc: ByteArray,
    val rssi: Int,
    val antenna: Int,
    val frequency: Int,
    var count: Long = 1
) {
    val epcHex: String
        get() = epc.joinToString("") { "%02X".format(it) }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is InventoryTag) return false
        return epc.contentEquals(other.epc)
    }

    override fun hashCode() = epc.contentHashCode()
}
