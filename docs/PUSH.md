# Private push notifications

CineSync uses **Firebase Cloud Messaging + Cloudflare Workers Free**. Firebase
Cloud Functions, Blaze, a card and an account/password screen are not required.
Both phones need v1.0.0 Stable (or a matching push-enabled Preview), working Google
Play services, an Internet connection and Android notification permission.

## What gets delivered

- New chat from the phone's **three recent rooms**, plus its paired room.
- Movie night invitations **only from the paired room**. Unpairing turns those
  invitations off; recent-room chat remains enabled until the global switch is
  turned off or the room leaves the recent list.
- Replies, edits, delivery/seen ticks, reactions, queue and playback still use
  the existing Firebase room protocol. FCM is a notification hint, not the chat
  database or a playback command.
- A cold notification opens a room confirmation. Entering via it restores the
  saved position **paused**; it cannot silently start playback. A live room can
  still use Android inline reply. A cold room must be opened to reply.
- The Settings **Messages & invitations** switch and Android notification
  permission are checked locally before posting. Registration removal retries
  when offline. The same persistent dedup ledger gates realtime and FCM notices.

Swiping away the task or Android reclaiming the process is supported. Android
**Force stop**, revoked permissions, absent Google Play services, no Internet,
aggressive OEM background restrictions and free-service outages can prevent or
delay push. Delivery is best effort, not guaranteed. FCM acceptance is not a
Delivered/Seen chat receipt; those indicators still require the room client.

## Trust boundaries

- Server credentials live only in GitHub Actions Secrets and the Worker's
  `FCM_SERVICE_ACCOUNT_JSON` secret. The APK contains only public Firebase client
  configuration and the HTTPS Worker URL.
- Room/database authentication keeps using the **named `cinesync-relay` Firebase
  app**. A separate default Firebase app initializes messaging only, preserving
  existing anonymous room UIDs across upgrades.
- Every endpoint except `/health` requires a Google-signed Firebase ID token
  with the correct issuer/audience/expiry. The Worker reads room metadata and
  source events using that token and Firebase rules, never an admin database key.
- Registration tokens are private in a SQLite Durable Object per
  `(Preview/Stable/Debug, room)`, not in shared Firebase room data. There is no
  device listing, arbitrary-recipient send or unauthenticated send API.
- Source chat/invite must exist, be fresh and belong to the authenticated
  participant. Notification content is derived from that saved record, not
  caller-provided text. Overfull/ambiguous membership is rejected.
- Each member can register one device token per channel/room. Refresh replaces
  it. Deleted FCM registrations are pruned; inactive registrations expire after
  35 days. Room deletion/membership changes are rechecked at the next request.
- Chat sends are limited to 60/minute per sender/room; invites to 6/10 minutes.
  A bounded persistent mailbox owns FCM retries after HTTP 202, with exponential
  backoff for up to 15 minutes (and the event's own expiry). Client-side
  WorkManager retries an unaccepted request across process death/network loss.
- Cloudflare observability is off. Credential/token values and Google response
  bodies are never logged. Fixed error codes/stages are safe diagnostics.

**Existing room limitation:** current Firebase rules let an authenticated person
with a room code register metadata membership; the original two-phone cap is
client-side. Push does not change that schema or claim to fix it. It additionally
requires an unambiguous maximum-two-member room and reads membership before
enqueuing. Do not publish/share a private room code. A stronger server-enforced
room-cap schema is separate future work.

## Deploy from the feature branch

Required Actions Secrets:

- `CLOUDFLARE_ACCOUNT_ID`
- `CLOUDFLARE_API_TOKEN` (account-scoped Workers Scripts Edit for this Worker)
- `FCM_SERVICE_ACCOUNT_JSON` (complete service-account JSON for `flowmindbd`,
  with FCM send permission, not a client `google-services.json`)

```sh
gh workflow run build.yml --ref <branch> \
  -f deploy_push_backend=true -f preview=false
```

This runs Node security/reliability tests, bundles with pinned Wrangler, deploys
`push/wrangler.toml` with a **SQLite-backed Free-plan Durable Object**, transfers
the FCM key directly to a Worker secret, and runs disposable live auth/membership/
dedup checks. No users' rooms are changed and no device push is sent by this
deployment check. `/health` reports only public service/protocol/config readiness.

Do not use `--keep-vars` when changing the public project/database configuration:
the deployment must apply the versioned public vars, while Worker secrets remain
server-side. No credential values belong in Wrangler TOML or a committed env file.
The compatibility date must remain at least `2026-12-22`: authenticated Google
calls use `redirect: "error"`, which earlier Worker compatibility settings reject
before sending a network request.

## Build and opt-in real delivery QA

```sh
gh workflow run build.yml --ref <branch> \
  -f preview=true -f phone=true -f firebase=true -f push_delivery=true
```

The Android emulator checks include:

1. Existing UI/layout, playback, PiP, foreground service and inline-reply tests.
2. Notification parser/channel/age checks, opt-out, unpair and persistent dedup.
3. Firebase SDK room create/join/restore/chat/receipt compatibility.
4. Real Worker → Google FCM → Android chat and invitation, with **no live room**.
   The receiver uses the production room identity, persisted recent-room/pairing
   settings and registration WorkManager job, not a synthetic notification gate.
5. A second two-phase test: register a disposable room, finish instrumentation,
   kill the app with `am kill` (not Force stop), prove its PID is absent, then
   send from the runner and wait for the resulting Android notification.

The killed-process test hands a temporary Firebase ID token to the runner via
the debug app's private cache and `adb run-as`, directly into memory; neither it
nor the device token is printed/uploaded. Test rooms/registrations and temporary
sender identities are cleaned up. This path is opt-in and for a disposable debug
emulator only. Signed Stable/Preview packages are separate from this debug package.

Final acceptance still needs two physical phones: install on both without
clearing app data, enter the same room once, allow notifications, check Settings
for Push ready, then test chat/invitation with Home, screen locked, task swiped
away, offline/reconnect, opt-out and notification tap. Inspect OEM battery
settings if Android suppresses background delivery.
