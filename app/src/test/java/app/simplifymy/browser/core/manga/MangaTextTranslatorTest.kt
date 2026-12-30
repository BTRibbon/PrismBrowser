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
        val senseiKept = MangaTextTranslator.sanitizeCjkLeak(
            "Cảm ơn 螢多朗先生 rất nhiều!",
            app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese,
        )
        assertTrue(senseiKept.contains("Sensei"))
        assertTrue(!senseiKept.contains("Thầy"))
        assertEquals(
            "Chào Sensei nhé",
            MangaTextTranslator.sanitizeCjkLeak("Chào 先生 nhé", app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese),
        )
    }

    @Test
    fun parsesFastPipeFormatWithSummaryAndGlossaryAndFallsBackToJson() {
        val pipe = """
            0|Ưm~ Hôm nay lại mệt mỏi nhỉ
            3|Sensei
            4|Chào Sensei, Saki
            S|Saki mượn phòng tắm của Sensei.
            G|先生=Sensei;サキ=Saki
        """.trimIndent()
        val parsed = MangaTextTranslator.parsePipeOrJsonPayload(pipe)
        assertEquals(3, parsed.translations.size)
        assertEquals("Sensei", parsed.translations[3])
        assertEquals("Chào Sensei, Saki", parsed.translations[4])
        assertEquals("Saki mượn phòng tắm của Sensei.", parsed.contextUpdate?.summary)
        assertEquals("Sensei", parsed.contextUpdate?.glossary?.get("先生"))

        val jsonFallback = """{"translations":[{"id":0,"text":"Xin chào Sensei"}],"summary":"ok","glossary":{}}"""
        val fallbackParsed = MangaTextTranslator.parsePipeOrJsonPayload(jsonFallback)
        assertEquals("Xin chào Sensei", fallbackParsed.translations[0])

        val inlineLeak = """
            7|Chắc là không kìm được rồi nhỉ?|S|Học trò và Sensei trò chuyện. G|JP=VI;
            G|JP=VI;サキ=Saki
        """.trimIndent()
        val cleaned = MangaTextTranslator.parsePipeOrJsonPayload(inlineLeak)
        assertEquals("Chắc là không kìm được rồi nhỉ?", cleaned.translations[7])
        assertEquals("Học trò và Sensei trò chuyện.", cleaned.contextUpdate?.summary)
        assertEquals("Saki", cleaned.contextUpdate?.glossary?.get("サキ"))
        assertTrue(cleaned.contextUpdate?.glossary?.containsKey("JP") == false)
    }

    @Test
    fun fastPipePromptKeepsSenseiOmitsRomajiAndHonorsPronounStyles() {
        for (style in app.simplifymy.browser.core.settings.MangaPronounStyle.entries) {
            val prompt = MangaTextTranslator.buildFastPipeSystemPrompt(
                app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese,
                style,
            )
            assertTrue(prompt.contains("Sensei"))
            assertTrue(!prompt.contains("watashi", ignoreCase = true))
            assertTrue(!prompt.contains("anata", ignoreCase = true))
        }
        val emAnh = MangaTextTranslator.buildFastPipeSystemPrompt(
            app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese,
            app.simplifymy.browser.core.settings.MangaPronounStyle.EmAnh,
        )
        assertTrue(emAnh.contains("em/anh"))
        assertTrue(emAnh.contains("KHÔNG TỰ THÊM XƯNG HÔ"))
        assertTrue(emAnh.contains("Đã làm gì rồi vậy?"))
    }

    @Test
    fun injectsCustomPromptAndPreservesNoInventedPronounsRule() {
        val vi = MangaTextTranslator.buildVisionFastPipeSystemPrompt(
            targetLang = app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese,
            customPrompt = "  Saki là học sinh nghiêm túc, luôn giữ tên Kurumi.  ",
        )
        assertTrue(vi.contains("HƯỚNG DẪN TÙY CHỈNH"))
        assertTrue(vi.contains("Saki là học sinh nghiêm túc, luôn giữ tên Kurumi."))
        assertTrue(vi.contains("KHÔNG TỰ THÊM XƯNG HÔ"))

        val en = MangaTextTranslator.buildFastPipeSystemPrompt(
            targetLang = app.simplifymy.browser.core.settings.MangaTargetLang.English,
            customPrompt = "Keep FOX Squad capitalized.",
        )
        assertTrue(en.contains("USER CUSTOM TRANSLATION INSTRUCTIONS"))
        assertTrue(en.contains("Keep FOX Squad capitalized."))

        val blank = MangaTextTranslator.buildFastPipeSystemPrompt(
            targetLang = app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese,
            customPrompt = "   ",
        )
        assertTrue(!blank.contains("HƯỚNG DẪN TÙY CHỈNH"))
    }

    @Test
    fun englishFastPipePromptAndCjkSanitizerWorkCleanly() {
        val enPrompt = MangaTextTranslator.buildFastPipeSystemPrompt(
            app.simplifymy.browser.core.settings.MangaTargetLang.English,
            wantContextUpdate = true,
        )
        assertTrue(enPrompt.contains("Sensei"))
        assertTrue(enPrompt.contains("panties"))
        assertTrue(enPrompt.contains("uncensored", ignoreCase = true))

        val cleaned = MangaTextTranslator.sanitizeCjkLeak(
            "Thanks 先生, you are greatっ",
            app.simplifymy.browser.core.settings.MangaTargetLang.English,
        )
        assertEquals("Thanks Sensei, you are great", cleaned)
        assertEquals(
            "Sensei Đa",
            MangaTextTranslator.enforceSenseiRule(
                "塗多朗先生",
                "Thầy Đa",
                app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese,
            ),
        )
        assertEquals(
            "Thầy thuốc đã đến",
            MangaTextTranslator.enforceSenseiRule(
                "医者が来た",
                "Thầy thuốc đã đến",
                app.simplifymy.browser.core.settings.MangaTargetLang.Vietnamese,
            ),
        )
        assertEquals(
            "Sensei Toudarou",
            MangaTextTranslator.enforceSenseiRule(
                "塗多朗先生",
                "Mr. Toudarou",
                app.simplifymy.browser.core.settings.MangaTargetLang.English,
            ),
        )
        assertEquals(
            "Sensei Dora is here",
            MangaTextTranslator.enforceSenseiRule(
                "ドラ先生",
                "Teacher Dora is here",
                app.simplifymy.browser.core.settings.MangaTargetLang.English,
            ),
        )

        val enPipe = """
            0|Good morning, Sensei!
            1|You haven't washed yesterday's panties, have you?
            S|Saki visits Sensei after training.
        """.trimIndent()
        val parsed = MangaTextTranslator.parsePipeOrJsonPayload(enPipe)
        assertEquals("Good morning, Sensei!", parsed.translations[0])
        assertEquals("You haven't washed yesterday's panties, have you?", parsed.translations[1])
        assertEquals("Saki visits Sensei after training.", parsed.contextUpdate?.summary)
    }

    @Test
    fun parsesSingleBubbleLeadingPipeFallbackAndSanitizesEndpointSpaces() {
        val leadingPipe = "|Tôi cảnh báo về sự nguy hiểm và đề nghị dừng lại.|S|Nhân vật cảnh báo về sự nguy hiểm. G|JP=VI"
        val parsed = MangaTextTranslator.parsePipeOrJsonPayload(leadingPipe)
        assertEquals("Tôi cảnh báo về sự nguy hiểm và đề nghị dừng lại.", parsed.translations[0])
        assertEquals("Nhân vật cảnh báo về sự nguy hiểm.", parsed.contextUpdate?.summary)
        assertEquals(
            "http://192.168.100.189:1234/v1/chat/completions",
            MangaTextTranslator.resolveChatCompletionsUrl("http:// 192.168.100.189:1234/v1/chat/completions"),
        )
    }
}
