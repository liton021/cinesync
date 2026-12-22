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
  sample(0.3, 3000);
  assert.deepEqual(enabled(), [false, true, false]);
  api.setCinemaMode(false);
  assert.deepEqual(enabled(), [true, true, true]);
  tracks[1].enabled = false;
  api.setCinemaMode(true);
  sample(0.5, 5000);
  assert.deepEqual(enabled(), [true, false, true]);
});

test('manual HLS selection, data saver and Auto stay local without seeking', () => {
  const { window, video, api, sample } = page();
  const hls = window.hls = { media: video, autoLevelEnabled: true, autoLevelCapping: -1, currentLevel: 2,
    levels: [360, 480, 720].map(height => ({ height, bitrate: height * 1000 })) };
  assert.deepEqual(JSON.parse(api.getState()).heights, [360, 480, 720]);
  api.watchOptions(true, false);
  assert.equal(hls.autoLevelCapping, 1);
  api.setQuality(720); sample(0.2);
  assert.equal(hls.autoLevelCapping, -1);
  assert.equal(hls.nextLevel, 2);
  api.setQuality(1080);
  assert.equal(JSON.parse(api.getState()).quality, 720);
  api.setQuality(0);
  assert.equal(hls.nextLevel, -1);
  assert.equal(hls.autoLevelCapping, 1);
  api.watchOptions(false, false);
  assert.equal(hls.autoLevelCapping, -1);
  assert.equal(video.currentTime, 32);
  assert.equal(video.paused, false);
});

test('Video.js selection restores original tracks and rejects unavailable levels', () => {
  const { window, video, api } = page();
  const tracks = [1080, 360, 720].map(height => ({ height, enabled: true }));
  window.videojs = { getPlayers: () => ({ p: { el: () => ({ contains: el => el === video }), qualityLevels: () => tracks } }) };
  api.setQuality(720);
  assert.deepEqual(tracks.map(t => t.enabled), [false, false, true]);
  api.setQuality(0);
  assert.deepEqual(tracks.map(t => t.enabled), [true, true, true]);
  video.ended = true;
  assert.equal(JSON.parse(api.getState()).ended, true);
  window.videojs = null;
  assert.deepEqual(JSON.parse(api.getState()).heights, []);
});

test('ambient glow is opt-in and inaccessible sources stop sampling', () => {
  const { document, video, api, advance } = page();
  video.videoWidth = 900;
  let reads = 0;
  document.createElement = () => ({ getContext: () => ({ drawImage() {}, getImageData() {
    reads++; if (reads > 1) throw new Error('protected');
    return { data: Array(24).fill([44, 77, 99, 255]).flat() };
  } }) });
  const rgb = () => JSON.parse(api.getState()).rgb;
  assert.equal(rgb(), null);
  api.watchOptions(false, true);
  assert.equal(rgb(), 0x2c4d63);
  assert.equal(rgb(), 0x2c4d63);
  advance(1500);
  assert.equal(rgb(), null);
  advance(1500);
  assert.equal(rgb(), null);
  assert.equal(reads, 2);
});

test('nested player frames collapse wrapper pages around the video and restore them', () => {
  function element(tag, parent = null) {
    const attrs = {};
    return {
      tagName: tag.toUpperCase(), parentElement: parent, isConnected: true, contentWindow: null,
      setAttribute(name, value) { attrs[name] = String(value); },
      removeAttribute(name) { delete attrs[name]; },
      getAttribute(name) { return attrs[name] ?? null; },
      attrs,
    };
  }
  function frameDocument(video, children, focusables) {
    const styles = [];
    const document = Object.assign(new EventTarget(), {
      documentElement: focusables[0],
      head: {
        appendChild(style) { style.parentNode = document.head; styles.push(style); },
        removeChild(style) { const index = styles.indexOf(style); if (index >= 0) styles.splice(index, 1); },
      },
      createElement(tag) {
        return tag === 'style' ? { tagName: 'STYLE', id: '', textContent: '', parentNode: null } : {};
      },
      getElementById(id) { return styles.find(style => style.id === id) || null; },
      querySelectorAll(selector) {
        if (selector === 'video,audio') return video ? [video] : [];
        if (selector === 'iframe,frame') return children;
        if (selector.includes('data-cinesync')) {
          return focusables.filter(el => ['data-cinesync-active', 'data-cinesync-active-frame', 'data-cinesync-keep']
            .some(name => el.attrs[name] === 'true'));
        }
        return [];
      },
    });
    return document;
  }
  function frameWindow(topWindow) {
    const listeners = {};
    const window = {
      addEventListener(type, fn) { (listeners[type] ||= []).push(fn); },
      receive(data, source) { (listeners.message || []).forEach(fn => fn({ data, source })); },
      postMessage() {},
    };
    window.top = topWindow || window;
    window.parent = window;
    return window;
  }
  function mount(window, document) {
    let scan;
    const timers = new Map();
    let now = 0;
    vm.runInNewContext(agent, {
      window, document, Date: { now: () => now },
      setTimeout(fn, delay) { timers.set(fn, now + delay); return fn; },
      clearTimeout(fn) { timers.delete(fn); },
      setInterval(fn) { scan = fn; return 1; }, clearInterval() {},
    });
    return { api: window.__cinesync, scan: () => scan && scan() };
  }

  const topWindow = frameWindow();
  const midWindow = frameWindow(topWindow);
  const childWindow = frameWindow(topWindow);
  midWindow.parent = { postMessage(data) { topWindow.receive(data, midWindow); } };
  childWindow.parent = { postMessage(data) { midWindow.receive(data, childWindow); } };

  const topHtml = element('html');
  const topBody = element('body', topHtml);
  const topWrap = element('div', topBody);
  const topFrame = element('iframe', topWrap);
  const midHtml = element('html');
  const midBody = element('body', midHtml);
  const midWrap = element('div', midBody);
  const midFrame = element('iframe', midWrap);
  const childHtml = element('html');
  const childBody = element('body', childHtml);
  const childVideo = Object.assign(makeVideo(), {
    attrs: {},
    setAttribute(name, value) { this.attrs[name] = String(value); },
    removeAttribute(name) { delete this.attrs[name]; },
    getAttribute(name) { return this.attrs[name] ?? null; },
  });
  topFrame.contentWindow = midWindow;
  midFrame.contentWindow = childWindow;

  const top = mount(topWindow, frameDocument(null, [topFrame], [topHtml, topBody, topWrap, topFrame]));
  const mid = mount(midWindow, frameDocument(null, [midFrame], [midHtml, midBody, midWrap, midFrame]));
  const child = mount(childWindow, frameDocument(childVideo, [], [childHtml, childBody, childVideo]));

  top.api.setCinemaMode(true);
  mid.api.setCinemaMode(true);
  child.api.setCinemaMode(true);

  assert.equal(childVideo.getAttribute('data-cinesync-active'), 'true');
  assert.equal(midFrame.getAttribute('data-cinesync-active-frame'), 'true');
  assert.equal(topFrame.getAttribute('data-cinesync-active-frame'), 'true');
  assert.equal(midWrap.getAttribute('data-cinesync-keep'), 'true');
  assert.equal(topBody.getAttribute('data-cinesync-keep'), 'true');
  assert.equal(topWindow.__cinesync.getState(), '{}');

  child.api.setCinemaMode(false);
  assert.equal(childVideo.getAttribute('data-cinesync-active'), null);
  assert.equal(midFrame.getAttribute('data-cinesync-active-frame'), null);
  assert.equal(topFrame.getAttribute('data-cinesync-active-frame'), null);
  assert.equal(topWrap.getAttribute('data-cinesync-keep'), null);
});
