package com.horace.yaboard

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWenetCtcModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns microphone capture and sherpa-onnx recognition. Chinese uses the offline
 * Wenet model in 1-second chunks so the strip can show live text; English uses
 * the small streaming transducer.
 */
class VoiceEngine(
    private val context: Context,
    val mode: VoiceMode,
    private val onStatus: (String) -> Unit,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onStopped: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val recognitionId = AtomicInteger(0)

    private fun microphoneAllowed(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Returns true immediately when ready; otherwise starts a background download. */
    fun ensureModel(): Boolean {
        if (!microphoneAllowed()) {
            report("Mic blocked. Open YaBoard settings")
            return false
        }
        val downloader = ModelDownloader(context)
        if (downloader.isReady(mode)) return true
        report("Downloading voice model…")
        val id = recognitionId.incrementAndGet()
        Thread {
            try {
                downloader.download(mode) { done, total ->
                    if (id == recognitionId.get() && total > 0) {
                        report("Downloading ${formatMb(done)} / ${formatMb(total)} MB")
                    }
                }
                if (id == recognitionId.get()) report("Model ready. Tap mic again")
            } catch (error: Exception) {
                if (id == recognitionId.get()) report("Model download failed: ${error.message}")
            }
        }.start()
        return false
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) return
        stopRequested.set(false)
        val id = recognitionId.incrementAndGet()
        report(if (mode == VoiceMode.CANTONESE) "Listening (粵語)…" else "Listening (EN)…")
        Thread {
            var audio: AudioRecord? = null
            try {
                audio = createRecorder()
                audio.startRecording()
                if (mode == VoiceMode.CANTONESE) recognizeOffline(audio, id) else recognizeStreaming(audio, id)
            } catch (error: Throwable) {
                report("Voice error: ${error.message ?: error.javaClass.simpleName}")
            } finally {
                try {
                    audio?.stop()
                } catch (_: IllegalStateException) {
                }
                audio?.release()
                running.set(false)
                onMainThread { onStopped() }
            }
        }.start()
    }

    // The capture loop exits, commits its remaining words, then clears running.
    fun stop() {
        stopRequested.set(true)
    }

    fun release() {
        stop()
        recognitionId.incrementAndGet()
    }

    private fun createRecorder(): AudioRecord {
        val sampleRate = 16_000
        val minimumBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val audio = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimumBuffer, 32_000),
        )
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            throw IllegalStateException("Microphone unavailable")
        }
        return audio
    }

    private fun recognizeStreaming(audio: AudioRecord, id: Int) {
        val directory = "${context.filesDir.path}/voice/${VoiceModelRegistry.model(mode).directoryName}"
        val config = OnlineRecognizerConfig().apply {
            featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80)
            modelConfig = OnlineModelConfig().apply {
                transducer = OnlineTransducerModelConfig(
                    encoder = "$directory/encoder-epoch-99-avg-1.int8.onnx",
                    decoder = "$directory/decoder-epoch-99-avg-1.int8.onnx",
                    joiner = "$directory/joiner-epoch-99-avg-1.int8.onnx",
                )
                tokens = "$directory/tokens.txt"
                numThreads = 2
                provider = "cpu"
            }
            enableEndpoint = true
        }
        val recognizer = OnlineRecognizer(null, config)
        val stream = recognizer.createStream()
        val pcm = ShortArray(1_600)
        val samples = FloatArray(pcm.size)
        val silence = SilenceWatcher()
        try {
            while (!stopRequested.get() && id == recognitionId.get()) {
                val count = audio.read(pcm, 0, pcm.size)
                if (count <= 0) continue
                for (index in 0 until count) samples[index] = pcm[index] / 32768f
                if (silence.update(samples, count)) stopRequested.set(true)
                stream.acceptWaveform(samples, 16_000)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                recognizer.getResult(stream).text.trim().takeIf { it.isNotEmpty() }?.let {
                    onMainThread { onPartial(TraditionalChinese.get(context).convert(it)) }
                }
                if (recognizer.isEndpoint(stream)) {
                    val sentence = recognizer.getResult(stream).text.trim()
                    recognizer.reset(stream)
                    if (sentence.isNotEmpty()) onMainThread { onFinal(TraditionalChinese.get(context).convert(sentence)) }
                }
            }
            stream.inputFinished()
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            recognizer.getResult(stream).text.trim().takeIf { it.isNotEmpty() }?.let {
                onMainThread { onFinal(TraditionalChinese.get(context).convert(it)) }
            }
        } finally {
            stream.release()
            recognizer.release()
        }
    }

    private val pending = ArrayList<Float>()
    private val pendingLock = Any()

    private fun recognizeOffline(audio: AudioRecord, id: Int) {
        val recognizer = OfflineRecognizer(null, offlineConfig())
        val pcm = ShortArray(1_600)
        val samples = FloatArray(pcm.size)
        val silence = SilenceWatcher()
        val pause = SilenceWatcher(timeoutSeconds = 0.7f)
        try {
            while (!stopRequested.get() && id == recognitionId.get()) {
                val count = audio.read(pcm, 0, pcm.size)
                if (count <= 0) continue
                for (index in 0 until count) samples[index] = pcm[index] / 32768f
                if (silence.update(samples, count)) stopRequested.set(true)
                synchronized(pendingLock) {
                    for (index in 0 until count) pending.add(samples[index])
                }
                if (pending.size >= 16_000) decodePending(recognizer, live = true)
                if (pause.update(samples, count)) decodePending(recognizer, live = false)
            }
            decodePending(recognizer, live = false)
        } finally {
            recognizer.release()
        }
    }

    /** Live decoding preserves the growing utterance; a pause consumes it. */
    private fun decodePending(recognizer: OfflineRecognizer, live: Boolean) {
        val chunk = synchronized(pendingLock) {
            FloatArray(pending.size).also { result ->
                for (index in pending.indices) result[index] = pending[index]
            }
        }
        if (chunk.isEmpty()) return
        if (!live) synchronized(pendingLock) { pending.clear() }
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(chunk, 16_000)
            recognizer.decode(stream)
            val text = recognizer.getResult(stream).text.trim().takeIf { it.isNotEmpty() } ?: return
            val converted = TraditionalChinese.get(context).convert(text)
            onMainThread {
                if (live) {
                    onPartial(converted)
                } else {
                    onFinal(converted)
                }
            }
        } finally {
            stream.release()
        }
    }

    private fun offlineConfig(): OfflineRecognizerConfig {
        val directory = "${context.filesDir.path}/voice/${VoiceModelRegistry.model(mode).directoryName}"
        return OfflineRecognizerConfig().apply {
            featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80)
            modelConfig = OfflineModelConfig().apply {
                wenetCtc = OfflineWenetCtcModelConfig("$directory/model.int8.onnx")
                tokens = "$directory/tokens.txt"
                numThreads = 2
                provider = "cpu"
            }
        }
    }

    private fun report(message: String) = onMainThread { onStatus(message) }

    private fun onMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun formatMb(bytes: Long): String = "%.1f".format(bytes / 1_048_576.0)

    /** Simple VAD for FUTO-style hands-free stop after five seconds of silence. */
    private class SilenceWatcher(
        private val threshold: Float = 0.01f,
        private val timeoutSeconds: Float = 5f,
    ) {
        private var silentSeconds = 0f

        fun update(samples: FloatArray, count: Int): Boolean {
            var squareSum = 0.0
            for (index in 0 until count) {
                val value = samples[index].toDouble()
                squareSum += value * value
            }
            val rms = if (count == 0) 0.0 else kotlin.math.sqrt(squareSum / count)
            if (rms >= threshold) silentSeconds = 0f else silentSeconds += count / 16_000f
            return silentSeconds >= timeoutSeconds
        }
    }
}
