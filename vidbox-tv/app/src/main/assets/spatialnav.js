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
    '}'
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

  // ---------- 2. Fast Candidate Discovery (ZERO getComputedStyle in move()!) ----------
  var FAST_SELECTOR =
    'a[href],button,input:not([type="hidden"]),select,textarea,summary,iframe,[role="button"],[role="link"],[role="tab"],[onclick],[tabindex="0"],[data-tvnav="1"]';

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

  // Hide annoying server-switch banners AND floating bottom-right chatbot bubbles
  function hideNagBanners() {
    try {
      var els = document.querySelectorAll('div,section,aside,p,span');
      for (var i = 0; i < els.length; i++) {
        var el = els[i];
        if (el.__tvHidden || el.children.length > 4) continue;
        var t = (el.textContent || '').toLowerCase();
        if (t.length > 18 && t.length < 180 &&
            (t.indexOf('switch to other server') !== -1 || t.indexOf('default server doesnt work') !== -1 || t.indexOf("default server doesn't work") !== -1)) {
          var target = el;
          if (target.parentElement && target.parentElement.getBoundingClientRect().height < 84) {
            target = target.parentElement;
          }
          target.style.setProperty('display', 'none', 'important');
          target.__tvHidden = true;
        }
      }
      // Hide floating circular bottom-right AI chatbot button over movies
      var vw = window.innerWidth;
      var vh = window.innerHeight;
      var btns = document.querySelectorAll('button,a');
      for (var b = 0; b < btns.length; b++) {
        var btn = btns[b];
        if (btn.__tvHidden) continue;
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

  // Auto-focus Play on /movie/ & /tv/ detail pages, or the video player iframe on /watch/ pages
  var autoFocusedPath = '';
  function tryAutoFocusPrimary() {
    var path = '';
    try { path = location.pathname || ''; } catch (e) {}
    if (!path || autoFocusedPath === path) return;

    var isDetail = path.indexOf('/movie/') === 0 || path.indexOf('/tv/') === 0;
    var isWatch = path.indexOf('/watch') === 0;
    if (!isDetail && !isWatch) return;

    // On /watch/, override focus if it accidentally landed on the top-left Back arrow before iframe mounted
    if (currentEl && document.contains(currentEl)) {
      if (!isWatch) return;
      if (currentEl.tagName === 'IFRAME') { autoFocusedPath = path; return; }
      var cr = currentEl.getBoundingClientRect();
      if (cr.top > 120) return;
    }

    var vh = window.innerHeight;
    var vw = window.innerWidth;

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
      var frames = document.querySelectorAll('iframe');
      for (var j = 0; j < frames.length; j++) {
        var f = frames[j];
        var fr = f.getBoundingClientRect();
        if (fr.width >= 300 && fr.height >= 180 && fr.right > 0 && fr.bottom > 0 && fr.left < vw) {
          autoFocusedPath = path;
          focusEl(f);
          return;
        }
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
      lastKnownPath = p;
      autoFocusedPath = '';
      currentEl = null;
      if (ringEl) ringEl.style.opacity = '0';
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

  // Detect if a modal/dialog (like Server Picker) is open so D-pad scans ONLY inside it (< 0.3ms!)
  function findActiveModal() {
    var dialogs = document.querySelectorAll('[role="dialog"],[aria-modal="true"]');
    for (var i = dialogs.length - 1; i >= 0; i--) {
      var d = dialogs[i];
      var r = d.getBoundingClientRect();
      if (r.width > 120 && r.height > 120) return d;
    }
    return null;
  }

  // ---------- 3. Ultra-Fast Spatial Movement (< 2ms per keypress!) ----------
  function fastCandidates() {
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
      // Skip drag/reorder 6-dot handles on server cards so D-pad jumps cleanly server-to-server
      if (el.getAttribute('aria-roledescription') === 'sortable') continue;
      var cls = typeof el.className === 'string' ? el.className : '';
      if (cls.indexOf('cursor-grab') !== -1 || cls.indexOf('drag') !== -1) continue;

      var r = el.getBoundingClientRect();
      if (el.tagName === 'IFRAME' && (r.width < 280 || r.height < 160)) continue;
      if (r.width < 10 || r.height < 10) continue;
      if (r.bottom < -marginY || r.top > vh + marginY) continue;
      if (r.right < -marginX || r.left > vw + marginX) continue;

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
        // Inside server modal, skip tiny non-Close icon handles next to server names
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
    if (!cur) {
      // First press: prefer Play button or top-left visible item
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
      // On /watch/ pages, if no focus yet, tap center of the video iframe instead of hitting the Back arrow!
      if ((location.pathname || '').indexOf('/watch') === 0) {
        var frames = document.querySelectorAll('iframe');
        for (var i = 0; i < frames.length; i++) {
          var fr0 = frames[i].getBoundingClientRect();
          if (fr0.width >= 300 && fr0.height >= 180 && window.VidboxBridge && window.VidboxBridge.tapCssPoint) {
            focusEl(frames[i]);
            window.VidboxBridge.tapCssPoint(fr0.left + fr0.width * 0.5, fr0.top + fr0.height * 0.5);
            return true;
          }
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
    try { cur.focus({ preventScroll: true }); } catch (e) {}
    try {
      var cr = cur.getBoundingClientRect();
      var cx = cr.left + cr.width * 0.5;
      var cy = cr.top + cr.height * 0.5;
      cur.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, clientX: cx, clientY: cy }));
      cur.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, clientX: cx, clientY: cy }));
    } catch (e) {}
    cur.click();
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
