/*
 * aynu-aio compact card isolation for the official Pinduoduo identity WebView.
 *
 * Route B fallback: strictly hide every element/text outside the official barcode
 * element inside the SAME WebView. It never reads code values, image data, cookies,
 * tokens or network data; never draws/redraws a code; never logs, stores or exports.
 * apply(boolean) toggles isolation; with true it returns {ok, height, width} where height
 * is the live measured content height (no fixed crop). with false it restores everything.
 * While already isolated with the same current barcode, apply(true) only re-measures so
 * polling never tears the isolation down and back up.
 */
;(function () {
 'use strict';
 if (window.top !== window || location.origin !== 'https://m.pinduoduo.net') return;
 if (window.AynuPddCard) return;

 var STYLE_ID = 'aynu-pdd-card-isolation-style';
 var css = ''
  + 'html.aynu-card-isolated,html.aynu-card-isolated body{background:#ffffff!important;margin:0!important;min-height:0!important;height:auto!important;overflow:hidden!important}'
  + 'html.aynu-card-isolated body{padding:2px 0!important}'
  + 'html.aynu-card-isolated body>*:not(#hc-pdd-shell):not(script):not(style):not(link){display:none!important}'
  + 'html.aynu-card-isolated #hc-pdd-shell{background:transparent!important;padding:0!important;margin:0!important;overflow:visible!important}'
  + 'html.aynu-card-isolated [data-aynu-card-hide]{display:none!important}'
  + 'html.aynu-card-isolated [data-aynu-card-path]{display:flex!important;align-items:center!important;justify-content:center!important;flex-direction:column!important;width:100%!important;max-width:100%!important;height:auto!important;min-height:0!important;max-height:none!important;margin:0!important;padding:0!important;border:none!important;border-radius:0!important;background:transparent!important;box-shadow:none!important;overflow:visible!important;position:static!important;transform:none!important;font-size:0!important;line-height:0!important;color:transparent!important;letter-spacing:0!important}'
  + 'html.aynu-card-isolated [data-aynu-card-text]{font-size:0!important;line-height:0!important;color:transparent!important;letter-spacing:0!important}'
  + 'html.aynu-card-isolated [data-aynu-card-keep]{display:block!important;flex:0 0 auto!important;margin:0 auto!important}'
  + 'html.aynu-card-isolated [data-aynu-card-keep] *{visibility:visible!important;opacity:1!important}';

 function ensureStyle() {
  if (document.getElementById(STYLE_ID)) return;
  var style = document.createElement('style');
  style.id = STYLE_ID;
  style.textContent = css;
  (document.head || document.documentElement).appendChild(style);
 }

 var hiddenEls = [];
 var pathEls = [];
 var textEls = [];
 var keepEl = null;
 var observer = null;
 var observedShell = null;
 var reisolateQueued = false;

 function restore() {
  var i;
  for (i = 0; i < hiddenEls.length; i++) {
   try { hiddenEls[i].removeAttribute('data-aynu-card-hide'); } catch (e) {}
  }
  for (i = 0; i < pathEls.length; i++) {
   try { pathEls[i].removeAttribute('data-aynu-card-path'); } catch (e) {}
  }
  for (i = 0; i < textEls.length; i++) {
   try { textEls[i].removeAttribute('data-aynu-card-text'); } catch (e) {}
  }
  if (keepEl) {
   try { keepEl.removeAttribute('data-aynu-card-keep'); } catch (e) {}
  }
  hiddenEls = [];
  pathEls = [];
  textEls = [];
  keepEl = null;
  if (document.documentElement) document.documentElement.classList.remove('aynu-card-isolated');
 }

 function hideSiblings(node, parent) {
  if (!parent) return;
  var children = parent.childNodes;
  for (var i = 0; i < children.length; i++) {
   var child = children[i];
   if (child === node) continue;
   if (child.nodeType === 1) {
    var tag = child.tagName;
    if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'LINK' || tag === 'META' || tag === 'HEAD') continue;
    child.setAttribute('data-aynu-card-hide', '1');
    hiddenEls.push(child);
   } else if (child.nodeType === 3 && /\S/.test(child.nodeValue || '')) {
    parent.setAttribute('data-aynu-card-text', '1');
    if (textEls.indexOf(parent) === -1) textEls.push(parent);
   }
  }
 }

 function findBarcode() {
  var mount = document.getElementById('hc-pdd-identity');
  if (!mount) return null;
  return mount.querySelector('.hc-pdd-barcode,.hc-pdd-qr');
 }

 function readyBarcode(barcode) {
  if (!barcode) return false;
  if (barcode.tagName === 'IMG') {
   return !!(barcode.complete && barcode.naturalWidth > 0);
  }
  return true;
 }

 function ensureObserver() {
  if (typeof MutationObserver !== 'function') return;
  var shell = document.getElementById('hc-pdd-shell');
  if (!shell || observedShell === shell) return;
  if (observer) {
   try { observer.disconnect(); } catch (e) {}
  }
  observedShell = shell;
  try {
   observer = new MutationObserver(function (records) {
    if (!document.documentElement || !document.documentElement.classList.contains('aynu-card-isolated')) return;
    for (var i = 0; i < records.length; i++) {
     if (records[i].type === 'childList') {
      if (reisolateQueued) return;
      reisolateQueued = true;
      setTimeout(function () {
       reisolateQueued = false;
       try {
        if (document.documentElement && document.documentElement.classList.contains('aynu-card-isolated')) isolate();
       } catch (e) {}
      }, 0);
      return;
     }
    }
   });
   observer.observe(shell, { childList: true, subtree: true });
  } catch (e) {}
 }

 function measure(barcode) {
  var rect = barcode.getBoundingClientRect();
  var height = Math.ceil(document.documentElement.scrollHeight || document.body.scrollHeight || 0);
  var width = Math.round(rect.width || 0);
  if (height > 360) return { ok: false, height: 0, loading: false, tooTall: true };
  if (rect.height < 20 || rect.width < 40 || height < 24) return { ok: false, height: 0, loading: true };
  return { ok: true, height: height, width: width };
 }

 function currentIsolation() {
  var html = document.documentElement;
  if (!html || !html.classList.contains('aynu-card-isolated')) return false;
  if (!keepEl || !keepEl.isConnected || !keepEl.hasAttribute('data-aynu-card-keep')) return false;
  return findBarcode() === keepEl;
 }

 function isolate() {
  ensureStyle();
  var html = document.documentElement;
  if (!html || !document.body) return { ok: false, height: 0, loading: true };
  var shell = document.getElementById('hc-pdd-shell');
  if (!shell || html.classList.contains('hc-pdd-source-mode')) {
   restore();
   return { ok: false, height: 0, loading: false };
  }
  ensureObserver();
  if (currentIsolation()) {
   var kept = measure(keepEl);
   if (!kept.tooTall) return kept;
   restore();
   return { ok: false, height: 0, loading: false };
  }
  restore();
  var barcode = findBarcode();
  if (!barcode) return { ok: false, height: 0, loading: true };
  if (!readyBarcode(barcode)) return { ok: false, height: 0, loading: true };

  var node = barcode;
  while (node && node !== document.body) {
   var parent = node.parentElement;
   if (!parent) break;
   hideSiblings(node, parent);
   if (parent !== document.body) {
    parent.setAttribute('data-aynu-card-path', '1');
    pathEls.push(parent);
   }
   node = parent;
  }
  barcode.setAttribute('data-aynu-card-keep', '1');
  keepEl = barcode;
  html.classList.add('aynu-card-isolated');

  var measured = measure(barcode);
  if (measured.ok || measured.loading) return measured;
  restore();
  return { ok: false, height: 0, loading: false };
 }

 function clear() {
  restore();
  return { ok: true, height: 0, loading: false };
 }

 window.AynuPddCard = {
  apply: function (on) {
   try { return on ? isolate() : clear(); }
   catch (e) { restore(); return { ok: false, height: 0, loading: false }; }
  },
  clear: clear
 };
})();
