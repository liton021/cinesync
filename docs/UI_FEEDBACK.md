# UI feedback — phone screenshots (2026-12-06)

## Observed

- Home header (`CINESYNC`, greeting, settings) appears to overlap Android status
  icons/time in the supplied 720x1600 screenshot.
- Room top bar (back arrow + room code + copy/browser actions) also overlaps the
  Android status bar.
- Right edge shows a partial rounded floating surface in both screenshots. It
  may be an OS sidebar/overlay, but its source is not confirmed from screenshots.

## Change shipped as v0.2.1

- Removed `enableEdgeToEdge()` from `MainActivity`.
- Enabled `WindowCompat.setDecorFitsSystemWindows(window, true)`.
- Kept status/navigation icons light against the dark app background.
- Gradle version: `versionCode 3`, `versionName 0.2.1`.
- CI green; release published at:
  https://github.com/liton021/cinesync/releases/tag/v0.2.1

## Verification status

- v0.2.1 APKs exist and ZIP integrity was previously checked on the universal
  artifact.
- We do not have a real Android emulator or device attached to this sandbox.
  Therefore the visual effect of the fix still requires the user to install
  v0.2.1 and inspect the same screens.
- Do not assert the floating right-edge surface is definitely OS UI until it is
  checked with the new APK or with that phone's side panel disabled.
