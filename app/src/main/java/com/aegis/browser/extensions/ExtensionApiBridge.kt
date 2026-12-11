package com.aegis.browser.extensions

import android.content.Context
import android.webkit.JavascriptInterface
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * The JavaScript surface every injected extension script runs against.
 *
 * Three moving parts:
 *
 *  1. [generateChromePolyfillScript] builds a self-contained shim that installs
 *     `window.chrome` / `window.browser` plus the `GM_*` userscript API. Every
 *     content-script injection is prefixed with it, so a store extension that
 *     only ever calls `chrome.storage.local.get(...)` behaves as it would in
 *     Chromium.
 *  2. [AegisExtensionBridge] is the Kotlin half: an `@JavascriptInterface`
 *     object that persists per-extension storage as JSON files and proxies the
 *     network / tab operations the page context cannot perform itself.
 *  3. The polyfill degrades gracefully — with no bridge attached (unit tests,
 *     previews, a stripped-down WebView) storage falls back to an in-memory
 *     object instead of throwing.
 */
object ExtensionApiBridge {

    /** Name the bridge object is registered under via `addJavascriptInterface`. */
    const val BRIDGE_NAME: String = "AegisBridge"

    private val normalizeJson = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Builds the `chrome.*` / `GM_*` polyfill for one extension.
     *
     * @param extensionId the 32-char store id, echoed by `chrome.runtime.id`.
     * @param manifestJson the extension manifest, returned by
     *   `chrome.runtime.getManifest()`.
     * @param i18nMessagesJson flattened `messages.json`
     *   (`{"extname": {"message": "…"}}` or `{"extname": "…"}`); backs
     *   `chrome.i18n.getMessage`.
     * @return a self-executing script that is safe to evaluate repeatedly — the
     *   second and later evaluations return immediately.
     */
    fun generateChromePolyfillScript(
        extensionId: String,
        manifestJson: String,
        i18nMessagesJson: String,
    ): String {
        val safeId = sanitizeSegment(extensionId).ifBlank { "aegis-extension" }
        val manifest = normalizeJsonText(manifestJson)
        val messages = normalizeJsonText(i18nMessagesJson)

        // `§` is the escape used inside the template for a literal JavaScript
        // dollar sign, which keeps the Kotlin source free of string templates.
        return POLYFILL_TEMPLATE
            .replace("§", "$")
            .replace("__AEGIS_EXT_ID__", safeId)
            .replace("__AEGIS_MANIFEST__", manifest)
            .replace("__AEGIS_I18N__", messages)
            .trimIndent()
    }

    /** Ensures a caller-supplied JSON blob is a valid JSON value, else `{}`. */
    internal fun normalizeJsonText(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "{}"
        return runCatching { normalizeJson.parseToJsonElement(trimmed).toString() }.getOrDefault("{}")
    }

    /** Keeps only characters that are safe in a file name / JS identifier. */
    internal fun sanitizeSegment(value: String): String =
        value.trim().filter { it.isLetterOrDigit() || it == '_' || it == '-' }

