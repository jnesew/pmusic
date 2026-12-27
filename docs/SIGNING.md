# PMusic release signing

Gradle builds unsigned APKs. The [release helper](RELEASING.md) signs a verified build using a PMusic base key and two hybrid signers. The verification probe checks the base signer on API 28 and 36 and the hybrid signature on API 37. The [policy](../tools/signing/policy.json) starts with empty public certificate fingerprints. Signed operations stop until all three have been reviewed.

## Test the host tools

Use Build Tools 37.0.0 and a JDK 17 build with ML-DSA-65 support. Set `JAVA_HOME` and put its `bin` first on your path. Install the [pinned comparison tools](../scripts/release-tools.requirements.txt) in a Python environment outside the checkout if needed.

```sh
python3 -m pip install --require-hashes --only-binary=:all: -r scripts/release-tools.requirements.txt
python3 scripts/compare_apk_signatures.py --check
CHECK_SIGNATURE_COPY=1 python3 -B -m unittest discover -s tools/signing -v
```

This test generates temporary keys and signs a code-free fixture. The [release tooling notice](../scripts/NOTICE.md) covers the adapted scripts and probes.

## Establish the first signing identity

Keep all keystores, passwords, lineages and recovery copies outside the repository. Use separate passwords and enter them only at interactive prompts. Back up the signing material before distribution. Never use development or fixture keys for a public build.

Select a dedicated base keystore and alias for PMusic. Export `RELEASE_KEYSTORE` as its absolute file path, `RELEASE_KEY_ALIAS` as its alias and `HYBRID_DIR` as a new absolute directory outside the checkout. The following Bash example assumes the base key already exists. Run it only once for a new identity.

```bash
set -eu
umask 077
signer="$ANDROID_HOME/build-tools/37.0.0/apksigner"
keytool -list -v -keystore "$RELEASE_KEYSTORE" -alias "$RELEASE_KEY_ALIAS"
mkdir "$HYBRID_DIR"
keytool -genkeypair -storetype PKCS12 -keystore "$HYBRID_DIR/classical.p12" \
  -alias pmusic-classical -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=PMusic Classical"
keytool -genkeypair -storetype PKCS12 -keystore "$HYBRID_DIR/pqc.p12" \
  -alias pmusic-pqc -keyalg ML-DSA-65 -sigalg ML-DSA-65 -validity 36500 -dname "CN=PMusic PQC"
for role in classical pqc; do
  keytool -list -v -keystore "$HYBRID_DIR/$role.p12" -alias "pmusic-$role"
  "$signer" rotate --out "$HYBRID_DIR/$role.lineage" \
    --old-signer --ks "$RELEASE_KEYSTORE" --ks-key-alias "$RELEASE_KEY_ALIAS" --set-rollback false \
    --new-signer --ks "$HYBRID_DIR/$role.p12" --ks-key-alias "pmusic-$role"
done
```

The example matches `remove_rollback_from_code` set to `1`. Both lineages must allow installed data access and have rollback disabled from the first release. Review that choice before provisioning. Changing the policy later requires reviewing existing users’ update paths.

Independently verify the three certificate SHA-256 fingerprints against the provisioning record. Put only those public values in `base`, `classical` and `pqc` in the policy, in lowercase hex without separators. Commit the reviewed policy. Never take the trusted values from an unverified candidate.

## Configure a workstation

Run `scripts/prepare-obtainium-release.sh --setup`. It verifies both lineages, checks the keys against the public fingerprints and saves only paths and the base alias in ignored `signing/release.local.json`. Environment values override saved settings. For multiple keys per hybrid store, export `HYBRID_ALIAS_PREFIX` on each run to select the corresponding `-classical` and `-pqc` aliases.

During signing, enter the base password for signer #1, then the classical and PQC passwords at their respective prompts. To verify an existing signed APK using the public policy alone, run the following command with the actual APK path.

```sh
python3 -B tools/signing/hybrid.py verify path/to/PMusic-vX.Y.Z.apk
```
