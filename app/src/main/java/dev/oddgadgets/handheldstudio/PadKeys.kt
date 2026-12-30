package dev.oddgadgets.handheldstudio

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/** A game controller or keyboard as Game Boy buttons: [press] gets all that's held ([Pad]'s bits) each time that changes. */
class PadKeys(private val swapped: () -> Boolean, private val press: (Int) -> Unit) {
    /** What each key held when it went down: letting go takes just that away, also when A and B were swapped meanwhile. */
    private val down = HashMap<Int, Int>(); private var stick = 0; private var last = 0
    private fun bits(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> if (swapped()) Pad.B else Pad.A
        KeyEvent.KEYCODE_BUTTON_B -> if (swapped()) Pad.A else Pad.B
        KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_C -> Pad.A or Pad.B
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> Pad.SELECT
        KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_ENTER -> Pad.START
        KeyEvent.KEYCODE_DPAD_RIGHT -> Pad.RIGHT; KeyEvent.KEYCODE_DPAD_LEFT -> Pad.LEFT
        KeyEvent.KEYCODE_DPAD_UP -> Pad.UP; KeyEvent.KEYCODE_DPAD_DOWN -> Pad.DOWN
        KeyEvent.KEYCODE_X -> Pad.A
        // Where Z is on a German keyboard, too.
        KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_Y -> Pad.B
        else -> 0
    }
    /** True: it was for the Game Boy. */
    fun key(code: Int, pressed: Boolean): Boolean {
        if (!pressed) { val was = down.remove(code) != null; if (was) tell(); return was || bits(code) != 0 }
        val b = bits(code); if (b == 0) return false
        if (code !in down) { down[code] = b; tell() }
        return true
    }
    /** A stick or the cross, -1 to 1 each way: one direction at a time, near a diagonal the one it had. */
    fun stick(x: Float, y: Float) { val ax = kotlin.math.abs(x); val ay = kotlin.math.abs(y); val edge = if (stick != 0) 0.35f else 0.5f
        stick = if (maxOf(ax, ay) < edge) 0 else {
            val across = if (stick and (Pad.LEFT or Pad.RIGHT) != 0) ax > ay * 0.7f else if (stick != 0) ax > ay * 1.4f else ax > ay
            if (across) { if (x > 0) Pad.RIGHT else Pad.LEFT } else if (y > 0) Pad.DOWN else Pad.UP }
        tell() }
    fun letGo() { down.clear(); stick = 0; tell() }
    private fun tell() { var m = stick
        // Select + A + B erases every song on LSDj's file screen: one button for both does nothing next to Select.
        val select = down.values.any { it == Pad.SELECT }
        for (b in down.values) if (!(select && b == Pad.A or Pad.B)) m = m or b
        // A cross can be pushed two ways and a stick a third: the first it finds.
        val way = m and 0xF0; if (way != 0) m = m and 0x0F or way.takeLowestOneBit()
        if (m != last) { last = m; press(m) } }

    companion object {
        private fun plugged(what: (InputDevice) -> Boolean) = InputDevice.getDeviceIds().any { id -> InputDevice.getDevice(id)?.let { !it.isVirtual && what(it) } == true }
        fun controller() = plugged { it.supportsSource(InputDevice.SOURCE_GAMEPAD) }
        fun keyboard() = plugged { it.isExternal && it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC }
    }
}

/** While this is shown, its window's keys, crosses and sticks go to [to] first; let go of when the window's no longer in front. */
@Composable
internal fun PadKeysHere(to: PadKeys) { val view = LocalView.current; val keys = rememberUpdatedState(to)
    DisposableEffect(view) {
        val window = generateSequence(view.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window; val was = window?.callback
        if (window != null && was != null) window.callback = object : android.view.Window.Callback by was {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean =
                (e.action != KeyEvent.ACTION_MULTIPLE && !e.isCtrlPressed && !e.isAltPressed && keys.value.key(e.keyCode, e.action == KeyEvent.ACTION_DOWN)) || was.dispatchKeyEvent(e)
            override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
                if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE) return was.dispatchGenericMotionEvent(e)
                fun most(a: Int, b: Int) = e.getAxisValue(a).let { x -> e.getAxisValue(b).let { y -> if (kotlin.math.abs(x) >= kotlin.math.abs(y)) x else y } }
                keys.value.stick(most(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X), most(MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y)); return true }
            override fun onWindowFocusChanged(has: Boolean) { if (!has) keys.value.letGo(); was.onWindowFocusChanged(has) }
        }
        onDispose { keys.value.letGo(); if (window != null && was != null) window.callback = was }
    }
}