    // The polyfill body ------------------------------------------------------
    //
    // One IIFE. Every JavaScript dollar sign is spelled `§` above and mapped
    // back during generation; the three `__AEGIS_*__` tokens are replaced with
    // the extension id and the two JSON blobs.
    private val POLYFILL_TEMPLATE = """
(function () {
  "use strict";
  if (window.__AEGIS_POLYFILL_INSTALLED__ === true) { return; }
  window.__AEGIS_POLYFILL_INSTALLED__ = true;

  var EXT_ID = "__AEGIS_EXT_ID__";
  var MANIFEST = __AEGIS_MANIFEST__;
  var I18N = __AEGIS_I18N__;
  var bridge = (typeof window.AegisBridge !== "undefined" && window.AegisBridge !== null) ? window.AegisBridge : null;
  var lastErrorValue = null;

  function safeParse(text, fallback) {
    if (text === null || text === undefined || text === "") { return fallback; }
    if (typeof text !== "string") { return text; }
    try { return JSON.parse(text); } catch (e) { return fallback; }
  }

  function isArrayLike(value) {
    return Object.prototype.toString.call(value) === "[object Array]";
  }

  function copyObject(source) {
    var out = {};
    if (!source) { return out; }
    for (var key in source) {
      if (Object.prototype.hasOwnProperty.call(source, key)) { out[key] = source[key]; }
    }
    return out;
  }

  function settle(callback, value) {
    if (typeof callback === "function") {
      try { callback(value); } catch (err) { setTimeout(function () { throw err; }, 0); }
    }
    if (typeof Promise === "function") { return Promise.resolve(value); }
    return undefined;
  }

  function makeEvent() {
    var listeners = [];
    return {
      listeners: listeners,
      addListener: function (fn) {
        if (typeof fn === "function" && listeners.indexOf(fn) < 0) { listeners.push(fn); }
      },
      removeListener: function (fn) {
        var index = listeners.indexOf(fn);
        if (index >= 0) { listeners.splice(index, 1); }
      },
      hasListener: function (fn) { return listeners.indexOf(fn) >= 0; },
      hasListeners: function () { return listeners.length > 0; },
      dispatch: function (args) {
        for (var i = 0; i < listeners.length; i++) {
          try { listeners[i].apply(null, args); } catch (err) { }
        }
      }
    };
  }

  // ------------------------------------------------------------- storage core
  var memoryStore = { local: {}, sync: {}, session: {}, managed: {}, gm: {} };

  function memoryPick(area, keys) {
    var source = memoryStore[area] || {};
    if (keys === null || keys === undefined) { return copyObject(source); }
    if (typeof keys === "string") {
      var single = {};
      if (Object.prototype.hasOwnProperty.call(source, keys)) { single[keys] = source[keys]; }
      return single;
    }
    if (isArrayLike(keys)) {
      var list = {};
      for (var i = 0; i < keys.length; i++) {
        var listKey = keys[i];
        if (Object.prototype.hasOwnProperty.call(source, listKey)) { list[listKey] = source[listKey]; }
      }
      return list;
    }
    if (typeof keys === "object") {
      var defaults = {};
      for (var defaultKey in keys) {
        if (Object.prototype.hasOwnProperty.call(keys, defaultKey)) {
          defaults[defaultKey] = Object.prototype.hasOwnProperty.call(source, defaultKey) ? source[defaultKey] : keys[defaultKey];
        }
      }
      return defaults;
    }
    return {};
  }

  function memoryWrite(area, items) {
    var target = memoryStore[area] || (memoryStore[area] = {});
    for (var key in items) {
      if (Object.prototype.hasOwnProperty.call(items, key)) { target[key] = items[key]; }
    }
  }

  function memoryRemove(area, keys) {
    var target = memoryStore[area] || {};
    var list = (typeof keys === "string") ? [keys] : (keys || []);
    for (var i = 0; i < list.length; i++) { delete target[list[i]]; }
  }

  function makeArea(areaName) {
    return {
      get: function (keys, callback) {
        var value;
        if (bridge) {
          value = safeParse(bridge.storageGet(EXT_ID, areaName, JSON.stringify(keys === undefined ? null : keys)), {});
        } else {
          value = memoryPick(areaName, keys === undefined ? null : keys);
        }
        return settle(callback, value || {});
      },
      getKeys: function (callback) {
        var all = bridge
          ? safeParse(bridge.storageGet(EXT_ID, areaName, "null"), {})
          : memoryPick(areaName, null);
        return settle(callback, Object.keys(all || {}));
      },
      set: function (items, callback) {
        try {
          if (bridge) { bridge.storageSet(EXT_ID, areaName, JSON.stringify(items || {})); }
          else { memoryWrite(areaName, items || {}); }
          lastErrorValue = null;
        } catch (err) { lastErrorValue = String(err); }
        return settle(callback, undefined);
      },
      remove: function (keys, callback) {
        try {
          if (bridge) { bridge.storageRemove(EXT_ID, areaName, JSON.stringify(keys === undefined ? null : keys)); }
          else { memoryRemove(areaName, keys); }
        } catch (err) { lastErrorValue = String(err); }
        return settle(callback, undefined);
      },
      clear: function (callback) {
        try {
          if (bridge) { bridge.storageClear(EXT_ID, areaName); } else { memoryStore[areaName] = {}; }
        } catch (err) { lastErrorValue = String(err); }
        return settle(callback, undefined);
      },
      getBytesInUse: function (keys, callback) {
        var snapshot = bridge
          ? safeParse(bridge.storageGet(EXT_ID, areaName, JSON.stringify(keys === undefined ? null : keys)), {})
          : memoryPick(areaName, keys === undefined ? null : keys);
        return settle(callback, JSON.stringify(snapshot || {}).length);
      }
    };
  }

  // ------------------------------------------------------------------ runtime
  function addStyle(css) {
    if (typeof css !== "string" || css.length === 0) { return null; }
    var parent = document.head || document.documentElement;
    if (!parent) { return null; }
    var style = document.createElement("style");
    style.type = "text/css";
    style.textContent = css;
    parent.appendChild(style);
    return style;
  }

  function extensionUrl(path) {
    var relative = String(path === undefined || path === null ? "" : path).replace(/^\/+/, "");
    return "chrome-extension://" + EXT_ID + "/" + relative;
  }

  function sendMessage(message, optionsOrCallback, maybeCallback) {
    var callback = null;
    if (typeof optionsOrCallback === "function") { callback = optionsOrCallback; }
    else if (typeof maybeCallback === "function") { callback = maybeCallback; }

    var sender = { id: EXT_ID, url: location.href, tab: { id: -1, url: location.href } };
    var responseValue;
    var responded = false;
    var listeners = runtime.onMessage.listeners || [];

    for (var i = 0; i < listeners.length; i++) {
      try {
        var ret = listeners[i](message, sender, function (reply) { responded = true; responseValue = reply; });
        if (ret === true) { responded = true; }
        else if (ret !== undefined && ret !== null) { responded = true; responseValue = ret; }
      } catch (err) { }
    }

    if (!responded && bridge) {
      try {
        responseValue = safeParse(bridge.sendMessage(EXT_ID, JSON.stringify(message === undefined ? null : message)), null);
      } catch (err) { }
    }
    return settle(callback, responseValue);
  }

  var runtime = {
    id: EXT_ID,
    getURL: extensionUrl,
    getManifest: function () { return safeParse(JSON.stringify(MANIFEST), {}); },
    getPlatformInfo: function (callback) {
      return settle(callback, { os: "android", arch: "arm64", nacl_arch: "arm64" });
    },
    sendMessage: sendMessage,
    connect: function (info) {
      return {
        name: (info && info.name) ? String(info.name) : "",
        postMessage: function () { },
        disconnect: function () { },
        onMessage: makeEvent(),
        onDisconnect: makeEvent()
      };
    },
    reload: function () { },
    requestUpdateCheck: function (callback) { return settle(callback, { status: "no_update" }); },
    setUninstallURL: function (url, callback) { return settle(callback, undefined); },
    onMessage: makeEvent(),
    onConnect: makeEvent(),
    onInstalled: makeEvent(),
    onStartup: makeEvent(),
    onSuspend: makeEvent(),
    onUpdateAvailable: makeEvent()
  };
  try {
    Object.defineProperty(runtime, "lastError", {
      get: function () { return lastErrorValue; },
      configurable: true
    });
  } catch (err) { }

  // --------------------------------------------------------------------- i18n
  function getMessageImpl(name, substitutions) {
    if (!name) { return ""; }
    var raw = String(name);
    var message = I18N[raw];
    if (message === undefined) { message = I18N[raw.toLowerCase()]; }
    if (message === undefined) { return ""; }
    var text = String(message);
    var subs = null;
    if (substitutions !== undefined && substitutions !== null) {
      subs = isArrayLike(substitutions) ? substitutions : [substitutions];
    }
    if (subs) {
      for (var i = 0; i < subs.length; i++) {
        text = text.split("§" + (i + 1)).join(String(subs[i]));
      }
    }
    return text;
  }

  var i18n = {
    getMessage: function (name, substitutions) { return getMessageImpl(name, substitutions); },
    getUILanguage: function () { return navigator.language || "en"; },
    getAcceptLanguages: function (callback) { return settle(callback, ["en-US", "zh-CN"]); }
  };

  // --------------------------------------------------------------------- tabs
  function tabsAction(action, args) {
    if (!bridge) { return null; }
    try { return safeParse(bridge.tabsAction(EXT_ID, action, JSON.stringify(args || {})), null); }
    catch (err) { return null; }
  }

  var tabs = {
    query: function (info, callback) {
      var result = tabsAction("query", { queryInfo: info || {}, url: location.href });
      if (result === null || result === undefined) {
        result = [{ id: -1, url: location.href, active: true, windowId: -1 }];
      }
      return settle(callback, result);
    },
    get: function (tabId, callback) {
      var result = tabsAction("get", { tabId: tabId });
      return settle(callback, result || { id: tabId, url: location.href, active: true, windowId: -1 });
    },
    getCurrent: function (callback) {
      return settle(callback, { id: -1, url: location.href, active: true, windowId: -1 });
    },
    create: function (props, callback) { return settle(callback, tabsAction("create", props || {})); },
    update: function (tabId, props, callback) {
      var details = props || {};
      details.tabId = tabId;
      return settle(callback, tabsAction("update", details));
    },
    remove: function (tabId, callback) {
      tabsAction("remove", { tabId: tabId });
      return settle(callback, undefined);
    },
    reload: function (tabId, callback) {
      tabsAction("reload", { tabId: tabId });
      return settle(callback, undefined);
    },
    sendMessage: function (tabId, message, callback) { return sendMessage(message, callback); },
    captureVisibleTab: function (windowId, callback) {
      return settle(callback, tabsAction("captureVisibleTab", { windowId: windowId }));
    },
    onUpdated: makeEvent(),
    onCreated: makeEvent(),
    onRemoved: makeEvent(),
    onActivated: makeEvent()
  };

  // --------------------------------------------------------------- action APIs
  var actionApi = {
    setTitle: function (details, callback) {
      tabsAction("setTitle", details || {});
      return settle(callback, undefined);
    },
    setIcon: function (details, callback) {
      tabsAction("setIcon", details || {});
      return settle(callback, undefined);
    },
    setBadgeText: function (details, callback) {
      tabsAction("setBadgeText", details || {});
      return settle(callback, undefined);
    },
    setBadgeBackgroundColor: function (details, callback) {
      tabsAction("setBadgeBackgroundColor", details || {});
      return settle(callback, undefined);
    },
    setPopup: function (details, callback) {
      tabsAction("setPopup", details || {});
      return settle(callback, undefined);
    },
    openPopup: function (callback) { return settle(callback, undefined); },
    onClicked: makeEvent(),
    onMessage: makeEvent()
  };

  // ------------------------------------------------------------- notifications
  var notifications = {
    create: function (idOrOptions, maybeOptions, maybeCallback) {
      var id = null;
      var options = null;
      var callback = null;
      if (typeof idOrOptions === "string") {
        id = idOrOptions;
        options = maybeOptions;
        callback = maybeCallback;
      } else {
        options = idOrOptions;
        callback = maybeOptions;
      }
      if (!id) { id = "aegis-" + Date.now(); }
      tabsAction("notification", { id: id, options: options || {} });
      return settle(typeof callback === "function" ? callback : null, id);
    },
    clear: function (id, callback) {
      tabsAction("notificationClear", { id: id });
      return settle(callback, true);
    },
    getAll: function (callback) { return settle(callback, {}); },
    onClicked: makeEvent(),
    onClosed: makeEvent()
  };

  // ------------------------------------------------------------------ scripting
  var scripting = {
    executeScript: function (details, callback) {
      var spec = details || {};
      var target = spec.target || {};
      var sameFrame = (target.tabId === undefined || target.tabId === null || target.tabId < 0);
      if (typeof spec.func === "function" && sameFrame) {
        var injected;
        try { injected = [{ result: spec.func.apply(null, spec.args || []) }]; }
        catch (err) { injected = [{ result: null }]; }
        return settle(callback, injected);
      }
      return settle(callback, tabsAction("executeScript", spec) || []);
    },
    insertCSS: function (details, callback) {
      var spec = details || {};
      try {
        if (typeof spec.css === "string" && spec.css.length > 0) { addStyle(spec.css); }
        else if (spec.files) { tabsAction("insertCSS", spec); }
      } catch (err) { }
      return settle(callback, undefined);
    },
    removeCSS: function (details, callback) { return settle(callback, undefined); }
  };

  // ------------------------------------------------------------------ extension
  var extensionApi = {
    getURL: extensionUrl,
    sendMessage: function (message, callback) { return sendMessage(message, callback); },
    getBackgroundPage: function () { return null; },
    getViews: function () { return []; },
    getExtensionTabs: function () { return []; },
    isAllowedIncognitoAccess: function (callback) { return settle(callback, false); },
    isAllowedFileSchemeAccess: function (callback) { return settle(callback, false); }
  };

  // ------------------------------------------------------------- GM_* surface
  function gmGetAll() {
    if (bridge) {
      try { return safeParse(bridge.storageGet(EXT_ID, "gm", "null"), {}) || {}; }
      catch (err) { return {}; }
    }
    return memoryPick("gm", null);
  }

  function GM_getValue(key, defaultValue) {
    var all = gmGetAll();
    if (Object.prototype.hasOwnProperty.call(all, key)) { return all[key]; }
    return defaultValue;
  }

  function GM_setValue(key, value) {
    var payload = {};
    payload[key] = (value === undefined) ? null : value;
    if (bridge) {
      try { bridge.storageSet(EXT_ID, "gm", JSON.stringify(payload)); } catch (err) { }
    } else {
      memoryWrite("gm", payload);
    }
  }

  function GM_deleteValue(key) {
    if (bridge) {
      try { bridge.storageRemove(EXT_ID, "gm", JSON.stringify([key])); } catch (err) { }
    } else {
      memoryRemove("gm", [key]);
    }
  }

  function GM_listValues() { return Object.keys(gmGetAll()); }

  function GM_addStyle(css) { return addStyle(css); }

  function GM_xmlhttpRequest(details) {
    var spec = details || {};
    var payload = {
      method: spec.method || "GET",
      url: String(spec.url || ""),
      headers: spec.headers || null,
      data: (spec.data === undefined ? null : spec.data),
      timeout: spec.timeout || 20000
    };
    var response = null;
    if (bridge) {
      try { response = safeParse(bridge.fetchProxy(EXT_ID, JSON.stringify(payload)), null); }
      catch (err) { response = null; }
    }
    if (response === null || response === undefined) {
      response = { ok: false, status: 0, error: "no_bridge" };
    }
    var result = {
      readyState: 4,
      status: response.status || 0,
      statusText: response.statusText || "",
      responseText: response.responseText || "",
      responseHeaders: response.headers || "",
      finalUrl: response.finalUrl || payload.url
    };
    if (typeof spec.onload === "function" && response.ok) { try { spec.onload(result); } catch (err) { } }
    if (typeof spec.onerror === "function" && !response.ok) { try { spec.onerror(result); } catch (err) { } }
    if (typeof spec.onreadystatechange === "function") { try { spec.onreadystatechange(result); } catch (err) { } }
    if (typeof spec.onloadend === "function") { try { spec.onloadend(result); } catch (err) { } }
    return { abort: function () { } };
  }

  function GM_notification(details, callback) {
    var spec = (typeof details === "string") ? { text: details } : (details || {});
    var id = "aegis-gm-" + Date.now();
    tabsAction("notification", { id: id, options: { title: spec.title || "Script", message: spec.text || "" } });
    return settle(callback, id);
  }

  function GM_openInTab(url, options) {
    tabsAction("create", { url: String(url || ""), active: !(options && options.active === false) });
    return { close: function () { } };
  }

  // ---------------------------------------------------------------- installation
  var chromeApi = window.chrome || {};
  chromeApi.runtime = runtime;
  chromeApi.storage = {
    local: makeArea("local"),
    sync: makeArea("sync"),
    session: makeArea("session"),
    managed: makeArea("managed"),
    onChanged: makeEvent()
  };
  chromeApi.tabs = tabs;
  chromeApi.i18n = i18n;
  chromeApi.extension = extensionApi;
  chromeApi.scripting = scripting;
  chromeApi.notifications = notifications;
  chromeApi.action = actionApi;
  chromeApi.browserAction = actionApi;
  chromeApi.pageAction = actionApi;
  chromeApi.permissions = {
    contains: function (permissions, callback) { return settle(callback, true); },
    request: function (permissions, callback) { return settle(callback, true); },
    remove: function (permissions, callback) { return settle(callback, true); },
    getAll: function (callback) { return settle(callback, MANIFEST.permissions || []); },
    onAdded: makeEvent(),
    onRemoved: makeEvent()
  };
  chromeApi.contextMenus = {
    create: function (props, callback) { return settle(callback, 0); },
    remove: function (id, callback) { return settle(callback, undefined); },
    removeAll: function (callback) { return settle(callback, undefined); },
    onClicked: makeEvent()
  };
  chromeApi.webNavigation = {
    onBeforeNavigate: makeEvent(),
    onCommitted: makeEvent(),
    onCompleted: makeEvent()
  };
  chromeApi.idle = {
    queryState: function (threshold, callback) { return settle(callback, "active"); },
    onStateChanged: makeEvent()
  };

  window.chrome = chromeApi;
  if (!window.browser) { window.browser = chromeApi; }

  window.GM_getValue = GM_getValue;
  window.GM_setValue = GM_setValue;
  window.GM_deleteValue = GM_deleteValue;
  window.GM_listValues = GM_listValues;
  window.GM_addStyle = GM_addStyle;
  window.GM_xmlhttpRequest = GM_xmlhttpRequest;
  window.GM_notification = GM_notification;
  window.GM_openInTab = GM_openInTab;
  window.GM_log = function () { };
  window.GM_info = {
    script: {
      name: (MANIFEST && MANIFEST.name) ? String(MANIFEST.name) : EXT_ID,
      version: (MANIFEST && MANIFEST.version) ? String(MANIFEST.version) : "0.0.0"
    },
    scriptHandler: "Aegis Browser",
    version: (MANIFEST && MANIFEST.version) ? String(MANIFEST.version) : "0.0.0"
  };
  window.unsafeWindow = window.unsafeWindow || window;
  window.__AEGIS_EXT_ID__ = EXT_ID;
  window.__AEGIS_MANIFEST__ = MANIFEST;
})();
"""
}

