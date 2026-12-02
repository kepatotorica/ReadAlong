package com.readalong.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.readAlongDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "readalong_settings",
)

/** Settings plus the per-book "where was I" markers. */
class SettingsRepository(private val context: Context) {

    private val store = context.readAlongDataStore
    private val json = Json { ignoreUnknownKeys = true }
    private val progressSerializer = MapSerializer(String.serializer(), ReadingProgress.serializer())

    private val safeData: Flow<Preferences> = store.data.catch { error ->
        if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
        else throw error
    }

    val fontSizeSp: Flow<Int> = safeData.map { it[FONT_SIZE] ?: 19 }
    val lineHeight: Flow<Float> = safeData.map { it[LINE_HEIGHT] ?: 1.55f }
    val font: Flow<ReaderFont> = safeData.map { prefs ->
        runCatching { ReaderFont.valueOf(prefs[FONT] ?: "") }.getOrDefault(ReaderFont.SERIF)
    }
    val readerTheme: Flow<ReaderTheme> = safeData.map { prefs ->
        runCatching { ReaderTheme.valueOf(prefs[THEME] ?: "") }.getOrDefault(ReaderTheme.PAPER)
    }
    val keepScreenOn: Flow<Boolean> = safeData.map { it[KEEP_SCREEN_ON] ?: true }
    val followReading: Flow<Boolean> = safeData.map { it[FOLLOW_READING] ?: true }

    val speechModelId: Flow<String?> = safeData.map { it[SPEECH_MODEL]?.takeIf(String::isNotBlank) }
    val systemVoice: Flow<String?> = safeData.map { it[SYSTEM_VOICE]?.takeIf(String::isNotBlank) }
    val neuralVoice: Flow<String?> = safeData.map { it[NEURAL_VOICE]?.takeIf(String::isNotBlank) }
    val speechSpeed: Flow<Float> = safeData.map { (it[SPEECH_SPEED] ?: 1f).coerceIn(0.5f, 2.5f) }

    val readingPreferences: Flow<ReadingPreferences> = safeData.map { prefs ->
        ReadingPreferences(
            fontSizeSp = (prefs[FONT_SIZE] ?: 19).coerceIn(13, 34),
            lineHeight = (prefs[LINE_HEIGHT] ?: 1.55f).coerceIn(1.15f, 2.2f),
            font = runCatching { ReaderFont.valueOf(prefs[FONT] ?: "") }
                .getOrDefault(ReaderFont.SERIF),
            theme = runCatching { ReaderTheme.valueOf(prefs[THEME] ?: "") }
                .getOrDefault(ReaderTheme.PAPER),
            keepScreenOn = prefs[KEEP_SCREEN_ON] ?: true,
            followReading = prefs[FOLLOW_READING] ?: true,
        )
    }

    val speechPreferences: Flow<SpeechPreferences> = safeData.map { prefs ->
        SpeechPreferences(
            modelId = prefs[SPEECH_MODEL]?.takeIf(String::isNotBlank),
            systemVoice = prefs[SYSTEM_VOICE]?.takeIf(String::isNotBlank),
            neuralVoice = prefs[NEURAL_VOICE]?.takeIf(String::isNotBlank),
            speed = (prefs[SPEECH_SPEED] ?: 1f).coerceIn(0.5f, 2.5f),
        )
    }

    val progress: Flow<Map<String, ReadingProgress>> = safeData.map { prefs ->
        val raw = prefs[PROGRESS] ?: return@map emptyMap()
        runCatching {
            json.decodeFromString(progressSerializer, raw)
        }.getOrDefault(emptyMap())
    }

    suspend fun progressFor(bookId: String): ReadingProgress? = progress.first()[bookId]

    suspend fun saveProgress(bookId: String, chapter: Int, sentence: Int) {
        store.edit { prefs ->
            val current = runCatching {
                json.decodeFromString(progressSerializer, prefs[PROGRESS] ?: "{}")
            }.getOrDefault(emptyMap())
            val updated = current + (bookId to ReadingProgress(
                chapter = chapter,
                sentence = sentence,
                updatedAt = System.currentTimeMillis(),
            ))
            prefs[PROGRESS] = json.encodeToString(progressSerializer, updated)
        }
    }

    suspend fun clearProgress(bookId: String) {
        store.edit { prefs ->
            val current = runCatching {
                json.decodeFromString(progressSerializer, prefs[PROGRESS] ?: "{}")
            }.getOrDefault(emptyMap())
            if (bookId !in current) return@edit
            prefs[PROGRESS] = json.encodeToString(progressSerializer, current - bookId)
        }
    }

    suspend fun setFontSize(value: Int) {
        store.edit { it[FONT_SIZE] = value.coerceIn(13, 34) }
    }

    suspend fun setLineHeight(value: Float) {
        store.edit { it[LINE_HEIGHT] = value.coerceIn(1.15f, 2.2f) }
    }

    suspend fun setFont(value: ReaderFont) {
        store.edit { it[FONT] = value.name }
    }

    suspend fun setReaderTheme(value: ReaderTheme) {
        store.edit { it[THEME] = value.name }
    }

    suspend fun setKeepScreenOn(value: Boolean) {
        store.edit { it[KEEP_SCREEN_ON] = value }
    }

    suspend fun setFollowReading(value: Boolean) {
        store.edit { it[FOLLOW_READING] = value }
    }

    suspend fun setSpeechModel(id: String?) {
        store.edit { it[SPEECH_MODEL] = id ?: "" }
    }

    suspend fun setSystemVoice(name: String?) {
        store.edit { it[SYSTEM_VOICE] = name ?: "" }
    }

    suspend fun setNeuralVoice(id: String?) {
        store.edit { it[NEURAL_VOICE] = id ?: "" }
    }

    suspend fun setSpeechSpeed(value: Float) {
        store.edit { it[SPEECH_SPEED] = value.coerceIn(0.5f, 2.5f) }
    }

    private companion object {
        val FONT_SIZE = intPreferencesKey("font_size")
        val LINE_HEIGHT = floatPreferencesKey("line_height")
        val FONT = stringPreferencesKey("font")
        val THEME = stringPreferencesKey("reader_theme")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val FOLLOW_READING = booleanPreferencesKey("follow_reading")
        val SPEECH_MODEL = stringPreferencesKey("speech_model")
        val SYSTEM_VOICE = stringPreferencesKey("system_voice")
        val NEURAL_VOICE = stringPreferencesKey("neural_voice")
        val SPEECH_SPEED = floatPreferencesKey("speech_speed")
        val PROGRESS = stringPreferencesKey("reading_progress")
    }
}
