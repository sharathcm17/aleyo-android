package app.aleyo

import java.net.URLEncoder

/** Turns what the user typed in the address field into a URL. Same rules as desktop Aleyo. */
object Address {
    val ENGINES = linkedMapOf(
        "DuckDuckGo" to "https://duckduckgo.com/?q=",
        "Google" to "https://www.google.com/search?q=",
        "Bing" to "https://www.bing.com/search?q=",
        "Brave" to "https://search.brave.com/search?q=",
    )

    private val IPV4 = Regex("""(\d{1,3}\.){3}\d{1,3}""")

    fun resolve(input: String, engine: String): String {
        val text = input.trim()
        if (Regex("^https?://[^\\s/]\\S*$", RegexOption.IGNORE_CASE).matches(text)) return text
        if (looksLikeHost(text)) {
            val host = text.split('/', ':', '?', '#')[0]
            return (if (host == "localhost" || IPV4.matches(host)) "http://" else "https://") + text
        }
        return search(text, engine)
    }

    fun search(text: String, engine: String) =
        (ENGINES[engine] ?: ENGINES.values.first()) + URLEncoder.encode(text, "UTF-8")

    fun looksLikeHost(text: String): Boolean {
        if (text.isEmpty() || text.any(Char::isWhitespace) || '@' in text) return false
        val authority = text.split('/', '?', '#')[0]
        val host = authority.substringBefore(':')
        if (':' in authority && authority.substringAfter(':').toIntOrNull()?.let { it in 0..65535 } != true) return false
        if (host == "localhost" || IPV4.matches(host)) return true
        val labels = host.split('.')
        val last = labels.last()
        return labels.size > 1 && labels.none(String::isEmpty) && last.length > 1 && last.none(Char::isDigit)
    }

    fun isWeb(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)

    /** The part of an address worth showing in a small space. */
    fun host(url: String): String = when {
        isWeb(url) -> url.substringAfter("://").split('/', '?', '#')[0].substringAfterLast('@').removePrefix("www.")
        // The only extension there is.
        url.startsWith("moz-extension:") -> "Ghostery"
        else -> url
    }
}
