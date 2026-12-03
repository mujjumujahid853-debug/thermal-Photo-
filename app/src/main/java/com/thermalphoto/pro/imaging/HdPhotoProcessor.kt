package com.thermalphoto.pro.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import com.thermalphoto.pro.model.AspectPreset
import com.thermalphoto.pro.model.PhotoDitherMode
import com.thermalphoto.pro.model.PhotoPrintSettings
import com.thermalphoto.pro.model.ProcessedPhotoResult
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

object HdPhotoProcessor {

    private val BAYER_8X8 = arrayOf(
        intArrayOf(0, 32, 8, 40, 2, 34, 10, 42),
        intArrayOf(48, 16, 56, 24, 50, 18, 58, 26),
        intArrayOf(12, 44, 4, 36, 14, 46, 6, 38),
        intArrayOf(60, 28, 52, 20, 62, 30, 54, 22),
        intArrayOf(3, 35, 11, 43, 1, 33, 9, 41),
        intArrayOf(51, 19, 59, 27, 49, 17, 57, 25),
        intArrayOf(15, 47, 7, 39, 13, 45, 5, 37),
        intArrayOf(63, 31, 55, 23, 61, 29, 53, 21)
    )

    fun decodeWithExif(context: Context, uri: Uri): Bitmap? {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sample = 1
        while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 2400) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return raw
        }
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (upright !== raw) raw.recycle()
        return upright
    }

    fun process(source: Bitmap, settings: PhotoPrintSettings): ProcessedPhotoResult {
        val oriented = applyOrientation(source, settings)
        val cropped = applyAspectCrop(oriented, settings.aspectPreset)
        if (oriented !== source && oriented !== cropped) oriented.recycle()

        val paperW = settings.paperWidth.widthPx
        val sidePad = if (settings.polaroidFrame) 16 else 0
        val targetInnerW = (paperW - sidePad * 2).coerceAtLeast(64)

        val scaled = progressiveDownscale(cropped, targetInnerW)
        if (cropped !== source && cropped !== scaled) cropped.recycle()

        val w = scaled.width
        val h = scaled.height
        val argb = IntArray(w * h)
        scaled.getPixels(argb, 0, w, 0, 0, w, h)
        if (scaled !== source) scaled.recycle()

        // 1. Grayscale conversion
        var lum = FloatArray(w * h)
        for (i in argb.indices) {
            val c = argb[i]
            val a = ((c ushr 24) and 0xFF) / 255f
            val r = ((c ushr 16) and 0xFF) * a + 255f * (1f - a)
            val g = ((c ushr 8) and 0xFF) * a + 255f * (1f - a)
            val b = (c and 0xFF) * a + 255f * (1f - a)
            var gray = 0.299f * r + 0.587f * g + 0.114f * b
            if (settings.invertColors) gray = 255f - gray
            lum[i] = gray
        }

        // 2. CLAHE local contrast enhancement (brings out textures without blowing highlights)
        if (settings.claheStrength > 0.02f) {
            lum = applyClahe(lum, w, h, settings.claheStrength)
        }

        // 3. Tone curve: shadow lift, highlight protect, thermal dot-gain gamma, contrast, brightness
        val invGamma = 1f / settings.gamma.coerceIn(0.55f, 2.2f)
        for (i in lum.indices) {
            var n = (lum[i] / 255f).coerceIn(0f, 1f)
            // Lift deep shadows smoothly
            if (settings.shadowLift > 0f && n < 0.55f) {
                val weight = (1f - n / 0.55f)
                n += settings.shadowLift * 0.25f * weight * weight
            }
            // Pull near-white highlights gently so facial highlights keep dot texture
            if (settings.highlightProtect > 0f && n > 0.72f) {
                val weight = (n - 0.72f) / 0.28f
                n -= settings.highlightProtect * 0.18f * weight
            }
            n = n.coerceIn(0f, 1f).pow(invGamma)
            var v = n * 255f
            v = ((v - 128f) * settings.contrast + 128f + settings.brightness).coerceIn(0f, 255f)
            lum[i] = v
        }

        // 4. Unsharp mask detail sharpening (compensates for thermal heat spread)
        if (settings.sharpenAmount > 0.02f) {
            lum = applyUnsharpMask(lum, w, h, settings.sharpenAmount)
        }

        // Build enhanced grayscale preview for Before/After comparison
        val tonePixels = IntArray(w * h)
        for (i in lum.indices) {
            val g = lum[i].roundToInt().coerceIn(0, 255)
            tonePixels[i] = Color.rgb(g, g, g)
        }
        val toneBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        toneBitmap.setPixels(tonePixels, 0, w, 0, 0, w, h)

        // 5. High-detail dithering
        val monoInner = when (settings.ditherMode) {
            PhotoDitherMode.SERPENTINE_STUCKI -> ditherStuckiOrJarvis(lum, w, h, isJarvis = false)
            PhotoDitherMode.SERPENTINE_JJN -> ditherStuckiOrJarvis(lum, w, h, isJarvis = true)
            PhotoDitherMode.SERPENTINE_FLOYD -> ditherFloydSerpentine(lum, w, h)
            PhotoDitherMode.ATKINSON -> ditherAtkinson(lum, w, h)
            PhotoDitherMode.BAYER_8X8 -> ditherBayer8x8(lum, w, h)
            PhotoDitherMode.SKETCH_EDGE -> ditherSketch(lum, w, h)
        }

        // 6. Optional Polaroid white frame + caption
        val (outW, outH, finalMono) = if (settings.polaroidFrame) {
            wrapPolaroidFrame(monoInner, w, h, paperW, settings.polaroidCaption)
        } else {
            Triple(w, h, monoInner)
        }

        val previewPixels = IntArray(outW * outH)
        val dotBlack = Color.rgb(18, 20, 24)
        val paperWhite = Color.rgb(253, 251, 246)
        for (i in finalMono.indices) {
            previewPixels[i] = if (finalMono[i].toInt() != 0) dotBlack else paperWhite
        }
        val thermalPreview = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        thermalPreview.setPixels(previewPixels, 0, outW, 0, 0, outW, outH)

        return ProcessedPhotoResult(
            toneAdjustedBitmap = toneBitmap,
            thermalPreviewBitmap = thermalPreview,
            widthPx = outW,
            heightPx = outH,
            monoPixels = finalMono
        )
    }

    /**
     * Generates a 4-strip comparison print using the middle slice of the photo
     * so the user can test Stucki, Jarvis, Floyd, and Atkinson directly on paper.
     */
    fun buildComparisonStrip(source: Bitmap, settings: PhotoPrintSettings): ProcessedPhotoResult {
        val sampleH = (source.height * 0.45f).roundToInt().coerceIn(80, source.height)
        val top = ((source.height - sampleH) / 2).coerceAtLeast(0)
        val slice = Bitmap.createBitmap(source, 0, top, source.width, sampleH)

        val modes = listOf(
            PhotoDitherMode.SERPENTINE_STUCKI,
            PhotoDitherMode.SERPENTINE_JJN,
            PhotoDitherMode.SERPENTINE_FLOYD,
            PhotoDitherMode.ATKINSON
        )

        val parts = modes.map { mode ->
            val res = process(
                slice,
                settings.copy(ditherMode = mode, polaroidFrame = false, aspectPreset = AspectPreset.ORIGINAL)
            )
            mode.label to res
        }
        slice.recycle()

        val width = settings.paperWidth.widthPx
        val labelH = 34
        val totalH = parts.sumOf { labelH + it.second.heightPx + 8 }
        val monoOut = ByteArray(width * totalH)
        val bmp = Bitmap.createBitmap(width, totalH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        var y = 0
        for ((label, part) in parts) {
            val headerBmp = Bitmap.createBitmap(width, labelH, Bitmap.Config.ARGB_8888)
            val hc = Canvas(headerBmp)
            hc.drawColor(Color.WHITE)
            hc.drawText("MODE: $label (Heat ${settings.darknessPercent}%)", 8f, 24f, paint)
            val headerPixels = IntArray(width * labelH)
            headerBmp.getPixels(headerPixels, 0, width, 0, 0, width, labelH)
            headerBmp.recycle()

            for (hy in 0 until labelH) {
                for (hx in 0 until width) {
                    val c = headerPixels[hy * width + hx]
                    val gray = Color.red(c)
                    monoOut[(y + hy) * width + hx] = if (gray < 140) 1 else 0
                }
            }
            y += labelH
            System.arraycopy(part.monoPixels, 0, monoOut, y * width, part.monoPixels.size)
            y += part.heightPx + 8
        }

        val dotBlack = Color.rgb(18, 20, 24)
        val paperWhite = Color.rgb(253, 251, 246)
        val previewPixels = IntArray(width * totalH) { i ->
            if (monoOut[i].toInt() != 0) dotBlack else paperWhite
        }
        bmp.setPixels(previewPixels, 0, width, 0, 0, width, totalH)

        return ProcessedPhotoResult(
            toneAdjustedBitmap = bmp.copy(Bitmap.Config.ARGB_8888, false),
            thermalPreviewBitmap = bmp,
            widthPx = width,
            heightPx = totalH,
            monoPixels = monoOut
        )
    }

    private fun applyOrientation(src: Bitmap, settings: PhotoPrintSettings): Bitmap {
        val autoRot = if (settings.autoRotateLandscape && src.width > src.height) 90 else 0
        val rot = ((settings.rotationDeg + autoRot) % 360 + 360) % 360
        if (rot == 0 && !settings.mirrorHorizontal) return src
        val matrix = Matrix().apply {
            if (rot != 0) postRotate(rot.toFloat())
            if (settings.mirrorHorizontal) postScale(-1f, 1f)
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun applyAspectCrop(src: Bitmap, aspect: AspectPreset): Bitmap {
        val targetRatio = aspect.ratio ?: return src
        val srcRatio = src.width.toFloat() / src.height.toFloat()
        return if (srcRatio > targetRatio) {
            val newW = (src.height * targetRatio).roundToInt().coerceIn(1, src.width)
            val left = (src.width - newW) / 2
            Bitmap.createBitmap(src, left, 0, newW, src.height)
        } else {
            val newH = (src.width / targetRatio).roundToInt().coerceIn(1, src.height)
            val top = (src.height - newH) / 2
            Bitmap.createBitmap(src, 0, top, src.width, newH)
        }
    }

    private fun progressiveDownscale(src: Bitmap, targetWidth: Int): Bitmap {
        var cur = src
        while (cur.width > targetWidth * 2) {
            val nextW = (cur.width / 2).coerceAtLeast(targetWidth)
            val nextH = ((cur.height.toFloat() * nextW) / cur.width).roundToInt().coerceAtLeast(1)
            val next = Bitmap.createScaledBitmap(cur, nextW, nextH, true)
            if (cur !== src) cur.recycle()
            cur = next
        }
        if (cur.width != targetWidth) {
            val targetH = ((cur.height.toFloat() * targetWidth) / cur.width).roundToInt().coerceAtLeast(1)
            val finalBmp = Bitmap.createScaledBitmap(cur, targetWidth, targetH, true)
            if (cur !== src) cur.recycle()
            return finalBmp
        }
        return cur
    }

    private fun applyClahe(lum: FloatArray, w: Int, h: Int, strength: Float): FloatArray {
        val tilesX = 6
        val tilesY = (6 * h / w.coerceAtLeast(1)).coerceIn(4, 16)
        val cdfs = Array(tilesY) { Array(tilesX) { FloatArray(256) } }

        for (ty in 0 until tilesY) {
            val y0 = (ty * h) / tilesY
            val y1 = ((ty + 1) * h) / tilesY
            for (tx in 0 until tilesX) {
                val x0 = (tx * w) / tilesX
                val x1 = ((tx + 1) * w) / tilesX
                val hist = IntArray(256)
                var count = 0
                for (y in y0 until y1) {
                    val row = y * w
                    for (x in x0 until x1) {
                        val bin = lum[row + x].roundToInt().coerceIn(0, 255)
                        hist[bin]++
                        count++
                    }
                }
                if (count == 0) continue
                val clipLimit = ((count / 256f) * (1.2f + (1f - strength) * 3.5f + strength * 2.5f))
                    .roundToInt().coerceAtLeast(1)
                var excess = 0
                for (b in 0 until 256) {
                    if (hist[b] > clipLimit) {
                        excess += hist[b] - clipLimit
                        hist[b] = clipLimit
                    }
                }
                val redist = excess / 256
                val rem = excess % 256
                for (b in 0 until 256) {
                    hist[b] += redist + if (b < rem) 1 else 0
                }
                var running = 0
                val cdf = cdfs[ty][tx]
                for (b in 0 until 256) {
                    running += hist[b]
                    cdf[b] = (running.toFloat() / count.toFloat()) * 255f
                }
            }
        }

        val out = FloatArray(lum.size)
        val tileW = w.toFloat() / tilesX
        val tileH = h.toFloat() / tilesY
        for (y in 0 until h) {
            val fy = (y / tileH) - 0.5f
            val ty0 = fy.toInt().coerceIn(0, tilesY - 1)
            val ty1 = (ty0 + 1).coerceIn(0, tilesY - 1)
            val wy = (fy - ty0).coerceIn(0f, 1f)
            val row = y * w
            for (x in 0 until w) {
                val fx = (x / tileW) - 0.5f
                val tx0 = fx.toInt().coerceIn(0, tilesX - 1)
                val tx1 = (tx0 + 1).coerceIn(0, tilesX - 1)
                val wx = (fx - tx0).coerceIn(0f, 1f)

                val orig = lum[row + x]
                val bin = orig.roundToInt().coerceIn(0, 255)
                val v00 = cdfs[ty0][tx0][bin]
                val v10 = cdfs[ty0][tx1][bin]
                val v01 = cdfs[ty1][tx0][bin]
                val v11 = cdfs[ty1][tx1][bin]
                val top = v00 * (1f - wx) + v10 * wx
                val bot = v01 * (1f - wx) + v11 * wx
                val equalized = top * (1f - wy) + bot * wy
                out[row + x] = orig * (1f - strength) + equalized * strength
            }
        }
        return out
    }

    private fun applyUnsharpMask(lum: FloatArray, w: Int, h: Int, amount: Float): FloatArray {
        val temp = FloatArray(lum.size)
        val blur = FloatArray(lum.size)

        // Horizontal 5-tap Gaussian [1, 4, 6, 4, 1] / 16
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val m2 = lum[row + (x - 2).coerceIn(0, w - 1)]
                val m1 = lum[row + (x - 1).coerceIn(0, w - 1)]
                val c = lum[row + x]
                val p1 = lum[row + (x + 1).coerceIn(0, w - 1)]
                val p2 = lum[row + (x + 2).coerceIn(0, w - 1)]
                temp[row + x] = (m2 + 4f * m1 + 6f * c + 4f * p1 + p2) / 16f
            }
        }
        // Vertical 5-tap Gaussian
        for (y in 0 until h) {
            val rM2 = (y - 2).coerceIn(0, h - 1) * w
            val rM1 = (y - 1).coerceIn(0, h - 1) * w
            val rC = y * w
            val rP1 = (y + 1).coerceIn(0, h - 1) * w
            val rP2 = (y + 2).coerceIn(0, h - 1) * w
            for (x in 0 until w) {
                blur[rC + x] = (temp[rM2 + x] + 4f * temp[rM1 + x] + 6f * temp[rC + x] +
                    4f * temp[rP1 + x] + temp[rP2 + x]) / 16f
            }
        }

        val out = FloatArray(lum.size)
        for (i in lum.indices) {
            out[i] = (lum[i] + amount * (lum[i] - blur[i])).coerceIn(0f, 255f)
        }
        return out
    }

    private fun ditherStuckiOrJarvis(
        lum: FloatArray,
        w: Int,
        h: Int,
        isJarvis: Boolean
    ): ByteArray {
        val work = lum.copyOf()
        val out = ByteArray(work.size)
        val div = if (isJarvis) 48f else 42f

        for (y in 0 until h) {
            val leftToRight = (y and 1) == 0
            val startX = if (leftToRight) 0 else w - 1
            val endX = if (leftToRight) w else -1
            val step = if (leftToRight) 1 else -1

            var x = startX
            while (x != endX) {
                val idx = y * w + x
                val old = work[idx]
                val isBlack = old < 127.5f
                out[idx] = if (isBlack) 1 else 0
                val err = (old - if (isBlack) 0f else 255f) / div

                val d1 = x + step
                val d2 = x + step * 2
                val b1 = x - step
                val b2 = x - step * 2

                if (isJarvis) {
                    if (d1 in 0 until w) work[y * w + d1] += err * 7f
                    if (d2 in 0 until w) work[y * w + d2] += err * 5f
                    if (y + 1 < h) {
                        val r1 = (y + 1) * w
                        if (b2 in 0 until w) work[r1 + b2] += err * 3f
                        if (b1 in 0 until w) work[r1 + b1] += err * 5f
                        work[r1 + x] += err * 7f
                        if (d1 in 0 until w) work[r1 + d1] += err * 5f
                        if (d2 in 0 until w) work[r1 + d2] += err * 3f
                    }
                    if (y + 2 < h) {
                        val r2 = (y + 2) * w
                        if (b2 in 0 until w) work[r2 + b2] += err * 1f
                        if (b1 in 0 until w) work[r2 + b1] += err * 3f
                        work[r2 + x] += err * 5f
                        if (d1 in 0 until w) work[r2 + d1] += err * 3f
                        if (d2 in 0 until w) work[r2 + d2] += err * 1f
                    }
                } else {
                    if (d1 in 0 until w) work[y * w + d1] += err * 8f
                    if (d2 in 0 until w) work[y * w + d2] += err * 4f
                    if (y + 1 < h) {
                        val r1 = (y + 1) * w
                        if (b2 in 0 until w) work[r1 + b2] += err * 2f
                        if (b1 in 0 until w) work[r1 + b1] += err * 4f
                        work[r1 + x] += err * 8f
                        if (d1 in 0 until w) work[r1 + d1] += err * 4f
                        if (d2 in 0 until w) work[r1 + d2] += err * 2f
                    }
                    if (y + 2 < h) {
                        val r2 = (y + 2) * w
                        if (b2 in 0 until w) work[r2 + b2] += err * 1f
                        if (b1 in 0 until w) work[r2 + b1] += err * 2f
                        work[r2 + x] += err * 4f
                        if (d1 in 0 until w) work[r2 + d1] += err * 2f
                        if (d2 in 0 until w) work[r2 + d2] += err * 1f
                    }
                }
                x += step
            }
        }
        return out
    }

    private fun ditherFloydSerpentine(lum: FloatArray, w: Int, h: Int): ByteArray {
        val work = lum.copyOf()
        val out = ByteArray(work.size)
        for (y in 0 until h) {
            val leftToRight = (y and 1) == 0
            val step = if (leftToRight) 1 else -1
            var x = if (leftToRight) 0 else w - 1
            val endX = if (leftToRight) w else -1
            while (x != endX) {
                val idx = y * w + x
                val old = work[idx]
                val isBlack = old < 127.5f
                out[idx] = if (isBlack) 1 else 0
                val err = (old - if (isBlack) 0f else 255f) / 16f

                val fwd = x + step
                val back = x - step
                if (fwd in 0 until w) work[y * w + fwd] += err * 7f
                if (y + 1 < h) {
                    val next = (y + 1) * w
                    if (back in 0 until w) work[next + back] += err * 3f
                    work[next + x] += err * 5f
                    if (fwd in 0 until w) work[next + fwd] += err * 1f
                }
                x += step
            }
        }
        return out
    }

    private fun ditherAtkinson(lum: FloatArray, w: Int, h: Int): ByteArray {
        val work = lum.copyOf()
        val out = ByteArray(work.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val old = work[idx]
                val isBlack = old < 127.5f
                out[idx] = if (isBlack) 1 else 0
                val e = (old - if (isBlack) 0f else 255f) / 8f
                if (x + 1 < w) work[idx + 1] += e
                if (x + 2 < w) work[idx + 2] += e
                if (y + 1 < h) {
                    val next = idx + w
                    if (x - 1 >= 0) work[next - 1] += e
                    work[next] += e
                    if (x + 1 < w) work[next + 1] += e
                }
                if (y + 2 < h) work[idx + w * 2] += e
            }
        }
        return out
    }

    private fun ditherBayer8x8(lum: FloatArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(lum.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val threshold = (BAYER_8X8[y and 7][x and 7] + 0.5f) * 4f
                out[row + x] = if (lum[row + x] < threshold) 1 else 0
            }
        }
        return out
    }

    private fun ditherSketch(lum: FloatArray, w: Int, h: Int): ByteArray {
        val edged = lum.copyOf()
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val tl = lum[(y - 1) * w + (x - 1)]
                val tc = lum[(y - 1) * w + x]
                val tr = lum[(y - 1) * w + (x + 1)]
                val ml = lum[y * w + (x - 1)]
                val mr = lum[y * w + (x + 1)]
                val bl = lum[(y + 1) * w + (x - 1)]
                val bc = lum[(y + 1) * w + x]
                val br = lum[(y + 1) * w + (x + 1)]

                val gx = -tl + tr - 2f * ml + 2f * mr - bl + br
                val gy = -tl - 2f * tc - tr + bl + 2f * bc + br
                val mag = sqrt(gx * gx + gy * gy).coerceAtMost(255f)
                edged[y * w + x] = (lum[y * w + x] * 0.68f + 255f * 0.32f - mag * 0.90f).coerceIn(0f, 255f)
            }
        }
        return ditherAtkinson(edged, w, h)
    }

    private fun wrapPolaroidFrame(
        innerMono: ByteArray,
        innerW: Int,
        innerH: Int,
        paperW: Int,
        caption: String
    ): Triple<Int, Int, ByteArray> {
        val topPad = 16
        val bottomPad = if (caption.isBlank()) 44 else 68
        val outH = (topPad + innerH + bottomPad).coerceAtMost(9000)
        val out = ByteArray(paperW * outH)
        val leftPad = ((paperW - innerW) / 2).coerceAtLeast(0)

        // Draw crisp thin 1px border around photo area
        for (y in 0 until innerH) {
            val destRow = (topPad + y) * paperW
            System.arraycopy(innerMono, y * innerW, out, destRow + leftPad, minOf(innerW, paperW - leftPad))
        }
        for (x in (leftPad - 1).coerceAtLeast(0) until minOf(paperW, leftPad + innerW + 1)) {
            out[(topPad - 1).coerceAtLeast(0) * paperW + x] = 1
            out[minOf(outH - 1, topPad + innerH) * paperW + x] = 1
        }
        for (y in (topPad - 1).coerceAtLeast(0) until minOf(outH, topPad + innerH + 1)) {
            if (leftPad - 1 >= 0) out[y * paperW + leftPad - 1] = 1
            if (leftPad + innerW < paperW) out[y * paperW + leftPad + innerW] = 1
        }

        if (caption.isNotBlank()) {
            val capBmp = Bitmap.createBitmap(paperW, bottomPad, Bitmap.Config.ARGB_8888)
            val c = Canvas(capBmp)
            c.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 26f
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                textAlign = Paint.Align.CENTER
            }
            c.drawText(caption.trim(), paperW / 2f, bottomPad * 0.62f, paint)
            val pixels = IntArray(paperW * bottomPad)
            capBmp.getPixels(pixels, 0, paperW, 0, 0, paperW, bottomPad)
            capBmp.recycle()

            val baseRow = topPad + innerH
            for (y in 0 until bottomPad) {
                if (baseRow + y >= outH) break
                for (x in 0 until paperW) {
                    if (Color.red(pixels[y * paperW + x]) < 150) {
                        out[(baseRow + y) * paperW + x] = 1
                    }
                }
            }
        }
        return Triple(paperW, outH, out)
    }
}
