package app.aleyo

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.StorageController.ClearFlags
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/** The engine also starts helper processes from this class, so nothing heavy happens until asked. */
class AleyoApp : Application() {
    private val made = lazy { Browser(this) }
    val browser by made

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND && made.isInitialized()) browser.rest()
    }
}

class Tab(val private: Boolean, url: String = "", title: String = "", state: GeckoSession.SessionState? = null) {
    val id = next++
    var url by mutableStateOf(url)
    var title by mutableStateOf(title)
    /** 0 to 100; 100 when nothing is loading. */
    var progress by mutableIntStateOf(100)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var secure by mutableStateOf(false)
    var desktop by mutableStateOf(false)
    var stopped by mutableStateOf(false)
    var session by mutableStateOf<GeckoSession?>(null)
    var state = state
    /** The tab whose link opened this one; Back returns there. */
    var opener: Tab? = null
    /** Its first page was opened from the start page, so Back returns there. */
    var fromHome = false
    /** What the engine allows this page, as it last said. */
    var permissions: List<GeckoSession.PermissionDelegate.ContentPermission> = emptyList()
    /** How far down the page is scrolled, in pixels. */
    var scrollY = 0

    val label get() = title.ifEmpty { if (url.isEmpty()) "New tab" else Address.host(url) }

    private companion object {
        var next = 1
    }
}

/** What a page long-press landed on. */
data class Target(val link: String?, val image: String?, val text: String)

/** All open tabs and what the user does with them. Lives as long as the app does. */
class Browser(private val context: Context) {
    val store = Store(context.filesDir)
    val tabs = mutableStateListOf<Tab>()
    var active by mutableStateOf(Tab(false))
        private set
    var fullscreen by mutableStateOf(false)
    /** A video wider than tall is full screen, so the phone turns sideways for it. */
    var wideVideo by mutableStateOf(false)
    var target by mutableStateOf<Target?>(null)
    /** A short message for the user, with something to do about it. */
    var notice by mutableStateOf<Notice?>(null)
    /** Set while the window is open. */
    var prompts: Prompts? = null
    /** A page another part of the app wants shown. */
    var asked by mutableStateOf<Panel?>(null)
    /** Running on a TV; set by the window. */
    var tv by mutableStateOf(false)
    /** The remote moves a pointer over pages. */
    val remote get() = when (store.settings.remote) { "on" -> true; "off" -> false; else -> tv }
    /** With the remote: true while it moves the pointer, false while it moves between buttons. */
    var pointing by mutableStateOf(true)
    /** A panel, menu or sheet covers the page. */
    var covered by mutableStateOf(false)
    val pointer = Pointer()
    val downloads = Downloads(context, store, { notice = it }, ::fetchPart).apply { show = { asked = Panel.DOWNLOADS } }

    val ghostery = Ghostery(context, this)
    val unblock = Unblock(this)
    private var begun = false

    val runtime: GeckoRuntime by lazy {
        GeckoRuntime.create(
            context,
            GeckoRuntimeSettings.Builder()
                .aboutConfigEnabled(false)
                .loginAutofillEnabled(false)
                .contentBlocking(
                    ContentBlocking.Settings.Builder()
                        .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
                        .antiTracking(ContentBlocking.AntiTracking.STRICT)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                        .build(),
                )
                .build(),
        ).also { applyTheme(it) }
    }

    init {
        tabs += store.session.map { saved ->
            Tab(false, saved.url, saved.title, saved.state?.let { runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull() })
        }
        if (tabs.isEmpty()) tabs += Tab(false)
        active = tabs[store.active.coerceIn(tabs.indices)]
    }

    /** Starts the engine's extras, which need the engine itself. */
    fun begin() {
        if (begun) return
        begun = true
        ghostery.start(runtime)
        unblock.start(runtime)
    }

    // Tabs

    fun open(url: String = "", private: Boolean = false, background: Boolean = false, opener: Tab? = null): Tab {
        val tab = Tab(private, url)
        tab.opener = opener
        val at = opener?.let { tabs.indexOf(it) + 1 } ?: tabs.size
        tabs.add(at, tab)
        if (!background) select(tab)
        return tab
    }

