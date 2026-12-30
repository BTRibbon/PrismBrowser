package app.simplifymy.browser.core.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaTextTranslatorTest {

    @Test
    fun parsesGeminiInteractionsV1StructuredJson() {
        val raw = """
            {
              "id": "v1_abc",
              "model": "gemini-3.5-flash-lite",
              "status": "completed",
              "steps": [
                {
                  "type": "model_output",
                  "content": [
                    {
                      "type": "text",
                      "text": "{\"translations\":[{\"id\":0,\"text\":\"Đợi đã! Mình đến ngay!\"},{\"id\":1,\"text\":\"Thình thịch…\"}]}"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = MangaTextTranslator.parseGeminiResponseJson(raw)
        assertEquals(2, parsed.size)
        assertEquals("Đợi đã! Mình đến ngay!", parsed[0])
        assertEquals("Thình thịch…", parsed[1])
    }

    @Test
    fun parsesFenceWrappedJsonAndHandlesMalformedInput() {
        val fenced = """
            {
              "steps": [
                {
                  "type": "model_output",
                  "content": [
                    {
                      "type": "text",
                      "text": "```json\n{\"translations\":[{\"id\":2,\"text\":\"RẦM!\"}]}\n```"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = MangaTextTranslator.parseGeminiResponseJson(fenced)
        assertEquals("RẦM!", parsed[2])
        assertTrue(MangaTextTranslator.parseGeminiResponseJson("not json").isEmpty())
    }

    @Test
    fun parsesOpenAiCompatibleChatCompletionsResponse() {
        val raw = """
            {
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "```json\n{\"translations\":[{\"id\":0,\"text\":\"Đợi đã! Mình đến ngay!\"},{\"id\":1,\"text\":\"Thình thịch…\"}]}\n```"
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = MangaTextTranslator.parseOpenAiCompatibleResponseJson(raw)
        assertEquals(2, parsed.size)
        assertEquals("Đợi đã! Mình đến ngay!", parsed[0])
        assertEquals("Thình thịch…", parsed[1])
        assertTrue(MangaTextTranslator.parseOpenAiCompatibleResponseJson("{}").isEmpty())
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            MangaTextTranslator.resolveChatCompletionsUrl("http://127.0.0.1:11434"),
        )
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            MangaTextTranslator.resolveChatCompletionsUrl("http://127.0.0.1:11434/v1/"),
        )
    }
}
