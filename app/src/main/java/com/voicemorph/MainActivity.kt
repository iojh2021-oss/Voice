package com.voicemorph

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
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
    private var semitones by mutableFloatStateOf(0f)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        message = if (it) "دسترسی داده شد؛ دوباره دکمه را بزنید." else "بدون دسترسی میکروفون کار نمی‌کند."
    }

    private fun headphones() = getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type in listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET)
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
        if (target == Mode.LIVE && !headphones()) {
            message = "برای پخش زنده هدفون وصل کنید تا صدا سوت نکشد."
            return
        }
        mode = target
        val id = ++session
        val done: () -> Unit = { runOnUiThread { if (id == session) mode = Mode.IDLE } }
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
            Text("تنظیم دقیق زیر و بمی: ${semitones.toInt()} نیم‌پرده")
            Slider(value = semitones, onValueChange = { semitones = it; engine.semitones = it },
                valueRange = -12f..12f, steps = 23)
            Action(Mode.LIVE, "شروع پخش زنده")
            Action(Mode.RECORD, "ضبط (حداکثر ۳۰ ثانیه)")
            Action(Mode.PLAY, "پخش ضبط با فیلتر", mode == Mode.PLAY || engine.hasClip && mode != Mode.RECORD)
            Text(message)
            Text("صدا فقط روی همین گوشی پردازش می‌شود.", style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun Action(target: Mode, title: String, enabled: Boolean = true) {
        Button(onClick = { toggle(target) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (mode == target) "توقف" else title)
        }
    }
}
