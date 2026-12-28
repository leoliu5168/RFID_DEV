package com.rfidmaster.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rfidmaster.protocol.HexUtils
import com.rfidmaster.protocol.UhfProtocol
import com.rfidmaster.uhf.InventoryTag
import com.rfidmaster.uhf.UhfConnectionManager
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class UhfViewModel(application: Application) : AndroidViewModel(application) {

    val connectionManager = UhfConnectionManager(application)

    val connectionState = connectionManager.connectionState

    private val _firmwareVersion = MutableStateFlow<String?>(null)
    val firmwareVersion: StateFlow<String?> = _firmwareVersion

    private val _outputPower = MutableStateFlow<Int?>(null)
    val outputPower: StateFlow<Int?> = _outputPower

    private val _temperature = MutableStateFlow<Int?>(null)
    val temperature: StateFlow<Int?> = _temperature

    private val _inventoryTags = MutableStateFlow<List<InventoryTag>>(emptyList())
    val inventoryTags: StateFlow<List<InventoryTag>> = _inventoryTags

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning

    private val _totalReads = MutableStateFlow(0L)
    val totalReads: StateFlow<Long> = _totalReads

    sealed class CopyState {
        data object Idle : CopyState()
        data object ReadingSource : CopyState()
        data class SourceRead(val epcHex: String, val epcData: ByteArray) : CopyState()
        data object WritingTarget : CopyState()
        data object CopySuccess : CopyState()
        data class CopyError(val message: String) : CopyState()
    }

    private val _copyState = MutableStateFlow<CopyState>(CopyState.Idle)
    val copyState: StateFlow<CopyState> = _copyState

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val statusMessage: SharedFlow<String> = _statusMessage

    init {
        viewModelScope.launch {
            connectionManager.inventoryResults.collect { tag ->
                addOrUpdateTag(tag)
            }
        }

        viewModelScope.launch {
            connectionState.collect { state ->
                if (state is UhfConnectionManager.ConnectionState.Connected) {
                    fetchDeviceInfo()
                }
            }
        }

        viewModelScope.launch {
            connectionManager.statusMessage.collect { msg ->
                _statusMessage.emit(msg)
            }
        }
    }

    fun connect() {
        connectionManager.connect()
    }

    fun disconnect() {
        _isScanning.value = false
        connectionManager.disconnect()
    }

    private suspend fun fetchDeviceInfo() {
        _firmwareVersion.value = connectionManager.getFirmwareVersion()
        _outputPower.value = connectionManager.getOutputPower()
        _temperature.value = connectionManager.getReaderTemperature()
        val fw = _firmwareVersion.value
        val pwr = _outputPower.value
        val temp = _temperature.value
        val info = buildString {
            append("設備已連線")
            if (fw != null) append(" | FW: $fw")
            if (pwr != null) append(" | 功率: ${pwr}dBm")
            if (temp != null) append(" | 溫度: ${temp}°C")
        }
        _statusMessage.emit(info)
    }

    fun setOutputPower(power: Int) {
        viewModelScope.launch {
            if (connectionManager.setOutputPower(power)) {
                _outputPower.value = power
                _statusMessage.emit("功率設為 ${power} dBm")
            } else {
                _statusMessage.emit("功率設定失敗")
            }
        }
    }

    fun startInventory() {
        viewModelScope.launch {
            _inventoryTags.value = emptyList()
            _totalReads.value = 0
            _isScanning.value = true
            _statusMessage.emit("開始盤存...")
            connectionManager.startInventory()
        }
    }

    fun stopInventory() {
        viewModelScope.launch {
            connectionManager.stopInventory()
            _isScanning.value = false
            _statusMessage.emit("盤存停止，共 ${_totalReads.value} 次讀取")
        }
    }

    fun clearInventory() {
        _inventoryTags.value = emptyList()
        _totalReads.value = 0
    }

    private fun addOrUpdateTag(tag: InventoryTag) {
        val current = _inventoryTags.value.toMutableList()
        val existing = current.indexOfFirst { it.epcHex == tag.epcHex }
        if (existing >= 0) {
            current[existing] = current[existing].copy(
                rssi = tag.rssi,
                count = current[existing].count + 1
            )
        } else {
            current.add(tag)
        }
        _inventoryTags.value = current
        _totalReads.value = current.sumOf { it.count }
    }

    fun readSourceCard() {
        viewModelScope.launch {
            _copyState.value = CopyState.ReadingSource
            _statusMessage.emit("請將來源卡放在讀卡器上...")

            val epcData = connectionManager.readEpcForCopy()
            if (epcData != null) {
                val hex = HexUtils.bytesToHexSpaced(epcData)
                _copyState.value = CopyState.SourceRead(hex, epcData)
                _statusMessage.emit("來源卡讀取成功: $hex")
            } else {
                _copyState.value = CopyState.CopyError("讀取失敗，請確認卡片位置")
                _statusMessage.emit("來源卡讀取失敗")
            }
        }
    }

    fun writeTargetCard() {
        viewModelScope.launch {
            val current = _copyState.value
            if (current !is CopyState.SourceRead) return@launch

            _copyState.value = CopyState.WritingTarget
            _statusMessage.emit("請將目標卡放在讀卡器上...")

            val success = connectionManager.writeEpcForCopy(current.epcData)
            if (success) {
                _copyState.value = CopyState.CopySuccess
                _statusMessage.emit("卡片複製成功！")
            } else {
                _copyState.value = CopyState.CopyError("寫入失敗，請確認目標卡片")
                _statusMessage.emit("卡片複製失敗")
            }
        }
    }

    fun resetCopyState() {
        _copyState.value = CopyState.Idle
    }

    override fun onCleared() {
        super.onCleared()
        connectionManager.destroy()
    }
}
