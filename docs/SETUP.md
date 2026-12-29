# Build and release setup

## Build system

**Every build runs on GitHub Actions**, not the local sandbox. The workflow uses
GitHub-hosted Ubuntu runners with the preinstalled Android SDK and Temurin JDK 17.
Do not add `android-actions/setup-android`: its `tools` package no longer exists
and the action fails before the build starts.

## Continuous integration

`.github/workflows/build.yml` runs for pushes to `main`, pull requests, and manual
workflow dispatch. It runs the JavaScript player tests and Android unit tests
on every build. Pull requests and
manual runs with `preview=true` also build **CineSync Preview** with release code
and resource shrinking. Trusted runs sign Preview with the configured stable
key and its own application ID, so it can be installed alongside the public
release and updated by later Previews. Fork pull requests fall back to a debug
key and their APKs are not eligible for the verified in-app update channel.

To run the phone UI tests on an Android 14 emulator and capture the
`phone-screenshots` artifact, push the branch and run
`gh workflow run build.yml --ref <branch> -f preview=false -f phone=true`.
The tests use local room data and a 720 × 1600 display. A bundled poster lets
the tests check controls, scrubbing and chat. A second fixture generates a
video track in the WebView. Two sync engines exchange messages through an
in-memory relay while the test rotates the phone, presses Back and checks
that Play recovers from repeated page interruptions.
The Activity/PiP/notification test runs in a separate instrumentation process;
its result is saved in `phone-lifecycle-results.txt`. It taps real SystemUI
notifications and verifies that leaving removes the room service and messages.

For an end-to-end check of the Firebase Android SDK against the configured
project, add `-f firebase=true`. This creates three disposable anonymous
identities and a temporary room, exercises room creation/joining, the two phone
limit, saved playback and chat delivery receipts, then removes its test data.
The default phone tests do not contact Firebase. `phone-relay.txt` in the
artifact contains SDK test failures and the room-open stage.

For closed-app chat/invitation notifications, backend deployment and opt-in real
FCM/killed-process tests, see [PUSH.md](PUSH.md). No paid Firebase plan is needed.

Download one standalone APK per phone from the run's artifacts. Choose
`cinesync-preview-arm64-v8a.apk` for most phones, `cinesync-preview-armeabi-v7a.apk`
for 32-bit ARM devices, or `cinesync-preview-x86_64.apk` for x86_64 emulators.

## Release

### Create a release

From the repository root:

```bash
git tag -a v1.0.0 -m 'CineSync v1.0.0'
git push origin v1.0.0
```

Use the tag matching `versionName` in `app/build.gradle.kts`. The Release
workflow tests the app, builds signed APKs, verifies the packages, versions and
architectures, then publishes them with `SHA256SUMS.txt` on GitHub Releases.
Stable runs also install the signed x86_64 APK on an Android 14 emulator, check
first launch, and verify an in-place upgrade from v0.6.0 preserves the profile.
Versioned notes live in `docs/releases/<tag>.md`; keep them honest about delivery
and site-compatibility limits.

For installable signed APKs on a branch, run
`gh workflow run release.yml --ref <branch> -f version=v1.0.0 -f publish=false`.
This stores each APK and the checksums as individual Actions artifacts. Pushing
a version tag still publishes the release.

For the separately installed Preview update channel, run Release on the feature
branch with `-f version=v1.0.0-preview.1 -f channel=preview -f publish=false`.
The suffix must be `-preview.<number>`. Its files are named
`cinesync-preview-<abi>.apk`. A published Preview is a GitHub prerelease and never
replaces `/releases/latest`. Increment the suffix for another Preview of the
same base version. Build workflow artifacts use their workflow run number.

The app checks GitHub's public releases API for the selected channel. Downloads
must match the release checksum, package name, version and release certificate.
The system installer performs final signature and update compatibility checks.
Older Preview APKs used temporary keys; uninstall only CineSync Preview once to
move to the stable Preview key. Release installs retain their existing data.

### Outputs

