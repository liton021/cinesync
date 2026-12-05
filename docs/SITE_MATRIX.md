# Website compatibility matrix

This is a test log, not a promise. Compatibility must be verified on two real
Android devices before a site is marked "works". Never treat a site name as a
reason to bypass DRM or access restrictions.

| Site / player type | Status | Notes |
|---|---|---|
| Local HTML5 fixture | Not yet tested | Instrumented test target |
| Standard same-origin `<video>` | Expected | Basic media API support |
| HLS via Media Source Extensions | Unknown | Depends on WebView and player implementation |
| Cross-origin iframe player | Unknown / likely partial | Injection is frame- and policy-dependent |
| DRM / EME player | Unsupported | App does not bypass DRM |
| Player requiring account or subscription | Source-dependent | Use only with valid access; not tested |
| Native app-only playback | Unsupported | Cinesync works with pages in WebView |

## Marking a site tested

Record device model, Android version, WebView version, test date, whether
injection worked, time drift observed over a 30-minute session, and whether
manual fallback was needed. Avoid including private account details or
unauthorized content URLs.