/**
 * Kotlin side of the extension bridge, registered on a WebView as
 * `window.AegisBridge`.
 *
 * Storage is per extension **and** per area: extension `abc…` writing to
 * `storage.local` lands in `filesDir/ext_storage/abc…__local.json`, a flat JSON
 * object. Writes go through a temp file and a rename so a crash mid-write
 * cannot corrupt the store.
 *
 * Every method is safe to call from any thread; WebView invokes JavaScript
 * interfaces on a private bridge thread, not the main thread.
 */
class AegisExtensionBridge(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val onTabAction: (String, String) -> Unit,
) {

    private val lock = Any()

    // -------------------------------------------------------------- storage

    /**
     * Reads keys from one area.
     *
     * [keysJson] follows `chrome.storage` semantics: `null` for everything, a
     * JSON string for one key, a JSON array for a subset, or a JSON object used
     * as a defaults map.
     */
    @JavascriptInterface
    fun storageGet(extensionId: String, area: String, keysJson: String): String =
        runCatching { select(readStore(extensionId, area), keysJson).toString() }
            .getOrDefault("{}")

    /** Merges [valuesJson] (a JSON object) into the area. */
    @JavascriptInterface
    fun storageSet(extensionId: String, area: String, valuesJson: String) {
        val incoming = runCatching { JSONObject(valuesJson) }.getOrNull() ?: return
        synchronized(lock) {
            val store = readStore(extensionId, area)
            val keys = incoming.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                runCatching { store.put(key, incoming.get(key)) }
            }
            writeStore(extensionId, area, store)
        }
    }

    /** Removes one key (JSON string) or several (JSON array). */
    @JavascriptInterface
    fun storageRemove(extensionId: String, area: String, keysJson: String) {
        val keys = keyList(keysJson)
        if (keys.isEmpty()) return
        synchronized(lock) {
            val store = readStore(extensionId, area)
            keys.forEach { store.remove(it) }
            writeStore(extensionId, area, store)
        }
    }

    /** Drops every key in the area. */
    @JavascriptInterface
    fun storageClear(extensionId: String, area: String) {
        synchronized(lock) {
            writeStore(extensionId, area, JSONObject())
        }
    }

    // ------------------------------------------------------------ messaging

    /**
     * Delivers a message from a page context.
     *
     * Content scripts of the same extension share one JS world, so messaging is
     * resolved in JavaScript before it ever reaches here; this returns JSON
     * `null` to signal "no background listener answered".
     */
    @JavascriptInterface
    fun sendMessage(extensionId: String, messageJson: String): String = "null"

    /**
     * Forwards a `chrome.tabs` / `chrome.action` / notification request to the
     * host so the UI layer can act on it.
     *
     * @return `{}` — the polyfill treats the call as fire-and-forget.
     */
    @JavascriptInterface
    fun tabsAction(extensionId: String, action: String, argsJson: String): String {
        runCatching { onTabAction(action, argsJson) }
        return "{}"
    }

    // -------------------------------------------------------------- network

    /**
     * Performs the HTTP request behind `GM_xmlhttpRequest`.
     *
     * Request JSON: `{"method": "GET", "url": "https://…", "headers": {"X": "y"},
     * "data": "body", "timeout": 20000}`.
     *
     * Response JSON: `{"ok": true, "status": 200, "statusText": "OK",
     * "responseText": "…", "headers": "A: b\r\n", "finalUrl": "…"}` or
     * `{"ok": false, "error": "…"}`.
     *
     * Blocking by design: the Java bridge thread is not the UI thread, and
     * userscripts expect a synchronous-looking callback API.
     */
    @JavascriptInterface
    fun fetchProxy(extensionId: String, requestJson: String): String {
        val spec = runCatching { JSONObject(requestJson) }.getOrNull()
            ?: return errorJson("invalid request")
        val url = spec.optString("url", "")
        val httpUrl = runCatching { url.toHttpUrlOrNull() }.getOrNull()
            ?: return errorJson("invalid url")
        val scheme = httpUrl.scheme
        if (scheme != "http" && scheme != "https") return errorJson("unsupported scheme: $scheme")

        val method = spec.optString("method", "GET").uppercase(Locale.US)
        val timeoutMillis = spec.optLong("timeout", DEFAULT_TIMEOUT_MS).coerceIn(1_000L, MAX_TIMEOUT_MS)

        return runCatching {
            val builder = Request.Builder()
                .url(httpUrl)
                .header("User-Agent", FETCH_USER_AGENT)
                .header("Accept", "*/*")

            spec.optJSONObject("headers")?.let { headers ->
                val names = headers.keys()
                while (names.hasNext()) {
                    val name = names.next()
                    val value = headers.optString(name, "")
                    if (name.isNotBlank() && value.isNotBlank()) {
                        runCatching { builder.header(name, value) }
                    }
                }
            }

            val bodyData = spec.opt("data")
            val requestBody = when {
                method == "GET" || method == "HEAD" -> null
                bodyData is String -> bodyData.toRequestBody(JSON_MEDIA_TYPE)
                bodyData == null || bodyData == JSONObject.NULL -> ByteArray(0).toRequestBody(JSON_MEDIA_TYPE)
                else -> bodyData.toString().toRequestBody(JSON_MEDIA_TYPE)
            }
            if (requestBody != null) builder.method(method, requestBody)

            val client = okHttpClient.newBuilder()
                .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .build()

            client.newCall(builder.build()).execute().use { response ->
                val bytes = response.body?.bytes() ?: ByteArray(0)
                if (bytes.size > MAX_FETCH_BYTES) {
                    errorJson("response exceeds $MAX_FETCH_BYTES bytes")
                } else {
                    JSONObject()
                        .put("ok", true)
                        .put("status", response.code)
                        .put("statusText", response.message)
                        .put("responseText", bytes.toString(Charsets.UTF_8))
                        .put("headers", formatHeaders(response.headers))
                        .put("finalUrl", response.request.url.toString())
                        .toString()
                }
            }
        }.getOrElse { errorJson(it.message ?: it.javaClass.simpleName) }
    }

    // -------------------------------------------------------------- internals

    /** Directory holding every per-extension storage file. */
    internal fun storageDirectory(): File = File(context.filesDir, STORAGE_DIR).apply { mkdirs() }

    private fun storageFile(extensionId: String, area: String): File {
        val safeId = ExtensionApiBridge.sanitizeSegment(extensionId).ifBlank { "unknown" }
        val safeArea = ExtensionApiBridge.sanitizeSegment(area).ifBlank { "local" }
        return File(storageDirectory(), "${safeId}__$safeArea.json")
    }

    private fun readStore(extensionId: String, area: String): JSONObject {
        val file = storageFile(extensionId, area)
        if (!file.isFile) return JSONObject()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return JSONObject()
        return runCatching { JSONObject(text) }.getOrDefault(JSONObject())
    }

    private fun writeStore(extensionId: String, area: String, data: JSONObject): Boolean {
        val file = storageFile(extensionId, area)
        return runCatching {
            val parent = file.parentFile
            parent?.mkdirs()
            val tmp = File(parent, file.name + ".tmp")
            tmp.writeText(data.toString(), Charsets.UTF_8)
            if (file.exists() && !file.delete()) {
                false
            } else {
                tmp.renameTo(file)
            }
        }.getOrDefault(false)
    }

    private fun keyList(keysJson: String): List<String> {
        val raw = keysJson.trim()
        if (raw.isEmpty() || raw == "null") return emptyList()
        val element = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
        return when (element) {
            is JSONArray -> (0 until element.length()).mapNotNull { index ->
                element.optString(index, "").takeIf { it.isNotEmpty() }
            }
            is String -> listOf(element)
            else -> emptyList()
        }
    }

    private fun select(store: JSONObject, keysJson: String?): JSONObject {
        val raw = keysJson?.trim().orEmpty()
        if (raw.isEmpty() || raw == "null" || raw == "undefined") {
            return JSONObject(store.toString())
        }
        val element = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
            ?: return JSONObject(store.toString())

        val out = JSONObject()
        when (element) {
            is JSONArray -> {
                for (index in 0 until element.length()) {
                    val key = element.optString(index, "")
                    if (key.isNotEmpty() && store.has(key)) out.put(key, store.get(key))
                }
            }
            is JSONObject -> {
                val names = element.keys()
                while (names.hasNext()) {
                    val key = names.next()
                    out.put(key, if (store.has(key)) store.get(key) else element.get(key))
                }
            }
            is String -> if (store.has(element)) out.put(element, store.get(element))
            else -> return JSONObject(store.toString())
        }
        return out
    }

    private fun formatHeaders(headers: okhttp3.Headers): String {
        val builder = StringBuilder()
        for (index in 0 until headers.size) {
            builder.append(headers.name(index)).append(": ").append(headers.value(index)).append("\r\n")
        }
        return builder.toString()
    }

    private fun errorJson(message: String): String =
        JSONObject().put("ok", false).put("error", message.take(512)).toString()

    companion object {
        /** Sub-directory of `filesDir` holding per-extension storage. */
        const val STORAGE_DIR: String = "ext_storage"

        /** Hard cap on a proxied response body. */
        const val MAX_FETCH_BYTES: Int = 8 * 1024 * 1024

        private const val DEFAULT_TIMEOUT_MS = 20_000L
        private const val MAX_TIMEOUT_MS = 120_000L

        private const val FETCH_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.6778.200 Mobile Safari/537.36"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()
    }
}
