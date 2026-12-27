package org.pmusic.local

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.util.concurrent.Executors

internal const val STORAGE_PROVIDER = "com.android.externalstorage.documents"
private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
private const val MAX_DIRECTORIES = 4_096
private const val MAX_ITEMS = 50_000
private const val LIBRARY_VERSION = 5
private const val ADD_YEAR = "ALTER TABLE track_metadata ADD COLUMN year INTEGER"
private const val ADD_NOTES = "ALTER TABLE root_tracks ADD COLUMN notes_uri TEXT"
private const val REFRESH_TAGS = "UPDATE track_metadata SET stamp = NULL"
private const val CREATE_METADATA = """
    CREATE TABLE track_metadata (
        track TEXT PRIMARY KEY NOT NULL REFERENCES tracks(id),
        artist TEXT, album TEXT, album_artist TEXT, disc INTEGER, number INTEGER,
        duration INTEGER, stamp TEXT
    )
"""
private const val ADD_COVER = "ALTER TABLE root_tracks ADD COLUMN cover TEXT"
private const val ADD_ART_REVISION = "ALTER TABLE root_tracks ADD COLUMN art_revision TEXT"
private const val MEMBERSHIP_CHANGED = """
    root = ? AND track = ? AND
    (document != ? OR COALESCE(cover, '') != ? OR COALESCE(art_revision, '') != ? OR COALESCE(notes_uri, '') != ?)
"""


private data class DiscoveredDocument(val id: String, val name: String, val stamp: String?)
private data class ScanEntry(
    val document: DiscoveredDocument, val tags: TrackTags?, val cover: DiscoveredDocument?,
    val tagsFromIndex: Boolean, val notesUri: String?
)

private const val CREATE_PLAYLISTS = """
    CREATE TABLE playlists (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        name TEXT NOT NULL COLLATE NOCASE UNIQUE
    )
"""
private const val CREATE_PLAYLIST_TRACKS = """
    CREATE TABLE playlist_tracks (
        playlist INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
        track TEXT NOT NULL REFERENCES tracks(id),
        position INTEGER NOT NULL,
        PRIMARY KEY (playlist, track),
        UNIQUE (playlist, position)
    )
"""
private const val ADD_PLAYLIST_TRACK = """
    INSERT OR IGNORE INTO playlist_tracks (playlist, track, position)
    SELECT p.id, t.id, (SELECT COALESCE(MAX(position), 0) + 1
        FROM playlist_tracks WHERE playlist = p.id)
    FROM playlists p, tracks t WHERE p.id = ? AND t.id = ?
"""
private const val READ_PLAYLISTS = """
    SELECT p.id, p.name, t.id, t.title, EXISTS (
        SELECT 1 FROM root_tracks rt JOIN roots r ON r.uri = rt.root
        WHERE rt.track = t.id AND r.status != 'Grant unavailable'
    )
    FROM playlists p
    LEFT JOIN playlist_tracks pt ON pt.playlist = p.id
    LEFT JOIN tracks t ON t.id = pt.track
    ORDER BY p.id, pt.position
"""

private const val CREATE_FAVORITES = """
    CREATE TABLE favorites (
        track TEXT PRIMARY KEY NOT NULL REFERENCES tracks(id),
        title TEXT NOT NULL,
        position INTEGER NOT NULL UNIQUE
    )
"""
private const val UPDATE_FAVORITE_TITLE = """
    CREATE TRIGGER update_favorite_title AFTER UPDATE OF title ON tracks
    WHEN OLD.title != NEW.title
    BEGIN
        UPDATE favorites SET title = NEW.title WHERE track = NEW.id;
    END
"""
private const val ADD_FAVORITE = """
    INSERT OR IGNORE INTO favorites (track, title, position)
    SELECT t.id, t.title, (SELECT COALESCE(MAX(position), 0) + 1 FROM favorites)
    FROM tracks t WHERE t.id = ? AND EXISTS (
        SELECT 1 FROM root_tracks rt JOIN roots r ON r.uri = rt.root
        WHERE rt.track = t.id AND r.status != 'Grant unavailable'
    )
"""
private const val READ_FAVORITES = """
    SELECT f.track, f.title, EXISTS (
        SELECT 1 FROM root_tracks rt JOIN roots r ON r.uri = rt.root
        WHERE rt.track = f.track AND r.status != 'Grant unavailable'
    )
    FROM favorites f ORDER BY f.position
"""

