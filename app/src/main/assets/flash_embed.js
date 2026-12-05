/*
 * FlashBrowser page script (injected at document start into every frame).
 *  1. Reports a "Shockwave Flash" plugin in navigator.plugins/mimeTypes so swfobject & co.
 *     emit their <object>/<embed> markup instead of "Get Adobe Flash Player".
 *  2. Replaces each SWF <object>/<embed> with a placeholder <div> (same id/size) and asks the
 *     app (window.FlashBridge) to put a native Flash view on top of it.
 *  3. Provides window.__fb, used by the native NPRuntime bridge (ExternalInterface).
 */
(function () {
  'use strict';
  if (window.__fb) return;
  var Bridge = window.FlashBridge;
  var DBG = window.__fbDbg || {};
  // Asynchronous channel (WebViewCompat.addWebMessageListener) for per-frame position updates;
  // FlashBridge calls are synchronous and would block this page once per frame.
  var Async = window.FlashBridgeAsync || null;
  function sendRect(id, x, y, w, h, cw, ch) {
    if (Async) Async.postMessage('r,' + id + ',' + x + ',' + y + ',' + w + ',' + h + ',' + cw + ',' + ch);
    else Bridge.rect(id, x, y, w, h, cw, ch);
  }
  function sendRemove(id) {
    if (Async) Async.postMessage('x,' + id);
    else Bridge.remove(id);
  }

  // ------------------------------------------------------------- 1. plugin detection ----
  try {
    var mime = { type: 'application/x-shockwave-flash', suffixes: 'swf', description: 'Shockwave Flash' };
    var mime2 = { type: 'application/futuresplash', suffixes: 'spl', description: 'FutureSplash Player' };
    var plugin = {
      name: 'Shockwave Flash', description: 'Shockwave Flash 16.1 r115', filename: 'libflashplayer.so',
      version: '16.1.115.0', length: 2, 0: mime, 1: mime2,
      item: function (i) { return this[i] || null; },
      namedItem: function (n) { return n === mime.type ? mime : n === mime2.type ? mime2 : null; }
    };
    mime.enabledPlugin = plugin;
    mime2.enabledPlugin = plugin;
    var plugins = {
      length: 1, 0: plugin, 'Shockwave Flash': plugin,
      item: function (i) { return i === 0 ? plugin : null; },
      namedItem: function (n) { return n === 'Shockwave Flash' ? plugin : null; },
      refresh: function () {}
    };
    var mimes = {
      length: 2, 0: mime, 1: mime2, 'application/x-shockwave-flash': mime, 'application/futuresplash': mime2,
      item: function (i) { return this[i] || null; },
      namedItem: function (n) { return this[n] || null; }
    };
    Object.defineProperty(Navigator.prototype, 'plugins', { get: function () { return plugins; }, configurable: true });
    Object.defineProperty(Navigator.prototype, 'mimeTypes', { get: function () { return mimes; }, configurable: true });
  } catch (e) { /* ignore */ }

  if (!Bridge) return;  // nothing else works without the app bridge

  // ------------------------------------------------------- 3. NPRuntime object table ----
  var objs = new Map(), ids = new Map(), counts = new Map(), nextId = 1;
  objs.set(0, window); ids.set(window, 0); counts.set(0, Infinity);

  function ref(o) {
    var id = ids.get(o);
    if (id === undefined) { id = nextId++; ids.set(o, id); objs.set(id, o); counts.set(id, 0); }
    if (counts.get(id) !== Infinity) counts.set(id, counts.get(id) + 1);
    return id;
  }
  function pin(o) { var id = ref(o); counts.set(id, Infinity); return id; }
  function unref(id) {
    var c = counts.get(id);
    if (c === undefined || c === Infinity) return;
    if (--c <= 0) { ids.delete(objs.get(id)); objs.delete(id); counts.delete(id); }
    else counts.set(id, c);
  }
  // Type codes match JsValue.java: 0 undefined, 1 null, 2 bool, 3 int, 4 double, 5 string, 6 object, 7 error
  function enc(v) {
    if (v === undefined) return { t: 0 };
    if (v === null) return { t: 1 };
    switch (typeof v) {
      case 'boolean': return { t: 2, v: v };
      case 'number':
        if (Number.isInteger(v) && v >= -2147483648 && v <= 2147483647) return { t: 3, v: v };
        return { t: 4, v: isFinite(v) ? v : String(v) };
      case 'string': return { t: 5, v: v };
      case 'object': case 'function': return { t: 6, v: ref(v) };
      default: return { t: 5, v: String(v) };
    }
  }
  function guard(f) {
    try { return f(); } catch (e) { return { t: 7, v: String(e && e.message || e) }; }
  }
  function obj(id) { var o = objs.get(id); if (o === undefined) throw new Error('stale object ' + id); return o; }

  // ------------------------------------------------------- 2. embed discovery -----------
  var FLASH_TYPE = /shockwave-flash|futuresplash/i;
  var FLASH_CLSID = /D27CDB6E-AE6D-11CF-96B8-444553540000/i;
  var tracked = new Map();  // instance id -> {el, last}
  var raf = 0, hot = 0;

  function isSwfUrl(u) { return /\.swf(\?|#|$)/i.test(u || ''); }

  function isFlash(el) {
    var tag = el.tagName;
    if (tag === 'EMBED') return FLASH_TYPE.test(el.type || '') || isSwfUrl(el.getAttribute('src'));
    if (tag === 'OBJECT') {
      if (FLASH_TYPE.test(el.type || '') || FLASH_CLSID.test(el.getAttribute('classid') || '') ||
          isSwfUrl(el.getAttribute('data'))) return true;
      var p = el.querySelector('param[name="movie" i], param[name="src" i]');
      return !!(p && isSwfUrl(p.getAttribute('value')));
    }
    return false;
  }

  function collect(el) {
    var names = [], values = [], seen = {}, src = '';
    for (var i = 0; i < el.attributes.length; i++) {
      var a = el.attributes[i], n = a.name.toLowerCase();
      if (n === 'classid' || n === 'codebase' || n === 'style' || n === 'class') continue;
      names.push(n); values.push(a.value); seen[n] = 1;
    }
    if (el.tagName === 'EMBED') src = el.getAttribute('src') || '';
    else src = el.getAttribute('data') || '';
    var params = el.tagName === 'OBJECT' ? el.querySelectorAll(':scope > param') : [];
    if (params.length) {
      var pn = [], pv = [];
      for (var j = 0; j < params.length; j++) {
        var name = (params[j].getAttribute('name') || '').toLowerCase();
        var value = params[j].getAttribute('value') || '';
        if (!name) continue;
        if ((name === 'movie' || name === 'src') && !src) src = value;
        pn.push(name); pv.push(value);
      }
      // Like Firefox on Android: attributes, then a "PARAM" separator with "", then params.
      names.push('PARAM'); values.push('');
      names = names.concat(pn); values = values.concat(pv);
    }
    if (!seen.src && src) { names.unshift('src'); values.unshift(src); }
    return { names: names, values: values, src: src };
  }

  function cssSize(v) {
    if (!v) return '';
    v = String(v).trim();
    if (/^\d+(\.\d+)?$/.test(v)) return v + 'px';
    if (/^\d+(\.\d+)?(px|%|em|vh|vw)$/.test(v)) return v;
    return '';
  }

  function replace(el) {
    if (el.__fbDone || !el.isConnected) return;
    el.__fbDone = true;
    var info = collect(el);
    if (!info.src) return;
    var src;
    try { src = new URL(info.src, document.baseURI).href; } catch (e) { src = info.src; }

    var ph = document.createElement('div');
    if (el.id) ph.id = el.id;
    var name = el.getAttribute('name');
    if (name) ph.setAttribute('name', name);
    ph.className = el.className || '';
    ph.style.cssText = el.style.cssText;
    var cs = getComputedStyle(el);
    ph.style.width = cssSize(el.getAttribute('width')) || ph.style.width || cs.width;
    ph.style.height = cssSize(el.getAttribute('height')) || ph.style.height || cs.height;
    if (!ph.style.display || ph.style.display === 'inline') ph.style.display = 'inline-block';
    ph.style.background = '#000';
    ph.setAttribute('data-flashbrowser', '1');
    el.parentNode.replaceChild(ph, el);
    // Pages often look the movie up as document[name] / window[name].
    if (name) { try { if (!(name in document)) document[name] = ph; if (!(name in window)) window[name] = ph; } catch (e) {} }

    var jsId = pin(ph);
    var id = Bridge.register(JSON.stringify({ jsId: jsId, src: src, base: document.baseURI,
                                              names: info.names, values: info.values }));
    if (!id) return;
    ph.__fbId = id;
    if (!DBG.noProxy) installMethodProxy(ph, id);
    if (DBG.noTrack) return;
    tracked.set(id, { el: ph, last: '' });
    schedule();
  }

  // JS -> Flash: el.someCallback(...) for ExternalInterface.addCallback() functions.
  function installMethodProxy(ph, id) {
    var base = Object.getPrototypeOf(ph);
    // Pages (e.g. the Wayback Machine's wombat.js) probe elements for many properties; each probe
    // would be a synchronous call into Flash. Remember misses for 2 s (Flash can add callbacks
    // later, so not forever).
    var miss = Object.create(null);
    function isFlashMethod(prop) {
      var t = miss[prop];
      if (t && Date.now() - t < 2000) return false;
      if (Bridge.hasMethod(id, prop)) { delete miss[prop]; return true; }
      miss[prop] = Date.now();
      return false;
    }
    var proxy = new Proxy(base, {
      get: function (target, prop, receiver) {
        if (typeof prop === 'string' && !(prop in target) && prop !== 'then' && prop !== 'toJSON' &&
            isFlashMethod(prop)) {
          return function () {
            var args = [];
            for (var i = 0; i < arguments.length; i++) {
              var a = arguments[i];
              args.push(a !== null && typeof a === 'object' ? { t: 5, v: JSON.stringify(a) } : enc(a));
            }
            var r = JSON.parse(Bridge.invoke(id, prop, JSON.stringify(args)));
            if (r.t === 7) throw new Error(r.v);
            if (r.t === 0) return undefined;
            if (r.t === 1) return null;
            if (r.t === 4) return Number(r.v);
            return r.v;
          };
        }
        return Reflect.get(target, prop, receiver);
      }
    });
    Object.setPrototypeOf(ph, proxy);
  }

  function frameOffset() {
    var x = 0, y = 0, w = window;
    try {
      while (w !== w.top && w.frameElement) {
        var r = w.frameElement.getBoundingClientRect();
        x += r.left + w.frameElement.clientLeft;
        y += r.top + w.frameElement.clientTop;
        w = w.parent;
      }
    } catch (e) { /* cross-origin parent: best effort */ }
    return { x: x, y: y, top: w };
  }

  function tick() {
    raf = 0;
    var changed = false;
    var off = frameOffset();
    var vv = off.top.visualViewport;
    var s = vv ? vv.scale : 1, ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
    var dpr = off.top.devicePixelRatio || window.devicePixelRatio || 1;
    tracked.forEach(function (t, id) {
      if (!t.el.isConnected) { tracked.delete(id); sendRemove(id); return; }
      var r = t.el.getBoundingClientRect();
      var x = (r.left + off.x - ox) * s * dpr, y = (r.top + off.y - oy) * s * dpr;
      var w = r.width * s * dpr, h = r.height * s * dpr;
      // Layout size in CSS pixels (what desktop Flash gets at 100% zoom). Flash renders at this
      // size and the native view scales it to the on-screen rect, so "noScale" content (most
      // Facebook games) lays out exactly as the page intended instead of being cropped.
      var cw = t.el.offsetWidth || r.width, ch = t.el.offsetHeight || r.height;
      var key = Math.round(x) + ',' + Math.round(y) + ',' + Math.round(w) + ',' + Math.round(h) +
          ',' + Math.round(cw) + ',' + Math.round(ch);
      if (key !== t.last) { t.last = key; sendRect(id, x, y, w, h, cw, ch); changed = true; }
    });
    // Keep following every frame only while things move (scroll, zoom, animations), plus a
    // short settle period; otherwise stop and wait for an event or the slow poll below.
    hot = changed ? 30 : hot - 1;
    if (tracked.size && hot > 0) schedule();
  }
  function schedule() { if (!raf) raf = requestAnimationFrame(tick); }
  function wake() { hot = Math.max(hot, 30); schedule(); }
  ['scroll', 'resize', 'touchmove', 'wheel', 'transitionend', 'animationend'].forEach(function (e) {
    window.addEventListener(e, wake, { capture: true, passive: true });
  });
  if (window.visualViewport) {
    visualViewport.addEventListener('resize', wake, { passive: true });
    visualViewport.addEventListener('scroll', wake, { passive: true });
  }
  // Safety net for layout changes no event reports (script-driven style changes etc.).
  setInterval(function () { if (tracked.size) schedule(); }, 300);

  // An <object> a non-IE browser would actually instantiate: it has a Flash type or data URL.
  // IE-style objects (only classid/codebase + <param movie>) render their fallback content,
  // which is normally the <embed> - exactly what Firefox/Chrome used to do.
  function objectIsLive(o) {
    return FLASH_TYPE.test(o.type || '') || isSwfUrl(o.getAttribute('data'));
  }

  function scan(root) {
    var list = (root || document).querySelectorAll('object, embed');
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (!isFlash(el)) continue;
      var outer = el.parentElement && el.parentElement.closest('object');
      if (el.tagName === 'EMBED' && outer && isFlash(outer) && objectIsLive(outer)) continue;
      if (el.tagName === 'OBJECT' && !objectIsLive(el)) {
        var inner = el.querySelector('embed');
        if (inner && isFlash(inner)) continue;  // the <embed> is handled on its own
      }
      replace(el);
    }
  }

  var pending = false;
  new MutationObserver(function () {
    if (pending) return;
    pending = true;
    Promise.resolve().then(function () { pending = false; scan(); if (tracked.size) wake(); });
  }).observe(document, { childList: true, subtree: true });
  document.addEventListener('DOMContentLoaded', function () { scan(); });
  window.addEventListener('load', function () { scan(); });

  window.__fb = {
    scan: function () { scan(); },
    o: obj,
    unref: unref,
    evalEnc: function (s) { return guard(function () { return enc((0, eval)(s)); }); },
    get: function (id, n) { return guard(function () { return enc(obj(id)[n]); }); },
    set: function (id, n, v) { return guard(function () { obj(id)[n] = v; return enc(true); }); },
    del: function (id, n) { return guard(function () { return enc(delete obj(id)[n]); }); },
    has: function (id, n) { return guard(function () { return enc(n in Object(obj(id))); }); },
    hasMethod: function (id, n) { return guard(function () { return enc(typeof obj(id)[n] === 'function'); }); },
    call: function (id, n, a) { return guard(function () { var o = obj(id); return enc(o[n].apply(o, a)); }); },
    callDefault: function (id, a) { return guard(function () { return enc(obj(id).apply(null, a)); }); },
    construct: function (id, a) {
      return guard(function () { var C = obj(id); return enc(new (Function.prototype.bind.apply(C, [null].concat(a)))()); });
    },
    keys: function (id) { return guard(function () { return enc(Object.keys(obj(id)).join('\u0000')); }); }
  };
})();
