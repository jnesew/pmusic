"""Run with python3 -B -m unittest discover -s app/src/test/python."""

from contextlib import closing
from pathlib import Path
import re
import sqlite3
import tempfile
import unittest


SOURCE = (Path(__file__).resolve().parents[2] / "main/java/org/pmusic/local/Library.kt").read_text()


def statement(name):
    match = re.search(rf'\b{name} = """(.*?)"""', SOURCE, re.S)
    if not match:
        raise AssertionError(f"Missing production SQL: {name}")
    return match[1]


def migrate(db):
    # Execute the production v2 statements in the same transaction as SQLiteOpenHelper.
    with db:
        db.execute(statement("CREATE_FAVORITES"))
        db.execute(statement("UPDATE_FAVORITE_TITLE"))
        db.execute("PRAGMA user_version=2")


class LibrarySqlFixture(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "library.db"
        self.db = self.connect()
        self.addCleanup(self.db.close)
        on_create = SOURCE.split("override fun onCreate", 1)[1].split("createFavorites(db)", 1)[0]
        for multiline, singleline in re.findall(r'db\.execSQL\((?:"""(.*?)"""|"([^"]+)")\)', on_create, re.S):
            self.db.execute(multiline or singleline)
        self.db.execute("PRAGMA user_version=1")
        self.db.executemany("INSERT INTO roots VALUES (?, ?, ?)", [
            ("a", "Alpha folder", ""), ("b", "Beta folder", ""),
        ])
        self.db.executemany("INSERT INTO tracks VALUES (?, ?)", [
            ("a-tone", "Alpha"), ("b-tone", "Beta"), ("missing", "Old file"),
        ])
        self.db.executemany("INSERT INTO root_tracks VALUES (?, ?, ?)", [
            ("a", "a-tone", "a/alpha"), ("b", "a-tone", "b/overlap/alpha"), ("b", "b-tone", "b/beta"),
        ])
        self.db.commit()
        self.db.execute("BEGIN")
        migrate(self.db)

    def connect(self):
        connection = sqlite3.connect(self.path)
        connection.execute("PRAGMA foreign_keys=ON")
        return connection

    def add(self, *ids):
        self.db.executemany(statement("ADD_FAVORITE"), ((track_id,) for track_id in ids))
        self.db.commit()

    def favorites(self, connection=None):
        return (connection or self.db).execute(statement("READ_FAVORITES")).fetchall()


class FavoritesSqlTest(LibrarySqlFixture):
    def test_v1_migration_preserves_existing_library(self):
        self.assertEqual(self.db.execute("PRAGMA user_version").fetchone(), (2,))
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM roots").fetchone(), (2,))
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM tracks").fetchone(), (3,))
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM root_tracks").fetchone(), (3,))
        self.assertEqual(self.db.execute("PRAGMA foreign_key_check").fetchall(), [])
        self.assertEqual(self.favorites(), [])

    def test_selection_is_idempotent_and_keeps_insertion_order(self):
        self.add("b-tone", "b-tone", "a-tone", "missing", "unknown")
        self.assertEqual(self.favorites(), [("b-tone", "Beta", 1), ("a-tone", "Alpha", 1)])
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM root_tracks").fetchone(), (3,))

    def test_overlap_loss_and_rediscovery_preserve_last_known_title(self):
        self.add("a-tone")
        self.db.execute("UPDATE tracks SET title = 'Renamed' WHERE id = 'a-tone'")
        self.db.execute("DELETE FROM roots WHERE uri = 'a'")
        self.assertEqual(self.favorites(), [("a-tone", "Renamed", 1)])
        self.db.execute("UPDATE roots SET status = 'Grant unavailable' WHERE uri = 'b'")
        self.db.commit()
        with closing(self.connect()) as reopened:
            self.assertEqual(self.favorites(reopened), [("a-tone", "Renamed", 0)])
        self.db.execute("UPDATE roots SET status = '' WHERE uri = 'b'")
        self.assertEqual(self.favorites(), [("a-tone", "Renamed", 1)])

    def test_complete_source_loss_keeps_entry_removable(self):
        self.add("b-tone")
        self.db.execute("DELETE FROM root_tracks WHERE track = 'b-tone'")
        self.assertEqual(self.favorites(), [("b-tone", "Beta", 0)])
        self.db.execute("DELETE FROM favorites WHERE track = ?", ("b-tone",))
        self.assertEqual(self.favorites(), [])
        self.assertEqual(self.db.execute("SELECT title FROM tracks WHERE id = 'b-tone'").fetchone(), ("Beta",))


class PlaylistsSqlTest(LibrarySqlFixture):
    def migrate_playlists(self):
        self.db.execute("BEGIN")
        with self.db:
            self.db.execute(statement("CREATE_PLAYLISTS"))
            self.db.execute(statement("CREATE_PLAYLIST_TRACKS"))
            self.db.execute("PRAGMA user_version=3")

    def create_playlist(self, name):
        return self.db.execute("INSERT INTO playlists (name) VALUES (?)", (name,)).lastrowid

    def append_track(self, playlist, track_id):
        self.db.execute(statement("ADD_PLAYLIST_TRACK"), (playlist, track_id))

    def playlists(self, connection=None):
        return (connection or self.db).execute(statement("READ_PLAYLISTS")).fetchall()

    def test_v2_upgrade_preserves_favorites_and_library_memberships(self):
        self.add("a-tone")
        self.migrate_playlists()
        self.assertEqual(self.db.execute("PRAGMA user_version").fetchone(), (3,))
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM root_tracks").fetchone(), (3,))
        self.assertEqual(self.favorites(), [("a-tone", "Alpha", 1)])
        self.assertEqual(self.playlists(), [])
        self.assertEqual(self.db.execute("PRAGMA foreign_key_check").fetchall(), [])

    def test_duplicate_add_is_idempotent_and_preserves_order(self):
        self.migrate_playlists()
        first = self.create_playlist("Evening")
        second = self.create_playlist("Morning")
        self.append_track(first, "b-tone")
        self.append_track(first, "a-tone")
        self.append_track(first, "b-tone")
        self.append_track(second, "b-tone")
        self.append_track(second, "unknown")
        self.assertEqual(self.playlists(), [
            (first, "Evening", "b-tone", "Beta", 1),
            (first, "Evening", "a-tone", "Alpha", 1),
            (second, "Morning", "b-tone", "Beta", 1),
        ])
        self.assertEqual(self.favorites(), [])

    def test_empty_and_unavailable_entries_persist_after_reopen(self):
        self.migrate_playlists()
        first = self.create_playlist("Evening")
        second = self.create_playlist("Empty")
        self.append_track(first, "b-tone")
        self.db.execute("DELETE FROM roots WHERE uri = 'b'")
        self.db.commit()
        with closing(self.connect()) as reopened:
            self.assertEqual(self.playlists(reopened), [
                (first, "Evening", "b-tone", "Beta", 0), (second, "Empty", None, None, 0)
            ])
        self.db.execute("DELETE FROM playlist_tracks WHERE playlist = ? AND track = ?", (first, "b-tone"))
        self.assertEqual(self.playlists()[0], (first, "Evening", None, None, 0))
        self.assertEqual(self.db.execute("SELECT title FROM tracks WHERE id = 'b-tone'").fetchone(), ("Beta",))

    def test_duplicate_playlist_name_cannot_create_an_ambiguous_picker_entry(self):
        self.migrate_playlists()
        self.create_playlist("Evening")
        with self.assertRaises(sqlite3.IntegrityError):
            self.create_playlist("EVENING")


class MetadataMigrationTest(LibrarySqlFixture):
    def test_v5_keeps_index_and_requests_year_refresh(self):
        def execute(name):
            self.db.execute(re.search(rf'\b{name} = "([^"]+)"', SOURCE)[1])

        self.add("a-tone")
        self.db.execute(statement("CREATE_METADATA"))
        execute("ADD_COVER")
        execute("ADD_ART_REVISION")
        self.db.execute("INSERT INTO track_metadata(track,album,stamp) VALUES ('a-tone','Music','10:10')")
        with self.db:
            for name in ("ADD_YEAR", "ADD_NOTES", "REFRESH_TAGS"):
                execute(name)
        self.assertEqual(self.db.execute("SELECT album,year,stamp FROM track_metadata").fetchone(),
                         ("Music", None, None))
        self.assertEqual(self.favorites(), [("a-tone", "Alpha", 1)])
        self.assertEqual(self.db.execute("SELECT notes_uri FROM root_tracks").fetchall(), [(None,)] * 3)
        self.assertEqual(self.db.execute("PRAGMA foreign_key_check").fetchall(), [])

    def test_metadata_migration_preserves_sources_and_saved_items(self):
        self.add("a-tone")
        with self.db:
            self.db.execute(statement("CREATE_PLAYLISTS"))
            self.db.execute(statement("CREATE_PLAYLIST_TRACKS"))
            self.db.execute("INSERT INTO playlists (id,name) VALUES (1,'Evening')")
            self.db.execute(statement("ADD_PLAYLIST_TRACK"), (1, "b-tone"))
            self.db.execute("PRAGMA user_version=3")
        changes = ["CREATE_METADATA", "ADD_COVER", "ADD_ART_REVISION"]
        self.db.execute("BEGIN")
        with self.db:
            for name in changes:
                raw = re.search(rf'\b{name} = "(?!")(.*?)"', SOURCE)
                self.db.execute(raw[1] if raw else statement(name))
            self.db.execute("PRAGMA user_version=4")
        self.assertEqual(self.db.execute("PRAGMA user_version").fetchone(), (4,))
        self.assertEqual(self.db.execute("SELECT cover, art_revision FROM root_tracks").fetchall(),
                         [(None, None)] * 3)
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM track_metadata").fetchone(), (0,))
        self.assertEqual(self.favorites(), [("a-tone", "Alpha", 1)])
        self.assertEqual(self.db.execute(statement("READ_PLAYLISTS")).fetchall(), [(1, "Evening", "b-tone", "Beta", 1)])
        self.assertEqual(self.db.execute("PRAGMA foreign_key_check").fetchall(), [])


if __name__ == "__main__":
    unittest.main()

class ArtworkReindexTest(LibrarySqlFixture):
    def test_only_changed_membership_reloads_cover(self):
        for name in ("ADD_COVER", "ADD_ART_REVISION", "ADD_NOTES"):
            self.db.execute(re.search(rf'\b{name} = "([^"]+)"', SOURCE)[1])
        where = statement("MEMBERSHIP_CHANGED")
        update = f"UPDATE root_tracks SET document=?,cover=?,art_revision=? WHERE {where}"

        def reindex(path, cover, revision):
            return self.db.execute(
                update, (path, cover, revision, "a", "a-tone", path, cover or "", revision, "")
            ).rowcount

        self.assertEqual(reindex("a/alpha", None, "20:100/"), 1)
        self.assertEqual(reindex("a/alpha", None, "20:100/"), 0)
        self.assertEqual(reindex("a/alpha", "a/cover.jpg", "20:100/30:200"), 1)
        self.assertEqual(reindex("a/alpha", "a/cover.jpg", "20:100/30:200"), 0)
        self.assertEqual(reindex("a/alpha", "a/cover.jpg", "20:100/40:210"), 1)
        self.assertEqual(reindex("a/alpha", None, "20:100/"), 1)
        self.assertEqual(self.db.execute(
            "SELECT document FROM root_tracks WHERE root='b' AND track='a-tone'"
        ).fetchone(), ("b/overlap/alpha",))
