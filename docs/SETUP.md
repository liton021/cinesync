# Build and release setup

## Build system

**Every build runs on GitHub Actions**, not the local sandbox. The workflow uses
GitHub-hosted Ubuntu runners with the preinstalled Android SDK and Temurin JDK 17.
Do not add `android-actions/setup-android`: its `tools` package no longer exists
and the action fails before the build starts.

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

## Relay (Firebase Realtime Database)

Cross-device play needs a relay both phones can reach. Cinesync uses a Firebase
Realtime Database over its REST + event-stream API, so there is no Firebase SDK
and no `google-services.json` to wire in.

1. Create a project in the [Firebase console](https://console.firebase.google.com/).
2. **Build → Realtime Database → Create database.** Pick a region and start in
   locked mode; you will set rules in step 5.
3. Copy the database URL (`https://<project>-default-rtdb.<region>.firebasedatabase.app`
   or the legacy `...firebaseio.com` form).
4. **Project settings → General → Your apps → Web app** (create one if needed) and
   copy the `apiKey`.
5. Write `app/src/main/assets/firebase-config.json` (template:
   `firebase-config.example.json`):

   ```json
   {
     "databaseUrl": "https://your-project-default-rtdb.firebaseio.com",
     "apiKey": "AIzaSy..."
   }
   ```

6. Set rules that let a room code work while keeping the database closed:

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

   This is deliberately permissive: **the 6-character room code is the only thing
   keeping a room private**, and anyone who knows it can read and write that room.
   Tighten this (Firebase Auth, per-room tokens, rate limits) before using the app
   for anything sensitive.

7. Rebuild and install the same ABI variant on both phones. The file is an asset,
   so it must be present at build time; the app reads it at launch.
8. Verify: create a room on one phone, join the code on the other, send a chat
   message, then press play on either phone.

Without the file the app still builds and runs, but rooms stay device-local and the
UI says so once per launch.

## Signing and updates

Releases are signed with a single committed key, `keystore/cinesync-release.jks`
(alias `cinesync`, password `REDACTED`). That is what makes an in-place update
possible: Android only accepts a new APK over an older one when both are signed
with the same key.

Keep the keystore in the repo and keep a backup. If the key is ever lost, every
future build becomes a different app and needs a manual uninstall first. The repo
is private and personal, which is why the key and its password live alongside the
code; do not copy this pattern to a public repository — put the keystore in
repository secrets and inject it in CI instead.

Notes:

- The `debug` build type keeps `applicationIdSuffix = ".debug"`, so a debug APK is
  a separate app from the release build and never collides with it.
- Builds up to `v0.2.9` were signed with a throwaway debug key generated per CI
  run. Installing `v0.3.0` over one of those needs one uninstall; after that,
  updates install over each other.
- Application id is `com.liton.cinesync` and must stay identical for every
  release, otherwise Android treats the build as a different app.

## Install an APK

1. Download the matching APK from the private GitHub Release page.
2. Transfer it to the Android phone.
3. Open it; if Android asks, allow installs from that file manager/browser.
4. Install. On a later release, download the same ABI variant to update, or use
   **Settings → Updates** inside the app.

## Private repo behavior

The repo is private. GitHub Release assets require GitHub authentication for
this account. The links I provide in chat are direct asset links, but you need to
be signed in to GitHub as a collaborator to download them.
