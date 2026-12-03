package com.thermalphoto.pro.model

import android.graphics.Bitmap

enum class PhotoDitherMode(val label: String, val subtitle: String) {
    SERPENTINE_STUCKI("Stucki HD", "Sharpest edges + smooth skin tones"),
    SERPENTINE_JJN("Jarvis HD", "Best tonal range for landscapes"),
    SERPENTINE_FLOYD("Floyd HD", "Classic serpentine error diffusion"),
    ATKINSON("Atkinson", "High-contrast crisp portrait look"),
    BAYER_8X8("Halftone 8x8", "Fine film-grain halftone dots"),
    SKETCH_EDGE("Sketch", "Comic / pencil outline enhancement")
}

enum class PhotoPreset(val label: String) {
    PORTRAIT_HD("Portrait HD"),
    CRISP_DETAIL("Crisp Detail"),
    HIGH_CONTRAST("Punchy B&W"),
    FILM_GRAIN("Film Halftone"),
    MANGA_SKETCH("Sketch")
}

enum class AspectPreset(val label: String, val ratio: Float?) {
    ORIGINAL("Original", null),
    SQUARE("1:1", 1f),
    PORTRAIT_3_4("3:4", 0.75f),
    LANDSCAPE_4_3("4:3", 4f / 3f),
    WIDE_16_9("16:9", 16f / 9f)
}

enum class PrintSpeedMode(val label: String, val speedByte: Byte, val defaultDelayMs: Int) {
    ULTRA_CLEAR("Ultra Clear (Slow)", 0x0C, 20),
    BALANCED("Balanced HD", 0x12, 14),
    FAST("Fast", 0x19, 10)
}

enum class ProtocolType(val label: String) {
    AUTO("Auto-Detect"),
    CAT_PRINTER("SC03H / iPrint (0x51 0x78)"),
    ESC_POS_BLE("ESC/POS BLE (GS v 0)")
}

enum class PaperWidth(val label: String, val widthPx: Int) {
    WIDTH_58MM("58mm (384 px)", 384),
    WIDTH_80MM("80mm (576 px)", 576)
}

data class PhotoPrintSettings(
    val preset: PhotoPreset = PhotoPreset.PORTRAIT_HD,
    val ditherMode: PhotoDitherMode = PhotoDitherMode.SERPENTINE_STUCKI,
    val aspectPreset: AspectPreset = AspectPreset.ORIGINAL,
    val paperWidth: PaperWidth = PaperWidth.WIDTH_58MM,
    val speedMode: PrintSpeedMode = PrintSpeedMode.ULTRA_CLEAR,
    val darknessPercent: Int = 78,      // 15 .. 100
    val claheStrength: Float = 0.55f,   // 0f .. 1.0f (local detail boost)
    val sharpenAmount: Float = 0.65f,   // 0f .. 1.5f (unsharp mask)
    val gamma: Float = 1.25f,           // 0.6f .. 2.0f (>1 opens shadows against thermal dot-gain)
    val brightness: Float = 4f,         // -60f .. +60f
    val contrast: Float = 1.12f,        // 0.6f .. 2.0f
    val shadowLift: Float = 0.15f,      // 0f .. 0.6f
    val highlightProtect: Float = 0.10f,// 0f .. 0.5f
    val rotationDeg: Int = 0,           // 0, 90, 180, 270
    val mirrorHorizontal: Boolean = false,
    val autoRotateLandscape: Boolean = false,
    val polaroidFrame: Boolean = false,
    val polaroidCaption: String = "",
    val invertColors: Boolean = false,
    val feedAfterLines: Int = 56,
    val protocolOverride: ProtocolType = ProtocolType.AUTO,
    val packetChunkBytes: Int = 100,
    val lineDelayMs: Int = 20
) {
    companion object {
        fun fromPreset(preset: PhotoPreset, current: PhotoPrintSettings): PhotoPrintSettings {
            return when (preset) {
                PhotoPreset.PORTRAIT_HD -> current.copy(
                    preset = preset,
                    ditherMode = PhotoDitherMode.SERPENTINE_STUCKI,
                    claheStrength = 0.55f,
                    sharpenAmount = 0.65f,
                    gamma = 1.28f,
                    brightness = 5f,
                    contrast = 1.10f,
                    shadowLift = 0.18f,
                    highlightProtect = 0.12f,
                    speedMode = PrintSpeedMode.ULTRA_CLEAR,
                    lineDelayMs = 20
                )
                PhotoPreset.CRISP_DETAIL -> current.copy(
                    preset = preset,
                    ditherMode = PhotoDitherMode.SERPENTINE_FLOYD,
                    claheStrength = 0.70f,
                    sharpenAmount = 1.05f,
                    gamma = 1.15f,
                    brightness = 0f,
                    contrast = 1.22f,
                    shadowLift = 0.10f,
                    highlightProtect = 0.10f,
                    speedMode = PrintSpeedMode.ULTRA_CLEAR,
                    lineDelayMs = 20
                )
                PhotoPreset.HIGH_CONTRAST -> current.copy(
                    preset = preset,
                    ditherMode = PhotoDitherMode.ATKINSON,
                    claheStrength = 0.45f,
                    sharpenAmount = 0.75f,
                    gamma = 1.10f,
                    brightness = 4f,
                    contrast = 1.35f,
                    shadowLift = 0.08f,
                    highlightProtect = 0.05f,
                    speedMode = PrintSpeedMode.BALANCED,
                    lineDelayMs = 14
                )
                PhotoPreset.FILM_GRAIN -> current.copy(
                    preset = preset,
                    ditherMode = PhotoDitherMode.BAYER_8X8,
                    claheStrength = 0.40f,
                    sharpenAmount = 0.45f,
                    gamma = 1.20f,
                    brightness = 2f,
                    contrast = 1.15f,
                    shadowLift = 0.12f,
                    highlightProtect = 0.10f,
                    speedMode = PrintSpeedMode.ULTRA_CLEAR,
                    lineDelayMs = 18
                )
                PhotoPreset.MANGA_SKETCH -> current.copy(
                    preset = preset,
                    ditherMode = PhotoDitherMode.SKETCH_EDGE,
                    claheStrength = 0.35f,
                    sharpenAmount = 0.90f,
                    gamma = 1.05f,
                    brightness = 8f,
                    contrast = 1.25f,
                    shadowLift = 0.05f,
                    highlightProtect = 0.0f,
                    speedMode = PrintSpeedMode.BALANCED,
                    lineDelayMs = 14
                )
            }
        }
    }
}

data class DiscoveredPrinter(
    val name: String,
    val address: String,
    val rssi: Int,
    val likelyProtocol: ProtocolType
)

sealed class ConnectionState {
    data object Disconnected : ConnectionState()
    data class Connecting(val deviceName: String) : ConnectionState()
    data class Connected(
        val deviceName: String,
        val address: String,
        val detectedProtocol: ProtocolType,
        val mtu: Int,
        val serviceInfo: String
    ) : ConnectionState()
    data class Error(val message: String) : ConnectionState()
}

data class PrintJobProgress(
    val active: Boolean = false,
    val sentBytes: Int = 0,
    val totalBytes: Int = 0,
    val statusText: String = ""
) {
    val fraction: Float
        get() = if (totalBytes <= 0) 0f else (sentBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

data class ProcessedPhotoResult(
    val toneAdjustedBitmap: Bitmap,
    val thermalPreviewBitmap: Bitmap,
    val widthPx: Int,
    val heightPx: Int,
    val monoPixels: ByteArray
)
