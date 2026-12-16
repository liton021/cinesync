const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const agent = fs.readFileSync(path.join(__dirname, '../../main/assets/sync-agent.js'), 'utf8');

// A deterministic page clock lets us exercise the agent across several
// segments without depending on a public video service or network speed.
function makeVideo() {
  return Object.assign(new EventTarget(), {
    tagName: 'VIDEO', currentTime: 32, duration: 180, isConnected: true, paused: false,
    readyState: 4, currentSrc: 'blob:movie', buffered: { length: 1, start: () => 30, end: () => 48 },
    setAttribute() {}, play() { this.paused = false; },
    pause() { this.paused = true; this.dispatchEvent(new Event('pause')); },
  });
}

function page(options = {}) {
  let now = 0;
  let scan;
  let intervalId = 0;
  const timers = new Map();
  const messages = [];
  function setTimeout(fn, delay) {
    timers.set(fn, now + delay);
    return fn;
  }
  function advance(elapsed) {
    now += elapsed;
    for (const [fn, due] of timers) {
      if (due > now) continue;
      timers.delete(fn);
      fn();
    }
  }
  const videos = [];
  const video = options.video === false ? null : makeVideo();
  if (video) videos.push(video);
  const document = Object.assign(new EventTarget(), {
    querySelectorAll: selector => selector === 'video,audio' ? videos : [],
    getElementById: () => null, createElement: () => ({}), head: { appendChild() {} },
  });
  const window = new EventTarget();
  window.CinesyncFrameBridge = {
    postMessage(raw) { messages.push(JSON.parse(raw)); },
    addEventListener() {},
  };
  vm.runInNewContext(agent, {
    window, document, Date: { now: () => now }, setTimeout, clearTimeout(fn) { timers.delete(fn); },
    setInterval(fn) { scan = fn; return ++intervalId; },
    clearInterval(id) { if (id === intervalId) scan = null; },
  });
  const api = window.__cinesync;
  api.setCinemaMode(true);
  const sample = (ahead, elapsed = 1000) => {
    now += elapsed;
    video.buffered.end = () => video.currentTime + ahead;
    scan();
  };
  const addVideo = () => {
    const added = makeVideo();
    videos.push(added);
    return added;
  };
  return {
    video, videos, addVideo, window, document, api, sample, advance, messages,
    runScan: () => scan && scan(),
    hasScanner: () => typeof scan === 'function',
  };
}

test('a site resize pause is repaired locally, explicit controls and the end of the movie win', () => {
  const { video, window, api, advance } = page();
  const rotate = () => window.dispatchEvent(new Event('resize'));
  rotate();
  video.pause();
  advance(200);
  assert.equal(video.paused, false);
  assert.equal(video.currentTime, 32);
  rotate();
  api.pauseAt(38000);
  advance(1000);
  assert.equal(video.paused, true);
  rotate();
  assert.equal(video.paused, true);
  api.play();
  rotate();
  video.ended = true;
  video.pause();
  advance(1000);
  assert.equal(video.paused, true);
});

test('a fresh Play survives repeated interruptions with a bounded retry budget', () => {
  const { video, api, advance } = page();
  api.pause();
  api.play();
  for (const delay of [200, 400, 900]) {
    video.pause();
    advance(delay);
    assert.equal(video.paused, false);
  }
  video.pause();
  advance(1200);
  assert.equal(video.paused, true);
  assert.equal(video.currentTime, 32);
});

test('queued recovery respects pause, input, visibility, source and navigation changes', () => {
  for (const cancel of [
    ({ api }) => api.pause(),
    ({ api }) => api.pauseAt(20000),
    ({ api }) => api.seekTo(21000, false),
    ({ api }) => api.setCinemaMode(false),
    ({ document }) => document.dispatchEvent(new Event('pointerdown')),
    ({ document }) => { document.hidden = true; },
    ({ video }) => { video.currentSrc = 'blob:different'; },
    ({ video }) => { video.isConnected = false; },
  ]) {
    const fixture = page();
    fixture.api.rememberPlayback();
    fixture.video.pause();
    cancel(fixture);
    fixture.advance(1500);
    assert.equal(fixture.video.paused, true, cancel.toString());
  }
});

test('a canceled app-link beforeunload does not stop scanning for a late video', () => {
  const { window, api, messages, addVideo, runScan, hasScanner, advance } = page({ video: false });
  window.dispatchEvent(new Event('beforeunload'));
  assert.equal(hasScanner(), true);
  const video = addVideo();
  runScan();
  const state = JSON.parse(api.getState());
  assert.equal(state.hooks, 1);
  assert.equal(state.paused, false);
  advance(8000);
  assert.equal(messages.some(message => message.type === 'cinemaUnavailable'), false);
  assert.equal(video.paused, false);
});

test('low decoder readiness while paused or seeking is not a room stall', () => {
  const { video, api } = page();
  const stalled = () => JSON.parse(api.getState()).stalled;
  video.readyState = 2;
  assert.equal(stalled(), true);
  video.seeking = true;
  assert.equal(stalled(), false);
  video.seeking = false;
  api.pause();
  assert.equal(stalled(), false);
});

test('HLS uses measured bandwidth only under pressure and regains full auto after recovery', () => {
  const { video, window, sample } = page();
  const hls = window.hls = {
    media: video, autoLevelCapping: -1, autoLevelEnabled: true, currentLevel: 3,
    levels: [400000, 1200000, 2500000, 5000000].map(bitrate => ({ bitrate })),
    bandwidthEstimate: 2000000,
  };
  sample(15);
  assert.equal(hls.autoLevelCapping, -1);
  sample(0.7);
  assert.equal(hls.autoLevelCapping, 1);
  sample(7);
  assert.equal(hls.autoLevelCapping, 1);
  sample(12, 9000);
  assert.equal(hls.autoLevelCapping, -1);
  hls.autoLevelEnabled = false;
  sample(0.5, 5000);
  assert.equal(hls.autoLevelCapping, -1);
  assert.equal(video.currentTime, 32);
  assert.equal(video.paused, false);
});

test('Video.js keeps lower renditions available, releases on exit and respects site selections', () => {
  const { video, window, sample, api } = page();
  const tracks = [3000000, 500000, 1500000].map(bitrate => ({ bitrate, enabled: true }));
  tracks.selectedIndex = 2;
  const player = { el: () => ({ contains: el => el === video }), qualityLevels: () => tracks };
  window.videojs = { getPlayers: () => ({ player }) };
  const enabled = () => tracks.map(t => t.enabled);
  window.dispatchEvent(new Event('resize'));
  sample(0.5);
  assert.deepEqual(enabled(), [true, true, true]);
  sample(0.5, 3000);
  assert.deepEqual(enabled(), [false, true, false]);
  api.setCinemaMode(false);
  assert.deepEqual(enabled(), [true, true, true]);
  tracks[1].enabled = false;
  api.setCinemaMode(true);
  sample(0.5, 5000);
  assert.deepEqual(enabled(), [true, false, true]);
});
