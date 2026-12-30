package com.voicemorph

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.tanh
import kotlin.math.cos
import kotlin.math.sin

/** Synthetic voices only: none of them imitates a real person. */
enum class Preset(val title: String, val pitch: Float, val ringHz: Float, val echo: Float) {
    NORMAL("عادی", 1f, 0f, 0f),
    DEEP("بم", 0.72f, 0f, 0f),
    HIGH("زیر", 1.35f, 0f, 0f),
    CARTOON("کارتونی", 1.7f, 0f, 0f),
    ROBOT("ربات", 1f, 55f, 0.2f),
    CAVE("غار", 0.9f, 0f, 0.45f)
}

class VoiceProcessor(private val rate: Int) {
    private val window = rate * 0.03f
    private val delay = FloatArray(rate / 10)
    private val echoBuf = FloatArray(rate / 5)
    private var write = 0
    private var echoPos = 0
    private var phase = 0f
    private var ring = 0.0
    private var lastIn = 0f
    private var highPass = 0f
    private var envelope = 0f
    private var gate = 0f

    private fun tap(d: Float): Float {
        var pos = write - d
        if (pos < 0) pos += delay.size
        val i = pos.toInt() % delay.size
        val frac = pos - pos.toInt()
        return delay[i] * (1 - frac) + delay[(i + 1) % delay.size] * frac
    }

    private fun gain(p: Float) = 0.5f - 0.5f * cos(2f * PI.toFloat() * p)

    fun process(buf: ShortArray, count: Int, preset: Preset, semitones: Float) {
        val ratio = preset.pitch * 2f.pow(semitones / 12f)
        for (n in 0 until count) {
            val raw = buf[n] / 32768f
            // remove rumble, then fade out background noise between words
            highPass = 0.99f * (highPass + raw - lastIn)
            lastIn = raw
            envelope = maxOf(abs(highPass), envelope * 0.999f)
            gate += ((if (envelope > 0.012f) 1f else 0f) - gate) * 0.005f
            var x = highPass * gate
            delay[write] = x
            if (ratio != 1f) {
                phase = (phase + (1f - ratio) / window + 1f) % 1f
                val other = (phase + 0.5f) % 1f
                x = tap(phase * window + 1) * gain(phase) + tap(other * window + 1) * gain(other)
            }
            write = (write + 1) % delay.size
            if (preset.ringHz > 0) {
                ring = (ring + 2 * PI * preset.ringHz / rate) % (2 * PI)
                x *= sin(ring).toFloat() * 1.4f
            }
            x += echoBuf[echoPos] * preset.echo
            echoBuf[echoPos] = x
            echoPos = (echoPos + 1) % echoBuf.size
            buf[n] = (tanh(x) * 32767).toInt().toShort()
        }
    }
}
