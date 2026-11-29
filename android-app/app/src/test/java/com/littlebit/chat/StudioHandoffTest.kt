package com.littlebit.chat

import com.littlebit.chat.studio.StudioHandoff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Loading a GGUF model must release the Image Studio engine without deleting
 * the staged image weights the user downloaded.
 */
class StudioHandoffTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `an llm load unloads the image engine and keeps the staged weights`() {
        val staged = listOf(temp.newFile("sd15.safetensors"), temp.newFile("vae.safetensors"))
        staged.forEach { it.writeText("weights") }
        var cancelled = 0
        var unloaded = 0

        val kept = StudioHandoff.releaseImageEngine(
            stagedFiles = staged,
            cancelRender = { cancelled++ },
            unloadImageEngine = { unloaded++ },
        )

        assertEquals(1, cancelled)
        assertEquals(1, unloaded)
        assertEquals(staged, kept)
        staged.forEach {
            assertTrue(it.exists())
            assertEquals("weights", it.readText())
        }
    }

    @Test
    fun `the render is cancelled before the context is freed`() {
        val order = mutableListOf<String>()

        StudioHandoff.releaseImageEngine(
            stagedFiles = emptyList(),
            cancelRender = { order.add("cancel") },
            unloadImageEngine = { order.add("unload") },
        )

        assertEquals(listOf("cancel", "unload"), order)
    }
}