internal data class Root(val uri: Uri, val label: String, val status: String)
internal data class SavedTrack(val track: Track, val isAvailable: Boolean)
internal data class Playlist(val id: Long, val name: String, val tracks: List<SavedTrack>)
internal data class LibrarySnapshot(
    val roots: List<Root>,
    val tracks: List<Track>,
    val favorites: List<SavedTrack> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val albums: List<Album> = albumsOf(tracks),
    val artworkRevision: Long = 0
)

internal fun Context.isLocalTree(uri: Uri): Boolean {
    if (uri.scheme != "content" || uri.authority != STORAGE_PROVIDER ||
        uri.pathSegments.size != 2 || !DocumentsContract.isTreeUri(uri)) return false
    val provider = packageManager.resolveContentProvider(STORAGE_PROVIDER, 0) ?: return false
    return provider.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or
        ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
}

internal class Library private constructor(private val context: Context) :
    SQLiteOpenHelper(context, "library.db", null, LIBRARY_VERSION) {
    private val worker = Executors.newSingleThreadExecutor()
    private var artworkRevision = 0L // Library worker only.
    private val resolver = context.contentResolver
    private val mediaTags = MediaTags(resolver)
    @Volatile var playbackTrackIds: Map<String, String> = emptyMap()
        internal set
    private val scans = mutableMapOf<Uri, CancellationSignal>()
    private val pendingRemovals = mutableSetOf<Uri>()
    @Volatile var onRootsInvalidated: (() -> Unit)? = null

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE roots(uri TEXT PRIMARY KEY NOT NULL, label TEXT NOT NULL, status TEXT NOT NULL)")
        db.execSQL("CREATE TABLE tracks(id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE root_tracks(root TEXT REFERENCES roots(uri) ON DELETE CASCADE,
            track TEXT REFERENCES tracks(id), document TEXT NOT NULL, PRIMARY KEY(root, track))""")
        db.execSQL("CREATE INDEX memberships_by_track ON root_tracks(track)")
        createFavorites(db)
        createPlaylists(db)
        createMetadata(db)
        addAlbumDetails(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1 until LIBRARY_VERSION && newVersion == LIBRARY_VERSION) {
            "Unsupported library schema upgrade"
        }
        if (oldVersion < 2) createFavorites(db)
        if (oldVersion < 3) createPlaylists(db)
        if (oldVersion < 4) createMetadata(db)
        addAlbumDetails(db)
        // Keep the index available while the next scan picks up release years.
        db.execSQL(REFRESH_TAGS)
    }

    private fun addAlbumDetails(db: SQLiteDatabase) {
        db.execSQL(ADD_YEAR)
        db.execSQL(ADD_NOTES)
    }

    private fun createMetadata(db: SQLiteDatabase) {
        db.execSQL(CREATE_METADATA)
        db.execSQL(ADD_COVER)
        db.execSQL(ADD_ART_REVISION)
    }

    private fun createFavorites(db: SQLiteDatabase) {
        db.execSQL(CREATE_FAVORITES)
        db.execSQL(UPDATE_FAVORITE_TITLE)
    }

    private fun createPlaylists(db: SQLiteDatabase) {
        db.execSQL(CREATE_PLAYLISTS)
        db.execSQL(CREATE_PLAYLIST_TRACKS)
    }

    fun createPlaylist(name: String, trackId: String?, callback: (LibrarySnapshot, String?) -> Unit) =
        worker.execute {
            val cleanName = name.take(80).filterNot {
                it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
            }.trim()
            if (cleanName.isEmpty() || cleanName.equals("Favorites", ignoreCase = true)) {
                callback(snapshot(), "Enter a name other than Favorites.")
                return@execute
            }
            val db = writableDatabase
            db.beginTransaction()
            val id = try {
                val playlistId = db.insertWithOnConflict("playlists", null, ContentValues().apply {
                    put("name", cleanName)
                }, SQLiteDatabase.CONFLICT_IGNORE)
                if (playlistId != -1L && trackId != null) {
                    db.execSQL(ADD_PLAYLIST_TRACK, arrayOf<Any>(playlistId, trackId))
                }
                db.setTransactionSuccessful()
                playlistId
            } finally {
                db.endTransaction()
            }
            callback(snapshot(), if (id == -1L) "A playlist with that name already exists." else null)
        }

    fun addPlaylistTrack(playlistId: Long, trackId: String, callback: (LibrarySnapshot, String?) -> Unit) =
        worker.execute {
            writableDatabase.execSQL(ADD_PLAYLIST_TRACK, arrayOf<Any>(playlistId, trackId))
            callback(snapshot(), null)
        }

    fun removePlaylistTrack(playlistId: Long, trackId: String, callback: (LibrarySnapshot, String?) -> Unit) =
        worker.execute {
            writableDatabase.delete("playlist_tracks", "playlist = ? AND track = ?", arrayOf(playlistId.toString(), trackId))
            callback(snapshot(), null)
        }

    fun setFavorite(trackId: String, selected: Boolean, callback: (LibrarySnapshot, String?) -> Unit) =
        worker.execute {
            val db = writableDatabase
            if (selected) db.execSQL(ADD_FAVORITE, arrayOf(trackId))
            else db.delete("favorites", "track = ?", arrayOf(trackId))
            val current = snapshot()
            val unavailable = selected && current.favorites.none { it.track.id == trackId }
            callback(current, if (unavailable) "This track is unavailable." else null)
        }

    fun refresh(callback: (LibrarySnapshot, String?) -> Unit) = worker.execute {
        reconcile()
        val indexed = snapshot()
        callback(indexed, null)
        indexed.roots.filter { it.status != "Grant unavailable" }.forEach { scan(it.uri) }
        val refreshed = snapshot()
        if (refreshed != indexed) callback(refreshed, null)
    }

    fun add(uri: Uri, flags: Int, callback: (LibrarySnapshot, String?) -> Unit) = worker.execute {
        val error = when {
            flags and READ == 0 || !context.isLocalTree(uri) -> "Choose a local device folder."
            else -> try {
                resolver.takePersistableUriPermission(uri, READ)
                val label = displayName(DocumentsContract.getTreeDocumentId(uri).substringAfter(':')
                    .ifBlank { "Storage" }.replace("/", " / "))
                writableDatabase.insertWithOnConflict("roots", null, ContentValues().apply {
                    put("uri", uri.toString())
                    put("label", label)
                    put("status", "")
                }, SQLiteDatabase.CONFLICT_IGNORE)
                scan(uri)
                null
            } catch (_: RuntimeException) {
                reconcile()
                "Could not keep read access to that folder."
            }
        }
        callback(snapshot(), error)
    }

    fun remove(uri: Uri, callback: (LibrarySnapshot, String?) -> Unit) {
        val signal = synchronized(scans) {
            pendingRemovals.add(uri)
            scans[uri]
        }
        signal?.cancel()
        worker.execute {
            if (writableDatabase.delete("roots", "uri = ?", arrayOf(uri.toString())) > 0) artworkRevision++
            onRootsInvalidated?.invoke()
            reconcile()
            synchronized(scans) { pendingRemovals.remove(uri) }
            callback(snapshot(), null)
        }
    }

    private fun reconcile() {
        val roots = roots().associateBy { it.uri }
        val grants = resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
        grants.filter { it !in roots && context.isLocalTree(it) }.forEach {
            try { resolver.releasePersistableUriPermission(it, READ) } catch (_: SecurityException) { }
        }
        val unavailable = roots.values.filter {
            it.status != "Grant unavailable" && (it.uri !in grants || !context.isLocalTree(it.uri))
        }
        unavailable.forEach { setStatus(it.uri, "Grant unavailable") }
        if (unavailable.isNotEmpty()) onRootsInvalidated?.invoke()
    }

    private fun roots(): List<Root> = readableDatabase.rawQuery(
        "SELECT uri, label, status FROM roots ORDER BY rowid", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Root(Uri.parse(cursor.getString(0)), cursor.getString(1), cursor.getString(2)))
        }
    }

    private fun snapshot() = LibrarySnapshot(roots(), readableDatabase.rawQuery(
        """SELECT t.id,t.title,m.artist,m.album,m.album_artist,m.disc,m.number,m.duration,m.year,MIN(rt.notes_uri)
            FROM tracks t JOIN root_tracks rt ON t.id=rt.track JOIN roots r ON r.uri=rt.root
            LEFT JOIN track_metadata m ON m.track=t.id
            WHERE r.status != 'Grant unavailable' GROUP BY t.id ORDER BY t.title COLLATE NOCASE,t.id""", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Track(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                cursor.getString(4), cursor.getInt(5).takeIf { it > 0 }, cursor.getInt(6).takeIf { it > 0 },
                cursor.getLong(7).takeIf { it > 0 }, cursor.getInt(8).takeIf { it > 0 }, cursor.getString(9)
            ))
        }
    }, readableDatabase.rawQuery(READ_FAVORITES, null).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(SavedTrack(Track(cursor.getString(0), cursor.getString(1)), cursor.getInt(2) != 0))
            }
        }
    }, playlists(), artworkRevision = artworkRevision)

    private fun playlists(): List<Playlist> = readableDatabase.rawQuery(READ_PLAYLISTS, null).use { cursor ->
        val entries = linkedMapOf<Pair<Long, String>, MutableList<SavedTrack>>()
        while (cursor.moveToNext()) {
            val key = cursor.getLong(0) to cursor.getString(1)
            val tracks = entries.getOrPut(key) { mutableListOf() }
            if (!cursor.isNull(2)) {
                tracks.add(SavedTrack(Track(cursor.getString(2), cursor.getString(3)), cursor.getInt(4) != 0))
            }
        }
        entries.map { (key, tracks) -> Playlist(key.first, key.second, tracks) }
    }

    fun readAlbumInfo(album: Album, callback: (AlbumInfo) -> Unit) = worker.execute {
        val notes = album.tracks.firstNotNullOfOrNull { it.notesUri }?.let { mediaTags.notes(Uri.parse(it)) }
        // Some Android decoders omit ID3v2.4 dates. Probe once per opened album, outside the scan.
        val embedded = if (notes == null || album.tracks.none { it.year != null }) {
            documents(album.tracks.first().id).firstOrNull()?.let(mediaTags::embeddedInfo)
        } else null
        callback(AlbumInfo(notes ?: embedded?.notes, embedded?.year))
    }

    fun documents(trackId: String): List<Uri> = sources(trackId).map { it.document }

    fun sources(trackId: String): List<LocalTrackSource> {
        val granted = resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
        return readableDatabase.rawQuery(
            """SELECT rt.root,rt.document,rt.cover,rt.art_revision FROM root_tracks rt
                JOIN roots r ON r.uri=rt.root
                WHERE rt.track = ? AND r.status != 'Grant unavailable' ORDER BY rt.root""",
            arrayOf(trackId)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val root = Uri.parse(cursor.getString(0))
                    if (root in granted && context.isLocalTree(root)) {
                        add(LocalTrackSource(Uri.parse(cursor.getString(1)),
                            cursor.getString(2)?.let(Uri::parse), cursor.getString(3).orEmpty()))
                    }
                }
            }
        }
    }

    private fun setStatus(uri: Uri, status: String) {
        writableDatabase.update("roots", ContentValues().apply { put("status", status) },
            "uri = ?", arrayOf(uri.toString()))
    }

    private fun scan(tree: Uri) {
        if (!context.isLocalTree(tree) || resolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission }) {
            setStatus(tree, "Grant unavailable")
            return
        }
        val signal = CancellationSignal()
        synchronized(scans) {
            if (tree in pendingRemovals) return
            scans[tree] = signal
        }
        val directories = ArrayDeque<String>()
        val visited = hashSetOf<String>()
        val seen = hashSetOf<String>()
        val batch = mutableListOf<ScanEntry>()
        directories.add(DocumentsContract.getTreeDocumentId(tree))
        var complete = true
        var itemCount = 0
        try {
            while (directories.isNotEmpty()) {
                signal.throwIfCanceled()
                val directory = directories.removeFirst()
                if (!visited.add(directory)) continue
                if (visited.size > MAX_DIRECTORIES) { complete = false; break }
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory)
                try {
                    val cursor = resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID,
                        Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
                        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED), null, null, null, signal)
                    if (cursor == null) { complete = false; continue }
                    val audio = mutableListOf<DiscoveredDocument>()
                    var cover: DiscoveredDocument? = null
                    var coverRank = Int.MAX_VALUE
                    var notesUri: String? = null
                    cursor.use {
                        if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                            it.extras.containsKey(DocumentsContract.EXTRA_ERROR)) complete = false
                        while (it.moveToNext()) {
                            signal.throwIfCanceled()
                            if (++itemCount > MAX_ITEMS) { complete = false; break }
                            val id = it.getString(0) ?: continue
                            val name = it.getString(1).orEmpty()
                            val type = it.getString(2).orEmpty()
                            if (type == Document.MIME_TYPE_DIR) {
                                directories.add(id)
                                continue
                            }
                            val size = it.getLong(3)
                            val modified = it.getLong(4)
                            val stamp = if (size > 0 && modified > 0) "$size:$modified" else null
                            val document = DiscoveredDocument(id, name, stamp)
                            if (isAudio(type, name) && seen.add(id)) audio.add(document)
                            else if (name.equals("album.txt", ignoreCase = true) && size in 1..MAX_NOTE_BYTES.toLong()) {
                                notesUri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                            } else if (type.startsWith("image/") && size in 1..2_097_152) {
                                val rank = folderCoverRank(name) ?: continue
                                if (rank < coverRank || (rank == coverRank && id < cover?.id.orEmpty())) {
                                    cover = document
                                    coverRank = rank
                                }
                            }
                        }
                    }
                    for (document in audio) {
                        signal.throwIfCanceled()
                        val cached = cachedTags(document)
                        val tags = cached ?: mediaTags.read(
                            DocumentsContract.buildDocumentUriUsingTree(tree, document.id), signal)
                        signal.throwIfCanceled()
                        batch.add(ScanEntry(document, tags, cover, cached != null, notesUri))
                        if (batch.size == 128) store(tree, batch)
                    }
                } catch (_: RuntimeException) {
                    complete = false
                }
                if (itemCount > MAX_ITEMS) break
            }
        } catch (_: android.os.OperationCanceledException) {
            complete = false
        } finally {
            synchronized(scans) { scans.remove(tree) }
        }
        store(tree, batch)
        if (complete && !signal.isCanceled) {
            val db = writableDatabase
            var membershipRemoved = false
            db.beginTransaction()
            try {
                db.rawQuery("SELECT track FROM root_tracks WHERE root = ?", arrayOf(tree.toString())).use {
                    val obsolete = buildList {
                        while (it.moveToNext()) if (it.getString(0) !in seen) add(it.getString(0))
                    }
                    obsolete.forEach { id ->
                        if (db.delete("root_tracks", "root = ? AND track = ?", arrayOf(tree.toString(), id)) > 0) {
                            membershipRemoved = true
                        }
                    }
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            if (membershipRemoved) artworkRevision++
        }
        setStatus(tree, if (complete && !signal.isCanceled) "" else "Scan incomplete")
        reconcile()
    }

    private fun cachedTags(document: DiscoveredDocument): TrackTags? {
        val stamp = document.stamp ?: return null
        return readableDatabase.rawQuery(
            """SELECT t.title,m.artist,m.album,m.album_artist,m.disc,m.number,m.duration,m.year
                FROM track_metadata m JOIN tracks t ON t.id=m.track WHERE m.track=? AND m.stamp=?""",
            arrayOf(document.id, stamp)
        ).use {
            if (!it.moveToFirst()) null else TrackTags(it.getString(0), it.getString(1), it.getString(2),
                it.getString(3), it.getInt(4).takeIf { n -> n > 0 }, it.getInt(5).takeIf { n -> n > 0 },
                it.getLong(6).takeIf { n -> n > 0 }, it.getInt(7).takeIf { n -> n > 0 })
        }
    }

    private fun store(tree: Uri, batch: MutableList<ScanEntry>) {
        if (batch.isEmpty()) return
        val db = writableDatabase
        var artworkChanged = false
        db.beginTransaction()
        try {
            for ((document, tags, cover, tagsFromIndex, notesUri) in batch) {
                val id = document.id
                if (!tagsFromIndex) {
                    val title = tags?.title ?: displayName(document.name.substringBeforeLast('.'))
                    db.insertWithOnConflict("tracks", null, ContentValues().apply {
                        put("id", id)
                        put("title", title)
                    }, SQLiteDatabase.CONFLICT_IGNORE)
                    if (tags != null) {
                        db.update("tracks", ContentValues().apply { put("title", title) },
                            "id = ? AND title != ?", arrayOf(id, title))
                        db.insertWithOnConflict("track_metadata", null, ContentValues().apply {
                            put("track", id)
                            put("artist", tags.artist)
                            put("album", tags.album)
                            put("album_artist", tags.albumArtist)
                            put("disc", tags.disc)
                            put("number", tags.number)
                            put("duration", tags.duration)
                            put("year", tags.year)
                            put("stamp", document.stamp)
                        }, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }
                val path = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                val coverPath = cover?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it.id).toString() }
                val revision = "${document.stamp.orEmpty()}/${cover?.stamp.orEmpty()}"
                val membership = ContentValues().apply {
                    put("root", tree.toString())
                    put("track", id)
                    put("document", path)
                    put("cover", coverPath)
                    put("notes_uri", notesUri)
                    put("art_revision", revision)
                }
                val inserted = db.insertWithOnConflict("root_tracks", null, membership, SQLiteDatabase.CONFLICT_IGNORE) != -1L
                val changed = !inserted && db.update("root_tracks", membership, MEMBERSHIP_CHANGED,
                    arrayOf(tree.toString(), id, path, coverPath.orEmpty(), revision, notesUri.orEmpty())) > 0
                artworkChanged = artworkChanged || inserted || changed ||
                    (document.stamp == null || cover != null && cover.stamp == null)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (artworkChanged) artworkRevision++
        batch.clear()
    }

    companion object {
        @Volatile private var instance: Library? = null
        fun get(context: Context): Library = instance ?: synchronized(this) {
            instance ?: Library(context.applicationContext).also { instance = it }
        }
    }
}
