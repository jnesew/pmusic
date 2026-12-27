# Contributing to PMusic

Keep playback offline and limit library access to selected folders.
Adding a favorite or editing a playlist should leave the queue and original
files alone. See [Privacy and permissions](PRIVACY.md).

## PlainApps guidance

Start with the [PlainApps principles](https://github.com/jnesew/plainapps_meta#principles).
Follow this app's requirements where they differ from the shared defaults.

- [Development](https://github.com/jnesew/plainapps_meta/blob/main/docs/development.md) covers UI feedback, dependencies and testing.
- [Android support and access](https://github.com/jnesew/plainapps_meta/blob/main/docs/android.md) covers compatibility, permissions and networking.
- [Versioning and releases](https://github.com/jnesew/plainapps_meta/blob/main/docs/releases.md) covers version numbers, release notes and changelogs.
- [Project register](https://github.com/jnesew/plainapps_meta/blob/main/docs/projects.md) lists app-specific settings and planned changes.

## Before submitting

Follow [Build and test](docs/BUILDING.md). For library changes, check
what happens when a folder becomes unavailable and is reconnected.
Use sample tracks you can share. Keep private audio, paths and signing keys
out of reports and test fixtures.

Keep the change focused. Describe the effect on users, any new permissions
or dependencies, and what you tested. For documentation edits, check the
links and review the diff. Agent instructions are in [AGENTS.md](AGENTS.md).
