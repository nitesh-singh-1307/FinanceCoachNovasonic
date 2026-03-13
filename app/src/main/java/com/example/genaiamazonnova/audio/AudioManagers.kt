package com.example.genaiamazonnova.audio// audio/AudioCaptureManager.kt
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

class AudioCaptureManager {

    companion object {
        const val SAMPLE_RATE  = 16_000          // 16kHz — Nova Sonic requirement
        const val CHANNEL      = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING     = AudioFormat.ENCODING_PCM_16BIT
        const val CHUNK_MS     = 100             // send 100ms chunks → ~32KB/s
    }

    private var recorder: AudioRecord? = null
    @Volatile private var recording = false

    /**
     * Returns a cold Flow of raw PCM byte arrays (100ms chunks at 16kHz).
     * Each chunk is ~3200 bytes. Automatically stops when Flow is cancelled.
     */
    fun startCapture(): Flow<ByteArray> = callbackFlow {
        val bufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
            .coerceAtLeast(SAMPLE_RATE * 2 * CHUNK_MS / 1000)   // ≥ one chunk

        recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE, CHANNEL, ENCODING, bufferSize
        )
        recorder?.startRecording()
        recording = true

        val chunkSize = SAMPLE_RATE * 2 * CHUNK_MS / 1000       // bytes per chunk
        val buffer    = ByteArray(chunkSize)

        withContext(Dispatchers.IO) {
            while (recording) {
                val bytesRead = recorder?.read(buffer, 0, chunkSize) ?: 0
                if (bytesRead > 0) trySend(buffer.copyOf(bytesRead))
            }
        }

        awaitClose { stop() }
    }

    fun stop() {
        recording = false
        recorder?.stop()
        recorder?.release()
        recorder = null
    }
}


// ─────────────────────────────────────────────────────────────────────────────
// audio/AudioPlaybackManager.kt
// ─────────────────────────────────────────────────────────────────────────────

package com.financecoach.audio

import android.media.AudioAttributes
import android.mediaoutstream.AudioTrack

class AudioPlaybackManager {

    /**
     * Plays raw PCM audio (24kHz, 16-bit mono) — matches Nova Sonic output.
     */
    suspend fun play(pcmBytes: ByteArray) = withContext(Dispatchers.IO) {
        if (pcmBytes.isEmpty()) return@withContext

        val bufSize = AudioTrack.getMinBufferSize(
            24_000,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(24_000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        track.play()
        // Write in 4096-byte chunks so the audio starts playing immediately
        var offset = 0
        while (offset < pcmBytes.size) {
            val end   = minOf(offset + 4096, pcmBytes.size)
            track.write(pcmBytes, offset, end - offset)
            offset = end
        }
        track.stop()
        track.release()
    }
}
