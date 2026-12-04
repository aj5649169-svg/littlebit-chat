package com.littlebit.chat.studio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.BufferedInputStream
import java.io.File
import kotlin.math.roundToInt

internal fun align64(value: Int) = ((value / 64.0).roundToInt() * 64).coerceIn(64, 1024)

/**
 * A picked image asset. For a bundled MNN image model [file] is the staged
 * bundle directory; for a photo it stays null.
 */
data class Weight(val uri: Uri, val name: String, val bytes: Long, val file: File? = null) {
    val staged: Boolean get() = file != null
}

/** True for an importable MNN bundle archive. */
internal fun validBundleArchive(name: String) = name.endsWith(".zip", ignoreCase = true)

/**
 * Validates a picked ZIP bundle through the provider stream. The ZIP central
 * directory is not trusted here; [ImageModelStaging.stageZip] performs the
 * traversal/size checks while extracting.
 */
internal fun inspectBundleArchive(resolver: ContentResolver, uri: Uri): Weight {
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }.orEmpty()
    require(name.isNotBlank()) { "Could not read the file name." }
    require(validBundleArchive(name)) { "Select a ZIP of an MNN Stable Diffusion 1.5 bundle." }
    val reported = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
    } ?: -1L
    val bytes = if (reported > 0L) reported else {
        resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
    }
    require(bytes > 0L) { "The selected ZIP has no readable size." }
    resolver.openInputStream(uri)?.use { raw ->
        val input = BufferedInputStream(raw, 64 * 1024)
        val magic = ByteArray(4)
        require(input.read(magic) == 4) { "Invalid ZIP archive." }
        val valid = magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte() &&
            ((magic[2] == 3.toByte() && magic[3] == 4.toByte()) || (magic[2] == 5.toByte() && magic[3] == 6.toByte()))
        require(valid) { "That file is not a ZIP archive." }
    } ?: error("The selected ZIP could not be opened.")
    return Weight(uri, name, bytes)
}

data class Dab(val x: Float, val y: Float, val radius: Float)

/**
 * An allocation failure the UI can render.
 *
 * A full-resolution mask, a 2048 px photo decode and the composited result all
 * live at once on a phone, so an uncaught `OutOfMemoryError` used to kill the
 * whole process from Image Studio (STAB-03). It is rethrown as an ordinary
 * exception with a readable message, which `renderImage` already shows inline.
 */
private fun outOfMemory(stage: String, error: OutOfMemoryError): IllegalStateException =
    IllegalStateException(
        "Not enough free memory to $stage. Close other apps or pick a smaller photo, then try again.",
        error,
    )

internal fun mask(width: Int, height: Int, strokes: List<List<Dab>>): ByteArray {
    val bitmap = try {
        createBitmap(width, height, Bitmap.Config.ARGB_8888)
    } catch (e: OutOfMemoryError) {
        throw outOfMemory("paint the mask", e)
    }
    try {
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            strokeCap = android.graphics.Paint.Cap.ROUND
            style = android.graphics.Paint.Style.STROKE
        }
        for (stroke in strokes) {
            for ((i, dab) in stroke.withIndex()) {
                paint.strokeWidth = 2 * dab.radius * width
                canvas.drawCircle(dab.x * width, dab.y * height, dab.radius * width, paint)
                if (i > 0) {
                    canvas.drawLine(stroke[i - 1].x * width, stroke[i - 1].y * height, dab.x * width, dab.y * height, paint)
                }
            }
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return ByteArray(pixels.size) { (pixels[it] ushr 24).toByte() }
    } catch (e: OutOfMemoryError) {
        throw outOfMemory("paint the mask", e)
    } finally {
        bitmap.recycle()
    }
}

internal fun photo(resolver: ContentResolver, uri: Uri): Bitmap {
    try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        require(opts.outWidth > 0 && opts.outHeight > 0) { "Cannot read this photo" }
        opts.inSampleSize = 1
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2048) opts.inSampleSize *= 2
        opts.inJustDecodeBounds = false
        return requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) })
    } catch (e: OutOfMemoryError) {
        throw outOfMemory("load this photo", e)
    }
}

/**
 * Renders from a staged MNN bundle directory. The native engine opens model
 * files with `std::ifstream`, which cannot read `/proc/self/fd/<N>` on Android
 * 11–16 FUSE, so Image Studio never passes descriptor paths here.
 */
internal fun generateBundle(
    bundleDir: File,
    input: Bitmap?,
    strokes: List<List<Dab>>,
    text: String,
    negative: String,
    width: Int,
    height: Int,
    steps: Int,
    strength: Float,
    seed: Long,
    turbo: Boolean = false,
): Bitmap {
    require(bundleDir.isDirectory) { "Stage an MNN image bundle first." }
    val painted = if (input != null) {
        mask(width, height, strokes).also { bytes ->
            require(bytes.any { it != 0.toByte() }) { "Paint the area to edit." }
        }
    } else {
        null
    }
    // Only the working-size RGBA pixels are materialised before the native call.
    val inputPixels = input?.let { source ->
        val resized = try {
            source.scale(width, height, true)
        } catch (e: OutOfMemoryError) {
            throw outOfMemory("scale this photo", e)
        }
        try {
            IntArray(width * height).also { array ->
                resized.getPixels(array, 0, width, 0, 0, width, height)
            }
        } catch (e: OutOfMemoryError) {
            throw outOfMemory("scale this photo", e)
        } finally {
            if (resized !== source) resized.recycle()
        }
    }
    val rgb = inputPixels?.let { pixels ->
        try {
            ByteArray(pixels.size * 3) { i -> (pixels[i / 3] ushr (16 - 8 * (i % 3))).toByte() }
        } catch (e: OutOfMemoryError) {
            throw outOfMemory("prepare this photo", e)
        }
    }
    val out = SdNative.render(
        arrayOf(bundleDir.absolutePath, "", "", ""),
        text,
        negative,
        width,
        height,
        steps,
        strength,
        seed,
        turbo,
        rgb,
        painted,
    )
    // IMG-03: the generated pixels are composited into one bitmap instead of
    // `image.copy()` plus a second `getPixels`/`setPixels` pass over a
    // full-size ARGB layer, which saved two copies of width*height*4 bytes.
    val image = try {
        Bitmap.createBitmap(
            IntArray(width * height) { i ->
                val color = android.graphics.Color.rgb(
                    out[i * 3].toInt() and 255,
                    out[i * 3 + 1].toInt() and 255,
                    out[i * 3 + 2].toInt() and 255,
                )
                if (painted == null) color else (color and 0xffffff) or ((painted[i].toInt() and 255) shl 24)
            },
            width,
            height,
            Bitmap.Config.ARGB_8888,
        )
    } catch (e: OutOfMemoryError) {
        throw outOfMemory("render this image", e)
    }
    if (input == null || painted == null) return image
    // The result keeps the photo's own resolution, so exactly one destination
    // bitmap is required. It is the only full-size copy in this path.
    return try {
        input.copy(Bitmap.Config.ARGB_8888, true).also { destination ->
            android.graphics.Canvas(destination).drawBitmap(
                image,
                null,
                android.graphics.Rect(0, 0, destination.width, destination.height),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
            )
        }
    } catch (e: OutOfMemoryError) {
        throw outOfMemory("compose the edited photo", e)
    } finally {
        image.recycle()
    }
}
