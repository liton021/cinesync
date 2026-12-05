# Build and release setup

## Build system

**Every build runs on GitHub Actions**, not the local sandbox. The workflow uses
GitHub-hosted Ubuntu runners with the Android SDK installed by
`android-actions/setup-android` and JDK 17.

## Continuous integration

`.github/workflows/build.yml` runs for pushes to `main`, pull requests, and manual
workflow dispatch. It runs the unit tests and assembles the debug APKs, then
uploads them as the `cinesync-debug` artifact.

## Release

### Create a release

From the repository root:

```bash
git tag v0.1.0
git push origin v0.1.0
```

The Release workflow builds the release APK set and attaches all artifacts to a
GitHub Release.

### Outputs

Gradle's ABI split configuration publishes four APKs:

| File | Choose it when |
|---|---|
| `cinesync-arm64-v8a.apk` | Most modern Android phones (recommended) |
| `cinesync-armeabi-v7a.apk` | Older 32-bit ARM devices |
| `cinesync-x86_64.apk` | x86_64 emulators or devices |
| `cinesync-universal.apk` | You don't know the device ABI; larger download |

Use the same ABI variant on both phones for consistency. The app is ordinary
Kotlin/Compose, which compiles to DEX bytecode and is not tied to CPU ABI. At the
current dependency set, the ABI APK sizes may be very similar: splits only save
space when the app or its native dependencies contain ABI-specific libraries.

**Expected outcome:** as the codebase grows, each split APK excludes native
libraries for other architectures. The universal APK always includes all ABIs.

## Signing and updates

The initial workflow signs with Gradle's debug signing config so the APK can be
installed for personal testing. This is intentionally not a store-grade release
key. Anyone with a copy of the public repo could produce a debug-signed APK, so
it is not suitable for a public distribution channel.

Before sharing releases widely, create a private release keystore, then configure
GitHub repository secrets (`CINESYNC_KEYSTORE_BASE64`, `CINESYNC_KEY_ALIAS`,
`CINESYNC_KEY_PASSWORD`, `CINESYNC_STORE_PASSWORD`) and wire them into the
release workflow. Keep a safe offline backup of the keystore and passwords.
Without the same release key, Android will refuse to update an installed build.

## Install an APK

1. Download the matching APK from the private GitHub Release page.
2. Transfer it to the Android phone.
3. Open it; if Android asks, allow installs from that file manager/browser.
4. Install. On a later release, download the same ABI variant to update.

## Private repo behavior

The repo is private. GitHub Release assets require GitHub authentication for
this account. The links I provide in chat are direct asset links, but you need to
be signed in to GitHub as a collaborator to download them.
