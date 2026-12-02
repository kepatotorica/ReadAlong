package com.readalong.app.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.snapshotFlow
import com.readalong.app.MainActivity
import com.readalong.app.R
import com.readalong.app.data.Book
import com.readalong.app.tts.PlaybackState
import com.readalong.app.ui.reader.ReaderController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import android.media.session.PlaybackState as SystemPlaybackState

/**
 * Keeps the audiobook session from [PlaybackRegistry] alive while the reader is
 * in the background. It shows an ongoing media notification, answers lock screen
 * and headset buttons through a [MediaSession], and holds a partial wake lock so
 * text-to-speech keeps speaking with the screen off.
 *
 * The service never owns content: it follows whichever controller the reader
 * registered and shuts down when that session is released.
 */
class PlaybackService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var notifications: NotificationManager
    private lateinit var session: MediaSession
    private var observation: Job? = null
    private var posted = false
    private var lastRendered: RenderKey? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        session = MediaSession(this, "ReadAlong").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    PlaybackRegistry.active()?.resumeIfPaused()
                }

                override fun onPause() {
                    PlaybackRegistry.active()?.pauseIfPlaying()
                }

                override fun onSkipToNext() {
                    PlaybackRegistry.active()?.skipToNextSentence()
                }

                override fun onSkipToPrevious() {
                    PlaybackRegistry.active()?.skipToPreviousSentence()
                }

                override fun onStop() {
                    stopSession()
                }
            })
            isActive = true
        }
        observe()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> {
                val controller = PlaybackRegistry.active()
                if (controller != null) {
                    if (controller.playback.value.isPlaying) {
                        controller.pauseIfPlaying()
                    } else {
                        controller.resumeIfPaused()
                    }
                }
            }

            ACTION_NEXT -> PlaybackRegistry.active()?.skipToNextSentence()
            ACTION_PREVIOUS -> PlaybackRegistry.active()?.skipToPreviousSentence()
            ACTION_STOP -> stopSession()
            ACTION_START -> observe()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observation = null
        releaseWakeLock()
        session.isActive = false
        session.release()
        notifications.cancel(NOTIFICATION_ID)
        scope.cancel()
        super.onDestroy()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observe() {
        if (observation != null) return
        observation = scope.launch {
            PlaybackRegistry.active
                .flatMapLatest { controller ->
                    if (controller == null) {
                        flowOf(null)
                    } else {
                        combine(
                            controller.playback,
                            snapshotFlow { controller.chapterIndex },
                        ) { playback, chapter -> Snapshot(controller, playback, chapter) }
                    }
                }
                .collect { snapshot ->
                    if (snapshot == null) finish() else render(snapshot)
                }
        }
    }

    private fun render(snapshot: Snapshot) {
        if (snapshot.playback.isPlaying) posted = true
        if (!posted) return

        // Word ranges change several times a second; only a new sentence,
        // chapter or play state changes what the notification says.
        val key = RenderKey(
            playing = snapshot.playback.isPlaying,
            sentence = snapshot.playback.sentenceIndex,
            sentenceCount = snapshot.playback.sentenceCount,
            chapter = snapshot.chapterIndex,
        )
        if (key == lastRendered) {
            if (snapshot.playback.isPlaying) holdWakeLock()
            return
        }
        lastRendered = key

        val chapterTitle = snapshot.controller.chapters
            .getOrNull(snapshot.chapterIndex)
            ?.title
            .orEmpty()
        val notification = buildNotification(snapshot.playback, snapshot.controller.book, chapterTitle)
        updateSession(snapshot.playback, snapshot.controller.book, chapterTitle)

        val promoted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess

        if (!promoted) {
            // A background-start restriction refused the promotion; the controls
            // still belong in the shade while the process happens to be alive.
            runCatching { notifications.notify(NOTIFICATION_ID, notification) }
        }

        if (snapshot.playback.isPlaying) holdWakeLock() else releaseWakeLock()
    }

    private fun updateSession(state: PlaybackState, book: Book, chapterTitle: String) {
        val actions = SystemPlaybackState.ACTION_PLAY or
            SystemPlaybackState.ACTION_PAUSE or
            SystemPlaybackState.ACTION_PLAY_PAUSE or
            SystemPlaybackState.ACTION_SKIP_TO_NEXT or
            SystemPlaybackState.ACTION_SKIP_TO_PREVIOUS or
            SystemPlaybackState.ACTION_STOP
        session.setPlaybackState(
            SystemPlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (state.isPlaying) SystemPlaybackState.STATE_PLAYING else SystemPlaybackState.STATE_PAUSED,
                    SystemPlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    1f,
                )
                .build(),
        )
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, chapterTitle.ifBlank { book.title })
                // The system media player only shows two text lines, so the
                // second one carries the sentence the voice is on.
                .putString(MediaMetadata.METADATA_KEY_ARTIST, progress(state) ?: book.title)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, book.title)
                .build(),
        )
    }

    private fun progress(state: PlaybackState): String? =
        if (state.sentenceCount > 0) {
            getString(
                R.string.playback_sentence_progress,
                state.sentenceIndex + 1,
                state.sentenceCount,
            )
        } else {
            null
        }

    private fun buildNotification(
        state: PlaybackState,
        book: Book,
        chapterTitle: String,
    ): Notification {
        val toggle = command(ACTION_TOGGLE, 1)
        val previous = command(ACTION_PREVIOUS, 2)
        val next = command(ACTION_NEXT, 3)
        val stop = command(ACTION_STOP, 4)

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_reading)
            .setContentTitle(book.title)
            .setContentText(chapterTitle.ifBlank { getString(R.string.playback_chapter_unknown) })
            .setSubText(progress(state))
            .setContentIntent(openIntent(book))
            .setDeleteIntent(stop)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOngoing(state.isPlaying)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .addAction(action(R.drawable.ic_notification_previous, R.string.playback_action_previous, previous))
            .addAction(
                if (state.isPlaying) {
                    action(R.drawable.ic_notification_pause, R.string.playback_action_pause, toggle)
                } else {
                    action(R.drawable.ic_notification_play, R.string.playback_action_play, toggle)
                },
            )
            .addAction(action(R.drawable.ic_notification_next, R.string.playback_action_next, next))
            .addAction(action(R.drawable.ic_notification_stop, R.string.playback_action_stop, stop))
            .build()
    }

    private fun action(icon: Int, label: Int, intent: PendingIntent): Notification.Action =
        Notification.Action.Builder(
            Icon.createWithResource(this, icon),
            getString(label),
            intent,
        ).build()

    private fun command(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openIntent(book: Book): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(EXTRA_BOOK_ID, book.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            this,
            5,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun stopSession() {
        val controller = PlaybackRegistry.active()
        PlaybackRegistry.clear(controller)
        controller?.stopPlayback()
        controller?.close()
        finish()
    }

    private fun finish() {
        posted = false
        lastRendered = null
        releaseWakeLock()
        session.isActive = false
        notifications.cancel(NOTIFICATION_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun holdWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadAlong:playback")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        // Refreshed on every sentence so a long chapter never lets it expire.
        lock.acquire(10 * 60 * 1000L)
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    private class Snapshot(
        val controller: ReaderController,
        val playback: PlaybackState,
        val chapterIndex: Int,
    )

    private data class RenderKey(
        val playing: Boolean,
        val sentence: Int,
        val sentenceCount: Int,
        val chapter: Int,
    )

    companion object {
        const val ACTION_START = "com.readalong.app.playback.START"
        const val ACTION_TOGGLE = "com.readalong.app.playback.TOGGLE"
        const val ACTION_NEXT = "com.readalong.app.playback.NEXT"
        const val ACTION_PREVIOUS = "com.readalong.app.playback.PREVIOUS"
        const val ACTION_STOP = "com.readalong.app.playback.STOP"
        const val EXTRA_BOOK_ID = "com.readalong.app.playback.BOOK_ID"

        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 41

        fun createChannel(context: Context) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.playback_channel_description)
                setShowBadge(false)
                setSound(null, null)
            }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }

        /**
         * Called by the reader as soon as it starts speaking while visible, which
         * is the only moment the system allows a plain service start.
         */
        fun start(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, PlaybackService::class.java).setAction(ACTION_START),
                )
            }
        }

        fun bookId(intent: Intent?): String? = intent?.getStringExtra(EXTRA_BOOK_ID)
    }
}
