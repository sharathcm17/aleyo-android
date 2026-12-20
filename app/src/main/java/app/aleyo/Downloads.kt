package app.aleyo

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.SystemClock
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

enum class Step { ACTIVE, PAUSED, DONE, FAILED, CHECKING, SHARING }

/** One line in the list of downloads. */
class Load(val id: Long, path: File, val kind: Kind, val private: Boolean) {
    /** PLAIN: one connection, through the browser engine. FAST and TORRENT: the Rust engines. */
    enum class Kind { PLAIN, FAST, TORRENT }

    var file by mutableStateOf(path)
    var kindNow by mutableStateOf(kind)
    var step by mutableStateOf(Step.ACTIVE)
    var received by mutableLongStateOf(0)
    var total by mutableLongStateOf(0)
    /** Bytes a second. */
    var speed by mutableDoubleStateOf(0.0)
    var parts by mutableIntStateOf(0)
    var up by mutableDoubleStateOf(0.0)
    var peers by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    /** Where it comes from; empty if it cannot be asked for again. */
    var url = ""
    var referrer = ""
    /** The server's name for this exact version of the file. */
    var etag = ""

    val torrent get() = kindNow == Kind.TORRENT
    val busy get() = step == Step.ACTIVE || step == Step.CHECKING || step == Step.SHARING
    val again get() = kindNow != Kind.PLAIN || url.isNotEmpty()

    private var since = SystemClock.elapsedRealtime()
    private var before = 0L

    fun update(got: Long, of: Long, now: Step) {
        val time = SystemClock.elapsedRealtime()
        if (now != step || got < before) {
            speed = 0.0
            since = time
            before = got
        } else if (time - since >= 900) {
            val latest = (got - before) * 1000.0 / (time - since)
            speed = if (speed == 0.0) latest else speed * .6 + latest * .4
            since = time
            before = got
        }
        received = got
        total = of
        step = now
    }
}

/** A torrent the user has not agreed to yet. */
data class Asking(
    val name: String,
    val magnet: String?,
    val private: Boolean,
    val looking: Boolean = false,
    val files: List<TorrentFile>? = null,
    val error: String? = null,
)

data class TorrentFile(val at: Int, val name: String, val size: Long)

/**
 * Files on their way into the phone's Download folder. Works like the desktop:
 * big files use several connections when the site allows it, anything else comes
 * through the browser engine, and unfinished ones can continue after a restart.
 * All changes happen on the main thread.
 */
