# PMusic agent guidance

## PlainApps handbook

Before editing, read the [PlainApps handbook](https://github.com/jnesew/plainapps_meta)
README and the relevant guide. Look for a sibling checkout at `../PApps_Meta/`
or `../plainapps_meta/` first, then use the public links in
[Contributing](CONTRIBUTING.md#plainapps-guidance). If neither source is
accessible, mention the gap and continue with this repository's instructions.

- UI and features — `docs/development.md`. Check for duplicate feedback during design, implementation and review.
- SDK, permissions and networking — `docs/android.md`.
- Version updates — `docs/releases.md`. Check release notes, changelog and listing consistency.
- Cross-app decisions — `docs/projects.md`.

These paths are relative to the handbook root. This repository's requirements
take precedence over shared defaults. Flag conflicts for review.

## Working on PMusic

Read [Contributing](CONTRIBUTING.md) and [Privacy and permissions](PRIVACY.md).
Keep library access read-only and limited to selected local folders.
Preserve favorites and playlists when a folder becomes unavailable.
Keep playback and queue changes independent of library edits.

Use [Build and test](docs/BUILDING.md) for code changes. Check links and
the diff for documentation edits. Report what ran and any gaps.
Follow [Release preparation](docs/RELEASING.md) for version updates.
