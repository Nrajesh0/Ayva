/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.ui.screens.notes

import android.content.Context
import android.media.MediaPlayer
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.UUID

class AudioMemoManager(private val context: Context) {
    private val transcriber = com.focusbyrj.app.util.speech.OnDeviceTranscriber(context)
    private val scope = CoroutineScope(Dispatchers.Main)
    val recordingState get() = transcriber.recordingState

    @androidx.annotation.MainThread
    fun finalizedTranscript(): String = transcriber.finalizedTranscript()

    @androidx.annotation.MainThread
    fun startRecording(onTranscriptUpdate: (String) -> Unit = {}) {
        stopPlayback()
        transcriber.startRecording(onTranscriptUpdate)
    }

    @androidx.annotation.MainThread
    fun retryRecording() = transcriber.retryRecording()

    @androidx.annotation.MainThread
    fun pauseRecording() = transcriber.pauseRecording()

    @androidx.annotation.MainThread
    fun pauseByUser() = transcriber.pauseByUser()

    fun editTranscript(text: String) = transcriber.editTranscript(text)

    @androidx.annotation.MainThread
    fun stopRecording(): Pair<String?, String> = transcriber.stopRecording()

    @androidx.annotation.MainThread
    fun cancelRecording() = transcriber.cancelRecording()

    // ==========================================
    // PLAYBACK STATE
    // ==========================================
    data class PlaybackState(
        val currentPath: String? = null,
        val isPlaying: Boolean = false,
        val currentPositionMs: Int = 0,
        val durationMs: Int = 0,
        val speed: Float = 1.0f
    )

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var playbackJob: Job? = null

    private var prepareJob: Job? = null
    private var playbackBytes: ByteArray? = null

    fun playOrToggle(audioPath: String) {
        if (_playbackState.value.currentPath == audioPath) {
            if (_playbackState.value.isPlaying) {
                pausePlayback()
            } else {
                resumePlayback()
            }
            return
        }

        stopPlayback()

        prepareJob = scope.launch {
            var bytes: ByteArray? = null
            try {
                withContext(Dispatchers.IO) {
                    val file = File(audioPath)
                    require(file.isFile)
                    if (com.focusbyrj.app.util.crypto.EncryptedMediaStorage.isEncrypted(file)) {
                        bytes = requireNotNull(com.focusbyrj.app.util.crypto.EncryptedMediaStorage.readDecryptedBytes(file))
                    }
                }
                val player = MediaPlayer()
                mediaPlayer = player
                val data = bytes
                playbackBytes = data
                bytes = null
                if (data == null) player.setDataSource(audioPath)
                else player.setDataSource(object : android.media.MediaDataSource() {
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                        if (position !in 0 until data.size.toLong()) return -1
                        val count = minOf(size, data.size - position.toInt())
                        System.arraycopy(data, position.toInt(), buffer, offset, count)
                        return count
                    }
                    override fun getSize(): Long = data.size.toLong()
                    override fun close() {}
                })
                player.setOnErrorListener { failed, _, _ ->
                    if (mediaPlayer === failed) stopPlayback()
                    true
                }
                player.setOnCompletionListener { completed ->
                    if (mediaPlayer === completed) {
                        _playbackState.value = _playbackState.value.copy(isPlaying = false, currentPositionMs = 0)
                        playbackJob?.cancel()
                    }
                }
                player.setOnPreparedListener { ready ->
                    if (ready === mediaPlayer) {
                        try {
                            ready.start()
                            setPlaybackSpeed(_playbackState.value.speed)
                            _playbackState.value = _playbackState.value.copy(currentPath = audioPath,
                                isPlaying = true, currentPositionMs = 0, durationMs = ready.duration)
                            startPlaybackTracking()
                        } catch (_: Exception) { stopPlayback() }
                    }
                }
                player.prepareAsync()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { stopPlayback() }
            finally { bytes?.fill(0) }
        }
    }

    private fun pausePlayback() {
        try {
            mediaPlayer?.pause()
            _playbackState.value = _playbackState.value.copy(isPlaying = false)
            playbackJob?.cancel()
        } catch (_: Exception) {}
    }

    private fun resumePlayback() {
        try {
            mediaPlayer?.start()
            _playbackState.value = _playbackState.value.copy(isPlaying = true)
            startPlaybackTracking()
        } catch (_: Exception) {}
    }

    fun seekTo(positionMs: Int) {
        try {
            mediaPlayer?.seekTo(positionMs)
            _playbackState.value = _playbackState.value.copy(currentPositionMs = positionMs)
        } catch (_: Exception) {}
    }

