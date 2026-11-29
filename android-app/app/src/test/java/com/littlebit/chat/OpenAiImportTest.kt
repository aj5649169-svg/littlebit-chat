package com.littlebit.chat

import com.littlebit.chat.data.import.OpenAiConversations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** OpenAI `conversations.json` import, including the parent-pointer walk. */
class OpenAiImportTest {

    private val export = """
        [
          {
            "title": "Kyoto in April",
            "current_node": "node-3",
            "mapping": {
              "node-1": {
                "parent": null,
                "message": {"author":{"role":"user"},"content":{"parts":["Plan a trip to Kyoto."]}}
              },
              "node-2": {
                "parent": "node-1",
                "message": {"author":{"role":"assistant"},"content":{"parts":["Start with Fushimi Inari."]}}
              },
              "node-3": {
                "parent": "node-2",
                "message": {"author":{"role":"user"},"content":{"parts":["And the weather?"]}}
              }
            }
          }
        ]
    """.trimIndent()

    @Test
    fun `the newest branch is recovered by walking parents`() {
        val result = OpenAiConversations.parse(export)
        assertTrue(result is OpenAiConversations.Result.Success)
        val chats = (result as OpenAiConversations.Result.Success).chats
        assertEquals(1, chats.size)
        assertEquals("Kyoto in April", chats[0].title)
        assertEquals(
            listOf(
                "Plan a trip to Kyoto.",
                "Start with Fushimi Inari.",
                "And the weather?",
            ),
            chats[0].messages.map { it.content },
        )
        assertEquals(listOf("user", "assistant", "user"), chats[0].messages.map { it.role })
    }

    @Test
    fun `an older branch is not included`() {
        val branched = """
            [{"current_node":"b2","mapping":{
              "root":{"parent":null,"message":{"author":{"role":"user"},"content":{"parts":["kept"]}}},
              "a1":{"parent":"root","message":{"author":{"role":"user"},"content":{"parts":["discarded branch"]}}},
              "b1":{"parent":"root","message":{"author":{"role":"assistant"},"content":{"parts":["answer"]}}},
              "b2":{"parent":"b1","message":{"author":{"role":"user"},"content":{"parts":["follow up"]}}}
            }}]
        """.trimIndent()
        val chats = (OpenAiConversations.parse(branched) as OpenAiConversations.Result.Success).chats
        assertEquals(3, chats[0].messages.size)
        assertTrue(chats[0].messages.none { it.content == "discarded branch" })
        assertEquals("follow up", chats[0].messages.last().content)
    }

    @Test
    fun `a cyclic mapping terminates instead of hanging`() {
        val cyclic = """
            [{"current_node":"a","mapping":{
              "a":{"parent":"b","message":{"author":{"role":"user"},"content":{"parts":["question"]}}},
              "b":{"parent":"a","message":{"author":{"role":"assistant"},"content":{"parts":["answer"]}}}
            }}]
        """.trimIndent()
        val chats = (OpenAiConversations.parse(cyclic) as OpenAiConversations.Result.Success).chats
        // Each node is visited once, so the cycle ends cleanly.
        assertEquals(2, chats[0].messages.size)
        // The walk goes backward from `a`, so the answer precedes the question.
        assertEquals("answer", chats[0].messages.first().content)
        assertEquals("question", chats[0].messages.last().content)
    }

    @Test
    fun `a broken parent pointer stops the walk`() {
        val orphan = """
            [{"current_node":"child","mapping":{
              "child":{"parent":"missing","message":{"author":{"role":"user"},"content":{"parts":["only one"]}}}
            }}]
        """.trimIndent()
        val chats = (OpenAiConversations.parse(orphan) as OpenAiConversations.Result.Success).chats
        assertEquals(1, chats[0].messages.size)
    }

    @Test
    fun `blank and junk inputs fail cleanly`() {
        assertTrue(OpenAiConversations.parse("") is OpenAiConversations.Result.Failure)
        assertTrue(OpenAiConversations.parse("42") is OpenAiConversations.Result.Failure)
        assertTrue(OpenAiConversations.parse("""[{"title":"empty"}]""") is OpenAiConversations.Result.Failure)
    }

    @Test
    fun `a single conversation object is accepted`() {
        val single = """
            {"current_node":"n1","mapping":{
              "n1":{"parent":null,"message":{"author":{"role":"user"},"content":{"parts":["hello"]}}}
            }}
        """.trimIndent()
        val chats = (OpenAiConversations.parse(single) as OpenAiConversations.Result.Success).chats
        assertEquals(1, chats.size)
        assertEquals("hello", chats[0].messages[0].content)
        // No explicit title: the first user line becomes the title.
        assertEquals("hello", chats[0].title)
    }
}