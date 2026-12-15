# Build and release setup

## Build system

**Every build runs on GitHub Actions**, not the local sandbox. The workflow uses
GitHub-hosted Ubuntu runners with the preinstalled Android SDK and Temurin JDK 17.
Do not add `android-actions/setup-android`: its `tools` package no longer exists
and the action fails before the build starts.

## Continuous integration

`.github/workflows/build.yml` runs for pushes to `main`, pull requests, and manual
workflow dispatch. It runs the unit tests and builds **CineSync Preview** with
release code and resource shrinking. The preview uses a debug signing key and
its own application ID, so it can be installed alongside the public release.

Download one standalone APK per phone from the run's artifacts. Choose
`app-arm64-v8a-preview.apk` for most phones, `app-armeabi-v7a-preview.apk` for
32-bit ARM devices, or `app-x86_64-preview.apk` for x86_64 emulators.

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

Choose the appropriate ABI for each phone. Both phones can use different ABIs
of the same version. Splitting removes other architectures' native libraries.
Most of CineSync's Kotlin and Compose code is shared across architectures.

## Relay (Firebase Realtime Database)

CineSync uses the Realtime Database REST and event-stream APIs. The app config
only needs the project ID and database URL; the Firebase Web API key is not used
for room reads or writes.

1. Create a Firebase project and a Realtime Database in the Firebase console.
2. Copy the database URL shown for the created instance.
3. Set `app/src/main/assets/firebase-config.json` using
   `firebase-config.example.json` as a template.
4. For controlled testing, rules can allow access to room nodes:

   ```json
   {
     "rules": {
       "rooms": {
         "$code": {
           ".read": true,
           ".write": true
         }
       }
     }
   }
   ```

   These rules are **not appropriate for an unrestricted public service**. Any
   person who can guess or learn a room code can read and write that room, and
   unauthenticated clients can create arbitrary room data. Enable Firebase
   Authentication and restrict rules before using this for public rooms.

5. Rebuild and install the same ABI variant on both phones. The config asset must
   be present at build time.

The app stores chat and playback protocol messages under each room. There is no
automatic cleanup yet. The UI loads recent chat from the last 50 database entries.

## Signing and updates

Releases are signed with a stable key held only in GitHub Actions secrets. The
release workflow requires `CINESYNC_KEYSTORE_BASE64`, `CINESYNC_STORE_PASSWORD`,
`CINESYNC_KEY_ALIAS` and `CINESYNC_KEY_PASSWORD`. The key file and passwords must
never be committed. Keep a separate offline backup of the keystore; losing it
prevents in-place updates for all installed release builds.

- The `debug` build type keeps `applicationIdSuffix = ".debug"`, so debug APKs
  remain separate from release installs.
- Builds up to `v0.2.9` used throwaway CI debug keys. Moving to `v0.3.0` required
  a one-time uninstall. v0.3.0 onward uses the stable secret-backed key.
- Application id is `com.liton.cinesync` and must remain identical for updates.

## Install an APK

1. Download the matching APK from the [latest CineSync release](https://github.com/liton021/cinesync/releases/latest).
2. Transfer it to the Android phone.
3. Open it; if Android asks, allow installs from that file manager/browser.
4. Install. On a later release, download the same ABI variant to update, or use
   **Settings → Updates** inside the app.

## Public repository readiness

In-app update checks and release downloads work without a token after the
repository is public. Releases use signing secrets configured in GitHub Actions.
Do not add the signing key/passwords back to the source tree.
