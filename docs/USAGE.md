# Listening with PMusic

## Choose music folders

Open **Settings → Music library → Add folder**. Use Android’s picker to grant access to one local folder at a time. PMusic includes subfolders. If two selections overlap, the same document appears once. Cloud providers are unsupported.

PMusic checks for changes when you return to the app. You can browse the previous index while the scan runs. Android’s decoders determine which files play on your device.

| What you see | What to try |
| --- | --- |
| **Scan incomplete** | Check that the storage is connected. Open the folder’s ⋮ menu and choose **Retry scan**. If the folder is very large, try smaller subfolders. |
| **Grant unavailable** | Reconnect the storage and use **Add folder** to choose the same folder again. |
| **Unavailable** in a saved list | Restore access to the original document. A moved or renamed file may have a new identity. Use **Remove** to forget the unavailable entry in that list. |
| A song appears in Tracks but not Albums | Check the album title tag. For a compilation, give the tracks the same album artist. |

To stop using a folder, choose **⋮ → Remove folder** beside it in Settings. Music files stay where they are. Tracks accessible through another selected folder remain playable.

## Playback and playlists

Tap a track to play it and the following available tracks in that list. **Play album** follows disc number, track number and title. **Shuffle** mixes the album before playback. Each selection replaces the queue with up to 200 tracks. Tap the mini-player and open **Queue** to see what’s next.

- Tap a heart to add or remove a favorite.
- Tap the list-plus button in Tracks or **Add to playlist** in Player. Choose an existing playlist or **New playlist**. Adding the same track twice leaves one entry.
- Edits to saved lists leave playback and the current queue alone. The queue belongs to the running playback session. Use a playlist for music you want to keep together.

PMusic has no playlist export or cloud sync. Clearing app data or uninstalling removes your lists and settings.

## Artwork and album notes

PMusic looks for embedded art first. For folder art, put a small `cover.jpg` beside the tracks. It also recognizes the names `folder`, `front` and `album` and the extensions JPG, JPEG, PNG and WebP. Use images up to 2 MiB and 16 million pixels.

For [expandable notes](../fastlane/metadata/android/en-US/images/phoneScreenshots/05-notes.png), put a UTF-8 `album.txt` of up to 16 KiB in the album folder. Without usable text, PMusic checks the first track’s FLAC comments or ID3 user text for `ALBUMDESCRIPTION` or `ALBUM DESCRIPTION`. Ordinary track comments are ignored.

## Appearance and sound

Under **Settings → Appearance**, follow the system theme or choose Light or Dark. High contrast works with either theme. Under **Playback**, you can show cover art on the lock screen and in Android media controls. This starts off.

Open **Equalizer** from Player or **Settings → Playback**. Enable it to adjust five frequency bands. Turn it off to hear the original sound without losing your settings.
