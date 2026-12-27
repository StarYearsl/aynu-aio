// Synthetic DOM regression for the PDD compact card isolation script (Route B fallback).
// Requires linkedom (dev-only, not shipped): npm install linkedom@0.18.12
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { parseHTML } from 'linkedom';

const scriptUrl = process.env.PDD_ISOLATION_JS || new URL('../app/src/main/assets/pickup/pdd-card-isolation.js', import.meta.url);
const script = readFileSync(scriptUrl, 'utf8');

const PAGE_HTML = `<!doctype html><html><head></head><body>
<div id="__next"><div class="raw-official">官方原始页面文字 手机号 不应露出</div></div>
<div id="hc-pdd-shell">
  <section class="hc-pdd-card">
    <div class="hc-pdd-heading"><h2>身份码</h2><button data-hc-pdd-refresh="identity">刷新</button></div>
    <div class="hc-pdd-content" id="hc-pdd-identity">
      <div class="hc-pdd-code">
        <div class="hc-pdd-phone">已绑定取件手机号：138****0000</div>
        <img class="hc-pdd-barcode" src="data:image/png;base64,c3ludGhldGlj" alt="拼多多官方条码">
        <div class="hc-pdd-tips">身份码仅供本人使用 刷新 提示文字</div>
      </div>
    </div>
  </section>
  <section class="hc-pdd-card">
    <div class="hc-pdd-heading"><h2>取件码</h2></div>
    <div class="hc-pdd-content" id="hc-pdd-parcels">取件码列表 不应露出</div>
  </section>
  <a id="hc-logout">退出登录</a>
</div>
<body>`;

function fixture({ bbox = { width: 280, height: 100, top: 0, left: 0, bottom: 100, right: 280 }, scrollHeight = 120, imgComplete = true, imgWidth = 200, sourceMode = false, withBarcode = true } = {}) {
  const html = withBarcode ? PAGE_HTML : PAGE_HTML.replace(/<img class="hc-pdd-barcode"[^>]*>/, '');
  const { document } = parseHTML(html);
  const window = { top: null, document };
  window.top = window;
  if (!withBarcode) {
    const removed = document.querySelector('.hc-pdd-barcode');
    if (removed) removed.remove();
  }
  const barcode = document.querySelector('.hc-pdd-barcode');
  if (barcode) {
    Object.defineProperty(barcode, 'complete', { value: imgComplete, configurable: true });
    Object.defineProperty(barcode, 'naturalWidth', { value: imgWidth, configurable: true });
    barcode.getBoundingClientRect = () => bbox;
  }
  Object.defineProperty(document.documentElement, 'scrollHeight', { value: scrollHeight, configurable: true });
  document.body.scrollHeight = scrollHeight;
  if (sourceMode) document.documentElement.classList.add('hc-pdd-source-mode');
  const logs = [];
  const context = {
    window,
    document,
    location: { origin: 'https://m.pinduoduo.net', pathname: '/mdkd/package', href: 'https://m.pinduoduo.net/mdkd/package?tab=ID_CODE' },
    MutationObserver: document.defaultView && document.defaultView.MutationObserver,
    setTimeout: (fn) => { if (typeof fn === 'function') fn(); return 1; },
    console: { info: (m) => logs.push(String(m)), log() {}, warn() {}, error() {} }
  };
  runInNewContext(script, context);
  return { document, window, context, logs };
}

function visibleText(node) {
  let out = '';
  for (const child of node.childNodes) {
    if (child.nodeType === 3) {
      if (child.nodeValue.trim()) out += child.nodeValue;
    } else if (child.nodeType === 1) {
      if (child.hasAttribute('data-aynu-card-hide')) continue;
      if (child.hasAttribute('data-aynu-card-keep')) continue; // official barcode element itself only
      out += visibleText(child);
    }
  }
  return out;
}

