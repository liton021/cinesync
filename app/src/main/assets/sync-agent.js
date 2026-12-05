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

  var BRIDGE = window.CinesyncBridge || null;
  var lastReport = 0;
  var hooked = [];          // { el, meta }
  var primary = null;       // the element we consider "the player"
  var lastStalled = false;
  var userRate = 1.0;

  function post(type, payload) {
    try {
      if (!BRIDGE || typeof BRIDGE.onAgentEvent !== 'function') return;
      BRIDGE.onAgentEvent(JSON.stringify({ type: type, payload: payload || {} }));
    } catch (e) { /* never propagate */ }
  }

  function log(msg) {
    try {
      if (BRIDGE && typeof BRIDGE.log === 'function') BRIDGE.log('debug', String(msg));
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

  function attach(el) {
    for (var i = 0; i < hooked.length; i++) if (hooked[i].el === el) return;
    var meta = { playWrapped: false };
    hooked.push({ el: el, meta: meta });

    function changed() {
      if (pickPrimary() === el) report('state', true);
    }

    ['play', 'pause', 'playing', 'ended', 'ratechange'].forEach(function (ev) {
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

    report('hook', true);
  }

  function scan() {
    try {
      var all = document.querySelectorAll('video,audio');
      for (var i = 0; i < all.length; i++) attach(all[i]);
      var p = pickPrimary();
      if (p && p !== primary) {
        primary = p;
        report('primary', true);
      }
    } catch (e) { log('scan failed: ' + e); }
  }

  // ── reporting ──────────────────────────────────────────────────────────
  function snapshot() {
    var el = primary;
    if (!el || !el.isConnected) el = pickPrimary();
    if (!el) return null;
    primary = el;
    return {
      pos: Math.round((el.currentTime || 0) * 1000),
      dur: Math.round((el.duration && isFinite(el.duration) ? el.duration : 0) * 1000),
      paused: !!el.paused,
      rate: el.playbackRate || 1.0,
      stalled: el.readyState !== undefined && el.readyState < 3,
      hooks: hooked.length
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

    playAt: function (ms) {
      withMedia(function (el) {
        var t = Math.max(0, ms / 1000);
        if (Math.abs(el.currentTime - t) > 0.4) el.currentTime = t;
        var p = el.play();
        if (p && p.catch) p.catch(function (e) { post('blocked', { reason: String(e) }); });
      });
    },

    pauseAt: function (ms) {
      withMedia(function (el) {
        el.pause();
        var t = Math.max(0, ms / 1000);
        if (Math.abs(el.currentTime - t) > 0.4) el.currentTime = t;
      });
    },

    seekTo: function (ms, resume) {
      withMedia(function (el) {
        el.currentTime = Math.max(0, ms / 1000);
        if (resume) {
          var p = el.play();
          if (p && p.catch) p.catch(function () {});
        }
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
  var interval = setInterval(scan, 500);
  // Back off once we're clearly on a page with a working player.
  setTimeout(function () {
    if (primary) { clearInterval(interval); interval = setInterval(scan, 2000); }
  }, 15000);

  window.addEventListener('beforeunload', function () {
    try { clearInterval(interval); } catch (e) {}
  });

  post('ready', { hooks: hooked.length });
})();
