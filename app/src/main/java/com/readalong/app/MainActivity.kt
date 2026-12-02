package com.readalong.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.readalong.app.data.Book
import com.readalong.app.playback.PlaybackService
import com.readalong.app.ui.ReadAlongRoot
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val pendingImport = MutableStateFlow<Uri?>(null)
    private val pendingBookId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingImport.value = intent?.importUri()
        pendingBookId.value = PlaybackService.bookId(intent)
        val app = application as ReadAlongApplication
        setContent {
            val importUri by pendingImport.collectAsStateWithLifecycle()
            val bookId by pendingBookId.collectAsStateWithLifecycle()
            val books by app.library.books.collectAsStateWithLifecycle()
            var openedBook by remember { mutableStateOf<Book?>(null) }

            // The reading notification needs this permission to be visible on
            // Android 13+, so ask the first time a book is opened.
            val context = LocalContext.current
            val notificationPermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { }
            LaunchedEffect(openedBook?.id) {
                if (openedBook == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    return@LaunchedEffect
                }
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            LaunchedEffect(bookId, books) {
                val wanted = bookId ?: return@LaunchedEffect
                val book = books.firstOrNull { it.id == wanted } ?: return@LaunchedEffect
                openedBook = book
                pendingBookId.value = null
            }

            ReadAlongRoot(
                library = app.library,
                settings = app.settings,
                speechModels = app.speechModels,
                openedBook = openedBook,
                onOpenBook = { openedBook = it },
                onCloseBook = { openedBook = null },
                importUri = importUri,
                onImportHandled = { pendingImport.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.importUri()?.let { pendingImport.value = it }
        PlaybackService.bookId(intent)?.let { pendingBookId.value = it }
    }
}

private fun Intent.importUri(): Uri? =
    data?.takeIf { it.scheme == "content" || it.scheme == "file" }
