package com.aegis.browser.features

import java.net.URLEncoder
import java.util.Locale

/**
 * JavaScript / URL factories for the page-level browser features.
 *
 * Every function returns a self-contained, idempotent snippet intended for
 * `WebView.evaluateJavascript(...)`; nothing here touches Android APIs, so the
 * generated sources can be unit-tested and diffed as plain strings.
 *
 * Snippets are written in ES5 without template literals so the Kotlin raw
 * strings stay free of interpolation hazards and older WebView builds keep
 * working.
 *
 * `KernelHooks.getForceDarkCss(enabled)` consumes [forceDarkCssScript]; the
 * reader / autofill / translate helpers are invoked from the toolbar actions.
 */
object PageEnhancerScripts {

    private const val READER_STATE_KEY = "__aegisReaderState"

    // ---------------------------------------------------------------------
    // Reader mode
    // ---------------------------------------------------------------------

    /**
     * Toggles a Readability-style reading overlay.
     *
     * First call extracts the main article (scored candidate scan over
     * `article`/`main`/common content containers, link-density penalty, ~140
     * character minimum, 900 character body fallback), sanitises it, and paints
     * a full-screen overlay with font-size +/− controls plus a light / sepia /
     * dark theme cycle. The second call tears the overlay down and restores the
     * original overflow and scroll position.
     */
    fun readerModeToggleScript(): String = """
(function () {
  'use strict';
  var KEY = '$READER_STATE_KEY';
  var active = window[KEY];
  if (active && typeof active.restore === 'function') {
    active.restore();
    window[KEY] = null;
    return 'reader:off';
  }
  if (!document.body) { return 'reader:no-body'; }

  var CANDIDATES = [
    'article', 'main', '[role="main"]', '.post-content', '.article-content',
    '.entry-content', '.article-body', '.markdown-body', '.rich_media_content',
    '#article', '#content', '.content', '.post', '.story-body'
  ];

  function textLength(el) {
    var t = el.innerText || el.textContent || '';
    return t.replace(/\s+/g, ' ').trim().length;
  }

  function linkDensity(el) {
    var total = textLength(el);
    if (total === 0) { return 1; }
    var linkText = 0;
    var links = el.querySelectorAll('a');
    for (var i = 0; i < links.length; i++) {
      linkText += (links[i].innerText || links[i].textContent || '').length;
    }
    return linkText / total;
  }

  function score(el) {
    if (!el || !el.parentNode) { return -1; }
    var len = textLength(el);
    if (len < 140) { return -1; }
    var paragraphs = el.querySelectorAll('p').length;
    return len + paragraphs * 40 - linkDensity(el) * len * 1.6;
  }

  var best = null;
  var bestScore = 0;
  for (var c = 0; c < CANDIDATES.length; c++) {
    var nodes = document.querySelectorAll(CANDIDATES[c]);
    for (var n = 0; n < nodes.length; n++) {
      var s = score(nodes[n]);
      if (s > bestScore) { bestScore = s; best = nodes[n]; }
    }
  }
  if (!best && textLength(document.body) > 900) { best = document.body; }
  if (!best) { return 'reader:no-article'; }

  var STRIP = [
    'script', 'style', 'noscript', 'iframe', 'form', 'nav', 'aside', 'footer',
    'header', 'button', 'select', 'input', 'textarea', 'svg', 'canvas', 'video',
    'audio', 'object', 'embed',
    '.ad', '.ads', '.advert', '.adsbygoogle', '.share', '.share-bar', '.sharing',
    '.sidebar', '.side-bar', '.comments', '#comments', '.related', '.related-posts',
    '.newsletter', '.subscribe', '.breadcrumb', '.cookie', '.popup', '.modal'
  ];

  var clone = best.cloneNode(true);
  for (var r = 0; r < STRIP.length; r++) {
    var junk = clone.querySelectorAll(STRIP[r]);
    for (var j = junk.length - 1; j >= 0; j--) {
      if (junk[j].parentNode) { junk[j].parentNode.removeChild(junk[j]); }
    }
  }

  var KEEP = { href: 1, src: 1, alt: 1, title: 1, colspan: 1, rowspan: 1 };
  var all = clone.querySelectorAll('*');
  for (var a = 0; a < all.length; a++) {
    var attrs = all[a].attributes;
    for (var k = attrs.length - 1; k >= 0; k--) {
      if (!KEEP[attrs[k].name.toLowerCase()]) { all[a].removeAttribute(attrs[k].name); }
    }
  }

  var heading = clone.querySelector('h1');
  var title = heading ? (heading.innerText || heading.textContent || '').trim() : '';
  if (!title) { title = (document.title || '').trim(); }
  if (heading && heading.parentNode) { heading.parentNode.removeChild(heading); }

  var bodyHtml = clone.innerHTML || '';

  var THEMES = {
    light: { bg: '#ffffff', fg: '#1a1a1a', rule: '#e3e3e3' },
    sepia: { bg: '#f4ecd8', fg: '#5b4636', rule: '#ddcfb6' },
    dark: { bg: '#17181a', fg: '#e6e6e6', rule: '#2c2e31' }
  };
  var THEME_ORDER = ['light', 'sepia', 'dark'];
  var THEME_LABEL = { light: '☀', sepia: '🌾', dark: '🌙' };

  var themeIndex = 0;
  var fontPx = 19;
  var savedOverflow = document.documentElement.style.overflow;
  var savedScroll = window.scrollY || 0;

  var root = document.createElement('div');
  root.id = 'aegis-reader-root';
  root.setAttribute('style', [
    'position:fixed', 'top:0', 'left:0', 'right:0', 'bottom:0',
    'z-index:2147483646', 'overflow-y:auto', '-webkit-overflow-scrolling:touch',
    'overscroll-behavior:contain'
  ].join(';'));

  var bar = document.createElement('div');
  bar.setAttribute('style', [
    'position:sticky', 'top:0', 'display:flex', 'align-items:center', 'gap:8px',
    'padding:10px 14px', 'font:600 14px/1.4 -apple-system,system-ui,sans-serif',
    'backdrop-filter:blur(8px)', 'z-index:2'
  ].join(';'));

  function mkButton(label, hint, onClick) {
    var b = document.createElement('button');
    b.type = 'button';
    b.textContent = label;
    b.title = hint || label;
    b.setAttribute('style', [
      'min-width:38px', 'height:34px', 'padding:0 10px', 'border-radius:10px',
      'border:1px solid rgba(128,128,128,0.35)', 'background:transparent',
      'color:inherit', 'font:600 15px/1 -apple-system,system-ui,sans-serif',
      'cursor:pointer'
    ].join(';'));
    b.addEventListener('click', function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      onClick();
    });
    return b;
  }

  var article = document.createElement('div');
  article.setAttribute('style', [
    'max-width:44rem', 'margin:0 auto', 'padding:8px 20px 96px',
    'font-family:Georgia,"Songti SC","Noto Serif SC",serif',
    'line-height:1.78', 'word-break:break-word'
  ].join(';'));

  var h1 = document.createElement('h1');
  h1.textContent = title;
  h1.setAttribute('style', 'font-size:1.55em;line-height:1.35;margin:0 0 22px;');
  article.appendChild(h1);

  var content = document.createElement('div');
  content.innerHTML = bodyHtml;
  article.appendChild(content);

  var anchors = content.querySelectorAll('a[href]');
  for (var q = 0; q < anchors.length; q++) {
    anchors[q].setAttribute('target', '_blank');
    anchors[q].setAttribute('rel', 'noopener noreferrer');
  }
  var images = content.querySelectorAll('img');
  for (var im = 0; im < images.length; im++) {
    images[im].setAttribute('style', 'max-width:100%;height:auto;border-radius:8px;');
  }

  var minus = mkButton('A−', 'Decrease font size', function () {
    fontPx = Math.max(13, fontPx - 1.5);
    paint();
  });
  var plus = mkButton('A+', 'Increase font size', function () {
    fontPx = Math.min(34, fontPx + 1.5);
    paint();
  });
  var themeButton = mkButton(THEME_LABEL.light, 'Switch theme', function () {
    themeIndex = (themeIndex + 1) % THEME_ORDER.length;
    paint();
  });
  var closeButton = mkButton('✕', 'Exit reader mode', function () { restore(); });

  function paint() {
    var theme = THEMES[THEME_ORDER[themeIndex]];
    root.style.background = theme.bg;
    root.style.color = theme.fg;
    bar.style.background = theme.bg;
    bar.style.borderBottom = '1px solid ' + theme.rule;
    article.style.fontSize = fontPx + 'px';
    article.style.color = theme.fg;
    var links = article.querySelectorAll('a');
    for (var s = 0; s < links.length; s++) { links[s].style.color = '#4c8dff'; }
    themeButton.textContent = THEME_LABEL[THEME_ORDER[themeIndex]];
  }

  var spacer = document.createElement('div');
  spacer.setAttribute('style', 'flex:1 1 auto;');

  bar.appendChild(minus);
  bar.appendChild(plus);
  bar.appendChild(themeButton);
  bar.appendChild(spacer);
  bar.appendChild(closeButton);

  root.appendChild(bar);
  root.appendChild(article);

  function onKey(event) {
    if (event.key === 'Escape') { restore(); }
  }

  function restore() {
    if (root.parentNode) { root.parentNode.removeChild(root); }
    document.documentElement.style.overflow = savedOverflow;
    document.removeEventListener('keydown', onKey, true);
    try { window.scrollTo(0, savedScroll); } catch (e) {}
    var state = window[KEY];
    if (state && state.root === root) { window[KEY] = null; }
  }

  document.documentElement.style.overflow = 'hidden';
  document.body.appendChild(root);
  document.addEventListener('keydown', onKey, true);
  paint();

  window[KEY] = { root: root, restore: restore };
  return 'reader:on';
})();
    """.trimIndent()