    fun select(tab: Tab) {
        if (fullscreen) active.session?.exitFullScreen()
        if (tab !== active) active.session?.setActive(false)
        ghostery.closePopup()
        val old = active.session
        active = tab
        wake(tab)
        ghostery.active(old, tab.session)
        save()
    }

    fun close(tab: Tab) {
        val at = tabs.indexOf(tab)
        if (at < 0) return
        tabs.removeAt(at)
        tabs.forEach { if (it.opener === tab) it.opener = null }
        if (tab === active) {
            // Stay among tabs of the same kind where possible.
            val near = tab.opener ?: tabs.filter { it.private == tab.private }.let { same -> same.lastOrNull { tabs.indexOf(it) < at } ?: same.firstOrNull() }
            val then = near ?: tabs.lastOrNull() ?: Tab(false).also { tabs += it }
            fullscreen = false
            active = then
            wake(then)
            ghostery.active(tab.session, then.session)
        }
        tab.session?.let {
            ghostery.gone(it)
            it.close()
        }
        tab.session = null
        save()
    }

    fun closeAll(private: Boolean) = tabs.filter { it.private == private }.forEach(::close)

    /** Gives a tab that shows a page its engine, if it has none yet. */
    fun wake(tab: Tab = active) {
        if (tab.url.isEmpty() || tab.session != null) return
        val session = attach(tab, newSession(tab))
        session.open(runtime)
        val state = tab.state
        if (state != null && !state.isEmpty()) session.restoreState(state) else session.loadUri(tab.url)
        tab.stopped = false
    }

    fun go(tab: Tab, url: String) {
        if (tab.url.isEmpty()) tab.fromHome = true
        tab.url = url
        val session = tab.session
        if (session == null) {
            tab.state = null
            wake(tab)
        } else {
            session.loadUri(url)
        }
    }

    fun type(text: String) {
        if (text.isNotBlank() && !downloads.magnet(text, active.private)) go(active, Address.resolve(text, store.settings.engine))
    }

    /** True if there was somewhere to go back to. */
    fun back(): Boolean {
        val tab = active
        when {
            fullscreen -> tab.session?.exitFullScreen()
            tab.canBack -> tab.session?.goBack()
            tab.fromHome -> home(tab)
            tab.opener != null -> close(tab)
            else -> return false
        }
        return true
    }

    /** Back to the start page, in the same tab. */
    private fun home(tab: Tab) {
        drop(tab)
        tab.url = ""
        tab.title = ""
        tab.state = null
        tab.fromHome = false
        save()
    }

    fun reload() {
        val tab = active
        if (tab.stopped) {
            drop(tab)
            wake(tab)
        } else if (tab.progress < 100) {
            tab.session?.stop()
        } else {
            tab.session?.reload()
        }
    }

    fun toggleDesktop() {
        val tab = active
        tab.desktop = !tab.desktop
        tab.session?.settings?.let { applyMode(it, tab) }
        tab.session?.reload()
    }

