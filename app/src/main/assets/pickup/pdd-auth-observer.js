/*
 * Read-only official-page auth observer for aynu-aio.
 *
 * It does NOT read cookies/storage/tokens, does NOT alter requests or responses,
 * and does NOT send or replay any request. It only watches the official page's own
 * login UI state and its own ticket XHR/fetch completion, emitting boolean stage
 * hints to the native layer through console.info (no values are included).
 */
;(function () {
 'use strict';
 if (window.top !== window || location.origin !== 'https://m.pinduoduo.net') return;
 if (window.AynuPddAuthObserver) {
  try { window.AynuPddAuthObserver.sync(); } catch (e) {}
  return;
 }
 window.AynuPddAuthObserver = true;

 var SETTLED = '__AYNU_PDD_AUTH_SETTLED__:1';
 var CONFIRMED = '__AYNU_PDD_QR_CONFIRMED__:1';
 var TICKET_PATH = 'sigerus/auth/ticket';
 var NATIVE_TOKEN = '__AYNU_PDD_TOKEN__';
 var settledEmitted = false;
 var confirmedEmitted = false;

 function emit(message) {
  var payload = '__AYNU_PDD_BRIDGE__:' + NATIVE_TOKEN + ':' + message;
  try {
   if (window.AynuNativeBridge && typeof window.AynuNativeBridge.postMessage === 'function') {
    window.AynuNativeBridge.postMessage(payload);
    return;
   }
  } catch (e) {}
  try { console.info(payload); } catch (e) {}
 }

 function parseJsonSafe(text) {
  if (!text || typeof text !== 'string') return null;
  var trimmed = text.trim();
  if (!trimmed) return null;
  try { return JSON.parse(trimmed); } catch (e) { return null; }
 }

 function isTicketSuccess(status, responseText) {
  if (status < 200 || status >= 300) return false;
  var data = parseJsonSafe(responseText);
  if (data && data.error_code && +data.error_code !== 0) return false;
  if (data && 'code' in data && +data.code !== 0) return false;
  return true;
 }

 function markSettled() {
  if (settledEmitted) return;
  settledEmitted = true;
  emit(SETTLED);
 }

 function isTicketUrl(url) {
  try { return String(url || '').indexOf(TICKET_PATH) !== -1; } catch (e) { return false; }
 }

 function watchXhr() {
  var XHR = window.XMLHttpRequest;
  if (!XHR || !XHR.prototype || typeof XHR.prototype.open !== 'function' || typeof XHR.prototype.send !== 'function') return;
  var origOpen = XHR.prototype.open;
  var origSend = XHR.prototype.send;
  XHR.prototype.open = function (method, url) {
   try { this.__aynuObservedUrl = url ? String(url) : ''; } catch (e) {}
   return origOpen.apply(this, arguments);
  };
  XHR.prototype.send = function () {
   var self = this;
   if (!self.__aynuObservedBound && isTicketUrl(self.__aynuObservedUrl)) {
    self.__aynuObservedBound = true;
    try {
     self.addEventListener('loadend', function () {
      try { if (isTicketSuccess(self.status, self.responseText)) markSettled(); } catch (e) {}
     });
    } catch (e) {}
   }
   return origSend.apply(this, arguments);
  };
 }

 function watchFetch() {
  var origFetch = window.fetch;
  if (typeof origFetch !== 'function') return;
  window.fetch = function (input, init) {
   var url = '';
   try { url = typeof input === 'string' ? input : (input && input.url) || ''; } catch (e) {}
   var promise = origFetch.apply(this, arguments);
   if (isTicketUrl(url) && promise && typeof promise.then === 'function') {
    try {
     promise.then(function (response) {
      try {
       if (!response || !response.ok || typeof response.clone !== 'function') return;
       response.clone().text().then(function (text) {
        try { if (isTicketSuccess(response.status, text)) markSettled(); } catch (e) {}
       }).catch(function () {});
      } catch (e) {}
     }).catch(function () {});
    } catch (e) {}
   }
   return promise;
  };
 }

 function checkConfirmed() {
  if (confirmedEmitted || location.pathname !== '/login.html') return;
  var area = document.querySelector('.qr-code-login-container .success-area');
  if (!area) return;
  confirmedEmitted = true;
  emit(CONFIRMED);
 }

 function sync() {
  checkConfirmed();
 }

 watchXhr();
 watchFetch();
 function attachObserver() {
  if (typeof MutationObserver !== 'function' || !document.documentElement) return false;
  try {
   new MutationObserver(checkConfirmed).observe(document.documentElement, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ['class', 'style']
   });
   return true;
  } catch (e) { return false; }
 }
 if (!attachObserver() && document.addEventListener) {
  document.addEventListener('DOMContentLoaded', function () { attachObserver(); checkConfirmed(); }, { once: true });
 }
 window.AynuPddAuthObserver = { sync: sync };
 sync();
})();
