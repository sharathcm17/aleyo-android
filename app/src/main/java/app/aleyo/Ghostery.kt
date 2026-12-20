package app.aleyo

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.io.File

/**
 * The Ghostery ad blocker, exactly as Ghostery publishes and signs it for
 * Firefox. It comes inside the app, and is updated from Mozilla's add-on site.
 */
class Ghostery(private val context: Context, private val browser: Browser) {
    private var extension: WebExtension? = null
    private val control get() = browser.runtime.webExtensionController

    /** True once it can be opened. */
    var ready by mutableStateOf(false)
        private set
    /** What it shows on its button, usually the number of things blocked here. */
    var badge by mutableStateOf("")
        private set
    /** Its window, while open. */
    var popup by mutableStateOf<GeckoSession?>(null)
        private set
    private var button: WebExtension.Action? = null
    private val perTab = HashMap<GeckoSession, WebExtension.Action>()

    fun start(runtime: GeckoRuntime) {
        val control = runtime.webExtensionController
        control.setPromptDelegate(object : WebExtensionController.PromptDelegate {
            // Only Ghostery is ever installed, and the user chose a browser that has it.
            override fun onInstallPromptRequest(extension: WebExtension, permissions: Array<String>, origins: Array<String>, data: Array<String>) =
                GeckoResult.fromValue(WebExtension.PermissionPromptResponse(extension.id == ID, extension.id == ID, false))

            // An update that wants more than before waits for a new Aleyo.
            override fun onUpdatePrompt(extension: WebExtension, permissions: Array<String>, origins: Array<String>, data: Array<String>) = GeckoResult.deny()
        })
        control.list().accept({ all ->
            val found = all?.find { it.id == ID }
            if (found != null) {
                use(found)
                if (found.metaData.enabled != browser.store.settings.ghostery) turn(browser.store.settings.ghostery)
                control.update(found).accept({ if (it != null) use(it) }, { Log.w("Aleyo", "Ghostery update", it) })
            } else if (browser.store.settings.ghostery) {
                install()
            }
        }, { Log.e("Aleyo", "extensions", it) })
    }

    private fun install() {
        val file = File(context.cacheDir, "ghostery.xpi")
        context.assets.open("ghostery.xpi").use { from -> file.outputStream().use(from::copyTo) }
        control.install("file://" + file.path).accept({ made ->
            file.delete()
            if (made != null) {
                use(made)
                control.setAllowedInPrivateBrowsing(made, true).accept({ if (it != null) use(it) }, { Log.e("Aleyo", "Ghostery in private tabs", it) })
            }
        }, {
            file.delete()
            Log.e("Aleyo", "Ghostery could not be added", it)
            browser.notice = Notice("Ghostery could not start. Aleyo still blocks trackers.")
        })
    }

    private fun use(made: WebExtension) {
        extension = made
        ready = made.metaData.enabled
        made.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                button = action
                show()
            }

            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = openPopup()
            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action) = openPopup()
        })
        made.setTabDelegate(object : WebExtension.TabDelegate {
            override fun onNewTab(source: WebExtension, details: WebExtension.CreateTabDetails): GeckoResult<GeckoSession> {
                closePopup()
                return GeckoResult.fromValue(browser.tabFor(details.url.orEmpty(), details.active != false))
            }

            override fun onOpenOptionsPage(source: WebExtension) {
                closePopup()
                source.metaData.optionsPageUrl?.let { browser.open(it) }
            }
        })
        browser.tabs.forEach { tab -> tab.session?.let { watch(tab, it) } }
    }

    /** Connects a tab's engine, so that Ghostery can count and close tabs. */
    fun watch(tab: Tab, session: GeckoSession) {
        val made = extension ?: return
        session.webExtensionController.setActionDelegate(made, object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, from: GeckoSession?, action: WebExtension.Action) {
                perTab[session] = action
                show()
            }

            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = openPopup()
            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action) = openPopup()
        })
        session.webExtensionController.setTabDelegate(made, object : WebExtension.SessionTabDelegate {
            override fun onCloseTab(source: WebExtension?, session: GeckoSession): GeckoResult<AllowOrDeny> {
                browser.close(tab)
                return GeckoResult.allow()
            }
        })
        if (tab === browser.active) control.setTabActive(session, true)
    }

    /** Tells Ghostery which tab is in front. */
    fun active(old: GeckoSession?, new: GeckoSession?) {
        if (extension == null) return
        if (old != null && old !== new) control.setTabActive(old, false)
        if (new != null) control.setTabActive(new, true)
        show()
    }

    fun gone(session: GeckoSession) {
        perTab.remove(session)
    }

    private fun action(): WebExtension.Action? {
        val own = browser.active.session?.let(perTab::get)
        val common = button ?: return own
        return own?.withDefault(common) ?: common
    }

    fun show() {
        badge = action()?.badgeText.orEmpty()
    }

    /** The same as clicking Ghostery's button in Firefox. */
    fun click() {
        // Its window is about the page in front, so it needs one.
        if (browser.active.session == null) browser.notice = Notice("Open a website first. Ghostery then shows what it blocked there.")
        else action()?.click()
    }

    private fun openPopup(): GeckoResult<GeckoSession> {
        closePopup()
        val session = GeckoSession()
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) = closePopup()
        }
        session.open(browser.runtime)
        popup = session
        return GeckoResult.fromValue(session)
    }

    fun closePopup() {
        popup?.close()
        popup = null
    }

    fun turn(on: Boolean) {
        val made = extension ?: return if (on) install() else Unit
        val source = WebExtensionController.EnableSource.USER
        (if (on) control.enable(made, source) else control.disable(made, source)).accept({ if (it != null) use(it) }, { Log.e("Aleyo", "Ghostery switch", it) })
    }

    companion object {
        const val ID = "firefox@ghostery.com"
    }
}