    fun setPlaybackSpeed(speed: Float) {
        try {
            mediaPlayer?.let { player ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val params = player.playbackParams
                    params.speed = speed
                    player.playbackParams = params
                }
            }
            _playbackState.value = _playbackState.value.copy(speed = speed)
        } catch (_: Exception) {}
    }

    fun skip(deltaMs: Int) {
        val current = _playbackState.value.currentPositionMs
        val dur = _playbackState.value.durationMs
        val target = (current + deltaMs).coerceIn(0, if (dur > 0) dur else Int.MAX_VALUE)
        seekTo(target)
    }

    fun stopPlayback() {
        prepareJob?.cancel()
        prepareJob = null
        playbackJob?.cancel()
        playbackJob = null
        val player = mediaPlayer
        mediaPlayer = null
        try { player?.release() } finally {
            playbackBytes?.fill(0)
            playbackBytes = null
        }
        _playbackState.value = PlaybackState()
    }

    private fun startPlaybackTracking() {
        playbackJob?.cancel()
        playbackJob = scope.launch {
            while (isActive && _playbackState.value.isPlaying) {
                delay(100)
                val pos = try {
                    mediaPlayer?.currentPosition ?: 0
                } catch (_: Exception) {
                    0
                }
                val dur = try {
                    mediaPlayer?.duration ?: 0
                } catch (_: Exception) {
                    0
                }
                _playbackState.value = _playbackState.value.copy(
                    currentPositionMs = pos,
                    durationMs = if (dur > 0) dur else _playbackState.value.durationMs
                )
            }
        }
    }

    fun release() {
        cancelRecording()
        stopPlayback()
    }

    companion object {
        fun formatDuration(ms: Long): String {
            val totalSeconds = (ms / 1000).coerceAtLeast(0)
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
        }

        // Several cards can appear together. Decode only one metadata buffer at a time.
        private val durationDispatcher = Dispatchers.IO.limitedParallelism(1)

        suspend fun getAudioDurationMs(path: String): Long = withContext(durationDispatcher) {
            var mmr: android.media.MediaMetadataRetriever? = null
            var decryptedBytes: ByteArray? = null
            try {
                val file = File(path)
                if (!file.isFile) return@withContext 0L
                val retriever = android.media.MediaMetadataRetriever()
                mmr = retriever
                if (com.focusbyrj.app.util.crypto.EncryptedMediaStorage.isEncrypted(file)) {
                    val bytes = com.focusbyrj.app.util.crypto.EncryptedMediaStorage.readDecryptedBytes(file)
                        ?: return@withContext 0L
                    decryptedBytes = bytes
                    retriever.setDataSource(object : android.media.MediaDataSource() {
                        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                            if (position !in 0 until bytes.size.toLong()) return -1
                            val length = minOf(size, (bytes.size - position).toInt())
                            System.arraycopy(bytes, position.toInt(), buffer, offset, length)
                            return length
                        }
                        override fun getSize(): Long = bytes.size.toLong()
                        override fun close() {}
                    })
                } else {
                    retriever.setDataSource(path)
                }
                val durationStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                durationStr?.toLongOrNull() ?: 0L
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                0L
            } finally {
                try {
                    mmr?.release()
                } catch (_: Throwable) {}
                if (decryptedBytes != null) {
                    java.util.Arrays.fill(decryptedBytes, 0.toByte())
                }
            }
        }

        fun copyAudioFile(context: Context, originalPath: String): String? {
            return try {
                val src = File(originalPath)
                if (!src.exists()) return null
                if (!com.focusbyrj.app.data.note.NoteMediaManager.isAllowedMediaFile(src, context)) {
                    android.util.Log.w("AudioMemoManager", "Refusing to copy audio from unverified or restricted path: $originalPath")
                    return null
                }
                val audioDir = File(context.filesDir, "keep_audio").apply { if (!exists()) mkdirs() }
                val ext = src.extension.ifEmpty { "m4a" }
                val dest = File(audioDir, "audio_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.$ext")
                val rawBytes = com.focusbyrj.app.util.crypto.EncryptedMediaStorage.readDecryptedBytes(src) ?: return null
                com.focusbyrj.app.util.crypto.EncryptedMediaStorage.writeEncryptedBytes(dest, rawBytes)
                java.util.Arrays.fill(rawBytes, 0.toByte())
                dest.absolutePath
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }
    }
}