    private fun applyMode(settings: GeckoSessionSettings, tab: Tab) {
        settings.userAgentMode = if (tab.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        settings.viewportMode = if (tab.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
    }

    // Settings and data

    fun change(new: Settings) {
        val old = store.settings
        store.change(new)
        if (new.theme != old.theme) applyTheme(runtime)
        if (new.ghostery != old.ghostery) {
            begin()
            ghostery.turn(new.ghostery)
        }
        if (new.shareTorrents != old.shareTorrents) Core.ask("share", "on" to new.shareTorrents)
        if (new.blockTrackers != old.blockTrackers) {
            tabs.forEach { it.session?.settings?.useTrackingProtection = new.blockTrackers }
            active.session?.reload()
        }
    }

    private fun applyTheme(runtime: GeckoRuntime) {
        runtime.settings.preferredColorScheme = when (store.settings.theme) {
            "light" -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            "dark" -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
            else -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        }
    }

    fun clearData(history: Boolean, cookies: Boolean, cache: Boolean) {
        if (history) {
            store.forget(null)
            downloads.forgetFinished()
        }
        var kinds = 0L
        if (cookies) kinds = kinds or ClearFlags.COOKIES or ClearFlags.DOM_STORAGES or ClearFlags.AUTH_SESSIONS or ClearFlags.PERMISSIONS
        if (cache) kinds = kinds or ClearFlags.ALL_CACHES
        if (kinds == 0L) {
            notice = Notice("Deleted")
            return
        }
        runtime.storageController.clearData(kinds).accept({ notice = Notice("Deleted") }, { notice = Notice("Could not delete everything. Please try again.") })
    }

    /** Fetched by the engine, so that the site's cookies apply. */
    private fun fetchPart(url: String, referrer: String, private: Boolean, headers: Map<String, String>): GeckoResult<WebResponse> {
        val request = WebRequest.Builder(url)
        if (Address.isWeb(referrer)) request.referrer(referrer)
        headers.forEach { (name, value) -> request.header(name, value) }
        return GeckoWebExecutor(runtime).fetch(request.build(), if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE)
    }

    fun savePicture(url: String) {
        val page = active
        val problem = { notice = Notice("This picture could not be saved.") }
        fetchPart(url, page.url, page.private, emptyMap())
            .accept({ if (it != null && it.statusCode < 400) downloads.start(it, page.url, page.private) else problem() }, { problem() })
    }

    /** Private tabs are never written down. */
    fun save() {
        val kept = tabs.filter { !it.private && Address.isWeb(it.url) }
        store.saveSession(kept.map { SavedTab(it.url, it.title, it.state?.toString()) }, kept.indexOf(active).coerceAtLeast(0))
    }

    // Engine

    private fun newSession(tab: Tab) = GeckoSession(
        GeckoSessionSettings.Builder()
            .usePrivateMode(tab.private)
            .useTrackingProtection(store.settings.blockTrackers)
            .build().also { applyMode(it, tab) },
    )

    /** Lets go of an engine that has died; the tab wakes up again when looked at. */
    private fun drop(tab: Tab) {
        tab.session?.let {
            ghostery.gone(it)
            it.close()
        }
        tab.session = null
        tab.progress = 100
        tab.canBack = false
        tab.canForward = false
    }

    /**
     * Frees the pages behind the one on screen when the phone wants memory back.
     * They return where they were. Private ones stay, or their logins would be lost.
     */
    fun rest() = tabs.filter { it !== active && !it.private && it.session != null && it.state?.isEmpty() == false }.forEach(::drop)

    private fun attach(tab: Tab, session: GeckoSession): GeckoSession {
        session.navigationDelegate = Navigation(tab)
        session.progressDelegate = Progress(tab)
        session.contentDelegate = Content(tab)
        session.historyDelegate = History(tab)
        session.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                tab.scrollY = scrollY
            }
        }
        // The window may be rebuilt while the tab lives on, so look it up each time.
        session.promptDelegate = PromptRelay { prompts }
        session.permissionDelegate = PermissionRelay { prompts }
        tab.session = session
        ghostery.watch(tab, session)
        unblock.watch(session)
        return session
    }

    /** A tab that an extension opens; the engine loads the page itself. */
    fun tabFor(url: String, front: Boolean): GeckoSession {
        val tab = Tab(false, url)
        val session = attach(tab, newSession(tab))
        tabs.add(tab)
        if (front) android.os.Handler(context.mainLooper).post { if (tab in tabs) select(tab) }
        return session
    }

    private inner class Navigation(val tab: Tab) : GeckoSession.NavigationDelegate {
        override fun onLocationChange(session: GeckoSession, url: String?, perms: List<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
            if (url == null || url == "about:blank") return
            tab.url = url
            tab.permissions = perms
            save()
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
            tab.canBack = canGoBack
        }

        override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
            tab.canForward = canGoForward
        }

