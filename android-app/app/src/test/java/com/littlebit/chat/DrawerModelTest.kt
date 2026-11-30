package com.littlebit.chat

import com.littlebit.chat.ui.DrawerModel
import com.littlebit.chat.ui.DrawerModel.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerModelTest {

    @Test
    fun `workspace is ordered above chats`() {
        assertEquals(listOf("Workspace", "Chats"), DrawerModel.SECTIONS)
    }

    @Test
    fun `primary tools keep the Stitch order`() {
        assertEquals(
            listOf(Tool.MODEL_HUB, Tool.IMAGE_STUDIO, Tool.CHARACTERS, Tool.LOREBOOKS),
            DrawerModel.primaryTools,
        )
    }

    @Test
    fun `more tools are collapsed by default and expand in order`() {
        assertFalse(DrawerModel.tools(moreExpanded = false).contains(Tool.PROMPT_INSPECTOR))
        assertEquals(
            DrawerModel.primaryTools + listOf(Tool.PROMPT_INSPECTOR, Tool.PLUGINS),
            DrawerModel.tools(moreExpanded = true),
        )
    }

    @Test
    fun `chat history reveals more without reordering`() {
        val chats = (1..20).map { "chat-$it" }
        val short = DrawerModel.visibleChats(chats, showAll = false, limit = 12)
        assertEquals(12, short.size)
        assertEquals(chats.take(12), short)
        assertEquals(chats, DrawerModel.visibleChats(chats, showAll = true))
        assertTrue(DrawerModel.visibleChats(chats, showAll = true).size > short.size)
    }
}
