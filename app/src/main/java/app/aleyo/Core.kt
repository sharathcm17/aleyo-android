package app.aleyo

import android.content.Context
import android.system.Os
import android.util.Log
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** The Rust download engines, shared with desktop Aleyo. See rust/src/lib.rs. */
object Core {
    private var ready = false

    /** False if the engines cannot run; simple downloads still work then. */
    fun start(context: Context, share: Boolean, news: (JSONObject) -> Unit): Boolean {
        if (ready) return true
        try {
            // The engines keep short-lived files here; Android has no common place for them.
            Os.setenv("TMPDIR", context.cacheDir.path, true)
            System.loadLibrary("aleyo_core")
            val problem = open(context.applicationContext, File(context.filesDir, "engines").path, share)
            if (problem.isNotEmpty()) error(problem)
        } catch (e: Throwable) {
            Log.e("Aleyo", "download engines are off", e)
            return false
        }
        thread(name = "download news", isDaemon = true) { while (true) news(JSONObject(next())) }
        ready = true
        return true
    }

    fun ask(command: String, vararg values: Pair<String, Any?>): JSONObject {
        if (!ready) return JSONObject().put("error", "Torrents do not work on this phone.")
        val message = JSONObject().put("cmd", command)
        values.forEach { (name, value) -> message.put(name, value ?: JSONObject.NULL) }
        return JSONObject(send(message.toString()))
    }

    @JvmStatic private external fun open(context: Context, dir: String, share: Boolean): String
    @JvmStatic private external fun send(command: String): String
    @JvmStatic private external fun next(): String
}
