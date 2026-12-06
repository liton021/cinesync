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
- **Zoom** — toggles `SCREEN_ORIENTATION_LANDSCAPE`; restoring returns the
  device to `SCREEN_ORIENTATION_USER`.
- A thin progress strip with elapsed and total time underneath.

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