    // ---------------------------------------------------------------------
    // Force dark
    // ---------------------------------------------------------------------

    /**
     * Injects (or removes) the CSS force-dark fallback.
     *
     * Strategy: invert + hue-rotate the document, then re-invert every replaced
     * element (images, posters, canvases, iframes, SVG, CSS background-image
     * boxes) so media keeps its true colours. Pages that are already dark are
     * detected through the body background luminance and left untouched.
     */
    fun forceDarkCssScript(enabled: Boolean): String {
        if (!enabled) return REMOVE_FORCE_DARK_SCRIPT
        return """
(function () {
  'use strict';
  var STYLE_ID = 'aegis-force-dark-style';
  var CLASS_NAME = 'aegis-force-dark';
  var NATIVE_CLASS = 'aegis-force-dark-native';
  var root = document.documentElement;
  if (!root) { return 'forceDark:no-root'; }

  var old = document.getElementById(STYLE_ID);
  if (old && old.parentNode) { old.parentNode.removeChild(old); }
  root.classList.remove(NATIVE_CLASS);

  var luma = 1;
  var probe = document.body;
  if (probe) {
    var bg = '';
    try { bg = window.getComputedStyle(probe).backgroundColor || ''; } catch (e) { bg = ''; }
    var rgb = /rgba?\((\d+)[,\s]+(\d+)[,\s]+(\d+)/i.exec(bg);
    if (rgb) {
      luma = (0.2126 * parseInt(rgb[1], 10) + 0.7152 * parseInt(rgb[2], 10) +
        0.0722 * parseInt(rgb[3], 10)) / 255;
    }
  }
  if (luma < 0.32) {
    root.classList.remove(CLASS_NAME);
    root.classList.add(NATIVE_CLASS);
    return 'forceDark:already-dark';
  }

  var css = [
    'html.' + CLASS_NAME + ' {',
    '  filter: invert(1) hue-rotate(180deg) !important;',
    '  background: #101012 !important;',
    '}',
    'html.' + CLASS_NAME + ' img,',
    'html.' + CLASS_NAME + ' picture,',
    'html.' + CLASS_NAME + ' video,',
    'html.' + CLASS_NAME + ' canvas,',
    'html.' + CLASS_NAME + ' svg,',
    'html.' + CLASS_NAME + ' iframe,',
    'html.' + CLASS_NAME + ' embed,',
    'html.' + CLASS_NAME + ' object,',
    'html.' + CLASS_NAME + ' [style*="background-image"],',
    'html.' + CLASS_NAME + ' [style*="background: url"] {',
    '  filter: invert(1) hue-rotate(180deg) !important;',
    '}'
  ].join('\n');

  var style = document.createElement('style');
  style.id = STYLE_ID;
  style.textContent = css;
  (document.head || root).appendChild(style);
  root.classList.add(CLASS_NAME);
  return 'forceDark:on';
})();
        """.trimIndent()
    }

