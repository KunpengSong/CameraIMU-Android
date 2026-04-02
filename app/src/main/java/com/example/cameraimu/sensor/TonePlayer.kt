package com.example.cameraimu.sensor

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays short ascending (start) or descending (stop) tones.
 * Uses AudioTrack with programmatically generated PCM — no resource files needed.
 */
object TonePlayer {

    private const val TAG = "CameraIMU"
    private const val SAMPLE_RATE = 44100
    private const val DURATION_MS = 300  // total tone duration

    /**
     * Ascending two-note tone: low → high (e.g., C5 → E5)
     */
    fun playStartTone() {
        playTwoNoteTone(523f, 659f) // C5 → E5
    }

    /**
     * Descending two-note tone: high → low (e.g., E5 → C5)
     */
    fun playStopTone() {
        playTwoNoteTone(659f, 523f) // E5 → C5
    }

    private fun playTwoNoteTone(freq1: Float, freq2: Float) {
        Thread {
            try {
                val totalSamples = SAMPLE_RATE * DURATION_MS / 1000
                val halfSamples = totalSamples / 2
                val buffer = ShortArray(totalSamples)

                // First note
                for (i in 0 until halfSamples) {
                    val amplitude = 0.8 * fadeEnvelope(i, halfSamples)
                    buffer[i] = (amplitude * Short.MAX_VALUE * sin(2.0 * PI * freq1 * i / SAMPLE_RATE)).toInt().toShort()
                }
                // Second note
                for (i in 0 until halfSamples) {
                    val amplitude = 0.8 * fadeEnvelope(i, halfSamples)
                    buffer[halfSamples + i] = (amplitude * Short.MAX_VALUE * sin(2.0 * PI * freq2 * i / SAMPLE_RATE)).toInt().toShort()
                }

                val bufferSize = buffer.size * 2 // Short = 2 bytes
                val audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                audioTrack.write(buffer, 0, buffer.size)
                audioTrack.play()

                // Wait for playback to finish, then release
                Thread.sleep(DURATION_MS.toLong() + 50)
                audioTrack.stop()
                audioTrack.release()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to play tone: ${e.message}")
            }
        }.start()
    }

    /**
     * Simple fade-in/fade-out envelope to avoid clicks.
     * Fade is ~10% of the note duration on each end.
     */
    private fun fadeEnvelope(sample: Int, totalSamples: Int): Double {
        val fadeSamples = totalSamples / 10
        return when {
            sample < fadeSamples -> sample.toDouble() / fadeSamples
            sample > totalSamples - fadeSamples -> (totalSamples - sample).toDouble() / fadeSamples
            else -> 1.0
        }
    }
}
