package com.readalong.app

import android.app.Application
import com.readalong.app.data.LibraryStore
import com.readalong.app.playback.PlaybackService
import com.readalong.app.data.SettingsRepository
import com.readalong.app.tts.SpeechModelRepository

class ReadAlongApplication : Application() {

    val library: LibraryStore by lazy { LibraryStore(this) }

    val settings: SettingsRepository by lazy { SettingsRepository(this) }

    val speechModels: SpeechModelRepository by lazy { SpeechModelRepository(this) }

    override fun onCreate() {
        super.onCreate()
        PlaybackService.createChannel(this)
    }
}
