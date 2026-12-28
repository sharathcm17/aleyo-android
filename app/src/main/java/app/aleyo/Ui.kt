package app.aleyo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.mozilla.geckoview.GeckoSession
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.mozilla.geckoview.GeckoView
import java.time.LocalTime
import java.time.format.DateTimeFormatter

enum class Panel { NONE, SEARCH, TABS, MENU, BOOKMARKS, HISTORY, DOWNLOADS, SETTINGS }

val SCENES = linkedMapOf("wander" to "Wander", "lake" to "Still lake", "dunes" to "Dunes", "night" to "Night sky", "plain" to "Plain")

@Composable
fun Aleyo(browser: Browser, makeDefault: () -> Unit) {
    val tab = browser.active
    val settings = browser.store.settings
    val dark = tab.private || when (settings.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var finding by remember { mutableStateOf(false) }
    val home = tab.url.isEmpty()
    val activity = LocalActivity.current as? MainActivity
    LaunchedEffect(dark, tab.private, browser.fullscreen, browser.wideVideo) { activity?.dress(dark, tab.private, browser.fullscreen, browser.wideVideo) }
    LaunchedEffect(tab) {
        finding = false
        // Another app may have opened a link while these were showing.
        if (panel == Panel.MENU || panel == Panel.SEARCH) panel = Panel.NONE
    }

    LaunchedEffect(panel, finding, browser.target, browser.ghostery.popup) {
        browser.covered = panel != Panel.NONE || finding || browser.target != null || browser.ghostery.popup != null
    }
    val focus = LocalFocusManager.current
    val address = remember { FocusRequester() }
    LaunchedEffect(browser.remote, browser.pointing, home) {
        if (!browser.remote) return@LaunchedEffect
        // Up at the top of a page goes to the address bar; down from it, back to the pointer.
        if (!browser.pointing || home) runCatching { address.requestFocus() } else focus.clearFocus()
    }
    LaunchedEffect(tab) { browser.pointing = true }

    LaunchedEffect(browser.asked) {
        browser.asked?.let { panel = it }
        browser.asked = null
    }

    MaterialTheme(if (tab.private) PRIVATE else if (dark) DARK else LIGHT) {
      // Across a room, the button the remote is on must be plain to see.
      CompositionLocalProvider(LocalRippleConfiguration provides if (browser.remote) TV_RIPPLE else RippleConfiguration()) {
        val toBar = browser.remote && !browser.pointing && !home
        BackHandler(toBar || panel != Panel.NONE || finding || browser.fullscreen || tab.canBack || tab.fromHome || tab.opener != null) {
            when {
                panel != Panel.NONE -> panel = Panel.NONE
                finding -> finding = false
                toBar -> browser.pointing = true
                else -> browser.back()
            }
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val scene = home && !tab.private && settings.scene in SCENES && settings.scene != "plain"
            if (scene) Scene(settings.scene, dark)
            val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp
            Column(Modifier.fillMaxSize().then(if (browser.fullscreen) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)))) {
                // On a TV the bar is at the top, where the remote's Up leads.
                if (browser.remote && !browser.fullscreen && !finding) {
                    Box(Modifier.onPreviewKeyEvent { e ->
                        if (!home && e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) { browser.pointing = true; true } else false
                    }) {
                        Bar(tab, browser.tabs.count { it.private == tab.private }, scene, browser.downloads, { panel = it }, browser::reload, Modifier.focusRequester(address))
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (home) Home(browser) else Page(browser, tab)
                    if (!home && browser.remote && !browser.covered) PointerMark(browser)
                }
                if (!browser.fullscreen) {
                    if (finding) FindBar(tab) { finding = false }
                    // While typing into a page, the page needs the room.
                    else if ((!keyboard || home) && !browser.remote) Bar(tab, browser.tabs.count { it.private == tab.private }, scene, browser.downloads, { panel = it }, browser::reload)
                    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime.union(WindowInsets.navigationBars)))
                }
            }
            when (panel) {
                Panel.SEARCH -> Search(browser) { panel = Panel.NONE }
                Panel.TABS -> Tabs(browser) { panel = Panel.NONE }
                Panel.MENU -> Menu(browser, { panel = it }) { finding = true; panel = Panel.NONE }
                Panel.BOOKMARKS -> Bookmarks(browser) { panel = Panel.NONE }
                Panel.HISTORY -> HistoryList(browser) { panel = Panel.NONE }
                Panel.DOWNLOADS -> DownloadsPage(browser) { panel = Panel.NONE }
                Panel.SETTINGS -> SettingsPage(browser, makeDefault) { panel = Panel.NONE }
                Panel.NONE -> Unit
            }
            browser.target?.let { PressMenu(browser, it) }
            browser.ghostery.popup?.let { ExtensionSheet(it, browser.ghostery::closePopup) }
            NoticeBar(browser, Modifier.align(Alignment.BottomCenter))
        }
      }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private val TV_RIPPLE = RippleConfiguration(rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.45f, hoveredAlpha = 0.08f, pressedAlpha = 0.2f))

