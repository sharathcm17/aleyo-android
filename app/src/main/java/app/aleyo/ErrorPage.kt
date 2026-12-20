package app.aleyo

import org.mozilla.geckoview.WebRequestError

/** The page shown when a site does not load. */
object ErrorPage {
    fun html(url: String, category: Int, code: Int): String {
        val (title, text) = words(Address.host(url), category, code)
        return """<!doctype html><meta name=viewport content="width=device-width,initial-scale=1"><title>${escape(title)}</title>
<style>:root{color-scheme:light dark}body{font:16px/1.5 sans-serif;margin:22vh 28px;color:light-dark(#17231d,#eaf1ec);background:light-dark(#f7faf7,#161f1c)}h1{font-size:24px;font-weight:500}p{opacity:.8}</style>
<h1>${escape(title)}</h1><p>${escape(text)}</p>"""
    }

    private fun words(site: String, category: Int, code: Int) = when {
        category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING ->
            "Dangerous site stopped" to "$site is reported as harmful or fake. Aleyo did not open it."
        category == WebRequestError.ERROR_CATEGORY_SECURITY || code == WebRequestError.ERROR_BAD_HSTS_CERT ->
            "Connection not safe" to "Aleyo could not confirm that this really is $site. Someone may be trying to read what you send. Check the date on your phone, or try again later."
        code == WebRequestError.ERROR_OFFLINE -> "You are offline" to "Check your Wi-Fi or mobile data, then reload."
        code == WebRequestError.ERROR_UNKNOWN_HOST -> "Site not found" to "No site answers at $site. Check the address for typing mistakes."
        code == WebRequestError.ERROR_NET_TIMEOUT -> "Took too long" to "$site did not answer in time. Try again in a moment."
        code == WebRequestError.ERROR_CONNECTION_REFUSED -> "Site refused" to "$site is not accepting connections right now."
        else -> "Page did not load" to "Something went wrong while opening $site. Reload to try again."
    }

    fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
