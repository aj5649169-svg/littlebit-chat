package com.littlebit.chat

import com.littlebit.chat.data.ChatExport
import com.littlebit.chat.data.ChatMessage
import com.littlebit.chat.data.import.ChatImporter
import com.littlebit.chat.engine.SamplerPresets
import com.littlebit.chat.studio.ImageProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM regressions for Phase 1 v1.3.5–v1.3.9 audit fixes. */
class Phase1AuditRegressionTest {

    @Test
    fun `editing a swiped message updates only the active variant`() {
        val swiped = ChatMessage(role = "assistant", content = "first reply", id = "m1")
            .swipeTo("second reply")
        val edited = swiped.withEditedContent("revised second reply")
        assertEquals(2, edited.variants.size)
        assertEquals("first reply", edited.variants[0].content)
        assertEquals("revised second reply", edited.variants[1].content)
        assertEquals(1, edited.activeVariant)
        assertEquals("revised second reply", edited.visibleContent)
        assertEquals("first reply", edited.content)
    }

    @Test
    fun `editing variant zero updates both variant zero and base content`() {
        val swiped = ChatMessage(role = "assistant", content = "first reply", id = "m1")
            .swipeTo("second reply")
            .withVariantAt(0)
        val edited = swiped.withEditedContent("revised first")
        assertEquals("revised first", edited.content)
        assertEquals("revised first", edited.variants[0].content)
        assertEquals("second reply", edited.variants[1].content)
        assertEquals("revised first", edited.visibleContent)
    }

    @Test
    fun `markdown export uses the active swiped variant`() {
        val swiped = ChatMessage(role = "assistant", content = "draft zero", id = "m1")
            .swipeTo("chosen swipe")
        val md = ChatExport.markdown("Chat", listOf(ChatMessage("user", "hi"), swiped))
        assertTrue(md.contains("chosen swipe"))
        assertFalse(md.contains("draft zero"))
    }

    @Test
    fun `unified importer routes chat json, sillytavern jsonl, and openai exports`() {
        val chatJson = """{"title":"Local","messages":[{"role":"user","content":"hi"},{"role":"assistant","content":"hello"}]}"""
        val jsonResult = ChatImporter.parse(chatJson)
        assertTrue(jsonResult is ChatImporter.Result.Success)
        assertEquals(
            ChatImporter.Format.CHAT_JSON,
            (jsonResult as ChatImporter.Result.Success).detected.format,
        )

        val stJsonl = """{"user_name":"Ravi","character_name":"Elena"}
{"role":"assistant","swipes":["alpha","beta"],"swipe_id":2}"""
        val stResult = ChatImporter.parse(stJsonl)
        assertTrue(stResult is ChatImporter.Result.Success)
        val stDetected = (stResult as ChatImporter.Result.Success).detected
        assertEquals(ChatImporter.Format.SILLYTAVERN_JSONL, stDetected.format)
        assertEquals("beta", stDetected.chats.single().messages.single().visibleContent)

        val openAiJson = """[{"title":"Tree","current_node":"n2","mapping":{"n1":{"id":"n1","parent":null,"message":{"author":{"role":"user"},"content":{"parts":["ping"]}}},"n2":{"id":"n2","parent":"n1","message":{"author":{"role":"assistant"},"content":{"parts":["pong"]}}}}}]"""
        val openAiResult = ChatImporter.parse(openAiJson)
        assertTrue(openAiResult is ChatImporter.Result.Success)
        val openAiDetected = (openAiResult as ChatImporter.Result.Success).detected
        assertEquals(ChatImporter.Format.OPENAI_JSON, openAiDetected.format)
        assertEquals(listOf("ping", "pong"), openAiDetected.chats.single().messages.map { it.content })
    }

    @Test
    fun `sampler presets resolve safely for assistant linking`() {
        assertNotNull(SamplerPresets.byId("default"))
        assertNotNull(SamplerPresets.byId("precise"))
        assertNotNull(SamplerPresets.byId("creative"))
        assertNotNull(SamplerPresets.byId("deterministic"))
        assertNull(SamplerPresets.byId(""))
        assertNull(SamplerPresets.byId("unknown-preset"))
        assertEquals(0.2, SamplerPresets.byId("precise")!!.config.temperature, 1e-6)
    }

    @Test
    fun `image progress tracker fraction increases monotonically across phases`() {
        val tracker = ImageProgress.Tracker()
        tracker.reset()
        val (_, f1) = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 343, 686, 4))
        val (_, f2) = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 686, 686, 4))
        val (_, f3) = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_SAMPLING, 2, 4, 4))
        // Lazy weight callback mid-sampling must never rewind fraction or label.
        val (labelLazy, fLazy) = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_LOADING, 686, 686, 4))
        val (_, f4) = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_VAE, 0, 0, 4))
        val (_, f5) = tracker.update(ImageProgress.Snapshot(ImageProgress.PHASE_DONE, 0, 0, 4))
        assertTrue(f1 in 0.05f..0.3f)
        assertTrue(f2 >= f1)
        assertTrue(f3 > f2)
        assertEquals("Step 2 / 4", labelLazy)
        assertEquals(f3, fLazy, 1e-6f)
        assertTrue(f4 > f3)
        assertEquals(1.0f, f5, 1e-6f)
    }
}
