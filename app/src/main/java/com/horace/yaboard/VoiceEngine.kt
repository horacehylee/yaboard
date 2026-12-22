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
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Owns microphone capture and sherpa-onnx recognition. Chinese uses the offline
 * Wenet model in 1-second chunks so the strip can show live text; English uses
 * the small streaming transducer.
 */
class VoiceEngine(
    private val context: Context,
    val mode: VoiceMode,
    private val onStatus: (String) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onStopped: () -> Unit,
    private val onSetupDone: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val recognitionId = AtomicInteger(0)
    private val downloading = AtomicBoolean(false)
    private var downloadStatus = ""

    private fun microphoneAllowed(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** True when ready; otherwise starts a background download that reports
     * progress via [onStatus] and its outcome via [onSetupDone]. */
    fun ensureModel(): Boolean {
        if (!microphoneAllowed()) {
            report("Mic blocked. Open YaBoard settings")
            return false
        }
        val downloader = ModelDownloader(context)
        if (downloader.isReady(mode)) return true
        if (!downloading.compareAndSet(false, true)) {
            report(downloadStatus)
            return false
        }
        report("Downloading voice model…")
        val id = recognitionId.incrementAndGet()
        Thread {
            var ok = false
            try {
                downloader.download(mode) { done, total ->
                    if (id == recognitionId.get() && total > 0) {
                        downloadStatus = "Downloading ${formatMb(done)} / ${formatMb(total)} MB"
                        report(downloadStatus)
                    }
                }
                ok = true
            } catch (error: Exception) {
                if (id == recognitionId.get()) report("Model download failed: ${error.message}")
            } finally {
                downloading.set(false)
            }
            if (id == recognitionId.get()) {
                onMainThread { onSetupDone(ok) }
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
        vadDetector?.release()
        vadDetector = null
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
                    encoder = "$directory/encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    decoder = "$directory/decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    joiner = "$directory/joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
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
        val speech = SpeechDetector(vad())
        val silence = SilenceTimer(timeoutSeconds = 3f)
        try {
            while (!stopRequested.get() && id == recognitionId.get()) {
                val count = audio.read(pcm, 0, pcm.size)
                if (count <= 0) continue
                for (index in 0 until count) samples[index] = pcm[index] / 32768f
                val speaking = speech.isSpeech(samples, count)
                reportLevel(samples, count, speaking)
                if (silence.update(speaking, count)) stopRequested.set(true)
                stream.acceptWaveform(samples, 16_000)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                recognizer.getResult(stream).text.trim().takeIf { it.isNotEmpty() }?.let {
                    onMainThread { onPartial(normalizeRecognition(it)) }
                }
                if (recognizer.isEndpoint(stream)) {
                    val sentence = recognizer.getResult(stream).text.trim()
                    recognizer.reset(stream)
                    if (sentence.isNotEmpty()) onMainThread { onFinal(normalizeRecognition(sentence)) }
                }
            }
            stream.inputFinished()
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            recognizer.getResult(stream).text.trim().takeIf { it.isNotEmpty() }?.let {
                onMainThread { onFinal(normalizeRecognition(it)) }
            }
        } finally {
            stream.release()
            recognizer.release()
        }
    }

    private val pending = ArrayList<Float>()
    private val pendingLock = Any()
    // Live preview re-decodes at most this much audio per tick, so a long
    // utterance costs seconds of decoding rather than the whole thing each
    // second; the pause and stop paths still decode the full buffer.
    private val livePreviewSamples = 3 * 16_000
    // Decoding runs off the audio loop: a long decode must never stall
    // audio.read, or level reports stop and the waveform goes binary.
    private val decodeExecutor = Executors.newSingleThreadExecutor()
    private val liveDecodeInFlight = AtomicBoolean(false)

    private fun recognizeOffline(audio: AudioRecord, id: Int) {
        val recognizer = OfflineRecognizer(null, offlineConfig())
        val pcm = ShortArray(1_600)
        val samples = FloatArray(pcm.size)
        val speech = SpeechDetector(vad())
        val silence = SilenceTimer(timeoutSeconds = 3f)
        val pause = SilenceTimer(timeoutSeconds = 0.7f)
        var speechSinceDecode = false
        try {
            while (!stopRequested.get() && id == recognitionId.get()) {
                val count = audio.read(pcm, 0, pcm.size)
                if (count <= 0) continue
                for (index in 0 until count) samples[index] = pcm[index] / 32768f
                val speaking = speech.isSpeech(samples, count)
                reportLevel(samples, count, speaking)
                if (speaking) speechSinceDecode = true
                if (silence.update(speaking, count)) stopRequested.set(true)
                synchronized(pendingLock) {
                    for (index in 0 until count) pending.add(samples[index])
                }
                // Live preview only decodes once speech has actually been
                // heard; silent mic seconds skip the ONNX decode entirely.
                // One live preview in flight at a time; queued decodes lag
                // behind real time anyway, so a newer snapshot wins.
                if (speechSinceDecode &&
                    pending.size >= 16_000 &&
                    liveDecodeInFlight.compareAndSet(false, true)
                ) {
                    decodePending(recognizer, live = true)
                    speechSinceDecode = false
                }
                if (pause.update(speaking, count)) {
                    pause.reset()
                    decodePending(recognizer, live = false)
                }
            }
            decodePending(recognizer, live = false)
            try {
                // Drain queued decodes: the last sentence commits before the
                // recognizer is released and dictation ends.
                decodeExecutor.submit {}.get()
            } catch (_: Exception) {
            }
        } finally {
            recognizer.release()
        }
    }

    /** Queue the pending utterance for decoding. Decoding never runs on the
     *  audio loop, so level reports keep their cadence for the waveform. */
    private fun decodePending(recognizer: OfflineRecognizer, live: Boolean) {
        val chunk = synchronized(pendingLock) {
            if (pending.isEmpty()) return
            val from = if (live) (pending.size - livePreviewSamples).coerceAtLeast(0) else 0
            FloatArray(pending.size - from).also { result ->
                for (index in from until pending.size) result[index - from] = pending[index]
            }.also { if (!live) pending.clear() }
        }
        decodeExecutor.execute {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(chunk, 16_000)
                recognizer.decode(stream)
                val text = recognizer.getResult(stream).text.trim().takeIf { it.isNotEmpty() }
                    ?: return@execute
                val normalized = normalizeRecognition(text)
                onMainThread {
                    if (live) onPartial(normalized) else onFinal(normalized)
                }
            } finally {
                stream.release()
                if (live) liveDecodeInFlight.set(false)
            }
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

    /** Both models emit uppercase English; Cantonese also converts to Traditional. */
    private fun normalizeRecognition(text: String): String {
        val converted = if (mode == VoiceMode.ENGLISH) text else TraditionalChinese.get(context).convert(text)
        return EnglishCasing.apply(converted)
    }

    private fun report(message: String) = onMainThread { onStatus(message) }

    /**
     * RMS of the newest mic window for the strip waveform, gated by the VAD
     * speech decision so ambient noise never paints bars; only actual
     * speech shows, which is also what the 3s silence cutoff acts on.
     */
    private fun reportLevel(samples: FloatArray, count: Int, speaking: Boolean) {
        if (!speaking) {
            onMainThread { onLevel(0f) }
            return
        }
        var sum = 0f
        for (index in 0 until count) sum += samples[index] * samples[index]
        val level = min(1f, sqrt(sum / count) * 8f)
        onMainThread { onLevel(level) }
    }

    private fun onMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun formatMb(bytes: Long): String = "%.1f".format(bytes / 1_048_576.0)

    @Volatile
    private var vadDetector: Vad? = null

    /** Silero VAD classifies speech; RMS alone mistakes background noise for speech.
     * The small detector is parsed once and shared across dictation sessions. */
    private fun vad(): Vad {
        val path = "${VoiceModelRegistry.vadDirectory(context).path}/silero_vad.onnx"
        return Vad(
            null,
            VadModelConfig().apply {
                sileroVadModelConfig = SileroVadModelConfig(
                    model = path,
                    threshold = 0.55f,
                    minSilenceDuration = 0.5f,
                    minSpeechDuration = 0.25f,
                    windowSize = 512,
                )
                sampleRate = 16_000
                numThreads = 1
                provider = "cpu"
            },
        ).also { vadDetector = it }
    }

    /**
     * Feeds sequential 512-sample Silero windows with noise hysteresis. A lone
     * loud frame is room noise, keyboard taps or breath; real speech keeps the
     * probability above the threshold across several windows. Without this the
     * silence timer never reaches its 5 second budget in daily use.
     */
    private class SpeechDetector(private val vad: Vad) {
        private val window = FloatArray(512)
        private var buffered = 0
        private var consecutiveSpeechWindows = 0

        fun isSpeech(samples: FloatArray, count: Int): Boolean {
            var speaking = false
            var source = 0
            while (source < count) {
                val copied = minOf(window.size - buffered, count - source)
                System.arraycopy(samples, source, window, buffered, copied)
                buffered += copied
                source += copied
                if (buffered == window.size) {
                    if (vad.compute(window) >= 0.60f) {
                        consecutiveSpeechWindows++
                        // Four windows is about 128 ms of sustained speech.
                        if (consecutiveSpeechWindows >= 4) speaking = true
                    } else {
                        consecutiveSpeechWindows = 0
                    }
                    buffered = 0
                }
            }
            return speaking
        }
    }

    private class SilenceTimer(
        private val timeoutSeconds: Float = 3f,
    ) {
        private var silentSeconds = 0f

        fun update(speaking: Boolean, count: Int): Boolean {
            if (speaking) silentSeconds = 0f else silentSeconds += count / 16_000f
            return silentSeconds >= timeoutSeconds
        }

        fun reset() {
            silentSeconds = 0f
        }
    }
}
