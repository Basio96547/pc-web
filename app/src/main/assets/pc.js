/*
 * PC Web: makes pages believe they run on a desktop computer.
 * Injected at document start into every frame. The app puts `window.__PCCFG = {...}` in front of this file:
 *   desk: desktop mode on (viewport + PC identity)   pc: full PC emulation (mouse media queries, no touch points)
 *   w: layout width in CSS px   s: initial scale (screen width in dp / w)
 */
(function () {
  'use strict';
  if (window.__pcDone) return;
  try { Object.defineProperty(window, '__pcDone', { value: true }); } catch (e) { return; }
  var C = window.__PCCFG || {};
  // Cloudflare's check runs in its own frame and compares many properties: leave it completely untouched
  if (location.hostname === 'challenges.cloudflare.com') return;
  var isTop = false;
  try { isTop = window.top === window; } catch (e) { }
  // Chrome has window.chrome, an embedded WebView does not (sign-in pages look for it)
  try { if (!window.chrome) { window.chrome = { app: { isInstalled: false }, runtime: {}, loadTimes: function () { return {}; }, csi: function () { return {}; } }; } } catch (e) { }
  var N = window.PCNative; // Java bridge (MainActivity.Bridge), present in every frame

  // functions we replace print as "[native code]" like the originals
  var natives = new WeakMap();
  try {
    var ts = Function.prototype.toString;
    var fakeTs = function toString() { return natives.has(this) ? natives.get(this) : ts.call(this); };
    natives.set(fakeTs, 'function toString() { [native code] }');
    Function.prototype.toString = fakeTs;
  } catch (e) { }
  function getter(o, p, get) {
    try {
      natives.set(get, 'function get ' + p + '() { [native code] }');
      Object.defineProperty(o, p, { get: get, configurable: true, enumerable: true });
    } catch (e) { }
  }

  /* ---------------- 1. desktop viewport: the fix for "everything is tiny" ----------------
   * Chrome's own "desktop site" gives every page a 980px layout, so on a 384dp-wide phone everything is drawn at ~40%.
   * Here the width comes from the app: screen width / chosen scale (e.g. 50% portrait, 75% landscape), so a desktop
   * layout (Claude needs >= 768px for its sidebar) is drawn as large as it can be, and the person picks the trade-off. */
  var W = C.w | 0, S = +C.s || 1;
  var meta = null;
  function vpContent() {
    return 'width=' + W + ', initial-scale=' + S.toFixed(4) + ', minimum-scale=0.1, maximum-scale=10, user-scalable=yes';
  }
  function applyViewport() {
    if (!C.desk || !W) return;
    var all = document.querySelectorAll('meta[name="viewport" i]');
    for (var i = 0; i < all.length; i++) if (all[i] !== meta) all[i].remove();
    var host = document.head || document.documentElement;
    if (!host) return;
    if (!meta) { meta = document.createElement('meta'); meta.setAttribute('name', 'viewport'); }
    if (meta.parentNode !== host && (meta.parentNode !== document.documentElement || document.head)) host.appendChild(meta);
    var c = vpContent();
    if (meta.getAttribute('content') !== c) meta.setAttribute('content', c);
  }
  if (isTop && C.desk) {
    applyViewport();
    // pages (React/Next) add or rewrite their own viewport tag: put ours back. Only <meta>/<head> changes are looked at,
    // so a chat streaming text costs a short loop per mutation batch.
    var mo = new MutationObserver(function (recs) {
      for (var i = 0; i < recs.length; i++) {
        var r = recs[i];
        if (r.type === 'attributes') { if (r.target.nodeName === 'META') { applyViewport(); return; } continue; }
        for (var j = 0; j < r.addedNodes.length; j++) {
          var n = r.addedNodes[j].nodeName;
          if (n === 'META' || n === 'HEAD') { applyViewport(); return; }
        }
      }
    });
    var watch = function (node, deep) {
      try { mo.observe(node, { childList: true, subtree: deep, attributes: true, attributeFilter: ['content', 'name'] }); } catch (e) { }
    };
    if (document.documentElement) watch(document.documentElement, true); else watch(document, true);
    document.addEventListener('DOMContentLoaded', function () {
      applyViewport();
      if (document.head) { mo.disconnect(); watch(document.head, true); watch(document.documentElement, false); }
    });
    // the app calls this when the phone rotates or the scale setting changes (no reload needed)
    window.__pcSet = function (o) {
      W = o.w | 0; S = +o.s || 1; applyViewport();
      try { window.dispatchEvent(new Event('resize')); } catch (e) { }
    };
    // desktop pages compare against the screen size too
    getter(Screen.prototype, 'width', function () { return Math.max(W, window.innerWidth); });
    getter(Screen.prototype, 'availWidth', function () { return Math.max(W, window.innerWidth); });
    getter(Screen.prototype, 'height', function () { return Math.max(Math.round(W * 0.5625), window.innerHeight); });
    getter(Screen.prototype, 'availHeight', function () { return Math.max(Math.round(W * 0.5625), window.innerHeight); });
  }

  /* ---------------- 2. PC identity: mouse + keyboard machine, not a touch phone ---------------- */
  if (C.desk && C.plat) { // only together with a desktop User-Agent: platform must agree with it
    getter(Navigator.prototype, 'platform', function () { return C.plat; });
  }
  if (C.desk && C.pc) {
    getter(Navigator.prototype, 'maxTouchPoints', function () { return 0; });
    // "'ontouchstart' in window" is the classic phone test. Touch events still arrive (addEventListener keeps working).
    // Chrome puts the handlers back on window while the page loads, so they are removed again at each stage.
    var stripTouch = function () {
      ['ontouchstart', 'ontouchmove', 'ontouchend', 'ontouchcancel'].forEach(function (k) {
        [window, Window.prototype, Document.prototype, Element.prototype, HTMLElement.prototype].forEach(function (o) {
          try { if (Object.prototype.hasOwnProperty.call(o, k)) delete o[k]; } catch (e) { }
        });
      });
    };
    stripTouch();
    document.addEventListener('readystatechange', stripTouch);
    document.addEventListener('DOMContentLoaded', stripTouch);
    window.addEventListener('load', stripTouch);

    // media queries: (hover: hover) / (pointer: fine) are what a mouse reports. Tailwind's hover: styles, menus that
    // open on hover and "desktop only" UI check these.
    var TRUE = '(min-width: 0px)', FALSE = '(max-width: 0px)';
    var rw = function (q) {
      return String(q)
        .replace(/\(\s*(?:any-)?hover\s*:\s*hover\s*\)/gi, TRUE)
        .replace(/\(\s*(?:any-)?hover\s*:\s*none\s*\)/gi, FALSE)
        .replace(/\(\s*(?:any-)?hover\s*\)/gi, TRUE)
        .replace(/\(\s*(?:any-)?pointer\s*:\s*fine\s*\)/gi, TRUE)
        .replace(/\(\s*(?:any-)?pointer\s*:\s*(?:coarse|none)\s*\)/gi, FALSE)
        .replace(/\(\s*(?:any-)?pointer\s*\)/gi, TRUE);
    };
    var HP = /hover|pointer/i;
    var mm = window.matchMedia;
    if (mm) {
      var fakeMM = function matchMedia(q) { return mm.call(window, HP.test(q) ? rw(q) : q); };
      natives.set(fakeMM, 'function matchMedia() { [native code] }');
      window.matchMedia = fakeMM;
    }

    // the same for the page's style sheets: MediaList.mediaText can be rewritten in place
    var fixRules = function (rules) {
      for (var i = 0; i < rules.length; i++) {
        var r = rules[i];
        try {
          if (r.media && r.media.mediaText && HP.test(r.media.mediaText)) {
            var t = r.media.mediaText, n = rw(t);
            if (n !== t) r.media.mediaText = n;
          }
          if (r.styleSheet) fixSheet(r.styleSheet); // @import
          if (r.cssRules && r.cssRules.length) fixRules(r.cssRules); // @media, @supports, @layer, CSS nesting
        } catch (e) { }
      }
    };
    var counts = new WeakMap();
    var fixSheet = function (s) {
      var rules;
      try { rules = s.cssRules; } catch (e) { return; } // cross-origin sheet without CORS: cannot be read
      if (!rules || counts.get(s) === rules.length) return;
      fixRules(rules);
      counts.set(s, rules.length);
    };
    var scan = function () {
      var ss = document.styleSheets;
      for (var i = 0; i < ss.length; i++) fixSheet(ss[i]);
      if (document.adoptedStyleSheets) document.adoptedStyleSheets.forEach(fixSheet);
    };
    var ins = CSSStyleSheet.prototype.insertRule;
    CSSStyleSheet.prototype.insertRule = function (rule, index) {
      if (typeof rule === 'string' && rule.indexOf('@media') >= 0 && HP.test(rule)) rule = rw(rule);
      return arguments.length > 1 ? ins.call(this, rule, index) : ins.call(this, rule);
    };
    document.addEventListener('DOMContentLoaded', scan);
    window.addEventListener('load', scan);
    document.addEventListener('load', function (e) { if (e.target && e.target.nodeName === 'LINK') scan(); }, true);
    var ticks = 0;
    var timer = setInterval(function () { scan(); if (++ticks > 40) { clearInterval(timer); setInterval(scan, 5000); } }, 750);
  }

  if (!N) return;

  /* ---------------- 3. clipboard: "Copy" buttons work even where WebView refuses the async clipboard ---------------- */
  try {
    var cb = navigator.clipboard;
    if (cb) {
      var wt = cb.writeText ? cb.writeText.bind(cb) : null;
      cb.writeText = function (t) {
        try { N.copy(String(t)); return Promise.resolve(); } catch (e) { return wt ? wt(t) : Promise.reject(e); }
      };
      var w = cb.write ? cb.write.bind(cb) : null;
      cb.write = function (items) {
        var tryText = function (err) {
          var it = items && items[0];
          if (!it || it.types.indexOf('text/plain') < 0) return Promise.reject(err);
          return it.getType('text/plain').then(function (b) { return b.text(); }).then(function (t) { N.copy(t); });
        };
        return w ? w(items).catch(tryText) : tryText(new Error('clipboard'));
      };
    }
  } catch (e) { }

  /* ---------------- 4. downloads of blob: / data: links (artifacts, exported files) ----------------
   * WebView's download listener cannot read blob: URLs, so the file is read here and streamed to the app in pieces. */
  var blobs = new Map();
  var cou = URL.createObjectURL;
  URL.createObjectURL = function (o) {
    var u = cou.apply(URL, arguments);
    if (o instanceof Blob) { blobs.set(u, o); setTimeout(function () { blobs.delete(u); }, 600000); }
    return u;
  };
  var CHUNK = 393216; // multiple of 3: every piece is whole base64
  function sendBlob(b, name) {
    var id = N.begin(String(name || ''), String(b.type || ''));
    if (!id) return;
    var off = 0;
    var next = function () {
      if (off >= b.size) { N.end(id); return; }
      var fr = new FileReader();
      fr.onload = function () {
        var s = String(fr.result); N.chunk(id, s.substring(s.indexOf(',') + 1));
        off += CHUNK; next();
      };
      fr.onerror = function () { N.fail(id); };
      fr.readAsDataURL(b.slice(off, off + CHUNK));
    };
    next();
  }
  function save(href, name) {
    var b = blobs.get(href);
    (b ? Promise.resolve(b) : fetch(href).then(function (r) { return r.blob(); }))
      .then(function (bl) { sendBlob(bl, name); })
      .catch(function () { N.toast('تعذّر تنزيل الملف'); });
  }
  window.__pcSave = save;
  function isLocalFile(a) { return /^(blob|data):/i.test(a.href || ''); }
  document.addEventListener('click', function (e) {
    if (e.defaultPrevented) return;
    var path = e.composedPath ? e.composedPath() : [e.target];
    for (var i = 0; i < path.length; i++) {
      var a = path[i];
      if (a && a.nodeName === 'A' && a.href) {
        if (isLocalFile(a) && (a.hasAttribute('download') || /^blob:/i.test(a.href))) { e.preventDefault(); save(a.href, a.download); }
        return;
      }
    }
  }, true);
  // a.click() on a link that was never put in the page (the usual "download file" code)
  var aclick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (!this.isConnected && isLocalFile(this)) { save(this.href, this.download); return; }
    return aclick.apply(this, arguments);
  };
})();
