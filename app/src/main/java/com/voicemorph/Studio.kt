package com.voicemorph

import kotlin.math.*

val BANDS = listOf(60f, 230f, 910f, 3600f, 12000f)

data class Controls(
    val semitones: Float = 0f,
    val eq: List<Float> = List(BANDS.size) { 0f },
    val echo: Float = 0f,
    val drive: Float = 0f,
    val tremolo: Float = 0f,
    val speaker: Boolean = false
)

class Frame(val wave: FloatArray, val spectrum: FloatArray, val peakHz: Int, val db: Int)

private class Band(val hz: Float, val rate: Int) {
    private var gainDb = 0f
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var z1 = 0f
    private var z2 = 0f
    fun set(db: Float) {
        if (db == gainDb) return
        gainDb = db
        val a = 10f.pow(db / 40f)
        val w = 2f * PI.toFloat() * hz / rate
        val alpha = sin(w) / 2f
        val a0 = 1 + alpha / a
        b0 = (1 + alpha * a) / a0
        b1 = -2 * cos(w) / a0
        b2 = (1 - alpha * a) / a0
        a1 = b1
        a2 = (1 - alpha / a) / a0
    }
    fun run(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

/** Equalizer and effects applied after the voice preset. */
class Rack(private val rate: Int) {
    private val bands = BANDS.map { Band(it, rate) }
    private val echoBuf = FloatArray(rate / 4)
    private var echoPos = 0
    private var lfo = 0.0
    private var duck = 1f

    fun process(buf: ShortArray, n: Int, c: Controls) {
        bands.forEachIndexed { i, b -> b.set(c.eq[i]) }
        for (i in 0 until n) {
            var x = buf[i] / 32768f
            for (b in bands) x = b.run(x)
            if (c.drive > 0) x = x * (1 - c.drive) + tanh(x * 8) * 0.6f * c.drive
            lfo = (lfo + 2 * PI * 6 / rate) % (2 * PI)
            x *= 1 - c.tremolo * (0.5f + 0.5f * sin(lfo).toFloat())
            x += echoBuf[echoPos] * c.echo
            echoBuf[echoPos] = x
            echoPos = (echoPos + 1) % echoBuf.size
            if (c.speaker) {
                // feedback guard: back off quickly when the level climbs
                duck = if (abs(x * duck) > 0.6f) duck * 0.995f else min(1f, duck + 0.00002f)
                x *= 0.6f * duck
            }
            buf[i] = (x.coerceIn(-1f, 1f) * 32767).toInt().toShort()
        }
    }
}

class Scope(private val rate: Int) {
    private val size = 1024
    private val ring = FloatArray(size)
    private var pos = 0

    fun push(buf: ShortArray, n: Int): Frame? {
        var out: Frame? = null
        for (i in 0 until n) {
            ring[pos++] = buf[i] / 32768f
            if (pos == size) { pos = 0; out = analyze() }
        }
        return out
    }

    private fun analyze(): Frame {
        val re = FloatArray(size) { ring[it] * (0.5f - 0.5f * cos(2f * PI.toFloat() * it / size)) }
        val im = FloatArray(size)
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) re[i] = re[j].also { re[j] = re[i] }
        }
        var len = 2
        while (len <= size) {
            for (s in 0 until size step len) for (k in 0 until len / 2) {
                val ang = -2f * PI.toFloat() * k / len
                val a = s + k
                val b = a + len / 2
                val tr = re[b] * cos(ang) - im[b] * sin(ang)
                val ti = re[b] * sin(ang) + im[b] * cos(ang)
                re[b] = re[a] - tr; im[b] = im[a] - ti
                re[a] += tr; im[a] += ti
            }
            len *= 2
        }
        val mag = FloatArray(size / 2) { hypot(re[it], im[it]) / (size / 4) }
        var peak = 1
        for (i in 2 until mag.size) if (mag[i] > mag[peak]) peak = i
        val bars = FloatArray(48) { b ->
            val lo = (size / 2.0).pow(b / 48.0).toInt().coerceIn(1, size / 2 - 1)
            val hi = (size / 2.0).pow((b + 1) / 48.0).toInt().coerceIn(lo + 1, size / 2)
            var m = 0f
            for (i in lo until hi) m = max(m, mag[i])
            ((20 * log10(m + 1e-6f) + 70) / 70).coerceIn(0f, 1f)
        }
        val rms = sqrt(ring.fold(0f) { s, v -> s + v * v } / size)
        val hz = if (mag[peak] > 0.005f) peak * rate / size else 0
        return Frame(FloatArray(256) { ring[it * 4] }, bars, hz, (20 * log10(rms + 1e-6f)).toInt())
    }
}
