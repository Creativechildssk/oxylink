package com.precious.app.processing

import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import kotlin.math.max

object FrameAverages {
    /** Returns average R,G,B sampled sparsely, or null if format unsupported. */
    fun rgbMean(image: ImageProxy): RgbMean? {
        if (image.format != ImageFormat.YUV_420_888) return null
        val planes = image.planes
        if (planes.size < 3) return null

        val yBuf = planes[0].buffer
        val uBuf = planes[1].buffer
        val vBuf = planes[2].buffer

        val yRowStride = planes[0].rowStride
        val yPixelStride = planes[0].pixelStride
        val uRowStride = planes[1].rowStride
        val uPixelStride = planes[1].pixelStride
        val vRowStride = planes[2].rowStride
        val vPixelStride = planes[2].pixelStride

        val width = image.width
        val height = image.height
        val stepX = max(1, width / 64)
        val stepY = max(1, height / 64)

        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var count = 0

        for (y in 0 until height step stepY) {
            val yIndexBase = y * yRowStride
            val uvRow = y / 2
            val uIndexBase = uvRow * uRowStride
            val vIndexBase = uvRow * vRowStride
            for (x in 0 until width step stepX) {
                val yIndex = yIndexBase + x * yPixelStride
                val uvCol = x / 2
                val uIndex = uIndexBase + uvCol * uPixelStride
                val vIndex = vIndexBase + uvCol * vPixelStride

                val yVal = yBuf.getSafe(yIndex)
                val uVal = uBuf.getSafe(uIndex) - 128
                val vVal = vBuf.getSafe(vIndex) - 128

                val r = (yVal + 1.402 * vVal).coerceIn(0.0, 255.0)
                val g = (yVal - 0.344136 * uVal - 0.714136 * vVal).coerceIn(0.0, 255.0)
                val b = (yVal + 1.772 * uVal).coerceIn(0.0, 255.0)

                rSum += r; gSum += g; bSum += b; count++
            }
        }
        if (count == 0) return null
        return RgbMean(rSum / count, gSum / count, bSum / count)
    }
}

internal fun java.nio.ByteBuffer.getSafe(index: Int): Int {
    return if (index in 0 until limit()) (get(index).toInt() and 0xFF) else 0
}