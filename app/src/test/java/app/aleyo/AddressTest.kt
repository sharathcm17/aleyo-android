package app.aleyo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    private fun go(text: String) = Address.resolve(text, "DuckDuckGo")

    @Test fun addressesOpen() {
        assertEquals("https://a.com/x", go("https://a.com/x"))
        assertEquals("https://example.com/a?b=1", go(" example.com/a?b=1 "))
        assertEquals("http://localhost:3000", go("localhost:3000"))
        assertEquals("http://192.168.1.1", go("192.168.1.1"))
    }

    @Test fun everythingElseSearches() {
        assertEquals("https://duckduckgo.com/?q=rust+lang", go("rust lang"))
        assertEquals("https://duckduckgo.com/?q=a%26b%3Dc", go("a&b=c"))
        for (text in listOf("3.14", "hello.", "me@mail.com", "what: is", "rust", "https://", "https://two words"))
            assertTrue(text, go(text).startsWith("https://duckduckgo.com/?q="))
    }

    @Test fun scriptsNeverRun() {
        for (text in listOf("javascript:alert(1)", "data:text/html,x", "file:///data", "intent://x")) assertTrue(text, go(text).startsWith("https://duckduckgo.com/"))
    }

    @Test fun hostIgnoresFakeNames() {
        assertEquals("evil.com", Address.host("https://bank.com@evil.com/x"))
        assertEquals("a.com:8080", Address.host("http://www.a.com:8080/x"))
    }

    @Test fun errorPageEscapes() = assertTrue("<script>" !in ErrorPage.html("https://<script>.com/", 5, 37))
}