// 1. Isolation hides every non-barcode element/text and returns measured live height.
const f = fixture();
const r = f.window.AynuPddCard.apply(true);
assert.equal(r.ok, true, 'isolation succeeds');
assert.equal(r.height, 120, 'returns measured live height, not fixed crop');
assert.ok(f.document.documentElement.classList.contains('aynu-card-isolated'));
const firstKeep = f.document.querySelector('.hc-pdd-barcode');
const repeated = f.window.AynuPddCard.apply(true);
assert.equal(repeated.ok, true, 'repeated apply is idempotent');
assert.equal(repeated.height, 120, 'repeated apply keeps the measured height');
assert.equal(f.document.querySelector('.hc-pdd-barcode'), firstKeep, 'same barcode element stays isolated');
const shell = f.document.getElementById('hc-pdd-shell');
for (const sel of ['.hc-pdd-heading', '.hc-pdd-phone', '.hc-pdd-tips', '#hc-logout', '#__next', 'section:nth-of-type(2)']) {
  const el = f.document.querySelector(sel);
  assert.ok(el && el.hasAttribute('data-aynu-card-hide'), `hidden: ${sel}`);
}
assert.ok(f.document.querySelector('section:nth-of-type(2)').contains(f.document.getElementById('hc-pdd-parcels')), 'parcels card hidden through its hidden section ancestor');
assert.equal(f.document.querySelector('.hc-pdd-barcode').hasAttribute('data-aynu-card-keep'), true);
assert.equal(visibleText(shell).trim(), '', 'no residual phone/refresh/tips/parcel/logout text visible in shell');
assert.equal(f.document.querySelectorAll('[data-aynu-card-path]').length > 0, true);

// 1b. A transiently unmeasurable viewport (e.g. during fullscreen return) must not tear
// down isolation and flash the full official page; it reports loading and retries later.
const originalMeasure = firstKeep.getBoundingClientRect;
firstKeep.getBoundingClientRect = () => ({ width: 0, height: 0, top: 0, left: 0, bottom: 0, right: 0 });
Object.defineProperty(f.document.documentElement, 'scrollHeight', { value: 0, configurable: true });
const transient = f.window.AynuPddCard.apply(true);
assert.equal(transient.ok, false);
assert.equal(transient.loading, true, 'transient zero size reports loading, not a hard failure');
assert.ok(f.document.documentElement.classList.contains('aynu-card-isolated'), 'isolation survives transient zero size');
assert.equal(firstKeep.hasAttribute('data-aynu-card-keep'), true, 'barcode stays kept while remeasuring');
assert.equal(f.document.querySelector('.hc-pdd-heading').hasAttribute('data-aynu-card-hide'), true, 'hidden chrome stays hidden');
assert.equal(visibleText(shell).trim(), '', 'no full page text flashes while remeasuring');
firstKeep.getBoundingClientRect = originalMeasure;
Object.defineProperty(f.document.documentElement, 'scrollHeight', { value: 120, configurable: true });
const recovered = f.window.AynuPddCard.apply(true);
assert.equal(recovered.ok, true);
assert.equal(recovered.height, 120);

// 2. Official refresh DOM replacement: new phone/tips must be isolated again.
f.document.getElementById('hc-pdd-identity').innerHTML =
  '<div class="hc-pdd-code"><div class="hc-pdd-phone">已绑定取件手机号：139****1111</div>' +
  '<img class="hc-pdd-barcode" src="data:image/png;base64,bmV3">' +
  '<div class="hc-pdd-tips">刷新后仍然不应露出的提示</div></div>';
const newBarcode = f.document.querySelector('.hc-pdd-barcode');
Object.defineProperty(newBarcode, 'complete', { value: true });
Object.defineProperty(newBarcode, 'naturalWidth', { value: 200 });
newBarcode.getBoundingClientRect = () => ({ width: 280, height: 104, top: 0, left: 0, bottom: 104, right: 280 });
const r2 = f.window.AynuPddCard.apply(true);
assert.equal(r2.ok, true);
assert.equal(visibleText(shell).trim(), '', 'refreshed phone/tips remain isolated');
assert.ok(f.document.querySelector('.hc-pdd-phone').hasAttribute('data-aynu-card-hide'));
assert.ok(f.document.querySelector('.hc-pdd-tips').hasAttribute('data-aynu-card-hide'));

