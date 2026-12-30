package dev.oddgadgets.handheldstudio

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

/** Hears a window's controllers and keyboards ([PadKeysHere]). */
interface KeyEar {
    /** True: it was meant for this one. */ fun key(code: Int, pressed: Boolean): Boolean
    fun stick(x: Float, y: Float) {}
    fun letGo() {}
}

/** Which key is which Game Boy button: key codes with [Pad]'s bits. */
class PadMap(val keys: Map<Int, Int> = USUAL) {
    /** The keys for [bits], a controller's before a keyboard's. */
    fun of(bits: Int) = keys.filterValues { it == bits }.keys.sortedBy { board(it) }
    /** [code] is for [bits] from now on. When that leaves another button without a key, it gets the one [bits] had: so A and B swap in one go. */
    fun with(code: Int, bits: Int): PadMap { val was = keys[code]; if (was == bits || !free(code)) return this
        val m = LinkedHashMap(keys); m[code] = bits
        if (was != null && m.none { it.value == was && board(it.key) == board(code) }) of(bits).firstOrNull { board(it) == board(code) }?.let { m[it] = was }
        return PadMap(m) }
    fun text() = if (keys == USUAL) "" else keys.entries.joinToString(",") { "${it.key}:${it.value}" }

    companion object {
        /** Whether it's a keyboard's, not a controller's; the cross is on both. */
        fun board(code: Int) = code !in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE && code !in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16 && code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER
        /** The phone's own keys stay the phone's. */
        fun free(code: Int) = code !in setOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT, KeyEvent.KEYCODE_UNKNOWN, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)
        const val BOTH = Pad.A or Pad.B
        /** Every button there is to pick a key for. */
        val BUTTONS = listOf(Pad.A, Pad.B, BOTH, Pad.SELECT, Pad.START, Pad.UP, Pad.DOWN, Pad.LEFT, Pad.RIGHT)
        /** Z is where Y is on a German keyboard: both. */
        val USUAL: Map<Int, Int> = linkedMapOf(KeyEvent.KEYCODE_BUTTON_A to Pad.A, KeyEvent.KEYCODE_BUTTON_B to Pad.B, KeyEvent.KEYCODE_BUTTON_X to BOTH, KeyEvent.KEYCODE_BUTTON_Y to BOTH,
            KeyEvent.KEYCODE_BUTTON_SELECT to Pad.SELECT, KeyEvent.KEYCODE_BUTTON_L1 to Pad.SELECT, KeyEvent.KEYCODE_BUTTON_L2 to Pad.SELECT, KeyEvent.KEYCODE_BUTTON_START to Pad.START, KeyEvent.KEYCODE_BUTTON_R1 to Pad.START, KeyEvent.KEYCODE_BUTTON_R2 to Pad.START,
            KeyEvent.KEYCODE_DPAD_UP to Pad.UP, KeyEvent.KEYCODE_DPAD_DOWN to Pad.DOWN, KeyEvent.KEYCODE_DPAD_LEFT to Pad.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to Pad.RIGHT,
            KeyEvent.KEYCODE_X to Pad.A, KeyEvent.KEYCODE_Z to Pad.B, KeyEvent.KEYCODE_Y to Pad.B, KeyEvent.KEYCODE_C to BOTH, KeyEvent.KEYCODE_ENTER to Pad.START, KeyEvent.KEYCODE_SHIFT_LEFT to Pad.SELECT, KeyEvent.KEYCODE_SHIFT_RIGHT to Pad.SELECT)
        /** What [text] wrote; the usual ones when that's nothing, or can't be read. */
        fun of(text: String?): PadMap { val m = text.orEmpty().split(',').mapNotNull { e -> val (a, b) = e.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
                (a.toIntOrNull() ?: return@mapNotNull null) to (b.toIntOrNull()?.takeIf { it in BUTTONS } ?: return@mapNotNull null) }.toMap()
            return if (m.isEmpty()) PadMap() else PadMap(m) }
        /** What's printed on a key: L1, Start, X, Enter. */
        fun name(code: Int): String = when (code) {
            in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE -> listOf("A", "B", "C", "X", "Y", "Z", "L1", "R1", "L2", "R2", "L3", "R3", "Start", "Select", "Home")[code - KeyEvent.KEYCODE_BUTTON_A]
            in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16 -> "${code - KeyEvent.KEYCODE_BUTTON_1 + 1}"
            in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER -> listOf("Up", "Down", "Left", "Right", "OK")[code - KeyEvent.KEYCODE_DPAD_UP]
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> "${'A' + (code - KeyEvent.KEYCODE_A)}"
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> "${code - KeyEvent.KEYCODE_0}"
            KeyEvent.KEYCODE_ENTER -> "Enter"; KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> "Shift"
            else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").split('_').joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercaseChar() } } }
    }
}