// The page

@Composable
private fun Page(browser: Browser, tab: Tab) {
    val session = tab.session
    if (tab.stopped || session == null) {
        Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("This page stopped", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            Text("The phone may have run short of memory.", Modifier.padding(top = 8.dp, bottom = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button({ tab.stopped = true; browser.reload() }) { Text("Reload") }
        }
        return
    }
    val blank = MaterialTheme.colorScheme.surface
    AndroidView(
        factory = { GeckoView(it).also { view -> browser.pointer.view = view } },
        modifier = Modifier.fillMaxSize().background(blank),
        update = { view ->
            browser.pointer.view = view
            if (view.session !== session) {
                view.releaseSession()
                view.setSession(session)
                session.setActive(true)
            }
        },
        onRelease = {
            if (browser.pointer.view === it) browser.pointer.view = null
            it.releaseSession()
        },
    )
}

// Home

@Composable
private fun Scene(name: String, dark: Boolean, small: Boolean = false) {
    val picture = when (name) {
        "lake" -> if (dark) R.drawable.scene_lake_night else R.drawable.scene_lake_day
        "dunes" -> if (dark) R.drawable.scene_dunes_night else R.drawable.scene_dunes_day
        "night" -> R.drawable.scene_night_sky
        else -> if (dark) R.drawable.scene_wander_night else R.drawable.scene_wander_day
    }
    val resources = LocalContext.current.resources
    // Kept only in the graphics memory, and a quarter of the size for the little ones.
    val bitmap = remember(picture, small) {
        val how = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.HARDWARE
            inSampleSize = if (small) 4 else 1
        }
        BitmapFactory.decodeResource(resources, picture, how).asImageBitmap()
    }
    Image(bitmap, null, Modifier.fillMaxSize(), Alignment.BottomCenter, ContentScale.Crop)
}

@Composable
private fun Home(browser: Browser) {
    val tab = browser.active
    val ink = if (browser.store.settings.scene == "night" && !tab.private) Color(0xFFF3F6FF) else MaterialTheme.colorScheme.onBackground
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000)
            now = LocalTime.now()
        }
    }
    val sites = if (tab.private) emptyList() else browser.store.topSites(6)
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp, 56.dp, 20.dp, 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(bottom = 16.dp)) {
                val time = now.format(DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH)).split(' ')
                Text(
                    buildAnnotatedString {
                        append(time[0])
                        withStyle(SpanStyle(fontSize = 22.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp)) { append("  " + time[1]) }
                    },
                    color = ink, fontSize = 76.sp, fontWeight = FontWeight.Thin, letterSpacing = (-2).sp,
                )
                Text(
                    when {
                        tab.private -> "Private tab. Aleyo keeps no history here, and cookies and logins go when you close your last private tab. Files you download stay. Sites, your employer and your internet provider can still see your visits."
                        sites.isEmpty() -> "Sites you visit often will appear here."
                        else -> "Pick up where you left off."
                    },
                    color = ink, style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        items(sites, { it.url }) { site ->
            Surface({ browser.go(tab, site.url) }, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .86f), contentColor = MaterialTheme.colorScheme.onSurface, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))) {
                Column(Modifier.padding(14.dp)) {
                    Tile(site.url)
                    Spacer(Modifier.height(14.dp))
                    OneLine(site.title.ifEmpty { Address.host(site.url) }, MaterialTheme.typography.titleSmall)
                    OneLine(Address.host(site.url), MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** A coloured letter standing in for the site's icon. */
@Composable
private fun Tile(url: String, size: Int = 36) {
    val host = Address.host(url)
    val hue = host.fold(7) { h, c -> (h * 31 + c.code) and 0xFFFF } % 360f
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 3.4f).dp)).background(if (url.isEmpty()) Color(0xFF0F3D47) else Color.hsl(hue, .5f, .4f)), Alignment.Center) {
        if (url.isEmpty()) Icon(Icons.mark, null, Modifier.size((size * .6f).dp), Color.White)
        else Text(host.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size * .42f).sp)
    }
}