// 3. Fullscreen/off restores all official elements (refresh/verify/magnify unaffected).
const off = f.window.AynuPddCard.apply(false);
assert.equal(off.height, 0);
assert.equal(f.document.documentElement.classList.contains('aynu-card-isolated'), false);
for (const attr of ['data-aynu-card-hide', 'data-aynu-card-path', 'data-aynu-card-text', 'data-aynu-card-keep']) {
  assert.equal(f.document.querySelectorAll('[' + attr + ']').length, 0, 'restored ' + attr);
}

// 4. Missing / unloaded barcode or source-mode page fails closed (never a blind crop).
const missing = fixture({ withBarcode: false });
assert.equal(missing.window.AynuPddCard.apply(true).ok, false);
assert.equal(missing.window.AynuPddCard.apply(true).loading, true);
assert.equal(missing.document.documentElement.classList.contains('aynu-card-isolated'), false);

const loading = fixture({ imgComplete: false, imgWidth: 0 });
const loadingResult = loading.window.AynuPddCard.apply(true);
assert.equal(loadingResult.ok, false);
assert.equal(loadingResult.loading, true);
assert.equal(loading.document.documentElement.classList.contains('aynu-card-isolated'), false);

const sourceMode = fixture({ sourceMode: true });
assert.equal(sourceMode.window.AynuPddCard.apply(true).ok, false);
assert.equal(sourceMode.document.documentElement.classList.contains('aynu-card-isolated'), false);

const tooTall = fixture({ bbox: { width: 280, height: 500, top: 0, left: 0, bottom: 500, right: 280 }, scrollHeight: 520 });
assert.equal(tooTall.window.AynuPddCard.apply(true).ok, false);
assert.equal(tooTall.document.documentElement.classList.contains('aynu-card-isolated'), false);
assert.equal(tooTall.document.querySelectorAll('[data-aynu-card-hide]').length, 0, 'failed isolation restores classes');

// 5. SVG QR variant is supported and measured from actual content height.
const qrHtml = PAGE_HTML.replace(/<img class="hc-pdd-barcode"[^>]*>/, '<svg class="hc-pdd-qr" viewBox="0 0 100 100"><rect width="10" height="10"></rect></svg>');
const qrFixture = (() => {
  const { document } = parseHTML(qrHtml);
  const window = { top: null, document };
  window.top = window;
  const qr = document.querySelector('.hc-pdd-qr');
  qr.getBoundingClientRect = () => ({ width: 112, height: 112, top: 0, left: 0, bottom: 112, right: 112 });
  Object.defineProperty(document.documentElement, 'scrollHeight', { value: 132, configurable: true });
  const context = {
    window, document,
    location: { origin: 'https://m.pinduoduo.net', pathname: '/mdkd/package', href: 'https://m.pinduoduo.net/mdkd/package?tab=ID_CODE' },
    MutationObserver: document.defaultView && document.defaultView.MutationObserver,
    setTimeout: (fn) => { if (typeof fn === 'function') fn(); return 1; },
    console: { info() {}, log() {}, warn() {}, error() {} }
  };
  runInNewContext(script, context);
  return { document, window };
})();
const qrResult = qrFixture.window.AynuPddCard.apply(true);
assert.equal(qrResult.ok, true);
assert.equal(qrResult.height, 132);
assert.equal(visibleText(qrFixture.document.getElementById('hc-pdd-shell')).trim(), '');

console.log('PASS: PDD card isolation synthetic DOM checks (phone/tips/refresh hidden, refresh re-isolated, restore, fail-closed, QR)');
