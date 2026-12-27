package org.pmusic.local

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : Activity() {
    private val tabs = listOf("Tracks", "Albums", "Playlists", "Settings")
    private val icons = listOf("♫", "◉", "☷", "⚙")
    private lateinit var library: Library
    private lateinit var artwork: ArtworkLoader
    private lateinit var connection: ListenableFuture<MediaController>
    private var player: MediaController? = null
    private var state = LibrarySnapshot(emptyList(), emptyList())
    private var libraryReady = false
    private var tab = 0
    private var screen = 0
    private var equalizerOrigin = 0
    private var notesExpanded = false
    private var albumRows: RecyclerView? = null
    private var refreshSavedLists: (() -> Unit)? = null
    private var favoriteIds = emptySet<String>()
    private var openPlaylistId: Long? = null
    private var openAlbum: AlbumKey? = null
    private var backRegistered = false
    private val pageBack by lazy { OnBackInvokedCallback { navigateBack() } }
    private var trackPosition = 0
    private var trackOffset = 0
    private var playlistPosition = 0
    private var playlistOffset = 0
    private var listShowingPlaylist = false
    private var trackLayout: LinearLayoutManager? = null
    private var albumListLayout: LinearLayoutManager? = null
    private var albumIndex = 0
    private var albumOffset = 0
    private var libraryScroll: ScrollView? = null
    private val scrollPositions = mutableMapOf<Int, Int>()
    private var scrollTab = 0
    private var trackMetadata = emptyMap<String, Track>()
    private data class LibraryPlaybackViews(
        val mini: LinearLayout,
        val cover: FrameLayout,
        val texts: LinearLayout,
        val title: TextView,
        val artist: TextView,
        val transport: Button,
        val error: TextView,
        var coverIds: List<String>? = null
    )

    private var libraryPlaybackViews: LibraryPlaybackViews? = null
    private var refreshPlaybackScreen: () -> Unit = {}
    private var playerProgress: View? = null
    private var updateProgress: Runnable? = null
    private var wantedStart: List<Track>? = null
    private var error: String? = null
    private val prefs by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private var dark = false
    private var pageColor = 0
    private var ink = 0
    private var muted = 0
    private var accent = 0
    private var tint = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        library = Library.get(this)
        artwork = ArtworkLoader(this, library)
        albumIndex = savedInstanceState?.getInt("albumIndex") ?: 0
        albumOffset = savedInstanceState?.getInt("albumOffset") ?: 0
        val albumTitle = savedInstanceState?.getString("albumTitle")
        if (albumTitle != null) openAlbum = AlbumKey(albumTitle, savedInstanceState.getString("albumArtist").orEmpty())
        savedInstanceState?.getIntArray("scrollPositions")?.forEachIndexed { index, offset ->
            scrollPositions[index] = offset
        }
        tab = savedInstanceState?.getInt("tab") ?: 0
        screen = savedInstanceState?.getInt("screen") ?: 0
        equalizerOrigin = savedInstanceState?.getInt("equalizerOrigin") ?: 0
        notesExpanded = savedInstanceState?.getBoolean("notesExpanded") == true
        openPlaylistId = savedInstanceState?.takeIf { it.containsKey("openPlaylistId") }?.getLong("openPlaylistId")
        playlistPosition = savedInstanceState?.getInt("playlistPosition") ?: 0
        playlistOffset = savedInstanceState?.getInt("playlistOffset") ?: 0
        trackPosition = savedInstanceState?.getInt("trackPosition") ?: 0
        trackOffset = savedInstanceState?.getInt("trackOffset") ?: 0
        connection = MediaController.Builder(this, SessionToken(this,
            ComponentName(this, PlaybackService::class.java))).buildAsync()
        connection.addListener({
            if (!isDestroyed) {
                try {
                    player = connection.get().also { it.addListener(playbackEvents) }
                    wantedStart?.let(::startTracks)
                    wantedStart = null
                    refreshPlaybackScreen()
                } catch (_: Exception) {
                    error = "Playback service unavailable."
                    refreshPlaybackScreen()
                }
            }
        }, mainExecutorCompat())
        render()
    }

    private fun mainExecutorCompat() = java.util.concurrent.Executor { runOnUiThread(it) }

    override fun onStart() {
        super.onStart()
        library.refresh(::update)
    }

    override fun onDestroy() {
        updateBackCallback(wanted = false)
        stopProgress()
        artwork.close()
        player?.removeListener(playbackEvents)
        MediaController.releaseFuture(connection)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        rememberScroll()
        outState.putInt("tab", tab)
        outState.putInt("screen", screen)
        outState.putInt("equalizerOrigin", equalizerOrigin)
        outState.putBoolean("notesExpanded", notesExpanded)
        openPlaylistId?.let { outState.putLong("openPlaylistId", it) }
        openAlbum?.let {
            outState.putString("albumTitle", it.title)
            outState.putString("albumArtist", it.artist)
        }
        outState.putInt("albumIndex", albumIndex)
        outState.putInt("albumOffset", albumOffset)
        outState.putIntArray("scrollPositions", IntArray(tabs.size) { scrollPositions[it] ?: 0 })
        outState.putInt("playlistPosition", playlistPosition)
        outState.putInt("playlistOffset", playlistOffset)
        outState.putInt("trackPosition", trackPosition)
        outState.putInt("trackOffset", trackOffset)
        super.onSaveInstanceState(outState)
    }

    @SuppressLint("GestureBackNavigation")
    @Deprecated("Fallback for Android versions below API 33")
    override fun onBackPressed() {
        if (screen > 0 || openPlaylistId != null || openAlbum != null) navigateBack() else super.onBackPressed()
    }

    private fun navigateBack() {
        if (screen == EQUALIZER_SCREEN) screen = equalizerOrigin else if (screen > 0) screen-- else {
            openPlaylistId = null
            openAlbum = null
        }
        render()
    }

    private fun updateBackCallback(wanted: Boolean) {
        if (Build.VERSION.SDK_INT < 33 || backRegistered == wanted) return
        if (wanted) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, pageBack)
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(pageBack)
        }
        backRegistered = wanted
    }

    @Deprecated("Platform callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FOLDER && resultCode == RESULT_OK) {
            data?.data?.let { library.add(it, data.flags, ::update) }
        }
    }

    private fun update(snapshot: LibrarySnapshot, message: String?) = runOnUiThread {
        if (!isDestroyed) {
            if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            val previous = state
            val catalogChanged = !libraryReady || !previous.sameCatalogAs(snapshot)
            if (!catalogChanged && previous.favorites == snapshot.favorites &&
                previous.playlists == snapshot.playlists) return@runOnUiThread
            if (previous.artworkRevision != snapshot.artworkRevision) artwork.invalidate()
            libraryReady = true
            state = snapshot
            if (catalogChanged) trackMetadata = snapshot.tracks.associateBy { it.id }
            favoriteIds = snapshot.favorites.mapTo(hashSetOf()) { it.track.id }
            if (catalogChanged) {
                if (screen != EQUALIZER_SCREEN) render()
            } else refreshSavedLists?.invoke()
        }
    }

    // The service assigns a fresh occurrence ID to every item in each new queue.
    // Within an occurrence, transport and timeline events only affect the controls.
    private fun bindPlaybackControls(update: () -> Unit) {
        val controller = player
        val occurrence = controller?.currentMediaItem?.mediaId
        refreshPlaybackScreen = {
            if (controller !== player || occurrence != player?.currentMediaItem?.mediaId) render()
            else {
                update()
                updateProgress?.run()
            }
        }
        update()
    }

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try { startActivityForResult(intent, PICK_FOLDER) }
        catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "No local folder picker is available.", Toast.LENGTH_LONG).show()
        }
    }

    private val playbackEvents = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_PLAYER_ERROR)) error =
                if (player.playerError != null) "Could not play this track." else null
            if (events.contains(Player.EVENT_TIMELINE_CHANGED) ||
                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                (screen == 0 && events.contains(Player.EVENT_MEDIA_METADATA_CHANGED)) ||
                events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) ||
                events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                events.contains(Player.EVENT_PLAYER_ERROR)) {
                refreshPlaybackScreen()
            } else if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) updateProgress?.run()
        }
    }

    private fun startTracks(tracks: List<Track>) {
        val controller = player
        if (controller == null) { wantedStart = tracks; return }
        val bounded = tracks.take(200)
        val args = Bundle().apply {
            putStringArrayList("ids", ArrayList(bounded.map { it.id }))
            putStringArrayList("titles", ArrayList(bounded.map { it.title.take(256) }))
            putStringArrayList("artists", ArrayList(bounded.map { it.artist.orEmpty().take(256) }))
            putStringArrayList("albums", ArrayList(bounded.map { it.album.orEmpty().take(256) }))
        }
        error = null
        controller.sendCustomCommand(PLAY_TRACKS, args)
    }

    private fun togglePlayback() {
        val controller = player ?: return
        if (controller.playWhenReady && controller.playbackState != Player.STATE_ENDED &&
            controller.playerError == null) controller.pause()
        else {
            if (controller.playbackState == Player.STATE_ENDED) controller.seekToDefaultPosition()
            if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
            controller.play()
        }
    }

    private fun rememberScroll() {
        libraryScroll?.let { scrollPositions[scrollTab] = it.scrollY }
        albumListLayout?.let { layout ->
            val index = layout.findFirstVisibleItemPosition()
            if (index >= 0) {
                albumIndex = index
                albumOffset = layout.findViewByPosition(index)?.top ?: 0
            }
        }
        val layout = trackLayout ?: return
        val index = layout.findFirstVisibleItemPosition()
        if (index >= 0) {
            val offset = layout.findViewByPosition(index)?.top ?: 0
            if (listShowingPlaylist) {
                playlistPosition = index
                playlistOffset = offset
            } else {
                trackPosition = index
                trackOffset = offset
            }
        }
    }

    private fun render() {
        rememberScroll()
        trackLayout = null
        albumRows = null
        refreshSavedLists = null
        refreshPlaybackScreen = {}
        albumListLayout = null
        libraryScroll = null
        libraryPlaybackViews = null
        stopProgress()
        val theme = prefs.getInt("theme", 0)
        dark = theme == 2 || theme == 0 &&
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val high = prefs.getBoolean("contrast", false)
        pageColor = color(if (dark) "#161619" else "#F5F0EA")
        ink = color(if (dark) "#FFFFFF" else "#171310")
        muted = if (high) ink else color(if (dark) "#C9C4BB" else "#514740")
        accent = color(if (dark) "#FFB637" else "#703900")
        tint = color(if (dark) "#493515" else "#F0DEC3")
        val content = column().apply { setBackgroundColor(pageColor) }
        content.setOnApplyWindowInsetsListener { view, insets ->
            val bars = WindowInsetsCompat.toWindowInsetsCompat(insets, view).getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + dp(16), bars.top + dp(10), bars.right + dp(16), bars.bottom)
            insets
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        when (screen) {
            1 -> renderPlayer(content)
            2 -> renderQueue(content)
            EQUALIZER_SCREEN -> renderEqualizer(content)
            else -> renderLibrary(content)
        }
        setContentView(content)
        content.requestApplyInsets()
        updateBackCallback(wanted = screen > 0 || openPlaylistId != null || openAlbum != null)
    }

    private fun renderLibrary(content: LinearLayout) {
        val playlistId = openPlaylistId
        val playlist = state.playlists.firstOrNull { it.id == playlistId }
        val album = state.albums.firstOrNull { it.key == openAlbum }
        if (playlistId != null || openAlbum != null) {
            val header = row()
            header.addView(backButton(if (openAlbum == null) "Back to playlists" else "Back to albums"))
            val heading = when {
                openAlbum != null -> "Album"
                playlistId == FAVORITES_ID -> "Favorites"
                else -> playlist?.name ?: "Playlist"
            }
            header.addView(label(heading, 26, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            content.addView(header)
        } else {
            content.addView(label(tabs[tab], 28, bold = true).apply { setPadding(0, dp(8), 0, dp(12)) })
        }
        when (tab) {
            0 -> renderTracks(content)
            1 -> if (openAlbum == null) renderAlbums(content) else renderAlbum(content, album)
            2 -> when {
                playlistId == FAVORITES_ID -> renderSavedTracks(content, state.favorites)
                playlistId != null -> renderSavedTracks(content, playlist?.tracks.orEmpty(), playlist)
                else -> renderPlaylists(content)
            }
            3 -> scroll(content, 1f, remember = true).also(::renderSettings)
        }
        addLibraryPlayback(content)
        val nav = row()
        tabs.forEachIndexed { index, title ->
            nav.addView(control("${icons[index]}\n$title") {
                openPlaylistId = null
                openAlbum = null
                tab = index
                render()
            }.apply {
                isSelected = index == tab
                if (isSelected) background = rounded(tint, 20)
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                stateListAnimator = null
                setPadding(0, dp(5), 0, dp(5))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        content.addView(nav, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
    }

    private fun addLibraryPlayback(content: LinearLayout) {
        val openPlayer = { screen = 1; render() }
        val cover = FrameLayout(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { openPlayer() }
        }
        val title = label("", 17, bold = true).apply { maxLines = 2 }
        val artist = label("", 13, muted).apply { maxLines = 1 }
        val texts = column().apply {
            minimumHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            addView(title)
            addView(artist)
            isFocusable = true
            setOnClickListener { openPlayer() }
        }
        val transport = transportButton()
        val mini = row().apply {
            background = rounded(tint)
            setPadding(dp(8), dp(6), dp(6), dp(6))
            addView(cover, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            addView(transport)
        }
        val message = label("", 14, accent)
        content.addView(mini, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        content.addView(message)
        libraryPlaybackViews = LibraryPlaybackViews(mini, cover, texts, title, artist, transport, message)
        refreshPlaybackScreen = ::refreshLibraryPlayback
        refreshLibraryPlayback()
    }

    // Player events must leave the library recycler and its attached artwork alone.
    private fun refreshLibraryPlayback() {
        val views = libraryPlaybackViews ?: return
        val item = player?.currentMediaItem
        views.mini.visibility = if (item == null) View.GONE else View.VISIBLE
        val ids = item?.let(::trackIds)
        if (views.coverIds != ids) {
            views.coverIds = ids
            views.cover.removeAllViews()
            if (ids != null) views.cover.addView(coverTile(ids, 48), FrameLayout.LayoutParams(-1, -1))
        }
        if (item != null) {
            val title = item.mediaMetadata.title?.toString().orEmpty()
            views.title.text = title
            views.artist.text = item.mediaMetadata.artist?.toString() ?: "Unknown artist"
            views.texts.contentDescription = "Open player for $title"
            updateTransportButton(views.transport)
        }
        albumRows?.let { list ->
            for (i in 0 until list.childCount) {
                val holder = list.getChildViewHolder(list.getChildAt(i)) as TrackHolder
                holder.number?.let(::updateNumber)
            }
        }
        views.error.text = error.orEmpty()
        views.error.visibility = if (error == null) View.GONE else View.VISIBLE
    }

    private fun renderAlbums(content: LinearLayout) {
        val albums = state.albums
        if (albums.isEmpty()) {
            scroll(content, 1f).addView(label("Albums appear when tracks include album tags.", 16, muted))
            return
        }
        val layout = renderRows(content, albums) { item, album ->
            addTrackRow(item, album.title, album.artist, album.tracks.take(8).map { it.id })
            item.addView(label("›", 28, muted))
            item.isFocusable = true
            item.setOnClickListener {
                openAlbum = album.key
                notesExpanded = false
                playlistPosition = 0
                playlistOffset = 0
                render()
            }
        }
        albumListLayout = layout
        layout.scrollToPositionWithOffset(albumIndex.coerceAtMost(albums.lastIndex), albumOffset)
    }

    private fun renderAlbum(content: LinearLayout, album: Album?) {
        if (album == null) {
            scroll(content, 1f).addView(label("This album is unavailable.", 16, muted))
            return
        }
        renderTrackList(content, album.tracks, album = album)
    }

    private fun albumHeader(album: Album) = column().apply {
        val cover = row()
        val summary = label(album.summary(), 14, muted)
        val size = (resources.configuration.screenWidthDp / 3).coerceIn(100, 148)
        cover.addView(coverTile(album.tracks.take(8).map { it.id }, size, 14))
        cover.addView(column().apply {
            setPadding(dp(16), 0, 0, 0)
            addView(label(album.title, 22, bold = true))
            addView(label(album.artist, 16, muted).apply { setPadding(0, dp(4), 0, dp(8)) })
            addView(summary)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(cover, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val actions = row()
        actions.addView(control("Play album") { startTracks(album.tracks) }.apply {
            background = rounded(accent, 24)
            setTextColor(pageColor)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        actions.addView(control("Shuffle") { startTracks(album.tracks.shuffled()) }.apply {
            contentDescription = "Shuffle album"
            background = rounded(Color.TRANSPARENT, 24, outline = true)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16); bottomMargin = dp(12) })
        val container = this
        library.readAlbumInfo(album) { info ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (info.year != null) summary.text = album.summary(info.year)
                info.notes?.let { addAlbumNotes(container, it) }
            }
        }
    }

    private fun addAlbumNotes(parent: LinearLayout, notes: String) {
        val preview = label(notes, 15, muted).apply {
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        lateinit var toggle: Button
        fun update() {
            preview.maxLines = if (notesExpanded) Int.MAX_VALUE else 3
            toggle.text = if (notesExpanded) "Show less" else "Read more"
        }
        toggle = control("") {
            notesExpanded = !notesExpanded
            update()
        }.apply {
            setPadding(0, 0, dp(8), 0)
            visibility = View.GONE
        }
        update()
        preview.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val layout = preview.layout ?: return@addOnLayoutChangeListener
            val truncated = layout.lineCount > 3 || (layout.lineCount == 3 &&
                (layout.getEllipsisCount(2) > 0 || layout.getLineEnd(2) < notes.length))
            // Let RecyclerView finish sizing the header before adding the button to its layout.
            preview.post {
                toggle.visibility = if (truncated || notesExpanded) View.VISIBLE else View.GONE
            }
        }
        parent.addView(preview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        parent.addView(toggle, LinearLayout.LayoutParams(-2, -2))
    }

    private fun updateNumber(view: AlbumNumber) {
        val controller = player
        val current = controller?.currentMediaItem?.mediaId?.let { library.playbackTrackIds[it] }
        view.update(current, controller?.isPlaying == true)
    }

    private fun addAlbumTrack(holder: TrackHolder, album: Album, position: Int) {
        val track = album.tracks[position]
        val number = (track.number ?: position + 1).toString().padStart(2, '0')
        val index = if (album.multiDisc) "${track.disc ?: 1}·$number" else number
        val marker = AlbumNumber(this, track.id, index, muted, accent)
        holder.number = marker
        updateNumber(marker)
        holder.row.minimumHeight = dp(58)
        holder.row.addView(marker)
        val titles = column().apply {
            setPadding(dp(10), dp(6), dp(6), dp(6))
            addView(label(track.title, 16, bold = true))
            track.artist?.takeUnless { it.equals(album.artist, ignoreCase = true) }?.let {
                addView(label(it, 14, muted))
            }
        }
        holder.row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        holder.row.addView(label(track.duration?.let(::formatDuration) ?: "–", 14, muted))
    }

    private fun renderTracks(content: LinearLayout) {
        if (state.tracks.isEmpty()) {
            val body = scroll(content, 1f)
            if (!libraryReady) body.addView(label("Loading music…", 16, muted))
            else {
                body.addView(label("Add a music folder to get started.", 16, muted))
                body.addView(control("Music folders") { tab = 3; render() })
            }
            return
        }
        renderTrackList(content, state.tracks)
    }

    private fun renderPlaylists(content: LinearLayout) {
        val body = scroll(content, 1f, remember = true)
        body.addView(playlistRow(FAVORITES_ID, "Favorites", state.favorites.size, "♥\uFE0E"))
        body.addView(View(this).apply { setBackgroundColor(muted) }, LinearLayout.LayoutParams(-1, dp(1)))
        fun entry(playlist: Playlist) = playlistRow(playlist.id, playlist.name, playlist.tracks.size, "♫",
            playlist.tracks.asSequence().filter { it.isAvailable }.take(8).map { it.track.id }.toList())
        var shown = state
        shown.playlists.forEach { body.addView(entry(it)) }
        body.addView(control("New playlist") { promptPlaylistName() }.apply {
            background = rounded(Color.TRANSPARENT, outline = true)
        }, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(16)
        })
        refreshSavedLists = {
            val updated = state.playlists
            if (state.favorites == shown.favorites && updated.size == shown.playlists.size + 1 &&
                updated.dropLast(1) == shown.playlists) {
                body.addView(entry(updated.last()), body.childCount - 1)
                shown = state
            } else render()
        }
    }

    private fun playlistRow(
        id: Long, name: String, size: Int, symbol: String, art: List<String> = emptyList()
    ): LinearLayout {
        val countLabel = if (size == 1) "1 track" else "$size tracks"
        return row().apply {
            minimumHeight = dp(72)
            isFocusable = true
            contentDescription = "$name, $countLabel"
            setOnClickListener {
                openPlaylistId = id
                playlistPosition = 0
                playlistOffset = 0
                render()
            }
            addView(if (art.isEmpty()) tile(symbol, 56) else coverTile(art, 56))
            addView(column().apply {
                setPadding(dp(14), 0, dp(8), 0)
                addView(label(name, 19, bold = true))
                addView(label(countLabel, 15, muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("›", 28, muted).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
    }

    private fun renderSavedTracks(content: LinearLayout, saved: List<SavedTrack>, playlist: Playlist? = null) {
        val playable = saved.filter { it.isAvailable }.mapTo(hashSetOf()) { it.track.id }
        renderTrackList(content, saved.map { trackMetadata[it.track.id] ?: it.track }, playable, playlist)
    }

    private fun playlistDialog() = AlertDialog.Builder(this, if (dark) android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert)

    private fun pickPlaylist(track: Track) {
        val choices = state.playlists
        if (choices.isEmpty()) {
            promptPlaylistName(track)
            return
        }
        playlistDialog().setTitle("Add to playlist")
            .setItems(choices.map { it.name }.toTypedArray()) { _, index ->
                library.addPlaylistTrack(choices[index].id, track.id, ::update)
            }
            .setNeutralButton("New playlist") { _, _ -> promptPlaylistName(track) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun promptPlaylistName(track: Track? = null) {
        val input = EditText(this).apply {
            id = View.generateViewId()
            hint = "Enter a name"
            setTextColor(ink)
            setHintTextColor(muted)
            setSingleLine()
            minHeight = dp(56)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(tint, outline = true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(80))
        }
        val body = column().apply {
            setPadding(dp(24), dp(12), dp(24), dp(8))
            addView(label("Playlist name", 14, bold = true).apply {
                labelFor = input.id
                setPadding(0, 0, 0, dp(8))
            })
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        playlistDialog().setTitle("New playlist").setView(body)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Create") { _, _ ->
                library.createPlaylist(input.text.toString(), track?.id, ::update)
            }
            .show()
    }

    // Only the row starts playback. The trailing buttons write playlist membership.
    private fun renderTrackList(
        content: LinearLayout, initialTracks: List<Track>, playable: Set<String>? = null, playlist: Playlist? = null,
        album: Album? = null
    ) {
        val layout = LinearLayoutManager(this).also { trackLayout = it }
        listShowingPlaylist = playable != null || openAlbum != null
        var tracks = initialTracks
        val list = RecyclerView(this).apply {
            layoutManager = layout
            adapter = object : RecyclerView.Adapter<TrackHolder>() {
                private val firstTrack = if (album != null) 1 else 0
                override fun getItemCount() = tracks.size + firstTrack
                override fun getItemViewType(position: Int) = if (position < firstTrack) 1 else 0

                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                    TrackHolder((if (viewType == 1) albumHeader(requireNotNull(album)) else row()).apply {
                        layoutParams = RecyclerView.LayoutParams(-1, -2)
                    })

                override fun onViewAttachedToWindow(holder: TrackHolder) {
                    holder.number?.let(::updateNumber)
                    holder.refreshFavorite?.invoke()
                }

                override fun onBindViewHolder(holder: TrackHolder, adapterPosition: Int) {
                    if (adapterPosition < firstTrack) return
                    val position = adapterPosition - firstTrack
                    val track = tracks[position]
                    val available = playable == null || track.id in playable
                    holder.row.removeAllViews()
                    if (album != null) addAlbumTrack(holder, album, position)
                    else {
                        val detail = if (available) {
                            listOfNotNull(track.artist ?: "Unknown artist", track.duration?.let(::formatDuration)).joinToString(" • ")
                        } else "Unavailable"
                        addTrackRow(holder.row, track.title, detail, if (available) listOf(track.id) else emptyList())
                    }
                    holder.row.setOnClickListener(if (available) View.OnClickListener {
                        val index = holder.bindingAdapterPosition
                        if (index == RecyclerView.NO_POSITION) return@OnClickListener
                        val upcoming = tracks.subList(index - firstTrack, tracks.size)
                        startTracks(if (playable == null) upcoming else upcoming.filter { it.id in playable })
                    } else null)
                    holder.row.isClickable = available
                    holder.row.isFocusable = available
                    if (playable == null) {
                        holder.row.addView(control("☷+") { pickPlaylist(track) }.apply {
                            contentDescription = "Add ${track.title} to playlist"
                        })
                    }
                    holder.refreshFavorite = null
                    if (!available) {
                        holder.row.addView(control("Remove") {
                            if (playlist != null) library.removePlaylistTrack(playlist.id, track.id, ::update)
                            else library.setFavorite(track.id, false, ::update)
                        }.apply {
                            contentDescription = "Remove ${track.title} from ${playlist?.name ?: "Favorites"}"
                        })
                    } else addFavoriteButton(holder, track)
                }
            }
        }
        content.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        if (album != null) albumRows = list
        val empty = if (playable != null) {
            val message = if (playlist == null) "Tap the heart beside a track to add it here."
                else "Add tracks from the Tracks tab."
            scroll(content, 1f).apply { addView(label(message, 16, muted)) }.parent as ScrollView
        } else null
        fun updateEmptyState() {
            list.visibility = if (tracks.isEmpty()) View.GONE else View.VISIBLE
            empty?.visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        }
        updateEmptyState()
        refreshSavedLists = refresh@{
            if (playable != null) {
                val saved = if (playlist == null) state.favorites
                    else state.playlists.firstOrNull { it.id == playlist.id }?.tracks.orEmpty()
                val updated = saved.map { trackMetadata[it.track.id] ?: it.track }
                if (tracks != updated) {
                    val removed = singleRemovalIndex(tracks, updated)
                    if (removed == null) {
                        render()
                        return@refresh
                    }
                    tracks = updated
                    list.adapter!!.notifyItemRemoved(removed)
                    updateEmptyState()
                    return@refresh
                }
            }
            for (i in 0 until list.childCount) {
                val holder = list.getChildViewHolder(list.getChildAt(i)) as TrackHolder
                holder.refreshFavorite?.invoke()
            }
        }
        val position = if (listShowingPlaylist) playlistPosition else trackPosition
        val offset = if (listShowingPlaylist) playlistOffset else trackOffset
        if (tracks.isNotEmpty()) {
            layout.scrollToPositionWithOffset(position.coerceAtMost(list.adapter!!.itemCount - 1), offset)
        }
    }

    private fun addFavoriteButton(holder: TrackHolder, track: Track) {
        val heart = control("") {
            if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                library.setFavorite(track.id, track.id !in favoriteIds, ::update)
            }
        }.apply { textSize = 24f }
        fun refresh() {
            val favorite = track.id in favoriteIds
            if (heart.text.isNotEmpty() && heart.isSelected == favorite) return
            heart.isSelected = favorite
            heart.text = if (favorite) "♥\uFE0E" else "♡"
            heart.contentDescription = if (favorite) "Remove ${track.title} from Favorites"
                else "Add ${track.title} to Favorites"
        }
        refresh()
        holder.refreshFavorite = ::refresh
        holder.row.addView(heart)
    }

    private class TrackHolder(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
        var number: AlbumNumber? = null
        var refreshFavorite: (() -> Unit)? = null
    }

    private fun renderSettings(body: LinearLayout) {
        body.addView(label("Music library", 22, bold = true))
        state.roots.forEach { root ->
            val line = row().apply { minimumHeight = dp(52) }
            line.addView(tile("▱", 44))
            val title = if (root.status.isEmpty()) root.label else "${root.label}\n${root.status}"
            line.addView(label(title, 16).apply { setPadding(dp(10), 0, 0, 0) },
                LinearLayout.LayoutParams(0, -2, 1f))
            val menu = control("⋮") {}.apply { contentDescription = "Options for ${root.label}" }
            menu.setOnClickListener {
                PopupMenu(this, menu).apply {
                    if (root.status == "Scan incomplete") this.menu.add("Retry scan").setOnMenuItemClickListener {
                        library.refresh(::update); true
                    }
                    this.menu.add("Remove folder").setOnMenuItemClickListener {
                        library.remove(root.uri, ::update); true
                    }
                    show()
                }
            }
            line.addView(menu)
            body.addView(line)
            body.addView(View(this).apply { setBackgroundColor(muted) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        body.addView(control("+ Add folder", ::pickFolder).apply { background = rounded(Color.TRANSPARENT, outline = true) },
            LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(14); bottomMargin = dp(24) })
        body.addView(label("Appearance", 22, bold = true))
        body.addView(label("Theme", 16, bold = true).apply { setPadding(0, dp(12), 0, dp(4)) })
        val themeRow = row()
        listOf("System", "Light", "Dark").forEachIndexed { index, name ->
            val selected = prefs.getInt("theme", 0) == index
            themeRow.addView(control(if (selected) "✓ $name" else name) {
                prefs.edit().putInt("theme", index).apply()
                render()
            }.apply {
                isSelected = selected
                background = rounded(if (selected) tint else Color.TRANSPARENT, outline = true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(themeRow)
        body.addView(android.widget.Switch(this).apply {
            text = "High contrast"
            setTextColor(ink)
            minHeight = dp(56)
            isChecked = prefs.getBoolean("contrast", false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("contrast", checked).apply()
                render()
            }
        })
        body.addView(label("Playback", 22, bold = true).apply { setPadding(0, dp(18), 0, 0) })
        body.addView(android.widget.Switch(this).apply {
            text = "Show cover art on lock screen"
            setTextColor(ink)
            minHeight = dp(56)
            isChecked = prefs.getBoolean(SHOW_SYSTEM_ARTWORK, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(SHOW_SYSTEM_ARTWORK, checked).apply()
            }
        })
        body.addView(label("Also shows art in Android’s media controls.", 14, muted))
        body.addView(control("Equalizer ›", ::openEqualizer).apply {
            contentDescription = "Equalizer"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = rounded(Color.TRANSPARENT, outline = true)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16); bottomMargin = dp(16) })

    }

    private fun openEqualizer() {
        equalizerOrigin = screen
        screen = EQUALIZER_SCREEN
        render()
    }

    private fun renderEqualizer(content: LinearLayout) {
        val header = row()
        header.addView(backButton(if (equalizerOrigin == 1) "Back to player" else "Back to Settings"))
        header.addView(label("Equalizer", 26, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header)
        val body = scroll(content, 1f)
        var settings = prefs.readEqualizer()
        val sliders = mutableListOf<SeekBar>()
        val reset = control("Reset to flat") {
            settings = settings.copy(curve = EqCurve.FLAT)
            prefs.saveEqualizer(settings)
            sliders.forEach { it.progress = 0 }
        }.apply { background = rounded(Color.TRANSPARENT, outline = true) }
        body.addView(android.widget.Switch(this).apply {
            text = "Equalizer"
            setTextColor(ink)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, muted)
            )
            trackTintList = ColorStateList.valueOf(tint)
            minHeight = dp(60)
            isChecked = settings.enabled
            setOnCheckedChangeListener { _, checked ->
                settings = settings.copy(enabled = checked)
                prefs.saveEqualizer(settings)
                sliders.forEach { it.isEnabled = checked; it.alpha = if (checked) 1f else .55f }
                reset.isEnabled = checked
                reset.alpha = if (checked) 1f else .55f
            }
        })
        body.addView(View(this).apply { setBackgroundColor(muted) }, LinearLayout.LayoutParams(-1, dp(1)))
        body.addView(label("Adjust bands", 16, accent, bold = true).apply {
            setPadding(0, dp(16), 0, dp(10))
            isAccessibilityHeading = true
        })
        EqCurve.BANDS.forEachIndexed { index, band ->
            val captions = row()
            val frequency = label(band.label, 16)
            captions.addView(frequency, LinearLayout.LayoutParams(0, -2, 1f))
            val value = label("", 16)
            captions.addView(value)
            body.addView(captions)
            val slider = object : SeekBar(this) {
                private val tick = android.graphics.Paint().apply { color = ink; strokeWidth = dp(1).toFloat() }
                override fun onDraw(canvas: android.graphics.Canvas) {
                    super.onDraw(canvas)
                    if (progress != 0) {
                        val mid = (paddingLeft + width - paddingRight) / 2f
                        canvas.drawLine(mid, height / 2f - dp(5), mid, height / 2f + dp(5), tick)
                    }
                }
            }.apply {
                min = -EqCurve.MAX_DB
                max = EqCurve.MAX_DB
                keyProgressIncrement = 1
                setPadding(dp(9), 0, dp(9), 0)
                minimumHeight = dp(48)
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                progressBackgroundTintList = ColorStateList.valueOf(muted)
                isEnabled = settings.enabled
                alpha = if (settings.enabled) 1f else .55f
                progress = settings.curve.gain(index)
            }
            fun showGain(gain: Int) {
                val formatted = if (gain > 0) "+$gain dB" else if (gain < 0) "−${-gain} dB" else "0 dB"
                value.text = formatted
                slider.contentDescription = if (Build.VERSION.SDK_INT >= 30) band.label else "${band.label}, $formatted"
                if (Build.VERSION.SDK_INT >= 30) slider.stateDescription = formatted
            }
            frequency.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            value.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            showGain(slider.progress)
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, gain: Int, fromUser: Boolean) {
                    showGain(gain)
                    if (fromUser) {
                        settings = settings.copy(curve = settings.curve.withGain(index, gain))
                        prefs.saveEqualizer(settings)
                    }
                }
            })
            sliders += slider
            body.addView(slider, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(5) })
        }
        reset.isEnabled = settings.enabled
        reset.alpha = if (settings.enabled) 1f else .55f
        body.addView(reset, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(16) })
    }

    private fun renderPlayer(content: LinearLayout) {
        val body = scroll(content, 1f, fill = true)
        val toolbar = row()
        toolbar.addView(backButton("Collapse player").apply { rotation = -90f })
        toolbar.addView(Space(this), LinearLayout.LayoutParams(0, 1, 1f))
        toolbar.addView(android.widget.ImageButton(this).apply {
            contentDescription = "Equalizer"
            setImageResource(R.drawable.ic_equalizer)
            imageTintList = ColorStateList.valueOf(accent)
            background = rounded(if (prefs.readEqualizer().enabled) tint else Color.TRANSPARENT, 24)
            setOnClickListener { openEqualizer() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        body.addView(toolbar)
        val window = resources.configuration
        val cover = minOf(460, (window.screenWidthDp - 40).coerceAtLeast(88),
            (window.screenHeightDp - 260 - (70 * (window.fontScale - 1)).toInt()).coerceAtLeast(88))
        val controller = player
        val item = controller?.currentMediaItem
        val art = coverTile(trackIds(item), cover, 14)
        body.addView(art,
            LinearLayout.LayoutParams(dp(cover), dp(cover)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(6)
            })
        body.addView(label(item?.mediaMetadata?.title?.toString() ?: "No track selected", 25, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
        body.addView(label(item?.mediaMetadata?.artist?.toString() ?: "Unknown artist", 17, muted).apply {
            gravity = Gravity.CENTER
        })
        item?.mediaMetadata?.albumTitle?.let { album ->
            body.addView(label(album.toString(), 15, muted).apply { gravity = Gravity.CENTER })
        }
        if (controller != null && item != null) addProgress(body, controller)
        body.addView(Space(this), LinearLayout.LayoutParams(1, dp(12), 1f))
        val transport = row().apply { gravity = Gravity.CENTER }
        val outer = dp(56)
        val spacing = dp(if (window.screenWidthDp < 360) 12 else 22)
        transport.addView(control("⏮") { player?.seekToPrevious() }.apply {
            contentDescription = "Previous"
            textSize = 23f
        }, LinearLayout.LayoutParams(outer, outer).apply { marginEnd = spacing })
        val play = transportButton(26)
        transport.addView(play, LinearLayout.LayoutParams(dp(74), dp(74)))
        val next = control("⏭") { player?.seekToNextMediaItem() }.apply {
            contentDescription = "Next"
            textSize = 23f
        }
        transport.addView(next, LinearLayout.LayoutParams(outer, outer).apply { marginStart = spacing })
        body.addView(transport)
        val actions = row().apply { setPadding(0, dp(15), 0, dp(12)) }
        actions.addView(control("Queue") { screen = 2; render() }, LinearLayout.LayoutParams(0, -2, 1f))
        val track = trackIds(item).firstOrNull()?.let { trackMetadata[it] }
        if (track != null) {
            actions.addView(control("Add to playlist") { pickPlaylist(track) }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(actions)
        val message = label("", 14, accent)
        body.addView(message)
        bindPlaybackControls {
            updateTransportButton(play)
            next.isEnabled = player?.hasNextMediaItem() == true
            message.text = error.orEmpty()
            message.visibility = if (error == null) View.GONE else View.VISIBLE
        }
        // Account for actual text wrapping and window insets. Keep scrolling for very small windows.
        (body.parent as ScrollView).addOnLayoutChangeListener { viewport, _, _, _, _, _, _, _, _ ->
            val available = viewport.height - (body.height - art.height)
            val edge = available.coerceIn(dp(88), dp(cover))
            if (edge < art.height) art.layoutParams = art.layoutParams.apply {
                width = edge
                height = edge
            }
        }
    }

    private fun addProgress(body: LinearLayout, controller: MediaController) {
        var duration = 0L
        val seek = SeekBar(this).apply {
            contentDescription = "Playback position"
            max = 1000
            progressTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(muted)
            thumbTintList = ColorStateList.valueOf(accent)
        }
        body.addView(seek, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(9) })
        val times = row()
        val elapsed = label("0:00", 13, muted)
        times.addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
        val total = label("Unknown duration", 13, muted)
        times.addView(total)
        body.addView(times)
        var dragging = false
        fun seekTo(progress: Int) {
            if (duration > 0 && seek.isEnabled) controller.seekTo(duration * progress / seek.max)
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) { dragging = false; seekTo(bar.progress) }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (dragging) elapsed.text = formatDuration(duration * progress / seek.max)
                else seekTo(progress)
            }
        })
        val refresh = object : Runnable {
            override fun run() {
                // Events and the timer share one pending tick, even across rapid toggles.
                seek.removeCallbacks(this)
                if (!dragging) {
                    val length = controller.duration.takeIf { it in 1..604_800_000L } ?: 0L
                    if (duration != length) {
                        duration = length
                        total.text = if (duration > 0) formatDuration(duration) else "Unknown duration"
                    }
                    seek.isEnabled = duration > 0 && controller.isCurrentMediaItemSeekable
                    val position = controller.currentPosition.coerceAtLeast(0)
                    elapsed.text = formatDuration(position)
                    seek.progress = playbackProgress(position, duration, seek.max)
                }
                if (controller.isPlaying) seek.postDelayed(this, 500)
            }
        }
        playerProgress = seek
        updateProgress = refresh
        refresh.run()
    }

    private fun stopProgress() {
        updateProgress?.let { playerProgress?.removeCallbacks(it) }
        playerProgress = null
        updateProgress = null
    }

    private fun renderQueue(content: LinearLayout) {
        val header = row()
        header.addView(backButton("Back to player"))
        header.addView(label("Queue", 24, bold = true))
        content.addView(header)
        val controller = player
        val status = label("", 14, accent)
        bindPlaybackControls {
            status.text = if (player?.isPlaying == true) "Playing" else "Current"
        }
        if (controller == null) return
        controller.currentMediaItem?.let { item ->
            content.addView(row().apply {
                background = rounded(tint)
                setPadding(dp(6), 0, dp(8), 0)
                addTrackRow(this, item.mediaMetadata.title.toString(), queueDetails(item), trackIds(item))
                addView(status)
            })
        }
        content.addView(label("Up next", 21, bold = true).apply { setPadding(0, dp(16), 0, dp(8)) })
        val indices = controller.currentMediaItemIndex + 1 until controller.mediaItemCount
        if (indices.isEmpty()) {
            content.addView(label("No upcoming tracks.", 16, muted))
        } else {
            renderRows(content, indices.map(controller::getMediaItemAt)) { line, item ->
                addTrackRow(line, item.mediaMetadata.title.toString(), queueDetails(item), trackIds(item))
            }
        }
    }

    private fun <T> renderRows(
        content: LinearLayout, items: List<T>, bind: (LinearLayout, T) -> Unit
    ): LinearLayoutManager {
        val layout = LinearLayoutManager(this)
        content.addView(RecyclerView(this).apply {
            layoutManager = layout
            adapter = object : RecyclerView.Adapter<TrackHolder>() {
                override fun getItemCount() = items.size
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                    TrackHolder(row().apply { layoutParams = RecyclerView.LayoutParams(-1, -2) })

                override fun onBindViewHolder(holder: TrackHolder, position: Int) {
                    holder.row.removeAllViews()
                    bind(holder.row, items[position])
                }
            }
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        return layout
    }

    private fun trackIds(item: MediaItem?): List<String> =
        listOfNotNull(item?.mediaId?.let { library.playbackTrackIds[it] })

    private fun queueDetails(item: MediaItem): String {
        val track = trackIds(item).firstOrNull()?.let { trackMetadata[it] }
        return listOfNotNull(item.mediaMetadata.artist?.toString() ?: "Unknown artist",
            item.mediaMetadata.albumTitle?.toString(), track?.duration?.let(::formatDuration)).joinToString(" • ")
    }

    private fun addTrackRow(line: LinearLayout, title: String, detail: String, ids: List<String>) {
        line.minimumHeight = dp(62)
        line.addView(coverTile(ids, 46))
        val texts = column().apply {
            setPadding(dp(12), dp(4), dp(4), dp(4))
            addView(label(title, 17, bold = true))
            addView(label(detail, 14, muted))
        }
        line.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun transportButton(iconSize: Int = 18): Button =
        control("", ::togglePlayback).apply {
            updateTransportButton(this)
            textSize = iconSize.toFloat()
            stateListAnimator = null
            background = rounded(accent, 40)
            setTextColor(if (dark) Color.BLACK else Color.WHITE)
        }

    private fun updateTransportButton(button: Button) {
        val playing = player?.let {
            it.playWhenReady && it.playbackState != Player.STATE_ENDED && it.playerError == null
        } == true
        button.text = if (playing) "Ⅱ" else "▶"
        button.contentDescription = if (playing) "Pause" else "Play"
    }

    private fun scroll(parent: LinearLayout, weight: Float, fill: Boolean = false, remember: Boolean = false): LinearLayout {
        val body = column()
        val container = ScrollView(this).apply {
            isFillViewport = fill
            addView(body)
        }
        parent.addView(container, LinearLayout.LayoutParams(-1, 0, weight))
        if (remember) {
            val offset = scrollPositions[tab] ?: 0
            scrollTab = tab
            libraryScroll = container
            container.post { if (libraryScroll === container) container.scrollTo(0, offset) }
        }
        return body
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun color(value: String) = Color.parseColor(value)

    private fun rounded(fill: Int, radius: Int = 10, outline: Boolean = false) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (outline) setStroke(dp(1), accent)
        }

    private fun label(value: String, size: Int, foreground: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(foreground)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun tile(symbol: String, size: Int) = label(symbol, 22, accent).apply {
        background = rounded(tint)
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun coverTile(ids: List<String>, size: Int, radius: Int = 10) = FrameLayout(this).apply {
        background = rounded(tint, radius)
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val placeholder = label("♫", if (size >= 100) 64 else 22, accent).apply { gravity = Gravity.CENTER }
        addView(placeholder, FrameLayout.LayoutParams(-1, -1))
        if (ids.isNotEmpty()) {
            val image = ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            addView(image, FrameLayout.LayoutParams(-1, -1))
            artwork.bind(image, placeholder, ids, dp(size))
        }
    }

    private fun backButton(description: String) = android.widget.ImageButton(this).apply {
        contentDescription = description
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        setImageResource(R.drawable.ic_back)
        imageTintList = ColorStateList.valueOf(accent)
        background = rounded(Color.TRANSPARENT)
        setOnClickListener { navigateBack() }
    }

    private fun control(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        minWidth = dp(48)
        minimumWidth = dp(48)
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
        setTextColor(accent)
        background = rounded(Color.TRANSPARENT)
        setOnClickListener { action() }
    }

    companion object {
        private const val EQUALIZER_SCREEN = 3
        private const val PICK_FOLDER = 1
        private const val FAVORITES_ID = 0L
    }
}

internal fun formatDuration(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
