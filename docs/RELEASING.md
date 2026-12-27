# Prepare a PMusic release

Run [the Obtainium helper](../scripts/prepare-obtainium-release.sh) from the repository root. It prepares files locally. You retain control of commits, tags, pushes and publication. Run `scripts/prepare-obtainium-release.sh --help` for all modes.

## First run

Complete the [build checks](BUILDING.md) to populate Gradle’s cache. The helper also needs Bash, Git, tar, Python 3.11+ and Build Tools 37.0.0 alongside 36.0.0. Start with a clean, committed checkout. Keep release output in ignored `dist/`.

```sh
scripts/prepare-obtainium-release.sh --development --check
scripts/prepare-obtainium-release.sh --development
```

These commands work offline without signing keys or a GitHub repository. Add `--check` to a preparation mode to run preflight without building or signing. Signed preflight can check key access or verify an existing APK.

Each full run builds two fresh Git archives of the same commit offline with strict dependency verification. It compares unsigned APKs byte for byte, runs release lint, JVM, SQLite and helper tests, checks the merged manifest and inspects the APK’s identity, SDK levels, permissions and alignment. Signed runs also verify the certificates and require exact reconstruction using the APK signatures and independent build.

## Choose a version

The [app module](../app/build.gradle.kts) reserves **0.1.0, code 1** for the first distribution. Confirm the assignment against any builds already shared under `io.github.jnesew.pmusic`, including private previews. Local rebuilds consume no codes.

Use one three-part version per cycle. Choose a patch for compatible fixes, a minor release for compatible features and a major release for breaking changes such as dropping Android support or requiring a data reset. Give each changed APK distributed to testers or users a higher Android code.

After the first publication, start a new cycle from clean source with one explicit bump, for example `scripts/prepare-obtainium-release.sh --bump minor`. It compares local and published versions numerically, advances the highest code and drafts the following files. Normal builds leave source versions alone.

| File | Review |
| --- | --- |
| [app/build.gradle.kts](../app/build.gradle.kts) | Confirm application ID, version name and code. |
| [CHANGELOG.md](../CHANGELOG.md) | Cover user changes, migrations, compatibility and tooling. Replace `(unreleased)` with `— YYYY-MM-DD` using the intended release date before public staging. |
| `docs/RELEASE-NOTES-X.Y.Z.md` | Start with `# PMusic X.Y.Z`. Lead with what listeners will notice and any required action. |
| `fastlane/metadata/android/en-US/changelogs/CODE.txt` | Give the main highlights in 1–500 characters. |

Review the entire cycle, replace all draft prompts and preserve earlier entries. Commit the reviewed files. Date the changelog before making a candidate you intend to promote. Changing a date changes the source tree.

## Sign and test

Complete [signing setup](SIGNING.md) first. Use `--first-release` only when there is no previous distribution. A first candidate can be built with no remotes. With a remote configured, use a GitHub `origin` and authenticated `gh` with `api --paginate --slurp`.

```sh
scripts/prepare-obtainium-release.sh --candidate --first-release --check
scripts/prepare-obtainium-release.sh --candidate --first-release
```

For later releases, omit `--first-release`. History checks include GitHub prereleases and skip drafts. The helper expects one APK per release and checks the GitHub digest, package, tag, version code and signing identity. It caches downloaded APKs in `dist/release-cache/`. Account separately for versions and codes distributed outside GitHub.

Run the [device checks](BUILDING.md#what-to-verify) on the candidate. Keep the approved APK, hash, source revision and results together. A successful build alone does not establish device acceptance.

## Stage for Obtainium

Merge the reviewed source into the default branch on `origin`. Check out that commit and ensure the exact tag `vX.Y.Z` points to it locally and on GitHub. Then prepare the first public bundle.

```sh
scripts/prepare-obtainium-release.sh --prerelease --first-release --check
scripts/prepare-obtainium-release.sh --prerelease --first-release
```

The default channel is a GitHub prerelease. Use `--stable` explicitly to stage a new stable release. A matching candidate is reused when the source tree matches. Without a saved APK, the helper prompts for signing and the new artifact needs device testing.

| Directory under `dist/` | APK |
| --- | --- |
| `development-vX.Y.Z-<short-commit>/` | `PMusic-vX.Y.Z-development-unsigned.apk` |
| `candidate-vX.Y.Z/` | `PMusic-vX.Y.Z.apk` |
| `obtainium-vX.Y.Z/` | `PMusic-vX.Y.Z.apk` |

Every bundle includes the APK, its `.apk.sha256`, `release-notes.md` and `release.json` with the commit, toolchain, checks and hashes. Verify the checksum inside the bundle with `sha256sum -c *.apk.sha256`. The helper refuses conflicting outputs. Archive obsolete bundles outside `dist/` before retrying. After interruption, confirm no preparation is running before clearing a stale `dist/.release-preparation.lock`.

Only the Obtainium bundle is intended for publication. Review the printed `gh release create` command, assets and test record before running it manually. After publishing, verify the downloaded APK against the approved hash and record the actual date. To promote an unchanged prerelease, edit its GitHub status and preserve the tag, code and exact APK. Changed content needs a fresh version, code and tag.
