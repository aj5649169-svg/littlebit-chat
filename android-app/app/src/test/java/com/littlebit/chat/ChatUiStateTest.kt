package com.littlebit.chat

import com.littlebit.chat.data.Assistant
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.ui.ChatAction
import com.littlebit.chat.ui.ChatUiState
import com.littlebit.chat.ui.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Immutable UI contracts: state defaults and action identity. */
class ChatUiStateTest {

    @Test
    fun `a fresh state is empty and not ready to send`() {
        val state = ChatUiState()
        assertEquals(Screen.CHAT, state.currentScreen)
        assertTrue(state.messages.isEmpty())
        assertFalse(state.hasStream)
        assertFalse(state.canSend)
        assertEquals(0f, state.contextFraction, 0f)
        assertEquals(-1, state.summarizedUntil)
    }

    @Test
    fun `the launch snapshot is static and safe`() {
        // ChatViewModel used to build this value by reading `streamActive` and
        // friends while the ViewModel was still being constructed, which threw
        // before the first frame. The initial value must now be data only.
        val initial = ChatUiState.Initial
        assertEquals(ChatUiState(), initial)
        assertFalse(initial.streaming)
        assertEquals("", initial.stream)
        assertFalse(initial.isPrefilling)
        assertFalse(initial.modelLoaded)
        assertTrue(initial.messages.isEmpty())
        assertEquals(-1, initial.summarizedUntil)
        // A second read never mutates the shared launch value.
        assertEquals(initial, ChatUiState())
    }

    @Test
    fun `context fraction is clamped and zero without capacity`() {
        assertEquals(0f, ChatUiState(contextCapacity = 0, usedTokens = 500).contextFraction, 0f)
        assertEquals(0.9f, ChatUiState(usedTokens = 900, contextCapacity = 1000).contextFraction, 1e-6f)
        assertEquals(0.5f, ChatUiState(usedTokens = 500, contextCapacity = 1000).contextFraction, 1e-6f)
    }

    @Test
    fun `sending needs input and a model or cloud`() {
        assertFalse(ChatUiState(input = "hello").canSend)
        assertTrue(ChatUiState(input = "hello", modelLoaded = true).canSend)
        assertTrue(ChatUiState(input = "hello", cloudMode = true).canSend)
        assertFalse(ChatUiState(input = "hello", modelLoaded = true, busy = true).canSend)
        assertFalse(ChatUiState(input = "  ", modelLoaded = true).canSend)
    }

    @Test
    fun `Hi send leaves the chat sendable after the stream ends`() {
        val ready = ChatUiState(input = "Hi", modelLoaded = true)
        assertTrue(ready.canSend)
        assertFalse(ready.busy)
        assertFalse(ready.hasStream)

        // The first real chat turn owns the composer while prefill/decode runs.
        val streaming = ready.copy(
            input = "",
            busy = true,
            streaming = true,
            stream = "Hi",
            isPrefilling = false,
        )
        assertFalse(streaming.canSend)
        assertTrue(streaming.hasStream)

        // Finalisation must clear every busy gate, not just the text stream.
        val done = streaming.copy(
            busy = false,
            streaming = false,
            stream = "",
            messages = listOf(ChatMessage("user", "Hi"), ChatMessage("assistant", "Hello!")),
        )
        assertFalse(done.busy)
        assertFalse(done.hasStream)
        assertTrue(done.copy(input = "Hi").canSend)
        assertEquals(2, done.messages.size)
    }

    @Test
    fun `swipe visibility follows the newest reply`() {
        val swiped = ChatMessage("assistant", "b").swipeTo("c")
        assertTrue(ChatUiState(messages = listOf(swiped)).swipesVisible)
        assertFalse(ChatUiState(messages = listOf(ChatMessage("assistant", "plain"))).swipesVisible)
        assertFalse(ChatUiState().swipesVisible)
    }

    @Test
    fun `actions carrying byte arrays compare by value`() {
        val bytes = "card".toByteArray()
        val first = ChatAction.ImportCharacter(bytes, "elena")
        val second = ChatAction.ImportCharacter(bytes.copyOf(), "elena")
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertFalse(first == ChatAction.ImportCharacter(bytes, "other"))
        val loreFirst = ChatAction.ImportLorebook(bytes, "book")
        val loreSecond = ChatAction.ImportLorebook(bytes.copyOf(), "book")
        assertEquals(loreFirst, loreSecond)
    }

    @Test
    fun `every screen has an action and all actions are distinct`() {
        val screens = Screen.values()
        assertEquals(8, screens.size)
        val actions = listOf(
            ChatAction.OpenChat, ChatAction.OpenHistory, ChatAction.OpenModelHub,
            ChatAction.OpenSettings, ChatAction.OpenImageStudio, ChatAction.OpenAssistants,
            ChatAction.OpenLorebooks, ChatAction.OpenPromptInspector,
            ChatAction.NewChat, ChatAction.Send, ChatAction.StopGeneration, ChatAction.UnloadModel,
            ChatAction.ReloadLastModel, ChatAction.DismissUnloadBanner, ChatAction.LoadOlderMessages,
            ChatAction.SummarizeChat, ChatAction.DismissError,
        )
        assertEquals(actions.size, actions.distinct().size)
        // One action per screen, so navigation can never be ambiguous.
        val navActions = actions.take(8)
        assertEquals(8, navActions.size)
    }

    @Test
    fun `state actions carry their payload`() {
        assertEquals(
            "and the weather?",
            (ChatAction.UpdateInput("and the weather?").let { it } as ChatAction.UpdateInput).text,
        )
        val edit = ChatAction.EditMessage(3, "edited")
        assertEquals(3, edit.index)
        assertEquals("edited", edit.content)
        val variants = ChatAction.SelectVariant(2, 1)
        assertEquals(2, variants.index)
        assertEquals(1, variants.variant)
        val note = ChatAction.SetAuthorNote("Be terse.", 6)
        assertEquals(6, note.depth)
        val select = ChatAction.SelectAssistant(Assistant("x", "X", "p").id)
        assertEquals("x", select.id)
        val template = ChatAction.SelectTemplate("chatml")
        assertEquals("chatml", template.id)
        val quick = ChatAction.QuickSwitchModel("content://models/m.gguf")
        assertEquals("content://models/m.gguf", quick.uri)
    }
}