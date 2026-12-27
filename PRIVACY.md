# Privacy and permissions

PMusic works offline. It has no internet permission, account, analytics or remote artwork service. Scanning folders, reading tags and playing music happen on the device.

## What PMusic can read

Android’s folder picker lets you grant continuing read access to a folder and its subfolders. PMusic accepts the system’s local external storage provider, including removable storage it exposes. It reads audio, tags, artwork and album notes. It requests neither device-wide media access nor write access.

**Remove folder** drops the selection and releases its grant. Another selected folder may still cover some of the same files. Removing a folder, favorite or playlist entry leaves the underlying music untouched.

## What stays on the device

PMusic stores folder references, a library index, track metadata, favorites and playlists in a private database. Preferences include appearance, equalizer settings and the cover art switch. Track information can remain after a folder is removed so saved entries can be identified and reconnected.

The app disables Android backup and excludes its data from cloud backup and device transfer in its [extraction rules](app/src/main/res/xml/data_extraction_rules.xml). It has no built-in export. Clearing app data or uninstalling deletes the local library and saved lists.

## What Android can show

PMusic shares track information and playback state with Android’s media controls and trusted media controllers. Titles and artists may appear on the lock screen. Sharing cover art is off by default. Change it in **Settings → Playback**.

| Packaged permission | Purpose |
| --- | --- |
| `android.permission.FOREGROUND_SERVICE` | Keep playback running when you leave the app. |
| `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Identify the foreground service as media playback. |
| `io.github.jnesew.pmusic.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | AndroidX adds this signature-level permission to restrict internal broadcasts. |

The [source manifest](app/src/main/AndroidManifest.xml) exports the launcher and playback service. Only PMusic can submit a new queue. The service resolves track IDs against the local library.
