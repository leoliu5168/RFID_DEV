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
    private val pendingResponse = Channel<ProtocolFrame>(Channel.BUFFERED)

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == ACTION_USB_PERMISSION) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted) {
                    scope.launch { openConnection() }
                } else {
                    _connectionState.value = ConnectionState.Error("USB 權限被拒絕")
                }
            } else if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                disconnect()
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    }

    fun connect() {
        _connectionState.value = ConnectionState.Connecting
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

        val device = findUhfDevice(usbManager)
        if (device == null) {
            _connectionState.value = ConnectionState.Error("未找到 UHF 讀寫器，請連接設備")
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
        serialPort?.write(frame, 1000)
    }

    suspend fun sendAndWait(frame: ByteArray, timeoutMs: Long = 3000): ProtocolFrame? {
        // Clear pending responses
        while (pendingResponse.tryReceive().isSuccess) {}

        sendCommand(frame)
        return withTimeoutOrNull(timeoutMs) {
            pendingResponse.receive()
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
                    scope.launch {
                        _responses.emit(frame)
                        pendingResponse.trySend(frame)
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

        // First byte is return code for some responses
        if (data.size == 1) return null

        // Check if first byte is a return code (error)
        if (data[0] == UhfProtocol.ReturnCode.NO_TAG ||
            data[0] == UhfProtocol.ReturnCode.FAIL) return null

        try {
            // For real-time inventory, response format varies by firmware:
            // Format A (with antenna/rssi/freq): antenna(1) + pc(2) + epc(var) + rssi(4) + freq(3)
            // Format B (simple): returnCode(1) + pc(2) + epc(var) + rssi(1)
            // Format C (minimal): returnCode(1) + epc(var)

            if (data.size >= 10) {
                // Try Format A: antenna(1) + pc(2) + epc(N) + rssi(4) + freq(3)
                val antenna = data[0].toInt() and 0xFF
                val pc = data.copyOfRange(1, 3)
                val epcLen = data.size - 1 - 2 - 4 - 3
                if (epcLen > 0 && epcLen <= 62) {
                    val epc = data.copyOfRange(3, 3 + epcLen)
                    val rssiOffset = 3 + epcLen
                    val rssi = ((data[rssiOffset].toInt() and 0xFF) shl 8) or
                            (data[rssiOffset + 1].toInt() and 0xFF)
                    val freqOffset = rssiOffset + 4
                    val freq = if (freqOffset + 2 < data.size) {
                        ((data[freqOffset].toInt() and 0xFF) shl 16) or
                                ((data[freqOffset + 1].toInt() and 0xFF) shl 8) or
                                (data[freqOffset + 2].toInt() and 0xFF)
                    } else 0

                    return InventoryTag(
                        epc = epc,
                        pc = pc,
                        rssi = rssi,
                        antenna = antenna,
                        frequency = freq
                    )
                }
            }

            // Try Format B: simpler format with just return code + EPC data
            if (data.size >= 4) {
                val epc = data.copyOfRange(1, data.size)
                return InventoryTag(
                    epc = epc,
                    pc = byteArrayOf(0, 0),
                    rssi = 0,
                    antenna = 0,
                    frequency = 0
                )
            }

            return null
        } catch (e: Exception) {
            return null
        }
    }

    // ── High-level Commands ────────────────────────────────────────

    suspend fun getFirmwareVersion(): String? {
        val resp = sendAndWait(UhfProtocol.cmdGetFirmwareVersion())
        if (resp?.isSuccess != true) return null
        return resp.data.drop(1).map { it.toInt().toChar() }.joinToString("")
    }

    suspend fun getOutputPower(): Int? {
        val resp = sendAndWait(UhfProtocol.cmdGetOutputPower())
        if (resp?.isSuccess != true || resp.data.size < 2) return null
        return resp.data[1].toInt() and 0xFF
    }

    suspend fun setOutputPower(power: Int): Boolean {
        val resp = sendAndWait(UhfProtocol.cmdSetOutputPower(power.toByte()))
        return resp?.isSuccess == true
    }

    suspend fun getReaderTemperature(): Int? {
        val resp = sendAndWait(UhfProtocol.cmdGetReaderTemp())
        if (resp?.isSuccess != true || resp.data.size < 2) return null
        val temp = resp.data[1].toInt()
        return if (temp > 127) temp - 256 else temp
    }

    suspend fun startInventory() {
        sendCommand(UhfProtocol.cmdRealTimeInventory())
    }

    suspend fun stopInventory() {
        sendCommand(UhfProtocol.cmdStopInventory())
    }

    /**
     * Read EPC of a tag for card copying
     */
    suspend fun readEpcForCopy(): ByteArray? {
        val resp = sendAndWait(UhfProtocol.cmdReadEpcForCopy(), 5000)
        if (resp == null || !resp.isSuccess) return null
        val data = resp.data
        if (data.size < 5) return null
        // Parse RfidRWData format: [tagCount(2)] [dataLen(1)] [pc(2)] [epc(var)] [crc(2)] [data(var)] ...
        val dataLen = data[2].toInt() and 0xFF
        val epcLen = ((dataLen - 2) - 2).coerceAtLeast(0)
        if (data.size < 5 + epcLen) return null
        return data.copyOfRange(5, 5 + epcLen)
    }

    /**
     * Write EPC to a tag for card copying
     */
    suspend fun writeEpcForCopy(epcData: ByteArray): Boolean {
        val resp = sendAndWait(UhfProtocol.cmdWriteEpcForCopy(epcData), 5000)
        return resp?.isSuccess == true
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
