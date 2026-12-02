package com.readalong.app.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.readalong.app.data.Book
import com.readalong.app.data.LibraryStore
import com.readalong.app.data.SettingsRepository
import com.readalong.app.data.SpeechPreferences
import com.readalong.app.playback.PlaybackRegistry
import com.readalong.app.tts.PlaybackState
import com.readalong.app.tts.SpeechModelRepository
import com.readalong.app.tts.SpeechScript
import com.readalong.app.ui.settings.ReadingPreferencesControls
import com.readalong.app.ui.theme.ReaderPalette
import com.readalong.app.ui.theme.ReaderPaletteTheme
import com.readalong.app.ui.theme.readerPalette
import com.readalong.app.ui.theme.readerTextStyle
import com.readalong.app.ui.voice.VoiceSettingsSection
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    book: Book,
    library: LibraryStore,
    settings: SettingsRepository,
    speechModels: SpeechModelRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val controller = remember(book.id) {
        // Reattach to a session that kept reading while this screen was closed.
        PlaybackRegistry.current(book.id)
            ?: ReaderController(context, book, library, settings, speechModels)
    }
    DisposableEffect(controller) {
        onDispose {
            // A speaking session belongs to PlaybackService until it stops.
            if (!controller.playback.value.isPlaying) {
                PlaybackRegistry.clear(controller)
                controller.close()
            }
        }
    }

    val scope = rememberCoroutineScope()
    val playback by controller.playback.collectAsStateWithLifecycle()
    val preferences = controller.readingPreferences
    val palette = readerPalette(preferences.theme)
    val textStyle = readerTextStyle(
        fontSizeSp = preferences.fontSizeSp,
        lineHeightMultiplier = preferences.lineHeight,
        font = preferences.font,
    )
    val chapters = controller.chapters
    val chapter = chapters.getOrNull(controller.chapterIndex)
    val paragraphs = remember(chapter?.text) { splitIntoParagraphs(chapter?.text.orEmpty()) }
    val listState = rememberLazyListState()
    // Where the spoken sentence sits inside each paragraph, reported by the
    // paragraph as it lays out, so follow-scroll can centre that line.
    val sentenceAnchors = remember(chapter?.text) { mutableStateMapOf<Int, SentenceAnchor>() }
    // Each paragraph's text layout, so a hand scroll can tell which line is at
    // the top of the page.
    val paragraphLayouts = remember(chapter?.text) { mutableStateMapOf<Int, TextLayoutResult>() }
    var followHold by remember { mutableStateOf(false) }
    var followTick by remember { mutableIntStateOf(0) }
    var programmaticScrolls by remember { mutableIntStateOf(0) }
    var listTop by remember { mutableFloatStateOf(0f) }
    var listHeight by remember { mutableFloatStateOf(0f) }

    var showContents by rememberSaveable { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showVoice by rememberSaveable { mutableStateOf(false) }
    var showSleepTimer by rememberSaveable { mutableStateOf(false) }

    val view = LocalView.current
    DisposableEffect(preferences.keepScreenOn) {
        view.keepScreenOn = preferences.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    val activeSentence = controller.script?.sentences?.getOrNull(playback.sentenceIndex)
    val activeParagraph = if (activeSentence == null) {
        -1
    } else {
        paragraphs.indexOfLast { it.start <= activeSentence.start }
    }
    // Item 0 is the chapter heading, so paragraphs start at item 1.
    val activeItem = activeParagraph + 1
    // Only trust the anchor once the paragraph has laid out the sentence that is
    // actually being spoken; otherwise the view lands one sentence behind.
    val activeAnchor = if (activeParagraph >= 0) {
        sentenceAnchors[activeItem]
            ?.takeIf { it.sentence == playback.sentenceIndex }
            ?.centre
    } else {
        null
    }

    suspend fun centreOn(itemIndex: Int) {
        if (itemIndex <= 0) return
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == itemIndex }) {
            // Bring the paragraph in first; its layout then reports the anchor.
            listState.scrollToItem(itemIndex)
            return
        }
        val anchor = sentenceAnchors[itemIndex]
            ?.takeIf { it.sentence == playback.sentenceIndex }
            ?: return
        if (listHeight <= 0f) return
        val layout = listState.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == itemIndex } ?: return
        // Measured against the list's real bounds on screen, because the layout's
        // viewport offsets include the content padding and bias the target.
        val anchorOnScreen = listTop + (item.offset - layout.viewportStartOffset) + anchor.centre
        val delta = anchorOnScreen - (listTop + listHeight / 2f)
        if (abs(delta) > 4f) listState.animateScrollBy(delta)
    }

    /** Character offset of the line at the top edge of the page, or null if unknown. */
    fun charOffsetAtViewportTop(): Int? {
        val layout = listState.layoutInfo
        // Item 0 is the chapter heading, so paragraphs start at item 1.
        val item = layout.visibleItemsInfo.firstOrNull { it.index > 0 } ?: return null
        val paragraph = paragraphs.getOrNull(item.index - 1) ?: return null
        val result = paragraphLayouts[item.index] ?: return paragraph.start
        // How far the top edge of the page falls below the paragraph's own top.
        val down = (layout.viewportStartOffset - item.offset).coerceAtLeast(0).toFloat()
        val offset = result.getOffsetForPosition(Offset(0f, down))
        return paragraph.start + offset.coerceIn(0, paragraph.text.length)
    }

    // Opening a chapter lands on the sentence that was being read.
    LaunchedEffect(controller.chapterIndex, controller.script) {
        programmaticScrolls++
        try {
            listState.scrollToItem(activeItem.coerceAtLeast(0))
        } finally {
            programmaticScrolls--
        }
    }

    // Audiobook mode keeps the spoken sentence in the middle of the screen.
    LaunchedEffect(
        activeItem,
        activeAnchor,
        playback.sentenceIndex,
        playback.isPlaying,
        controller.chapterIndex,
        preferences.followReading,
        followHold,
        followTick,
    ) {
        if (!preferences.followReading) return@LaunchedEffect
        if (!playback.isPlaying || followHold || activeParagraph < 0) return@LaunchedEffect
        programmaticScrolls++
        try {
            centreOn(activeItem)
        } finally {
            programmaticScrolls--
        }
    }

    // Scrolling by hand takes the view back for ten seconds. With the voice
    // silent it instead moves the reading position to the sentence at the top of
    // the page, so a reader following along by eye keeps their place.
    LaunchedEffect(listState, preferences.followReading, controller.chapterIndex) {
        // Only a scroll the reader started counts; ours already land on the
        // sentence that is the reading position.
        var manual: Boolean? = null
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling ->
                if (scrolling) {
                    manual = programmaticScrolls == 0
                    if (preferences.followReading && manual == true) {
                        followHold = true
                        followTick++
                    }
                    return@collect
                }
                val wasManual = manual == true
                manual = null
                if (!wasManual || controller.playback.value.isPlaying) return@collect
                val script = controller.script ?: return@collect
                val offset = charOffsetAtViewportTop() ?: return@collect
                if (script.sentenceAt(offset) == controller.playback.value.sentenceIndex) return@collect
                // Same path as tapping a sentence: it moves and saves the place.
                controller.seekToChar(offset)
            }
    }

    LaunchedEffect(followHold, followTick) {
        if (!followHold) return@LaunchedEffect
        delay(10_000)
        followHold = false
        followTick++
    }

    Scaffold(
        containerColor = palette.background,
        topBar = {
            ReaderTopBar(
                bookTitle = book.title,
                chapterLabel = if (chapter != null) {
                    "Chapter ${controller.chapterIndex + 1} of ${chapters.size} · ${chapter.title}"
                } else {
                    ""
                },
                palette = palette,
                onBack = onBack,
                onContents = { showContents = true },
                onAppearance = { showAppearance = true },
                onSleepTimer = { showSleepTimer = true },
                sleepTimerActive = controller.sleepTimer != null,
            )
        },
        bottomBar = {
            PlaybackBar(
                palette = palette,
                playback = playback,
                isPreparingVoice = controller.isPreparingVoice,
                speechError = controller.voiceError,
                speed = controller.speechPreferences.speed,
                // Read inside the bar so the ticking countdown only recomposes it.
                sleepRemainingSeconds = { controller.sleepRemainingSeconds },
                onToggle = { controller.togglePlayback() },
                onPrevious = { controller.skipToPreviousSentence() },
                onNext = { controller.skipToNextSentence() },
                onVoice = { showVoice = true },
                onSpeed = { showVoice = true },
                onDismissError = { controller.dismissSpeechError() },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                controller.isLoading -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = palette.accent,
                )

                controller.loadError != null -> LoadFailure(
                    message = controller.loadError ?: "",
                    palette = palette,
                    onBack = onBack,
                )

                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coordinates ->
                            val bounds = coordinates.boundsInWindow()
                            listTop = bounds.top
                            listHeight = bounds.height
                        },
                    contentPadding = PaddingValues(
                        start = 24.dp,
                        end = 24.dp,
                        top = 8.dp,
                        bottom = 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item(key = "chapter-heading") {
                        ChapterHeading(
                            title = chapter?.title ?: book.title,
                            textStyle = textStyle,
                            palette = palette,
                        )
                    }
                    itemsIndexed(
                        items = paragraphs,
                        key = { index, _ -> "paragraph-$index" },
                    ) { index, paragraph ->
                        ReaderParagraph(
                            paragraph = paragraph,
                            style = textStyle,
                            palette = palette,
                            script = controller.script,
                            playback = playback,
                            onSeek = controller::seekToChar,
                            onAnchor = { sentence, y ->
                                sentenceAnchors[index + 1] = SentenceAnchor(sentence, y)
                            },
                            onLayout = { paragraphLayouts[index + 1] = it },
                        )
                    }
                    item(key = "chapter-footer") {
                        ChapterFooter(
                            palette = palette,
                            hasPrevious = controller.chapterIndex > 0,
                            hasNext = controller.chapterIndex + 1 < chapters.size,
                            onPrevious = { controller.previousChapter() },
                            onNext = { controller.nextChapter() },
                        )
                    }
                }
            }
        }
    }

    if (showContents) {
        ModalBottomSheet(
            onDismissRequest = { showContents = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
                Text(
                    text = "Contents",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                LazyColumn(modifier = Modifier.heightIn(max = 520.dp)) {
                    itemsIndexed(chapters) { index, item ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = item.title,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = { Text("Chapter ${index + 1}") },
                            trailingContent = {
                                if (index == controller.chapterIndex) {
                                    Icon(Icons.Filled.Check, contentDescription = "Current chapter")
                                }
                            },
                            colors = ListItemDefaults.colors(
                                containerColor = if (index == controller.chapterIndex) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    Color.Transparent
                                },
                            ),
                            modifier = Modifier.pointerInput(index) {
                                detectTapGestures {
                                    showContents = false
                                    controller.openChapter(
                                        index = index,
                                        autoPlay = playback.isPlaying,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showAppearance) {
        ModalBottomSheet(
            onDismissRequest = { showAppearance = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Text("Reading appearance", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                ReadingPreferencesControls(
                    preferences = preferences,
                    onFontSize = { value -> scope.launch { settings.setFontSize(value) } },
                    onLineHeight = { value -> scope.launch { settings.setLineHeight(value) } },
                    onFont = { value -> scope.launch { settings.setFont(value) } },
                    onTheme = { value -> scope.launch { settings.setReaderTheme(value) } },
                    onKeepScreenOn = { value -> scope.launch { settings.setKeepScreenOn(value) } },
                    onFollowReading = { value -> scope.launch { settings.setFollowReading(value) } },
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showSleepTimer) {
        ModalBottomSheet(
            onDismissRequest = { showSleepTimer = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            ) {
                Text(
                    text = "Sleep timer",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                Text(
                    text = if (controller.sleepTimer != null) {
                        "Playback stops in ${countdown(controller.sleepRemainingSeconds)}."
                    } else {
                        "Stop reading automatically after a set time."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                Spacer(Modifier.height(8.dp))
                if (controller.sleepTimer != null) {
                    ListItem(
                        headlineContent = { Text("Turn off timer") },
                        modifier = Modifier.clickable {
                            controller.cancelSleepTimer()
                            showSleepTimer = false
                        },
                    )
                }
                SLEEP_TIMER_CHOICES.forEach { minutes ->
                    ListItem(
                        headlineContent = { Text(sleepTimerLabel(minutes)) },
                        trailingContent = {
                            if (controller.sleepTimer?.durationMinutes == minutes) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = "Selected",
                                    tint = palette.accent,
                                )
                            }
                        },
                        modifier = Modifier.clickable {
                            controller.startSleepTimer(minutes)
                            showSleepTimer = false
                        },
                    )
                }
            }
        }
    }

    if (showVoice) {
        ModalBottomSheet(
            onDismissRequest = { showVoice = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = palette.surface,
            contentColor = palette.text,
        ) {
            val currentSpeech by settings.speechPreferences
                .collectAsStateWithLifecycle(initialValue = SpeechPreferences())
            ReaderPaletteTheme(palette) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text("Audiobook voice", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Tap any sentence in the book to start reading from there.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    VoiceSettingsSection(
                        preferences = currentSpeech,
                        speechModels = speechModels,
                        palette = palette,
                        onSelectModel = { id -> scope.launch { settings.setSpeechModel(id) } },
                        onSelectSystemVoice = { id -> scope.launch { settings.setSystemVoice(id) } },
                        onSelectNeuralVoice = { id -> scope.launch { settings.setNeuralVoice(id) } },
                        onSpeedChange = { value -> scope.launch { settings.setSpeechSpeed(value) } },
                        // A preview and the book must not talk over each other.
                        onSampleStart = { controller.pauseIfPlaying() },
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun ReaderTopBar(
    bookTitle: String,
    chapterLabel: String,
    palette: ReaderPalette,
    onBack: () -> Unit,
    onContents: () -> Unit,
    onAppearance: () -> Unit,
    onSleepTimer: () -> Unit,
    sleepTimerActive: Boolean,
) {
    Surface(color = palette.background) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to library",
                    tint = palette.text,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bookTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (chapterLabel.isNotBlank()) {
                    Text(
                        text = chapterLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onSleepTimer) {
                Icon(
                    imageVector = Icons.Outlined.Bedtime,
                    contentDescription = "Sleep timer",
                    tint = if (sleepTimerActive) palette.accent else palette.text,
                )
            }
            IconButton(onClick = onContents) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.List,
                    contentDescription = "Table of contents",
                    tint = palette.text,
                )
            }
            IconButton(onClick = onAppearance) {
                Icon(
                    imageVector = Icons.Outlined.TextFields,
                    contentDescription = "Reading appearance",
                    tint = palette.text,
                )
            }
        }
    }
}

@Composable
private fun ChapterHeading(
    title: String,
    textStyle: TextStyle,
    palette: ReaderPalette,
) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(
            text = title,
            style = textStyle.copy(
                fontSize = (textStyle.fontSize.value * 1.4f).sp,
                lineHeight = (textStyle.fontSize.value * 1.4f * 1.2f).sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = palette.text,
        )
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = palette.mutedText.copy(alpha = 0.25f))
    }
}

@Composable
private fun ReaderParagraph(
    paragraph: ParagraphText,
    style: TextStyle,
    palette: ReaderPalette,
    script: SpeechScript?,
    playback: PlaybackState,
    onSeek: (Int) -> Unit,
    onAnchor: (sentence: Int, centre: Float) -> Unit,
    onLayout: (TextLayoutResult) -> Unit,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val latestLayout by rememberUpdatedState(layout)
    val latestSeek by rememberUpdatedState(onSeek)

    val annotated = remember(
        paragraph.text,
        paragraph.start,
        script,
        playback.sentenceIndex,
        playback.wordStart,
        playback.wordEnd,
        palette.accent,
    ) {
        buildAnnotatedParagraph(paragraph, script, playback, palette)
    }

    Text(
        text = annotated,
        style = style,
        color = palette.text,
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(script) {
                detectTapGestures { position ->
                    latestLayout?.let { result ->
                        val offset = result.getOffsetForPosition(position)
                        latestSeek(paragraph.start + offset)
                    }
                }
            },
        onTextLayout = { result ->
            layout = result
            onLayout(result)
            val index = playback.sentenceIndex
            val sentence = script?.sentences?.getOrNull(index)
            val offset = if (sentence == null) -1 else sentence.start - paragraph.start
            if (offset in 0 until paragraph.text.length) {
                // The middle of the character box is the visual middle of the line.
                val box = result.getBoundingBox(offset)
                onAnchor(index, (box.top + box.bottom) / 2f)
            }
        },
    )
}

@Composable
private fun ChapterFooter(
    palette: ReaderPalette,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasPrevious) {
            TextButton(onClick = onPrevious) {
                Text("Previous chapter", color = palette.accent)
            }
        }
        Spacer(Modifier.weight(1f))
        if (hasNext) {
            TextButton(onClick = onNext) {
                Text("Next chapter", color = palette.accent)
            }
        }
    }
}

@Composable
private fun PlaybackBar(
    palette: ReaderPalette,
    playback: PlaybackState,
    isPreparingVoice: Boolean,
    speechError: String?,
    speed: Float,
    sleepRemainingSeconds: () -> Int,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onVoice: () -> Unit,
    onSpeed: () -> Unit,
    onDismissError: () -> Unit,
) {
    Surface(color = palette.surface, shadowElevation = 10.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            val sleepRemaining = sleepRemainingSeconds()
            val error = speechError ?: playback.error
            if (error != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp),
                    )
                    IconButton(onClick = onDismissError) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Dismiss",
                            tint = palette.mutedText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrevious) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "Previous sentence",
                        tint = palette.text,
                    )
                }
                FilledIconButton(
                    onClick = onToggle,
                    modifier = Modifier.size(50.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = palette.accent,
                        contentColor = onAccentColor(palette),
                    ),
                ) {
                    when {
                        isPreparingVoice -> CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = onAccentColor(palette),
                            strokeWidth = 2.dp,
                        )

                        playback.isPlaying -> Icon(
                            Icons.Filled.Pause,
                            contentDescription = "Pause",
                            modifier = Modifier.size(28.dp),
                        )

                        else -> Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = "Listen from here",
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
                IconButton(onClick = onNext) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "Next sentence",
                        tint = palette.text,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (sleepRemaining > 0) {
                    // A running timer is the more important status of the two, and
                    // the notification still carries the sentence count.
                    Text(
                        text = "Sleep ${countdown(sleepRemaining)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        maxLines = 1,
                    )
                } else if (playback.sentenceCount > 0) {
                    Text(
                        text = "Sentence ${playback.sentenceIndex + 1} / ${playback.sentenceCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText,
                        maxLines = 1,
                    )
                }
                TextButton(onClick = onSpeed) {
                    Text(
                        text = String.format(Locale.US, "%.1f×", speed),
                        color = palette.accent,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                IconButton(onClick = onVoice) {
                    Icon(
                        Icons.Filled.Headphones,
                        contentDescription = "Voice settings",
                        tint = palette.accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadFailure(message: String, palette: ReaderPalette, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "This book could not be opened",
            style = MaterialTheme.typography.titleMedium,
            color = palette.text,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.mutedText,
        )
        Spacer(Modifier.height(20.dp))
        TextButton(onClick = onBack) { Text("Back to library") }
    }
}

private fun onAccentColor(palette: ReaderPalette): Color =
    if (palette.accent.luminance() > 0.5f) Color(0xFF10120F) else Color.White

private val SLEEP_TIMER_CHOICES = listOf(5, 10, 15, 30, 45, 60)

private fun sleepTimerLabel(minutes: Int): String = when {
    minutes == 60 -> "1 hour"
    minutes % 60 == 0 -> "${minutes / 60} hours"
    else -> "$minutes minutes"
}

private fun countdown(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", safe / 60, safe % 60)
}

internal data class ParagraphText(val text: String, val start: Int)

/** Where the sentence with [sentence] index starts, measured from the paragraph top. */
private data class SentenceAnchor(val sentence: Int, val centre: Float)

/**
 * Splits a chapter into the blocks the reader renders, each remembering where it
 * starts in the chapter text: the scroll-driven reading position is a character
 * offset taken from a block's layout, so [ParagraphText.start] has to be exact.
 */
internal fun splitIntoParagraphs(text: String): List<ParagraphText> {
    if (text.isBlank()) return emptyList()
    val result = ArrayList<ParagraphText>()
    var cursor = 0
    for (part in text.split("\n\n")) {
        if (part.isBlank()) continue
        val found = text.indexOf(part, cursor)
        val start = if (found >= 0) found else cursor
        result += ParagraphText(part, start)
        cursor = start + part.length
    }
    return result
}

private fun buildAnnotatedParagraph(
    paragraph: ParagraphText,
    script: SpeechScript?,
    playback: PlaybackState,
    palette: ReaderPalette,
): AnnotatedString {
    val builder = AnnotatedString.Builder(paragraph.text)
    val paragraphEnd = paragraph.start + paragraph.text.length

    val sentence = script?.sentences?.getOrNull(playback.sentenceIndex)
    if (sentence != null) {
        val from = max(sentence.start, paragraph.start) - paragraph.start
        val to = min(sentence.end, paragraphEnd) - paragraph.start
        if (from in 0 until to && to <= paragraph.text.length) {
            builder.addStyle(
                SpanStyle(background = palette.accent.copy(alpha = 0.11f)),
                from,
                to,
            )
        }
    }

    if (playback.wordStart >= 0 && playback.wordEnd > playback.wordStart) {
        val from = max(playback.wordStart, paragraph.start) - paragraph.start
        val to = min(playback.wordEnd, paragraphEnd) - paragraph.start
        if (from in 0 until to && to <= paragraph.text.length) {
            builder.addStyle(
                SpanStyle(
                    background = palette.accent.copy(alpha = 0.30f),
                    fontWeight = FontWeight.Medium,
                ),
                from,
                to,
            )
        }
    }
    return builder.toAnnotatedString()
}
