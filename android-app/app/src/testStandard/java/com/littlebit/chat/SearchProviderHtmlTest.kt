package com.littlebit.chat

import com.littlebit.chat.web.Search
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URI

class SearchProviderHtmlTest {
    @Test
    fun `DuckDuckGo results retain a title and resolved URL while duplicate and empty rows are dropped`() {
        val body = """
            <div class="result">
              <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fnews.example%2Fstory">A headline</a>
              <div class="result__snippet">The <b>reported</b> event.</div>
            </div>
            <div class="result">
              <a class="result__a" href="https://news.example/story">Duplicate</a>
              <div class="result__snippet">A duplicate.</div>
            </div>
            <div class="result">
              <a class="result__a" href="https://example.com/empty">No excerpt</a>
            </div>
        """.trimIndent()

        val result = Search.parseResults(body, URI("https://html.duckduckgo.com/html/"), searx = false).single()
        assertEquals("https://news.example/story", result.url)
        assertEquals("A headline", result.title)
        assertEquals("The reported event.", result.excerpt)
    }
}
