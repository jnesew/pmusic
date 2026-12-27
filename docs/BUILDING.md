# Build and test PMusic

Use JDK 17, Android SDK Platform 37.0, Build Tools 36.0.0 and the checked-in Gradle wrapper. Set `JAVA_HOME` and `ANDROID_HOME` and put the JDK’s `bin` on your path. PMusic targets API 36 and runs on API 28 and newer. The host tests use Python 3.11 or newer.

## Build from the repository root

```sh
./gradlew --dependency-verification strict :app:assembleDebug :app:assembleRelease \
  :app:testDebugUnitTest :app:lintDebug :app:lintRelease
python3 -B -m unittest discover -s app/src/test/python -v
python3 -B -m unittest discover -s scripts/tests -v
```

The first build needs access to Gradle and the locked dependencies. Once cached, add `--offline` to the Gradle command. Review any changes to the lockfiles and [verification metadata](../gradle/verification-metadata.xml) before accepting new dependencies.

## Install a test copy

Both variants are unsigned. On a disposable test device, use a separate test key for local builds. For example, in Bash, create a temporary test directory and enter a test password at the prompts.

```bash
set -eu
test_dir=$(mktemp -d)
tools="$ANDROID_HOME/build-tools/36.0.0"
keytool -genkeypair -storetype PKCS12 -keystore "$test_dir/debug.p12" \
  -alias debug -keyalg RSA -keysize 2048 -validity 30 -dname "CN=PMusic Local Test"
"$tools/apksigner" sign --ks "$test_dir/debug.p12" --ks-key-alias debug \
  --out "$test_dir/PMusic-test.apk" app/build/outputs/apk/debug/app-debug-unsigned.apk
"$tools/apksigner" verify "$test_dir/PMusic-test.apk"
```

Open the signed test APK on the test device and follow the installer prompts. Both variants use `io.github.jnesew.pmusic`. Keep using the same test key for upgrade tests. A different signer can require uninstalling the previous build, which erases its lists and settings. Keep test keys and output outside the checkout.

## What to verify

The JVM tests cover album grouping, metadata, display names and equalizer behavior. Python tests run SQLite migration and membership queries against local fixtures. The helper tests cover release metadata, history and bundle handling. See [signing](SIGNING.md) for the disposable signing test.

Before distributing a build, check a clean install on Android 9 and a recent Android version. Include a same-signer upgrade when a previous version exists. Record the APK checksum, devices, Android versions, results and any gaps separately.

- In airplane mode, add two folders through the picker. Check cancellation, overlapping selections, retry and re-opening after access changes.
- Start an album, favorite a track, then advance. Confirm the next track stays in order. Restart PMusic and check Favorites and a custom playlist.
- Remove one folder and check that original files remain intact. Re-add the folder and check saved entries. On upgrade, verify grants, playlists, favorites and settings.
- Check large text, TalkBack, rotation, both themes and lock-screen artwork with the option off and on.
- Use a physical device for audible equalizer changes, headphones, route changes, interruptions and screen-off playback.

## Implementation map

[Library](../app/src/main/java/org/pmusic/local/Library.kt) separates document identity from folder membership. A lost grant can hide a track without deleting a saved reference. Preserve these relationships in SQLite migrations.

[PlaybackService](../app/src/main/java/org/pmusic/local/PlaybackService.kt) owns the active Media3 queue. [MainActivity](../app/src/main/java/org/pmusic/local/MainActivity.kt) supplies a snapshot of track IDs. The service resolves them through the current grants. Library refreshes and edits to saved lists should leave that queue alone.

The Kotlin namespace is `org.pmusic.local`. The [application ID](../app/build.gradle.kts) controls installation and updates.
