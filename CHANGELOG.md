# PMusic changelog

## 0.1.0 (unreleased)

- Play music from selected local folders on Android 9 and newer. PMusic shows the saved library while it checks for changes and lists a track only once when folders overlap.
- Browse albums by title and artist, with disc and track ordering, local artwork and expandable album notes. Tracks without an album tag remain in Tracks.
- Save Favorites and custom playlists independently of the current queue. Saved tracks remain listed when their folder becomes unavailable.
- Use Android media controls, opt in to lock-screen artwork and adjust a five-band equalizer. A queue holds up to 200 tracks.
- Set the application ID to `io.github.jnesew.pmusic` for the first distribution. Earlier development installs under `org.pmusic.local` keep separate data.
- Add a [release helper](docs/RELEASING.md) that compares independent builds and stages a signed APK with checksums.
