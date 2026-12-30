package com.voicemorph

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import kotlinx.coroutines.delay
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private enum class Mode { IDLE, LIVE, RECORD, PLAY }

class MainActivity : ComponentActivity() {
    private val engine = AudioEngine()
    private var mode by mutableStateOf(Mode.IDLE)
    private var preset by mutableStateOf(Preset.NORMAL)
    private var message by mutableStateOf("")
    private var session = 0
    private var controls by mutableStateOf(Controls())

    private fun update(c: Controls) { controls = c; engine.controls = c }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        message = if (it) "دسترسی داده شد؛ دوباره دکمه را بزنید." else "بدون دسترسی میکروفون کار نمی‌کند."
    }

    private fun headphones() = getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type in listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (mode == Mode.LIVE && !controls.speaker) {
                halt()
                message = "هدفون جدا شد؛ پخش زنده متوقف شد."
            }
        }
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    private fun toggle(target: Mode) {
        message = ""
        val wasActive = mode == target
        halt()
        if (wasActive) return
        if (target != Mode.PLAY && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (target == Mode.LIVE && !controls.speaker && !headphones()) {
            message = "هدفون وصل کنید یا «پخش روی بلندگو» را روشن کنید."
            return
        }
        mode = target
        val id = ++session
        val done: () -> Unit = { runOnUiThread {
            if (id == session) {
                mode = Mode.IDLE
                if (engine.failed) message = "خطا در صدا؛ برنامه‌های دیگرِ استفاده‌کننده از میکروفون را ببندید."
            }
        } }
        when (target) {
            Mode.LIVE -> engine.live(done)
            Mode.RECORD -> engine.record(done)
            Mode.PLAY -> engine.play(done)
            Mode.IDLE -> Unit
        }
    }

    private fun halt() {
        session++
        engine.stop()
        mode = Mode.IDLE
    }

    override fun onStop() {
        halt()
        unregisterReceiver(unplugged)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) { Screen() }
                }
            }
        }
    }

    @Composable
    private fun Screen() {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("تغییر صدا", style = MaterialTheme.typography.headlineMedium)
            Preset.entries.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach {
                        FilterChip(selected = preset == it, onClick = { preset = it; engine.preset = it },
                            label = { Text(it.title) })
                    }
                }
            }
            Scopes()
            Action(Mode.LIVE, "شروع پخش زنده")
            Action(Mode.RECORD, "ضبط (حداکثر ۳۰ ثانیه)")
            Action(Mode.PLAY, "پخش ضبط با فیلتر", mode == Mode.PLAY || engine.hasClip && mode != Mode.RECORD)
            Text(message)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = controls.speaker, onCheckedChange = { halt(); update(controls.copy(speaker = it)) })
                Text("پخش زنده روی بلندگو (صدا را کم نگه دارید)")
            }
            Knob("زیر و بمی: ${controls.semitones.toInt()}", controls.semitones, -12f..12f) { update(controls.copy(semitones = it)) }
            Text("اکولایزر", style = MaterialTheme.typography.titleMedium)
            BANDS.forEachIndexed { i, hz ->
                Knob("${hz.toInt()} هرتز: ${controls.eq[i].toInt()} dB", controls.eq[i], -12f..12f) { v ->
                    update(controls.copy(eq = controls.eq.toMutableList().also { it[i] = v }))
                }
            }
            Text("افکت‌ها", style = MaterialTheme.typography.titleMedium)
            Knob("پژواک", controls.echo, 0f..0.6f) { update(controls.copy(echo = it)) }
            Knob("اعوجاج", controls.drive, 0f..1f) { update(controls.copy(drive = it)) }
            Knob("لرزش", controls.tremolo, 0f..1f) { update(controls.copy(tremolo = it)) }
            Button(onClick = { update(Controls(speaker = controls.speaker)) }) { Text("بازنشانی") }
            Text("صدا فقط روی همین گوشی پردازش می‌شود.", style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun Knob(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
        Column {
            Text(title, style = MaterialTheme.typography.bodySmall)
            Slider(value = value, onValueChange = onChange, valueRange = range)
        }
    }

    @Composable
    private fun Scopes() {
        var frame by remember { mutableStateOf<Frame?>(null) }
        LaunchedEffect(Unit) { while (true) { frame = engine.frame; delay(33) } }
        val color = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxWidth().height(90.dp)) {
            val w = frame?.wave ?: return@Canvas
            for (i in 1 until w.size) drawLine(color,
                Offset((i - 1) * size.width / w.size, size.height / 2 * (1 - w[i - 1])),
                Offset(i * size.width / w.size, size.height / 2 * (1 - w[i])), 3f)
        }
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val bars = frame?.spectrum ?: return@Canvas
            val step = size.width / bars.size
            bars.forEachIndexed { i, v ->
                drawRect(color, Offset(i * step, size.height * (1 - v)), Size(step * 0.8f, size.height * v))
            }
        }
        Text("فرکانس غالب: ${frame?.peakHz ?: 0} هرتز  |  سطح: ${frame?.db ?: -120} dB")
    }

    @Composable
    private fun Action(target: Mode, title: String, enabled: Boolean = true) {
        Button(onClick = { toggle(target) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (mode == target) "توقف" else title)
        }
    }
}
