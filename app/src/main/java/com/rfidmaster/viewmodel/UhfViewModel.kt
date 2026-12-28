package com.rfidmaster.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rfidmaster.protocol.HexUtils
import com.rfidmaster.uhf.UhfConnectionManager
import kotlinx.coroutines.delay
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

    sealed class CopyState {
        data object Idle : CopyState()
        data object ReadingSource : CopyState()
        data class SourceRead(val epcHex: String, val epcData: ByteArray) : CopyState()
        data class WritingTarget(val epcHex: String) : CopyState()
        data class Verifying(val epcHex: String) : CopyState()
        data class Verified(val sourceHex: String, val verifyHex: String, val matched: Boolean) : CopyState()
        data class CopyError(val message: String, val epcHex: String? = null) : CopyState()
    }

    private val _copyState = MutableStateFlow<CopyState>(CopyState.Idle)
    val copyState: StateFlow<CopyState> = _copyState

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val statusMessage: SharedFlow<String> = _statusMessage

    init {
        viewModelScope.launch {
            connectionState.collect { state ->
                if (state is UhfConnectionManager.ConnectionState.Connected) {
                    fetchDeviceInfo()
                } else {
                    _isReady.value = false
                    if (state is UhfConnectionManager.ConnectionState.Disconnected) {
                        _firmwareVersion.value = null
                        _outputPower.value = null
                        _temperature.value = null
                    }
                }
            }
        }

        viewModelScope.launch {
            connectionManager.statusMessage.collect { msg ->
                _statusMessage.emit(msg)
            }
        }

        // Auto-connect on start if device is already plugged in
        connectionManager.autoConnect()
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
        _isReady.value = true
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

    fun readSourceCard() {
        viewModelScope.launch {
            _copyState.value = CopyState.ReadingSource
            _statusMessage.emit("請將來源卡放在讀卡器上...")

            val epcData = connectionManager.readEpcForCopy()
            if (epcData != null) {
                val hex = HexUtils.bytesToHexSpaced(epcData)
                _copyState.value = CopyState.SourceRead(hex, epcData)
                _statusMessage.emit("來源卡讀取成功")
            } else {
                val prevHex = (_copyState.value as? CopyState.SourceRead)?.epcHex
                    ?: (_copyState.value as? CopyState.CopyError)?.epcHex
                _copyState.value = CopyState.CopyError("讀取失敗，請確認標籤位置", prevHex)
                _statusMessage.emit("來源卡讀取失敗")
            }
        }
    }

    fun writeTargetCard() {
        viewModelScope.launch {
            val current = _copyState.value
            val epcData: ByteArray
            val epcHex: String
            when (current) {
                is CopyState.SourceRead -> { epcData = current.epcData; epcHex = current.epcHex }
                is CopyState.Verified -> {
                    val prevSource = current.sourceHex
                    try { epcData = HexUtils.hexToBytes(prevSource) } catch (_: Exception) { return@launch }
                    epcHex = prevSource
                }
                is CopyState.CopyError -> {
                    val hex = current.epcHex ?: return@launch
                    try { epcData = HexUtils.hexToBytes(hex) } catch (_: Exception) { return@launch }
                    epcHex = hex
                }
                else -> return@launch
            }

            _copyState.value = CopyState.WritingTarget(epcHex)
            _statusMessage.emit("正在寫入目標卡...")

            val success = connectionManager.writeEpcForCopy(epcData)
            if (success) {
                // Auto-verify: read back the target card
                _copyState.value = CopyState.Verifying(epcHex)
                _statusMessage.emit("寫入完成，正在驗證...")
                delay(500)

                val verifyData = connectionManager.readEpcForCopy()
                if (verifyData != null) {
                    val verifyHex = HexUtils.bytesToHexSpaced(verifyData)
                    val matched = epcHex == verifyHex
                    _copyState.value = CopyState.Verified(epcHex, verifyHex, matched)
                    if (matched) {
                        _statusMessage.emit("燒錄成功！卡號驗證一致")
                    } else {
                        _statusMessage.emit("燒錄後卡號不一致，請重試")
                    }
                } else {
                    _copyState.value = CopyState.Verified(epcHex, "(無法讀取)", false)
                    _statusMessage.emit("寫入後無法驗證，請手動確認")
                }
            } else {
                _copyState.value = CopyState.CopyError("寫入失敗，請確認目標卡片", epcHex)
                _statusMessage.emit("卡片寫入失敗")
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