Each release includes three standalone APKs.

| File | Choose it when |
|---|---|
| `cinesync-arm64-v8a.apk` | Most modern Android phones (recommended) |
| `cinesync-armeabi-v7a.apk` | Older 32-bit ARM devices |
| `cinesync-x86_64.apk` | x86_64 emulators or devices |

Choose the appropriate ABI for each phone. Both phones can use different ABIs
of the same version. Splitting removes other architectures' native libraries.
Most of CineSync's Kotlin and Compose code is shared across architectures.

## Relay (Firebase Realtime Database)

CineSync uses the Firebase Android SDK for the persistent connection, presence,
and chat receipts. The room link and playback snapshot are written to RTDB;
chat is kept separately from short-lived playback signals. The local outbox
stores pending chats before trying the network.

1. Create a Firebase project and a Realtime Database in the Firebase console.
2. Copy the database URL shown for the created instance.
3. In Firebase Console, enable **Authentication → Sign-in method → Anonymous**.
4. Set `app/src/main/assets/firebase-config.json` using
   `firebase-config.example.json` as a template. `applicationId` is the Firebase
   app ID from Project settings, and `apiKey` is the public client API key. Keep
   the anonymous authentication setting enabled for the mobile build.
5. Replace the database rules with the contents of
   [`database.rules.json`](../database.rules.json) before using rooms:

   ```json
   {
     "rules": {
       "rooms": {
         "$code": {
           ".read": "auth != null && data.child('meta/authMembers').child(auth.uid).exists()",
           ".write": "auth != null && data.child('meta/authMembers').child(auth.uid).exists()",
           "meta": {
             ".read": "auth != null",
             ".write": "auth != null && newData.child('authMembers').child(auth.uid).isString() && newData.child('members').child(newData.child('authMembers').child(auth.uid).val()).val() == true",
             ".validate": "newData.hasChildren(['hostId', 'members', 'authMembers']) && newData.child('hostId').isString() && newData.child('members').child(newData.child('hostId').val()).val() == true"
           }
         }
       }
     }
   }
   ```

   A room code acts as its invite. The first authenticated phone creates the
   room; the second authenticated phone can join it. The database transaction
   caps membership at two phones in CineSync v0.5.1. Realtime Database Rules
   have no `numChildren()` method; the earlier rules example could not compile.
   These rules protect room content with authentication and membership checks
   and permit registering membership through `meta`. The two phone cap is
   enforced by the app transaction, not by these database rules: a custom client
   with a room code could bypass it. A server-enforced cap requires a schema
   with two fixed membership slots and a matching app update.

   Do not use the former test rules with public rooms: they allowed
   unauthenticated reads and writes. The Build workflow compiles this rules file
   in the Firebase database emulator and tests room creation, joining and content
   access without contacting the production project.

   **Upgrading existing rooms:** rooms created before v0.5.0 only have
   `meta/members`, not the anonymous `meta/authMembers` entries these rules
   require. Enable Anonymous Auth first, then open each existing room once from
   both phones while the previous rules are still active. That records both
   UIDs; apply the rules above afterwards. If a room was only opened by one
   phone before the rules changed, create a new room code instead.

6. Rebuild and install the matching ABI variant on each phone. The config asset must
   be present at build time.

If room creation reports **Enable Anonymous Authentication in the Firebase
Console**, the sign-in provider is still disabled or the API key belongs to a
different project. If joining says a room already belongs to two phones, both
membership slots are used; create a new room code for a different pair. Signed-in
phones can read `meta` to identify a full room, while chat, playback and
presence still require membership.

The app stores the room URL and last position under `/rooms/<CODE>/playback` and
restores it paused when no partner is present. Live playback state takes priority
when the other phone is already in the room. Chat lives under `/chat`, is capped
at the latest 200 lines, and the UI records an acknowledgement when the partner
device receives a message. `/signals` contains only transient controls and
presence; playback controls are discarded when their connection closes. Pending
chat messages and recent room playback are cached locally as well.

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
