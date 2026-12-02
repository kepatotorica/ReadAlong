package com.readalong.app.playback

import com.readalong.app.ui.reader.ReaderController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one reader session that may keep speaking outside the reader screen. The
 * reader registers the session it shows; [PlaybackService] follows this flow so a
 * notification and the lock screen can drive the same playback.
 */
object PlaybackRegistry {

    private val _active = MutableStateFlow<ReaderController?>(null)
    val active: StateFlow<ReaderController?> = _active.asStateFlow()

    fun active(): ReaderController? = _active.value

    /** The live session for [bookId], if that is the book currently loaded. */
    fun current(bookId: String): ReaderController? =
        _active.value?.takeIf { it.book.id == bookId }

    /** Makes [controller] the live session and returns the session it replaced. */
    fun register(controller: ReaderController): ReaderController? {
        val previous = _active.value
        _active.value = controller
        return previous?.takeIf { it !== controller }
    }

    fun clear(controller: ReaderController?) {
        if (controller == null || _active.value === controller) _active.value = null
    }
}
