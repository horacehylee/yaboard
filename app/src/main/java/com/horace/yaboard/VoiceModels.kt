package com.horace.yaboard

import android.content.Context
import java.io.File

enum class VoiceMode { CANTONESE, ENGLISH }

data class VoiceModel(
    val directoryName: String,
    val requiredFiles: List<String>,
    val sources: Map<String, String>,
)

/** Small, CPU-only sherpa-onnx models. Download happens on first use. */
object VoiceModelRegistry {
    val vadModel = VoiceModel(
        directoryName = "silero-vad",
        requiredFiles = listOf("silero_vad.onnx"),
        sources = mapOf(
            "silero_vad.onnx" to "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
        ),
    )

    fun model(mode: VoiceMode): VoiceModel = when (mode) {
        VoiceMode.CANTONESE -> VoiceModel(
            directoryName = "wenetspeech-yue-u2pp-int8",
            requiredFiles = listOf("model.int8.onnx", "tokens.txt"),
            sources = mapOf(
                "model.int8.onnx" to "https://huggingface.co/csukuangfj/sherpa-onnx-wenetspeech-yue-u2pp-conformer-ctc-zh-en-cantonese-int8-2025-09-10/resolve/main/model.int8.onnx",
                "tokens.txt" to "https://huggingface.co/csukuangfj/sherpa-onnx-wenetspeech-yue-u2pp-conformer-ctc-zh-en-cantonese-int8-2025-09-10/resolve/main/tokens.txt",
            ),
        )
        VoiceMode.ENGLISH -> VoiceModel(
            directoryName = "streaming-zipformer-en-2023-06-26",
            requiredFiles = listOf(
                "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "tokens.txt",
            ),
            sources = mapOf(
                "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx" to "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26/resolve/main/encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx" to "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26/resolve/main/decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx" to "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26/resolve/main/joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "tokens.txt" to "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26/resolve/main/tokens.txt",
            ),
        )
    }

    fun directory(context: Context, mode: VoiceMode): File =
        File(context.filesDir, "voice/${model(mode).directoryName}")

    fun vadDirectory(context: Context): File =
        File(context.filesDir, "voice/${vadModel.directoryName}")
}
