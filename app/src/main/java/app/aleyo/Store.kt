package app.aleyo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

data class Visit(val url: String, val title: String, val at: Long, val count: Int)
data class Mark(val url: String, val title: String)
data class SavedTab(val url: String, val title: String, val state: String?)

data class Settings(
    val engine: String = "DuckDuckGo",
    val theme: String = "system",
    val scene: String = "wander",
    val blockTrackers: Boolean = true,
    val ghostery: Boolean = true,
    val fastDownloads: Boolean = true,
    val connections: Int = 8,
    val shareTorrents: Boolean = false,
    val unblockWhenAsked: Boolean = true,
    /** "auto": the remote moves a pointer on TVs only; "on" or "off" on any device. */
    val remote: String = "auto",
)

/** Everything kept on the phone, as small JSON files in the app's private folder. */
class Store(private val dir: File) {
    private val writer = Executors.newSingleThreadExecutor()

    var settings by mutableStateOf(Settings())
        private set
    var history by mutableStateOf(listOf<Visit>())
        private set
    var marks by mutableStateOf(listOf<Mark>())
        private set
    val session: List<SavedTab>
    val active: Int

    init {
        read("settings")?.let { o ->
            val d = Settings()
            settings = Settings(
                o.optString("engine", d.engine), o.optString("theme", d.theme),
                o.optString("scene", d.scene).let { if (it == "hills") d.scene else it }, o.optBoolean("blockTrackers", d.blockTrackers),
                o.optBoolean("ghostery", d.ghostery), o.optBoolean("fastDownloads", d.fastDownloads), o.optInt("connections", d.connections), o.optBoolean("shareTorrents", d.shareTorrents),
                o.optBoolean("unblockWhenAsked", d.unblockWhenAsked),
                o.optString("remote", d.remote),
            )
        }
        history = read("history").list { Visit(it.getString("url"), it.optString("title"), it.getLong("at"), it.optInt("count", 1)) }
        marks = read("bookmarks").list { Mark(it.getString("url"), it.optString("title")) }
        val tabs = read("session")
        session = tabs.list { SavedTab(it.getString("url"), it.optString("title"), it.optString("state").ifEmpty { null }) }
        active = tabs?.optInt("active") ?: 0
    }

    fun change(new: Settings) {
        settings = new
        write(
            "settings",
            JSONObject().put("engine", new.engine).put("theme", new.theme).put("scene", new.scene).put("blockTrackers", new.blockTrackers)
                .put("ghostery", new.ghostery).put("fastDownloads", new.fastDownloads).put("connections", new.connections).put("shareTorrents", new.shareTorrents)
                .put("unblockWhenAsked", new.unblockWhenAsked)
                .put("remote", new.remote),
        )
    }

    fun visit(url: String, title: String, at: Long) {
        val old = history.find { it.url == url }
        history = (listOf(Visit(url, title.ifEmpty { old?.title.orEmpty() }, at, (old?.count ?: 0) + 1)) + history.filter { it.url != url }).take(HISTORY_CAP)
        saveHistory()
    }

    /** Titles arrive after the visit itself. */
    fun retitle(url: String, title: String) {
        if (history.none { it.url == url && it.title != title }) return
        history = history.map { if (it.url == url) it.copy(title = title) else it }
        saveHistory()
    }

    fun forget(url: String?) {
        history = if (url == null) emptyList() else history.filter { it.url != url }
        saveHistory()
    }

    fun topSites(limit: Int) = history.groupBy { Address.host(it.url) }.values
        .sortedByDescending { site -> site.sumOf { it.count } }
        .take(limit).map { site -> site.maxBy { it.count } }

    /** Bookmarks first, then pages visited, best matches being the most recent. */
    fun suggest(text: String, limit: Int): List<Mark> {
        val words = text.trim().lowercase().split(' ').filter(String::isNotEmpty)
        if (words.isEmpty()) return emptyList()
        fun hit(url: String, title: String) = (url + " " + title).lowercase().let { all -> words.all { it in all } }
        return (marks.asSequence() + history.asSequence().map { Mark(it.url, it.title) })
            .filter { hit(it.url, it.title) }.distinctBy { it.url }.take(limit).toList()
    }

    fun isMarked(url: String) = marks.any { it.url == url }

    fun toggleMark(url: String, title: String) {
        marks = if (isMarked(url)) marks.filter { it.url != url } else listOf(Mark(url, title.ifEmpty { Address.host(url) })) + marks
        write("bookmarks", marks.json { JSONObject().put("url", it.url).put("title", it.title) })
    }

    fun saveSession(tabs: List<SavedTab>, active: Int) =
        write("session", tabs.json { JSONObject().put("url", it.url).put("title", it.title).put("state", it.state ?: "") }.put("active", active))

    fun saveDownloads(all: JSONObject) = write("downloads", all)
    fun downloads() = read("downloads")

    private fun saveHistory() =
        write("history", history.json { JSONObject().put("url", it.url).put("title", it.title).put("at", it.at).put("count", it.count) })

    /** Waits until everything so far is on disk. */
    fun flush() {
        writer.submit {}.get()
    }

    private fun read(name: String): JSONObject? {
        val file = File(dir, "$name.json")
        if (!file.exists()) return null
        return runCatching { JSONObject(file.readText()) }.getOrElse {
            file.renameTo(File(dir, "$name.broken"))
            null
        }
    }

    private fun write(name: String, value: JSONObject) {
        writer.execute {
            dir.mkdirs()
            val part = File(dir, "$name.part")
            part.writeText(value.toString())
            part.renameTo(File(dir, "$name.json"))
        }
    }

    private fun <T> JSONObject?.list(make: (JSONObject) -> T): List<T> {
        val all = this?.optJSONArray("items") ?: return emptyList()
        return (0 until all.length()).mapNotNull { i -> runCatching { make(all.getJSONObject(i)) }.getOrNull() }
    }

    private fun <T> List<T>.json(make: (T) -> JSONObject) = JSONObject().put("items", JSONArray(map(make)))

    companion object {
        const val HISTORY_CAP = 3000
    }
}
