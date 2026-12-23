# Release Checklist

## Source

- [ ] Start from a clean `master` synchronized with `origin/master`.
- [ ] Confirm the tested checkpoint and review every change since the previous release.
- [ ] Update `versionName` and `versionCode` in `build.gradle`.
- [ ] Add exactly one matching entry to `metadata/versions.json`.
- [ ] Add Russian and English changelogs when the version should appear in the in-app changelog.
- [ ] Update README and other version-specific documentation.
- [ ] Validate all JSON files and run `git diff --check`.
- [ ] Scan tracked files for personal paths, usernames, IP addresses, tokens, and credentials.

## Build And Test

- [ ] Build the all-ABI GitHub APK from the exact checked master commit in a protected stable candidate run. For a GitHub-only release, set `include_fdroid_splits=false`. Build the three single-ABI F-Droid reference APKs when performing the separate F-Droid release workflow.
- [ ] Confirm that both the protected candidate workflow and the F-Droid recipe use JDK 21.
- [ ] Complete [TESTING.md](TESTING.md), including posting, attachments, media, rotation, and updates.
- [ ] Confirm package `io.dashchan2`, expected version, API 30 minimum, all three ABIs in the GitHub candidate,
  and exactly one expected ABI in every F-Droid candidate.
- [ ] Compare APK permissions with the previous stable release.
- [ ] Verify all signing certificates against [SIGNING.md](SIGNING.md).
- [ ] Scan all APKs for local paths, credentials, keystores, private keys, and unexpected signing files.
- [ ] For an F-Droid release, rebuild all F-Droid variants with fdroidserver and verify them against the signed reference APKs. A stable GitHub-only release leaves the existing F-Droid reference release unchanged.
- [ ] Record byte length and SHA-256 for all candidates.

## GitHub Release

- [ ] Agree on Russian and English release notes.
- [ ] Starting with 3.2.16, create the stable release tag from `VERSION`, for example `3.2.16`; historical
  `VERSION-CODE` tags remain unchanged.
- [ ] Upload the signed all-ABI GitHub APK to the stable release. For a separate F-Droid delivery, publish the three signed ABI-specific reference APKs under the dedicated reference pre-release.
- [ ] Do not upload unsigned APKs, diagnostic reports, local properties, or signing material.
- [ ] Download every published APK and compare its SHA-256 with the protected-workflow candidate.
- [ ] Verify Cyrillic release notes are not corrupted.

## Update Metadata

- [ ] Update the stable `update/data.json` only after the release asset is available.
- [ ] Point `update/data.json` only to the normal GitHub APK and set its exact version, code, byte length, SHA-256, URL, and certificate fingerprint.
- [ ] Preserve compatibility entries unless their removal is intentional.
- [ ] Open and merge a separate manifest pull request after CI passes.
- [ ] Read the published manifest from GitHub and confirm that the app discovers the update.

The beta update channel is discontinued. Keep `ALLOW_BETA_UPDATE_CHANNEL` disabled and all beta metadata and
release URLs empty in every distribution flavor.