@Composable
internal fun OneLine(text: String, style: TextStyle, color: Color = Color.Unspecified, modifier: Modifier = Modifier) =
    Text(text, modifier, color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)

// Bottom bar

@Composable
private fun Bar(tab: Tab, count: Int, clear: Boolean, downloads: Downloads, show: (Panel) -> Unit, reload: () -> Unit, address: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(if (clear) Color.Transparent else colors.background)) {
        if (tab.progress < 100) LinearProgressIndicator({ tab.progress / 100f }, Modifier.fillMaxWidth().height(2.dp), trackColor = Color.Transparent, drawStopIndicator = {}, gapSize = 0.dp)
        else Spacer(Modifier.height(2.dp))
        Row(Modifier.padding(10.dp, 6.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface({ show(Panel.SEARCH) }, Modifier.weight(1f).fillMaxHeight().then(address).semantics { contentDescription = "Address and search" }, shape = CircleShape, color = colors.surface) {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (tab.url.isEmpty()) {
                        Icon(Icons.find, null, Modifier.size(20.dp), colors.onSurfaceVariant)
                        OneLine("Search or type an address", MaterialTheme.typography.bodyLarge, colors.onSurfaceVariant, Modifier.padding(start = 10.dp, end = 16.dp))
                    } else {
                        val safe = tab.secure
                        if (Address.isWeb(tab.url)) Icon(if (safe) Icons.lock else Icons.open, if (safe) "Encrypted" else "Not encrypted", Modifier.size(18.dp), if (safe) colors.onSurfaceVariant else colors.error)
                        OneLine(Address.host(tab.url), MaterialTheme.typography.bodyLarge, colors.onSurface, Modifier.weight(1f).padding(start = 8.dp))
                        IconButton(reload) { Icon(if (tab.progress < 100) Icons.close else Icons.reload, if (tab.progress < 100) "Stop" else "Reload", Modifier.size(20.dp), colors.onSurfaceVariant) }
                    }
                }
            }
            Going(downloads) { show(Panel.DOWNLOADS) }
            Spacer(Modifier.width(6.dp))
            Surface({ show(Panel.TABS) }, Modifier.size(48.dp).semantics { contentDescription = "$count open tabs" }, shape = CircleShape, color = colors.surface) {
                Box(contentAlignment = Alignment.Center) {
                    Box(Modifier.size(24.dp).border(1.8.dp, colors.onSurface, RoundedCornerShape(7.dp)), Alignment.Center) {
                        Text(if (count > 99) "∞" else "$count", fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Surface({ show(Panel.MENU) }, Modifier.size(48.dp), shape = CircleShape, color = colors.surface) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.menu, "Menu", Modifier.size(22.dp), colors.onSurface)
                }
            }
        }
    }
}

