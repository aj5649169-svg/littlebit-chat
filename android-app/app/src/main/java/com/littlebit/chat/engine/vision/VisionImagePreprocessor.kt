package com.littlebit.chat.engine.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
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
    /** Wall time of the bounded decode and orientation, in milliseconds. */
    val decodeMs: Long = 0L,
    /** Wall time of the ARGB-to-RGB24 conversion, in milliseconds. */
    val convertMs: Long = 0L,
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

    /** True when the displayed image has its width and height swapped by the orientation. */
    fun swapsAxes(orientation: Int): Boolean = when (orientation) {
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_TRANSVERSE,
        ExifInterface.ORIENTATION_ROTATE_270,
        -> true
        else -> false
    }

    /**
     * The full display transform for all eight EXIF orientations.
     *
     * `Bitmap.createBitmap` with a matrix crops to the transformed bounding box,
     * so the scale/flip combinations below need no manual translation. Flips are
     * applied *after* the rotation (`postScale`), which mirrors in the displayed
     * frame: that is what distinguishes TRANSPOSE (main diagonal) from TRANSVERSE
     * (anti-diagonal).
     */
    private fun orientationMatrix(orientation: Int): Matrix {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        }
        return matrix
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

    /**
     * Source size that, once [orientation] is applied, produces exactly the
     * fitted display size. Pure integer maths, so the scale-before-rotate order
     * is unit-tested without a device.
     */
    fun preRotationSize(
        width: Int,
        height: Int,
        orientation: Int,
        maxEdge: Int = DEFAULT_MAX_EDGE,
    ): Pair<Int, Int> {
        val swap = swapsAxes(orientation)
        val (targetWidth, targetHeight) = fitWithin(
            if (swap) height else width,
            if (swap) width else height,
            maxEdge,
        )
        return if (swap) targetHeight to targetWidth else targetWidth to targetHeight
    }

    /** Rotates, optionally mirrors, and scales to the long-edge cap. */
    fun applyOrientation(bitmap: Bitmap, orientation: Int, maxEdge: Int = DEFAULT_MAX_EDGE): Bitmap {
        // The cap applies to the image as displayed, so the orientation is
        // resolved first and the aspect ratio is fitted afterwards. Scaling
        // before a 90°/270° rotation used to squeeze portrait photos back into
        // their unrotated aspect ratio.
        // T47: scale to the pre-rotation size *before* applying the matrix. The
        // previous order rotated the sampled bitmap first, allocating a second
        // full-size frame (a 4000x3000 capture is 48 MB) before scaling it down;
        // on a memory-tight device that is the difference between a decode and a
        // kill. The matrix still produces exactly the fitted, oriented size.
        val (preWidth, preHeight) = preRotationSize(bitmap.width, bitmap.height, orientation, maxEdge)
        var source = bitmap
        if (source.width != preWidth || source.height != preHeight) {
            source = source.scale(preWidth, preHeight, true)
            if (source !== bitmap) bitmap.recycle()
        }
        val matrix = orientationMatrix(orientation)
        if (matrix.isIdentity) return source
        val result = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (result !== source) source.recycle()
        return result
    }

    /**
     * Per-thread ARGB scratch for [toRgb]. The pixel array is reused across
     * images instead of being allocated per call; its size is bounded by the
     * long-edge cap, so a thread retains at most one capped frame of ints.
     * The RGB output is not pooled: it belongs to the returned [PreparedImage].
     */
    private val pixelScratch = ThreadLocal<IntArray>()

    private fun scratchFor(count: Int): IntArray {
        val current = pixelScratch.get()
        if (current != null && current.size >= count) return current
        return IntArray(count).also { pixelScratch.set(it) }
    }

    /** Converts an ARGB bitmap into packed RGB24 (what `mtmd_bitmap_init` wants). */
    fun toRgb(bitmap: Bitmap): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val count = width * height
        val pixels = scratchFor(count)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val rgb = ByteArray(count * 3)
        var out = 0
        for (index in 0 until count) {
            val pixel = pixels[index]
            rgb[out++] = ((pixel shr 16) and 0xFF).toByte()
            rgb[out++] = ((pixel shr 8) and 0xFF).toByte()
            rgb[out++] = (pixel and 0xFF).toByte()
        }
        return rgb
    }

    /** Decodes [file] for inference and releases the intermediate bitmap. */
    fun prepare(file: File, maxEdge: Int = DEFAULT_MAX_EDGE): PreparedImage {
        val decodeStart = android.os.SystemClock.elapsedRealtime()
        val bitmap = decode(file, maxEdge)
        val decodeMs = android.os.SystemClock.elapsedRealtime() - decodeStart
        return try {
            val convertStart = android.os.SystemClock.elapsedRealtime()
            val rgb = toRgb(bitmap)
            val convertMs = android.os.SystemClock.elapsedRealtime() - convertStart
            PreparedImage(rgb, bitmap.width, bitmap.height, decodeMs, convertMs)
        } finally {
            bitmap.recycle()
        }
    }
}
