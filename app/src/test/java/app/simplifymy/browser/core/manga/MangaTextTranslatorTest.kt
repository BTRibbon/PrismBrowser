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

    @Test
    fun parsesVlmThinkingBlockExtraBubblesAndContextUpdate() {
        val payload = """
            <think>Analyzing panel characters and pronouns...</think>
            ```json
            {
              "translations": [{"id": 0, "text": "Này, đợi đã!"}],
              "extra": [{"box": [100, 200, 180, 800], "text": "Bắt đầu cuộc sống bình thường..."}],
              "summary": "Nhân vật chính hoảng hốt khi lên xe cùng Eiko và Yayoi.",
              "glossary": {"詠子": "Eiko (em/cậu)"}
            }
            ```
        """.trimIndent()
        val parsed = MangaTextTranslator.parseFullVlmJsonPayload(payload)
        assertEquals("Này, đợi đã!", parsed.translations[0])
        assertEquals(1, parsed.extraBubbles.size)
        assertEquals("Bắt đầu cuộc sống bình thường...", parsed.extraBubbles[0].text)
        assertEquals(100, parsed.extraBubbles[0].boxNorm[0])
        assertEquals("Eiko (em/cậu)", parsed.contextUpdate?.glossary?.get("詠子"))
    }

    @Test
    fun salvagesTranslationsFromProseWithBracketRefsAndMalformedOrTruncatedJson() {
        val raw = """
            **Plan:**
            * **[0]**: "間違いない" -> "Không sai được"
            * **[3]**: SFX
            Let's output JSON:
            {"translations":[{"id":0,"text":"Không sai được..."},{"id":1,"text":"Thằng nhóc này cũng... thể chất linh môi."},{"id":3","text":"Ư?!"},{"id":4,"text":"Tôi \"thật sự\" không muốn dính líu"}],"extra":[]}],"summary":"truncated
        """.trimIndent()

        val parsed = MangaTextTranslator.parseFullVlmJsonPayload(raw)
        assertEquals("Không sai được...", parsed.translations[0])
        assertEquals("Thằng nhóc này cũng... thể chất linh môi.", parsed.translations[1])
        assertEquals("Ư?!", parsed.translations[3])
        assertEquals("Tôi \"thật sự\" không muốn dính líu", parsed.translations[4])
        assertEquals(4, parsed.translations.size)
    }

    @Test
    fun prefersLastMarkdownFenceWhenProseHasEarlierJsonBlock() {
        val raw = """
            Example format: ```json
            {"translations":[{"id":0,"text":"WRONG"}]}
            ```
            Final answer:
            ```json
            {"translations":[{"id":0,"text":"Chuẩn rồi!"}],"extra":[],"summary":"Ok","glossary":{}}
            ```
        """.trimIndent()

        val parsed = MangaTextTranslator.parseFullVlmJsonPayload(raw)
        assertEquals("Chuẩn rồi!", parsed.translations[0])
    }

    @Test
    fun sanitizesStrayKanaAndCjkLeaksInVietnameseOutput() {
        assertEquals("……", MangaTextTranslator.sanitizeCjkLeak("……っ", app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese))
        assertEquals(
            "Nếu có cậu ở đây thì tốt quá",
            MangaTextTranslator.sanitizeCjkLeak("Nếu có cậu 蜜君 ở đây thì tốt quá", app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese),
        )
    }
}
