package com.rfidmaster.protocol

/**
 * UCChip UHF RFID Protocol Implementation
 * Reverse-engineered from ES-F3111U firmware
 *
 * Frame format:
 * [0xA0] [Length] [Address] [CMD] [Data...] [Checksum]
 *
 * Length = data.size + 3
 * Checksum = (~sum(allBytes) + 1) & 0xFF
 */
object UhfProtocol {

    const val FRAME_HEAD: Byte = 0xA0.toByte()
    const val DEFAULT_ADDRESS: Byte = 0x00

    // ── Command Constants ──────────────────────────────────────────
    object Cmd {
        // Device management
        const val RESET: Byte = 0x70
        const val SET_BAUDRATE: Byte = 0x71
        const val GET_FIRMWARE_VERSION: Byte = 0x72
        const val SET_ADDRESS: Byte = 0x73
        const val SET_WORK_ANTENNA: Byte = 0x74
        const val GET_WORK_ANTENNA: Byte = 0x75
        const val SET_OUTPUT_POWER: Byte = 0x76
        const val GET_OUTPUT_POWER: Byte = 0x77
        const val SET_FREQ_REGION: Byte = 0x78
        const val GET_FREQ_REGION: Byte = 0x79
        const val SET_BEEP_MODE: Byte = 0x7A
        const val GET_READER_TEMP: Byte = 0x7B

        // RF config
        const val SET_TEMPORARY_OUT_POWER: Byte = 0x66
        const val SET_READER_IDENTIFIER: Byte = 0x67
        const val GET_READER_IDENTIFIER: Byte = 0x68
        const val SET_RF_LINK_PROFILE: Byte = 0x69
        const val GET_RF_LINK_PROFILE: Byte = 0x6A

        // GPIO
        const val READ_GPIO_VALUE: Byte = 0x60
        const val WRITE_GPIO_VALUE: Byte = 0x61
        const val SET_ANT_CONNECT_DETECT: Byte = 0x62
        const val GET_ANT_CONNECT_DETECT: Byte = 0x63

        // Tag operations - EPC Gen2
        const val INVENTORY: Byte = 0x80.toByte()
        const val READ: Byte = 0x81.toByte()
        const val WRITE: Byte = 0x82.toByte()
        const val LOCK: Byte = 0x83.toByte()
        const val KILL: Byte = 0x84.toByte()
        const val SET_ACCESS_EPC_MATCH: Byte = 0x85.toByte()
        const val GET_ACCESS_EPC_MATCH: Byte = 0x86.toByte()

        // Advanced inventory
        const val FAST_SWITCH_ANT_INVENTORY: Byte = 0x87.toByte()
        const val REAL_TIME_INVENTORY: Byte = 0x89.toByte()
        const val CUSTOM_INVENTORY: Byte = 0x8A.toByte()
        const val CUSTOM_SESSION_TARGET: Byte = 0x8B.toByte()
        const val STOP_INVENTORY: Byte = 0x8C.toByte()

        // Buffer operations
        const val GET_INVENTORY_BUFFER: Byte = 0x90.toByte()
        const val GET_AND_RESET_INVENTORY_BUFFER: Byte = 0x91.toByte()
        const val GET_INVENTORY_BUFFER_TAG_COUNT: Byte = 0x92.toByte()
        const val RESET_INVENTORY_BUFFER: Byte = 0x93.toByte()
        const val BLOCK_WRITE: Byte = 0x94.toByte()

        // Select
        const val SELECT: Byte = 0x98.toByte()

        // ISO 18000-6B
        const val ISO6B_INVENTORY: Byte = 0xB0.toByte()
        const val ISO6B_READ: Byte = 0xB1.toByte()
        const val ISO6B_WRITE: Byte = 0xB2.toByte()
        const val ISO6B_LOCK: Byte = 0xB3.toByte()
        const val ISO6B_QUERY_LOCK: Byte = 0xB4.toByte()

        // Save params
        const val READER_PARA_SAVE: Byte = 0x4A
    }

    // ── Memory Banks ───────────────────────────────────────────────
    object MemBank {
        const val RESERVED: Byte = 0x00  // Kill/Access passwords
        const val EPC: Byte = 0x01
        const val TID: Byte = 0x02
        const val USER: Byte = 0x03
    }

    // ── Return Codes ───────────────────────────────────────────────
    object ReturnCode {
        const val SUCCESS: Byte = 0x10
        const val FAIL: Byte = 0x11
        const val MCU_RESET_ERROR: Byte = 0x20
        const val CW_ON_ERROR: Byte = 0x21
        const val ANTENNA_MISSING: Byte = 0x22
        const val NO_TAG: Byte = 0x36
        const val ACCESS_PASSWORD_ERROR: Byte = 0x40
        const val TAG_READ_ERROR: Byte = 0x32
        const val TAG_WRITE_ERROR: Byte = 0x33

