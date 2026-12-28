package app.aleyo

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import android.content.pm.ActivityInfo
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    val browser get() = (application as AleyoApp).browser

    private var onFiles: ((List<Uri>) -> Unit)? = null
    private var onSystem: ((Boolean) -> Unit)? = null
    private val oneFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { gotFiles(listOfNotNull(it)) }
    private val manyFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { gotFiles(it) }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { all ->
        // Coarse location alone is enough for a site.
        onSystem?.invoke(all.values.any { it } && all.none { (name, ok) -> !ok && "LOCATION" !in name })
        onSystem = null
    }
    private val role = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        browser.prompts = Prompts(this)
        browser.tv = isTelevision(this)
        if (savedInstanceState == null) take(intent)
        browser.wake()
        setContent { Aleyo(browser, this::makeDefault) }
        // After the first picture is up, so that opening stays quick.
        window.decorView.postDelayed({ browser.begin() }, 600)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        browser.pointer.handle(browser, event) || super.dispatchKeyEvent(event)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        if (intent?.action == DownloadService.SHOW) return browser.downloads.show()
        if (intent?.action == Intent.ACTION_VIEW) {
            val data = intent.data
            if (data?.scheme == "magnet") return browser.downloads.magnet(data.toString(), false).let {}
            if (data?.scheme == "content") return browser.downloads.torrentFile(data, false)
        }
        val text = addressIn(intent) ?: return
        val url = Address.resolve(text, browser.store.settings.engine)
        val here = browser.active
        if (here.url.isEmpty() && !here.private) browser.go(here, url) else browser.open(url)
    }

    override fun onStart() {
        super.onStart()
        browser.wake()
    }

    override fun onStop() {
        browser.save()
        browser.downloads.save()
        super.onStop()
    }

    override fun onDestroy() {
        gotFiles(emptyList())
        onSystem?.invoke(false)
        if (isFinishing || !isChangingConfigurations) browser.prompts = null
        super.onDestroy()
    }

    /** Matches the phone's own bars to what is on screen. */
    fun dress(dark: Boolean, private: Boolean, fullscreen: Boolean, wideVideo: Boolean = false) {
        requestedOrientation = if (wideVideo) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val clear = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
        enableEdgeToEdge(style, style)
        // Keeps private pages out of screenshots and the recent apps list.
        if (private) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun pickFiles(many: Boolean, types: Array<String>, then: (List<Uri>) -> Unit) {
        gotFiles(emptyList())
        onFiles = then
        runCatching { if (many) manyFiles.launch(types) else oneFile.launch(types) }.onFailure { gotFiles(emptyList()) }
    }

    private fun gotFiles(all: List<Uri>) {
        val then = onFiles
        onFiles = null
        then?.invoke(all)
    }

    fun askSystem(wanted: Array<String>, then: (Boolean) -> Unit) {
        onSystem?.invoke(false)
        onSystem = then
        permissions.launch(wanted)
    }

    /** What Android wants before a file can be saved. */
    fun readyToSave(then: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            return (browser.prompts ?: return then(false)).system(listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                if (!it) browser.notice = Notice("Aleyo needs storage access to save files.")
                then(it)
            }
        }
        // For the progress notification. Downloads work without it, so ask once.
        val asked = getPreferences(MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !asked.getBoolean("notify", false) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            asked.edit().putBoolean("notify", true).apply()
            return askSystem(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) { then(true) }
        }
        then(true)
    }

    private fun makeDefault() {
        val roles = getSystemService(RoleManager::class.java)
        if (roles.isRoleHeld(RoleManager.ROLE_BROWSER)) browser.notice = Notice("Aleyo is already your default browser.")
        else role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
    }
}
