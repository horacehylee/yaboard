package com.horace.yaboard

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Fetches and unpacks model files into app-private storage. */
class ModelDownloader(private val context: Context) {
    fun interface ProgressListener {
        fun onProgress(done: Long, total: Long)
    }

    fun isReady(mode: VoiceMode): Boolean {
        val model = VoiceModelRegistry.model(mode)
        val modelReady = model.requiredFiles.all {
            File(VoiceModelRegistry.directory(context, mode), it).length() > 0L
        }
        val vadReady = VoiceModelRegistry.vadModel.requiredFiles.all {
            File(VoiceModelRegistry.vadDirectory(context), it).length() > 0L
        }
        return modelReady && vadReady
    }

    fun download(mode: VoiceMode, progress: ProgressListener) {
        val model = VoiceModelRegistry.model(mode)
        val target = VoiceModelRegistry.directory(context, mode)
        val modelReady = model.requiredFiles.all { File(target, it).length() > 0L }
        if (!modelReady) {
            target.mkdirs()
            model.requiredFiles.forEach { name ->
                val source = model.sources.getValue(name)
                downloadFile(source, File(target, name), progress)
            }
        }
        val vadDirectory = VoiceModelRegistry.vadDirectory(context)
        vadDirectory.mkdirs()
        VoiceModelRegistry.vadModel.requiredFiles.forEach { name ->
            downloadFile(VoiceModelRegistry.vadModel.sources.getValue(name), File(vadDirectory, name), progress)
        }
        val missing = model.requiredFiles.filterNot { File(target, it).length() > 0L } +
            VoiceModelRegistry.vadModel.requiredFiles.filterNot {
                File(VoiceModelRegistry.vadDirectory(context), it).length() > 0L
            }
        if (missing.isNotEmpty()) throw IllegalStateException("Model download incomplete: $missing")
        // The 2023-02-17 English model was replaced by the 2023-06-26 model; drop the stale files.
        File(context.filesDir, "voice/streaming-zipformer-en-20m").deleteRecursively()
    }

    private fun downloadFile(
        source: String,
        target: File,
        progress: ProgressListener,
    ) {
        if (target.length() > 0L) return
        val temp = File(target.parentFile, "${target.name}.part")
        val connection = URL(source).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "YaBoard/0.1")
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Download ${connection.responseCode}: $source")
            }
            connection.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastReport = -1L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        done += count
                        if (done - lastReport >= 512 * 1024) {
                            lastReport = done
                            progress.onProgress(done, connection.contentLengthLong)
                        }
                    }
                    output.flush()
                }
            }
            if (target.exists() && !target.delete()) throw IllegalStateException("Replace failed: ${target.path}")
            if (!temp.renameTo(target)) throw IllegalStateException("Rename failed: ${target.path}")
        } finally {
            connection.disconnect()
            temp.delete()
        }
    }

}
