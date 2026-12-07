# UI Spec — Cinesync

The layout below is the requested design. It is the source of truth for the
Compose implementation.

## First launch — Name setup

- Asks the user's name once and stores it.
- After saving, the app always opens on Home.

## Home

```
+-------------------------------------+
|  CINESYNC                    [gear] |   <- settings button, top-right
|  Hi <name>                          |
|                                     |
|  +-------------------------------+  |
|  |        Create Room            |  |   <- primary
|  +-------------------------------+  |
|  +-------------------------------+  |
|  |         Join Room             |  |   <- outlined
|  +-------------------------------+  |
|                                     |
|  clock RECENT ROOMS                 |
|  +-------------------------------+  |
|  | ABC123              [HOST]    |  |   <- last 3 rooms, newest first
|  | Created by you - 12 min ago   |  |
|  +-------------------------------+  |
|  +-------------------------------+  |
|  | XYZ789              [GUEST]   |  |
|  | Joined - yesterday             |  |
|  +-------------------------------+  |
+-------------------------------------+
```

- **Settings** — top-right. Opens the settings page.
- **Create Room** — generates a 6-character code from an unambiguous alphabet
  (no `0/O` or `1/I/L` confusion) and opens the room.
- **Join Room** — dialog asking for a code.
- **Recent Rooms** — the last 3 rooms this device created or joined. Tapping one
  re-opens it. Shows the code, whether you created or joined it, and how long
  ago.

## Room

```
+-------------------------------------+
|  <-          A B C D E F     copy web |   <- thin bar (50dp)
+-------------------------------------+
|                                     |
|           16:9 VIDEO AREA           |   <- touch does nothing here
|                                     |
+-------------------------------------+
|   back10      play/pause     fwd10 zoom |   <- controller
|   0:00 ------------------ 1:42:00      |
+-------------------------------------+
|  CHAT                               |
|  +-------------------------------+  |
|  | message bubble                 |  |
|  +-------------------------------+  |
|  [ Message...                  ] send |
+-------------------------------------+
```

### Top bar
- **Left**: back button.
- **Middle**: the room code (letter-spaced, muted).
- **Right**: copy button (copies the code to the clipboard) and then the
  browser icon.

### Video area & Cinema mode
- Exactly 16:9, black background.
- Hosts the room's `WebView`.
- **Dual-WebView architecture**: the app maintains two independent browser engines (`playerWebView` for the room and `browserWebView` for searching). Navigating to the browser and back does not reset or reload the active movie session.
- **All touch events are consumed** so accidental taps cannot trigger site controls.

### Controller
- **Back 10 seconds**
- **Play / Pause** (the prominent, filled button in the middle)
- **Forward 10 seconds**
- **Zoom** — locks the room to landscape when it is upright, and to portrait
  when it is already wide. Leaving the room always releases the lock, and the
  lock survives a detour to the browser tab.
- A thin progress strip showing playback position.

### Landscape (two-pane) room

The layout is chosen from the **window** size, not the rotation flag, so
split-screen and freeform windows get the right shape too.

```
+--------------------------------------------------+
| <-        A B C D E F      copy  chat  web       |  floats over the video
+-----------------------------------+--------------+
|                                   |  CHAT        |
|                                   |  ...         |
|            VIDEO                  |              |
|                                   |              |
|                                   |  [ message ] |
|   back10   play/pause   fwd10 zoom|              |
+-----------------------------------+--------------+
```

- **System bars** are hidden while the room is wide; a swipe from an edge
  brings them back temporarily.
- **Video** fills the window height. The page keeps its own aspect ratio — the
  picture is never stretched or cropped by the app.
- **Controller** floats over the bottom edge on a translucent surface. It
  slides away about 2.6 s after playback starts (and only while playing), then
  a short "tap the picture for controls" hint appears once.
- **Tap on the picture** toggles the overlay controls. Taps never reach the
  site's own controls, exactly as in portrait.
- **Chat** becomes a right-hand rail, roughly a third of the width, clamped to
  260–380 dp. It is open by default on windows at least 480 dp wide, and closed
  on narrower ones with a chat toggle in the top bar.
- **Presence** — the portrait layout's presence strip collapses into a small
  dot next to the room code.
- **Site fullscreen** — if the page opens its own fullscreen view, the app
  yields the entire window, keeps no chrome, and Android Back closes it before
  it would leave the room.
- **Screen stays awake** while the room is open.

> The controller layout is provisional. More detail is expected from the
> product owner.

### Chat
- Own-name messages on the right, partner messages on the left.
- Input field with a send button, 500-character cap.
- Empty state: "Say something. Your partner sees it here."

## Back navigation

- Android system Back on **Settings** returns to Home.
- Android system Back or the top-left app arrow in **Browser** returns to the
  current room.
- Android system Back or the top-left arrow in **Room** leaves the room and
  returns to Home.
- Web-page history is separate from app navigation. Browser Back and Forward
  move through the WebView's visited pages without leaving the room browser.

## Browser

Opened from the browser icon in the room top bar. The toolbar also includes
separate webpage **Back**, **Forward**, and **Reload** controls.

```
+-------------------------------------+
|  <- room [ https://...       ] [Go] |   <- app back + URL bar
|  <- page   -> page   reload   links  |   <- web history controls
+-------------------------------------+
|                                     |
|           WEBVIEW                    |   <- same instance as the room
|                                     |
+-------------------------------------+
|        [   Open in Player   ]       |
+-------------------------------------+
```

- Shares the room's `WebView` instance, so navigation state survives the trip.
- Because the same view is hosted by two screens, it is detached from its
  previous parent when re-attached.
- *Open in Player* returns to the room on the current page without reloading the shared WebView.
- The URL field follows page navigation, but does not overwrite text while the
  user is editing it.

## Settings (placeholder)

The page exists and opens. Contents to be decided later. Currently it holds:

- **Profile** — display name, editable.
- **Playback** — placeholder for sync tolerance and manual-mode preferences.
- **About** — version information.
