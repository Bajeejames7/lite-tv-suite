// Vidbox TV Spatial Navigation + GPU Turbo Engine (tuned for 1 GB ARMv7 OpenGL ES 2.0 TV)
(function () {
  if (window.__tvnav) return;
  window.__tvnav = true;

  var enabled = true;
  var startTime = Date.now();
  var currentEl = null;
  var ringEl = null;
  var ringRaf = 0;
  var scrollRaf = 0;
  var scrollAnim = null;

  // Unregister Vidbox's Workbox PWA service worker (it throws nonstop QuotaExceededError on 1 GB TV)
  try {
    if (navigator.serviceWorker && navigator.serviceWorker.getRegistrations) {
      navigator.serviceWorker.getRegistrations().then(function (regs) {
        for (var i = 0; i < regs.length; i++) regs[i].unregister();
      });
    }
    if (window.caches && caches.keys) {
      caches.keys().then(function (keys) {
        for (var i = 0; i < keys.length; i++) caches.delete(keys[i]);
      });
    }
  } catch (e) {}

  // ---------- 1. TV Turbo CSS (re-injectable if Next.js/React hydration clears <head>) ----------
  var TURBO_CSS = [
    // Kill backdrop-filter AND CSS blur filters (huge FPS killers on Mali-450 OpenGL ES 2.0)
    '*, *::before, *::after {',
    '  -webkit-backdrop-filter: none !important;',
    '  backdrop-filter: none !important;',
    '}',
    '[class*="blur-"], [class*="backdrop-blur"] {',
    '  -webkit-filter: none !important;',
    '  filter: none !important;',
    '}',
    'html, body { scroll-behavior: auto !important; overscroll-behavior: none !important; }',
    '*:focus { outline: none !important; }',
    '[class*="chat-widget"], [id*="chat-widget"], [class*="chatbot"], [id*="crisp"], [id*="tidio"], [id*="intercom"], iframe[title*="chat" i], button[aria-label*="chat" i], button[aria-label*="assistant" i], button[aria-label*="bot" i], button[aria-label*="ai" i] {',
    '  display: none !important;',
    '}',
    'iframe[src*="youtube.com/embed"], iframe[src*="youtube-nocookie.com/embed"] {',
    '  display: none !important;',
    '}',
    // True full-viewport Cinema Fullscreen (100% reliable on every embed server, zero gesture errors!)
    'html.__tv_fs, html.__tv_fs body { overflow: hidden !important; background: #000 !important; }',
    'html.__tv_fs .__tv_fs_anc {',
    '  position: static !important; transform: none !important; -webkit-transform: none !important;',
    '  filter: none !important; perspective: none !important; contain: none !important;',
    '  overflow: visible !important; z-index: auto !important; max-width: none !important; max-height: none !important;',
    '}',
    'html.__tv_fs iframe.__tv_fs_frame {',
    '  position: fixed !important; top: 0 !important; left: 0 !important; right: 0 !important; bottom: 0 !important;',
    '  width: 100vw !important; height: 100vh !important; max-width: none !important; max-height: none !important;',
    '  margin: 0 !important; padding: 0 !important; border: 0 !important; border-radius: 0 !important;',
    '  z-index: 2147483645 !important; background: #000 !important; opacity: 1 !important; visibility: visible !important;',
    '}',
    'html.__tv_fs #__tv_watch_bar, html.__tv_fs #__tv_ring { display: none !important; }'
  ].join('\n');

  function ensureTurboCss() {
    if (document.getElementById('__tv_turbo_css')) return;
    var parent = document.head || document.documentElement;
    if (!parent) return;
    var st = document.createElement('style');
    st.id = '__tv_turbo_css';
    st.textContent = TURBO_CSS;
    parent.appendChild(st);
  }
  ensureTurboCss();

  var RING_TRANSITION =
    'transform 90ms cubic-bezier(0.22,1,0.36,1),' +
    'opacity 85ms ease-out';

  function ensureRing() {
    ensureTurboCss();
    var host = document.body || document.documentElement;
    if (!host) return null;
    if (ringEl && host.contains(ringEl)) return ringEl;
    ringEl = document.createElement('div');
    ringEl.id = '__tv_ring';
    // Inline styles so Next.js/React head hydration can NEVER strip our focus ring styling
    ringEl.style.cssText =
      'position:fixed !important;top:0 !important;left:0 !important;' +
      'z-index:2147483640 !important;pointer-events:none !important;' +
      'box-sizing:border-box !important;' +
      'border:3px solid #00e5ff !important;border-radius:10px;' +
      'box-shadow:0 0 12px rgba(0,229,255,0.85),inset 0 0 0 1px rgba(255,255,255,0.5) !important;' +
      'background:rgba(0,229,255,0.08) !important;opacity:0;' +
      'will-change:transform,width,height,opacity;' +
      'transition:' + RING_TRANSITION + ';';
    host.appendChild(ringEl);
    return ringEl;
  }

  function positionRing(el, instant) {
    var ring = ensureRing();
    if (!ring) return;
    if (!enabled || !el || !document.contains(el)) {
      ring.style.opacity = '0';
      return;
    }
    var r = el.getBoundingClientRect();
    if (r.width < 4 || r.height < 4) {
      ring.style.opacity = '0';
      return;
    }

    var pad = 3;
    var x = Math.round(r.left - pad);
    var y = Math.round(r.top - pad);
    var w = Math.round(r.width + pad * 2);
    var h = Math.round(r.height + pad * 2);

    if (instant) {
      ring.style.transition = 'none';
    }
    ring.style.width = w + 'px';
    ring.style.height = h + 'px';
    ring.style.transform = 'translate3d(' + x + 'px,' + y + 'px,0)';
    ring.style.borderRadius = (r.height <= 56 ? '10px' : '12px');
    ring.style.opacity = '1';
    if (instant) {
      void ring.offsetWidth;
      ring.style.transition = RING_TRANSITION;
    }
  }

  function scheduleRingSync() {
    if (ringRaf || !currentEl || !enabled) return;
    ringRaf = requestAnimationFrame(function () {
      ringRaf = 0;
      positionRing(currentEl, true);
    });
  }

  // Keep ring locked onto element during scrolls with zero idle overhead
  window.addEventListener('scroll', scheduleRingSync, { passive: true, capture: true });
  window.addEventListener('resize', scheduleRingSync, { passive: true });

  // ---------- 2. Fast Candidate Discovery ----------
  var FAST_SELECTOR =
    'a[href],button,input:not([type="hidden"]),select,textarea,summary,iframe,[role="button"],[role="link"],[role="tab"],[role="combobox"],[role="option"],[role="menuitem"],[onclick],[tabindex="0"],[data-tvnav="1"]';

  // Narrow selector for clickable SPA cards (never scans all 3000 <div>s!)
  var CARD_HINT_SELECTOR =
    '[class*="card"],[class*="poster"],[class*="movie"],[class*="show"],[class*="item"],[class*="slide"],[class*="episode"],[class*="server"],[class*="provider"]';

  var CONSENT_SELECTOR = [
    '[class*="consent"] button',
    '[id*="consent"] button',
    '[class*="cookie"] button',
    '[id*="cookie"] button',
    '[class*="gdpr"] button',
    '[id*="gdpr"] button'
  ].join(',');

  var CONSENT_REGEX = /^(accept(\s+all)?|agree|i\s+agree|allow(\s+all)?|got\s+it|consent|ok|okay|continue)$/i;
  var PREFERRED_SERVERS = ['Vidpro', 'V2', 'Premium', '4K', 'Rive', 'Flicky', 'Peachify'];
  var autoSwitchCount = 0;
  var triedServers = {};
  var lastDeadAt = 0;

  function isWatchPage() {
    try { return (location.pathname || '').indexOf('/watch') === 0; } catch (e) { return false; }
  }

  function showTvBadge(msg) {
    try {
      if (window.VidboxBridge && typeof window.VidboxBridge.showBadge === 'function') {
        window.VidboxBridge.showBadge(String(msg));
      }
    } catch (e) {}
  }

  function isInteractable(el) {
    if (!el || !document.contains(el)) return false;
    try {
      var cur = el;
      for (var depth = 0; depth < 6 && cur && cur !== document.documentElement; depth++) {
        var cs = window.getComputedStyle(cur);
        if (!cs) break;
        if (cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) < 0.05) return false;
        if (depth === 0 && cs.pointerEvents === 'none') return false;
        cur = cur.parentElement;
      }
      return true;
    } catch (e) {
      return true;
    }
  }

  function isDragOrJunkServerBtn(el) {
    if (!el) return true;
    if (el.getAttribute('aria-roledescription') === 'sortable') return true;
    var aria = (el.getAttribute('aria-label') || '').toLowerCase();
    var title = (el.getAttribute('title') || '').toLowerCase();
    if (aria.indexOf('move ') === 0 || aria.indexOf('add custom server') !== -1) return true;
    if (title.indexOf('drag') !== -1) return true;
    var txt = (el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
    if (txt === 'add server') return true;
    var cls = typeof el.className === 'string' ? el.className : '';
    if (cls.indexOf('cursor-grab') !== -1 || cls.indexOf('drag') !== -1) return true;
    return false;
  }

  function isExternalDownloadLink(el) {
    if (!el) return false;
    var href = (el.getAttribute('href') || '').toLowerCase();
    if (href.indexOf('moviesdl.') !== -1 || href.indexOf('/download') !== -1) return true;
    var title = (el.getAttribute('title') || '').toLowerCase();
    if (title.indexOf('download app') !== -1) return true;
    return false;
  }

  function findActiveVideoIframe() {
    var frames = document.querySelectorAll('iframe');
    var vw = window.innerWidth;
    var best = null;
    for (var i = 0; i < frames.length; i++) {
      var f = frames[i];
      var src = (f.getAttribute('src') || f.src || '').trim();
      if (!src || src === 'about:blank') continue;
      var fr = f.getBoundingClientRect();
      if (fr.width < 280 || fr.height < 160 || fr.right <= 0 || fr.left >= vw) continue;
      try {
        var cs = window.getComputedStyle(f);
        if (cs && (cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) < 0.1)) continue;
      } catch (e) {}
      best = f;
      break;
    }
    return best;
  }

  function findSelectServerButton() {
    var btns = document.querySelectorAll('button');
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (b.closest('#__tv_watch_bar')) continue;
      var txt = (b.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
      if (txt === 'select a server' || txt === 'change server' || txt === 'servers') {
        var r = b.getBoundingClientRect();
        if (r.width > 40 && r.height > 20 && isInteractable(b)) return b;
      }
    }
    return null;
  }

  /** Finds all clickable server cards (optionally only when the server picker overlay is currently open). */
  function findServerButtons(onlyOpen) {
    var out = [];
    var grids = document.querySelectorAll('[class*="grid-cols-"]');
    for (var g = 0; g < grids.length; g++) {
      var grid = grids[g];
      if (!grid.querySelector('button[title*="Drag" i], button[aria-label^="Move " i], button[aria-label*="custom server" i]')) {
        continue;
      }
      var btns = grid.querySelectorAll('button');
      for (var i = 0; i < btns.length; i++) {
        var b = btns[i];
        if (isDragOrJunkServerBtn(b)) continue;
        var txt = (b.textContent || '').replace(/\s+/g, ' ').trim();
        if (!txt || txt.length > 26) continue;
        if (onlyOpen) {
          var r = b.getBoundingClientRect();
          if (r.width < 30 || r.height < 20 || !isInteractable(b)) continue;
        }
        out.push(b);
      }
    }
    return out;
  }

  function isServerPickerOpen() {
    return findServerButtons(true).length >= 2;
  }

  // ---------- Cinema Fullscreen (instant 1920x1080 edge-to-edge on ANY server, zero reload!) ----------
  var cinemaFsActive = false;
  var cinemaFsFrame = null;

  function setCinemaFullscreen(on) {
    ensureTurboCss();
    if (on) {
      var f = findActiveVideoIframe();
      if (!f) {
        showTvBadge('No video player loaded yet');
        return false;
      }
      // Clean previous markers if switching
      exitCinemaFullscreenDom();
      cinemaFsFrame = f;
      cinemaFsActive = true;
      f.classList.add('__tv_fs_frame');
      var anc = f.parentElement;
      while (anc && anc !== document.body && anc !== document.documentElement) {
        anc.classList.add('__tv_fs_anc');
        anc = anc.parentElement;
      }
      document.documentElement.classList.add('__tv_fs');
      try {
        if (window.VidboxBridge && typeof window.VidboxBridge.setCinemaFullscreen === 'function') {
          window.VidboxBridge.setCinemaFullscreen(true);
        }
      } catch (e) {}
      showTvBadge('Fullscreen  \u2022  OK Play/Pause  \u2022  Back to Exit');
      return true;
    } else {
      exitCinemaFullscreenDom();
      cinemaFsActive = false;
      cinemaFsFrame = null;
      try {
        if (window.VidboxBridge && typeof window.VidboxBridge.setCinemaFullscreen === 'function') {
          window.VidboxBridge.setCinemaFullscreen(false);
        }
      } catch (e) {}
      setTimeout(function () {
        var af = findActiveVideoIframe();
        if (af) focusEl(af);
      }, 80);
      return true;
    }
  }

  function exitCinemaFullscreenDom() {
    try {
      document.documentElement.classList.remove('__tv_fs');
      var oldFrames = document.querySelectorAll('.__tv_fs_frame');
      for (var i = 0; i < oldFrames.length; i++) oldFrames[i].classList.remove('__tv_fs_frame');
      var oldAnc = document.querySelectorAll('.__tv_fs_anc');
      for (var j = 0; j < oldAnc.length; j++) oldAnc[j].classList.remove('__tv_fs_anc');
    } catch (e) {}
  }

  // ---------- Sleek TV Watch Control Bar (injected ONLY on /watch/ pages!) ----------
  var watchBarEl = null;
  function sendMediaToPlayer(action, badgeText) {
    var handled = false;
    try {
      if (window.__vidboostApi && typeof window.__vidboostApi.media === 'function') {
        handled = !!window.__vidboostApi.media(action);
      }
    } catch (e) {}
    if (!handled && action === 'toggle') {
      var f = findActiveVideoIframe();
      if (f && window.VidboxBridge && typeof window.VidboxBridge.tapCssPoint === 'function') {
        var fr = f.getBoundingClientRect();
        window.VidboxBridge.tapCssPoint(fr.left + fr.width * 0.5, fr.top + fr.height * 0.5);
      }
    }
    if (badgeText) showTvBadge(badgeText);
  }

  function ensureWatchBar() {
    if (!isWatchPage()) {
      if (watchBarEl && watchBarEl.parentNode) watchBarEl.parentNode.removeChild(watchBarEl);
      watchBarEl = null;
      return null;
    }
    if (watchBarEl && document.contains(watchBarEl)) return watchBarEl;
    var host = document.body;
    if (!host) return null;

    var bar = document.createElement('div');
    bar.id = '__tv_watch_bar';
    bar.style.cssText =
      'position:fixed !important;left:50% !important;bottom:8px !important;' +
      'transform:translateX(-50%) !important;z-index:2147483630 !important;' +
      'display:flex !important;align-items:center !important;gap:8px !important;' +
      'padding:6px 10px !important;border-radius:14px !important;' +
      'background:rgba(10,15,24,0.92) !important;' +
      'border:1px solid rgba(255,255,255,0.22) !important;' +
      'box-shadow:0 8px 26px rgba(0,0,0,0.72) !important;';

    function makeCtrl(id, label, accent, onClick) {
      var b = document.createElement('button');
      b.type = 'button';
      b.id = id;
      b.setAttribute('data-tvwatch', '1');
      b.textContent = label;
      b.style.cssText =
        'appearance:none !important;border:1px solid ' + (accent ? 'rgba(0,229,255,0.55)' : 'rgba(255,255,255,0.18)') + ' !important;' +
        'background:' + (accent ? 'rgba(0,229,255,0.16)' : 'rgba(255,255,255,0.08)') + ' !important;' +
        'color:#F4F8FF !important;font:600 13px/1.2 -apple-system,BlinkMacSystemFont,sans-serif !important;' +
        'padding:7px 14px !important;border-radius:9px !important;cursor:pointer !important;' +
        'white-space:nowrap !important;';
      b.addEventListener('click', function (ev) {
        ev.preventDefault();
        ev.stopPropagation();
        onClick();
      });
      return b;
    }

    bar.appendChild(makeCtrl('__tv_btn_server', 'Servers', true, function () {
      var sb = findSelectServerButton();
      if (sb) {
        sb.click();
        setTimeout(function () {
          var openSrvs = findServerButtons(true);
          if (openSrvs.length) focusEl(openSrvs[0]);
        }, 180);
      } else {
        showTvBadge('No server list on this page');
      }
    }));
    bar.appendChild(makeCtrl('__tv_btn_play', 'Play / Pause', false, function () {
      sendMediaToPlayer('toggle', 'Play / Pause');
    }));
    bar.appendChild(makeCtrl('__tv_btn_rew', '-10s', false, function () {
      sendMediaToPlayer('rew', '-10s');
    }));
    bar.appendChild(makeCtrl('__tv_btn_ff', '+10s', false, function () {
      sendMediaToPlayer('ff', '+10s');
    }));
    bar.appendChild(makeCtrl('__tv_btn_fs', 'Fullscreen', true, function () {
      setCinemaFullscreen(!cinemaFsActive);
    }));

    host.appendChild(bar);
    watchBarEl = bar;
    return bar;
  }

  function switchToNextFallbackServer(deadUrl) {
    if (!isWatchPage()) return false;
    var now = Date.now();
    if (now - lastDeadAt < 1800) return false;
    if (autoSwitchCount >= 4) return false;
    lastDeadAt = now;

    var allServers = findServerButtons(false);
    if (!allServers.length) return false;

    // Remember the first/default server as tried so we don't re-click it
    if (autoSwitchCount === 0 && allServers[0]) {
      var defName = (allServers[0].textContent || '').replace(/\s+/g, ' ').trim();
      if (defName) triedServers[defName.toLowerCase()] = true;
    }

    var pick = null;
    for (var p = 0; p < PREFERRED_SERVERS.length && !pick; p++) {
      var want = PREFERRED_SERVERS[p].toLowerCase();
      if (triedServers[want]) continue;
      for (var i = 0; i < allServers.length; i++) {
        var name = (allServers[i].textContent || '').replace(/\s+/g, ' ').trim();
        if (name.toLowerCase() === want) { pick = allServers[i]; break; }
      }
    }
    if (!pick) {
      for (var j = 0; j < allServers.length; j++) {
        var nm = (allServers[j].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (nm && !triedServers[nm]) { pick = allServers[j]; break; }
      }
    }
    if (!pick) return false;

    var pickName = (pick.textContent || '').replace(/\s+/g, ' ').trim();
    triedServers[pickName.toLowerCase()] = true;
    autoSwitchCount++;
    showTvBadge('Server unavailable \u2022 Switching to ' + pickName);
    try { pick.click(); } catch (e) {}
    setTimeout(function () {
      var f = findActiveVideoIframe();
      if (f) focusEl(f);
    }, 350);
    return true;
  }

  function isTextInput(el) {
    if (!el) return false;
    if (el.isContentEditable) return true;
    var tag = el.tagName;
    if (tag === 'TEXTAREA') return true;
    if (tag === 'INPUT') {
      var type = (el.type || 'text').toLowerCase();
      return type !== 'button' && type !== 'submit' && type !== 'reset' &&
             type !== 'checkbox' && type !== 'radio' && type !== 'range';
    }
    return false;
  }

  // Hide annoying leaf-only server-nag text AND floating bottom-right chatbot bubbles
  // NEVER hide containers that wrap iframes, buttons, links, or videos!
  function hideNagBanners() {
    try {
      var els = document.querySelectorAll('p,span,div');
      for (var i = 0; i < els.length; i++) {
        var el = els[i];
        if (el.__tvHidden || el.children.length > 0) continue;
        if (el.closest('button,a,#__tv_watch_bar')) continue;
        var t = (el.textContent || '').toLowerCase();
        if (t.length > 18 && t.length < 140 &&
            (t.indexOf('switch to other server') !== -1 || t.indexOf('default server doesnt work') !== -1 || t.indexOf("default server doesn't work") !== -1)) {
          var er = el.getBoundingClientRect();
          if (er.height > 0 && er.height < 48) {
            var target = el;
            // Safely collapse the slim red notice bar itself, NEVER a container holding an iframe/video/select-server
            var p = el.parentElement;
            if (p && !p.querySelector('iframe,video,a[href]') && p.getBoundingClientRect().height < 56) {
              target = p;
              var gp = p.parentElement;
              if (gp && !gp.querySelector('iframe,video,a[href]') && gp.getBoundingClientRect().height < 56) {
                target = gp;
              }
            }
            target.style.setProperty('display', 'none', 'important');
            target.__tvHidden = true;
          }
        }
      }
      // Hide floating circular bottom-right AI chatbot button over movies
      var vw = window.innerWidth;
      var vh = window.innerHeight;
      var btns = document.querySelectorAll('button,a');
      for (var b = 0; b < btns.length; b++) {
        var btn = btns[b];
        if (btn.__tvHidden || btn.closest('#__tv_watch_bar')) continue;
        var txt = (btn.textContent || '').trim();
        if (txt.length > 2) continue;
        var br = btn.getBoundingClientRect();
        if (br.width >= 38 && br.width <= 76 && br.height >= 38 && br.height <= 76 &&
            br.right >= vw - 48 && br.bottom >= vh - 48) {
          var cs = window.getComputedStyle(btn);
          if (cs && (cs.position === 'fixed' || (btn.parentElement && window.getComputedStyle(btn.parentElement).position === 'fixed'))) {
            btn.style.setProperty('display', 'none', 'important');
            btn.__tvHidden = true;
          }
        }
      }
    } catch (e) {}
  }

  // Auto-focus Play on /movie/ & /tv/ detail pages, or the active video iframe on /watch/ pages
  var autoFocusedPath = '';
  function tryAutoFocusPrimary() {
    var path = '';
    try { path = location.pathname || ''; } catch (e) {}
    if (!path) return;

    if (isWatchPage()) ensureWatchBar();
    else if (watchBarEl && watchBarEl.parentNode) {
      watchBarEl.parentNode.removeChild(watchBarEl);
      watchBarEl = null;
    }

    if (autoFocusedPath === path) return;

    var isDetail = path.indexOf('/movie/') === 0 || path.indexOf('/tv/') === 0;
    var isWatch = path.indexOf('/watch') === 0;
    if (!isDetail && !isWatch) return;

    if (currentEl && document.contains(currentEl)) {
      if (!isWatch) return;
      if (currentEl.tagName === 'IFRAME' || currentEl.closest('#__tv_watch_bar')) {
        autoFocusedPath = path;
        return;
      }
      var cr = currentEl.getBoundingClientRect();
      if (cr.top > 120) return;
    }

    var vh = window.innerHeight;

    if (isDetail) {
      var btns = document.querySelectorAll('button,a[href]');
      for (var i = 0; i < btns.length; i++) {
        var b = btns[i];
        var txt = (b.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
        if (txt === 'play' || txt === 'watch now' || txt === 'play now') {
          var r = b.getBoundingClientRect();
          if (r.width >= 48 && r.height >= 26 && r.top >= 0 && r.bottom <= vh + 120) {
            autoFocusedPath = path;
            focusEl(b);
            return;
          }
        }
      }
    } else if (isWatch) {
      var activeFrame = findActiveVideoIframe();
      if (activeFrame) {
        autoFocusedPath = path;
        focusEl(activeFrame);
        return;
      }
      var selBtn = findSelectServerButton();
      if (selBtn) {
        autoFocusedPath = path;
        focusEl(selBtn);
      }
    }
  }

  // Runs ONLY during idle/mutation settle — NEVER during a D-pad keypress!
  function optimizePageIdle() {
    try {
      hideNagBanners();
      tryAutoFocusPrimary();
      // 1. Tag clickable SPA cards that aren't already <a> or <button>
      var cards = document.querySelectorAll(CARD_HINT_SELECTOR);
      var maxW = window.innerWidth * 0.8;
      var maxH = window.innerHeight * 0.75;
      var limit = Math.min(cards.length, 300);
      for (var i = 0; i < limit; i++) {
        var c = cards[i];
        if (c.hasAttribute('data-tvnav') || c.hasAttribute('data-tvskip')) continue;
        if (c.tagName === 'A' || c.tagName === 'BUTTON') {
          c.setAttribute('data-tvskip', '1');
          continue;
        }
        var r = c.getBoundingClientRect();
        if (r.width < 32 || r.height < 28 || r.width > maxW || r.height > maxH) {
          c.setAttribute('data-tvskip', '1');
          continue;
        }
        if (c.querySelector('a[href],button,[role="button"]')) {
          c.setAttribute('data-tvskip', '1');
          continue;
        }
        var cs = window.getComputedStyle(c);
        if (cs && cs.cursor === 'pointer') {
          c.setAttribute('tabindex', '0');
          c.setAttribute('data-tvnav', '1');
        } else {
          c.setAttribute('data-tvskip', '1');
        }
      }

      // 2. Downscale huge 4K "original" TMDB backdrops -> w780 (saves ~30 MB RAM per image!)
      //    and enable async decoding + lazy loading for off-screen posters
      var imgs = document.querySelectorAll('img:not([data-tvimg])');
      for (var k = 0; k < imgs.length; k++) {
        var img = imgs[k];
        img.setAttribute('data-tvimg', '1');
        img.decoding = 'async';
        var ir = img.getBoundingClientRect();
        if (ir.top > window.innerHeight * 1.2) {
          img.loading = 'lazy';
        }
        var src = img.getAttribute('src');
        if (src && src.indexOf('image.tmdb.org/t/p/original/') !== -1) {
          img.setAttribute('src', src.replace('/t/p/original/', '/t/p/w780/'));
        }
      }

      // 3. Dismiss cookie/consent banners (first 25s only)
      if (Date.now() - startTime <= 25000) {
        var btns = document.querySelectorAll(CONSENT_SELECTOR);
        for (var b = 0; b < btns.length; b++) {
          var btn = btns[b];
          if (btn.__tvDismissed || btn.disabled) continue;
          var txt = (btn.textContent || '').replace(/\s+/g, ' ').trim();
          if (txt && txt.length <= 24 && CONSENT_REGEX.test(txt)) {
            var br = btn.getBoundingClientRect();
            if (br.width > 10 && br.height > 10) {
              btn.__tvDismissed = true;
              btn.click();
            }
          }
        }
      }
    } catch (e) {}
  }

  // Reset focus cleanly on Next.js client-side route changes (/movie/123 -> /watch/movie)
  var lastKnownPath = '';
  try { lastKnownPath = location.pathname || ''; } catch (e) {}
  function onRouteMaybeChanged() {
    var p = '';
    try { p = location.pathname || ''; } catch (e) {}
    if (p && p !== lastKnownPath) {
      if (cinemaFsActive) setCinemaFullscreen(false);
      lastKnownPath = p;
      autoFocusedPath = '';
      autoSwitchCount = 0;
      triedServers = {};
      lastDeadAt = 0;
      currentEl = null;
      if (ringEl) ringEl.style.opacity = '0';
      if (isWatchPage()) ensureWatchBar();
      else if (watchBarEl && watchBarEl.parentNode) {
        watchBarEl.parentNode.removeChild(watchBarEl);
        watchBarEl = null;
      }
      setTimeout(tryAutoFocusPrimary, 250);
      setTimeout(tryAutoFocusPrimary, 1000);
      setTimeout(tryAutoFocusPrimary, 2500);
    }
  }
  try {
    var origPush = history.pushState;
    history.pushState = function () {
      var r = origPush.apply(this, arguments);
      onRouteMaybeChanged();
      return r;
    };
    window.addEventListener('popstate', onRouteMaybeChanged);
  } catch (e) {}

  var idleTimer = null;
  function scheduleIdleScan() {
    onRouteMaybeChanged();
    hideNagBanners();
    tryAutoFocusPrimary();
    if (currentEl && document.contains(currentEl)) {
      positionRing(currentEl, true);
    }
    if (idleTimer) return;
    idleTimer = setTimeout(function () {
      idleTimer = null;
      if (typeof requestIdleCallback === 'function') {
        requestIdleCallback(optimizePageIdle, { timeout: 500 });
      } else {
        optimizePageIdle();
      }
    }, 350);
  }

  if (document.readyState !== 'loading') scheduleIdleScan();
  else document.addEventListener('DOMContentLoaded', scheduleIdleScan);

  try {
    new MutationObserver(scheduleIdleScan).observe(document.documentElement || document, {
      childList: true,
      subtree: true
    });
  } catch (e) {}

  // Detect if a modal/dialog or Radix popover/listbox is open so D-pad scans ONLY inside it
  function findActiveModal() {
    var dialogs = document.querySelectorAll('[role="dialog"],[aria-modal="true"],[role="listbox"],[data-radix-popper-content-wrapper]');
    for (var i = dialogs.length - 1; i >= 0; i--) {
      var d = dialogs[i];
      var r = d.getBoundingClientRect();
      if (r.width > 90 && r.height > 70 && isInteractable(d)) return d;
    }
    return null;
  }

  /** Strict, clutter-free watch-page candidates: ONLY active player, server picker, watch bar, & TV season/episodes. */
  function watchPageCandidates() {
    var out = [];
    var seen = [];
    function pushEl(el) {
      if (!el || seen.indexOf(el) !== -1) return;
      var r = el.getBoundingClientRect();
      if (r.width < 12 || r.height < 12) return;
      seen.push(el);
      out.push({ el: el, r: r });
    }

    // 1. If Server Picker grid is OPEN, lock D-pad strictly inside server tiles (+ Select a server toggle)
    var openServers = findServerButtons(true);
    if (openServers.length >= 2) {
      var toggleBtn = findSelectServerButton();
      if (toggleBtn) pushEl(toggleBtn);
      for (var s = 0; s < openServers.length; s++) pushEl(openServers[s]);
      return out;
    }

    // 2. If a Season dropdown / dialog is open, lock D-pad strictly inside it
    var modal = findActiveModal();
    if (modal) {
      var mNodes = modal.querySelectorAll('button,a,[role="option"],[role="menuitem"],[role="button"]');
      for (var m = 0; m < mNodes.length; m++) {
        var mn = mNodes[m];
        if (mn.disabled || isDragOrJunkServerBtn(mn) || isExternalDownloadLink(mn)) continue;
        if (isInteractable(mn)) pushEl(mn);
      }
      if (out.length) return out;
    }

    // 3. Normal Watch view: ONLY essential controls (no site header clutter, no download ads, no footer!)
    var selBtn = findSelectServerButton();
    if (selBtn) pushEl(selBtn);

    var activeFrame = findActiveVideoIframe();
    if (activeFrame) pushEl(activeFrame);

    var bar = ensureWatchBar();
    if (bar) {
      var barBtns = bar.querySelectorAll('button');
      for (var b = 0; b < barBtns.length; b++) pushEl(barBtns[b]);
    }

    // Keep TV show Season combobox, Next/Prev Episode buttons, Episode cards, and Watchlist toggle
    var vh = window.innerHeight;
    var extras = document.querySelectorAll('button,a,[role="combobox"],[role="option"]');
    for (var i = 0; i < extras.length; i++) {
      var el = extras[i];
      if (el.disabled || el.closest('#__tv_watch_bar') || el.closest('footer')) continue;
      if (isDragOrJunkServerBtn(el) || isExternalDownloadLink(el)) continue;
      var r = el.getBoundingClientRect();
      // Exclude top site navbar icons (y < 76) and far-offscreen footer links
      if (r.top < 76 || r.bottom < -220 || r.top > vh + 420) continue;
      if (r.width < 20 || r.height < 16 || !isInteractable(el)) continue;

      var role = (el.getAttribute('role') || '').toLowerCase();
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
      var inEpList = !!el.closest('[data-radix-scroll-area-viewport]');
      var isEssential =
        role === 'combobox' ||
        role === 'option' ||
        inEpList ||
        txt.indexOf('watchlist') !== -1 ||
        txt.indexOf('season') !== -1 ||
        txt.indexOf('episode') !== -1 ||
        txt.indexOf('next') !== -1 ||
        txt.indexOf('prev') !== -1 ||
        txt.indexOf('auto') !== -1;
      if (isEssential) pushEl(el);
    }
    return out;
  }

  // ---------- 3. Ultra-Fast Spatial Movement ----------
  function fastCandidates() {
    if (isWatchPage()) return watchPageCandidates();

    var out = [];
    var vh = window.innerHeight;
    var vw = window.innerWidth;
    var marginY = 320;
    var marginX = 360;
    var scope = findActiveModal() || document;
    var nodes = scope.querySelectorAll(FAST_SELECTOR);

    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (el.disabled || el.getAttribute('aria-hidden') === 'true') continue;
      if (isDragOrJunkServerBtn(el) || isExternalDownloadLink(el)) continue;

      var r = el.getBoundingClientRect();
      if (el.tagName === 'IFRAME') {
        var fsrc = (el.getAttribute('src') || el.src || '').trim();
        if (!fsrc || fsrc === 'about:blank' || r.width < 280 || r.height < 160) continue;
      }
      if (r.width < 10 || r.height < 10) continue;
      if (r.bottom < -marginY || r.top > vh + marginY) continue;
      if (r.right < -marginX || r.left > vw + marginX) continue;
      if (!isInteractable(el)) continue;

      // Skip tiny icon-only buttons sitting inside movie poster cards or server cards (bookmark '+' / drag '::')
      var txt = (el.textContent || '').trim();
      if (!txt && r.width <= 42 && r.height <= 46) {
        var p1 = el.parentElement;
        var p2 = p1 ? p1.parentElement : null;
        if (p1 && (p1.tagName === 'BUTTON' || p1.getAttribute('role') === 'button')) continue;
        if ((p1 && p1.querySelector('a[href*="/movie"],a[href*="/tv"],a[href*="/watch"]')) ||
            (p2 && p2.querySelector('a[href*="/movie"],a[href*="/tv"],a[href*="/watch"]'))) {
          continue;
        }
        if (scope !== document && r.width <= 36) continue;
      }
      out.push({ el: el, r: r });
    }
    return out;
  }

  function activeEl() {
    if (currentEl && document.contains(currentEl)) {
      var r = currentEl.getBoundingClientRect();
      if (r.width > 0 && r.height > 0) return currentEl;
    }
    var a = document.activeElement;
    if (a && a !== document.body && a !== document.documentElement) {
      var r2 = a.getBoundingClientRect();
      if (r2.width > 0 && r2.height > 0) return a;
    }
    return null;
  }

  // Smooth retargetable 60fps ease-out scroll (replaces jittery scrollIntoView)
  function smoothScrollTo(target, endX, endY) {
    if (scrollRaf) {
      cancelAnimationFrame(scrollRaf);
      scrollRaf = 0;
    }
    var isWin = (target === window);
    var startX = isWin ? window.scrollX : target.scrollLeft;
    var startY = isWin ? window.scrollY : target.scrollTop;
    var dx = endX - startX;
    var dy = endY - startY;
    if (Math.abs(dx) < 2 && Math.abs(dy) < 2) {
      positionRing(currentEl, false);
      return;
    }

    var startTs = performance.now();
    var duration = 175; // snappy iOS/tvOS ease-out

    function step(now) {
      var t = Math.min(1, (now - startTs) / duration);
      var ease = 1 - Math.pow(1 - t, 3); // cubic ease-out
      var curX = startX + dx * ease;
      var curY = startY + dy * ease;
      if (isWin) window.scrollTo(curX, curY);
      else {
        target.scrollLeft = curX;
        target.scrollTop = curY;
      }
      positionRing(currentEl, true);
      if (t < 1) {
        scrollRaf = requestAnimationFrame(step);
      } else {
        scrollRaf = 0;
      }
    }
    scrollRaf = requestAnimationFrame(step);
  }

  function scrollElementIntoSafeZone(el) {
    // Don't jerk the viewport when focusing the fixed watch bar, server picker, or centered video iframe!
    if (el.closest && el.closest('#__tv_watch_bar')) return;
    if (isWatchPage() && (el.tagName === 'IFRAME' || isServerPickerOpen())) return;

    var r = el.getBoundingClientRect();
    var vh = window.innerHeight;
    var vw = window.innerWidth;

    // 1. Check if element lives inside a horizontally scrollable carousel row
    var p = el.parentElement;
    while (p && p !== document.body && p !== document.documentElement) {
      if (p.scrollWidth > p.clientWidth + 16) {
        var pr = p.getBoundingClientRect();
        if (r.left < pr.left + 40 || r.right > pr.right - 40) {
          var targetLeft = p.scrollLeft + ((r.left + r.right) / 2) - (pr.left + pr.width / 2);
          targetLeft = Math.max(0, Math.min(p.scrollWidth - p.clientWidth, targetLeft));
          smoothScrollTo(p, targetLeft, p.scrollTop);
          break;
        }
      }
      p = p.parentElement;
    }

    // 2. Smooth vertical scroll only when element is outside comfortable middle 65% band
    var safeTop = vh * 0.16;
    var safeBottom = vh * 0.84;
    if (r.top < safeTop || r.bottom > safeBottom) {
      var desiredY = window.scrollY + ((r.top + r.bottom) / 2) - (vh * 0.48);
      var maxScrollY = Math.max(0, (document.documentElement.scrollHeight || document.body.scrollHeight) - vh);
      desiredY = Math.max(0, Math.min(maxScrollY, desiredY));
      smoothScrollTo(window, window.scrollX, desiredY);
    }
  }

  function focusEl(el) {
    currentEl = el;
    try {
      el.focus({ preventScroll: true });
    } catch (e) {
      try { el.focus(); } catch (ignored) {}
    }
    positionRing(el, false);
    scrollElementIntoSafeZone(el);
  }

  function move(dir) {
    var list = fastCandidates();
    if (!list.length) return false;

    var cur = activeEl();
    if (cur && isWatchPage() && !isServerPickerOpen()) {
      // Explicit zero-trap transitions on /watch/ between Select-a-server <-> Video Player <-> Watch Bar!
      var selBtn = findSelectServerButton();
      var activeFrame = findActiveVideoIframe();
      if (cur.tagName === 'IFRAME') {
        if (dir === 'up' && selBtn) {
          focusEl(selBtn);
          return true;
        }
        if (dir === 'down') {
          var playCtrl = document.getElementById('__tv_btn_play') || document.getElementById('__tv_btn_server');
          if (playCtrl) {
            focusEl(playCtrl);
            return true;
          }
        }
        if (dir === 'left') {
          sendMediaToPlayer('rew', '\u23EA -10s');
          return true;
        }
        if (dir === 'right') {
          sendMediaToPlayer('ff', '\u23E9 +10s');
          return true;
        }
      } else if (selBtn && cur === selBtn && dir === 'down' && activeFrame) {
        focusEl(activeFrame);
        return true;
      } else if (cur.closest && cur.closest('#__tv_watch_bar')) {
        var barBtns = Array.prototype.slice.call(document.querySelectorAll('#__tv_watch_bar button'));
        var bi = barBtns.indexOf(cur);
        if (dir === 'left' && bi > 0) { focusEl(barBtns[bi - 1]); return true; }
        if (dir === 'right' && bi >= 0 && bi < barBtns.length - 1) { focusEl(barBtns[bi + 1]); return true; }
        if (dir === 'up' && activeFrame) { focusEl(activeFrame); return true; }
        if (dir === 'up' && selBtn) { focusEl(selBtn); return true; }
      }
    }

    if (!cur || (isWatchPage() && !isInteractable(cur))) {
      // First press: prefer Play button, active iframe, or first open server card
      if (isWatchPage()) {
        var openSrvs = findServerButtons(true);
        if (openSrvs.length) { focusEl(openSrvs[0]); return true; }
        var af = findActiveVideoIframe();
        if (af) { focusEl(af); return true; }
      }
      var bestFirst = null;
      var vh = window.innerHeight;
      var vw = window.innerWidth;
      for (var i = 0; i < list.length; i++) {
        var r = list[i].r;
        if (r.top < 0 || r.left < 0 || r.bottom > vh || r.right > vw) continue;
        // If there's a prominent hero "Play" button visible on load, focus it first!
        var txt = (list[i].el.textContent || '').trim().toLowerCase();
        if (txt === 'play' && r.top > 120 && r.top < vh * 0.85) {
          bestFirst = list[i];
          break;
        }
        if (!bestFirst) { bestFirst = list[i]; continue; }
        var b = bestFirst.r;
        if (r.top < b.top - 24 || (Math.abs(r.top - b.top) <= 24 && r.left < b.left)) {
          bestFirst = list[i];
        }
      }
      focusEl((bestFirst || list[0]).el);
      return true;
    }

    var cr = cur.getBoundingClientRect();
    var ccx = (cr.left + cr.right) * 0.5;
    var ccy = (cr.top + cr.bottom) * 0.5;
    var best = null;
    var bestScore = Infinity;

    for (var j = 0; j < list.length; j++) {
      var c = list[j];
      if (c.el === cur || cur.contains(c.el) || c.el.contains(cur)) continue;
      var r2 = c.r;
      var ecx = (r2.left + r2.right) * 0.5;
      var ecy = (r2.top + r2.bottom) * 0.5;

      var centerDelta, edgeGap, cross;
      if (dir === 'up') {
        centerDelta = ccy - ecy;
        edgeGap = cr.top - r2.bottom;
        cross = Math.abs(ecx - ccx);
      } else if (dir === 'down') {
        centerDelta = ecy - ccy;
        edgeGap = r2.top - cr.bottom;
        cross = Math.abs(ecx - ccx);
      } else if (dir === 'left') {
        centerDelta = ccx - ecx;
        edgeGap = cr.left - r2.right;
        cross = Math.abs(ecy - ccy);
      } else {
        centerDelta = ecx - ccx;
        edgeGap = r2.left - cr.right;
        cross = Math.abs(ecy - ccy);
      }

      if (centerDelta < 6 || edgeGap < -20) continue;

      var overlapPenalty = edgeGap < 0 ? -edgeGap * 4 : 0;
      var score = Math.max(0, edgeGap) + centerDelta * 0.35 + cross * 2.1 + overlapPenalty;
      if (score < bestScore) {
        bestScore = score;
        best = c;
      }
    }

    if (best) {
      focusEl(best.el);
      return true;
    }

    // Never scroll off the /watch/ player onto the site footer when Server Picker or Watch Bar is at the edge
    if (isWatchPage() && (isServerPickerOpen() || (cur && cur.closest && cur.closest('#__tv_watch_bar')))) {
      return false;
    }

    // Smooth fallback page scroll when reaching bottom/top edge
    var stepY = Math.round(window.innerHeight * 0.45);
    if (dir === 'down') {
      smoothScrollTo(window, window.scrollX, window.scrollY + stepY);
      return true;
    }
    if (dir === 'up') {
      smoothScrollTo(window, window.scrollX, Math.max(0, window.scrollY - stepY));
      return true;
    }
    return false;
  }

  function clickFocused() {
    tryAutoFocusPrimary();
    var cur = activeEl();
    if (!cur) {
      // On /watch/ pages, if no focus yet, tap center of the active video iframe instead of hitting Back!
      if (isWatchPage()) {
        var af0 = findActiveVideoIframe();
        if (af0 && window.VidboxBridge && window.VidboxBridge.tapCssPoint) {
          var fr0 = af0.getBoundingClientRect();
          focusEl(af0);
          window.VidboxBridge.tapCssPoint(fr0.left + fr0.width * 0.5, fr0.top + fr0.height * 0.5);
          return true;
        }
      }
      move('down');
      return false;
    }
    // Snappy tactile click feedback on the gliding focus ring
    var ring = ensureRing();
    if (ring) {
      ring.style.background = 'rgba(0,229,255,0.28)';
      ring.style.borderColor = '#ffffff';
      setTimeout(function () {
        if (ring) {
          ring.style.background = 'rgba(0,229,255,0.08)';
          ring.style.borderColor = '#00e5ff';
        }
      }, 110);
    }
    if (isTextInput(cur)) {
      cur.focus();
      cur.click();
      return true;
    }
    // Cross-origin video iframes ignore JS .click() — dispatch a REAL native Android touch tap at center!
    if (cur.tagName === 'IFRAME') {
      var fr = cur.getBoundingClientRect();
      if (window.VidboxBridge && typeof window.VidboxBridge.tapCssPoint === 'function') {
        window.VidboxBridge.tapCssPoint(fr.left + fr.width * 0.5, fr.top + fr.height * 0.5);
        return true;
      }
    }
    var wasOpenServer = isWatchPage() && isServerPickerOpen() && cur !== findSelectServerButton();
    var wasSelectServerToggle = isWatchPage() && cur === findSelectServerButton();

    try { cur.focus({ preventScroll: true }); } catch (e) {}
    try {
      var cr = cur.getBoundingClientRect();
      var cx = cr.left + cr.width * 0.5;
      var cy = cr.top + cr.height * 0.5;
      cur.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, clientX: cx, clientY: cy }));
      cur.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, clientX: cx, clientY: cy }));
    } catch (e) {}
    cur.click();

    if (wasSelectServerToggle) {
      setTimeout(function () {
        var openSrvs = findServerButtons(true);
        if (openSrvs.length) focusEl(openSrvs[0]);
        else {
          var af = findActiveVideoIframe();
          if (af) focusEl(af);
        }
      }, 180);
    } else if (wasOpenServer) {
      var srvName = (cur.textContent || '').replace(/\s+/g, ' ').trim();
      if (srvName) showTvBadge('Server: ' + srvName);
      setTimeout(function () {
        var af2 = findActiveVideoIframe();
        if (af2) focusEl(af2);
      }, 320);
    }
    return true;
  }

  // Keyboard fallback (for external USB/Bluetooth keyboards)
  document.addEventListener('keydown', function (ev) {
    if (!enabled) return;
    var k = ev.key;
    var cur = activeEl();
    var inText = isTextInput(cur);
    if (inText && (k === 'ArrowLeft' || k === 'ArrowRight')) {
      try {
        var val = cur.value || '';
        var pos = typeof cur.selectionStart === 'number' ? cur.selectionStart : -1;
        if (k === 'ArrowLeft' && pos > 0) return;
        if (k === 'ArrowRight' && pos >= 0 && pos < val.length) return;
      } catch (e) { return; }
    }
    if (k === 'ArrowUp') { if (move('up')) ev.preventDefault(); }
    else if (k === 'ArrowDown') { if (move('down')) ev.preventDefault(); }
    else if (k === 'ArrowLeft') { if (move('left')) ev.preventDefault(); }
    else if (k === 'ArrowRight') { if (move('right')) ev.preventDefault(); }
    else if ((k === 'Enter' || k === 'Accept' || k === 'Select') && cur && !inText && cur.tagName !== 'SELECT') {
      ev.preventDefault();
      clickFocused();
    }
  }, true);

  function findVideo(doc) {
    var best = null, bestArea = -1;
    try {
      var vids = doc.querySelectorAll('video');
      for (var i = 0; i < vids.length; i++) {
        var v = vids[i];
        var area = (v.clientWidth || 0) * (v.clientHeight || 0);
        if (!v.paused && area > 0) return v;
        if (area > bestArea) { bestArea = area; best = v; }
      }
    } catch (e) {}
    return best;
  }

  window.__tv = {
    setEnabled: function (on) {
      enabled = !!on;
      if (!enabled && ringEl) ringEl.style.opacity = '0';
      else if (enabled && currentEl) positionRing(currentEl, true);
    },
    key: function (dir) {
      if (!enabled) return false;
      if (dir === 'enter') return clickFocused();
      return move(dir);
    },
    onServerDead: function (deadUrl) {
      return switchToNextFallbackServer(deadUrl);
    },
    setFullscreen: function (on) {
      return setCinemaFullscreen(!!on);
    },
    toggleFullscreenPlay: function () {
      try {
        if (window.__vidboostApi && typeof window.__vidboostApi.media === 'function') {
          window.__vidboostApi.media('toggle');
          return true;
        }
      } catch (e) {}
      if (window.VidboxBridge && typeof window.VidboxBridge.tapCssPoint === 'function') {
        window.VidboxBridge.tapCssPoint(window.innerWidth * 0.5, window.innerHeight * 0.5);
      }
      return true;
    },
    closeOverlay: function () {
      if (cinemaFsActive) {
        setCinemaFullscreen(false);
        return true;
      }
      if (isWatchPage() && isServerPickerOpen()) {
        var sb = findSelectServerButton();
        if (sb) sb.click();
        setTimeout(function () {
          var af = findActiveVideoIframe();
          if (af) focusEl(af);
        }, 160);
        return true;
      }
      var modal = findActiveModal();
      if (modal) {
        try {
          document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
        } catch (e) {}
        return true;
      }
      return false;
    },
    media: function (action) {
      var v = findVideo(document);
      if (!v) return false;
      try {
        if (action === 'play') { v.play(); return true; }
        if (action === 'pause') { v.pause(); return true; }
        if (action === 'toggle') { if (v.paused) v.play(); else v.pause(); return true; }
        if (action === 'ff') { v.currentTime = Math.min(v.duration || (v.currentTime + 10), v.currentTime + 10); return true; }
        if (action === 'rew') { v.currentTime = Math.max(0, v.currentTime - 10); return true; }
        if (action === 'stop') { v.pause(); v.currentTime = 0; return true; }
      } catch (e) {}
      return false;
    }
  };
})();