        fun describe(code: Byte): String = when (code) {
            SUCCESS -> "命令成功"
            FAIL -> "命令失敗"
            MCU_RESET_ERROR -> "MCU 重置錯誤"
            CW_ON_ERROR -> "載波開啟錯誤"
            ANTENNA_MISSING -> "天線未連接"
            NO_TAG -> "未偵測到標籤"
            ACCESS_PASSWORD_ERROR -> "存取密碼錯誤"
            TAG_READ_ERROR -> "標籤讀取錯誤"
            TAG_WRITE_ERROR -> "標籤寫入錯誤"
            else -> "未知錯誤 (0x${code.toUByte().toString(16).uppercase()})"
        }
    }

    // ── Frame Encoding ─────────────────────────────────────────────

    /**
     * Build a command frame:
     * [0xA0] [len] [addr] [cmd] [data...] [checksum]
     */
    fun encode(address: Byte = DEFAULT_ADDRESS, cmd: Byte, data: ByteArray = byteArrayOf()): ByteArray {
        val frame = ByteArray(data.size + 4)
        frame[0] = FRAME_HEAD
        frame[1] = (data.size + 3).toByte()
        frame[2] = address
        frame[3] = cmd
        data.copyInto(frame, 4)
        return addChecksum(frame)
    }

    /**
     * Parse a response frame into a ProtocolFrame
     */
    fun decode(raw: ByteArray): ProtocolFrame? {
        if (raw.size < 5) return null
        if (raw[0] != FRAME_HEAD) return null

        val len = raw[1].toInt() and 0xFF
        if (raw.size < len + 2) return null

        val address = raw[2]
        val cmd = raw[3].toInt() and 0xFF
        val dataLen = len - 3
        val data = if (dataLen > 0) raw.copyOfRange(4, 4 + dataLen) else byteArrayOf()

        return ProtocolFrame(address, cmd, data, raw)
    }

    /**
     * Extract multiple frames from a byte stream (handles concatenated responses)
     */
    fun extractFrames(buffer: ByteArray): List<ProtocolFrame> {
        val frames = mutableListOf<ProtocolFrame>()
        var offset = 0

        while (offset < buffer.size) {
            // Find frame head
            if (buffer[offset] != FRAME_HEAD) {
                offset++
                continue
            }
            if (offset + 1 >= buffer.size) break

            val len = buffer[offset + 1].toInt() and 0xFF
            val frameLen = len + 2 // head + len + payload + checksum
            if (offset + frameLen > buffer.size) break

            val frameBytes = buffer.copyOfRange(offset, offset + frameLen)
            decode(frameBytes)?.let { frames.add(it) }
            offset += frameLen
        }

        return frames
    }

    // ── Checksum ───────────────────────────────────────────────────

    private fun addChecksum(bytes: ByteArray): ByteArray {
        val result = ByteArray(bytes.size + 1)
        bytes.copyInto(result)
        result[result.size - 1] = calculateChecksum(bytes)
        return result
    }

    private fun calculateChecksum(bytes: ByteArray): Byte {
        var sum = 0
        for (b in bytes) {
            sum += b.toInt() and 0xFF
        }
        return ((sum.inv() + 1) and 0xFF).toByte()
    }

    fun verifyChecksum(frame: ByteArray): Boolean {
        if (frame.size < 2) return false
        val expected = calculateChecksum(frame.copyOfRange(0, frame.size - 1))
        return expected == frame.last()
    }

    // ── Command Builders ───────────────────────────────────────────

    fun cmdGetFirmwareVersion(address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.GET_FIRMWARE_VERSION)

    fun cmdReset(address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.RESET)

    fun cmdSetOutputPower(power: Byte, address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.SET_OUTPUT_POWER, byteArrayOf(power))

    fun cmdGetOutputPower(address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.GET_OUTPUT_POWER)

    fun cmdSetWorkAntenna(antenna: Byte, address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.SET_WORK_ANTENNA, byteArrayOf(antenna))

    fun cmdGetWorkAntenna(address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.GET_WORK_ANTENNA)

    fun cmdInventory(antenna: Byte = 0x00, address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.INVENTORY, byteArrayOf(antenna))

    fun cmdRealTimeInventory(antenna: Byte = 0x00, address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.REAL_TIME_INVENTORY, byteArrayOf(antenna))

    fun cmdStopInventory(address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.STOP_INVENTORY)

    fun cmdGetReaderTemp(address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.GET_READER_TEMP)

    fun cmdSetFreqRegion(region: Byte, startFreq: Byte, endFreq: Byte, address: Byte = DEFAULT_ADDRESS): ByteArray {
        val frame = byteArrayOf(FRAME_HEAD, 0x06, address, Cmd.SET_FREQ_REGION, region, startFreq, endFreq)
        return addChecksum(frame)
    }

    fun cmdGetFreqRegion(address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.GET_FREQ_REGION)

    fun cmdSetBeepMode(mode: Byte, address: Byte = DEFAULT_ADDRESS) =
        encode(address, Cmd.SET_BEEP_MODE, byteArrayOf(mode))

