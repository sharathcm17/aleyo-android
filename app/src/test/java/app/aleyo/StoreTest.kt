package app.aleyo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun everythingSurvivesARestart() {
        Store(folder.root).apply {
            change(settings.copy(scene = "lake", blockTrackers = false))
            visit("https://a.com/", "", 1)
            retitle("https://a.com/", "A")
            visit("https://a.com/", "", 2)
            toggleMark("https://b.com/x", "")
            saveSession(listOf(SavedTab("https://a.com/", "A", null), SavedTab("https://c.com/", "C", "{}")), 1)
            flush()
        }
        val s = Store(folder.root)
        assertEquals(Settings(scene = "lake", blockTrackers = false), s.settings)
        assertEquals(listOf(Visit("https://a.com/", "A", 2, 2)), s.history)
        assertEquals(listOf(Mark("https://b.com/x", "b.com")), s.marks)
        assertEquals(1, s.active)
        assertNull(s.session[0].state)
        assertEquals("{}", s.session[1].state)
    }

    @Test fun theOldFernHillsBecomeWander() {
        File(folder.root, "settings.json").writeText("""{"scene":"hills","engine":"Google"}""")
        val s = Store(folder.root).settings
        assertEquals("wander" to "Google", s.scene to s.engine)
    }

    @Test fun damagedFileIsSetAside() {
        File(folder.root, "history.json").writeText("{oops")
        assertTrue(Store(folder.root).history.isEmpty())
        assertTrue(File(folder.root, "history.broken").exists())
    }

    @Test fun suggestionsMatchEveryWordOnce() {
        val s = Store(folder.root)
        s.visit("https://news.com/sport", "Cricket scores", 1)
        s.visit("https://news.com/world", "World", 2)
        s.toggleMark("https://news.com/sport", "Cricket")
        assertEquals(listOf("https://news.com/sport"), s.suggest("news cricket", 9).map { it.url })
        assertEquals(1, s.topSites(6).size)
    }

    @Test fun sitesCannotChooseAFolder() {
        for (name in listOf("../../evil.apk", "..\\evil.apk", "/data/evil.apk", ".hidden")) {
            val safe = Downloads.clean(name)
            assertTrue(safe, '/' !in safe && '\\' !in safe && !safe.startsWith("."))
        }
        assertEquals("download", Downloads.clean("..."))
    }

    @Test fun downloadsNeverOverwrite() {
        val taken = setOf("a.tar.gz", "a.tar (2).gz", "plain")
        fun free(name: String) = Downloads.free(folder.root, name) { it.name in taken }.name
        assertEquals("a.tar (3).gz", free("a.tar.gz"))
        assertEquals("plain (2)", free("plain"))
        assertEquals("new.zip", free("new.zip"))
    }

    @Test fun refererFollowsBrowserRules() {
        assertEquals("https://a.com/x?q=1", Downloads.referer("https://a.com/x?q=1#top", "https://a.com/f.zip"))
        assertEquals("https://a.com/", Downloads.referer("https://a.com/secret", "https://b.com/f.zip"))
        assertNull(Downloads.referer("https://a.com/x", "http://a.com/f.zip"))
        assertNull(Downloads.referer("", "http://a.com/f.zip"))
        assertEquals("https://a.com/x", Downloads.referer("https://me:secret@a.com/x", "https://a.com/f"))
    }
}
