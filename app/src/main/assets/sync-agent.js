// Cinesync in-page agent.
// Injected into every frame the WebView allows. Finds media elements, reports
// their state upward, and accepts commands downward.
//
// Design constraints:
//   * Must never throw into the host page. Everything is wrapped.
//   * Must not pollute global scope beyond one guarded symbol.
//   * Must survive SPA navigation and elements created long after load.
(function () {
  'use strict';
  var KEY = '__cinesync_agent_v1__';
  if (window[KEY]) return;

  var BRIDGE = window.CinesyncFrameBridge || window.CinesyncBridge || null;
  var frameId = Date.now().toString(36) + '_' + Math.random().toString(36).slice(2);
  var isMainFrame = false;
  try { isMainFrame = window === window.top; } catch (e) {}
  var lastReport = 0;
  var hooked = [];          // { el, meta }
  var primary = null;       // the element we consider "the player"
  var lastStalled = false;
  var userRate = 1.0;
  var cinemaModeEnabled = false;
  var forceAudible = false;
  var lastCinemaReport = null;
  var cinemaAvailable = false;
  var cinemaWatchdog = null;
  var cinemaStyleId = 'cinesync-video-focus-style-v1';
  var cinemaFocusTarget = null;
  var cinemaFocusKind = '';
  var childPlayerFrame = null;
  var lastParentNotice = null;
  var FRAME_LINK = '__cinesync_frame_link_v1__';
  var playbackGuard = null;
  var qualityHold = null;
  var qualityGraceUntil = 0;
  var lowData = false, manualHeight = 0, preference = null;
  var ambient = false, sampleCanvas, sampledAt = -Infinity, rgb = null, blockedSource = null;

  function post(type, payload) {
    try {
      if (!BRIDGE) return;
      var event = JSON.stringify({
        frameId: frameId,
        mainFrame: isMainFrame,
        type: type,
        payload: payload || {}
      });
      if (typeof BRIDGE.postMessage === 'function') BRIDGE.postMessage(event);
      else if (typeof BRIDGE.onAgentEvent === 'function') BRIDGE.onAgentEvent(event);
    } catch (e) { /* never propagate */ }
  }

  function log(msg) {
    try {
      if (BRIDGE && typeof BRIDGE.log === 'function') BRIDGE.log('debug', String(msg));
      else post('log', { level: 'debug', message: String(msg) });
    } catch (e) {}
  }

  // ── element discovery ──────────────────────────────────────────────────
  // Score candidates so an ad or a preview clip doesn't win over the feature.
  function score(el) {
    var s = 0;
    if (el.duration && isFinite(el.duration)) s += Math.min(el.duration, 7200) / 60;
    if (!el.paused) s += 20;
    var w = el.clientWidth || 0, h = el.clientHeight || 0;
    s += Math.min((w * h) / 50000, 40);
    if (el.controls) s += 5;
    if (el.muted) s -= 10;
    return s;
  }

  function pickPrimary() {
    var best = null, bestScore = -1;
    for (var i = 0; i < hooked.length; i++) {
      var el = hooked[i].el;
      if (!el.isConnected) continue;
      var v = score(el);
      if (v > bestScore) { bestScore = v; best = el; }
    }
    return best;
  }

  // A responsive player may pause more than once as its layout settles, even
  // just after a Play command. Keep the original media and position throughout.
  function cancelRecovery() {
    if (playbackGuard) clearTimeout(playbackGuard.timer);
    playbackGuard = null;
  }

  function guardPlayback(el) {
    cancelRecovery();
    if (!cinemaModeEnabled || !el || !el.isConnected || document.hidden || el.error) return;
    playbackGuard = {
      el: el, src: el.currentSrc, stream: el.srcObject, until: Date.now() + 3500,
      attempts: 0, timer: null
    };
  }

  function rememberPlayback() {
    var el = primary;
    if (!el || el.paused || el.ended || el.seeking) return;
    qualityGraceUntil = Date.now() + 2000;
    guardPlayback(el);
  }

  function recoverInterruption(el) {
    var guard = playbackGuard;
    if (!guard || guard.el !== el || guard.timer !== null) return;
    function canResume() {
      return guard === playbackGuard && cinemaModeEnabled && !document.hidden &&
        el === primary && el.isConnected && el.paused && !el.ended && !el.error &&
        el.currentSrc === guard.src && el.srcObject === guard.stream && Date.now() <= guard.until;
    }
    var delays = [120, 350, 800];
    if (!canResume() || guard.attempts >= delays.length) return;
    guard.timer = setTimeout(function () {
      guard.timer = null;
      if (!canResume()) return;
      try {
        var resumed = el.play();
        if (resumed && resumed.catch) resumed.catch(function () {});
      } catch (e) {}
    }, delays[guard.attempts++]);
  }

  window.addEventListener('orientationchange', rememberPlayback, true);
  window.addEventListener('resize', rememberPlayback, true);
  document.addEventListener('fullscreenchange', rememberPlayback, true);
  // Leave direct interaction with a site's fullscreen controls alone.
  ['visibilitychange', 'pointerdown', 'keydown'].forEach(function (event) {
    document.addEventListener(event, cancelRecovery, true);
  });

  // Frames containing the room's video tell their ancestors which child
  // iframe holds it, so wrapper pages can collapse their own UI around it.
  window.addEventListener('message', function (event) {
    try {
      var data = event && event.data;
      if (!data || data.cinesyncFrameLink !== FRAME_LINK) return;
      var frame = null;
      var frames = document.querySelectorAll('iframe,frame');
      for (var i = 0; i < frames.length; i++) {
        try {
          if (frames[i].contentWindow === event.source) { frame = frames[i]; break; }
        } catch (e) {}
      }
      if (!frame) return;
      if (data.active) {
        if (childPlayerFrame !== frame) {
          childPlayerFrame = frame;
          applyCinemaMode();
        }
      } else if (childPlayerFrame === frame) {
        childPlayerFrame = null;
        applyCinemaMode();
      }
    } catch (e) {}
  }, false);

  // Use only the current buffered range. Bytes after a seek gap cannot help
  // play through the next few seconds.
  function bufferedAhead(el) {
    for (var i = 0; i < el.buffered.length; i++) {
      if (el.buffered.start(i) <= el.currentTime && el.buffered.end(i) >= el.currentTime) {
        return el.buffered.end(i) - el.currentTime;
      }
    }
    return 0;
  }

  // Only act on a player exposing the actual active element and named renditions.
  function renditions(el) {
    try {
      var hls = window.hls, tracks;
      if (hls && hls.media === el && hls.levels) tracks = hls.levels;
      else {
        hls = null;
        var players = window.videojs && window.videojs.getPlayers && window.videojs.getPlayers();
        for (var key in players) {
          var p = players[key];
          if (p && p.qualityLevels && p.el() && p.el().contains(el)) { tracks = p.qualityLevels(); break; }
        }
      }
      if (!tracks || tracks.length < 2 || tracks.length > 100) return null;
      var list = Array.prototype.slice.call(tracks);
      if (!list.every(function (t) { return Number.isInteger(t.height) && t.height > 0 && t.height <= 8640; })) return null;
      var heights = list.map(function (t) { return t.height; }).filter(function (h, i, a) { return a.indexOf(h) === i; });
      if (heights.length < 2) return null;
      return { hls: hls, list: list, heights: heights.sort(function (a,b) { return a-b; }) };
    } catch (e) { return null; }
  }

  function releasePreference() {
    var old = preference;
    preference = null;
    if (old) try { old.release(); } catch (e) {}
  }

  function chooseQuality(el) {
    try {
      if (!cinemaModeEnabled || !el) { releasePreference(); return; }
      var r = renditions(el);
      if (preference && (!r || preference.el !== el || preference.src !== el.currentSrc ||
          preference.list.length !== r.list.length || r.list.some(function (t,i) { return t !== preference.list[i]; }))) {
        releasePreference(); manualHeight = 0;
      }
      if (!r || preference || (!manualHeight && !lowData)) return;
      if (qualityHold) { qualityHold.release(); qualityHold = null; }
      var hls = r.hls, list = r.list, release;
      if (manualHeight && r.heights.indexOf(manualHeight) === -1) manualHeight = 0;
      if (!manualHeight && !lowData) return;
      var target = manualHeight || Math.max.apply(null, r.heights.filter(function (h) { return h <= 480; }).concat(r.heights[0]));
      if (hls) {
        var index = list.map(function (t) { return t.height; }).indexOf(target);
        if (manualHeight) {
          var previous = hls.autoLevelEnabled ? -1 : hls.currentLevel;
          hls.nextLevel = index;
          release = function () { if (hls.manualLevel === index || hls.nextLevel === index) hls.nextLevel = previous; };
        } else {
          if (!hls.autoLevelEnabled || hls.autoLevelCapping !== -1) return;
          hls.autoLevelCapping = index;
          release = function () { if (hls.autoLevelCapping === index) hls.autoLevelCapping = -1; };
        }
      } else {
        var was = list.map(function (t) { return !!t.enabled; });
        var enabled = list.map(function (t) { return manualHeight ? t.height === target : t.height <= target; });
        if (!manualHeight && was.some(function (on) { return !on; })) return;
        list.forEach(function (t, i) { t.enabled = enabled[i]; });
        release = function () {
          if (list.every(function (t,i) { return t.enabled === enabled[i]; })) list.forEach(function (t,i) { t.enabled = was[i]; });
        };
      }
      preference = { el: el, src: el.currentSrc, list: list, release: release };
    } catch (e) { manualHeight = 0; }
  }

  // Read one local swatch at most once per second. Protected or cross-origin
  // pictures stay dark; never send pixels to the room or to a network service.
  function swatch(el) {
    if (!cinemaModeEnabled || !ambient || document.hidden || el.mediaKeys || !el.videoWidth ||
        blockedSource === el.currentSrc || el.readyState < 2) return null;
    var now = Date.now();
    if (now - sampledAt < 1000) return rgb;
    sampledAt = now;
    try {
      if (!sampleCanvas) { sampleCanvas = document.createElement('canvas'); sampleCanvas.width = 6; sampleCanvas.height = 4; }
      var c = sampleCanvas.getContext('2d', { willReadFrequently: true });
      c.drawImage(el, 0, 0, 6, 4);
      var data = c.getImageData(0, 0, 6, 4).data, red = 0, green = 0, blue = 0;
      for (var i = 0; i < data.length; i += 4) { red += data[i]; green += data[i+1]; blue += data[i+2]; }
      rgb = (Math.round(red/24) << 16) | (Math.round(green/24) << 8) | Math.round(blue/24);
      return rgb;
    } catch (e) { blockedSource = el.currentSrc; sampleCanvas = null; rgb = null; return null; }
  }

  // Leave selection to the player's adaptive bitrate algorithm. When its
  // buffer is nearly empty, give it a temporary ceiling for upcoming segments.
  // Do not touch manual selections, existing caps, or fixed-quality sources.
  function limitQuality(el) {
    var hls = window.hls;
    if (hls && hls.media === el && hls.autoLevelEnabled && hls.autoLevelCapping === -1 &&
        !hls.capLevelToPlayerSize && hls.currentLevel > 0 && hls.levels.length > 1) {
      var cap = hls.currentLevel - 1;
      var budget = hls.bandwidthEstimate * 0.8;
      while (cap > 0 && budget > 0 && hls.levels[cap].bitrate > budget) cap--;
      hls.autoLevelCapping = cap;
      return function () {
        if (hls.autoLevelCapping === cap) hls.autoLevelCapping = -1;
      };
    }

    var videojs = window.videojs;
    if (!videojs || !videojs.getPlayers) return;
    var players = videojs.getPlayers();
    for (var id in players) {
      var player = players[id];
      if (!player || !player.qualityLevels || !player.el() || !player.el().contains(el)) continue;
      var levels = player.qualityLevels();
      var active = levels[levels.selectedIndex];
      if (!active || !active.bitrate || levels.length < 2) return;
      var tracks = Array.prototype.slice.call(levels);
      if (!tracks.every(function (t) { return t.enabled && t.bitrate > 0; })) return;
      // Video.js lists are not guaranteed to be sorted by bitrate.
      var high = tracks.filter(function (t) { return t.bitrate >= active.bitrate; });
      if (high.length === tracks.length) return;
      high.forEach(function (t) { t.enabled = false; });
      return function () {
        // A site change during the temporary cap supersedes our selection.
        if (tracks.length !== levels.length || tracks.some(function (t, index) {
          return levels[index] !== t || t.enabled !== (high.indexOf(t) < 0);
        })) return;
        high.forEach(function (t) { t.enabled = true; });
      };
    }
  }

  function adaptQuality(el) {
    try {
      chooseQuality(el);
      if (preference) return;
      var now = Date.now();
      var active = cinemaModeEnabled && el && el.isConnected && el.tagName === 'VIDEO' &&
        !el.paused && !el.ended && !el.seeking && !el.error && isFinite(el.duration);
      var ahead = active ? bufferedAhead(el) : 0;
      if (qualityHold) {
        // Hysteresis avoids alternating between HD and SD on every segment.
        var age = now - qualityHold.since;
        if (!active || qualityHold.el !== el || qualityHold.src !== el.currentSrc ||
            (age >= 8000 && ahead >= 6) || age >= 30000) {
          var release = qualityHold.release;
          qualityHold = null;
          qualityGraceUntil = now + 3000;
          release();
        }
        return;
      }
      if (!active || now < qualityGraceUntil || el.currentTime < 3 || el.duration - el.currentTime < 6 ||
          ahead >= 1.5 || (el.readyState >= 3 && ahead === 0)) return;
      var restore = limitQuality(el);
      if (restore) qualityHold = { el: el, src: el.currentSrc, since: now, release: restore };
    } catch (e) { /* Site-owned players can disappear during navigation. */ }
  }

  function ensureAudible(el) {
    if (!forceAudible || !el || (el !== primary && pickPrimary() !== el)) return;
    try {
      if (el.muted) el.muted = false;
      if (typeof el.volume === 'number' && el.volume < 1.0) el.volume = 1.0;
    } catch (e) {
      log('site volume control unavailable: ' + e);
    }

    // Some HTML5 players re-apply mute/volume after their own UI initializes.
    // Retry briefly after user selects the video for the room, then stop enforcing
    // it so a user's later volume choice remains respected.
    var tries = 0;
    function retry() {
      if (!forceAudible || !el.isConnected || tries++ >= 12) return;
      try {
        if (el.muted) el.muted = false;
        if (typeof el.volume === 'number' && el.volume < 1.0) el.volume = 1.0;
      } catch (e) {}
      setTimeout(retry, 250);
    }
    setTimeout(retry, 250);
  }

  function attach(el) {
    for (var i = 0; i < hooked.length; i++) if (hooked[i].el === el) return;
    var meta = { playWrapped: false };
    hooked.push({ el: el, meta: meta });
    ensureAudible(el);

    function changed() {
      if (pickPrimary() === el) {
        ensureAudible(el);
        report('state', true);
      }
    }

    el.addEventListener('pause', function () { recoverInterruption(el); }, true);
    ['ended', 'emptied', 'error'].forEach(function (event) {
      el.addEventListener(event, function () {
        if (playbackGuard && playbackGuard.el === el) cancelRecovery();
      }, true);
    });
    el.addEventListener('seeking', function () {
      if (primary === el) {
        qualityGraceUntil = Date.now() + 3000;
      }
    }, true);
    ['play', 'pause', 'playing', 'ended', 'ratechange', 'volumechange'].forEach(function (ev) {
      el.addEventListener(ev, changed, true);
    });
    ['seeking', 'seeked', 'waiting', 'stalled'].forEach(function (ev) {
      el.addEventListener(ev, changed, true);
    });
    el.addEventListener('timeupdate', function () {
      if (pickPrimary() !== el) return;
      // Throttle: timeupdate fires ~4x/sec, we only need 1x/sec upward.
      var now = Date.now();
      if (now - lastReport < 1000) return;
      lastReport = now;
      report('tick', false);
    }, true);

    // Let scan() select the primary and immediately publish its position.
    post('hook', { hooks: hooked.length });
  }

  function restoreFocusMarks() {
    var marked = document.querySelectorAll(
      '[data-cinesync-active="true"], [data-cinesync-active-frame="true"], [data-cinesync-keep="true"]'
    );
    for (var i = 0; i < marked.length; i++) {
      marked[i].removeAttribute('data-cinesync-active');
      marked[i].removeAttribute('data-cinesync-active-frame');
      marked[i].removeAttribute('data-cinesync-keep');
    }
    cinemaFocusTarget = null;
    cinemaFocusKind = '';
  }

  function clearCinemaModeStyle() {
    try {
      var style = document.getElementById(cinemaStyleId);
      if (style && style.parentNode) style.parentNode.removeChild(style);
      restoreFocusMarks();
    } catch (e) { log('cinema restore failed: ' + e); }
  }

  function notifyParent(active) {
    if (isMainFrame) return;
    active = !!active;
    if (lastParentNotice === active) return;
    lastParentNotice = active;
    try {
      if (window.parent && window.parent !== window) {
        window.parent.postMessage({ cinesyncFrameLink: FRAME_LINK, active: active }, '*');
      }
    } catch (e) { lastParentNotice = null; }
  }

  function applyCinemaMode() {
    try {
      if (!cinemaModeEnabled) {
        clearCinemaModeStyle();
        reportCinemaAvailability(false);
        notifyParent(false);
        return false;
      }

      var el = primary && primary.isConnected ? primary : pickPrimary();
      if (el && el.tagName !== 'VIDEO') el = null;
      var frame = childPlayerFrame;
      if (frame && (!frame.isConnected || !frame.contentWindow)) {
        childPlayerFrame = null;
        frame = null;
      }
      var kind = el ? 'video' : (frame ? 'frame' : '');
      var focus = el || frame;
      if (!focus) {
        clearCinemaModeStyle();
        reportCinemaAvailability(false);
        notifyParent(false);
        return false;
      }

      if (cinemaFocusKind !== kind || cinemaFocusTarget !== focus) {
        restoreFocusMarks();
        if (kind === 'video') {
          el.setAttribute('data-cinesync-active', 'true');
        } else {
          frame.setAttribute('data-cinesync-active-frame', 'true');
        }
        // Keep the active video or player iframe and its ancestor chain rendered;
        // suppress unrelated page branches without marking the document itself
        // as backgrounded.
        var ancestor = focus;
        while (ancestor && ancestor !== document.documentElement) {
          ancestor.setAttribute('data-cinesync-keep', 'true');
          ancestor = ancestor.parentElement;
        }
        cinemaFocusKind = kind;
        cinemaFocusTarget = focus;
      }

      if (!document.getElementById(cinemaStyleId)) {
        var style = document.createElement('style');
        style.id = cinemaStyleId;
        // Avoid visibility:hidden/opacity on the page or video ancestors:
        // video sites use visibility/intersection checks and can pause when
        // hidden/obscured. Fixed positioning makes the player cover the
        // wrapper page even when it lives in a nested iframe.
        style.textContent =
          'html,body{width:100%!important;height:100%!important;margin:0!important;padding:0!important;overflow:hidden!important;background:#000!important;}' +
          '[data-cinesync-keep="true"]:not(video):not(iframe){visibility:visible!important;transform:none!important;contain:none!important;clip-path:none!important;filter:none!important;perspective:none!important;}' +
          '[data-cinesync-keep="true"] > :not([data-cinesync-keep="true"]){opacity:0!important;pointer-events:none!important;}' +
          'video[data-cinesync-active="true"]{' +
            'display:block!important;visibility:visible!important;position:fixed!important;inset:0!important;' +
            'width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;' +
            'margin:0!important;object-fit:contain!important;object-position:center!important;background:#000!important;z-index:2147483647!important;' +
          '}' +
          'iframe[data-cinesync-active-frame="true"]{' +
            'display:block!important;visibility:visible!important;position:fixed!important;inset:0!important;' +
            'width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;' +
            'margin:0!important;border:0!important;opacity:1!important;background:#000!important;z-index:2147483646!important;' +
          '}';
        (document.head || document.documentElement).appendChild(style);
      }
      reportCinemaAvailability(true);
      notifyParent(true);
      return true;
    } catch (e) {
      log('cinema mode failed: ' + e);
      reportCinemaAvailability(false);
      notifyParent(false);
      return false;
    }
  }

  function clearCinemaWatchdog() {
    if (cinemaWatchdog) clearTimeout(cinemaWatchdog);
    cinemaWatchdog = null;
  }

  function reportCinemaAvailability(available) {
    if (available) clearCinemaWatchdog();
    var state = (cinemaModeEnabled ? 'on:' : 'off:') + (available ? 'yes' : 'no');
    if (state === lastCinemaReport) return;
    lastCinemaReport = state;
    cinemaAvailable = available;
    post('cinema', { enabled: cinemaModeEnabled, available: available });
  }

  function scan() {
    try {
      var all = document.querySelectorAll('video,audio');
      for (var i = 0; i < all.length; i++) attach(all[i]);
      var p = pickPrimary();
      if (p && p !== primary) {
        primary = p;
        ensureAudible(p);
        report('primary', true);
      }
      adaptQuality(p);
      applyCinemaMode();
    } catch (e) { log('scan failed: ' + e); }
  }

  // ── reporting ──────────────────────────────────────────────────────────
  function snapshot() {
    var el = primary;
    if (!el || !el.isConnected) el = pickPrimary();
    if (!el) return null;
    primary = el;
    var options = cinemaModeEnabled && renditions(el);
    var ahead = null;
    try { if (el.buffered.length) ahead = Math.round(bufferedAhead(el) * 1000); } catch (e) {}
    return {
      pos: Math.round((el.currentTime || 0) * 1000),
      dur: Math.round((el.duration && isFinite(el.duration) ? el.duration : 0) * 1000),
      paused: !!el.paused,
      ended: !!el.ended,
      bufferMs: ahead,
      heights: options ? options.heights : [],
      quality: preference && manualHeight || 0,
      rgb: swatch(el),
      pictureAspect: cinemaAvailable && el.videoHeight ? el.videoWidth / el.videoHeight : 0,
      rate: el.playbackRate || 1.0,
      stalled: !el.paused && !el.ended && !el.seeking && el.readyState < 3,
      hooks: hooked.length,
      score: score(el)
    };
  }

  function report(kind, force) {
    var s = snapshot();
    if (!s) { post('missing', { reason: 'no_video' }); return; }
    if (s.stalled !== lastStalled) {
      lastStalled = s.stalled;
      post('buffering', { stalled: s.stalled });
    }
    post(kind, s);
  }

  // ── command surface ────────────────────────────────────────────────────
  function withMedia(fn) {
    var el = primary;
    if (!el || !el.isConnected) el = pickPrimary();
    if (!el) { post('missing', { reason: 'no_video' }); return false; }
    primary = el;
    try { fn(el); return true; } catch (e) { log('command failed: ' + e); return false; }
  }

  var api = {
    getState: function () { return JSON.stringify(snapshot() || {}); },
    rememberPlayback: rememberPlayback,

    setQuality: function (height) {
      withMedia(function (el) {
        var options = renditions(el);
        if (height && (!options || options.heights.indexOf(height) < 0)) return;
        releasePreference(); manualHeight = height || 0;
        chooseQuality(el); report('state', true);
      });
    },

    watchOptions: function (saveData, glow) {
      if (lowData !== !!saveData) { releasePreference(); manualHeight = 0; }
      lowData = !!saveData; ambient = !!glow;
      chooseQuality(primary);
    },

    setForceAudible: function (enabled) {
      forceAudible = !!enabled;
      var el = primary && primary.isConnected ? primary : pickPrimary();
      ensureAudible(el);
      return forceAudible;
    },

    setCinemaMode: function (enabled) {
      cinemaModeEnabled = !!enabled;
      clearCinemaWatchdog();
      if (!cinemaModeEnabled) {
        cancelRecovery();
        adaptQuality(null);
      }
      if (cinemaModeEnabled) {
        cinemaWatchdog = setTimeout(function () {
          cinemaWatchdog = null;
          if (cinemaModeEnabled && !cinemaAvailable) {
            post('cinemaUnavailable', { reason: 'player_not_accessible' });
          }
        }, 8000);
      }
      var applied = applyCinemaMode();
      if (applied) clearCinemaWatchdog();
      return applied;
    },

    play: function () {
      withMedia(function (el) {
        guardPlayback(el);
        ensureAudible(el);
        var p = el.play();
        if (p && p.catch) p.catch(function (e) {
          post('blocked', { reason: String(e) });
        });
      });
    },

    pause: function () {
      cancelRecovery();
      withMedia(function (el) {
        el.pause();
        report('state', true);
      });
    },

    playAt: function (ms) {
      withMedia(function (el) {
        guardPlayback(el);
        ensureAudible(el);
        var t = Math.max(0, ms / 1000);
        if (Math.abs(el.currentTime - t) > 1.5) el.currentTime = t;
        var p = el.play();
        if (p && p.catch) p.catch(function (e) {
          post('blocked', { reason: String(e) });
        });
      });
    },

    pauseAt: function (ms) {
      cancelRecovery();
      withMedia(function (el) {
        el.pause();
        var t = Math.max(0, ms / 1000);
        if (Math.abs(el.currentTime - t) > 0.4) el.currentTime = t;
      });
    },

    seekTo: function (ms, resume) {
      cancelRecovery();
      withMedia(function (el) {
        if (!resume && !el.paused) el.pause();
        el.currentTime = Math.max(0, ms / 1000);
        if (resume) {
          guardPlayback(el);
          ensureAudible(el);
          var p = el.play();
          if (p && p.catch) p.catch(function () {});
        }
        report('state', true);
      });
    },

    setRate: function (rate) {
      withMedia(function (el) {
        userRate = rate;
        el.playbackRate = rate;
      });
    },

    // Used by the drift controller: temporary rate, restored later.
    nudge: function (rate) { withMedia(function (el) { el.playbackRate = rate; }); },

    restoreRate: function () { withMedia(function (el) { el.playbackRate = userRate; }); }
  };

  function handleNativeCommand(event) {
    try {
      if (!event || typeof event.data !== 'string') return;
      var message = JSON.parse(event.data);
      switch (message.command) {
        case 'play': api.play(); break;
        case 'pause': api.pause(); break;
        case 'playAt': api.playAt(message.positionMs); break;
        case 'pauseAt': api.pauseAt(message.positionMs); break;
        case 'seekTo': api.seekTo(message.positionMs, !!message.resumePlaying); break;
        case 'setRate': api.setRate(message.rate); break;
        case 'setQuality': api.setQuality(message.height); break;
        case 'watchOptions': api.watchOptions(message.lowData, message.glow); break;
        case 'setCinemaMode': api.setCinemaMode(!!message.enabled); break;
        case 'rememberPlayback': rememberPlayback(); break;
        case 'setForceAudible': api.setForceAudible(!!message.enabled); break;
        case 'getState': report('state', true); break;
      }
    } catch (e) { log('native command failed: ' + e); }
  }

  if (BRIDGE && typeof BRIDGE.addEventListener === 'function') {
    BRIDGE.addEventListener('message', handleNativeCommand);
  }

  try {
    Object.defineProperty(window, KEY, { value: true, enumerable: false });
    Object.defineProperty(window, '__cinesync', {
      value: Object.freeze(api),
      enumerable: false
    });
  } catch (e) {
    window.__cinesync = api;
  }

  // ── lifecycle ──────────────────────────────────────────────────────────
  scan();
  // Re-scan for late-created players (most SPA players attach after load).
  // Do not stop scanning on beforeunload: a blocked app-link navigation can
  // fire it while the WebView stays on the page, and the real player may only
  // appear after that. The interval disappears with the JS context on a real
  // navigation.
  var interval = setInterval(scan, 500);
  // Back off once we're clearly on a page with a working player.
  setTimeout(function () {
    if (primary) { clearInterval(interval); interval = setInterval(scan, 2000); }
  }, 15000);

  post('ready', { hooks: hooked.length });
})();
