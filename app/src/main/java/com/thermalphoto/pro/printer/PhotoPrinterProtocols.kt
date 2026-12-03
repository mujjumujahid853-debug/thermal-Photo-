package com.thermalphoto.pro.printer

import com.thermalphoto.pro.model.PhotoPrintSettings
import com.thermalphoto.pro.model.ProcessedPhotoResult

object CatPhotoProtocol {

    private const val CMD_FEED_PAPER: Byte = 0xA1.toByte()
    private const val CMD_DRAW_BITMAP: Byte = 0xA2.toByte()
    private const val CMD_SET_QUALITY: Byte = 0xA4.toByte()
    private const val CMD_CONTROL_LATTICE: Byte = 0xA6.toByte()
    private const val CMD_SET_ENERGY: Byte = 0xAF.toByte()
    private const val CMD_SET_SPEED: Byte = 0xBD.toByte()
    private const val CMD_SET_DRAWING_MODE: Byte = 0xBE.toByte()

    private val LATTICE_START = byteArrayOf(
        0xAA.toByte(), 0x55, 0x17, 0x38, 0x44, 0x5F,
        0x5F, 0x5F, 0x44, 0x38, 0x2C
    )

    private val LATTICE_END = byteArrayOf(
        0xAA.toByte(), 0x55, 0x17, 0x00, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x17
    )

    fun buildPacket(cmd: Byte, payload: ByteArray): ByteArray {
        val len = payload.size
        val out = ByteArray(8 + len)
        out[0] = 0x51
        out[1] = 0x78
        out[2] = cmd
        out[3] = 0x00
        out[4] = (len and 0xFF).toByte()
        out[5] = ((len shr 8) and 0xFF).toByte()
        if (len > 0) {
            System.arraycopy(payload, 0, out, 6, len)
        }
        out[6 + len] = Crc8.compute(payload)
        out[7 + len] = 0xFF.toByte()
        return out
    }

    fun feedPaperPacket(steps: Int): ByteArray {
        val clamped = steps.coerceIn(1, 1000)
        return buildPacket(
            CMD_FEED_PAPER,
            byteArrayOf((clamped and 0xFF).toByte(), ((clamped shr 8) and 0xFF).toByte())
        )
    }

    fun buildPrintPackets(
        image: ProcessedPhotoResult,
        settings: PhotoPrintSettings
    ): List<ByteArray> {
        val packets = ArrayList<ByteArray>(image.heightPx + 10)
        val energy = (3000 + ((settings.darknessPercent.coerceIn(15, 100) - 15) * 16500) / 85)
            .coerceIn(1500, 0xFFFF)

        packets += buildPacket(CMD_SET_QUALITY, byteArrayOf(0x35))
        packets += buildPacket(
            CMD_SET_ENERGY,
            byteArrayOf((energy and 0xFF).toByte(), ((energy shr 8) and 0xFF).toByte())
        )
        packets += buildPacket(CMD_SET_DRAWING_MODE, byteArrayOf(0x00)) // Image/Photo mode
        packets += buildPacket(CMD_SET_SPEED, byteArrayOf(settings.speedMode.speedByte))
        packets += buildPacket(CMD_CONTROL_LATTICE, LATTICE_START)

        val width = image.widthPx
        val height = image.heightPx
        val bytesPerRow = (width + 7) / 8

        for (y in 0 until height) {
            val rowOffset = y * width
            val rowBytes = ByteArray(bytesPerRow)
            for (x in 0 until width) {
                if (image.monoPixels[rowOffset + x].toInt() != 0) {
                    rowBytes[x ushr 3] = (rowBytes[x ushr 3].toInt() or (1 shl (x and 7))).toByte()
                }
            }
            packets += buildPacket(CMD_DRAW_BITMAP, rowBytes)
        }

        packets += buildPacket(CMD_CONTROL_LATTICE, LATTICE_END)
        if (settings.feedAfterLines > 0) {
            packets += feedPaperPacket(settings.feedAfterLines)
        }
        return packets
    }
}

object EscPosPhotoProtocol {

    fun feedPaperPacket(lines: Int): ByteArray {
        val count = (lines / 24).coerceIn(1, 15)
        return byteArrayOf(0x1B, 0x64, count.toByte())
    }

    fun buildPrintPackets(
        image: ProcessedPhotoResult,
        settings: PhotoPrintSettings
    ): List<ByteArray> {
        val packets = ArrayList<ByteArray>()
        packets += byteArrayOf(0x1B, 0x40)

        val width = image.widthPx
        val height = image.heightPx
        val bytesPerRow = (width + 7) / 8
        val bandHeight = 48

        var startY = 0
        while (startY < height) {
            val rowsInBand = minOf(bandHeight, height - startY)
            val header = byteArrayOf(
                0x1D, 0x76, 0x30, 0x00,
                (bytesPerRow and 0xFF).toByte(),
                ((bytesPerRow shr 8) and 0xFF).toByte(),
                (rowsInBand and 0xFF).toByte(),
                ((rowsInBand shr 8) and 0xFF).toByte()
            )
            val bandData = ByteArray(header.size + rowsInBand * bytesPerRow)
            System.arraycopy(header, 0, bandData, 0, header.size)

            var outPos = header.size
            for (localY in 0 until rowsInBand) {
                val rowOffset = (startY + localY) * width
                for (byteIdx in 0 until bytesPerRow) {
                    var b = 0
                    for (bit in 0 until 8) {
                        val x = byteIdx * 8 + bit
                        if (x < width && image.monoPixels[rowOffset + x].toInt() != 0) {
                            b = b or (0x80 ushr bit)
                        }
                    }
                    bandData[outPos++] = b.toByte()
                }
            }
            packets += bandData
            startY += rowsInBand
        }

        if (settings.feedAfterLines > 0) {
            packets += feedPaperPacket(settings.feedAfterLines)
        }
        return packets
    }
}
