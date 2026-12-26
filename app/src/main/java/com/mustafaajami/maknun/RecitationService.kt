package com.mustafaajami.maknun

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

@OptIn(UnstableApi::class)
class RecitationService : MediaSessionService() {

    companion object {
        const val CMD_PLAY = "com.mustafaajami.maknun.CMD_PLAY"
        const val CMD_STOP = "com.mustafaajami.maknun.CMD_STOP"
        const val CMD_SET_RECITER = "com.mustafaajami.maknun.CMD_SET_RECITER"
        const val CMD_SET_REPEAT = "com.mustafaajami.maknun.CMD_SET_REPEAT"
        const val EVENT_ERROR = "com.mustafaajami.maknun.EVENT_ERROR"

        const val EXTRA_SURAH = "surah"
        const val EXTRA_AYAH = "ayah"
        const val EXTRA_MODE = "mode"
        const val EXTRA_RECITER = "reciter"
        const val EXTRA_REPEAT = "repeat"
        const val EXTRA_REPEAT_SCOPE = "repeat_scope"

        const val SCOPE_AYAH = "ayah"
        const val SCOPE_PAGE = "page"
    }

    private lateinit var exoPlayer: ExoPlayer
    private lateinit var forwardingPlayer: RecitationForwardingPlayer
    private var mediaSession: MediaSession? = null
    private lateinit var artworkBytes: ByteArray
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentSurah: Int = 1
    private var currentAyah: Int = 1
    private var currentPage: Int = 0
    private var playMode: String = "run"
    private var reciterId: String = "Alafasy_128kbps"
    private var repeatCount: Int = 1 // 1..3
    private var repeatScope: String = SCOPE_AYAH
    private var repeatLeft: Int = 0
    private var retries: Int = 0
    private var isUpdatingWindow: Boolean = false
    private var pendingRetry: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        artworkBytes = QuranMeta.createArtworkBytes()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        exoPlayer.addListener(playerListener)
        forwardingPlayer = RecitationForwardingPlayer(exoPlayer)

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, forwardingPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(sessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        cancelPendingRetry()
        mediaSession?.run {
            release()
            mediaSession = null
        }
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
        super.onDestroy()
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val baseCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_PLAY, Bundle.EMPTY))
                .add(SessionCommand(CMD_STOP, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_RECITER, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_REPEAT, Bundle.EMPTY))
                .build()
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                .buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(baseCommands)
                .setAvailablePlayerCommands(playerCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_PLAY -> {
                    val s = args.getInt(EXTRA_SURAH, 1).coerceIn(1, 114)
                    val maxA = QuranMeta.surahCount(s).coerceAtLeast(1)
                    val a = args.getInt(EXTRA_AYAH, 1).coerceIn(1, maxA)
                    val mode = args.getString(EXTRA_MODE, "run")
                    val reciter = args.getString(EXTRA_RECITER, reciterId)
                    val rep = args.getInt(EXTRA_REPEAT, repeatCount).coerceIn(1, 3)
                    val scope = normalizeScope(args.getString(EXTRA_REPEAT_SCOPE, repeatScope))
                    startRecitation(s, a, mode, reciter, rep, scope, playImmediately = true)
                }

                CMD_STOP -> {
                    stopPlayback()
                }

                CMD_SET_RECITER -> {
                    val newReciter = args.getString(EXTRA_RECITER, reciterId)
                    if (newReciter.isNotBlank() && newReciter != reciterId) {
                        reciterId = newReciter
                        if (exoPlayer.mediaItemCount > 0) {
                            val wasPlaying = exoPlayer.playWhenReady
                            startRecitation(
                                currentSurah,
                                currentAyah,
                                playMode,
                                reciterId,
                                repeatCount,
                                repeatScope,
                                playImmediately = wasPlaying
                            )
                        }
                    }
                }

                CMD_SET_REPEAT -> {
                    val newRep = args.getInt(EXTRA_REPEAT, repeatCount).coerceIn(1, 3)
                    val newScope = normalizeScope(args.getString(EXTRA_REPEAT_SCOPE, repeatScope))
                    val scopeChanged = newScope != repeatScope
                    repeatCount = newRep
                    repeatScope = newScope
                    if (exoPlayer.mediaItemCount > 0 && scopeChanged) {
                        val wasPlaying = exoPlayer.playWhenReady
                        startRecitation(
                            currentSurah,
                            currentAyah,
                            playMode,
                            reciterId,
                            repeatCount,
                            repeatScope,
                            playImmediately = wasPlaying
                        )
                    } else {
                        resetRepeatCounter()
                        updateSessionExtras()
                    }
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private inner class RecitationForwardingPlayer(player: Player) : ForwardingPlayer(player) {

        override fun getAvailableCommands(): Player.Commands {
            val builder = super.getAvailableCommands().buildUpon()
            if (exoPlayer.mediaItemCount > 0) {
                if (QuranMeta.nextRef(currentSurah, currentAyah) != null) {
                    builder.add(COMMAND_SEEK_TO_NEXT)
                    builder.add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                }
                if (QuranMeta.prevRef(currentSurah, currentAyah) != null) {
                    builder.add(COMMAND_SEEK_TO_PREVIOUS)
                    builder.add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                }
            }
            return builder.build()
        }

        override fun isCommandAvailable(command: Int): Boolean {
            return availableCommands.contains(command)
        }

        override fun hasNextMediaItem(): Boolean {
            return exoPlayer.mediaItemCount > 0 && QuranMeta.nextRef(currentSurah, currentAyah) != null
        }

        override fun hasPreviousMediaItem(): Boolean {
            return exoPlayer.mediaItemCount > 0 && QuranMeta.prevRef(currentSurah, currentAyah) != null
        }

        override fun seekToNext() {
            handleSkip(1)
        }

        override fun seekToNextMediaItem() {
            handleSkip(1)
        }

        override fun seekToPrevious() {
            handleSkip(-1)
        }

        override fun seekToPreviousMediaItem() {
            handleSkip(-1)
        }
    }

    private fun handleSkip(dir: Int) {
        if (exoPlayer.mediaItemCount == 0) return
        cancelPendingRetry()
        retries = 0
        if (playMode == "run" || repeatScope == SCOPE_PAGE) {
            val targetIndex = exoPlayer.currentMediaItemIndex + dir
            if (targetIndex in 0 until exoPlayer.mediaItemCount) {
                exoPlayer.seekToDefaultPosition(targetIndex)
                exoPlayer.playWhenReady = true
                return
            }
        }
        val target = if (dir > 0) {
            QuranMeta.nextRef(currentSurah, currentAyah)
        } else {
            QuranMeta.prevRef(currentSurah, currentAyah)
        }
        if (target != null) {
            startRecitation(
                target.first,
                target.second,
                playMode,
                reciterId,
                repeatCount,
                repeatScope,
                playImmediately = true
            )
        } else if (dir < 0) {
            exoPlayer.seekTo(0)
        } else {
            stopPlayback()
        }
    }

    private fun buildMediaItem(s: Int, a: Int): MediaItem {
        val uri = QuranMeta.audioUri(this, reciterId, s, a)
        val title = "سورة ${QuranMeta.surahName(s)}، الآية ${QuranMeta.toArabicDigits(a)}"
        val artist = QuranMeta.reciterName(reciterId)
        val extras = Bundle().apply {
            putInt(EXTRA_SURAH, s)
            putInt(EXTRA_AYAH, a)
            putString(EXTRA_MODE, playMode)
            putString(EXTRA_RECITER, reciterId)
            putInt(EXTRA_REPEAT, repeatCount)
            putString(EXTRA_REPEAT_SCOPE, repeatScope)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setArtist(artist)
            .setSubtitle(artist)
            .setAlbumTitle("مَكنون — صدقة جارية لروح الحاج حسن عجمي وحرمه")
            .setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId("$s:$a")
            .setUri(uri)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun parseMediaId(mediaId: String?): Pair<Int, Int>? {
        val parts = mediaId?.split(":") ?: return null
        if (parts.size != 2) return null
        val s = parts[0].toIntOrNull() ?: return null
        val a = parts[1].toIntOrNull() ?: return null
        return if (s in 1..114 && a in 1..QuranMeta.surahCount(s)) s to a else null
    }

    private fun normalizeScope(scope: String?): String =
        if (scope == SCOPE_PAGE) SCOPE_PAGE else SCOPE_AYAH

    private fun startRecitation(
        s: Int,
        a: Int,
        mode: String,
        reciter: String,
        rep: Int,
        scope: String,
        playImmediately: Boolean
    ) {
        cancelPendingRetry()
        currentSurah = s
        currentAyah = a
        playMode = mode
        reciterId = reciter
        repeatCount = rep.coerceIn(1, 3)
        repeatScope = normalizeScope(scope)
        retries = 0

        val items = mutableListOf<MediaItem>()
        var startIndex = 0

        if (repeatScope == SCOPE_PAGE) {
            val page = QuranMeta.pageOf(this, s, a)
            val ayahs = if (page > 0) QuranMeta.pageAyahs(this, page) else emptyList()
            if (ayahs.isNotEmpty()) {
                currentPage = page
                ayahs.forEach { (ps, pa) -> items.add(buildMediaItem(ps, pa)) }
                startIndex = ayahs.indexOfFirst { it.first == s && it.second == a }.coerceAtLeast(0)
            } else {
                currentPage = 0
                items.add(buildMediaItem(s, a))
            }
        } else {
            currentPage = 0
            if (playMode == "run") {
                QuranMeta.prevRef(s, a)?.let { (ps, pa) ->
                    items.add(buildMediaItem(ps, pa))
                    startIndex = 1
                }
                items.add(buildMediaItem(s, a))
                var cur = s to a
                repeat(2) {
                    val next = QuranMeta.nextRef(cur.first, cur.second) ?: return@repeat
                    items.add(buildMediaItem(next.first, next.second))
                    cur = next
                }
            } else {
                items.add(buildMediaItem(s, a))
            }
        }

        isUpdatingWindow = true
        exoPlayer.setMediaItems(items, startIndex, 0L)
        exoPlayer.setPlaybackSpeed(1f)
        resetRepeatCounter()
        exoPlayer.prepare()
        exoPlayer.playWhenReady = playImmediately
        isUpdatingWindow = false
        updateSessionExtras()
    }

    private fun resetRepeatCounter() {
        repeatLeft = (repeatCount - 1).coerceIn(0, 2)
        exoPlayer.repeatMode = if (repeatScope == SCOPE_AYAH && repeatLeft > 0) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }
    }

    private fun ensureSlidingWindow() {
        if (repeatScope != SCOPE_AYAH || playMode != "run" || isUpdatingWindow || exoPlayer.mediaItemCount == 0) return
        isUpdatingWindow = true
        try {
            // Ensure 1 previous item exists before current index
            var curIdx = exoPlayer.currentMediaItemIndex
            if (curIdx == 0) {
                val firstRef = parseMediaId(exoPlayer.getMediaItemAt(0).mediaId)
                val prev = firstRef?.let { QuranMeta.prevRef(it.first, it.second) }
                if (prev != null) {
                    exoPlayer.addMediaItem(0, buildMediaItem(prev.first, prev.second))
                    curIdx = exoPlayer.currentMediaItemIndex
                }
            }

            // Trim old items far behind current index
            while (curIdx > 3) {
                exoPlayer.removeMediaItem(0)
                curIdx = exoPlayer.currentMediaItemIndex
            }

            // Ensure at least 2 upcoming items exist after current index
            while (exoPlayer.mediaItemCount - 1 - curIdx < 2) {
                val lastItem = exoPlayer.getMediaItemAt(exoPlayer.mediaItemCount - 1)
                val lastRef = parseMediaId(lastItem.mediaId) ?: break
                val next = QuranMeta.nextRef(lastRef.first, lastRef.second) ?: break
                exoPlayer.addMediaItem(buildMediaItem(next.first, next.second))
            }
        } finally {
            isUpdatingWindow = false
        }
    }

    private fun stopPlayback() {
        cancelPendingRetry()
        retries = 0
        currentPage = 0
        exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        updateSessionExtras()
    }

    private fun cancelPendingRetry() {
        pendingRetry?.let { mainHandler.removeCallbacks(it) }
        pendingRetry = null
    }

    private fun updateSessionExtras() {
        val extras = Bundle().apply {
            putInt(EXTRA_SURAH, currentSurah)
            putInt(EXTRA_AYAH, currentAyah)
            putString(EXTRA_MODE, playMode)
            putString(EXTRA_RECITER, reciterId)
            putInt(EXTRA_REPEAT, repeatCount)
            putString(EXTRA_REPEAT_SCOPE, repeatScope)
        }
        mediaSession?.setSessionExtras(extras)
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (isUpdatingWindow || mediaItem == null) return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                retries = 0
                if (repeatScope == SCOPE_AYAH && repeatLeft > 0) {
                    repeatLeft--
                    if (repeatLeft == 0) {
                        exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                    }
                } else {
                    exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                }
                return
            }
            val ref = parseMediaId(mediaItem.mediaId) ?: return
            currentSurah = ref.first
            currentAyah = ref.second
            retries = 0
            if (repeatScope == SCOPE_AYAH) {
                resetRepeatCounter()
                ensureSlidingWindow()
            }
            updateSessionExtras()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                if (repeatScope == SCOPE_PAGE && exoPlayer.mediaItemCount > 0) {
                    if (repeatLeft > 0) {
                        repeatLeft--
                        val firstRef = parseMediaId(exoPlayer.getMediaItemAt(0).mediaId)
                        if (firstRef != null) {
                            currentSurah = firstRef.first
                            currentAyah = firstRef.second
                        }
                        retries = 0
                        isUpdatingWindow = true
                        exoPlayer.seekTo(0, 0L)
                        exoPlayer.playWhenReady = true
                        isUpdatingWindow = false
                        updateSessionExtras()
                        return
                    } else if (playMode == "run" && currentPage > 0) {
                        val nextRange = QuranMeta.pageRange(this@RecitationService, currentPage + 1)
                        if (nextRange != null) {
                            val (ns, na) = nextRange.first
                            startRecitation(
                                ns,
                                na,
                                playMode,
                                reciterId,
                                repeatCount,
                                repeatScope,
                                playImmediately = true
                            )
                            return
                        }
                    }
                }
                stopPlayback()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (exoPlayer.mediaItemCount == 0) return
            if (retries < 2) {
                retries++
                cancelPendingRetry()
                val retryTask = Runnable {
                    if (exoPlayer.mediaItemCount > 0) {
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }
                }
                pendingRetry = retryTask
                mainHandler.postDelayed(retryTask, 1000L)
            } else {
                mediaSession?.broadcastCustomCommand(
                    SessionCommand(EVENT_ERROR, Bundle.EMPTY),
                    Bundle.EMPTY
                )
                stopPlayback()
            }
        }
    }
}
