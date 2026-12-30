package app.simplifymy.browser.core.tabgroups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlPrefixRewriterTest {

    @Test
    fun rewritesBareHostPreservingPathQueryAndFragment() {
        assertEquals(
            "https://somethingelse.net/watch?v=abc#t=10",
            UrlPrefixRewriter.rewriteUrlPrefix(
                "https://youtube.com/watch?v=abc#t=10",
                "youtube.com",
                "somethingelse.net",
            ),
        )
        assertEquals(
            "https://m.somethingelse.net/reader/4441238.html#3",
            UrlPrefixRewriter.rewriteUrlPrefix(
                "https://m.youtube.com/reader/4441238.html#3",
                "youtube.com",
                "somethingelse.net",
            ),
        )
    }

    @Test
    fun rewritesPathPrefixAndRejectsNonMatchingUrls() {
        assertEquals(
            "https://new.site/manga/123",
            UrlPrefixRewriter.rewriteUrlPrefix(
                "https://old.site/comics/123",
                "https://old.site/comics",
                "https://new.site/manga",
            ),
        )
        assertNull(
            UrlPrefixRewriter.rewriteUrlPrefix(
                "https://other.org/page",
                "youtube.com",
                "somethingelse.net",
            ),
        )
    }

    @Test
    fun findsMostCommonHost() {
        assertEquals(
            "hitomi.la",
            UrlPrefixRewriter.mostCommonHost(
                listOf(
                    "https://www.hitomi.la/reader/1.html",
                    "https://hitomi.la/reader/2.html",
                    "https://pixiv.net/artworks/1",
                ),
            ),
        )
    }

    @Test
    fun rejectsUnsafeSchemesCredentialSpoofingAndWhitespace() {
        assertNull(
            UrlPrefixRewriter.rewriteUrlPrefix(
                "https://youtube.com/watch?v=1",
                "youtube.com",
                "javascript:alert(1)",
            ),
        )
        assertNull(
            UrlPrefixRewriter.rewriteUrlPrefix(
                "https://youtube.com/watch?v=1",
                "youtube.com",
                "user@evil.com",
            ),
        )
        assertNull(
            UrlPrefixRewriter.rewriteUrlPrefix(
                "https://youtube.com/watch?v=1",
                "youtube.com",
                "bad host.com",
            ),
        )
    }
}
