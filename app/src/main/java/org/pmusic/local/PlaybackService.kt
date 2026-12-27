package org.pmusic.local

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.Tracks
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.IOException
import java.util.UUID

internal const val SHOW_SYSTEM_ARTWORK = "showSystemArtwork"
internal val PLAY_TRACKS = SessionCommand("org.pmusic.local.PLAY_TRACKS", Bundle.EMPTY)

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var library: Library
    private lateinit var displayPlayer: DisplayPlayer
    private lateinit var artwork: SessionArtwork
    private val preferences by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private val equalizer = EqualizerAudioProcessor()
    private val playbackPreference = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SHOW_SYSTEM_ARTWORK || key == null) refreshArtwork()
        if (isEqualizerPreference(key)) equalizer.setCurve(preferences.readEqualizer().activeCurve)
    }
    @Volatile private var openedDocument: Uri? = null
    @Volatile private var queue = emptyMap<String, String>()

    override fun onCreate() {
        super.onCreate()
        library = Library.get(this)
        equalizer.setCurve(preferences.readEqualizer().activeCurve)
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParameters: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    // The pinned Media3 sink converts decoded PCM to 16-bit before our processor.
                    .setEnableFloatOutput(false)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParameters)
                    .setAudioProcessors(arrayOf(equalizer))
                    .build()
        }
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory {
                LocalDataSource { occurrence -> queue[occurrence]?.let(library::documents).orEmpty() }
            })
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        artwork = SessionArtwork(contentResolver, Handler(player.applicationLooper), library::sources) {
            displayPlayer.refreshMetadata()
        }
        displayPlayer = DisplayPlayer()
        preferences.registerOnSharedPreferenceChangeListener(playbackPreference)
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refreshArtwork()

            override fun onPlayerError(error: PlaybackException) {
                val failedItem = player.currentMediaItemIndex
                android.os.Handler(player.applicationLooper).post {
                    if (player.playerError === error && player.currentMediaItemIndex == failedItem &&
                        player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                        player.prepare()
                    }
                }
            }
        })
        library.onRootsInvalidated = {
            Handler(player.applicationLooper).post {
                refreshArtwork(force = true)
                val current = player.currentMediaItem ?: return@post
                val track = queue[current.mediaId] ?: return@post
                val document = openedDocument ?: return@post
                if (document !in library.documents(track)) {
                    // Stop the renderer so its current file descriptor is closed before retrying.
                    val position = player.currentPosition
                    val playing = player.playWhenReady
                    player.pause()
                    player.stop()
                    player.seekTo(player.currentMediaItemIndex, position)
                    player.prepare()
                    if (playing && library.documents(track).isNotEmpty()) player.play()
                }
            }
        }
        session = MediaSession.Builder(this, displayPlayer)
            .setSessionActivity(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE))
            .setCallback(SessionCallback())
            .build()
    }

    private fun refreshArtwork(force: Boolean = false) {
        val occurrence = player.currentMediaItem?.mediaId
            ?.takeIf { preferences.getBoolean(SHOW_SYSTEM_ARTWORK, false) }
        artwork.select(occurrence, occurrence?.let(queue::get), force)
    }

    private inner class DisplayPlayer : ForwardingSimpleBasePlayer(player) {
        fun refreshMetadata() = invalidateState()

        override fun getState(): SimpleBasePlayer.State {
            val metadata = this@PlaybackService.player.currentMediaItem?.let { item ->
                val cover = artwork.forOccurrence(item.mediaId)
                if (cover == null) item.mediaMetadata else item.mediaMetadata.buildUpon()
                    .setArtworkData(cover, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
            }
            return super.getState().buildUpon()
                .setPlaylist(this@PlaybackService.player.currentTimeline, Tracks.EMPTY, metadata)
                .setTimedMetadata(Metadata(C.TIME_UNSET))
                .setPlayerError(this@PlaybackService.player.playerError?.let {
                    PlaybackException("Could not play this track", null, it.errorCode)
                })
                .build()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        preferences.unregisterOnSharedPreferenceChangeListener(playbackPreference)
        artwork.close()
        library.onRootsInvalidated = null
        library.playbackTrackIds = emptyMap()
        session.release()
        player.release()
        super.onDestroy()
    }

    private fun isOwn(controller: MediaSession.ControllerInfo) =
        controller.uid == applicationInfo.uid && controller.packageName == packageName

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo):
            MediaSession.ConnectionResult {
            val own = isOwn(controller)
            if (!own && !controller.isTrusted && !session.isMediaNotificationController(controller)) {
                return MediaSession.ConnectionResult.reject()
            }
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            if (own) commands.add(PLAY_TRACKS)
            val playerCommands = Player.Commands.Builder()
                .addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA,
                    Player.COMMAND_GET_TIMELINE, Player.COMMAND_RELEASE)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands.build()).setAvailablePlayerCommands(playerCommands).build()
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (!isOwn(controller) || customCommand != PLAY_TRACKS) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            val ids = args.getStringArrayList("ids")
            val titles = args.getStringArrayList("titles")
            val artists = args.getStringArrayList("artists")
            val albums = args.getStringArrayList("albums")
            if (ids.isNullOrEmpty() || titles == null || ids.size != titles.size || ids.size > 200) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
            }
            val occurrences = ids.map { UUID.randomUUID().toString() }
            queue = occurrences.zip(ids).toMap()
            library.playbackTrackIds = queue
            val items = occurrences.mapIndexed { index, occurrence ->
                MediaItem.Builder().setMediaId(occurrence)
                    .setUri(Uri.Builder().scheme("pmusic").authority("queue").appendPath(occurrence).build())
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(displayName(titles[index]))
                        .setArtist(cleanMetadata(artists?.getOrNull(index)) ?: "Unknown artist")
                        .setAlbumTitle(cleanMetadata(albums?.getOrNull(index))).build()).build()
            }
            player.setMediaItems(items)
            player.prepare()
            player.play()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private inner class LocalDataSource(private val resolve: (String) -> List<Uri>) : DataSource {
        private var delegate: ContentDataSource? = null
        private var activeDocument: Uri? = null
        private val listeners = mutableListOf<TransferListener>()

        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val key = dataSpec.uri.lastPathSegment
            if (dataSpec.uri.scheme != "pmusic" || dataSpec.uri.authority != "queue" || key == null) {
                throw IOException("Unapproved media source")
            }
            for (document in resolve(key)) {
                val source = ContentDataSource(this@PlaybackService)
                listeners.forEach(source::addTransferListener)
                try {
                    val size = source.open(dataSpec.withUri(document))
                    activeDocument = document
                    openedDocument = document
                    delegate = source
                    return size
                } catch (_: IOException) {
                    try { source.close() } catch (_: IOException) { }
                } catch (_: SecurityException) {
                    try { source.close() } catch (_: IOException) { }
                }
            }
            throw IOException("Track is unavailable")
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            checkNotNull(delegate).read(buffer, offset, length)

        override fun getUri(): Uri? = null

        override fun close() {
            val openSource = delegate
            delegate = null
            if (openedDocument === activeDocument) openedDocument = null
            activeDocument = null
            try { openSource?.close() } catch (_: IOException) { }
        }
    }
}
