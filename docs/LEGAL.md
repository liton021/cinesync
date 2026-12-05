# Legal and safety boundaries

Cinesync is a **synchronization tool**, not a content provider. The app transmits
control state (play/pause/seek/time) and chat only. Video bytes load directly from
the URL that each participant chooses.

## What the app does

- Loads a user-supplied web page in Android WebView.
- When the page allows it, observes and controls standard HTML media elements.
- Synchronizes playback controls between two users.
- Falls back to manual countdown sync where the page cannot be controlled.

## What the app does not do

- Host, provide, recommend, or index films or streams.
- Extract or resolve hidden media URLs.
- Download or record media.
- Circumvent DRM, access controls, subscriptions, geographic restrictions, or
  a site's technical protections.
- Guarantee that any particular URL is playable or legal to use.

## User responsibility

Each participant is responsible for choosing lawful sources and complying with
applicable law and the source site's terms. A video being reachable on the web
or embeddable in a browser does not automatically grant the right to watch,
redistribute, or synchronize it.

Do not use Cinesync to bypass a paid subscription or access restriction. If a
site's player blocks injection, use its permitted features or switch to a lawful
source. The manual mode synchronizes human actions; it does not obtain content.

## Privacy notes

- URLs are sent to the room partner so their device can open the same page.
- Playback positions, chat, and presence are transient room data.
- The video stream itself is never routed through Cinesync's sync channel.
- If a remote relay backend is added, its data retention and privacy policy must
  be documented before release. See `docs/ARCHITECTURE.md` for current transport
  decisions.