class Downloads(
    private val context: Context,
    private val store: Store,
    private val tell: (Notice) -> Unit,
    /** Asks for part of a file again, with the site's cookies. */
    private val fetch: (url: String, referrer: String, private: Boolean, headers: Map<String, String>) -> GeckoResult<WebResponse>,
) {
    val list = mutableStateListOf<Load>()
    var asking by mutableStateOf<Asking?>(null)
        private set
    /** What finished or failed last, until it has been shown for a moment. */
    var ended by mutableStateOf<Load?>(null)
    /** Shows the Downloads page. Set by the window. */
    var show: () -> Unit = {}
    val busy get() = list.any { it.busy }

    private val main = Handler(context.mainLooper)
    private val engines = Core.start(context, store.settings.shareTorrents) { news -> main.post { hear(news) } }
    private var next = System.currentTimeMillis()
    /** Plain downloads being written; taking one out stops it. */
    private val writing = HashMap<Long, Writer>()
    private val waiting = HashMap<Long, LinkedBlockingQueue<Boolean>>()

    private class Writer(val from: InputStream) {
        @Volatile var stopped = false
    }

    init {
        restore()
    }

    @Suppress("DEPRECATION") // The folder itself is needed: engines write many parts of one file.
    private val folder: File get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    // Files

    fun start(response: WebResponse, referrer: String, private: Boolean) {
        val body = response.body ?: return tell(Notice("This file could not be downloaded."))
        val name = nameOf(response.uri, response.headers)
        val packed = header(response.headers, "content-encoding")?.let { it != "identity" } == true
        val size = if (packed) 0 else header(response.headers, "content-length")?.toLongOrNull() ?: 0
        folder.mkdirs()
        val load = Load(next++, free(name), Load.Kind.PLAIN, private)
        load.total = size
        if (Address.isWeb(response.uri)) load.url = response.uri
        load.referrer = referrer
        load.etag = if (packed) "" else header(response.headers, "etag")?.takeIf { !it.startsWith("W/") }.orEmpty()
        list.add(0, load)
        tell(Notice("Downloading $name", label = "Show", act = show))
        DownloadService.wake(context)

        val several = engines && store.settings.fastDownloads && size >= WORTH_IT && load.url.isNotEmpty()
        if (!several) return write(load, body, false)
        // The engine's own reply waits unread while the fast one is tried.
        val answer = LinkedBlockingQueue<Boolean>()
        waiting[load.id] = answer
        val source = JSONObject().put("url", load.url).put("path", load.file.path).put("size", size)
            .put("referer", referer(referrer, load.url) ?: JSONObject.NULL).put("agent", GeckoSession.getDefaultUserAgent())
        Core.ask("start", "id" to load.id, "source" to source, "connections" to store.settings.connections, "private" to private)
        thread(name = "fast?") {
            answer.poll(15, TimeUnit.SECONDS)
            main.post {
                waiting.remove(load.id)
                if (load.kindNow == Load.Kind.FAST || load !in list) {
                    runCatching { body.close() }
                } else {
                    Core.ask("cancel", "id" to load.id)
                    if (load.step == Step.ACTIVE) write(load, body, false) else runCatching { body.close() }
                }
            }
        }
    }

    /** Saves through the browser engine, on one connection. */
    private fun write(load: Load, body: InputStream, append: Boolean) {
        val writer = Writer(body)
        writing[load.id] = writer
        val part = part(load.file)
        thread(name = "download") {
            var got = if (append) part.length() else 0
            val result = runCatching {
                var told = 0L
                body.use { from ->
                    FileOutputStream(part, append).use { to ->
                        val buffer = ByteArray(1 shl 16)
                        while (!writer.stopped) {
                            val n = from.read(buffer)
                            if (n < 0) break
                            to.write(buffer, 0, n)
                            got += n
                            val now = SystemClock.elapsedRealtime()
                            if (now - told > 250) {
                                told = now
                                main.post { if (writing[load.id] === writer) load.update(got, load.total, Step.ACTIVE) }
                            }
                        }
                        to.fd.sync()
                    }
                }
                if (!writer.stopped && load.total > 0 && got != load.total) throw IOException("The connection ended early.")
            }
            main.post {
                if (writing[load.id] !== writer) {
                    // Paused or cancelled meanwhile; cancelling also clears up.
                    if (load !in list) part.delete()
                    return@post
                }
                writing.remove(load.id)
                result.onSuccess {
                    load.file = if (load.file.exists()) free(load.file.name) else load.file
                    if (part.renameTo(load.file)) {
                        load.update(got, got, Step.DONE)
                        finished(load)
                    } else {
                        fail(load, "The file could not be saved in the Download folder.")
                    }
                }.onFailure { fail(load, words(it)) }
            }
        }
    }

    private fun continuePlain(load: Load) {
        val part = part(load.file)
        val have = if (load.etag.isNotEmpty()) part.length() else 0
        load.error = null
        load.update(have, load.total, Step.ACTIVE)
        DownloadService.wake(context)
        // Without a strong version name the pieces might not match, so start over.
        val headers = if (have > 0) mapOf("Range" to "bytes=$have-", "If-Range" to load.etag) else emptyMap()
        fetch(load.url, load.referrer, load.private, headers).accept({ reply ->
            val body = reply?.body
            if (load !in list || load.step != Step.ACTIVE || writing[load.id] != null) {
                runCatching { body?.close() }
            } else if (body == null || reply.statusCode !in listOf(200, 206)) {
                runCatching { body?.close() }
                fail(load, "The site answered with error ${reply?.statusCode ?: 0}. You may need to open the page again.")
            } else {
                val rest = reply.statusCode == 206 && have > 0 && header(reply.headers, "content-range")?.startsWith("bytes $have-") == true
                if (!rest) load.total = header(reply.headers, "content-length")?.toLongOrNull() ?: 0
                write(load, body, rest)
            }
        }, { if (load in list && load.step == Step.ACTIVE) fail(load, "The site could not be reached.") })
    }

    private fun fail(load: Load, why: String) {
        load.error = why
        load.update(load.received, load.total, Step.FAILED)
        ended = load
        changed()
    }

    // Buttons

    fun pause(load: Load) {
        when (load.kindNow) {
            Load.Kind.TORRENT -> Core.ask("pause_torrent", "id" to load.id)
            Load.Kind.FAST -> Core.ask("pause", "id" to load.id)
            Load.Kind.PLAIN -> {
                if (!load.again) return
                // Still finding out whether several connections work.
                waiting[load.id]?.offer(false)
                stop(load)
                load.update(part(load.file).length(), load.total, Step.PAUSED)
                changed()
            }
        }
    }

    fun pauseAll() = list.filter { it.step == Step.ACTIVE || it.step == Step.CHECKING }.forEach(::pause).also {
        list.filter { it.step == Step.SHARING }.forEach { Core.ask("stop_sharing", "id" to it.id) }
    }

    fun resume(load: Load) {
        when (load.kindNow) {
            Load.Kind.TORRENT -> Core.ask("resume_torrent", "id" to load.id)
            Load.Kind.FAST -> Core.ask("resume", "id" to load.id, "connections" to store.settings.connections)
            Load.Kind.PLAIN -> return continuePlain(load)
        }
        load.error = null
        load.update(load.received, load.total, if (load.torrent) Step.CHECKING else Step.ACTIVE)
        DownloadService.wake(context)
    }

    /** Stops it and deletes what was fetched. A finished file stays. */
    fun cancel(load: Load) {
        list.remove(load)
        when (load.kindNow) {
            Load.Kind.TORRENT -> Core.ask("cancel_torrent", "id" to load.id)
            Load.Kind.FAST -> Core.ask("cancel", "id" to load.id)
            Load.Kind.PLAIN -> if (load.step != Step.DONE) {
                if (waiting[load.id]?.offer(false) != null) Core.ask("cancel", "id" to load.id)
                if (!stop(load)) part(load.file).delete()
            }
        }
        changed()
    }

    fun stopSharing(load: Load) {
        Core.ask("stop_sharing", "id" to load.id)
    }

    private fun stop(load: Load): Boolean {
        val writer = writing.remove(load.id) ?: return false
        writer.stopped = true
        // Closing wakes a read that is waiting for the network.
        thread { runCatching { writer.from.close() } }
        return true
    }

    fun forgetFinished() {
        list.removeAll { it.step == Step.DONE }
        changed()
    }

    fun open(load: Load) {
        val file = load.file
        if (load.torrent && file.isDirectory) return folder()
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, uri ->
            main.post {
                if (uri == null) return@post tell(Notice("${file.name} is no longer there."))
                val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, typeOf(file.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(view) }.onFailure { tell(Notice("No app on this phone can open this file.")) }
            }
        }
    }

    /** The phone's own list of downloaded files. */
    fun folder() {
        runCatching { context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { tell(Notice("The files are in your phone's Download folder.")) }
    }

    // Torrents

    /** True if this was a magnet link. Nothing is contacted yet. */
    fun magnet(link: String, private: Boolean): Boolean {
        if (!link.trim().startsWith("magnet:", true)) return false
        val answer = Core.ask("magnet_name", "link" to link.trim())
        asking = if (answer.has("error")) Asking("Torrent", null, private, error = answer.getString("error")) else Asking(answer.getString("name"), link.trim(), private)
        show()
        return true
    }

    fun torrentFile(uri: Uri, private: Boolean) {
        val copy = File(context.cacheDir, "opened.torrent")
        thread(name = "torrent file") {
            val answer = runCatching {
                context.contentResolver.openInputStream(uri)!!.use { from ->
                    copy.outputStream().use { to ->
                        val buffer = ByteArray(1 shl 16)
                        var size = 0
                        while (true) {
                            val n = from.read(buffer)
                            if (n < 0) break
                            size += n
                            if (size > 20 shl 20) throw IOException("That file is too big to be a torrent file.")
                            to.write(buffer, 0, n)
                        }
                    }
                }
                Core.ask("open_torrent", "path" to copy.path)
            }.getOrElse { JSONObject().put("error", it.message ?: "That file could not be read.") }
            copy.delete()
            main.post {
                asking = if (answer.has("error")) Asking("Torrent", null, private, error = answer.getString("error")) else found(answer, null, private)
                show()
            }
        }
    }

    fun torrentFile(load: Load) = torrentFile(Uri.fromFile(load.file), load.private)

    fun lookUp() {
        val now = asking ?: return
        asking = now.copy(looking = true, error = null)
        Core.ask("look_up", "link" to now.magnet)
    }

    fun decline() {
        asking = null
        Core.ask("stop_looking")
    }

    fun startTorrent(files: List<Int>) {
        val now = asking ?: return
        val load = Load(next++, File(folder, now.name), Load.Kind.TORRENT, now.private)
        folder.mkdirs()
        val answer = Core.ask("start_torrent", "id" to load.id, "files" to JSONArray(files), "dir" to folder.path, "private" to now.private)
        if (answer.has("error")) {
            asking = now.copy(error = answer.getString("error"), files = null, magnet = null)
            return
        }
        asking = null
        load.step = Step.CHECKING
        list.add(0, load)
        DownloadService.wake(context)
        changed()
    }

    private fun found(contents: JSONObject, magnet: String?, private: Boolean): Asking {
        val all = contents.getJSONArray("files")
        val files = (0 until all.length()).map { it to all.getJSONObject(it) }.filter { !it.second.optBoolean("padding") }
        return Asking(contents.getString("name"), magnet, private, files = files.map { (i, f) -> TorrentFile(i, f.getString("name"), f.getLong("size")) })
    }

    // News from the engines

    private fun hear(news: JSONObject) {
        when (news.optString("kind")) {
            "ready" -> {
                val id = news.getLong("id")
                val load = list.find { it.id == id }
                if (load != null && load.step == Step.ACTIVE && waiting[id]?.offer(true) == true) {
                    load.kindNow = Load.Kind.FAST
                    changed()
                } else {
                    Core.ask("cancel", "id" to id)
                }
            }
            "declined" -> waiting[news.getLong("id")]?.offer(false)
            "found" -> asking = asking?.takeIf { it.looking }?.let { found(news.getJSONObject("contents"), it.magnet, it.private) } ?: asking
            "not_found" -> asking = asking?.takeIf { it.looking }?.copy(looking = false, error = news.getString("error")) ?: asking
            "progress" -> {
                val id = news.getLong("id")
                val load = list.find { it.id == id && it.kindNow != Load.Kind.PLAIN } ?: return
                val old = load.step
                val step = Step.valueOf(news.getString("state").uppercase())
                load.file = File(news.getString("path"))
                load.update(news.getLong("received"), news.getLong("total"), step)
                load.parts = news.optInt("parts")
                load.up = news.optDouble("up", 0.0)
                load.peers = news.optInt("peers")
                load.error = if (news.isNull("error")) null else news.getString("error")
                if (step != old) {
                    if (step == Step.FAILED) ended = load
                    if (step == Step.DONE) finished(load) else changed()
                }
            }
        }
    }

    private fun finished(load: Load) {
        ended = load
        MediaScannerConnection.scanFile(context, arrayOf(load.file.path), null, null)
        tell(Notice("${load.file.name} saved to Downloads", label = "Open", act = { open(load) }))
        changed()
    }

    private fun changed() {
        save()
        DownloadService.refresh()
    }

    // Between runs

    /** Private downloads are never written down. */
    fun save() {
        val left = Core.ask("unfinished")
        val plain = list.filter { !it.private && it.kindNow == Load.Kind.PLAIN && it.step != Step.DONE && it.url.isNotEmpty() }
        val done = list.filter { !it.private && it.step == Step.DONE }.take(100)
        fun json(all: List<Load>) = JSONArray(all.map {
            JSONObject().put("path", it.file.path).put("url", it.url).put("referrer", it.referrer).put("etag", it.etag).put("total", it.total).put("torrent", it.torrent)
        })
        store.saveDownloads(
            JSONObject().put("files", left.optJSONArray("files") ?: JSONArray()).put("torrents", left.optJSONArray("torrents") ?: JSONArray())
                .put("plain", json(plain)).put("done", json(done)),
        )
    }

    private fun restore() {
        val saved = store.downloads() ?: return
        fun each(name: String, use: (JSONObject) -> Unit) {
            val all = saved.optJSONArray(name) ?: return
            for (i in 0 until all.length()) runCatching { use(all.getJSONObject(i)) }
        }
        each("files") { left ->
            val source = left.getJSONObject("source")
            val load = Load(next++, File(source.getString("path")), Load.Kind.FAST, false)
            load.url = source.getString("url")
            load.update(left.getLong("received"), source.getLong("size"), Step.PAUSED)
            if (!Core.ask("restore", "id" to load.id, "left" to left).has("error")) list += load
        }
        each("torrents") { one ->
            val load = Load(next++, File(one.getString("path")), Load.Kind.TORRENT, false)
            load.update(one.getLong("received"), one.getLong("total"), Step.PAUSED)
            if (!Core.ask("restore_torrent", "id" to load.id, "saved" to one).has("error")) list += load
        }
        each("plain") { one ->
            val load = Load(next++, File(one.getString("path")), Load.Kind.PLAIN, false)
            load.url = one.getString("url")
            load.referrer = one.getString("referrer")
            load.etag = one.getString("etag")
            load.update(part(load.file).length(), one.getLong("total"), Step.PAUSED)
            list += load
        }
        each("done") { one ->
            val file = File(one.getString("path"))
            val load = Load(next++, file, if (one.getBoolean("torrent")) Load.Kind.TORRENT else Load.Kind.PLAIN, false)
            load.update(one.getLong("total"), one.getLong("total"), Step.DONE)
            if (file.exists()) list += load
        }
    }

    private fun free(name: String) = free(folder, name) { it.exists() || part(it).exists() || list.any { l -> l.file == it } }

    private fun words(e: Throwable) = when {
        e.message?.contains("ENOSPC") == true -> "The phone's storage is full."
        e.message?.contains("EACCES") == true || e.message?.contains("EPERM") == true -> "Aleyo may not write to the Download folder."
        else -> "The connection was lost."
    }

    companion object {
        /** Smaller files finish before extra connections can help. */
        const val WORTH_IT = 5L shl 20

        /** Where an unfinished file is kept. Downloads begun as Fernway have the old ending. */
        fun part(file: File) = File(file.path + ".fernway").takeIf(File::exists) ?: File(file.path + ".aleyo")

        fun header(headers: Map<String, String>, name: String) = headers.entries.find { it.key.equals(name, true) }?.value

        fun nameOf(url: String, headers: Map<String, String>): String =
            clean(URLUtil.guessFileName(url, header(headers, "content-disposition"), header(headers, "content-type")?.substringBefore(';')?.trim()))

        /** Never lets a site choose a folder or a hidden name. */
        fun clean(name: String) = name.replace(Regex("""[/\\:*?"<>|\p{Cntrl}]"""), "_").trimStart('.').takeLast(120).ifEmpty { "download" }

        fun typeOf(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

        /** `name`, or "name (2)" and so on if that is taken. */
        fun free(folder: File, name: String, taken: (File) -> Boolean): File {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            return generateSequence(1) { it + 1 }.map { File(folder, if (it == 1) name else name.take(dot) + " ($it)" + name.drop(dot)) }.first { !taken(it) }
        }

        /**
         * What a browser sends as Referer: the full page to its own site, only
         * the site to others, and nothing from https to http.
         */
        fun referer(page: String, file: String): String? {
            if (!Address.isWeb(page)) return null
            val from = runCatching { URI(page) }.getOrNull() ?: return null
            val to = runCatching { URI(file) }.getOrNull() ?: return null
            if (from.scheme.equals("https", true) && to.scheme.equals("http", true)) return null
            fun origin(u: URI) = u.scheme.lowercase() + "://" + u.host.orEmpty().lowercase() + if (u.port > 0) ":${u.port}" else ""
            if (origin(from) != origin(to)) return origin(from) + "/"
            return origin(from) + from.rawPath.orEmpty().ifEmpty { "/" } + from.rawQuery?.let { "?$it" }.orEmpty()
        }

        fun size(n: Number): String {
            val v = n.toDouble()
            return when {
                v < 1e3 -> "${v.toInt()} bytes"
                v < 1e6 -> "${(v / 1e3).toInt()} KB"
                v < 1e9 -> String.format(java.util.Locale.ROOT, "%.1f MB", v / 1e6)
                else -> String.format(java.util.Locale.ROOT, "%.2f GB", v / 1e9)
            }
        }
    }
}