/** A game controller or keyboard as Game Boy buttons, by [map]: [press] gets all that's held ([Pad]'s bits) each time that changes. */
class PadKeys(private val map: () -> PadMap, private val press: (Int) -> Unit) : KeyEar {
    /** What each key held when it went down: letting go takes just that away, also when the keys were changed meanwhile. */
    private val down = HashMap<Int, Int>(); private var stick = 0; private var last = 0
    private fun bits(code: Int): Int = map().keys[code] ?: 0
    override fun key(code: Int, pressed: Boolean): Boolean {
        if (!pressed) { val was = down.remove(code) != null; if (was) tell(); return was || bits(code) != 0 }
        val b = bits(code); if (b == 0) return false
        if (code !in down) { down[code] = b; tell() }
        return true
    }
    /** A stick or the cross, -1 to 1 each way: one direction at a time, near a diagonal the one it had. */
    override fun stick(x: Float, y: Float) { val ax = kotlin.math.abs(x); val ay = kotlin.math.abs(y); val edge = if (stick != 0) 0.35f else 0.5f
        stick = if (maxOf(ax, ay) < edge) 0 else {
            val across = if (stick and (Pad.LEFT or Pad.RIGHT) != 0) ax > ay * 0.7f else if (stick != 0) ax > ay * 1.4f else ax > ay
            if (across) { if (x > 0) Pad.RIGHT else Pad.LEFT } else if (y > 0) Pad.DOWN else Pad.UP }
        tell() }
    override fun letGo() { down.clear(); stick = 0; tell() }
    private fun tell() { var m = stick
        // Select + A + B erases every song on LSDj's file screen: one button for both does nothing next to Select.
        val select = down.values.any { it == Pad.SELECT }
        for (b in down.values) if (!(select && b == Pad.A or Pad.B)) m = m or b
        // A cross can be pushed two ways and a stick a third: the first it finds.
        val way = m and 0xF0; if (way != 0) m = m and 0x0F or way.takeLowestOneBit()
        if (m != last) { last = m; press(m) } }
}
/** A keyboard with letters is connected. */
internal fun keyboardThere() = InputDevice.getDeviceIds().any { id -> InputDevice.getDevice(id)?.let { !it.isVirtual && it.isExternal && it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC } == true }

/** While this is shown, its window's keys, crosses and sticks go to [to] first; let go of when the window's no longer in front. */
@Composable
internal fun PadKeysHere(to: KeyEar) { val view = LocalView.current; val keys = rememberUpdatedState(to)
    DisposableEffect(view) {
        val window = generateSequence(view.parent) { it.parent }.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window; val was = window?.callback
        if (window != null && was != null) window.callback = object : android.view.Window.Callback by was {
            private var left = false; private var right = false
            override fun dispatchKeyEvent(e: KeyEvent): Boolean =
                (e.action != KeyEvent.ACTION_MULTIPLE && !e.isCtrlPressed && !e.isAltPressed && keys.value.key(e.keyCode, e.action == KeyEvent.ACTION_DOWN)) || was.dispatchKeyEvent(e)
            override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
                if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE) return was.dispatchGenericMotionEvent(e)
                fun most(a: Int, b: Int) = e.getAxisValue(a).let { x -> e.getAxisValue(b).let { y -> if (kotlin.math.abs(x) >= kotlin.math.abs(y)) x else y } }
                // Some controllers only have their lower shoulder buttons as something to squeeze.
                val l = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f; val r = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f
                if (l != left) { left = l; keys.value.key(KeyEvent.KEYCODE_BUTTON_L2, l) }; if (r != right) { right = r; keys.value.key(KeyEvent.KEYCODE_BUTTON_R2, r) }
                keys.value.stick(most(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X), most(MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y)); return true }
            override fun onWindowFocusChanged(has: Boolean) { if (!has) keys.value.letGo(); was.onWindowFocusChanged(has) }
        }
        onDispose { keys.value.letGo(); if (window != null && was != null) window.callback = was }
    }
}

/** Every Game Boy button with its keys: tap one, then press the key it should have. */
@Composable
internal fun PadMapWindow(vm: CamViewModel, onClose: () -> Unit) {
    var asked by remember { mutableStateOf<Int?>(null) }; val board = remember { keyboardThere() }
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); if (asked != null) asked = null else onClose() }, title = { Text("Controller buttons") },
        text = {
            // Down picks it; letting go of it is for nobody.
            PadKeysHere(remember { object : KeyEar { var mine = -1
                override fun key(code: Int, pressed: Boolean): Boolean { if (!pressed) return (code == mine).also { if (it) mine = -1 }
                    if (code == mine) return true
                    val b = asked ?: return false; if (!PadMap.free(code)) return false
                    mine = code; asked = null; vm.sfx(Sfx.CLICK); vm.pickPadMap(vm.padMap.with(code, b)); return true } } })
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Tap one, then press the button you want for it.", style = MaterialTheme.typography.bodySmall)
                PadMap.BUTTONS.forEach { b -> AppOutlinedButton(shape = btnShape(), border = outlineBorder(), modifier = Modifier.fillMaxWidth(), onClick = { vm.sfx(Sfx.CLICK); asked = if (asked == b) null else b }) {
                    when (b) { Pad.UP -> Text("Up"); Pad.DOWN -> Text("Down"); Pad.LEFT -> Text("Left"); Pad.RIGHT -> Text("Right")
                        else -> Text(when (b) { Pad.A -> "A"; Pad.B -> "B"; Pad.SELECT -> "Select"; Pad.START -> "Start"; else -> "A+B" }, own = true) }
                    androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
                    val at = Modifier.weight(1f); val end = androidx.compose.ui.text.style.TextAlign.End
                    if (asked == b) Text("Press it…", at, color = MaterialTheme.colorScheme.primary, textAlign = end)
                    else Text(vm.padMap.of(b).filter { board || !PadMap.board(it) }.map(PadMap::name).distinct().joinToString(", ").ifEmpty { "–" }, at, own = true, textAlign = end, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) } }
            } },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onClose() }) { Text("Close") } },
        dismissButton = { AppTextButton(shape = btnShape(), enabled = vm.padMap.text().isNotEmpty(), onClick = { vm.sfx(Sfx.CLICK); asked = null; vm.pickPadMap(PadMap()) }) { Text("Reset") } })
}
