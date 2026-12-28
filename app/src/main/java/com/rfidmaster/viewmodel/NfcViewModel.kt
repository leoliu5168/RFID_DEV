package com.rfidmaster.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rfidmaster.nfc.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed class NfcCopyState {
    object Idle : NfcCopyState()
    object ReadingSource : NfcCopyState()
    data class SourceRead(val card: NfcCardInfo) : NfcCopyState()
    object WritingTarget : NfcCopyState()
    data class CopySuccess(val card: NfcCardInfo) : NfcCopyState()
    data class CopyError(val message: String) : NfcCopyState()
}

class NfcViewModel(application: Application) : AndroidViewModel(application) {

    val connectionManager = NfcMaxConnectionManager(application)

    val connectionState = connectionManager.connectionState
    val statusMessage = connectionManager.statusMessage

    private val _copyState = MutableStateFlow<NfcCopyState>(NfcCopyState.Idle)
    val copyState: StateFlow<NfcCopyState> = _copyState.asStateFlow()

    private val _scannedCards = MutableStateFlow<List<NfcCardInfo>>(emptyList())
    val scannedCards: StateFlow<List<NfcCardInfo>> = _scannedCards.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _deviceInfo = MutableStateFlow<String?>(null)
    val deviceInfo: StateFlow<String?> = _deviceInfo.asStateFlow()

    private val _activeCardType = MutableStateFlow(ActiveCardType.IC)
    val activeCardType: StateFlow<ActiveCardType> = _activeCardType.asStateFlow()

    enum class ActiveCardType { IC, ID }

    fun connect() {
        connectionManager.startScan()
    }

    fun connectToDevice(address: String) {
        connectionManager.connectToKnownDevice(address)
    }

    fun disconnect() {
        connectionManager.disconnect()
        _copyState.value = NfcCopyState.Idle
        _scannedCards.value = emptyList()
    }

    fun setActiveCardType(type: ActiveCardType) {
        _activeCardType.value = type
    }

    fun readCard() {
        viewModelScope.launch {
            _isScanning.value = true
            val card = when (_activeCardType.value) {
                ActiveCardType.IC -> connectionManager.readIcCard()
                ActiveCardType.ID -> connectionManager.readIdCard()
            }
            _isScanning.value = false

            if (card != null) {
                val existing = _scannedCards.value.toMutableList()
                val idx = existing.indexOfFirst { it.uid == card.uid }
                if (idx >= 0) {
                    existing[idx] = card
                } else {
                    existing.add(0, card)
                }
                _scannedCards.value = existing
            }
        }
    }

    fun readSourceCard() {
        viewModelScope.launch {
            _copyState.value = NfcCopyState.ReadingSource
            val card = when (_activeCardType.value) {
                ActiveCardType.IC -> connectionManager.readIcCard()
                ActiveCardType.ID -> connectionManager.readIdCard()
            }
            if (card != null) {
                _copyState.value = NfcCopyState.SourceRead(card)
            } else {
                _copyState.value = NfcCopyState.CopyError("讀取來源卡片失敗")
            }
        }
    }

    fun writeTargetCard() {
        val current = _copyState.value
        if (current !is NfcCopyState.SourceRead) return

        viewModelScope.launch {
            _copyState.value = NfcCopyState.WritingTarget
            val success = when (_activeCardType.value) {
                ActiveCardType.IC -> connectionManager.writeIcCard(current.card.rawData)
                ActiveCardType.ID -> connectionManager.writeIdCard(current.card.rawData)
            }
            if (success) {
                _copyState.value = NfcCopyState.CopySuccess(current.card)
            } else {
                _copyState.value = NfcCopyState.CopyError("寫入目標卡片失敗")
            }
        }
    }

    fun resetCopyState() {
        _copyState.value = NfcCopyState.Idle
    }

    fun clearScannedCards() {
        _scannedCards.value = emptyList()
    }

    fun fetchDeviceInfo() {
        viewModelScope.launch {
            _deviceInfo.value = connectionManager.getDeviceInfo()
        }
    }

    override fun onCleared() {
        super.onCleared()
        connectionManager.destroy()
    }
}
