package com.rfidmaster.protocol

/**
 * Hex string / byte array conversion utilities
 */
object HexUtils {

    /**
     * Convert byte array to hex string (e.g., "A0 03 00 72 1B")
     */
    fun bytesToHexSpaced(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }

    /**
     * Convert byte array to compact hex string (e.g., "A0030072")
     */
    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02X".format(it) }

    /**
     * Convert hex string to byte array
     */
    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "").replace(":", "")
        require(clean.length % 2 == 0) { "Invalid hex string length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    /**
     * Format byte array for display: "[ A0 03 00 72 1B ]"
     */
    fun formatFrame(bytes: ByteArray): String =
        "[ ${bytesToHexSpaced(bytes)} ]"

    /**
     * CRC-16/CCITT (for future use with some tag types)
     */
    fun crc16(bytes: ByteArray): Int {
        var crc = 0
        for (b in bytes) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) {
                    (crc shl 1) xor 0x1021
                } else {
                    crc shl 1
                }
            }
        }
        return crc and 0xFFFF
    }
}
