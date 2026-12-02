package com.readalong.app.tts

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class SpeechModelDownloadStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    INSTALLED,
    FAILED,
}

data class SpeechModelDownloadState(
    val status: SpeechModelDownloadStatus = SpeechModelDownloadStatus.NOT_INSTALLED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else
            (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

/**
 * Downloads and deletes the optional neural voice models. Downloads live in an
 * application-scoped coroutine, so leaving Settings or the reader does not cancel
 * them; a partial file is written as a `.tmp` sibling and renamed on success.
 */
class SpeechModelRepository(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .build()

    private val lock = Any()
    private val jobs = mutableMapOf<String, Job>()
    private val calls = mutableMapOf<String, Call>()

    private val _states = MutableStateFlow(initialStates())
    val states: StateFlow<Map<String, SpeechModelDownloadState>> = _states.asStateFlow()

    fun fileFor(spec: SpeechModelSpec): File = SpeechModelCatalog.fileFor(appContext, spec)

    fun isInstalled(spec: SpeechModelSpec): Boolean {
        val file = fileFor(spec)
        return file.isFile && file.length() > 0L
    }

    fun download(spec: SpeechModelSpec) {
        if (isInstalled(spec)) {
            publish(spec.id, installedState(spec))
            return
        }
        synchronized(lock) {
            if (jobs[spec.id]?.isActive == true) return
            jobs[spec.id] = scope.launch { runDownload(spec) }
        }
    }

    fun cancelDownload(spec: SpeechModelSpec) {
        val job: Job?
        val call: Call?
        synchronized(lock) {
            job = jobs.remove(spec.id)
            call = calls.remove(spec.id)
        }
        call?.cancel()
        job?.cancel()
        tmpFile(spec).delete()
        publish(
            spec.id,
            if (isInstalled(spec)) installedState(spec) else SpeechModelDownloadState(
                totalBytes = spec.sizeBytes,
            ),
        )
    }

    fun delete(spec: SpeechModelSpec) {
        cancelDownload(spec)
        scope.launch {
            fileFor(spec).delete()
            tmpFile(spec).delete()
            publish(spec.id, SpeechModelDownloadState(totalBytes = spec.sizeBytes))
        }
    }

    private suspend fun runDownload(spec: SpeechModelSpec) {
        val target = fileFor(spec)
        val temporary = tmpFile(spec)
        try {
            target.parentFile?.mkdirs()
            temporary.delete()
            publish(
                spec.id,
                SpeechModelDownloadState(
                    status = SpeechModelDownloadStatus.DOWNLOADING,
                    totalBytes = spec.sizeBytes,
                ),
            )
            val request = Request.Builder()
                .url(spec.downloadUrl)
                .header("User-Agent", "ReadAlong/1.0 (Android)")
                .build()
            val call = httpClient.newCall(request)
            synchronized(lock) { calls[spec.id] = call }
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Download failed (HTTP ${response.code}). Try again later.")
                }
                val body = response.body
                    ?: throw IOException("Download failed: the server sent an empty response.")
                val total = body.contentLength().takeIf { it > 0L } ?: spec.sizeBytes
                var received = 0L
                var lastProgressAt = 0L
                val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                FileOutputStream(temporary).use { output ->
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            received += read
                            val now = System.currentTimeMillis()
                            if (now - lastProgressAt >= PROGRESS_INTERVAL_MS) {
                                lastProgressAt = now
                                publish(
                                    spec.id,
                                    SpeechModelDownloadState(
                                        status = SpeechModelDownloadStatus.DOWNLOADING,
                                        downloadedBytes = received,
                                        totalBytes = total,
                                    ),
                                )
                            }
                        }
                    }
                }
                if (received == 0L) throw IOException("Download failed: no data was received.")
            }

            currentCoroutineContext().ensureActive()
            target.delete()
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            if (!target.isFile || target.length() == 0L) {
                throw IOException("The downloaded model file is missing. Try again.")
            }
            publish(spec.id, installedState(spec))
        } catch (cancelled: CancellationException) {
            temporary.delete()
            publish(
                spec.id,
                if (isInstalled(spec)) installedState(spec) else SpeechModelDownloadState(
                    totalBytes = spec.sizeBytes,
                ),
            )
            throw cancelled
        } catch (error: Exception) {
            temporary.delete()
            publish(
                spec.id,
                SpeechModelDownloadState(
                    status = SpeechModelDownloadStatus.FAILED,
                    totalBytes = spec.sizeBytes,
                    errorMessage = error.message?.takeIf { it.isNotBlank() }
                        ?: "Download failed. Check your internet connection and try again.",
                ),
            )
        } finally {
            synchronized(lock) {
                jobs.remove(spec.id)
                calls.remove(spec.id)
            }
        }
    }

    private fun installedState(spec: SpeechModelSpec): SpeechModelDownloadState {
        val size = fileFor(spec).length().takeIf { it > 0L } ?: spec.sizeBytes
        return SpeechModelDownloadState(
            status = SpeechModelDownloadStatus.INSTALLED,
            downloadedBytes = size,
            totalBytes = size,
        )
    }

    private fun initialStates(): Map<String, SpeechModelDownloadState> =
        SpeechModelCatalog.ttsModels.associate { spec ->
            spec.id to if (isInstalled(spec)) installedState(spec)
            else SpeechModelDownloadState(totalBytes = spec.sizeBytes)
        }

    private fun publish(id: String, state: SpeechModelDownloadState) {
        _states.update { it + (id to state) }
    }

    private fun tmpFile(spec: SpeechModelSpec): File =
        File(fileFor(spec).parentFile, "${spec.fileName}.tmp")

    private companion object {
        const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        const val PROGRESS_INTERVAL_MS = 150L
    }
}
