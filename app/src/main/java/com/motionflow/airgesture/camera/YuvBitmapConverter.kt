package com.motionflow.airgesture.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.ImageFormat
import android.util.Size
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Low-allocation YUV_420_888 to ARGB converter for CameraX analysis frames.
 * The conversion works directly from plane row/pixel strides. It avoids a JPEG
 * encode/decode round trip, which is useful on mid-range CPUs and small devices.
 */
object YuvBitmapConverter {
    data class ConversionResult(
        val bitmap: Bitmap?,
        val sourceSize: Size,
        val outputSize: Size,
        val rotationDegrees: Int,
        val mirrored: Boolean,
        val error: String? = null
    ) {
        val succeeded: Boolean
            get() = bitmap != null && error == null
    }

    private const val MINIMUM_DIMENSION = 16
    private const val MAXIMUM_PIXELS = 1_500_000L
    private const val LUMA_OFFSET = 16
    private const val CHROMA_OFFSET = 128

    /** Convert one CameraX proxy to upright, front-camera mirrored ARGB pixels. */
    fun convertFrontCameraFrame(
        image: ImageProxy,
        mirror: Boolean = true
    ): ConversionResult {
        val sourceSize = Size(image.width, image.height)
        val rotation = normalizeRotation(image.imageInfo.rotationDegrees)
        if (image.format != ImageFormat.YUV_420_888) {
            return failure(sourceSize, rotation, mirror, "Unsupported camera image format")
        }
        if (!isReasonableSize(image.width, image.height)) {
            return failure(sourceSize, rotation, mirror, "Camera frame dimensions are invalid")
        }
        val planes = image.planes
        if (planes.size < 3) {
            return failure(sourceSize, rotation, mirror, "Camera frame does not contain three YUV planes")
        }

        return try {
            val argb = convertPlanesToArgb(
                yBuffer = planes[0].buffer,
                uBuffer = planes[1].buffer,
                vBuffer = planes[2].buffer,
                width = image.width,
                height = image.height,
                yRowStride = planes[0].rowStride,
                uRowStride = planes[1].rowStride,
                vRowStride = planes[2].rowStride,
                yPixelStride = planes[0].pixelStride,
                uPixelStride = planes[1].pixelStride,
                vPixelStride = planes[2].pixelStride
            )
            val decoded = Bitmap.createBitmap(
                argb,
                image.width,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            val transformed = transformBitmap(decoded, rotation, mirror)
            if (transformed !== decoded) decoded.recycle()
            ConversionResult(
                bitmap = transformed,
                sourceSize = sourceSize,
                outputSize = Size(transformed.width, transformed.height),
                rotationDegrees = rotation,
                mirrored = mirror
            )
        } catch (exception: Exception) {
            failure(sourceSize, rotation, mirror, exception.message ?: "Frame conversion failed")
        }
    }

    private fun convertPlanesToArgb(
        yBuffer: ByteBuffer,
        uBuffer: ByteBuffer,
        vBuffer: ByteBuffer,
        width: Int,
        height: Int,
        yRowStride: Int,
        uRowStride: Int,
        vRowStride: Int,
        yPixelStride: Int,
        uPixelStride: Int,
        vPixelStride: Int
    ): IntArray {
        val output = IntArray(width * height)
        val yPlane = yBuffer.duplicate()
        val uPlane = uBuffer.duplicate()
        val vPlane = vBuffer.duplicate()
        val yBase = yPlane.position()
        val uBase = uPlane.position()
        val vBase = vPlane.position()
        var destination = 0

        for (row in 0 until height) {
            val yRowStart = yBase + row * yRowStride
            val chromaRow = row / 2
            val uRowStart = uBase + chromaRow * uRowStride
            val vRowStart = vBase + chromaRow * vRowStride
            for (column in 0 until width) {
                val yIndex = yRowStart + column * yPixelStride
                val chromaColumn = column / 2
                val uIndex = uRowStart + chromaColumn * uPixelStride
                val vIndex = vRowStart + chromaColumn * vPixelStride
                val y = unsignedByte(safeGet(yPlane, yIndex))
                val u = unsignedByte(safeGet(uPlane, uIndex)) - CHROMA_OFFSET
                val v = unsignedByte(safeGet(vPlane, vIndex)) - CHROMA_OFFSET
                output[destination++] = yuvToArgb(y, u, v)
            }
        }
        return output
    }

    /** BT.601 limited-range conversion used by common Android YUV camera streams. */
    private fun yuvToArgb(yValue: Int, uValue: Int, vValue: Int): Int {
        val y = max(0, yValue - LUMA_OFFSET)
        val red = (298 * y + 409 * vValue + 128) shr 8
        val green = (298 * y - 100 * uValue - 208 * vValue + 128) shr 8
        val blue = (298 * y + 516 * uValue + 128) shr 8
        return 0xFF000000.toInt() or
            (clamp8(red) shl 16) or
            (clamp8(green) shl 8) or
            clamp8(blue)
    }

    private fun clamp8(value: Int): Int {
        return value.coerceIn(0, 255)
    }

    private fun unsignedByte(value: Byte): Int {
        return value.toInt() and 0xFF
    }

    private fun safeGet(buffer: ByteBuffer, index: Int): Byte {
        if (index < 0 || index >= buffer.limit()) {
            throw IndexOutOfBoundsException("YUV plane index $index exceeds${buffer.limit()}")
        }
        return buffer.get(index)
    }

    private fun isReasonableSize(width: Int, height: Int): Boolean {
        if (width < MINIMUM_DIMENSION || height < MINIMUM_DIMENSION) return false
        val pixelCount = width.toLong() * height.toLong()
        return pixelCount in 1L..MAXIMUM_PIXELS
    }

    private fun normalizeRotation(degrees: Int): Int {
        val normalized = ((degrees % 360) + 360) % 360
        return if (normalized == 0 || normalized == 90 || normalized == 180 || normalized == 270) {
            normalized
        } else {
            0
        }
    }

    private fun failure(
        sourceSize: Size,
        rotation: Int,
        mirrored: Boolean,
        message: String
    ): ConversionResult {
        return ConversionResult(
            bitmap = null,
            sourceSize = sourceSize,
            outputSize = Size(0, 0),
            rotationDegrees = rotation,
            mirrored = mirrored,
            error = message
        )
    }

    private fun transformBitmap(
        source: Bitmap,
        rotationDegrees: Int,
        mirror: Boolean
    ): Bitmap {
        if (rotationDegrees == 0 && !mirror) return source
        val matrix = Matrix()
        if (rotationDegrees != 0) matrix.postRotate(rotationDegrees.toFloat())
        if (mirror) matrix.postScale(-1f, 1f)
        return Bitmap.createBitmap(
            source,
            0,
            0,
            source.width,
            source.height,
            matrix,
            true
        )
    }

    /** Release a converted bitmap after inference to avoid retaining camera frames. */
    fun release(bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            bitmap.recycle()
        }
    }

