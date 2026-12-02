package com.littlebit.chat

import com.littlebit.chat.studio.STUDIO_IMAGE_DISPLAY_NAME
import com.littlebit.chat.studio.writePendingStudioImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class StudioImageSaveTest {
    @Test
    fun `gallery insert uses the MediaStore display name column`() {
        assertEquals("_display_name", STUDIO_IMAGE_DISPLAY_NAME)
    }

    @Test
    fun `the pending image is published after writing`() {
        val events = mutableListOf<String>()
        writePendingStudioImage(
            write = { events.add("write") },
            publish = { events.add("publish") },
            delete = { events.add("delete") },
        )
        assertEquals(listOf("write", "publish"), events)
    }

    @Test
    fun `failed writes delete the pending image without publishing`() {
        val events = mutableListOf<String>()
        val failure = IOException("Encoding failed.")
        val result = runCatching {
            writePendingStudioImage(
                write = { throw failure },
                publish = { events.add("publish") },
                delete = { events.add("delete") },
            )
        }

        assertSame(failure, result.exceptionOrNull())
        assertEquals(listOf("delete"), events)
    }

    @Test
    fun `publication failures retain the original error if cleanup also fails`() {
        val failure = IOException("Publish failed.")
        val cleanupFailure = IOException("Delete failed.")
        val result = runCatching {
            writePendingStudioImage(
                write = {},
                publish = { throw failure },
                delete = { throw cleanupFailure },
            )
        }

        assertSame(failure, result.exceptionOrNull())
        assertEquals(listOf(cleanupFailure), failure.suppressed.toList())
    }
}
