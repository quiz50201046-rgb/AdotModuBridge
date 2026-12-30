/*!
 * a11y_inject.js — 에이닷올 DroidPod 브리지 (v1.0.0)
 * 대상 페이지: https://all.adot.ai/modu/*  (Nuxt 3 SPA)
 *
 * 하는 일
 *  1) 페이지 로드 직후 + MutationObserver(250ms debounce)로 동적 DOM의
 *     버튼·링크·입력창·[contenteditable]에 누락된 aria-label / role / tabindex 를 보강한다.
 *  2) 마지막 AI 응답 텍스트를 추정해 window.DroidPodBridge.onLastResponse(text) 로 네이티브에 전달한다.
 *  3) 질문 주입·전송을 수행하고 결과를 window.DroidPodBridge.onSendResult(json) 로 알린다.
 *  4) 페이지 준비 완료를 window.DroidPodBridge.onPageReady(url) 로 알린다.
 *
 * 보안 주의
 *  - 입력값·응답값을 console 이나 로그로 남기지 않는다.
 *  - 이 스크립트는 외부로 어떤 데이터도 전송하지 않는다(네이티브 브리지 콜백만 호출).
 */
(function () {
  'use strict';

  var VERSION = '1.0.0';
  var MAX_RESPONSE_CHARS = 60000;
  var ENHANCE_DEBOUNCE_MS = 250;
  var RESPONSE_DEBOUNCE_MS = 500;

  // 이미 설치되어 있으면 상태만 갱신하고 종료(재주입 안전)
  if (window.AdotModuBridge && window.AdotModuBridge.version === VERSION) {
    try { window.AdotModuBridge.refresh(); } catch (e) {}
    return;
  }

  if (window.__adotModuSilent === undefined) window.__adotModuSilent = false;

  var INTERACTIVE_SELECTOR =
    'button, a[href], [role="button"], [role="link"], input:not([type="hidden"]), textarea, ' +
    '[contenteditable="true"], [contenteditable=""], [onclick], summary, select';

  // ------------------------------------------------------------------
  // 유틸
  // ------------------------------------------------------------------
  function bridgeCall(name, arg) {
    try {
      var b = window.DroidPodBridge;
      if (b && typeof b[name] === 'function') {
        b[name](arg);
        return true;
      }
    } catch (e) {}
    return false;
  }

  function clean(s, max) {
    if (s === null || s === undefined) return '';
    var str = String(s).replace(/\u00a0/g, ' ').replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
    if (max && str.length > max) str = str.substring(0, max);
    return str;
  }

  function oneLine(s, max) {
    var str = clean(s).replace(/\s+/g, ' ');
    if (max && str.length > max) str = str.substring(0, max);
    return str;
  }

  function isVisible(el) {
    if (!el) return false;
    try {
      var r = el.getBoundingClientRect();
      if (r.width <= 0 || r.height <= 0) return false;
      var s = window.getComputedStyle(el);
      if (!s) return true;
      return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
    } catch (e) {
      return false;
    }
  }

  // ------------------------------------------------------------------
  // 1. 접근성(a11y) 보강
  // ------------------------------------------------------------------
  function ariaLabelledByText(el) {
    var lb = el.getAttribute('aria-labelledby');
    if (!lb) return '';
    var parts = lb.split(/\s+/).map(function (id) {
      var n = document.getElementById(id);
      return n ? oneLine(n.textContent) : '';
    }).filter(Boolean);
    return parts.join(' ');
  }

  function imgAlt(el) {
    var a = el.getAttribute && el.getAttribute('alt');
    if (a && a.trim()) return a.trim();
    try {
      var im = el.querySelector('img[alt]');
      if (im && im.getAttribute('alt') && im.getAttribute('alt').trim()) return im.getAttribute('alt').trim();
    } catch (e) {}
    return '';
  }

  function svgTitle(el) {
    try {
      var t = el.querySelector('svg title');
      if (t && t.textContent && t.textContent.trim()) return t.textContent.trim();
      var st = el.querySelector('svg[aria-label]');
      if (st && st.getAttribute('aria-label') && st.getAttribute('aria-label').trim()) {
        return st.getAttribute('aria-label').trim();
      }
    } catch (e) {}
    return '';
  }

  function parentHint(el) {
    var p = el.parentElement;
    var depth = 0;
    while (p && depth < 3) {
      try {
        var t = p.getAttribute && (p.getAttribute('aria-label') || p.getAttribute('title'));
        if (t && t.trim()) return t.trim();
      } catch (e) {}
      depth++;
      p = p.parentElement;
    }
    return '';
  }

  function deriveLabel(el) {
    var v = el.getAttribute('title');
    if (v && v.trim()) return oneLine(v, 60);
    v = imgAlt(el);
    if (v) return oneLine(v, 60);
    v = svgTitle(el);
    if (v) return oneLine(v, 60);
    v = el.getAttribute('data-tooltip') || el.getAttribute('data-tip') || el.getAttribute('data-title') || '';
    if (v && v.trim()) return oneLine(v, 60);
    v = el.getAttribute('placeholder') || el.getAttribute('aria-placeholder') || el.getAttribute('data-placeholder') || '';
    if (v && v.trim()) return oneLine(v, 60);
    v = oneLine(el.textContent, 60);
    if (v) return v;
    v = parentHint(el);
    if (v) return oneLine(v, 60);
    return '';
  }

  function enhanceOne(el) {
    var tag = el.tagName ? el.tagName.toLowerCase() : '';
    var existingLabel = el.getAttribute('aria-label');
    var hasLabel = !!(existingLabel && existingLabel.trim()) || !!ariaLabelledByText(el);
    var editable = el.getAttribute('contenteditable');
    var isField = tag === 'textarea' || editable === 'true' || editable === '' ||
      (tag === 'input' && !/^(button|submit|reset|checkbox|radio|file|range|color|image)$/.test((el.getAttribute('type') || 'text').toLowerCase()));

    if (isField) {
      if (!el.getAttribute('role')) el.setAttribute('role', 'textbox');
      if (!el.hasAttribute('tabindex')) el.setAttribute('tabindex', '0');
      if (!hasLabel) {
        var fl = deriveLabel(el);
        if (!fl && el.id) {
          try {
            var lab = document.querySelector('label[for="' + String(el.id).replace(/"/g, '\\"') + '"]');
            if (lab) fl = oneLine(lab.textContent, 60);
          } catch (e) {}
        }
        el.setAttribute('aria-label', fl || '입력창');
      }
      return;
    }

    var type = (el.getAttribute('type') || '').toLowerCase();
    var isButtonLike = tag === 'button' || el.getAttribute('role') === 'button' ||
      (tag === 'input' && /^(button|submit|reset)$/.test(type));

    if (isButtonLike) {
      if (!el.getAttribute('role') && tag !== 'button') el.setAttribute('role', 'button');
      if (!el.hasAttribute('tabindex') && tag !== 'button') el.setAttribute('tabindex', '0');
      if (!hasLabel) {
        var bl = deriveLabel(el);
        if (bl) el.setAttribute('aria-label', bl);
      }
      return;
    }

    if (tag === 'a') {
      if (!el.getAttribute('role')) el.setAttribute('role', 'link');
      if (!el.hasAttribute('tabindex')) el.setAttribute('tabindex', '0');
      if (!hasLabel) {
        var ll = deriveLabel(el);
        if (ll) el.setAttribute('aria-label', ll);
      }
      return;
    }

    if (tag === 'input') {
      // 체크박스·라디오 등
      if (!hasLabel) {
        var cl = deriveLabel(el) || parentHint(el);
        if (cl) el.setAttribute('aria-label', cl);
      }
      if (!el.hasAttribute('tabindex')) el.setAttribute('tabindex', '0');
      return;
    }

    if (tag === 'select' || tag === 'summary') {
      if (!hasLabel) {
        var sl = deriveLabel(el);
        if (sl) el.setAttribute('aria-label', sl);
      }
      return;
    }

    // [onclick] 등 클릭 가능한 일반 요소
    if (!el.getAttribute('role')) el.setAttribute('role', 'button');
    if (!el.hasAttribute('tabindex')) el.setAttribute('tabindex', '0');
    if (!hasLabel) {
      var gl = deriveLabel(el);
      if (gl) el.setAttribute('aria-label', gl);
    }
  }

  function enhance(root) {
    if (!root || !root.querySelectorAll) return;
    var nodes;
    try {
      nodes = root.querySelectorAll(INTERACTIVE_SELECTOR);
    } catch (e) {
      return;
    }
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (el.getAttribute('data-dp-a11y') === '1') continue;
      try {
        enhanceOne(el);
      } catch (e) {}
      el.setAttribute('data-dp-a11y', '1');
    }
  }

  // ------------------------------------------------------------------
  // 2. 입력창 / 전송 버튼 찾기
  // ------------------------------------------------------------------
  function findInput(allowDisabled) {
    var sels = [
      'textarea.modu-chat-input__field',
      '.modu-chat-input textarea',
      'textarea',
      '.modu-chat-input [contenteditable="true"]',
      '[contenteditable="true"][role="textbox"]',
      '[contenteditable="true"]',
      'input[type="text"]',
      'input[type="search"]',
      'input:not([type])'
    ];
    for (var i = 0; i < sels.length; i++) {
      var list;
      try {
        list = document.querySelectorAll(sels[i]);
      } catch (e) {
        continue;
      }
      // 화면 하단의 실제 채팅 입력창을 우선하기 위해 뒤에서부터 탐색
      for (var j = list.length - 1; j >= 0; j--) {
        var el = list[j];
        if (!isVisible(el)) continue;
        if (!allowDisabled && (el.disabled || el.readOnly)) continue;
        return el;
      }
    }
    return null;
  }

  function isStopButton(btn) {
    var s = ((btn.getAttribute('aria-label') || '') + ' ' + (btn.getAttribute('title') || '') + ' ' + (btn.textContent || '')).toLowerCase();
    return s.indexOf('중지') >= 0 || s.indexOf('정지') >= 0 || s.indexOf('stop') >= 0 || s.indexOf('취소') >= 0;
  }

  function findSendButton() {
    var sels = [
      'button.modu-chat-input__send',
      '.modu-chat-input button[aria-label*="전송"]',
      'button[aria-label*="전송"]',
      'button[title*="전송"]',
      'button[aria-label*="보내기"]',
      'button[title*="보내기"]'
    ];
    for (var i = 0; i < sels.length; i++) {
      var list;
      try {
        list = document.querySelectorAll(sels[i]);
      } catch (e) {
        continue;
      }
      for (var j = list.length - 1; j >= 0; j--) {
        var b = list[j];
        if (!isVisible(b)) continue;
        if (isStopButton(b)) continue;
        if (b.disabled || b.getAttribute('aria-disabled') === 'true') continue;
        return b;
      }
    }
    // 텍스트/aria-label 기반 폴백
    var buttons;
    try {
      buttons = document.querySelectorAll('button, [role="button"]');
    } catch (e) {
      return null;
    }
    for (var k = buttons.length - 1; k >= 0; k--) {
      var c = buttons[k];
      if (!isVisible(c)) continue;
      if (isStopButton(c)) continue;
      if (c.disabled || c.getAttribute('aria-disabled') === 'true') continue;
      var label = oneLine((c.getAttribute('aria-label') || '') + ' ' + (c.textContent || ''));
      if (/^(전송|전송 버튼|보내기|전송하기|send)$/i.test(label)) return c;
    }
    return null;
  }

  function isResponding() {
    try {
      var stop = document.querySelector('button[aria-label*="응답 중지"], button[title*="응답 중지"], [class*="modu-chat-input__stop"]');
      if (stop && isVisible(stop)) return true;
      var buttons = document.querySelectorAll('button');
      for (var i = 0; i < buttons.length; i++) {
        var b = buttons[i];
        if (!isVisible(b)) continue;
        var s = ((b.getAttribute('aria-label') || '') + ' ' + (b.textContent || '')).trim();
        if (s.indexOf('응답 중지') >= 0) return true;
      }
      var inp = findInput(true);
      if (inp) {
        var lab = (inp.getAttribute('aria-label') || '') + ' ' + (inp.getAttribute('placeholder') || '');
        if (lab.indexOf('응답 중') >= 0) return true;
      }
    } catch (e) {}
    return false;
  }

  // ------------------------------------------------------------------
  // 3. 질문 주입 + 전송
  // ------------------------------------------------------------------
  function inputValueOf(input) {
    if (!input || !input.isConnected) return '';
    var tag = input.tagName ? input.tagName.toLowerCase() : '';
    if (tag === 'textarea' || tag === 'input') return input.value || '';
    return input.textContent || '';
  }

  function setNativeValue(el, text) {
    try { el.focus(); } catch (e) {}
    var tag = el.tagName ? el.tagName.toLowerCase() : '';
    if (tag === 'textarea' || tag === 'input') {
      var proto = tag === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var desc = Object.getOwnPropertyDescriptor(proto, 'value');
      if (desc && desc.set) desc.set.call(el, text); else el.value = text;
      try {
        el.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: false, inputType: 'insertText', data: text }));
      } catch (e) {
        el.dispatchEvent(new Event('input', { bubbles: true }));
      }
      el.dispatchEvent(new Event('change', { bubbles: true }));
      try { el.setSelectionRange(text.length, text.length); } catch (e) {}
      return true;
    }
    // contenteditable
    try {
      var range = document.createRange();
      range.selectNodeContents(el);
      var sel = window.getSelection();
      if (sel) {
        sel.removeAllRanges();
        sel.addRange(range);
      }
      var ok = false;
      try { ok = document.execCommand('insertText', false, text); } catch (e) { ok = false; }
      if (!ok) el.textContent = text;
    } catch (e) {
      el.textContent = text;
    }
    try {
      el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
    } catch (e) {
      el.dispatchEvent(new Event('input', { bubbles: true }));
    }
    return true;
  }

  function reportSend(json) {
    window.__adotModuLastSendResult = json;
    if (!bridgeCall('onSendResult', JSON.stringify(json))) {
      // 브리지가 없으면(PC 브라우저 테스트 등) window 변수에만 남긴다.
    }
  }

  function sendPrompt(text) {
    text = (text === null || text === undefined) ? '' : String(text);
    if (!text.trim()) {
      reportSend({ ok: false, code: 'empty', message: '보낼 질문이 비어 있습니다' });
      return;
    }
    var input = findInput(false);
    if (!input) {
      reportSend({ ok: false, code: 'no_input', message: '에이닷올 입력창을 찾지 못했습니다' });
      return;
    }
    setNativeValue(input, text);

    var tries = 0;
    var maxTries = 16; // 16 x 100ms = 1.6s
    var poll = setInterval(function () {
      tries++;
      var btn = findSendButton();
      if (btn) {
        clearInterval(poll);
        try { btn.click(); } catch (e) {}
        setTimeout(function () { verifySent(input, false); }, 450);
        return;
      }
      if (tries >= maxTries) {
        clearInterval(poll);
        // 전송 버튼이 활성화되지 않으면 Enter 키로 시도
        try {
          var opts = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
          input.dispatchEvent(new KeyboardEvent('keydown', opts));
          input.dispatchEvent(new KeyboardEvent('keypress', opts));
          input.dispatchEvent(new KeyboardEvent('keyup', opts));
        } catch (e) {}
        setTimeout(function () { verifySent(input, true); }, 450);
      }
    }, 100);
  }

  function verifySent(input, usedEnter) {
    if (isResponding() || clean(inputValueOf(input)).length === 0) {
      reportSend({ ok: true, code: 'sent', message: '질문을 전송했습니다' });
      return;
    }
    setTimeout(function () {
      if (isResponding() || clean(inputValueOf(input)).length === 0) {
        reportSend({ ok: true, code: 'sent', message: '질문을 전송했습니다' });
      } else {
        reportSend({
          ok: false,
          code: usedEnter ? 'enter_failed' : 'send_failed',
          message: '전송 버튼을 눌렀지만 입력창이 비워지지 않았습니다'
        });
      }
    }, 700);
  }

  // ------------------------------------------------------------------
  // 4. 마지막 AI 응답 추정
  // ------------------------------------------------------------------
  function getAssistantTexts() {
    var out = [];
    var i, t;

    // 1순위: 에이닷올 채팅 화면의 응답 본문 블록
    var primary = document.querySelectorAll('main .modu-message-list__flow, .modu-message-list__flow');
    for (i = 0; i < primary.length; i++) {
      t = clean(primary[i].innerText || primary[i].textContent || '');
      if (t) out.push(t);
    }
    if (out.length) return out;

    // 2순위: assistant 역할 표시가 있는 블록
    var alt = document.querySelectorAll(
      '[data-role="assistant"], [data-message-role="assistant"], .modu-assistant-bubble, ' +
      '[class*="assistant-message"], [class*="assistant__text"], [class*="bot-message"]'
    );
    for (i = 0; i < alt.length; i++) {
      t = clean(alt[i].innerText || alt[i].textContent || '');
      if (t && t.length >= 2) out.push(t);
    }
    if (out.length) return out;

    // 3순위: 사용자 버블·시간·역할표시를 제외한 메시지 블록
    var generic = document.querySelectorAll('main [class*="message"], main [class*="bubble"], main [class*="answer"]');
    for (i = 0; i < generic.length; i++) {
      var el = generic[i];
      var cls = String(el.className || '');
      if (cls.indexOf('user-bubble') >= 0) continue;
      if (cls.indexOf('__time') >= 0) continue;
      if (cls.indexOf('sr-role') >= 0) continue;
      if (cls.indexOf('__day') >= 0) continue;
      if (cls.indexOf('message-list__block') >= 0) continue;
      t = clean(el.innerText || el.textContent || '');
      if (t && t.length >= 2) out.push(t);
    }
    return out;
  }

  function getLastReply() {
    var texts = getAssistantTexts();
    var text = texts.length ? texts[texts.length - 1] : '';
    if (text.length > MAX_RESPONSE_CHARS) {
      text = text.substring(0, MAX_RESPONSE_CHARS) + '\n… (이하 생략)';
    }
    return { text: text, responding: isResponding(), count: texts.length, url: String(location.href) };
  }

  function readLastReply() {
    var r = getLastReply();
    bridgeCall('onLastResponse', r.text || '');
    return JSON.stringify({ ok: !!r.text, text: r.text, responding: r.responding, count: r.count });
  }

  var lastNotified = '';
  function notifyLastResponse(force) {
    var r = getLastReply();
    if (!r.text) return;
    if (r.responding && !force) return;
    if (r.text === lastNotified && !force) return;
    lastNotified = r.text;
    bridgeCall('onLastResponse', r.text);
  }

  // ------------------------------------------------------------------
  // 5. 관찰자 + 초기화
  // ------------------------------------------------------------------
  var enhanceTimer = null;
  var responseTimer = null;

  function scheduleEnhance() {
    if (enhanceTimer !== null) return;
    enhanceTimer = setTimeout(function () {
      enhanceTimer = null;
      enhance(document);
    }, ENHANCE_DEBOUNCE_MS);
  }

  function scheduleResponseCheck() {
    if (responseTimer !== null) return;
    responseTimer = setTimeout(function () {
      responseTimer = null;
      notifyLastResponse(false);
    }, RESPONSE_DEBOUNCE_MS);
  }

  function onMutations() {
    scheduleEnhance();
    scheduleResponseCheck();
  }

  function startObserver() {
    try {
      if (window.__adotModuObserver) return;
      var target = document.documentElement || document.body;
      if (!target || typeof MutationObserver === 'undefined') return;
      var obs = new MutationObserver(onMutations);
      obs.observe(target, { childList: true, subtree: true, characterData: true });
      window.__adotModuObserver = obs;
    } catch (e) {}
  }

  function wrapHistory() {
    try {
      if (window.__adotModuHistoryWrapped) return;
      window.__adotModuHistoryWrapped = true;
      var names = ['pushState', 'replaceState'];
      for (var i = 0; i < names.length; i++) {
        (function (name) {
          var orig = history[name];
          if (typeof orig !== 'function') return;
          history[name] = function () {
            var r = orig.apply(this, arguments);
            setTimeout(function () {
              enhance(document);
              notifyLastResponse(true);
            }, 60);
            return r;
          };
        })(names[i]);
      }
    } catch (e) {}
  }

  window.AdotModuBridge = {
    version: VERSION,
    sendPrompt: sendPrompt,
    readLastReply: readLastReply,
    getLastReply: getLastReply,
    refresh: function () {
      enhance(document);
      notifyLastResponse(true);
    }
  };

  enhance(document);
  startObserver();
  wrapHistory();
  notifyLastResponse(true);

  if (!window.__adotModuSilent) {
    bridgeCall('onPageReady', String(location.href));
  }
})();