    /** Exposed for diagnostic screens and lightweight instrumentation. */
    fun describeImage(image: ImageProxy): String {
        return buildString {
            append(image.width)
            append('x')
            append(image.height)
            append(" format=")
            append(image.format)
            append(" rotation=")
            append(image.imageInfo.rotationDegrees)
            append(" planes=")
            append(image.planes.size)
        }
    }

    fun expectedArgbBytes(width: Int, height: Int): Int {
        require(width > 0 && height > 0) { "Frame dimensions must be positive" }
        val total = width.toLong() * height.toLong() * 4L
        require(total <= Int.MAX_VALUE) { "Frame is too large" }
        return total.toInt()
    }

    fun isSupportedRotation(rotationDegrees: Int): Boolean {
        return normalizeRotation(rotationDegrees) == rotationDegrees
    }

    fun formatSize(width: Int, height: Int): String {
        return if (width > 0 && height > 0) "${width} ×${height}" else "Unknown"
    }

    fun supportedImageFormat(): Int = ImageFormat.YUV_420_888

    fun isSupportedImage(image: ImageProxy): Boolean {
        return image.format == supportedImageFormat() &&
            isReasonableSize(image.width, image.height) &&
            image.planes.size >= 3
    }

    fun calculatePixels(width: Int, height: Int): Long {
        if (width <= 0 || height <= 0) return 0L
        return width.toLong() * height.toLong()
    }

    fun isWithinMemoryBudget(width: Int, height: Int): Boolean {
        return calculatePixels(width, height) <= MAXIMUM_PIXELS
    }
}