    private const val REMOVE_FORCE_DARK_SCRIPT = """
(function () {
  'use strict';
  var STYLE_ID = 'aegis-force-dark-style';
  var CLS = 'aegis-force-dark';
  var NATIVE = 'aegis-force-dark-native';
  var old = document.getElementById(STYLE_ID);
  if (old && old.parentNode) { old.parentNode.removeChild(old); }
  if (document.documentElement) {
    document.documentElement.classList.remove(CLS);
    document.documentElement.classList.remove(NATIVE);
  }
  return 'forceDark:off';
})();
"""

    // ---------------------------------------------------------------------
    // Page translation
    // ---------------------------------------------------------------------

    /**
     * Wraps [originalUrl] in a web translation proxy.
     *
     * Supported [engine] values: `google` (default) and `bing`; `baidu` and
     * `yandex` are accepted for their respective networks. Unknown engines fall
     * back to Google. Blank input is returned unchanged.
     */
    fun pageTranslateUrl(
        originalUrl: String,
        targetLang: String = "zh-CN",
        engine: String = "google",
    ): String {
        val url = originalUrl.trim()
        if (url.isEmpty()) return originalUrl
        val lang = targetLang.trim().ifEmpty { "zh-CN" }.lowercase(Locale.ROOT)
        val encoded = URLEncoder.encode(url, Charsets.UTF_8.name())

        return when (engine.trim().lowercase(Locale.ROOT)) {
            "bing", "microsoft" ->
                "https://www.translatetheweb.com/?from=&to=$lang&a=$encoded"
            "baidu" ->
                "https://fanyi.baidu.com/transpage?query=$encoded&from=auto&to=zh&source=url&render=1"
            "yandex" ->
                "https://translated.turbopages.org/proxy_u/auto-$lang/$encoded"
            else ->
                "https://translate.google.com/translate?sl=auto&tl=$lang&u=$encoded&client=webapp"
        }
    }