/** The sign that something is downloading: a ring that fills, then a tick for a few seconds. */
@Composable
private fun Going(downloads: Downloads, click: () -> Unit) {
    val now = downloads.list.filter { it.step == Step.ACTIVE || it.step == Step.CHECKING }
    val ended = downloads.ended
    LaunchedEffect(ended) {
        delay(6000)
        if (downloads.ended === ended) downloads.ended = null
    }
    if (now.isEmpty() && ended == null) return
    val colors = MaterialTheme.colorScheme
    val known = now.isNotEmpty() && now.all { it.total > 0 }
    val part = if (known) (now.sumOf { it.received }.toFloat() / now.sumOf { it.total }).coerceIn(0f, 1f) else 0f
    val bad = ended?.step == Step.FAILED
    val words = if (now.isEmpty()) (if (bad) "Download stopped" else "Download saved") else if (known) "Downloading, ${(part * 100).toInt()} percent" else "Downloading"
    Spacer(Modifier.width(6.dp))
    Surface(click, Modifier.size(48.dp).semantics { contentDescription = words }, shape = CircleShape, color = colors.primaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            val ring = Modifier.size(42.dp)
            when {
                now.isEmpty() -> Icon(if (bad) Icons.close else Icons.tick, null, Modifier.size(22.dp), if (bad) colors.error else colors.onPrimaryContainer)
                known -> {
                    CircularProgressIndicator({ part }, ring, strokeWidth = 3.dp, gapSize = 0.dp)
                    Text("${(part * 100).toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.onPrimaryContainer)
                }
                else -> {
                    CircularProgressIndicator(ring, strokeWidth = 3.dp)
                    Icon(Icons.load, null, Modifier.size(18.dp), colors.onPrimaryContainer)
                }
            }
        }
    }
}

@Composable
private fun FindBar(tab: Tab, close: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var found by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun look(flags: Int, needle: String? = null) {
        val finder = tab.session?.finder ?: return
        if (text.isEmpty()) { finder.clear(); found = ""; return }
        finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL)
        finder.find(needle, flags).accept { r -> found = if (r == null || !r.found) "None" else if (r.total > 0) "${r.current}/${r.total}" else "" }
    }
    DisposableEffect(tab) { onDispose { tab.session?.finder?.clear() } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Line(text, { text = it; look(GeckoSession.FINDER_FIND_FORWARD, it) }, "Find on this page", Modifier.weight(1f).focusRequester(focus)) { look(GeckoSession.FINDER_FIND_FORWARD) }
            Text(found, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Tool(Icons.up, "Previous") { look(GeckoSession.FINDER_FIND_BACKWARDS) }
            Tool(Icons.down, "Next") { look(GeckoSession.FINDER_FIND_FORWARD) }
            Tool(Icons.close, "Close", close)
        }
    }
}

@Composable
private fun Line(value: String, change: (String) -> Unit, hint: String, modifier: Modifier, done: () -> Unit) {
    BasicTextField(
        value, change, modifier, singleLine = true, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { done() }),
        decorationBox = { field -> Box { if (value.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant); field() } },
    )
}

@Composable
internal fun Tool(icon: ImageVector, label: String, enabled: Boolean = true, click: () -> Unit) =
    IconButton(click, enabled = enabled) { Icon(icon, label, Modifier.size(22.dp)) }

@Composable
internal fun Tool(icon: ImageVector, label: String, click: () -> Unit) = Tool(icon, label, true, click)

// Address field

