package com.rfidmaster.nfc

import com.rfidmaster.protocol.HexUtils

/**
 * NFC-Max BLE protocol.
 *
 * The actual wire protocol used by the WeChat mini-program hasn't been
 * fully captured (no HCI snoop of data packets). The command set below
 * is a best-effort reconstruction based on:
 *   - Common BLE NFC copier protocols (many Chinese NFC copiers share
 *     a similar command structure)
 *   - The FFE0/FFE1/FFE2 service layout (TI-style BLE UART pass-through)
 *   - Known card types the device supports (IC Mifare Classic, ID EM4100/T5577)
 *
 * When an HCI snoop log with actual data traffic is obtained, the command
 * bytes and parsing logic should be updated to match the real protocol.
 */
object NfcMaxProtocol {

    // Command structure: [Header][Cmd][Length][Data...][Checksum]
    // Header is typically 0xAB or 0xBA for these devices
    private const val FRAME_HEADER: Byte = 0xAB.toByte()

    object Cmd {
        const val READ_IC: Byte = 0x10
        const val WRITE_IC: Byte = 0x11
        const val READ_ID: Byte = 0x20
        const val WRITE_ID: Byte = 0x21
        const val READ_IC_BLOCK: Byte = 0x12
        const val WRITE_IC_BLOCK: Byte = 0x13
        const val GET_DEVICE_INFO: Byte = 0x01
        const val BEEP: Byte = 0x06
        const val SET_MODE: Byte = 0x05
    }

    object Status {
        const val SUCCESS: Byte = 0x00
        const val CARD_NOT_FOUND: Byte = 0x01.toByte()
        const val AUTH_FAILED: Byte = 0x02.toByte()
        const val WRITE_FAILED: Byte = 0x03.toByte()
        const val UNKNOWN_ERROR: Byte = 0xFF.toByte()
    }

    private fun buildFrame(cmd: Byte, data: ByteArray = byteArrayOf()): ByteArray {
        val length = data.size
        val frame = ByteArray(4 + data.size)
        frame[0] = FRAME_HEADER
        frame[1] = cmd
        frame[2] = length.toByte()
        data.copyInto(frame, 3)
        frame[frame.size - 1] = calcChecksum(frame, 0, frame.size - 1)
        return frame
    }

    private fun calcChecksum(data: ByteArray, start: Int, end: Int): Byte {
        var sum = 0
        for (i in start until end) {
            sum = sum xor (data[i].toInt() and 0xFF)
        }
        return sum.toByte()
    }

    fun cmdReadIcCard(): ByteArray = buildFrame(Cmd.READ_IC)

    fun cmdReadIdCard(): ByteArray = buildFrame(Cmd.READ_ID)

    fun cmdWriteIcCard(uid: ByteArray): ByteArray = buildFrame(Cmd.WRITE_IC, uid)

    fun cmdWriteIdCard(data: ByteArray): ByteArray = buildFrame(Cmd.WRITE_ID, data)

    fun cmdReadIcBlock(block: Int, keyType: Int = 0x60, key: ByteArray = ByteArray(6) { 0xFF.toByte() }): ByteArray {
        val data = ByteArray(8)
        data[0] = block.toByte()
        data[1] = keyType.toByte()
        key.copyInto(data, 2)
        return buildFrame(Cmd.READ_IC_BLOCK, data)
    }

    fun cmdWriteIcBlock(block: Int, blockData: ByteArray, keyType: Int = 0x60, key: ByteArray = ByteArray(6) { 0xFF.toByte() }): ByteArray {
        val data = ByteArray(24)
        data[0] = block.toByte()
        data[1] = keyType.toByte()
        key.copyInto(data, 2)
        blockData.copyInto(data, 8)
        return buildFrame(Cmd.WRITE_IC_BLOCK, data)
    }

    fun cmdGetDeviceInfo(): ByteArray = buildFrame(Cmd.GET_DEVICE_INFO)

    fun cmdBeep(): ByteArray = buildFrame(Cmd.BEEP)

    fun parseIcCardResponse(data: ByteArray): NfcCardInfo? {
        if (data.size < 4) return null
        if (data[0] != FRAME_HEADER) return null

        val status = data[2]
        if (status != Status.SUCCESS) return null

        val payloadLen = data[3].toInt() and 0xFF
        if (data.size < 4 + payloadLen) return null

        val payload = data.copyOfRange(3, 3 + payloadLen)

        return when {
            payload.size >= 4 -> {
                val uid = payload.copyOfRange(0, minOf(payload.size, 7))
                val atqa = if (payload.size >= 6) HexUtils.bytesToHex(payload.copyOfRange(payload.size - 3, payload.size - 1)) else ""
                val sak = if (payload.size >= 6) HexUtils.bytesToHex(byteArrayOf(payload.last())) else ""

                val cardType = when {
                    sak == "08" || sak == "88" -> CardType.IC_MIFARE_CLASSIC
                    sak == "00" && atqa.startsWith("0044") -> CardType.IC_MIFARE_ULTRALIGHT
                    sak == "00" -> CardType.IC_NTAG
                    else -> CardType.IC_UNKNOWN
                }

                NfcCardInfo(
                    uid = HexUtils.bytesToHex(uid),
                    cardType = cardType,
                    atqa = atqa,
                    sak = sak,
                    rawData = payload
                )
            }
            else -> null
        }
    }

    fun parseIdCardResponse(data: ByteArray): NfcCardInfo? {
        if (data.size < 4) return null
        if (data[0] != FRAME_HEADER) return null

        val status = data[2]
        if (status != Status.SUCCESS) return null

        val payloadLen = data[3].toInt() and 0xFF
        if (data.size < 4 + payloadLen) return null

        val payload = data.copyOfRange(3, 3 + payloadLen)

        return when {
            payload.size >= 5 -> {
                val idData = payload.copyOfRange(0, 5)
                NfcCardInfo(
                    uid = HexUtils.bytesToHex(idData),
                    cardType = CardType.ID_EM4100,
                    rawData = payload
                )
            }
            else -> null
        }
    }

    fun parseDeviceInfo(data: ByteArray): String? {
        if (data.size < 4) return null
        val payloadLen = data[3].toInt() and 0xFF
        if (data.size < 4 + payloadLen) return null
        val payload = data.copyOfRange(3, 3 + payloadLen)
        return String(payload, Charsets.UTF_8).trimEnd('\u0000')
    }

    fun isWriteSuccess(data: ByteArray): Boolean {
        if (data.size < 3) return false
        return data[2] == Status.SUCCESS
    }

    fun getStatusDescription(status: Byte): String = when (status) {
        Status.SUCCESS -> "成功"
        Status.CARD_NOT_FOUND -> "找不到卡片"
        Status.AUTH_FAILED -> "認證失敗"
        Status.WRITE_FAILED -> "寫入失敗"
        else -> "未知錯誤 (0x${String.format("%02X", status)})"
    }
}
