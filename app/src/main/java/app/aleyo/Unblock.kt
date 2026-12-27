package app.aleyo

import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.PERMISSION_TRACKING
import org.mozilla.geckoview.WebExtension

/**
 * Some sites refuse to open while their ads are blocked. A small extension of
 * Aleyo's own (assets/watch) reads each page and says when it looks like that.
 * Aleyo then stops the engine's blocking for that site alone and loads it again.
 *
 * Ghostery cannot be paused for one site from outside it, so if the page still
 * complains, Aleyo offers Ghostery's panel, where that is one tap.
 */
class Unblock(private val browser: Browser) {
    private var watcher: WebExtension? = null
    /** Sites let through since the app started; each is tried once. */
    private val tried = mutableSetOf<String>()

    fun start(runtime: GeckoRuntime) {
        runtime.webExtensionController.ensureBuiltIn("resource://android/assets/watch/", "watch@aleyo.app").accept(
            { made ->
                watcher = made
                browser.tabs.mapNotNull { it.session }.forEach(::watch)
            },
            { Log.e("Aleyo", "page watcher", it) },
        )
    }

    fun watch(session: GeckoSession) {
        val made = watcher ?: return
        session.webExtensionController.setMessageDelegate(made, Said(), "aleyo")
    }

    private inner class Said : WebExtension.MessageDelegate {
        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
            val o = message as? JSONObject ?: return null
            val tab = browser.tabs.find { it.session === sender.session } ?: return null
            if (o.has("wide")) {
                // A video went full screen; a wide one turns the phone sideways.
                if (tab === browser.active) browser.wideVideo = o.optBoolean("wide")
                return null
            }
            handle(tab, o.optString("host"), o.optString("why"))
            return null
        }
    }

    private fun handle(tab: Tab, from: String, why: String) {
        val s = browser.store.settings
        val host = from.removePrefix("www.")
        if (host.isEmpty() || host != Address.host(tab.url) || !s.unblockWhenAsked) return
        val shown = if (why == "denied") "This site refused to open" else "This site asks for its ads"
        if (s.blockTrackers && tried.add(host)) {
            val allowed = allow(tab, true)
            if (allowed != null) {
                tab.session?.reload()
                browser.notice = Notice("$shown. Aleyo stopped blocking on $host.", "Undo") {
                    allow(tab, false)
                    tried.remove(host)
                    tab.session?.reload()
                }
                return
            }
        }
        // Already let through, or the engine had nothing to lift: what still blocks is Ghostery.
        if (s.ghostery && browser.ghostery.ready && browser.active === tab) {
            browser.notice = Notice("$shown. Ghostery is still blocking here.", "Pause Ghostery") { browser.ghostery.click() }
        }
    }

    /** Lifts or restores the engine's protection for the tab's site. */
    private fun allow(tab: Tab, on: Boolean): ContentPermission? {
        val permission = tab.permissions.find { it.permission == PERMISSION_TRACKING } ?: return null
        val value = if (on) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY
        val storage = browser.runtime.storageController
        if (tab.private) storage.setPrivateBrowsingPermanentPermission(permission, value) else storage.setPermission(permission, value)
        return permission
    }
}
