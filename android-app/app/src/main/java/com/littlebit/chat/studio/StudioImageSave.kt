package com.littlebit.chat.studio

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi

internal const val STUDIO_IMAGE_DISPLAY_NAME = MediaStore.Images.Media.DISPLAY_NAME

@RequiresApi(Build.VERSION_CODES.Q)
internal fun saveStudioImage(resolver: ContentResolver, image: Bitmap) {
    val values = ContentValues().apply {
        put(STUDIO_IMAGE_DISPLAY_NAME, "LittleBit-${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
        "Photos could not create the image."
    }
    writePendingStudioImage(
        write = {
            checkNotNull(resolver.openOutputStream(uri)) { "Photos could not open the image for writing." }.use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) { "The image could not be encoded as PNG." }
            }
        },
        publish = {
            val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            check(resolver.update(uri, ready, null, null) > 0) { "Photos could not publish the saved image." }
        },
        delete = { resolver.delete(uri, null, null) },
    )
}

internal inline fun writePendingStudioImage(write: () -> Unit, publish: () -> Unit, delete: () -> Unit) {
    try {
        write()
        publish()
    } catch (error: Exception) {
        runCatching { delete() }.onFailure { cleanup ->
            if (cleanup !== error) error.addSuppressed(cleanup)
        }
        throw error
    }
}
