/*
 * Adapted from HandyCode v0.8.8 (app/src/main/assets/pdd-same-origin.js).
 * Copyright (c) 2026 HandyCode contributors. MIT License; see licenses/HandyCode-LICENSE.txt.
 *
 * Changes for aynu-aio: only the official same-origin proxy route mapping and the
 * official identity-refresh callback hooks are retained. The location/device
 * fallbacks, parcel hooks and geocoding bridge from HandyCode are not copied.
 *
 * No credentials are read, copied, stored or logged here. The WebView manages
 * cookies normally on the official m.pinduoduo.net same-origin proxy endpoint.
 */
;(function () {
 'use strict';
 if (location.origin !== 'https://m.pinduoduo.net' || location.pathname.indexOf('/mdkd/') !== 0) return;
 if (window.__aynuPddSameOrigin) return;
 window.__aynuPddSameOrigin = true;

 function route(input) {
  try {
   var target = new URL(String(input), location.href);
   if (target.origin !== 'https://api.pinduoduo.com' || target.username || target.password || target.pathname.indexOf('/api/') !== 0) return input;
   return location.origin + '/proxy/api' + target.pathname + target.search + target.hash;
  } catch (error) { return input; }
 }

 var originalOpen = XMLHttpRequest.prototype.open;
 XMLHttpRequest.prototype.open = function () {
  var args = Array.prototype.slice.call(arguments);
  if (args.length > 1) args[1] = route(args[1]);
  return originalOpen.apply(this, args);
 };
 if (typeof window.fetch === 'function') {
  var originalFetch = window.fetch;
  window.fetch = function (input, init) {
   if (typeof Request !== 'undefined' && input instanceof Request) {
    var mapped = route(input.url);
    if (mapped !== input.url) input = new Request(mapped, input);
   } else input = route(input);
   return originalFetch.call(this, input, init);
  };
 }

 var identityPostWaiter = null;

 function wrapHttpModule(modules, id) {
  if (!modules || typeof modules !== 'object' || typeof modules[id] !== 'function' || modules[id].__aynuWrapped) return;
  var originalFactory = modules[id];
  var wrapped = function (module, exports, require) {
   var origD = require && require.d;
   if (typeof origD === 'function') {
    var proxyRequire = function (reqId) { return require(reqId); };
    Object.keys(require).forEach(function (k) { proxyRequire[k] = require[k]; });
    proxyRequire.d = function (target, definition) {
     if (definition && typeof definition.Z === 'function') {
      var getZ = definition.Z;
      definition = Object.assign({}, definition, {
       Z: function () {
        var client = getZ();
        if (client && typeof client.post === 'function' && typeof client.get === 'function' && !client.__aynuPostWrapped) {
         var origPost = client.post;
         client.post = function (url, data, options, config) {
          if (url === '/api/express_trackbox/generate_identification_code') {
           var idWaiter = identityPostWaiter;
           identityPostWaiter = null;
           if (idWaiter) idWaiter.triggered = true;
           return Promise.resolve(origPost.call(this, url, data, options, config)).then(function (res) {
            if (idWaiter) {
             if (window.HandyPddRefresh) window.HandyPddRefresh.report('identity', !!(res && res.success));
             idWaiter.resolve(res);
            }
            return res;
           }, function (err) {
            if (idWaiter) {
             if (window.HandyPddRefresh) window.HandyPddRefresh.report('identity', false);
             idWaiter.reject(err);
            }
            throw err;
           });
          }
          return origPost.call(this, url, data, options, config);
         };
         client.__aynuPostWrapped = true;
        }
        return client;
       }
      });
     }
     return origD.call(require, target, definition);
    };
    return originalFactory.call(this, module, exports, proxyRequire);
   }
   return originalFactory.call(this, module, exports, require);
  };
  wrapped.__aynuWrapped = true;
  modules[id] = wrapped;
 }

 function runIdentityFallback(cb) {
  return new Promise(function (resolve, reject) {
   var waiter = { triggered: false, resolve: resolve, reject: reject };
   identityPostWaiter = waiter;
   try {
    cb();
   } catch (err) {
    if (identityPostWaiter === waiter) identityPostWaiter = null;
    reject(err);
    return;
   }
   if (!waiter.triggered) {
    if (identityPostWaiter === waiter) identityPostWaiter = null;
    reject(new Error('refresh-failed'));
   }
  });
 }

 function proxyModuleExports(mod, overrides) {
  var copy = {};
  Object.keys(mod).forEach(function (key) {
   if (Object.prototype.hasOwnProperty.call(overrides, key)) {
    copy[key] = overrides[key];
    return;
   }
   var desc = Object.getOwnPropertyDescriptor(mod, key);
   if (desc) Object.defineProperty(copy, key, desc);
  });
  return copy;
 }

 function wrapIdentityModule(modules, id) {
  if (!modules || typeof modules !== 'object' || typeof modules[id] !== 'function' || modules[id].__aynuWrapped) return;
  var originalFactory = modules[id];
  var wrapped = function (module, exports, require) {
   if (typeof require !== 'function') return originalFactory.call(this, module, exports, require);
   var proxyRequire = function (reqId) {
    var mod = require(reqId);
    if (mod && typeof mod === 'object' && typeof mod.p === 'function' && Object.keys(mod).length === 1) {
     var origP = mod.p;
     return proxyModuleExports(mod, {
      p: function (cb) {
       if (typeof cb === 'function' && window.HandyPddRefresh && typeof window.HandyPddRefresh.registerFallback === 'function') {
        window.HandyPddRefresh.registerFallback('identity', function () { return runIdentityFallback(cb); });
       }
       return origP.apply(this, arguments);
      }
     });
    }
    return mod;
   };
   Object.keys(require).forEach(function (k) { proxyRequire[k] = require[k]; });
   return originalFactory.call(this, module, exports, proxyRequire);
  };
  wrapped.__aynuWrapped = true;
  modules[id] = wrapped;
 }

 function inspectModules(modules) {
  if (!modules || typeof modules !== 'object') return;
  Object.keys(modules).forEach(function (id) {
   var fn = modules[id];
   if (typeof fn !== 'function' || fn.__aynuWrapped) return;
   if (fn.length < 2) return;
   var src;
   try { src = Function.prototype.toString.call(fn); } catch (e) { return; }
   if (src.indexOf('BACKEND_API') !== -1 && src.indexOf('isApiRequest') !== -1 && /\bpost\s*:/.test(src)) {
    wrapHttpModule(modules, id);
   } else if (src.indexOf('identification-code-container') !== -1 && src.indexOf('generateIdentificationCode') !== -1) {
    wrapIdentityModule(modules, id);
   }
  });
 }

 var chunkQueue = window.webpackChunk_N_E = window.webpackChunk_N_E || [];
 if (Array.isArray(chunkQueue)) {
  chunkQueue.forEach(function (entry) {
   if (entry && entry[1]) inspectModules(entry[1]);
  });
  var origPush = chunkQueue.push;
  chunkQueue.push = function (entry) {
   if (entry && entry[1]) inspectModules(entry[1]);
   return origPush.apply(this, arguments);
  };
 }
})();
