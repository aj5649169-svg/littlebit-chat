package com.littlebit.chat.studio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import kotlin.math.roundToInt

internal fun align64(value: Int) = ((value / 64.0).roundToInt() * 64).coerceIn(64, 1024)

/**
 * A picked image/VAE/text-encoder weight. [file] is the app-private staged
 * copy handed to stable-diffusion.cpp; null means "needs staging".
 */
data class Weight(val uri: Uri, val name: String, val bytes: Long, val file: File? = null) {
    val staged: Boolean get() = file != null
}

internal fun validWeight(name: String) = name.substringAfterLast('.').lowercase() in setOf("gguf", "safetensors")

/**
 * Validates a SAF document without ever opening `/proc/self/fd/<N>` by path.
 * Headers are read through `contentResolver.openInputStream(uri)`, and the
 * size comes from the provider metadata (falling back to `statSize` on the
 * descriptor, which does not reopen it by name).
 */
internal fun inspectWeight(resolver: ContentResolver, uri: Uri): Weight {
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }.orEmpty()
    require(name.isNotBlank()) { "Could not read the file name." }
    require(validWeight(name)) {
        "Select GGUF or SafeTensors weights. Pickle checkpoints (.ckpt) are unsupported."
    }
    val reported = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
    } ?: -1L
    val bytes = if (reported > 0L) reported else {
        resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
    }
    require(bytes > 0L) { "The selected file has no readable size." }

    resolver.openInputStream(uri)?.use { raw ->
        val input = BufferedInputStream(raw, 64 * 1024)
        if (name.endsWith(".gguf", true)) {
            require(readIntLe(input) == 0x46554747) { "Invalid GGUF header" }
            require(readIntLe(input) in 2..3) { "Unsupported GGUF version" }
        } else {
            val headerLength = readLongLe(input)
            require(headerLength in 2L..minOf(100_000_000L, bytes - 8L)) { "Invalid SafeTensors header" }
            require(input.read() == '{'.code) { "Invalid SafeTensors header" }
        }
    } ?: error("The selected file could not be opened.")
    return Weight(uri, name, bytes)
}

private fun readByte(input: InputStream): Int {
    val value = input.read()
    require(value >= 0) { "Unexpected end of file" }
    return value
}

private fun readIntLe(input: InputStream): Int {
    var value = 0
    for (i in 0 until 4) value = value or (readByte(input) shl (8 * i))
    return value
}

private fun readLongLe(input: InputStream): Long {
    var value = 0L
    for (i in 0 until 8) value = value or (readByte(input).toLong() shl (8 * i))
    return value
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
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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
 * Renders from staged absolute paths. stable-diffusion.cpp opens weights with
 * std::ifstream, which cannot read `/proc/self/fd/<N>` on Android 11–16 FUSE, so
 * Image Studio never passes descriptor paths here.
 */
internal fun generate(
    modelPaths: List<String?>,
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
    taesdPath: String? = null,
): Bitmap {
    val files = Array(4) { "" }
    for (i in 0 until minOf(4, modelPaths.size)) modelPaths[i]?.let { files[i] = it }
    val qwen = files[1].isNotEmpty()
    require(files[0].isNotEmpty()) { "Stage an image model first." }
    require(!qwen || (files[2].isNotEmpty() && (input == null || files[3].isNotEmpty()))) {
        "Qwen Image needs a text encoder, a VAE and (for photo edits) a vision projector."
    }
    val painted = if (!qwen && input != null) {
        mask(width, height, strokes).also { bytes -> require(bytes.any { it != 0.toByte() }) { "Paint the area to edit." } }
    } else {
        null
    }
    // Only the working-size RGBA pixels are materialised before the native call.
    val inputPixels = input?.let { source ->
        val resized = try {
            Bitmap.createScaledBitmap(source, width, height, true)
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
        files,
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
        taesdPath,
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
