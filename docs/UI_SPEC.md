# CineSync on Android

## Phone layout

CineSync uses a dark canvas, lilac actions, warm highlights and Plus Jakarta
Sans. The font, night illustration and room artwork ship in the app. The
welcome and home screens stack their artwork and actions in portrait and
place them side by side in wide windows. Short screens can scroll.

## Welcome and Home

The first launch asks for a display name. Continue and the keyboard’s Done
action save a nonempty name. Future launches open Home. The gear in the top
right opens Settings.

- **Create room** generates a six-character code and opens a room as host.
- **Join with code** opens a bottom sheet. Type or paste a code, or paste
  the full invitation from the app. The sheet keeps the code when a join
  fails so it can be corrected and retried.
- **Recent rooms** lists up to three successful visits, most recent first.
  Each row shows the code, role and age of the visit. Tap a row to return
  with the same role. The illustrations are decorative.

## Room

The header sits over the video and shows the room code and presence. Tap the
code to copy it. The share icon opens the Android share sheet. The globe opens
the video browser. Tap **Leave** in the header to open **Do you want to leave?**
with **Yes** and **No** buttons, in portrait or landscape. Android Back opens
the same confirmation before leaving the room. **Yes** leaves the room and
releases the orientation lock. **No**, Back or tapping outside the dialog
keeps the conversation and draft. The screen stays awake while the room is open.

### Video and controls

Before a page is selected, **Choose a video** opens the browser. The portrait
player uses a 16∶9 viewport at the top of the screen. The header, playback
buttons and timeline are overlays inside the picture, leaving the rest of
the screen for chat. Room taps stay out of the site’s controls. The player reports elapsed time and duration when
available. The center button toggles playback, the adjacent buttons move
ten seconds, and the expand icon switches to landscape. A skip while paused
keeps playback paused. The orientation choice survives browser navigation.
Rotating, expanding the picture, opening chat or returning to portrait scales
the picture on this phone. The web page keeps a stable playback area.
These layout changes never send a play, pause or seek to the room.

In both layouts, play, pause and both skip controls sit over the center of
the picture. Drag the timeline to preview a position and release to seek once
for the room. Controls fade out after three seconds of inactivity, including
while paused. A tap brings them back without changing playback. Holding a
control or scrubbing suspends auto-hide until release. Before a video is
selected, the room header and **Choose a video** remain available.

Fullscreen opens with chat closed. The system bars hide and can be revealed
by swiping. Chat opens on the left, over the picture in narrow windows.
Back closes chat, then exits fullscreen. The collapse icon returns to
portrait. A site’s native fullscreen view has its own controls and Android
Back closes it first.

### Chat

New replies turn the fullscreen chat icon green and show an unread count, up
to `9+`. The icon stays available when the playback controls fade. Opening
chat or returning to portrait clears it. Your own messages and the initial
history do not count. New replies recovered on reconnect count once.

Messages from this installation appear on the right. Incoming messages
appear on the left with the sender’s name when available. Up to 200 messages
return on rejoin. Messages sent before v0.4.3 may appear on the left because
older clients did not persist a sender ID.

The draft stays in the room when switching to the browser or closing the
landscape chat rail. The field accepts up to 500 characters. Send with the
arrow or the keyboard’s Send action. The portrait player shrinks while keeping
its 16∶9 ratio when the keyboard leaves little vertical space. Very short
viewports use a compact playback row inside the video.

## Browser

Paste a link and select **Open in room** to share it directly. Use **Go**, the
keyboard or a shortcut to browse first. The lower toolbar has page history,
reload, quick links and **Watch**. The close button or Android Back returns
to the current room. The browser and player use separate WebViews.

## Settings

Tap the profile to rename it. Ad blocking offers Off, Built-in, DNS and Both.
Updates shows the installed version and lets the user check for a release,
download the APK for their phone and start the Android installer.