@Composable
private fun Search(browser: Browser, close: () -> Unit) {
    val tab = browser.active
    val colors = MaterialTheme.colorScheme
    var text by remember { mutableStateOf(TextFieldValue(tab.url, TextRange(0, tab.url.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go(to: String) { browser.type(to); close() }
    val found = if (text.text == tab.url) emptyList() else browser.store.suggest(text.text, 12)
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            // Nearest the thumb: the best match sits just above the field.
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
                val typed = text.text.trim()
                if (typed.isNotEmpty() && typed != tab.url) item {
                    val search = !Address.isWeb(typed) && !Address.looksLikeHost(typed)
                    Entry(typed, if (search) "Search with ${browser.store.settings.engine}" else "Open this address", { Round(if (search) Icons.find else Icons.forward) }) { go(typed) }
                }
                items(found, { it.url }) { Entry(it.title.ifEmpty { Address.host(it.url) }, Address.host(it.url), { Tile(it.url) }) { browser.go(tab, it.url); close() } }
            }
            Surface(Modifier.padding(10.dp).fillMaxWidth(), shape = CircleShape, color = colors.surface, border = androidx.compose.foundation.BorderStroke(2.dp, colors.primary)) {
                Row(Modifier.height(50.dp).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        text, { text = it }, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Address field" }, singleLine = true, cursorBrush = SolidColor(colors.primary),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (text.text.isNotBlank()) go(text.text) }),
                        decorationBox = { field -> Box { if (text.text.isEmpty()) OneLine("Search or type an address", MaterialTheme.typography.bodyLarge, colors.onSurfaceVariant); field() } },
                    )
                    Tool(Icons.close, if (text.text.isEmpty()) "Close" else "Clear") { if (text.text.isEmpty()) close() else text = TextFieldValue("") }
                }
            }
        }
    }
}

@Composable
private fun Round(icon: ImageVector) = Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
    Icon(icon, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Entry(title: String, detail: String, start: @Composable () -> Unit, end: (@Composable () -> Unit)? = null, hold: (() -> Unit)? = null, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = hold, onClick = click).padding(20.dp, 9.dp, if (end == null) 20.dp else 8.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
        start()
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            OneLine(title, MaterialTheme.typography.bodyLarge, MaterialTheme.colorScheme.onSurface)
            OneLine(detail, MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant)
        }
        end?.invoke()
    }
}

@Composable
private fun Entry(title: String, detail: String, start: @Composable () -> Unit, click: () -> Unit) = Entry(title, detail, start, null, null, click)

// Full pages

@Composable
internal fun Full(title: String, close: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, body: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(6.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tool(Icons.back, "Back", close)
                Text(title, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleLarge)
                actions()
            }
            body()
        }
    }
}

