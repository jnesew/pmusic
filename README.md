# PMusic

PMusic is an offline music player for **Android 9 and newer**. Choose local folders, play albums in track order and save favorites or playlists. PMusic needs no account or internet access and leaves your music files untouched.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-player.png" width="24%" alt="Player with a shortcut to the equalizer">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02-album.png" width="24%" alt="Goldberg Variations with numbered tracks and a playback indicator">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-tracks.png" width="24%" alt="Tracks and favorites in light mode">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-equalizer.png" width="24%" alt="Five-band equalizer">
</p>

## Install

PMusic is in development. There is no public APK yet. To try it locally, [build and sign a test APK](docs/BUILDING.md).

If you used the early `org.pmusic.local` build, the new app ID `io.github.jnesew.pmusic` installs alongside it. Keep the old app if you need its saved lists. They do not transfer automatically.

## Start listening

1. Open **Settings → Music library → Add folder** and choose a folder on your device. Repeat for other folders.
2. Open **Albums** and select **Play album** or **Shuffle**. You can also start with any song in **Tracks**.
3. Tap the heart beside a track to save it to **Playlists → Favorites**. The song keeps playing and the queue stays in order.
4. Tap the mini-player to see the queue or open the five-band equalizer.

See the [user guide](docs/USAGE.md) for missing tracks, folder access, artwork and album notes. [Privacy and permissions](PRIVACY.md) explains what stays on the device and what appears in Android media controls.

## Project

[Build and test](docs/BUILDING.md) · [Release preparation](docs/RELEASING.md) · [Changelog](CHANGELOG.md) ·
[Contributing](CONTRIBUTING.md) · [PlainApps handbook](https://github.com/jnesew/plainapps_meta)

The screenshots use a silent demo library with [public-domain artwork](docs/screenshots/README.md) from The Metropolitan Museum of Art.

## License

PMusic’s original code and documentation are available under the [MIT License](LICENSE). The release tools include [work from PAudioBooks](scripts/NOTICE.md). The Gradle wrapper uses the [Apache License 2.0](LICENSES/Apache-2.0.txt). Third-party libraries and artwork retain their own licenses.
