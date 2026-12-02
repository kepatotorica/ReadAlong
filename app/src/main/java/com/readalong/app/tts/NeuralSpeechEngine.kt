package com.readalong.app.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * On-device neural voices packaged as LiteRT-LM MediaPipe bundles. Synthesis is
 * streamed and written straight into an [AudioTrack]; word timestamps from the
 * model drive the same karaoke callback as the system engine.
 */
class NeuralSpeechEngine(
    context: Context,
    private val spec: SpeechModelSpec,
) : SpeechEngine {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "readalong-neural-tts")
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private var engine: com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech? = null
    private var playbackJob: Job? = null
    private var activeTrack: AudioTrack? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var generation = 0L

    @Volatile
    private var volume = 1f

    override val engineLabel: String = spec.name

    override fun voices(): List<VoiceOption> = spec.voices.map { voice ->
        VoiceOption(id = voice.id, label = voice.label, locale = voice.locale)
    }

    override suspend fun prepare(): String? = withContext(dispatcher) {
        if (engine != null) return@withContext null
        val file = SpeechModelCatalog.fileFor(appContext, spec)
        if (!file.isFile || file.length() == 0L) {
            return@withContext "Download ${spec.name} in the voice settings first."
        }
        try {
            val cache = File(appContext.cacheDir, "readalong_tts_cache").apply { mkdirs() }
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(file.absolutePath)
                .setDelegate(if (spec.supportsGpu) Delegate.GPU else Delegate.CPU)
                .build()
            val options = TextToSpeechOptions(
                baseOptions = baseOptions,
                defaultVoiceId = spec.defaultVoiceId,
                defaultLocale = spec.voices.firstOrNull()?.locale,
                cacheDirectory = cache.absolutePath,
            )
            engine = com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech.create(options)
            null
        } catch (error: Throwable) {
            "The ${spec.name} model could not be loaded. Delete and download it again."
        }
    }

    override fun speak(
        text: String,
        speed: Float,
        voiceId: String?,
        onRange: (Int, Int) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        stopInternal(clearCallbacks = true)
        val model = engine
        if (model == null) {
            onError("Download ${spec.name} in the voice settings first.")
            return
        }
        val currentGeneration = ++generation
        val effectiveVoice = voiceId
            ?.takeIf { id -> spec.voices.any { it.id == id } }
            ?: spec.defaultVoiceId
        val locale = spec.voices.firstOrNull { it.id == effectiveVoice }?.locale

        playbackJob = scope.launch {
            var track: AudioTrack? = null
            var sampleRateHz = NEURAL_SAMPLE_RATE
            var renderedSamples = 0L
            try {
                val estimatedTotalSamples =
                    (text.length / ESTIMATED_CHARS_PER_SECOND * NEURAL_SAMPLE_RATE).toLong()
                val options = SynthesisOptions(
                    voiceId = effectiveVoice,
                    locale = if (spec.passLocaleWithExplicitVoice) locale else null,
                )
                model.synthesizeStream(text, options).collect { chunk ->
                    if (currentGeneration != generation) return@collect
                    val samples = chunk.samples
                    if (samples.isEmpty()) return@collect
                    val audio = track ?: createAudioTrack(
                        chunk.sampleRateHz.takeIf { it > 0 } ?: NEURAL_SAMPLE_RATE,
                    ).also { created ->
                        sampleRateHz = chunk.sampleRateHz.takeIf { it > 0 } ?: NEURAL_SAMPLE_RATE
                        track = created
                        activeTrack = created
                        requestAudioFocus()
                        created.play()
                        runCatching {
                            created.playbackParams = created.playbackParams
                                .setSpeed(speed.coerceIn(0.5f, 2.5f))
                        }
                    }
                    writeSamples(audio, samples)
                    renderedSamples += samples.size

                    val timestamps = chunk.wordTimestamps
                    if (timestamps.isNotEmpty()) {
                        for (stamp in timestamps) {
                            val start = stamp.startChar.coerceIn(0, text.length)
                            val end = stamp.endChar.coerceIn(start, text.length)
                            if (end > start) {
                                mainHandler.post {
                                    if (currentGeneration == generation) onRange(start, end)
                                }
                            }
                        }
                    } else if (estimatedTotalSamples > 0L) {
                        val offset = (
                            renderedSamples.toFloat() / estimatedTotalSamples * text.length
                            ).toInt().coerceIn(0, text.length)
                        mainHandler.post {
                            if (currentGeneration == generation) {
                                onRange(offset, (offset + 1).coerceAtMost(text.length))
                            }
                        }
                    }
                    ensureActive()
                }

                if (renderedSamples == 0L) {
                    mainHandler.post {
                        if (currentGeneration == generation) {
                            onError(
                                "The voice model returned no audio. Try another voice or model.",
                            )
                        }
                    }
                    return@launch
                }

                // Writes return once AudioTrack has buffer space; wait for the sound
                // to actually reach the speaker before reporting completion.
                val playback = track
                if (playback != null) {
                    // Slower playback needs proportionally more wall-clock time before
                    // the last sample reaches the speaker.
                    val playbackMillis = renderedSamples * 1000L / sampleRateHz
                    val drainDeadline = SystemClock.elapsedRealtime() +
                        (playbackMillis / speed.coerceIn(0.5f, 2.5f)).toLong() + 3_000L
                    while (currentGeneration == generation &&
                        playback.playbackHeadPosition.toLong() < renderedSamples &&
                        SystemClock.elapsedRealtime() < drainDeadline
                    ) {
                        delay(20)
                    }
                }
                mainHandler.post {
                    if (currentGeneration == generation) onDone()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                mainHandler.post {
                    if (currentGeneration == generation) {
                        onError("Speech playback failed. Try again or pick another voice.")
                    }
                }
            } finally {
                track?.let(::releaseAudioTrack)
                if (currentGeneration == generation) abandonAudioFocus()
            }
        }
    }

    private fun createAudioTrack(sampleRateHz: Int): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        require(minBuffer > 0) {
            "Audio output does not support ${sampleRateHz} Hz mono speech."
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(max(minBuffer, sampleRateHz * Float.SIZE_BYTES / 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IllegalStateException("Audio output could not be initialized.")
        }
        // New sentences get a fresh track, so carry the current gain over.
        runCatching { track.setVolume(volume) }
        return track
    }

    private fun writeSamples(track: AudioTrack, samples: FloatArray) {
        var offset = 0
        while (offset < samples.size) {
            val written = track.write(
                samples,
                offset,
                samples.size - offset,
                AudioTrack.WRITE_BLOCKING,
            )
            if (written <= 0) {
                if (written < 0) throw IllegalStateException("AudioTrack write failed ($written).")
                return
            }
            offset += written
        }
    }

    private fun requestAudioFocus() {
        val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { }
            .build()
        audioFocusRequest = request
        runCatching { manager.requestAudioFocus(request) }
    }

    private fun abandonAudioFocus() {
        val request = audioFocusRequest ?: return
        audioFocusRequest = null
        val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching { manager.abandonAudioFocusRequest(request) }
    }

    private fun releaseAudioTrack(track: AudioTrack) {
        if (activeTrack === track) activeTrack = null
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.stop() }
        runCatching { track.release() }
    }

    private fun stopInternal(clearCallbacks: Boolean) {
        generation++
        playbackJob?.cancel()
        playbackJob = null
        runCatching { engine?.cancel() }
        activeTrack?.let { track ->
            activeTrack = null
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        abandonAudioFocus()
    }

    override fun setVolume(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        volume = clamped
        runCatching { activeTrack?.setVolume(clamped) }
    }

    override fun stop() = stopInternal(clearCallbacks = true)

    override fun release() {
        stopInternal(clearCallbacks = true)
        val model = engine
        engine = null
        if (model != null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { model.close() }
            }
        }
        scope.cancel()
        executor.shutdown()
    }

    private companion object {
        const val NEURAL_SAMPLE_RATE = 24_000
        const val ESTIMATED_CHARS_PER_SECOND = 14f
    }
}
