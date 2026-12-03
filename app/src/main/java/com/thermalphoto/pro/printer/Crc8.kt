package com.thermalphoto.pro.printer

object Crc8 {
    private val table = IntArray(256).apply {
        for (i in 0 until 256) {
            var crc = i
            for (bit in 0 until 8) {
                crc = if ((crc and 0x80) != 0) {
                    ((crc shl 1) xor 0x07) and 0xFF
                } else {
                    (crc shl 1) and 0xFF
                }
            }
            this[i] = crc
        }
    }

    fun compute(data: ByteArray): Byte {
        var crc = 0
        for (b in data) {
            crc = table[(crc xor (b.toInt() and 0xFF)) and 0xFF]
        }
        return crc.toByte()
    }
}
