package com.readalong.app.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.readalong.app.data.Book
import com.readalong.app.data.LibraryStore
import com.readalong.app.data.SettingsRepository
import com.readalong.app.tts.SpeechModelRepository
import com.readalong.app.ui.library.LibraryScreen
import com.readalong.app.ui.reader.ReaderScreen
import com.readalong.app.ui.settings.SettingsScreen
import com.readalong.app.ui.theme.ReadAlongTheme

@Composable
fun ReadAlongRoot(
    library: LibraryStore,
    settings: SettingsRepository,
    speechModels: SpeechModelRepository,
    openedBook: Book?,
    onOpenBook: (Book) -> Unit,
    onCloseBook: () -> Unit,
    importUri: Uri?,
    onImportHandled: () -> Unit,
) {
    ReadAlongTheme {
        var showSettings by rememberSaveable { mutableStateOf(false) }

        BackHandler(enabled = showSettings || openedBook != null) {
            when {
                showSettings -> showSettings = false
                openedBook != null -> onCloseBook()
            }
        }

        when {
            showSettings -> SettingsScreen(
                settings = settings,
                speechModels = speechModels,
                onBack = { showSettings = false },
            )

            openedBook != null -> ReaderScreen(
                book = openedBook,
                library = library,
                settings = settings,
                speechModels = speechModels,
                onBack = onCloseBook,
            )

            else -> LibraryScreen(
                library = library,
                settings = settings,
                onOpenBook = onOpenBook,
                onOpenSettings = { showSettings = true },
                importUri = importUri,
                onImportHandled = onImportHandled,
            )
        }
    }
}
