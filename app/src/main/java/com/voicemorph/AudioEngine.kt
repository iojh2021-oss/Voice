package com.voicemorph

import android.annotation.SuppressLint
import android.media.*
import kotlin.concurrent.thread

private const val RATE = 48000
private const val CHUNK = 480
private const val MAX = RATE * 30

/** All processing stays on the device; recordings live only in memory. */
class AudioEngine {
    @Volatile var preset = Preset.NORMAL
    @Volatile var controls = Controls()
    @Volatile var frame: Frame? = null
    @Volatile private var running = false
    @Volatile var failed = false
        private set
    private var worker: Thread? = null
    private var clip = ShortArray(0)
    val hasClip get() = clip.isNotEmpty()

    fun stop() {
        running = false
        worker?.join()
        worker = null
    }

    private fun start(onEnd: () -> Unit, job: () -> Unit) {
        stop()
        running = true
        failed = false
        frame = null
        worker = thread {
            try { job() } catch (_: Exception) { failed = true }
            running = false
            onEnd()
        }
    }

    @SuppressLint("MissingPermission")
    private fun recorder(): AudioRecord {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
    }

    private fun player(): AudioTrack {
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, CHUNK * 4))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    }

    fun live(onEnd: () -> Unit) = start(onEnd) {
        val input = recorder()
        val output = player()
        val fx = VoiceProcessor(RATE)
        val buf = ShortArray(CHUNK)
        val rack = Rack(RATE)
        val scope = Scope(RATE)
        try {
            input.startRecording()
            output.play()
            while (running) {
                val n = input.read(buf, 0, CHUNK)
                if (n <= 0) break
                val c = controls
                fx.process(buf, n, preset, c.semitones)
                rack.process(buf, n, c)
                scope.push(buf, n)?.let { frame = it }
                output.write(buf, 0, n)
            }
        } finally {
            input.release()
            output.release()
        }
    }

    fun record(onEnd: () -> Unit) = start(onEnd) {
        val input = recorder()
        val all = ShortArray(MAX)
        var size = 0
        val scope = Scope(RATE)
        try {
            input.startRecording()
            while (running && size < MAX) {
                val n = input.read(all, size, minOf(CHUNK, MAX - size))
                if (n <= 0) break
                size += n
                scope.push(all.copyOfRange(size - n, size), n)?.let { frame = it }
            }
        } finally {
            input.release()
            clip = all.copyOf(size)
        }
    }

    fun play(onEnd: () -> Unit) = start(onEnd) {
        val output = player()
        val fx = VoiceProcessor(RATE)
        val buf = ShortArray(CHUNK)
        val rack = Rack(RATE)
        val scope = Scope(RATE)
        var pos = 0
        try {
            output.play()
            while (running && pos < clip.size) {
                val n = minOf(CHUNK, clip.size - pos)
                clip.copyInto(buf, 0, pos, pos + n)
                val c = controls
                fx.process(buf, n, preset, c.semitones)
                rack.process(buf, n, c.copy(speaker = false))
                scope.push(buf, n)?.let { frame = it }
                output.write(buf, 0, n)
                pos += n
            }
            output.stop()
        } finally {
            output.release()
        }
    }
}