        override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
            val scheme = request.uri.substringBefore(':').lowercase()
            if (scheme in ENGINE_SCHEMES) return GeckoResult.allow()
            if (scheme == "magnet") {
                if (request.hasUserGesture) downloads.magnet(request.uri, tab.private)
                return GeckoResult.deny()
            }
            // mailto:, tel:, intent: and app links. Never without a tap.
            if (request.hasUserGesture && scheme !in BLOCKED_SCHEMES) prompts?.leaveFor(request.uri) { go(tab, it) }
            return GeckoResult.deny()
        }

        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
            val child = Tab(tab.private, uri)
            child.opener = tab
            val made = attach(child, newSession(child))
            tabs.add(tabs.indexOf(tab) + 1, child)
            // The engine opens the session itself once it has been handed over.
            android.os.Handler(context.mainLooper).post { if (child in tabs) select(child) }
            return GeckoResult.fromValue(made)
        }

        override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String> {
            tab.progress = 100
            val page = ErrorPage.html(uri.orEmpty(), error.category, error.code)
            return GeckoResult.fromValue("data:text/html;charset=utf-8;base64," + Base64.encodeToString(page.toByteArray(), Base64.NO_WRAP))
        }
    }

    private inner class Progress(val tab: Tab) : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            tab.progress = 5
            tab.secure = false
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) {
            tab.progress = progress
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            tab.progress = 100
        }

        override fun onSecurityChange(session: GeckoSession, info: GeckoSession.ProgressDelegate.SecurityInformation) {
            tab.secure = info.isSecure
        }

        override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
            tab.state = state
        }
    }

    private inner class Content(val tab: Tab) : GeckoSession.ContentDelegate {
        override fun onTitleChange(session: GeckoSession, title: String?) {
            tab.title = title.orEmpty()
            if (!tab.private && !title.isNullOrEmpty()) store.retitle(tab.url, title)
        }

        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
            if (tab === active) fullscreen = fullScreen
            if (!fullScreen) wideVideo = false
        }

        override fun onCloseRequest(session: GeckoSession) = close(tab)

        override fun onContextMenu(session: GeckoSession, x: Int, y: Int, element: GeckoSession.ContentDelegate.ContextElement) {
            val image = element.srcUri.takeIf { element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE && it != null && Address.isWeb(it) }
            val link = element.linkUri?.takeIf(Address::isWeb)
            if (link != null || image != null) target = Target(link, image, element.linkText ?: element.altText ?: element.title ?: "")
        }

        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            prompts?.download(response.uri, response.headers, { downloads.start(response, tab.url, tab.private) }, { runCatching { response.body?.close() } })
        }

        override fun onCrash(session: GeckoSession) = stop()

        /** The phone was short of memory. */
        override fun onKill(session: GeckoSession) = stop()

        private fun stop() {
            drop(tab)
            if (tab === active) {
                fullscreen = false
                tab.stopped = true
            }
        }
    }

    private inner class History(val tab: Tab) : GeckoSession.HistoryDelegate {
        override fun onVisited(session: GeckoSession, url: String, last: String?, flags: Int): GeckoResult<Boolean>? {
            val top = flags and GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL != 0
            val skip = GeckoSession.HistoryDelegate.VISIT_UNRECOVERABLE_ERROR or
                GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE or GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT
            if (tab.private || !top || flags and skip != 0 || !Address.isWeb(url)) return GeckoResult.fromValue(false)
            store.visit(url, "", System.currentTimeMillis())
            return GeckoResult.fromValue(true)
        }
    }

    private companion object {
        val ENGINE_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript", "view-source", "moz-extension", "resource")
        val BLOCKED_SCHEMES = setOf("file", "content", "chrome")
    }
}

/** What to say, and optionally a button. */
class Notice(val text: String, val label: String? = null, val act: () -> Unit = {})

fun share(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Reads a web address out of an intent from another app. */
fun addressIn(intent: Intent?): String? = when (intent?.action) {
    Intent.ACTION_VIEW -> intent.data?.let(Uri::toString)?.takeIf(Address::isWeb)
    Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf(String::isNotEmpty)
    else -> null
}
