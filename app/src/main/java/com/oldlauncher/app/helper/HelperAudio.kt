package com.oldlauncher.app.helper

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * The microphone and the speaker. Speech from Gemini is queued and played on its own thread. While it is playing,
 * and for a moment after, the microphone sends silence instead, so Gemini never hears itself from the speaker and
 * answers its own words. Tablets rarely cancel their own echo well enough to rely on that.
 */
class HelperAudio(private val onMic: (ByteArray) -> Unit) {
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    @Volatile private var flushes = 0
    /** When what has been written so far will have finished coming out of the speaker. */
    @Volatile private var playedBy = 0L
    @Volatile private var playing = false

    private var record: AudioRecord? = null
    private var track: AudioTrack? = null

    /** Whether it is speaking, or has only just stopped. */
    val speaking: Boolean get() = playing || queue.isNotEmpty() || SystemClock.elapsedRealtime() - playedBy < ECHO_TAIL_MS

    /** Needs the microphone permission. Returns false if the microphone couldn't be opened. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val inSize = AudioRecord.getMinBufferSize(LiveProtocol.INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, LiveProtocol.INPUT_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(inSize, CHUNK_BYTES * 4),
            )
        }.getOrNull()
        if (mic == null || mic.state != AudioRecord.STATE_INITIALIZED) {
            mic?.release()
            Log.w(TAG, "The microphone couldn't be opened")
            return false
        }
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(mic.audioSessionId)?.enabled = true
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(mic.audioSessionId)?.enabled = true
        record = mic

        val outSize = AudioTrack.getMinBufferSize(LiveProtocol.OUTPUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // Media, so the home page's Quieter and Louder buttons change it.
        val speaker = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(LiveProtocol.OUTPUT_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
            )
            .setBufferSizeInBytes(outSize * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = speaker
        running = true
        mic.startRecording()
        speaker.play()

        thread(name = "HelperMic") {
            val buffer = ByteArray(CHUNK_BYTES)
            while (running) {
                val read = mic.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (read < 0) Log.w(TAG, "Microphone read failed: $read")
                    SystemClock.sleep(20)
                    continue
                }
                // Nothing is sent while it speaks: not even silence, which Gemini can take as her turn starting.
                if (!speaking) onMic(insteadOfMic?.invoke(read) ?: buffer.copyOf(read))
            }
        }
        thread(name = "HelperSpeaker") {
            while (running) {
                val chunk = runCatching { queue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull()
                if (chunk == null) {
                    playing = false
                    continue
                }
                playing = true
                val flushAt = flushes
                playedBy = maxOf(playedBy, SystemClock.elapsedRealtime()) + chunk.size * 1000L / (LiveProtocol.OUTPUT_RATE * 2)
                var offset = 0
                while (running && offset < chunk.size && flushAt == flushes) {
                    val wrote = speaker.write(chunk, offset, chunk.size - offset)
                    if (wrote <= 0) break
                    offset += wrote
                }
            }
        }
        return true
    }

    fun play(pcm: ByteArray) {
        if (running) queue.offer(pcm)
    }

    /** Drops whatever hasn't been played yet, as when she speaks over it. */
    fun flush() {
        flushes++
        queue.clear()
        track?.let {
            runCatching {
                it.pause()
                it.flush()
                it.play()
            }
        }
        playedBy = SystemClock.elapsedRealtime()
    }

    fun stop() {
        running = false
        queue.clear()
        runCatching { record?.stop() }
        runCatching { track?.stop() }
        // Released a moment later, once the threads have seen running is false.
        val mic = record
        val speaker = track
        record = null
        track = null
        thread(name = "HelperAudioRelease") {
            SystemClock.sleep(300)
            mic?.release()
            speaker?.release()
        }
    }

    companion object {
        /** For testing on the emulator: sound to be heard in place of the microphone's, so many bytes at a time, or null for the microphone. */
        @Volatile internal var insteadOfMic: ((Int) -> ByteArray?)? = null

        private const val TAG = "HelperAudio"

        /** A tenth of a second of 16-bit mono at 16 kHz. */
        private const val CHUNK_BYTES = LiveProtocol.INPUT_RATE / 10 * 2

        /** The speaker's own buffer, and the room's echo, outlast the last sound written. */
        private const val ECHO_TAIL_MS = 600L
    }
}
