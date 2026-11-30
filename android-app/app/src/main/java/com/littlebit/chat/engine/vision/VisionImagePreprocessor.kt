package com.littlebit.chat.engine.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File

/**
 * RGB24 pixels plus their dimensions: the exact shape `mtmd_bitmap` accepts.
 *
 * libmtmd copies the buffer into its own bitmap during the native call, so the
 * array is only needed for the duration of `generateVision`.
 */
class PreparedImage(
    val rgb: ByteArray,
    val width: Int,
    val height: Int,
) {
    val pixelCount: Int get() = width * height

    init {
        require(width > 0 && height > 0) { "empty image" }
        require(rgb.size == width * height * 3) { "rgb buffer is ${rgb.size} bytes, expected ${width * height * 3}" }
    }
}

/**
 * Bounded decoding for the vision path.
 *
 * The projector runs at 896 px on the long edge in the reference pipeline
 * (`03_VISION_IMPLEMENTATION.md`). Bigger inputs cost memory and visual tokens
 * without adding detail the encoder preserves, so every attachment is decoded
 * with `inSampleSize` first and only then scaled and EXIF-rotated.
 */
object VisionImagePreprocessor {

    /** Long-edge cap handed to the projector. */
    const val DEFAULT_MAX_EDGE = 896

    /** Refuse absurd panoramas before `BitmapFactory` allocates them. */
    const val MAX_SOURCE_PIXELS = 80_000_000L

    /**
     * Power-of-two sample factor so the decoded bitmap is at least
     * [maxEdge] on its long edge; the final exact scale is done afterwards so
     * the ratio never drifts.
     */
    fun inSampleSize(width: Int, height: Int, maxEdge: Int = DEFAULT_MAX_EDGE): Int {
        if (width <= 0 || height <= 0 || maxEdge <= 0) return 1
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxEdge) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    /** The longest edge is capped, the aspect ratio is kept, no edge is 0. */
    fun fitWithin(width: Int, height: Int, maxEdge: Int = DEFAULT_MAX_EDGE): Pair<Int, Int> {
        require(width > 0 && height > 0) { "empty image" }
        val longest = maxOf(width, height)
        if (longest <= maxEdge) return width to height
        val scale = maxEdge.toDouble() / longest
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }

    /** EXIF orientation -> clockwise rotation in degrees. */
    fun rotationDegrees(orientation: Int): Int = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> 90
        else -> 0
    }

    fun isMirrored(orientation: Int): Boolean = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
        ExifInterface.ORIENTATION_FLIP_VERTICAL,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE,
        -> true
        else -> false
    }

    fun readOrientation(file: File): Int = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    /**
     * Decodes [file] bounded to [maxEdge], applies EXIF orientation and returns
     * an ARGB bitmap. Throws [IllegalStateException] with a readable message
     * when the file is not a decodable image.
     */
    fun decode(file: File, maxEdge: Int = DEFAULT_MAX_EDGE): Bitmap {
        require(file.isFile) { "image file is missing" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sourceWidth = bounds.outWidth
        val sourceHeight = bounds.outHeight
        check(sourceWidth > 0 && sourceHeight > 0) { "not a readable image" }
        check(sourceWidth.toLong() * sourceHeight.toLong() <= MAX_SOURCE_PIXELS) {
            "image is ${sourceWidth}x$sourceHeight, larger than the ${MAX_SOURCE_PIXELS / 1_000_000} MP limit"
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = inSampleSize(sourceWidth, sourceHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = BitmapFactory.decodeFile(file.absolutePath, options)
            ?: throw IllegalStateException("not a readable image")
        return applyOrientation(sampled, readOrientation(file), maxEdge)
    }

    /** Rotates, optionally mirrors, and scales to the long-edge cap. */
    fun applyOrientation(bitmap: Bitmap, orientation: Int, maxEdge: Int = DEFAULT_MAX_EDGE): Bitmap {
        val rotation = rotationDegrees(orientation)
        val (targetWidth, targetHeight) = fitWithin(bitmap.width, bitmap.height, maxEdge)
        if (rotation == 0 && !isMirrored(orientation) &&
            targetWidth == bitmap.width && targetHeight == bitmap.height
        ) {
            return bitmap
        }
        val matrix = Matrix()
        if (isMirrored(orientation)) {
            matrix.postScale(-1f, 1f)
            matrix.postTranslate(bitmap.width.toFloat(), 0f)
        }
        if (rotation != 0) matrix.postRotate(rotation.toFloat())
        val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (result !== bitmap) bitmap.recycle()
        if (result.width != targetWidth || result.height != targetHeight) {
            val exact = Bitmap.createScaledBitmap(result, targetWidth, targetHeight, true)
            if (exact !== result) result.recycle()
            return exact
        }
        return result
    }

    /** Converts an ARGB bitmap into packed RGB24 (what `mtmd_bitmap_init` wants). */
    fun toRgb(bitmap: Bitmap): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val rgb = ByteArray(width * height * 3)
        var out = 0
        for (pixel in pixels) {
            rgb[out++] = ((pixel shr 16) and 0xFF).toByte()
            rgb[out++] = ((pixel shr 8) and 0xFF).toByte()
            rgb[out++] = (pixel and 0xFF).toByte()
        }
        return rgb
    }

    /** Decodes [file] for inference and releases the intermediate bitmap. */
    fun prepare(file: File, maxEdge: Int = DEFAULT_MAX_EDGE): PreparedImage {
        val bitmap = decode(file, maxEdge)
        return try {
            PreparedImage(toRgb(bitmap), bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }
}
