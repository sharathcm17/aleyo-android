package app.aleyo

import android.Manifest
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.BasePrompt
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import java.util.Calendar
import java.util.Locale

/** Questions from pages and to the user, as plain system dialogs. Belongs to one window. */
class Prompts(private val activity: MainActivity) {
    private val gap = (20 * activity.resources.displayMetrics.density).toInt()

    private fun builder(title: String?, message: String?) = AlertDialog.Builder(activity).apply {
        if (!title.isNullOrEmpty()) setTitle(title)
        if (!message.isNullOrEmpty()) setMessage(message)
    }

    /** Every way of closing the dialog must answer the page, or it hangs. */
    private fun ask(prompt: BasePrompt, title: String?, message: String?, build: AlertDialog.Builder.(answer: (PromptResponse) -> Unit) -> Unit): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        val answer = { response: PromptResponse -> result.complete(response) }
        if (activity.isFinishing) return GeckoResult.fromValue(prompt.dismiss())
        builder(title, message).apply { build(answer) }
            .setOnDismissListener { if (!prompt.isComplete) result.complete(prompt.dismiss()) }
            .show()
        return result
    }

    private fun padded(vararg views: View) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(gap, gap / 2, gap, 0)
        views.forEach(::addView)
    }

    private fun field(hint: String, value: String?, type: Int) = EditText(activity).apply {
        this.hint = hint
        setText(value.orEmpty())
        inputType = type
    }

    fun alert(p: PromptDelegate.AlertPrompt) = ask(p, p.title, p.message) { setPositiveButton("OK", null) }

    fun button(p: PromptDelegate.ButtonPrompt) = ask(p, p.title, p.message) { answer ->
        setPositiveButton("OK") { _, _ -> answer(p.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }
        setNegativeButton("Cancel") { _, _ -> answer(p.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
    }

    fun text(p: PromptDelegate.TextPrompt): GeckoResult<PromptResponse> {
        val input = field("", p.defaultValue, InputType.TYPE_CLASS_TEXT)
        return ask(p, p.title, p.message) { answer ->
            setView(padded(input))
            setPositiveButton("OK") { _, _ -> answer(p.confirm(input.text.toString())) }
            setNegativeButton("Cancel", null)
        }
    }

    fun login(p: PromptDelegate.AuthPrompt): GeckoResult<PromptResponse> {
        val options = p.authOptions
        val onlyPassword = options.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
        val name = field("User name", options.username, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        val pass = field("Password", options.password, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        return ask(p, "Sign in to " + Address.host(options.uri.orEmpty()), p.message) { answer ->
            setView(if (onlyPassword) padded(pass) else padded(name, pass))
            setPositiveButton("Sign in") { _, _ ->
                answer(if (onlyPassword) p.confirm(pass.text.toString()) else p.confirm(name.text.toString(), pass.text.toString()))
            }
            setNegativeButton("Cancel", null)
        }
    }

    /** The lists behind a page's drop-down boxes. */
    fun choice(p: PromptDelegate.ChoicePrompt): GeckoResult<PromptResponse> {
        class Line(val choice: PromptDelegate.ChoicePrompt.Choice, name: String) {
            val text = if (choice.disabled) "$name (not available)" else name
        }
        fun flat(all: Array<PromptDelegate.ChoicePrompt.Choice>, indent: String): List<Line> = all.flatMap { c ->
            val inner = c.items
            if (c.separator) emptyList() else if (inner != null) listOf(Line(c, indent + c.label)) + flat(inner, "$indent    ") else listOf(Line(c, indent + c.label))
        }
        val lines = flat(p.choices, "")
        fun usable(i: Int) = !lines[i].choice.disabled && lines[i].choice.items == null
        val labels = lines.map { it.text }.toTypedArray<CharSequence>()
        return ask(p, p.title, null) { answer ->
            if (p.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
                val on = BooleanArray(lines.size) { lines[it].choice.selected }
                setMultiChoiceItems(labels, on) { dialog, i, checked ->
                    on[i] = checked && usable(i)
                    if (checked && !usable(i)) (dialog as AlertDialog).listView.setItemChecked(i, false)
                }
                setPositiveButton("OK") { _, _ -> answer(p.confirm(lines.filterIndexed { i, _ -> on[i] }.map { it.choice.id }.toTypedArray())) }
                setNegativeButton("Cancel", null)
            } else {
                setSingleChoiceItems(labels, lines.indexOfFirst { it.choice.selected }) { dialog, i ->
                    if (usable(i)) {
                        answer(p.confirm(lines[i].choice.id))
                        dialog.dismiss()
                    }
                }
            }
        }
    }

    fun leavePage(p: PromptDelegate.BeforeUnloadPrompt) = ask(p, "Leave this page?", "What you typed here may be lost.") { answer ->
        setPositiveButton("Leave") { _, _ -> answer(p.confirm(AllowOrDeny.ALLOW)) }
        setNegativeButton("Stay") { _, _ -> answer(p.confirm(AllowOrDeny.DENY)) }
    }

    fun sendAgain(p: PromptDelegate.RepostConfirmPrompt) = ask(p, "Send the form again?", "Reloading repeats what you sent, such as an order or a message.") { answer ->
        setPositiveButton("Send again") { _, _ -> answer(p.confirm(AllowOrDeny.ALLOW)) }
        setNegativeButton("Cancel") { _, _ -> answer(p.confirm(AllowOrDeny.DENY)) }
    }

    fun popup(p: PromptDelegate.PopupPrompt) = ask(p, "Open another page?", "This site wants to open " + Address.host(p.targetUri.orEmpty()) + " in a new tab.") { answer ->
        setPositiveButton("Open") { _, _ -> answer(p.confirm(AllowOrDeny.ALLOW)) }
        setNegativeButton("Block") { _, _ -> answer(p.confirm(AllowOrDeny.DENY)) }
    }

    fun color(p: PromptDelegate.ColorPrompt): GeckoResult<PromptResponse> {
        val input = field("#rrggbb", p.defaultValue, InputType.TYPE_CLASS_TEXT)
        return ask(p, "Choose a colour", null) { answer ->
            setView(padded(input))
            setPositiveButton("OK") { _, _ ->
                val value = input.text.toString().trim()
                answer(if (Regex("#[0-9a-fA-F]{6}").matches(value)) p.confirm(value.lowercase()) else p.dismiss())
            }
            setNegativeButton("Cancel", null)
        }
    }

    fun dateTime(p: PromptDelegate.DateTimePrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        val now = Calendar.getInstance()
        val given = Regex("""\d+""").findAll(p.defaultValue.orEmpty()).map { it.value.toInt() }.toList()
        fun two(n: Int) = String.format(Locale.ROOT, "%02d", n)
        fun finish(value: String?) {
            if (!p.isComplete) result.complete(if (value == null) p.dismiss() else p.confirm(value))
        }
        fun time(hour: Int?, minute: Int?, then: (String) -> Unit) =
            TimePickerDialog(activity, { _, h, m -> then(two(h) + ":" + two(m)) }, hour ?: now[Calendar.HOUR_OF_DAY], minute ?: now[Calendar.MINUTE], true)
                .apply { setOnCancelListener { finish(null) } }.show()
        fun date(then: (Int, Int, Int) -> Unit) {
            val has = given.size >= 2 && p.type != PromptDelegate.DateTimePrompt.Type.TIME && p.type != PromptDelegate.DateTimePrompt.Type.WEEK
            DatePickerDialog(
                activity, { _, y, m, d -> then(y, m + 1, d) },
                if (has) given[0] else now[Calendar.YEAR], if (has) given[1] - 1 else now[Calendar.MONTH],
                if (has) given.getOrNull(2) ?: 1 else now[Calendar.DAY_OF_MONTH],
            ).apply { setOnCancelListener { finish(null) } }.show()
        }
        fun day(y: Int, m: Int, d: Int) = String.format(Locale.ROOT, "%04d-%02d-%02d", y, m, d)
        when (p.type) {
            PromptDelegate.DateTimePrompt.Type.TIME -> time(given.getOrNull(0), given.getOrNull(1), ::finish)
            PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> date { y, m, d -> time(given.getOrNull(3), given.getOrNull(4)) { finish(day(y, m, d) + "T" + it) } }
            PromptDelegate.DateTimePrompt.Type.MONTH -> date { y, m, d -> finish(day(y, m, d).take(7)) }
            PromptDelegate.DateTimePrompt.Type.WEEK -> date { y, m, d ->
                val date = java.time.LocalDate.of(y, m, d)
                val iso = java.time.temporal.WeekFields.ISO
                finish(String.format(Locale.ROOT, "%04d-W%02d", date.get(iso.weekBasedYear()), date.get(iso.weekOfWeekBasedYear())))
            }
            else -> date { y, m, d -> finish(day(y, m, d)) }
        }
        return result
    }

    fun files(p: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
        val result = GeckoResult<PromptResponse>()
        val many = p.type == PromptDelegate.FilePrompt.Type.MULTIPLE
        // Sites list types as "image/png" or ".pdf"; Android only knows the first kind.
        val types = p.mimeTypes.orEmpty().mapNotNull { t ->
            if (t.startsWith(".")) android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(t.drop(1).lowercase()) else t.takeIf { '/' in it }
        }.ifEmpty { listOf("*/*") }
        activity.pickFiles(many, types.toTypedArray()) { found ->
            result.complete(if (found.isEmpty()) p.dismiss() else if (many) p.confirm(activity, found.toTypedArray()) else p.confirm(activity, found[0]))
        }
        return result
    }

    // Permissions

    fun allow(p: PermissionDelegate.ContentPermission): GeckoResult<Int> {
        val wants = when (p.permission) {
            PermissionDelegate.PERMISSION_GEOLOCATION -> "know where you are"
            PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> "keep its data on this phone for good"
            PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> "play protected video"
            PermissionDelegate.PERMISSION_STORAGE_ACCESS -> "let " + Address.host(p.thirdPartyOrigin.orEmpty()) + " use its cookies here"
            PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS -> "reach other apps on this phone"
            PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS -> "reach devices on your network"
            PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_ALLOW)
            // Sound without a tap, notifications (not supported yet) and the rest.
            else -> return GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)
        }
        val result = GeckoResult<Int>()
        question(p.uri, wants) { yes ->
            result.complete(if (yes) PermissionDelegate.ContentPermission.VALUE_ALLOW else PermissionDelegate.ContentPermission.VALUE_DENY)
        }
        return result
    }

    fun media(uri: String, video: Array<PermissionDelegate.MediaSource>?, audio: Array<PermissionDelegate.MediaSource>?, callback: PermissionDelegate.MediaCallback) {
        val camera = video?.firstOrNull { it.source == PermissionDelegate.MediaSource.SOURCE_CAMERA }
        val microphone = audio?.firstOrNull { it.source == PermissionDelegate.MediaSource.SOURCE_MICROPHONE }
        if (camera == null && microphone == null) return callback.reject()
        val wants = "use your " + listOfNotNull(camera?.let { "camera" }, microphone?.let { "microphone" }).joinToString(" and ")
        question(uri, wants) { yes ->
            if (!yes) return@question callback.reject()
            system(listOfNotNull(camera?.let { Manifest.permission.CAMERA }, microphone?.let { Manifest.permission.RECORD_AUDIO })) { granted ->
                if (granted) callback.grant(camera, microphone) else callback.reject()
            }
        }
    }

    fun system(wanted: List<String>, then: (Boolean) -> Unit) {
        val missing = wanted.filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) then(true) else activity.askSystem(missing.toTypedArray(), then)
    }

    private fun question(uri: String, wants: String, then: (Boolean) -> Unit) {
        var answered = false
        val answer = { yes: Boolean -> if (!answered) { answered = true; then(yes) } }
        builder(null, "Let ${Address.host(uri)} $wants?")
            .setPositiveButton("Allow") { _, _ -> answer(true) }
            .setNegativeButton("Block") { _, _ -> answer(false) }
            .setOnDismissListener { answer(false) }.show()
    }

    // Downloads and other apps

    fun download(uri: String, headers: Map<String, String>, yes: () -> Unit, no: () -> Unit) {
        val size = Downloads.header(headers, "content-length")?.toLongOrNull()?.let { " (" + android.text.format.Formatter.formatShortFileSize(activity, it) + ")" }.orEmpty()
        builder("Download this file?", Downloads.nameOf(uri, headers) + size + "\nfrom " + Address.host(uri))
            .setPositiveButton("Download") { _, _ -> activity.readyToSave { if (it) yes() else no() } }
            .setNegativeButton("Cancel") { _, _ -> no() }
            .setOnCancelListener { no() }.show()
    }

    /** Hands an address to another app, if the user agrees. `instead` opens a web page in this tab. */
    fun leaveFor(uri: String, instead: (String) -> Unit) {
        val intent = runCatching {
            if (uri.startsWith("intent:", true)) Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        }.getOrNull() ?: return
        // A page may only reach what other apps offer to browsers.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf(Address::isWeb)
        intent.removeExtra("browser_fallback_url")
        builder("Open another app?", "This page wants to leave Aleyo.")
            .setPositiveButton("Open") { _, _ ->
                try {
                    activity.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    if (fallback != null) instead(fallback) else activity.browser.notice = Notice("No app on this phone can open that.")
                } catch (_: SecurityException) {
                    activity.browser.notice = Notice("That app does not accept links.")
                }
            }
            .setNegativeButton("Stay") { _, _ -> if (fallback != null) instead(fallback) }.show()
    }
}

/** Passes a page's questions to whichever window is open now. */
class PromptRelay(private val window: () -> Prompts?) : PromptDelegate {
    private fun <P : BasePrompt> to(p: P, show: Prompts.(P) -> GeckoResult<PromptResponse>) = window()?.show(p) ?: GeckoResult.fromValue(p.dismiss())

    override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = to(prompt, Prompts::alert)
    override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = to(prompt, Prompts::button)
    override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = to(prompt, Prompts::text)
    override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt) = to(prompt, Prompts::login)
    override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = to(prompt, Prompts::choice)
    override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) = to(prompt, Prompts::leavePage)
    override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) = to(prompt, Prompts::sendAgain)
    override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt) = to(prompt, Prompts::popup)
    override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt) = to(prompt, Prompts::color)
    override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt) = to(prompt, Prompts::dateTime)
    override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt) = to(prompt, Prompts::files)
}

class PermissionRelay(private val window: () -> Prompts?) : PermissionDelegate {
    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<String>?, callback: PermissionDelegate.Callback) {
        val w = window() ?: return callback.reject()
        w.system(permissions.orEmpty().toList()) { if (it) callback.grant() else callback.reject() }
    }

    override fun onContentPermissionRequest(session: GeckoSession, perm: PermissionDelegate.ContentPermission) =
        window()?.allow(perm) ?: GeckoResult.fromValue(PermissionDelegate.ContentPermission.VALUE_DENY)

    override fun onMediaPermissionRequest(
        session: GeckoSession, uri: String, video: Array<PermissionDelegate.MediaSource>?, audio: Array<PermissionDelegate.MediaSource>?, callback: PermissionDelegate.MediaCallback,
    ) = window()?.media(uri, video, audio, callback) ?: callback.reject()
}