    /**
     * Read tag memory
     * @param memBank Memory bank (0=Reserved, 1=EPC, 2=TID, 3=User)
     * @param wordAddr Word address (4 bytes)
     * @param wordCnt Number of words to read (2 bytes)
     * @param password Access password (4 bytes, default 00000000)
     */
    fun cmdRead(
        memBank: Byte,
        wordAddr: ByteArray = byteArrayOf(0, 0, 0, 0),
        wordCnt: ByteArray = byteArrayOf(0, 6),
        password: ByteArray = byteArrayOf(0, 0, 0, 0),
        address: Byte = DEFAULT_ADDRESS
    ): ByteArray {
        val data = byteArrayOf(
            memBank,
            wordAddr[0], wordAddr[1], wordAddr[2], wordAddr[3],
            wordCnt[0], wordCnt[1],
            password[0], password[1], password[2], password[3]
        )
        return encode(address, Cmd.READ, data)
    }

    /**
     * Read tag memory (V2 format matching the original SDK)
     */
    fun cmdReadV2(
        dataArea: ByteArray,
        address: Byte = DEFAULT_ADDRESS
    ) = encode(address, Cmd.READ, dataArea)

    /**
     * Write tag memory
     * @param memBank Memory bank
     * @param wordAddr Word address (4 bytes)
     * @param wordCnt Number of words to write (2 bytes)
     * @param password Access password (4 bytes)
     * @param writeData Data to write
     */
    fun cmdWrite(
        memBank: Byte,
        wordAddr: ByteArray = byteArrayOf(0, 0, 0, 1),
        wordCnt: ByteArray = byteArrayOf(0, 7),
        password: ByteArray = byteArrayOf(0, 0, 0, 0),
        writeData: ByteArray,
        address: Byte = DEFAULT_ADDRESS
    ): ByteArray {
        val header = byteArrayOf(
            password[0], password[1], password[2], password[3],
            memBank,
            wordAddr[0], wordAddr[1], wordAddr[2], wordAddr[3],
            wordCnt[0], wordCnt[1]
        )
        val data = header + writeData
        return encode(address, Cmd.WRITE, data)
    }

    /**
     * Write tag memory (V2 format)
     */
    fun cmdWriteV2(
        dataArea: ByteArray,
        address: Byte = DEFAULT_ADDRESS
    ) = encode(address, Cmd.WRITE, dataArea)

    fun cmdLock(
        memBank: Byte,
        lockType: Byte,
        password: ByteArray = byteArrayOf(0, 0, 0, 0),
        address: Byte = DEFAULT_ADDRESS
    ): ByteArray {
        val data = byteArrayOf(memBank, lockType, 0, 0, password[0], password[1], password[2], password[3])
        return encode(address, Cmd.LOCK, data)
    }

    fun cmdKill(
        password: ByteArray,
        address: Byte = DEFAULT_ADDRESS
    ) = encode(address, Cmd.KILL, password)

    fun cmdSelect(
        dataArea: ByteArray,
        address: Byte = DEFAULT_ADDRESS
    ) = encode(address, Cmd.SELECT, dataArea)

    // ── EPC Copy Card Commands (from CopyCardFragment) ─────────────

    /**
     * Read EPC for card copying: EPC bank, word[1:7]
     */
    fun cmdReadEpcForCopy(address: Byte = DEFAULT_ADDRESS): ByteArray {
        val dataArea = byteArrayOf(
            MemBank.EPC,          // memBank = 1 (EPC)
            0x00, 0x00, 0x00, 0x01, // wordAddr = 1 (skip PC)
            0x00, 0x07,             // wordCnt = 7 words (14 bytes)
            0x00, 0x00, 0x00, 0x00  // password = 0
        )
        return encode(address, Cmd.READ, dataArea)
    }

    /**
     * Write EPC for card copying
     */
    fun cmdWriteEpcForCopy(epcData: ByteArray, address: Byte = DEFAULT_ADDRESS): ByteArray {
        val header = byteArrayOf(
            0x00, 0x00, 0x00, 0x00, // password
            MemBank.EPC,            // memBank = 1
            0x00, 0x00, 0x00, 0x01, // wordAddr = 1
            0x00, 0x07              // wordCnt = 7
        )
        return encode(address, Cmd.WRITE, header + epcData)
    }
}

/**
 * Parsed protocol frame
 */
data class ProtocolFrame(
    val address: Byte,
    val cmd: Int,
    val data: ByteArray,
    val rawData: ByteArray
) {
    val isSuccess: Boolean
        get() = data.isNotEmpty() && data[0] == UhfProtocol.ReturnCode.SUCCESS

    val returnCode: Byte
        get() = if (data.isNotEmpty()) data[0] else -1

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProtocolFrame) return false
        return address == other.address && cmd == other.cmd && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = address.toInt()
        result = 31 * result + cmd
        result = 31 * result + data.contentHashCode()
        return result
    }
}
