// VidBoost TV: low-RAM tuned buffer, ES2024 polyfills & quality engine for 1 GB Android TV.
// Runs at document_start in main frame and video iframes.
(function () {
  if (window.__vidboost) return;
  window.__vidboost = true;

  // ---------- 0. ES2023/ES2024 Polyfills for TV's Chromium 113 WebView ----------
  // Fixes primesrc.me ("Object.groupBy is not a function") and modern embed players!
  if (typeof Object.groupBy !== 'function') {
    Object.groupBy = function (items, cb) {
      var obj = Object.create(null);
      var i = 0;
      for (var item of items) {
        var key = cb(item, i++);
        if (Object.prototype.hasOwnProperty.call(obj, key)) obj[key].push(item);
        else obj[key] = [item];
      }
      return obj;
    };
  }
  if (typeof Map === 'function' && typeof Map.groupBy !== 'function') {
    Map.groupBy = function (items, cb) {
      var m = new Map();
      var i = 0;
      for (var item of items) {
        var key = cb(item, i++);
        var arr = m.get(key);
        if (arr) arr.push(item);
        else m.set(key, [item]);
      }
      return m;
    };
  }
  if (typeof Promise.withResolvers !== 'function') {
    Promise.withResolvers = function () {
      var resolve, reject;
      var promise = new Promise(function (res, rej) { resolve = res; reject = rej; });
      return { promise: promise, resolve: resolve, reject: reject };
    };
  }
  if (typeof Array.prototype.toSorted !== 'function') {
    Array.prototype.toSorted = function (cmp) { return this.slice().sort(cmp); };
  }
  if (typeof Array.prototype.toReversed !== 'function') {
    Array.prototype.toReversed = function () { return this.slice().reverse(); };
  }
  if (typeof Array.prototype.toSpliced !== 'function') {
    Array.prototype.toSpliced = function () {
      var copy = this.slice();
      copy.splice.apply(copy, arguments);
      return copy;
    };
  }
  if (typeof Array.prototype.with !== 'function') {
    Array.prototype.with = function (idx, val) {
      var copy = this.slice();
      var i = idx < 0 ? copy.length + idx : idx;
      if (i < 0 || i >= copy.length) throw new RangeError('Invalid index');
      copy[i] = val;
      return copy;
    };
  }
  if (typeof Array.prototype.findLast !== 'function') {
    Array.prototype.findLast = function (fn, thisArg) {
      for (var i = this.length - 1; i >= 0; i--) {
        if (fn.call(thisArg, this[i], i, this)) return this[i];
      }
      return undefined;
    };
  }
  if (typeof Array.prototype.findLastIndex !== 'function') {
    Array.prototype.findLastIndex = function (fn, thisArg) {
      for (var i = this.length - 1; i >= 0; i--) {
        if (fn.call(thisArg, this[i], i, this)) return i;
      }
      return -1;
    };
  }

  var DEF = {
    enabled: true,
    buffer: 60,           // seconds ahead (sweet spot for 1 GB TV)
    maxBytes: 50000000,   // 50 MB hard MSE ceiling so lmkd doesn't kill WebView
    backBuffer: 20,       // 20s behind playhead (instant 10s rewind without wasting 100 MB)
    cap: 720,             // 720p default cap on 1 GB TV; changeable live from TV menu
    hud: true,
    startLow: false
  };

  var currentCfg = Object.assign({}, DEF, window.__vidboostCfg || {});
  var players = [];
  var stalls = 0;
  var trimmed = false;

  function cfg() {
    return currentCfg;
  }

  function forwardToChildFrames(msg) {
    try {
      var frames = document.querySelectorAll('iframe');
      for (var i = 0; i < frames.length; i++) {
        try {
          if (frames[i].contentWindow) frames[i].contentWindow.postMessage(msg, '*');
        } catch (e) {}
      }
    } catch (e) {}
  }

  // ---------- hls.js (used by almost all streaming embeds) ----------
  function tuneHlsConfig(c) {
    c = c || {};
    var s = cfg();
    if (!s.enabled) return c;
    var targetBuf = trimmed ? Math.min(30, s.buffer) : s.buffer;
    var maxBytes = trimmed ? Math.min(30000000, s.maxBytes) : s.maxBytes;
    var backBuf = trimmed ? Math.min(8, s.backBuffer) : s.backBuffer;

    return Object.assign({}, c, {
      maxBufferLength: Math.min(18, targetBuf),           // short at first so ABR settles quickly
      maxMaxBufferLength: Math.max(90, targetBuf + 30),
      maxBufferSize: maxBytes,                            // strict byte cap for 1 GB RAM TV
      backBufferLength: backBuf,                          // small back buffer prevents OOM
      startLevel: s.startLow ? 0 : -1,
      abrEwmaDefaultEstimate: 2200000,
      abrBandWidthFactor: 0.8,                            // drop quality early before stalling
      abrBandWidthUpFactor: 0.55,                         // only climb when bandwidth is steady
      abrEwmaSlowVoD: 12,
      abrEwmaFastVoD: 4,
      startFragPrefetch: true,
      fragLoadingMaxRetry: 8,
      fragLoadingRetryDelay: 500,
      fragLoadingMaxRetryTimeout: 8000,
      manifestLoadingMaxRetry: 6,
      levelLoadingMaxRetry: 6,
      nudgeMaxRetry: 10,
      maxBufferHole: 0.5,
      highBufferWatchdogPeriod: 2,
      lowLatencyMode: false
    });
  }

  function applyCap(h) {
    var s = cfg();
    if (!h || !h.levels || !h.levels.length) return;
    if (!s.enabled || !s.cap) {
      if (h.autoLevelCapping !== -1) h.autoLevelCapping = -1;
      return;
    }
    var idx = -1;
    for (var i = 0; i < h.levels.length; i++) {
      var lv = h.levels[i];
      if ((lv.height || 0) > 0 && lv.height <= s.cap) idx = i;
    }
    if (idx < 0) idx = 0; // fallback to lowest level if all exceed cap
    if (h.autoLevelCapping !== idx) h.autoLevelCapping = idx;
    if (h.currentLevel > idx) h.nextLevel = idx;
  }

  function applyLiveBuffer(h) {
    var s = cfg();
    if (!h || !h.config || !s.enabled) return;
    var targetBuf = trimmed ? Math.min(30, s.buffer) : s.buffer;
    var maxBytes = trimmed ? Math.min(30000000, s.maxBytes) : s.maxBytes;
    var backBuf = trimmed ? Math.min(8, s.backBuffer) : s.backBuffer;
    h.config.maxBufferLength = targetBuf;
    h.config.maxMaxBufferLength = Math.max(90, targetBuf + 30);
    h.config.maxBufferSize = maxBytes;
    h.config.backBufferLength = backBuf;
  }

  function wrapHls(H) {
    if (!H || H.__vb || typeof H !== 'function') return H;
    var VBHls = function (c) {
      var inst = new H(tuneHlsConfig(c));
      players.push({ type: 'hls', p: inst });
      var E = H.Events || {};
      var frags = 0;
      var grown = false;
      var netRetries = 0;
      var lastMediaRecover = 0;

      try {
        inst.on(E.MANIFEST_PARSED || 'hlsManifestParsed', function () {
          applyCap(inst);
        });

        // Grow buffer from 18s -> target only after ABR picks the right quality
        inst.on(E.FRAG_LOADED || 'hlsFragLoaded', function () {
          netRetries = 0;
          if (grown || ++frags < 5) return;
          var levelsLen = inst.levels ? inst.levels.length : 0;
          var top = inst.autoLevelCapping >= 0 ? inst.autoLevelCapping : Math.max(0, levelsLen - 1);
          if (inst.loadLevel >= top || frags >= 14) {
            grown = true;
            applyLiveBuffer(inst);
          }
        });

        // Self-healing error recovery instead of freezing playback
        inst.on(E.ERROR || 'hlsError', function (_, d) {
          if (!d || !d.fatal) return;
          if (d.type === 'networkError' && netRetries < 6) {
            netRetries++;
            var delay = Math.min(4000, 700 * netRetries);
            setTimeout(function () {
              try { inst.startLoad(); } catch (e) {}
            }, delay);
          } else if (d.type === 'mediaError') {
            var now = Date.now();
            if (now - lastMediaRecover > 5000) {
              lastMediaRecover = now;
              try { inst.recoverMediaError(); } catch (e) {}
            }
          }
        });
      } catch (e) {}

      return inst;
    };

    try {
      VBHls.prototype = H.prototype;
      Object.getOwnPropertyNames(H).forEach(function (k) {
        if (k !== 'prototype' && k !== 'length' && k !== 'name') {
          try { VBHls[k] = H[k]; } catch (e) {}
        }
      });
    } catch (e) {}
    VBHls.__vb = true;
    return VBHls;
  }

  var _Hls;
  try {
    Object.defineProperty(window, 'Hls', {
      configurable: true,
      get: function () { return _Hls; },
      set: function (v) { _Hls = wrapHls(v); }
    });
  } catch (e) {}

  // ---------- Video.js (VHS) ----------
  var _vjs;
  function tuneVjs(v) {
    try {
      var V = v && (v.Vhs || v.VhsHandler);
      var s = cfg();
      if (V && s.enabled) {
        V.GOAL_BUFFER_LENGTH = Math.min(30, s.buffer);
        V.MAX_GOAL_BUFFER_LENGTH = s.buffer;
        V.BANDWIDTH_VARIANCE = 1.4;
      }
    } catch (e) {}
    return v;
  }
  try {
    Object.defineProperty(window, 'videojs', {
      configurable: true,
      get: function () { return _vjs; },
      set: function (v) { _vjs = tuneVjs(v); }
    });
  } catch (e) {}

  // ---------- Shaka Player ----------
  var _shaka;
  function tuneShaka(sh) {
    try {
      var P = sh && sh.Player;
      if (!P || P.prototype.__vb) return sh;
      var origLoad = P.prototype.load;
      P.prototype.load = function () {
        var s = cfg();
        if (s.enabled) {
          var conf = {
            streaming: {
              bufferingGoal: trimmed ? Math.min(30, s.buffer) : s.buffer,
              rebufferingGoal: 3,
              bufferBehind: trimmed ? Math.min(8, s.backBuffer) : s.backBuffer,
              retryParameters: { maxAttempts: 8, baseDelay: 500 }
            }
          };
          if (s.cap > 0) conf.restrictions = { maxHeight: s.cap };
          try { this.configure(conf); } catch (e) {}
          players.push({ type: 'shaka', p: this });
        }
        return origLoad.apply(this, arguments);
      };
      P.prototype.__vb = true;
    } catch (e) {}
    return sh;
  }
  try {
    Object.defineProperty(window, 'shaka', {
      configurable: true,
      get: function () { return _shaka; },
      set: function (v) { _shaka = tuneShaka(v); }
    });
  } catch (e) {}

  // ---------- Never start movies muted (override autoplay-mute tricks used by embed players) ----------
  function forceUnmute(v) {
    if (!v) return;
    try {
      v.removeAttribute('muted');
      v.defaultMuted = false;
      if (v.muted) v.muted = false;
      if (v.volume < 0.05) v.volume = 1.0;
    } catch (e) {}
  }

  try {
    var origPlay = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function () {
      forceUnmute(this);
      return origPlay.apply(this, arguments);
    };
  } catch (e) {}

  // ---------- Plain <video> elements ----------
  var seenVideos = typeof WeakSet === 'function' ? new WeakSet() : null;
  function tuneVideo(v) {
    if (!v) return;
    if (seenVideos) {
      if (seenVideos.has(v)) return;
      seenVideos.add(v);
    } else if (v.__vbSeen) {
      return;
    } else {
      v.__vbSeen = true;
    }
    var src = v.currentSrc || v.src || '';
    if (cfg().enabled && src && src.indexOf('blob:') !== 0) {
      v.preload = 'auto';
    }
    var attachedAt = Date.now();
    forceUnmute(v);
    v.addEventListener('loadedmetadata', function () { forceUnmute(v); });
    v.addEventListener('canplay', function () { forceUnmute(v); });
    v.addEventListener('play', function () { forceUnmute(v); });
    v.addEventListener('playing', function () { forceUnmute(v); });
    // Guard against player scripts re-muting immediately after startup
    v.addEventListener('volumechange', function () {
      if ((Date.now() - attachedAt < 8000 || v.currentTime < 3) && (v.muted || v.volume === 0)) {
        forceUnmute(v);
      }
    });
    v.addEventListener('waiting', function () {
      if (v.currentTime > 1) {
        stalls++;
        updateHud();
      }
    });
    ensureHud();
  }

  // ---------- Auto-dismiss embed click-to-load splash gates (e.g. primesrc.me a.spla, big play overlays) ----------
  // Eliminates needing an extra click (and prevents popunder href on target="_blank") so Play starts right away!
  var splaClicked = false;
  var bootAt = Date.now();
  function tryAutoStartEmbed() {
    if (splaClicked || Date.now() - bootAt > 12000) return;
    try {
      var spla = document.querySelector('a.spla');
      if (spla) {
        splaClicked = true;
        try {
          spla.removeAttribute('target');
          spla.setAttribute('href', 'javascript:void(0)');
        } catch (e) {}
        setTimeout(function () {
          try { spla.click(); } catch (e) {}
        }, 300);
        return;
      }
      // Common HTML5 player centered big-play overlays (Video.js, Plyr, JWPlayer) when video hasn't started
      var v = mainVideo();
      if (v && !v.paused && v.currentTime > 0.2) {
        splaClicked = true;
        return;
      }
      var bigPlay = document.querySelector('.vjs-big-play-button, .plyr__control--overlaid, .jw-display-icon-container');
      if (bigPlay) {
        var br = bigPlay.getBoundingClientRect();
        if (br.width >= 36 && br.height >= 36) {
          splaClicked = true;
          setTimeout(function () {
            try { bigPlay.click(); } catch (e) {}
          }, 350);
        }
      }
    } catch (e) {}
  }

  function scanVideos() {
    try {
      tryAutoStartEmbed();
      var vids = document.querySelectorAll('video');
      for (var i = 0; i < vids.length; i++) tuneVideo(vids[i]);
    } catch (e) {}
  }

  try {
    new MutationObserver(scanVideos).observe(document.documentElement || document, {
      childList: true,
      subtree: true
    });
  } catch (e) {}
  if (document.readyState !== 'loading') scanVideos();
  else document.addEventListener('DOMContentLoaded', scanVideos);

  // ---------- Popunder guard ----------
  try {
    var origOpen = window.open;
    window.open = function () {
      if (cfg().enabled) return null;
      return origOpen.apply(this, arguments);
    };
  } catch (e) {}

  // ---------- Local <video> media control (works inside cross-origin iframes too!) ----------
  function mainVideo() {
    var vids = document.querySelectorAll('video');
    var best = null;
    var bestScore = -1;
    for (var i = 0; i < vids.length; i++) {
      var v = vids[i];
      var area = (v.clientWidth || 0) * (v.clientHeight || 0);
      if (!v.paused && area > 0) return v;
      if (area > bestScore) { bestScore = area; best = v; }
    }
    return best;
  }

  function handleMediaAction(action) {
    var v = mainVideo();
    if (!v) return false;
    try {
      if (action === 'play') { v.play(); return true; }
      if (action === 'pause') { v.pause(); return true; }
      if (action === 'toggle') { if (v.paused) v.play(); else v.pause(); return true; }
      if (action === 'ff') { v.currentTime = Math.min(v.duration || (v.currentTime + 10), v.currentTime + 10); return true; }
      if (action === 'rew') { v.currentTime = Math.max(0, v.currentTime - 10); return true; }
      if (action === 'stop') { v.pause(); v.currentTime = 0; return true; }
      if (action === 'fullscreen') {
        if (document.fullscreenElement) {
          if (document.exitFullscreen) document.exitFullscreen();
          return true;
        }
        var target = v.parentElement && v.parentElement.clientWidth >= v.clientWidth ? v.parentElement : v;
        if (target.requestFullscreen) { target.requestFullscreen(); return true; }
        if (v.requestFullscreen) { v.requestFullscreen(); return true; }
        if (v.webkitRequestFullscreen) { v.webkitRequestFullscreen(); return true; }
        if (v.webkitEnterFullscreen) { v.webkitEnterFullscreen(); return true; }
      }
    } catch (e) {}
    return false;
  }

  // ---------- Compact TV-friendly HUD (non-blocking pointer-events:none) ----------
  var hud = null;
  var hudTimer = null;

  function fmt(sec) {
    sec = Math.max(0, Math.round(sec));
    var m = Math.floor(sec / 60);
    var s = sec % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }

  function ensureHud() {
    if (hud || !document.documentElement) return;
    hud = document.createElement('div');
    hud.style.cssText =
      'position:fixed;top:12px;left:14px;z-index:2147483647;' +
      'font:13px/1.4 monospace;background:rgba(10,14,23,0.78);color:#d7e4f8;' +
      'padding:5px 10px;border-radius:6px;border:1px solid rgba(0,229,255,0.35);' +
      'user-select:none;pointer-events:none;display:none;';
    document.documentElement.appendChild(hud);
    hudTimer = setInterval(updateHud, 1200);
  }

  function updateHud() {
    if (!hud) return;
    var s = cfg();
    var v = mainVideo();
    if (!v || !s.hud || !s.enabled || v.clientWidth < 200) {
      hud.style.display = 'none';
      return;
    }
    hud.style.display = 'block';
    try {
      if (document.fullscreenElement && hud.parentNode !== document.fullscreenElement) {
        document.fullscreenElement.appendChild(hud);
      } else if (!document.fullscreenElement && hud.parentNode !== document.documentElement) {
        document.documentElement.appendChild(hud);
      }
    } catch (e) {}

    var ahead = 0;
    try {
      for (var i = 0; i < v.buffered.length; i++) {
        if (v.buffered.start(i) <= v.currentTime + 0.5 && v.buffered.end(i) > v.currentTime) {
          ahead = v.buffered.end(i) - v.currentTime;
        }
      }
    } catch (e) {}

    var bw = '';
    var loading = '';
    for (var j = 0; j < players.length; j++) {
      var item = players[j];
      if (item.type !== 'hls') continue;
      var p = item.p;
      applyCap(p);
      if (p.bandwidthEstimate) bw = (p.bandwidthEstimate / 1e6).toFixed(1) + ' Mbps';
      var lv = p.levels && p.levels[p.loadLevel];
      if (lv && lv.height && lv.height !== v.videoHeight) loading = ' \u2192 ' + lv.height + 'p';
    }

    var col = ahead > 25 ? '#7ef29a' : (ahead > 8 ? '#ffd875' : '#ff7b8a');
    var capStr = s.cap ? (' \u00b7 cap ' + s.cap + 'p') : '';
    var ramStr = trimmed ? ' \u00b7 LOW-RAM' : '';
    hud.innerHTML =
      '<b style="color:#00e5ff">VidBoost</b> ' +
      'buf <b style="color:' + col + '">' + fmt(ahead) + '</b>/' + fmt(trimmed ? Math.min(30, s.buffer) : s.buffer) +
      ' \u00b7 ' + (v.videoHeight ? v.videoHeight + 'p' : '-') + loading +
      (bw ? ' \u00b7 ' + bw : '') +
      ' \u00b7 stalls ' + stalls + capStr + ramStr;
  }

  function applyConfig(next) {
    currentCfg = Object.assign({}, currentCfg, next || {});
    for (var i = 0; i < players.length; i++) {
      var item = players[i];
      if (item.type === 'hls') {
        applyCap(item.p);
        applyLiveBuffer(item.p);
      } else if (item.type === 'shaka') {
        try {
          item.p.configure({
            streaming: {
              bufferingGoal: currentCfg.buffer,
              bufferBehind: currentCfg.backBuffer
            },
            restrictions: {
              maxHeight: currentCfg.cap > 0 ? currentCfg.cap : Infinity
            }
          });
        } catch (e) {}
      }
    }
    updateHud();
  }

  function applyMemoryTrim() {
    trimmed = true;
    for (var i = 0; i < players.length; i++) {
      if (players[i].type === 'hls') applyLiveBuffer(players[i].p);
    }
    updateHud();
  }

  // Receive live updates, media commands, and RAM trim notifications from MainActivity / parent
  window.addEventListener('message', function (ev) {
    var d = ev && ev.data;
    if (!d || typeof d !== 'object') return;
    if (d.__vb === 'cfg') {
      applyConfig(d.cfg);
      forwardToChildFrames(d);
    } else if (d.__vb === 'media') {
      handleMediaAction(d.action);
      forwardToChildFrames(d);
    } else if (d.__vb === 'trim') {
      applyMemoryTrim();
      forwardToChildFrames(d);
    }
  });

  // Expose top-frame entrypoints called by MainActivity.evaluateJavascript
  window.__vidboostApi = {
    update: function (next) {
      applyConfig(next);
      forwardToChildFrames({ __vb: 'cfg', cfg: currentCfg });
    },
    media: function (action) {
      var handled = handleMediaAction(action);
      forwardToChildFrames({ __vb: 'media', action: action });
      return handled;
    },
    trim: function () {
      applyMemoryTrim();
      forwardToChildFrames({ __vb: 'trim' });
    }
  };
})();
