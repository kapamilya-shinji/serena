/*
 * Kapamilya Serena Browser: what the app asks a page.
 *
 * The app runs this file with evaluateJavascript as (function)(command, argument) and gets one JSON text back. Nothing
 * stays behind in the page except a short list of elements to come back to. The page is never given a way to call the
 * app. A page can lie in its answers, so the app treats every answer as untrusted text.
 *
 * Rules kept here:
 *  - Never presses, sends or ticks anything. It only looks, moves the focus, and hides a window the person asked to hide.
 *  - Never reads what is typed in a field. It only says whether a field is empty, and not even that for secret ones.
 */
(function (cmd, arg) {
  'use strict';
  var KEY = Symbol.for('kapamilya.serena.browser');
  var LIMIT = 1500, TEXT = 300, started = Date.now(), seen = 0;
  arg = arg || {};

  function late() { return ++seen % 256 === 0 && Date.now() - started > 2500; }
  function clean(s) { return String(s || '').replace(/[\u200b-\u200f\u202a-\u202e\u2060-\u2069\ufeff]/g, '').replace(/\s+/g, ' ').trim(); }
  function cut(s, n) { s = clean(s); n = n || TEXT; return s.length > n ? s.slice(0, n) + '…' : s; }
  function tag(el) { return String(el.localName || '').toLowerCase(); }
  function attr(el, a) { return (el.getAttribute && el.getAttribute(a)) || ''; }
  function role(el) { return attr(el, 'role').trim().split(/\s+/)[0].toLowerCase(); }
  function style(el) { var v = el.ownerDocument.defaultView; return v ? v.getComputedStyle(el) : null; }

  function shown(el) {
    if (el.checkVisibility) return el.checkVisibility({ visibilityProperty: true, checkVisibilityCSS: true });
    var s = style(el);
    return !!s && s.display !== 'none' && s.visibility === 'visible' && el.getClientRects().length > 0;
  }
  /** Left out for screen readers by the page itself. */
  function muted(el) { return attr(el, 'aria-hidden') === 'true' || el.inert === true; }

  /** Children as they are shown: through open shadow roots, slots and frames of the same site. */
  function kids(el) {
    var t = tag(el);
    if (t === 'iframe' || t === 'frame') {
      try { return el.contentDocument && el.contentDocument.body ? [el.contentDocument.body] : []; } catch (e) { return []; }
    }
    if (el.shadowRoot) return el.shadowRoot.childNodes;
    if (t === 'slot' && el.assignedNodes) { var a = el.assignedNodes(); if (a.length) return a; }
    return el.childNodes || [];
  }

  // ---- Names -----------------------------------------------------------------------------------------------------

  function textOf(el, room, depth) {
    var out = '', list = kids(el);
    for (var i = 0; i < list.length && out.length < room; i++) {
      var n = list[i];
      if (n.nodeType === 3) { out += n.nodeValue; continue; }
      if (n.nodeType !== 1) continue;
      var t = tag(n);
      if (t === 'script' || t === 'style' || t === 'noscript' || t === 'template' || muted(n)) continue;
      if (t === 'br') { out += ' '; continue; }
      var st = style(n);
      if (st && (st.display === 'none' || st.visibility === 'hidden')) continue;
      var own = attr(n, 'aria-label');
      if (!own && (t === 'img' || t === 'area')) own = attr(n, 'alt');
      if (!own && t === 'svg') { var ti = n.querySelector('title'); own = ti ? ti.textContent : ''; }
      if (own) { out += ' ' + own + ' '; continue; }
      if (t === 'svg' || t === 'select' || t === 'textarea' || depth > 40) continue;
      var part = textOf(n, room - out.length, depth + 1);
      out += st && st.display.indexOf('inline') === 0 ? part : ' ' + part + ' ';
    }
    return out;
  }

  function byIds(el, ids) {
    var root = el.getRootNode(), out = [];
    ids.split(/\s+/).forEach(function (id) {
      var e = id && root.getElementById ? root.getElementById(id) : null;
      if (e) out.push(attr(e, 'aria-label') || clean(e.textContent));
    });
    return clean(out.join(' '));
  }

  function nameOf(el) {
    var t = tag(el), n = '';
    if (attr(el, 'aria-labelledby')) n = byIds(el, attr(el, 'aria-labelledby'));
    if (!n) n = clean(attr(el, 'aria-label'));
    if (n) return cut(n);
    if (t === 'input' || t === 'select' || t === 'textarea') {
      var ty = String(el.type || '').toLowerCase();
      if (ty === 'submit' || ty === 'button' || ty === 'reset') n = clean(el.value);
      if (!n && ty === 'image') n = clean(attr(el, 'alt'));
      if (!n && el.labels && el.labels.length) n = Array.prototype.map.call(el.labels, function (l) { return clean(textOf(l, TEXT, 0)); }).join(' ');
      return cut(n || attr(el, 'title') || attr(el, 'placeholder'));
    }
    if (t === 'img') return cut(attr(el, 'alt') || attr(el, 'title'));
    if (t === 'fieldset') { var lg = el.querySelector('legend'); return lg ? cut(textOf(lg, TEXT, 0)) : ''; }
    if (t === 'table') { var c = el.querySelector('caption'); return c ? cut(textOf(c, TEXT, 0)) : ''; }
    n = clean(textOf(el, TEXT + 50, 0));
    return cut(n || attr(el, 'title'));
  }

  // ---- Kinds -----------------------------------------------------------------------------------------------------

  var LAND = { main: 'main', nav: 'navigation', header: 'banner', footer: 'contentinfo', aside: 'complementary', search: 'search' };
  var LANDROLE = { main: 1, navigation: 1, banner: 1, contentinfo: 1, complementary: 1, search: 1, region: 1, form: 1 };
  var FIELDROLE = { textbox: 'text', searchbox: 'search', combobox: 'choice', listbox: 'choice', checkbox: 'check', radio: 'radio', 'switch': 'switch', slider: 'slider', spinbutton: 'number' };

  function kindOf(el) {
    var t = tag(el), r = role(el);
    if (r === 'presentation' || r === 'none') { if (t !== 'a' && t !== 'button' && t !== 'input') return null; r = ''; }
    if (r === 'heading') return { k: 'h', v: String(Math.min(6, Math.max(1, parseInt(attr(el, 'aria-level'), 10) || 2))) };
    if (!r && /^h[1-6]$/.test(t)) return { k: 'h', v: t.charAt(1) };
    if (r === 'link' || (!r && t === 'a' && el.hasAttribute('href')) || (!r && t === 'area' && el.hasAttribute('href'))) return { k: 'a', v: '' };
    if (FIELDROLE[r]) return { k: 'f', v: FIELDROLE[r] };
    if (r === 'button' || r === 'tab' || r === 'menuitem' || (!r && (t === 'button' || t === 'summary'))) return { k: 'b', v: r === 'tab' ? 'tab' : '' };
    if (t === 'input') {
      var ty = String(el.type || 'text').toLowerCase();
      if (ty === 'hidden') return null;
      if (ty === 'submit' || ty === 'button' || ty === 'reset' || ty === 'image') return { k: 'b', v: '' };
      return { k: 'f', v: { checkbox: 'check', radio: 'radio', range: 'slider', password: 'password', email: 'email', tel: 'tel', number: 'number', search: 'search', url: 'url', date: 'date', time: 'date', month: 'date', week: 'date', 'datetime-local': 'date', file: 'file', color: 'color' }[ty] || 'text' };
    }
    if (t === 'select') return { k: 'f', v: 'choice' };
    if (t === 'textarea' || (el.isContentEditable && el.parentElement && !el.parentElement.isContentEditable)) return { k: 'f', v: 'text' };
    if (LANDROLE[r]) return (r === 'region' || r === 'form') && !(attr(el, 'aria-label') || attr(el, 'aria-labelledby')) ? null : { k: 'l', v: r };
    if (!r && LAND[t]) {
      if ((t === 'header' || t === 'footer') && el.closest('article,section,main,aside,nav')) return null;
      return { k: 'l', v: LAND[t] };
    }
    if (t === 'table' && !r && el.rows && el.rows.length > 1 && (el.querySelector('th') || el.querySelector('caption'))) return { k: 't', v: String(el.rows.length) };
    if (t === 'img' && !el.closest('a,button') && el.width > 40 && el.height > 40 && attr(el, 'alt') !== '') return { k: 'i', v: '' };
    if (t === 'video' || t === 'audio') return { k: 'm', v: t };
    if ((t === 'iframe' || t === 'frame') && !reachable(el) && el.offsetWidth > 60 && el.offsetHeight > 40) return { k: 'x', v: '' };
    return null;
  }
  function reachable(f) { try { return !!(f.contentDocument && f.contentDocument.body); } catch (e) { return false; } }

  var SECRET = /(^|\s)(cc-|one-time-code|current-password|new-password)/;
  function fieldState(el, v) {
    var s = [];
    if (el.required || attr(el, 'aria-required') === 'true') s.push('required');
    if (el.disabled || attr(el, 'aria-disabled') === 'true') s.push('off');
    var bad = attr(el, 'aria-invalid');
    try { if (!bad && el.matches(':user-invalid')) bad = 'true'; } catch (e) { /* older engine */ }
    if (bad && bad !== 'false') s.push('invalid');
    if (v === 'check' || v === 'radio' || v === 'switch') s.push((el.checked === true || attr(el, 'aria-checked') === 'true') ? 'on' : 'unticked');
    else if (v !== 'password' && !SECRET.test(attr(el, 'autocomplete')) && (tag(el) === 'input' || tag(el) === 'textarea') && v !== 'slider' && v !== 'color' && v !== 'file') s.push(el.value ? 'filled' : 'empty');
    return s;
  }

  function web(u) { return /^https?:/i.test(u) ? u : ''; }
  function here(u) { return u.split('#')[0] === location.href.split('#')[0] && u.indexOf('#') >= 0; }

  // ---- Walking ---------------------------------------------------------------------------------------------------

  function walk(root, visit) {
    var stop = false;
    (function step(el, depth) {
      if (stop || depth > 400) return;
      var list = kids(el);
      for (var i = 0; i < list.length && !stop; i++) {
        var n = list[i];
        if (n.nodeType !== 1) continue;
        var t = tag(n);
        if (t === 'script' || t === 'style' || t === 'template' || t === 'noscript' || t === 'head' || muted(n)) continue;
        if (late()) { stop = true; return; }
        var r = visit(n);
        if (r === false) { stop = true; return; }
        if (r !== 'skip') step(n, depth + 1);
      }
    })(root, 0);
    return !stop;
  }

  function remember(list) { window[KEY] = list.map(function (e) { return typeof WeakRef === 'function' ? new WeakRef(e) : { deref: function () { return e; } }; }); }
  function recall(i) { var l = window[KEY]; var e = l && l[i] ? l[i].deref() : null; return e && e.isConnected ? e : null; }

  function collect() {
    var items = [], els = [], whole = document.body ? walk(document.body, function (el) {
      var k = kindOf(el);
      if (!k) return;
      if (!shown(el)) { if (k.k === 'f' && el.labels && el.labels.length && shown(el.labels[0])) { /* a styled box over the real one */ } else return; }
      // The name of a part of the page is only what its author called it, not all the text inside.
      var it = { k: k.k, v: k.v, n: k.k === 'l' ? cut(attr(el, 'aria-labelledby') ? byIds(el, attr(el, 'aria-labelledby')) : attr(el, 'aria-label')) : nameOf(el), r: els.length };
      if (k.k === 'f') {
        it.s = fieldState(el, k.v);
        if (it.s.indexOf('invalid') >= 0) {
          var why = attr(el, 'aria-errormessage') || attr(el, 'aria-describedby');
          it.e = cut(why ? byIds(el, why) : el.validationMessage, 160);
        }
      } else if (k.k === 'a') {
        var u = el.href && el.href.baseVal === undefined ? String(el.href) : '';
        it.u = web(u).slice(0, 4000);
        if (u && here(u)) it.s = ['here'];
        else if (u && !it.u) it.s = ['other'];
      } else if (k.k === 'b' && (el.disabled || attr(el, 'aria-disabled') === 'true')) it.s = ['off'];
      if (k.k === 'b' && attr(el, 'aria-expanded')) it.s = (it.s || []).concat(attr(el, 'aria-expanded') === 'true' ? 'open' : 'shut');
      if (!it.n && (k.k === 'h')) return;
      items.push(it); els.push(el);
      if (items.length >= LIMIT) return false;
    }) : true;
    remember(els);
    return { items: items, whole: whole };
  }

  // ---- Moving ----------------------------------------------------------------------------------------------------

  /** Puts the page's focus on an element, so the screen reader goes there too. Nothing is pressed. */
  function land(el) {
    if (!el) return { ok: false };
    var n = nameOf(el);
    if (el.tabIndex < 0 && !el.hasAttribute('tabindex')) el.setAttribute('tabindex', '-1');
    try { if (el.ownerDocument.activeElement === el) el.blur(); } catch (e) { /* nothing to leave */ }
    el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
    el.focus({ preventScroll: true });
    var a = el.getRootNode().activeElement;
    return { ok: a === el, n: n };
  }

  function mainPart() {
    var m = null;
    ['main', '[role=main]', 'article', '#main', '#content', '#main-content', '#contents'].some(function (q) {
      m = Array.prototype.find.call(document.querySelectorAll(q), function (e) { return shown(e) && clean(e.textContent).length > 80; });
      return !!m;
    });
    var from = m || document.body;
    var h = null;
    if (from) (m ? ['h1,h2,h3,[role=heading]'] : ['h1', '[role=heading][aria-level="1"]']).some(function (q) {
      h = Array.prototype.find.call(from.querySelectorAll(q), function (e) { return shown(e) && !e.closest('[aria-hidden=true]') && nameOf(e); });
      return !!h;
    });
    if (h || m) return h || m;
    // Nothing on the page says where it begins: the first heading or longer text outside menus will do.
    return Array.prototype.find.call(document.querySelectorAll('h1,h2,h3,p'), function (e) {
      return shown(e) && !e.closest('nav,header,footer,aside,[aria-hidden=true]') && nameOf(e).length > (tag(e) === 'p' ? 60 : 0);
    }) || null;
  }

  // ---- Windows that lie over the page ------------------------------------------------------------------------------

  var COOKIE = /cookie|consent|gdpr|onetrust|didomi|quantcast|cmp|クッキー/i;
  var POP = /popup|pop-up|modal|overlay|interstitial|newsletter|subscribe|lightbox|appbanner|app-banner/i;
  function covers(el) {
    var r = el.getBoundingClientRect(), w = innerWidth, h = innerHeight;
    var x = Math.min(r.right, w) - Math.max(r.left, 0), y = Math.min(r.bottom, h) - Math.max(r.top, 0);
    return x > 0 && y > 0 && w * h > 0 ? x * y / (w * h) : 0;
  }
  function floats(el) {
    for (var e = el, top = null; e && e.nodeType === 1; e = e.parentElement || (e.getRootNode().host || null)) {
      var s = style(e);
      if (s && s.position === 'fixed') top = e;
      if (e === document.body) return top;
    }
    return top;
  }
  function windows() {
    var found = [];
    function add(e) { if (e && e !== document.body && e !== document.documentElement && found.indexOf(e) < 0) found.push(e); }
    Array.prototype.forEach.call(document.querySelectorAll('dialog[open],[role=dialog],[role=alertdialog],[aria-modal=true]'), function (e) {
      if (shown(e) && !muted(e) && covers(e) > 0.003) add(e);
    });
    for (var i = 1; i < 6; i++) for (var j = 1; j < 10; j++) {
      var hit = document.elementFromPoint(innerWidth * i / 6, innerHeight * j / 10), f = hit && floats(hit);
      if (!f) continue;
      var mark = f.id + ' ' + attr(f, 'class') + ' ' + attr(f, 'aria-label'), part = covers(f);
      if (part > 0.3 || (part > 0.08 && (COOKIE.test(mark) || POP.test(mark) || /cookie|クッキー/i.test((f.textContent || '').slice(0, 2000))))) add(f);
    }
    // A window inside another one is the same window.
    found = found.filter(function (e) { return !found.some(function (o) { return o !== e && o.contains(e); }); });
    return found.filter(function (e) { return clean(textOf(e, 60, 0)).length > 0 || e.querySelector('button,a[href],input'); });
  }
  function windowInfo() {
    var w = windows();
    window[Symbol.for('kapamilya.serena.browser.windows')] = w;
    return w.map(function (e, i) {
      var h = Array.prototype.find.call(e.querySelectorAll('h1,h2,h3,h4,[role=heading]'), function (x) { return shown(x) && nameOf(x); });
      var text = clean(textOf(e, 1500, 0)), mark = e.id + ' ' + attr(e, 'class') + ' ' + text;
      return { r: i, n: cut(attr(e, 'aria-labelledby') ? byIds(e, attr(e, 'aria-labelledby')) : attr(e, 'aria-label') || (h ? nameOf(h) : text), 120), c: COOKIE.test(mark) };
    });
  }
  function hideWindow(i) {
    var l = window[Symbol.for('kapamilya.serena.browser.windows')], e = l && l[i];
    if (!e || !e.isConnected) return { ok: false };
    if (tag(e) === 'dialog' && e.open && e.close) { try { e.close(); } catch (x) { /* hidden below */ } }
    e.style.setProperty('display', 'none', 'important');
    // The grey sheet behind it: it covers everything and says nothing.
    for (var n = 0; n < 4; n++) {
      var hit = document.elementFromPoint(innerWidth / 2, innerHeight / 2), f = hit && floats(hit);
      if (!f || f === document.body || covers(f) < 0.9 || clean(textOf(f, 40, 0)).length > 10) break;
      f.style.setProperty('display', 'none', 'important');
    }
    [document.documentElement, document.body].forEach(function (b) {
      var s = style(b);
      if (s.overflowY === 'hidden') b.style.setProperty('overflow', 'visible', 'important');
      if (s.position === 'fixed') b.style.setProperty('position', 'static', 'important');
    });
    // Pages hide the rest from screen readers while a window is open. Give it back.
    Array.prototype.forEach.call(document.body.children, function (c) {
      if (c !== e && muted(c) && shown(c) && clean(c.textContent).length > 200) { c.removeAttribute('aria-hidden'); c.inert = false; }
    });
    return { ok: true };
  }

  // ---- Buttons and links without a name ------------------------------------------------------------------------------

  /** Guesses a name for controls that have none, from icon names and addresses. The app marks every guess as one. */
  function guessNames() {
    var words = arg.words || [], prefix = String(arg.prefix || '%s'), n = 0;
    function known(s) {
      s = ' ' + s.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase().replace(/[^a-z0-9]+/g, ' ') + ' ';
      for (var i = 0; i < words.length; i++) for (var j = 0; j < words[i][0].length; j++) if (s.indexOf(' ' + words[i][0][j] + ' ') >= 0) return words[i][1];
      return '';
    }
    function fileName(u) {
      var p = String(u || '').split(/[?#]/)[0].split('/').pop().replace(/\.[a-z0-9]{2,5}$/i, '');
      try { p = decodeURIComponent(p); } catch (e) { /* as it is */ }
      p = p.replace(/[-_+.]+/g, ' ').trim();
      return p.length > 2 && p.length < 40 && !/\d{4,}|^(?=.*\d)[0-9a-f ]{5,}$|^(index|image|img|icon|default|logo|banner|bnr|btn|button|thumb|spacer|blank)[ \d]*$/i.test(p) ? p : '';
    }
    if (document.body) walk(document.body, function (el) {
      var k = kindOf(el);
      if (!k || (k.k !== 'a' && k.k !== 'b') || nameOf(el) || !shown(el)) return;
      var hints = [el.id, attr(el, 'class'), attr(el, 'name'), attr(el, 'data-icon'), attr(el, 'data-testid'), attr(el, 'data-action')], g = '';
      Array.prototype.slice.call(el.querySelectorAll('img,svg,use,i,span'), 0, 8).forEach(function (c) {
        hints.push(attr(c, 'class'), c.id, attr(c, 'data-icon'), attr(c, 'href') || attr(c, 'xlink:href'), fileName(attr(c, 'src')));
      });
      for (var i = 0; i < hints.length && !g; i++) g = known(String(hints[i] || ''));
      if (!g) { var im = el.querySelector('img'); g = im ? fileName(im.getAttribute('src')) : ''; }
      if (!g && k.k === 'a' && web(String(el.href))) g = fileName(el.pathname) || (el.host !== location.host && !/^(cdn|img|image|static|assets)\d*\./i.test(el.host) ? el.host : '');
      if (!g) return;
      el.setAttribute('aria-label', prefix.split('%s').join(g));
      if (++n >= 300) return false;
    });
    return { n: n };
  }

  // ---- Text ------------------------------------------------------------------------------------------------------

  var BLOCK = /^(address|article|aside|blockquote|body|center|dd|details|dialog|div|dl|dt|fieldset|figcaption|figure|footer|form|h[1-6]|header|hr|li|main|nav|ol|p|pre|section|summary|table|tbody|td|tfoot|th|thead|tr|ul|legend|caption|menu)$/;

  /** The text as a flat list of headings, paragraphs, list items, table rows and pictures. */
  function blocks(root, live, withElements) {
    var out = [], text = '', links = [], owner = null, state = { k: 'p', v: '' }, full = false;
    function flush() {
      var t = clean(text);
      if (t && out.length < 3000) {
        var b = { k: state.k, t: t.slice(0, 6000) };
        if (state.v) b.v = state.v;
        if (links.length) b.l = links.slice(0, 20);
        if (withElements) b.el = owner;
        out.push(b);
      }
      if (out.length >= 3000) full = true;
      text = ''; links = []; owner = null;
    }
    function row(tr, heads) {
      var cells = Array.prototype.map.call(tr.cells, function (c, i) {
        var t = clean(live ? textOf(c, 1000, 0) : c.textContent);
        return t && heads && heads[i] && heads[i] !== t && tag(c) !== 'th' ? heads[i] + ': ' + t : t;
      }).filter(Boolean);
      if (!cells.length) return;
      var b = { k: 'r', t: cells.join(String(arg.sep || ', ')).slice(0, 6000) }, l = [];
      Array.prototype.forEach.call(tr.querySelectorAll('a[href]'), function (a) { var u = web(String(a.href)); if (u && clean(a.textContent)) l.push({ t: cut(a.textContent, 120), u: u }); });
      if (l.length) b.l = l.slice(0, 20);
      if (withElements) b.el = tr;
      out.push(b);
    }
    (function step(node, depth) {
      if (full || depth > 300) return;
      var list = live ? kids(node) : node.childNodes;
      for (var i = 0; i < list.length && !full; i++) {
        var n = list[i];
        if (n.nodeType === 3) { if (n.nodeValue.trim()) { owner = owner || n.parentElement; } text += n.nodeValue; continue; }
        if (n.nodeType !== 1) continue;
        if (late()) { full = true; return; }
        var t = tag(n);
        if (/^(script|style|template|noscript|svg|select|textarea|input|button|object|canvas|video|audio)$/.test(t) && !(withElements && t === 'button')) continue;
        if (live && (muted(n) || !(shown(n) || (style(n) || {}).display === 'contents'))) continue;
        if (t === 'br') { text += ' '; continue; }
        if (t === 'img') {
          var alt = clean(attr(n, 'alt'));
          if (alt && !withElements) { flush(); out.push({ k: 'i', t: cut(alt, 1000) }); }
          continue;
        }
        if (t === 'table' && n.rows && n.rows.length > 1 && n.querySelector('th') && !n.querySelector('table')) {
          flush();
          var first = n.rows[0], heads = first && first.cells.length > 1 && Array.prototype.every.call(first.cells, function (c) { return tag(c) === 'th'; })
            ? Array.prototype.map.call(first.cells, function (c) { return clean(c.textContent); }) : null;
          Array.prototype.slice.call(n.rows, 0, 500).forEach(function (r) { row(r, r === first ? null : heads); });
          continue;
        }
        var isBlock = BLOCK.test(t);
        if (!isBlock && live) { var s = style(n); isBlock = !!s && !/^(inline|contents|ruby)/.test(s.display); }
        // Readings above Chinese characters would be spoken twice.
        if (t === 'rt' || t === 'rp') continue;
        if (!isBlock) {
          var at = text.length;
          step(n, depth + 1);
          if (t === 'a' && n.hasAttribute('href')) {
            var u = web(String(n.href)), w = clean(text.slice(at));
            if (u && w && !here(u)) links.push({ t: cut(w, 120), u: u.slice(0, 4000) });
          }
          continue;
        }
        flush();
        var was = state;
        if (/^h[1-6]$/.test(t)) state = { k: 'h', v: t.charAt(1) };
        else if (t === 'li' || t === 'dd') state = { k: 'l', v: '' };
        else if (t === 'blockquote') state = { k: 'q', v: '' };
        step(n, depth + 1);
        flush();
        state = was;
      }
    })(root, 0);
    flush();
    return { list: out, whole: !full };
  }

  function lang() { return (document.documentElement.getAttribute('lang') || '').slice(0, 20); }

  function read() {
    var a = null;
    if (!arg.all && typeof Readability === 'function') {
      try { a = new Readability(document.cloneNode(true), { charThreshold: 250, maxElemsToParse: 40000 }).parse(); } catch (e) { a = null; }
    }
    if (a && a.content && clean(a.textContent).length > 200) {
      var d = new DOMParser().parseFromString(a.content, 'text/html');
      started = Date.now();
      var b = blocks(d.body, false, false);
      return { title: cut(a.title || document.title), by: cut(a.byline, 120), lang: (a.lang || lang()).slice(0, 20), blocks: b.list, whole: b.whole, article: true };
    }
    started = Date.now();
    var w = document.body ? blocks(document.body, true, false) : { list: [], whole: true };
    return { title: cut(document.title), by: '', lang: lang(), blocks: w.list, whole: w.whole, article: false };
  }

  function fold(s) { return s.normalize('NFKC').toLowerCase().replace(/[\u30a1-\u30f6]/g, function (c) { return String.fromCharCode(c.charCodeAt(0) - 0x60); }); }
  function find() {
    var q = fold(clean(arg.q)), hits = [], els = [];
    if (!q || !document.body) return { hits: [] };
    var b = blocks(document.body, true, true);
    b.list.some(function (x) {
      var t = x.t, f = fold(t), at = f.indexOf(q);
      if (at < 0) return false;
      // Folding can change the length, so the place in the shown text is only near enough.
      var from = Math.max(0, at - 40), to = Math.min(t.length, at + q.length + 80);
      hits.push({ r: els.length, n: (from > 0 ? '…' : '') + t.slice(from, to) + (to < t.length ? '…' : '') });
      els.push(x.el);
      return hits.length >= 100;
    });
    remember(els);
    return { hits: hits, whole: b.whole };
  }

  // ---- After loading -----------------------------------------------------------------------------------------------

  function summary() {
    var c = { h: 0, a: 0, f: 0, b: 0, x: 0 }, pw = false;
    var whole = document.body ? walk(document.body, function (el) {
      var k = kindOf(el);
      if (!k || c[k.k] === undefined || !shown(el)) return;
      c[k.k]++;
      if (k.v === 'password') pw = true;
    }) : true;
    return { h: c.h, a: c.a, f: c.f, b: c.b, x: c.x, password: pw, whole: whole, main: !!mainPart(), windows: windowInfo(), lang: lang() };
  }

  var out;
  try {
    switch (cmd) {
      case 'collect': out = collect(); break;
      case 'jump': out = land(recall(arg.r)); break;
      case 'main': out = land(mainPart()); break;
      case 'windows': out = { windows: windowInfo() }; break;
      case 'toWindow': {
        var l = window[Symbol.for('kapamilya.serena.browser.windows')], e = l && l[arg.r];
        var h = e && e.isConnected ? (e.querySelector('h1,h2,h3,h4,[role=heading]') || e) : null;
        out = land(h); break;
      }
      case 'hide': out = hideWindow(arg.r); break;
      case 'names': out = guessNames(); break;
      case 'read': out = read(); break;
      case 'find': out = find(); break;
      case 'back': {
        var want = arg.urls || [];
        out = land(Array.prototype.find.call(document.querySelectorAll('a[href]'), function (x) { return want.indexOf(String(x.href)) >= 0 && shown(x); }) || null);
        break;
      }
      case 'quiet': {
        var n = 0;
        Array.prototype.forEach.call(document.querySelectorAll('video,audio'), function (m) { if (!m.paused) { m.pause(); n++; } });
        out = { n: n }; break;
      }
      case 'summary': out = summary(); break;
      default: out = { error: 'unknown' };
    }
  } catch (e) { out = { error: String(e && e.message).slice(0, 200) }; }
  return JSON.stringify(out);
})