    // ---------------------------------------------------------------------
    // Autofill
    // ---------------------------------------------------------------------

    /**
     * Detects the login form on the current page and fills it.
     *
     * Values are injected through the native `value` setter so framework-bound
     * inputs (React / Vue / Angular) register the change, then `input` and
     * `change` events are dispatched. The script never submits the form — the
     * user still presses the button.
     */
    fun autofillDetectAndFillScript(username: String, password: String): String {
        val user = jsString(username)
        val pass = jsString(password)
        return """
(function () {
  'use strict';
  var USER = $user;
  var PASS = $pass;

  function nativeSet(el, value) {
    var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    var desc = Object.getOwnPropertyDescriptor(proto, 'value');
    if (desc && typeof desc.set === 'function') {
      desc.set.call(el, value);
    } else {
      el.value = value;
    }
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    el.dispatchEvent(new KeyboardEvent('keyup', { bubbles: true }));
  }

  function visible(el) {
    if (!el || el.disabled || el.readOnly) { return false; }
    var rect = el.getBoundingClientRect();
    if (rect.width < 2 || rect.height < 2) { return false; }
    var style = window.getComputedStyle(el);
    return style.visibility !== 'hidden' && style.display !== 'none' && style.opacity !== '0';
  }

  var passwords = [];
  var inputs = document.querySelectorAll('input[type=\"password\"]');
  for (var i = 0; i < inputs.length; i++) {
    if (visible(inputs[i]) && inputs[i].value === '') { passwords.push(inputs[i]); }
  }
  if (!passwords.length) { return 'autofill:no-password-field'; }

  var passwordField = passwords[0];
  var form = passwordField.form || passwordField.closest('form') || passwordField.parentNode;

  var USER_HINTS = /(user|email|login|account|phone|mobile|ident|mail)/i;
  var candidates = [];
  if (form) {
    var formInputs = form.querySelectorAll('input');
    for (var k = 0; k < formInputs.length; k++) {
      var el = formInputs[k];
      var type = (el.getAttribute('type') || 'text').toLowerCase();
      if (type !== 'text' && type !== 'email' && type !== 'tel') { continue; }
      if (!visible(el) || el.value !== '') { continue; }
      candidates.push(el);
    }
  }

  var userField = null;
  for (var c = 0; c < candidates.length; c++) {
    var hay = (candidates[c].name || '') + ' ' + (candidates[c].id || '') + ' ' +
      (candidates[c].getAttribute('placeholder') || '') + ' ' +
      (candidates[c].getAttribute('autocomplete') || '');
    if (USER_HINTS.test(hay)) { userField = candidates[c]; break; }
  }
  if (!userField && candidates.length) { userField = candidates[0]; }

  var filled = 0;
  if (userField && USER) {
    nativeSet(userField, USER);
    filled++;
  }
  nativeSet(passwordField, PASS);
  filled++;
  if (userField) {
    try { userField.focus(); } catch (e) {}
  }
  return 'autofill:' + filled;
})();
        """.trimIndent()
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    /**
     * Escapes [value] into a double-quoted JavaScript string literal.
     *
     * Angle brackets and ampersands are emitted as `\u003c` / `\u003e` / `\u0026`
     * so the snippet stays valid when embedded in HTML, and U+2028/U+2029 are
     * escaped because they terminate a JS line on older engines.
     */
    internal fun jsString(value: String): String {
        val builder = StringBuilder(value.length + 16)
        builder.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> builder.append("\\\\")
                '"' -> builder.append("\\\"")
                '\'' -> builder.append("\\'")
                '\n' -> builder.append("\\n")
                '\r' -> builder.append("\\r")
                '\t' -> builder.append("\\t")
                '\b' -> builder.append("\\b")
                '\u000C' -> builder.append("\\f")
                '<' -> builder.append("\\u003c")
                '>' -> builder.append("\\u003e")
                '&' -> builder.append("\\u0026")
                '\u2028' -> builder.append("\\u2028")
                '\u2029' -> builder.append("\\u2029")
                else -> if (ch.code < 0x20) {
                    builder.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    builder.append(ch)
                }
            }
        }
        builder.append('"')
        return builder.toString()
    }
}
