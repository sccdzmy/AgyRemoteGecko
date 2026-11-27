(function() {
  function hideSkip() {
    try {
      if (!document.getElementById('agy-hide-skip-style')) {
        var style = document.createElement('style');
        style.id = 'agy-hide-skip-style';
        style.textContent = 'a[href*="#main-content"], .skip-to-main, [class*="skip-to-main"], [class*="skip-link"] { display: none !important; visibility: hidden !important; pointer-events: none !important; opacity: 0 !important; }';
        (document.head || document.documentElement).appendChild(style);
      }
      document.querySelectorAll('a, button').forEach(function(el) {
        if ((el.textContent || '').trim().toLowerCase() === 'skip to main content') {
          el.style.setProperty('display', 'none', 'important');
          el.style.setProperty('pointer-events', 'none', 'important');
        }
      });
    } catch (e) {}
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', hideSkip);
  } else {
    hideSkip();
  }

  document.addEventListener('click', function(e) {
    var link = e.target && e.target.closest ? e.target.closest('a[href*="#main-content"]') : null;
    if (link) {
      e.preventDefault();
      e.stopImmediatePropagation();
    }
  }, true);

  function isVisible(el) {
    if (!el) return false;
    var r = el.getBoundingClientRect();
    if (r.width === 0 || r.height === 0) return false;
    var s = window.getComputedStyle(el);
    return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
  }

  function tryNavigateBack() {
    var candidates = document.querySelectorAll('button, a, [role="button"]');
    for (var i = 0; i < candidates.length; i++) {
      var el = candidates[i];
      if (!isVisible(el)) continue;
      var label = ((el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || '')).trim().toLowerCase();
      if (!label || label.indexOf('feedback') >= 0) continue;
      if (/\bback\b/.test(label) || label.indexOf('返回') >= 0 || label.indexOf('上一级') >= 0 || label.indexOf('上一页') >= 0) {
        el.click();
        return true;
      }
    }
    for (var j = 0; j < candidates.length; j++) {
      var btn = candidates[j];
      if (!isVisible(btn)) continue;
      var r = btn.getBoundingClientRect();
      if (r.left >= 0 && r.left < 80 && r.top >= 0 && r.top < 100 && r.width <= 64 && r.height <= 64) {
        var lbl = ((btn.getAttribute('aria-label') || '') + ' ' + (btn.getAttribute('title') || '')).toLowerCase();
        if (lbl.indexOf('feedback') >= 0) continue;
        var text = (btn.innerText || '').trim().toLowerCase();
        var html = (btn.innerHTML || '').toLowerCase();
        if (text === 'arrow_back' || text === '←' || html.indexOf('arrow') >= 0 || html.indexOf('m20 11h7.83') >= 0 || html.indexOf('m15.41') >= 0) {
          btn.click();
          return true;
        }
      }
    }
    return false;
  }

  function injectText(textToInsert, autoSend) {
    var candidates = [];
    document.querySelectorAll('textarea').forEach(function(el) {
      if (isVisible(el) && !el.disabled && !el.readOnly) candidates.push(el);
    });
    document.querySelectorAll('[contenteditable="true"]').forEach(function(el) {
      if (isVisible(el)) candidates.push(el);
    });
    document.querySelectorAll('input[type="text"], input:not([type])').forEach(function(el) {
      if (isVisible(el) && !el.disabled && !el.readOnly) candidates.push(el);
    });
    if (candidates.length === 0) return false;
    var target = document.activeElement && candidates.indexOf(document.activeElement) >= 0
      ? document.activeElement
      : candidates[candidates.length - 1];

    target.focus();
    if (target.tagName === 'TEXTAREA' || target.tagName === 'INPUT') {
      var proto = target.tagName === 'TEXTAREA'
        ? window.HTMLTextAreaElement.prototype
        : window.HTMLInputElement.prototype;
      var nativeSetter = Object.getOwnPropertyDescriptor(proto, 'value').set;
      var existing = target.value || '';
      var nextVal = existing.length > 0 ? (existing + '\n' + textToInsert) : textToInsert;
      if (nativeSetter) {
        nativeSetter.call(target, nextVal);
      } else {
        target.value = nextVal;
      }
      target.dispatchEvent(new Event('input', { bubbles: true }));
      target.dispatchEvent(new Event('change', { bubbles: true }));
    } else if (target.isContentEditable) {
      var cur = target.innerText || '';
      target.innerText = cur.trim().length > 0 ? (cur + '\n' + textToInsert) : textToInsert;
      target.dispatchEvent(new InputEvent('input', { bubbles: true, data: textToInsert, inputType: 'insertText' }));
    } else {
      return false;
    }

    if (autoSend) {
      setTimeout(function() {
        var sendSelectors = ['button[aria-label*="Send" i]', 'button[aria-label*="发送"]', 'button[type="submit"]'];
        for (var i = 0; i < sendSelectors.length; i++) {
          var btn = document.querySelector(sendSelectors[i]);
          if (btn && isVisible(btn) && !btn.disabled) {
            var lbl = (btn.getAttribute('aria-label') || '').toLowerCase();
            if (lbl.indexOf('feedback') >= 0) continue;
            btn.click();
            return;
          }
        }
        target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
      }, 150);
    }
    return true;
  }

  // 与原生 Kotlin 双向通信端口
  try {
    var port = browser.runtime.connectNative('agy_bridge');
    port.onMessage.addListener(function(msg) {
      if (!msg || !msg.action) return;
      if (msg.action === 'navigate_back') {
        var handled = tryNavigateBack();
        port.postMessage({ action: 'navigate_back_result', handled: handled });
      } else if (msg.action === 'inject_text') {
        var ok = injectText(msg.text || '', !!msg.autoSend);
        port.postMessage({ action: 'inject_text_result', ok: ok });
      }
    });
  } catch (e) {}
})();
