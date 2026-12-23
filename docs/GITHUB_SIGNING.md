# GitHub Actions Signing

The `Android Signed Candidate` workflow runs on JDK 21 and creates one temporary signed all-ABI APK for the normal GitHub
distribution. For a separate F-Droid reference release, set `include_fdroid_splits=true` to additionally build
three single-ABI APKs for `armeabi-v7a`, `arm64-v8a`, and `x86`, including the verified source-built translator. It does not create a tag,
GitHub Release, or update manifest entry.

## Security model

- The workflow is manual and runs only from protected `master`.
- Signing secrets are provided by the protected `release-signing` GitHub Environment.
- Gradle builds the unsigned APK without access to signing secrets.
- The keystore exists only in the runner temporary directory during the signing step.
- The artifact contains only the requested signed APKs and `SHA256SUMS.txt`.
- All candidates must use the established public certificate fingerprint from [SIGNING.md](SIGNING.md).
- APK signing uses `apksigner` from Android Build Tools 34.0.0 so F-Droid can copy and verify the upstream
  developer signature during a reproducible-build check.

Anyone who can modify a workflow on `master` could attempt to access Environment secrets. Protect `master`, require CI and pull-request review, disable force pushes, and restrict the Environment to `master` before adding the keystore.

## Environment setup

Create a GitHub Environment named:

```text
release-signing
```

Restrict its deployment branches to `master`. Add a required reviewer when a second trusted maintainer is available. The workflow does not create a deployment record, but Environment branch restrictions and reviewer gates still apply.

Add these Environment secrets through the GitHub settings interface:

```text
ANDROID_KEYSTORE_BASE64
ANDROID_KEYSTORE_PASSWORD
ANDROID_KEY_ALIAS
ANDROID_KEY_PASSWORD
```

Do not put their values in a commit, issue, pull request, workflow input, Actions variable, log, or chat message.

Before uploading the keystore, keep at least two offline backups and verify locally that its SHA-256 certificate fingerprint matches the fingerprint documented in [SIGNING.md](SIGNING.md).

## Encoding the keystore on Windows

Use a local PowerShell session. Replace the placeholder with the actual keystore path, but do not save the resulting Base64 text to the repository:

```powershell
$keystorePath = '<path-to-release-keystore>'
$keystoreBase64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($keystorePath))
$keystoreBase64.Length
if ($keystoreBase64.Length -gt 49152) { throw 'Base64 keystore exceeds the 48 KB GitHub Secret limit' }
$keystoreBase64 | Set-Clipboard
```

Paste the clipboard contents directly into `ANDROID_KEYSTORE_BASE64`, save the secret, and clear the clipboard:

```powershell
Set-Clipboard -Value ''
Remove-Variable keystoreBase64, keystorePath
```

GitHub limits an individual secret to 48 KB. If the Base64 value does not fit, stop and redesign the storage method; never commit the keystore, an encrypted keystore, or a populated signing-properties file without a separate security review.

## Manual run

After the workflow has been reviewed and merged into protected `master`:

1. Open `Actions` and select `Android Signed Candidate`.
2. Select `Run workflow` on `master`.
3. Select `stable`, enter the exact confirmation text `SIGN CANDIDATE` and leave `include_fdroid_splits` off for GitHub-only releases. Select it for a separately planned F-Droid reference release.
4. Approve the `release-signing` Environment if a reviewer gate is configured.
5. Wait for every verification step to pass.

The workflow checks alignment, APK Signature Scheme v3, certificate continuity, application ID, version fields,
the ABI version-code scheme, all three ABIs in the GitHub APK, and exactly one expected ABI in each F-Droid APK when requested.

## Candidate audit

Download the temporary artifact and independently verify it before testing:

```sh
version=3.2.108
code=11880
sha256sum -c SHA256SUMS.txt
apksigner verify --verbose --print-certs "Slooop-$version-$code-ffmpeg8-all-abi-signed.apk"
# For an explicit F-Droid reference run only:
apksigner verify --verbose --print-certs "Slooop-$version-$((code + 1))-fdroid-ffmpeg8-armeabi-v7a-signed.apk"
apksigner verify --verbose --print-certs "Slooop-$version-$((code + 2))-fdroid-ffmpeg8-arm64-v8a-signed.apk"
apksigner verify --verbose --print-certs "Slooop-$version-$((code + 3))-fdroid-ffmpeg8-x86-signed.apk"
zipalign -c -P 16 -v 4 "Slooop-$version-$code-ffmpeg8-all-abi-signed.apk"
```

Confirm that all certificates match [SIGNING.md](SIGNING.md). Install the universal candidate over the latest
public Slooop without uninstalling it and verify that application data remains intact. For a F-Droid reference run, test the F-Droid APK that matches the phone architecture. The normal GitHub APK is the application release candidate. The three F-Droid
APKs are upstream reference binaries for separate `fdroidserver` rebuilds and reproducibility checks.

Passing this workflow does not authorize public distribution. Publishing still requires the explicit release process defined in `CODEX.md`.