@Composable
internal fun Nothing(text: String) = Text(text, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Tabs(browser: Browser, close: () -> Unit) {
    var private by remember { mutableStateOf(browser.active.private) }
    val shown = browser.tabs.filter { it.private == private }
    val colors = MaterialTheme.colorScheme
    Full("Tabs", close, {
        if (shown.size > 1) Tool(Icons.trash, "Close all of these") { browser.closeAll(private) }
        Tool(Icons.plus, "New tab") { newTab(browser, private); close() }
    }) {
        Row(Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
            for ((value, name) in listOf(false to "Open", true to "Private")) FilterChip(private == value, { private = value }, { Text(name) })
        }
        if (shown.isEmpty()) Nothing(if (private) "No private tabs. Tap + to open one." else "No open tabs. Tap + to open one.")
        LazyVerticalGrid(GridCells.Adaptive(155.dp), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shown, { it.id }) { tab ->
                val on = tab === browser.active
                Surface(
                    { browser.select(tab); close() }, Modifier.animateItem(), shape = RoundedCornerShape(18.dp), color = if (on) colors.primaryContainer else colors.surfaceContainerHigh,
                    border = if (on) androidx.compose.foundation.BorderStroke(2.dp, colors.primary) else null,
                ) {
                    Column(Modifier.padding(start = 14.dp, bottom = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Tile(tab.url, 30)
                            Spacer(Modifier.weight(1f))
                            IconButton({ browser.close(tab) }) { Icon(Icons.close, "Close " + tab.label, Modifier.size(18.dp)) }
                        }
                        Text(tab.label, Modifier.padding(end = 14.dp, top = 6.dp), style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        OneLine(if (tab.url.isEmpty()) "Home" else Address.host(tab.url), MaterialTheme.typography.bodySmall, colors.onSurfaceVariant, Modifier.padding(end = 14.dp, top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Bookmarks(browser: Browser, close: () -> Unit) = Full("Bookmarks", close) {
    val marks = browser.store.marks
    if (marks.isEmpty()) Nothing("Nothing saved yet. On a page, open the menu and tap Save.")
    LazyColumn {
        items(marks, { it.url }) { mark ->
            Entry(mark.title, Address.host(mark.url), { Tile(mark.url) }, { Tool(Icons.close, "Remove " + mark.title) { browser.store.toggleMark(mark.url, mark.title) } }) {
                browser.go(browser.active, mark.url)
                close()
            }
        }
    }
}

@Composable
private fun HistoryList(browser: Browser, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val words = query.trim().lowercase()
    val shown = browser.store.history.filter { words in it.url.lowercase() || words in it.title.lowercase() }
    Full("History", close) {
        Surface(Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp).fillMaxWidth(), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Line(query, { query = it }, "Search history", Modifier.padding(18.dp, 12.dp)) {}
        }
        if (shown.isEmpty()) Nothing(if (query.isEmpty()) "Pages you visit will be listed here." else "No page matches.")
        LazyColumn {
            items(shown, { it.url }) { visit ->
                val ago = DateUtils.getRelativeTimeSpanString(visit.at).toString()
                Entry(visit.title.ifEmpty { Address.host(visit.url) }, Address.host(visit.url) + " · " + ago, { Tile(visit.url) }, { Tool(Icons.close, "Remove from history") { browser.store.forget(visit.url) } }) {
                    browser.go(browser.active, visit.url)
                    close()
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(browser: Browser, makeDefault: () -> Unit, close: () -> Unit) {
    val s = browser.store.settings
    val colors = MaterialTheme.colorScheme
    var deleting by remember { mutableStateOf(false) }
    Full("Settings", close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Heading("Home page")
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                SCENES.forEach { (key, name) ->
                    val on = key == s.scene
                    Column(Modifier.weight(1f).selectable(on, role = Role.RadioButton) { browser.change(s.copy(scene = key)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(.56f).clip(RoundedCornerShape(12.dp)).background(colors.background).border(if (on) 3.dp else 1.dp, if (on) colors.primary else colors.outlineVariant, RoundedCornerShape(12.dp))) {
                            if (key != "plain") Scene(key, colors.surface.red < .5f, small = true)
                        }
                        Text(name, Modifier.padding(top = 6.dp), fontSize = 11.sp, lineHeight = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = if (on) FontWeight.Bold else null)
                    }
                }
            }
            Heading("Theme")
            Choices(linkedMapOf("system" to "Auto", "light" to "Light", "dark" to "Dark"), s.theme) { browser.change(s.copy(theme = it)) }
            Heading("Search with")
            Choices(Address.ENGINES.mapValues { it.key }, s.engine) { browser.change(s.copy(engine = it)) }
            Heading("Privacy")
            Flip("Ghostery", "Blocks ads, trackers and cookie pop-ups. While on, it sends anonymous statistics about trackers to WhoTracks.Me, which it does not let you switch off.", s.ghostery) { browser.change(s.copy(ghostery = it)) }
            Flip("Let sites that insist show their ads", "When a page refuses to open while ads are blocked, Aleyo stops its own blocking on that site and loads it again.", s.unblockWhenAsked) { browser.change(s.copy(unblockWhenAsked = it)) }
            Flip("Block trackers", "The engine's own protection, besides Ghostery. Switch both off if a site looks broken.", s.blockTrackers) { browser.change(s.copy(blockTrackers = it)) }
            OutlinedButton({ deleting = true }, Modifier.padding(top = 8.dp)) { Text("Delete browsing data", color = colors.error) }
            Heading("Downloads")
            Flip("Use several connections for big files", "Helps most where a site limits the speed of each connection.", s.fastDownloads) { browser.change(s.copy(fastDownloads = it)) }
            if (s.fastDownloads) Choices(linkedMapOf("4" to "4 connections", "8" to "8", "16" to "16"), s.connections.toString()) { browser.change(s.copy(connections = it.toInt())) }
            Flip("Keep sharing torrents after they finish", "Uses your data for uploading until you stop it.", s.shareTorrents) { browser.change(s.copy(shareTorrents = it)) }
            Heading("TV remote")
            Choices(linkedMapOf("auto" to "On TVs", "on" to "Always", "off" to "Never"), s.remote) { browser.change(s.copy(remote = it)) }
            Text("The arrows move a pointer over the page and OK clicks. Hold OK for the link menu. Push past an edge to scroll, or up at the top of a page to reach the address bar.", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Heading("Phone")
            OutlinedButton(makeDefault) { Text("Make Aleyo my default browser") }
            Text("Aleyo ${BuildConfig.VERSION_NAME}. Web pages by GeckoView ${org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION}, the engine of Firefox (Mozilla Public License 2.0). Fast downloads by the engine of Mister Download Manager by Ahmed Nefzaoui (GPL-3.0), torrents by librqbit (Apache 2.0).", Modifier.padding(vertical = 24.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    if (deleting) DeleteData(browser) { deleting = false }
}

@Composable
private fun Flip(name: String, note: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = change).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(name)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }
}

@Composable
internal fun Heading(text: String) = Text(text, Modifier.padding(top = 22.dp, bottom = 10.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Choices(all: Map<String, String>, now: String, pick: (String) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    all.forEach { (key, name) -> FilterChip(key == now, { pick(key) }, { Text(name) }) }
}

@Composable
private fun DeleteData(browser: Browser, close: () -> Unit) {
    val picks = remember { mutableStateMapOf("history" to true, "cookies" to true, "cache" to true) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Delete browsing data") },
        text = {
            Column {
                for ((key, name, note) in listOf(Triple("history", "History", "Pages you visited and the list of finished downloads"), Triple("cookies", "Cookies and site data", "Signs you out of most sites"), Triple("cache", "Cache", "Saved copies of pictures and files"))) {
                    Row(Modifier.fillMaxWidth().toggleable(picks[key] == true, role = Role.Checkbox) { picks[key] = it }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(picks[key] == true, null)
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(name, color = MaterialTheme.colorScheme.onSurface)
                            Text(note, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text("From all time. This cannot be undone. Bookmarks and downloaded files stay.", Modifier.padding(top = 10.dp))
            }
        },
        confirmButton = { TextButton({ browser.clearData(picks["history"] == true, picks["cookies"] == true, picks["cache"] == true); close() }, enabled = picks.values.any { it }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

// Menus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Menu(browser: Browser, show: (Panel) -> Unit, find: () -> Unit) {
    val tab = browser.active
    val page = Address.isWeb(tab.url)
    val context = LocalContext.current
    val close = { show(Panel.NONE) }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            if (page) {
                val marked = browser.store.isMarked(tab.url)
                Row(Modifier.fillMaxWidth().padding(12.dp, 0.dp, 12.dp, 8.dp), Arrangement.SpaceEvenly) {
                    Quick(Icons.forward, "Forward", tab.canForward) { tab.session?.goForward(); close() }
                    Quick(Icons.bookmark, if (marked) "Saved" else "Save", on = marked) { browser.store.toggleMark(tab.url, tab.title) }
                    Quick(Icons.share, "Share") { share(context, tab.url); close() }
                    Quick(Icons.find, "Find") { find() }
                }
                HorizontalDivider()
            }
            Item(Icons.plus, "New tab") { newTab(browser, false); close() }
            Item(Icons.moon, "New private tab") { newTab(browser, true); close() }
            Item(Icons.bookmark, "Bookmarks") { show(Panel.BOOKMARKS) }
            Item(Icons.clock, "History") { show(Panel.HISTORY) }
            if (page) Item(Icons.screen, if (tab.desktop) "Show the phone site" else "Show the desktop site") { browser.toggleDesktop(); close() }
            val busy = browser.downloads.list.count { it.busy }
            Item(Icons.load, if (busy > 0) "Downloads ($busy running)" else "Downloads") { show(Panel.DOWNLOADS) }
            if (browser.ghostery.ready) Item(Icons.shield, "Ghostery" + browser.ghostery.badge.let { if (it.isEmpty()) "" else " ($it blocked here)" }) { close(); browser.ghostery.click() }
            Item(Icons.settings, "Settings") { show(Panel.SETTINGS) }
        }
    }
}

@Composable
private fun Quick(icon: ImageVector, name: String, enabled: Boolean = true, on: Boolean = false, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(enabled, role = Role.Button, onClick = click).padding(12.dp, 8.dp).width(58.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val ink = if (on) colors.primary else if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .35f)
        Icon(icon, null, Modifier.size(22.dp), ink)
        Text(name, Modifier.padding(top = 5.dp), color = ink, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun Item(icon: ImageVector, name: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click).padding(24.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(name, Modifier.padding(start = 18.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

/** The window of an extension's button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtensionSheet(session: GeckoSession, close: () -> Unit) {
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), sheetGesturesEnabled = false) {
        // Drawn into the sheet itself: a separate surface would sit behind it.
        AndroidView(
            { context -> GeckoView(context).apply { setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW); setSession(session) } },
            Modifier.fillMaxWidth().fillMaxHeight(.82f),
            onRelease = { it.releaseSession() },
        )
    }
}

/** After a long press on a link or picture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PressMenu(browser: Browser, target: Target) {
    val context = LocalContext.current
    val tab = browser.active
    val close = { browser.target = null }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            OneLine(target.text.trim().ifEmpty { target.link ?: target.image.orEmpty() }, MaterialTheme.typography.titleSmall, modifier = Modifier.padding(24.dp, 0.dp))
            OneLine(target.link ?: target.image.orEmpty(), MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.padding(24.dp, 2.dp, 24.dp, 8.dp))
            target.link?.let { link ->
                Item(Icons.plus, "Open in a new tab") { browser.open(link, tab.private, background = true, opener = tab); browser.notice = Notice("Opened in a new tab"); close() }
                if (!tab.private) Item(Icons.moon, "Open in a private tab") { browser.open(link, true); close() }
                Item(Icons.bookmark, "Copy link") { copy(context, link); close() }
                Item(Icons.share, "Share link") { share(context, link); close() }
            }
            target.image?.let { image ->
                Item(Icons.down, "Save picture") { browser.savePicture(image); close() }
                Item(Icons.screen, "Open picture in a new tab") { browser.open(image, tab.private, opener = tab); close() }
            }
        }
    }
}

private fun copy(context: Context, text: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", text))

@Composable
private fun NoticeBar(browser: Browser, modifier: Modifier) {
    val notice = browser.notice ?: return
    LaunchedEffect(notice) {
        delay(if (notice.label != null) 6000 else 3500)
        browser.notice = null
    }
    Snackbar(
        modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp, 0.dp, 12.dp, 72.dp),
        action = notice.label?.let { label ->
            { TextButton({ browser.notice = null; notice.act() }) { Text(label, color = MaterialTheme.colorScheme.inversePrimary) } }
        },
    ) { Text(notice.text, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

/** Back from a new tab that is still empty returns to the tab it was opened from. */
private fun newTab(browser: Browser, private: Boolean) {
    val from = browser.active
    browser.open(private = private).opener = from
}
