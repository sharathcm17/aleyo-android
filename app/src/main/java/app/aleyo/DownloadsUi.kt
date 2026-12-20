package app.aleyo

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun DownloadsPage(browser: Browser, close: () -> Unit) {
    val downloads = browser.downloads
    val activity = LocalActivity.current as? MainActivity
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) downloads.torrentFile(it, browser.active.private) }
    Full("Downloads", close, {
        TextButton({ runCatching { pick.launch(arrayOf("application/x-bittorrent", "application/octet-stream")) } }) { Text("Open torrent") }
    }) {
        LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            downloads.asking?.let { asking ->
                item("asking") { AskCard(asking, downloads) { files -> if (activity == null) downloads.startTorrent(files) else activity.readyToSave { if (it) downloads.startTorrent(files) } } }
            }
            items(downloads.list, { it.id }) { LoadCard(it, downloads) }
            if (downloads.list.isEmpty() && downloads.asking == null) item { Nothing("Files you download are listed here.") }
            else item { TextButton(downloads::folder) { Text("Show the Download folder") } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Card(buttons: @Composable FlowRowScope.() -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(16.dp, 14.dp, 16.dp, 8.dp)) {
            body()
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
        }
    }
}

@Composable
private fun Small(text: String) = Text(text, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Press(text: String, main: Boolean = false, enabled: Boolean = true, click: () -> Unit) =
    if (main) Button(click, enabled = enabled) { Text(text) } else OutlinedButton(click, enabled = enabled) { Text(text) }

@Composable
private fun LoadCard(load: Load, downloads: Downloads) {
    val step = load.step
    val running = step == Step.ACTIVE || step == Step.PAUSED || step == Step.CHECKING
    Card({
        if (step == Step.ACTIVE && load.again) Press("Pause") { downloads.pause(load) }
        if (step == Step.PAUSED) Press("Continue", true) { downloads.resume(load) }
        if (step == Step.FAILED && load.again) Press("Try again", true) { downloads.resume(load) }
        if (step == Step.SHARING) Press("Stop sharing") { downloads.stopSharing(load) }
        if (step == Step.DONE || step == Step.SHARING) {
            if (!load.torrent && load.file.name.endsWith(".torrent", true)) Press("Open torrent", true) { downloads.torrentFile(load) }
            else Press("Open", step == Step.DONE) { downloads.open(load) }
        }
        if (step == Step.DONE) Press("Remove from list") { downloads.cancel(load) }
        if (running || step == Step.FAILED) Press("Cancel") { downloads.cancel(load) }
    }) {
        Text(load.file.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (running) {
            val bar = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)
            if (load.total > 0) LinearProgressIndicator({ (load.received.toFloat() / load.total).coerceIn(0f, 1f) }, bar, drawStopIndicator = {})
            else if (step != Step.PAUSED) LinearProgressIndicator(bar)
        }
        val amount = if (load.total > 0 && step != Step.DONE) Downloads.size(load.received) + " of " + Downloads.size(load.total) else if (load.received > 0) Downloads.size(load.received) else null
        Small(
            listOfNotNull(
                when (step) {
                    Step.ACTIVE -> if (load.torrent && load.peers == 0) "Looking for people sharing this" else "Saving"
                    Step.PAUSED -> "Paused"
                    Step.DONE -> "Saved"
                    Step.FAILED -> "Stopped before it finished"
                    Step.CHECKING -> "Checking what is already here"
                    Step.SHARING -> "Saved, and sharing with others"
                },
                amount,
                if (step == Step.ACTIVE && load.speed > 0) Downloads.size(load.speed) + "/s" else null,
                if (step == Step.ACTIVE && load.parts > 1) "${load.parts} connections" else null,
                if (load.peers > 0) if (load.peers == 1) "1 person" else "${load.peers} people" else null,
                if (load.up > 1000) "sending " + Downloads.size(load.up) + "/s" else null,
            ).joinToString(" · "),
        )
        val error = load.error
        if (step == Step.FAILED && error != null) Text(error, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

private const val NOTICE = "Torrents come from other people, who can see your internet address while you are connected. You also upload to them while downloading. On mobile data this uses your plan both ways."

@Composable
private fun AskCard(asking: Asking, downloads: Downloads, start: (List<Int>) -> Unit) {
    val files = asking.files
    if (files != null) return Choose(asking, files, downloads, start)
    Card({
        if (!asking.looking && asking.magnet != null) Press(if (asking.error == null) "Continue" else "Try again", true, click = downloads::lookUp)
        Press(if (asking.error == null) "Cancel" else "Close", click = downloads::decline)
    }) {
        Text(asking.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (asking.looking) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
            Small("Asking others what this torrent holds. This can take a minute.")
        } else {
            Small(asking.error ?: NOTICE)
        }
    }
}

@Composable
private fun Choose(asking: Asking, files: List<TorrentFile>, downloads: Downloads, start: (List<Int>) -> Unit) {
    val on = remember(asking) { mutableStateListOf<Int>().apply { addAll(files.map { it.at }) } }
    Card({
        Press("Download", true, on.isNotEmpty()) { start(files.map { it.at }.filter { it in on }) }
        if (files.size > 1) Press(if (on.size == files.size) "Choose none" else "Choose all") {
            val all = on.size < files.size
            on.clear()
            if (all) on.addAll(files.map { it.at })
        }
        Press("Cancel", click = downloads::decline)
    }) {
        Text(asking.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        LazyColumn(Modifier.heightIn(max = 260.dp).padding(top = 6.dp)) {
            items(files, { it.at }) { file ->
                Row(Modifier.fillMaxWidth().toggleable(file.at in on, role = Role.Checkbox) { if (it) on.add(file.at) else on.remove(file.at) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(file.at in on, null)
                    OneLine(file.name, MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                    Text(Downloads.size(file.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Small("${on.size} of ${files.size} files, " + Downloads.size(files.filter { it.at in on }.sumOf { it.size }))
        Small(NOTICE)
        Small("Only download what you are allowed to share.")
    }
}
