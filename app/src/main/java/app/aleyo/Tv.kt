package app.aleyo

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** An Android TV, or a box that says it is one. */
fun isTelevision(context: Context): Boolean =
    context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

/**
 * A pointer over the page for a TV remote. The arrows move it, faster while
 * held; OK presses where it points, and holding OK opens the link menu.
 * Pushing past an edge scrolls the page. Up at the top of a page goes to
 * the address bar.
 */
class Pointer {
    /** Where it points, in pixels of the page view. Below zero: not placed yet. */
    var x by mutableFloatStateOf(-1f)
    var y by mutableFloatStateOf(-1f)
    /** When it last moved, so it can fade away while a video plays. */
    var moved by mutableLongStateOf(0L)
    /** The page view under the pointer, while a page is shown. */
    var view: View? = null
    private var downAt = 0L
    private var pressing = false

    /** True when the key was the pointer's. */
    fun handle(browser: Browser, event: KeyEvent): Boolean {
        if (!browser.remote) return false
        val view = view ?: return false
        if (browser.covered) return false
        if (!browser.pointing) {
            if (event.keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) browser.pointing = true
            return event.keyCode == KeyEvent.KEYCODE_MENU
        }
        val step = view.resources.displayMetrics.density * 9f * (1f + event.repeatCount * 0.5f).coerceAtMost(5f)
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (event.action == KeyEvent.ACTION_DOWN) move(browser, view, -step, 0f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (event.action == KeyEvent.ACTION_DOWN) move(browser, view, step, 0f)
            KeyEvent.KEYCODE_DPAD_UP -> if (event.action == KeyEvent.ACTION_DOWN) move(browser, view, 0f, -step)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (event.action == KeyEvent.ACTION_DOWN) move(browser, view, 0f, step)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                place(view)
                moved = SystemClock.uptimeMillis()
                if (event.action == KeyEvent.ACTION_DOWN && !pressing) {
                    pressing = true
                    touch(view, MotionEvent.ACTION_DOWN)
                } else if (event.action == KeyEvent.ACTION_UP && pressing) {
                    pressing = false
                    touch(view, MotionEvent.ACTION_UP)
                }
            }
            KeyEvent.KEYCODE_MENU -> if (event.action == KeyEvent.ACTION_UP) browser.pointing = false
            else -> return false
        }
        return true
    }

    private fun place(view: View) {
        if (x < 0 || y < 0) {
            x = view.width / 2f
            y = view.height / 3f
        }
    }

    private fun move(browser: Browser, view: View, dx: Float, dy: Float) {
        place(view)
        moved = SystemClock.uptimeMillis()
        val edge = view.resources.displayMetrics.density * 4f
        val nx = x + dx
        val ny = y + dy
        x = nx.coerceIn(edge, view.width - edge)
        y = ny.coerceIn(edge, view.height - edge)
        val over = Offset(nx - x, ny - y)
        if (over == Offset.Zero) return
        if (over.y < 0 && browser.active.scrollY <= 0) {
            browser.pointing = false
            return
        }
        // Past the edge, the page moves instead, as a mouse wheel would move it.
        wheel(view, over)
        if (pressing) touch(view, MotionEvent.ACTION_MOVE)
    }

    private fun wheel(view: View, over: Offset) {
        val now = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply {
            x = this@Pointer.x
            y = this@Pointer.y
            // One notch is about a line; a held key adds more.
            setAxisValue(MotionEvent.AXIS_VSCROLL, -over.y / view.resources.displayMetrics.density / 3f)
            setAxisValue(MotionEvent.AXIS_HSCROLL, over.x / view.resources.displayMetrics.density / 3f)
        }
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        view.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    private fun touch(view: View, action: Int) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) {
            downAt = now
            // A text box on the page needs the page to have focus for typing.
            view.requestFocus()
        }
        val event = MotionEvent.obtain(downAt, now, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        view.dispatchTouchEvent(event)
        event.recycle()
    }
}

/** The arrow drawn where the pointer is. It fades out after a while in full screen. */
@Composable
fun PointerMark(browser: Browser) {
    val pointer = browser.pointer
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(pointer.moved, browser.fullscreen) {
        hidden = false
        if (browser.fullscreen) {
            delay(3000)
            hidden = true
        }
    }
    if (!browser.pointing || hidden || pointer.x < 0) return
    Canvas(Modifier.offset { IntOffset(pointer.x.roundToInt(), pointer.y.roundToInt()) }.size(26.dp)) {
        val s = size.width
        val arrow = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, s * 0.86f)
            lineTo(s * 0.24f, s * 0.64f)
            lineTo(s * 0.42f, s * 0.98f)
            lineTo(s * 0.56f, s * 0.91f)
            lineTo(s * 0.39f, s * 0.58f)
            lineTo(s * 0.70f, s * 0.58f)
            close()
        }
        drawPath(arrow, Color.White)
        drawPath(arrow, Color(0xFF0F3D47), style = Stroke(width = s * 0.07f, join = StrokeJoin.Round))
    }
}
