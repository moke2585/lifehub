/* LifeHub WebStage Desktop Simulator & DevBar
 * 与宿主 PluginWebStageView.kt 的 BRIDGE_BOOTSTRAP_JS 保持 100% 接口对齐。
 * 在无头巡检模式 (?audit=1) 下自动隐藏 DevBar 与 SSE 热重载，避免干扰布局检测。
 */
(function () {
  if (window.LifeHub && window.LifeHub.__ready) return;

  const search = new URLSearchParams(window.location.search);
  const isAuditMode = search.get('audit') === '1';
  const fixtureName = search.get('fixture') || '';

  const listeners = [];
  const mediaListeners = [];
  const focusListeners = [];
  const overlayListeners = [];
  const envListeners = [];
  const backListeners = [];
  const actionLogs = [];
  let backInterceptEnabled = false;
  let currentData = null;

  const lightTheme = {
    isDark: false,
    safeTop: 28,
    safeBottom: 16,
    imeBottom: 0,
    fontScale: 1,
    bg: '#FAF7F2',
    surface: '#FFFDF9',
    surfaceVariant: '#EFE9DE',
    primary: '#4A6B53',
    onPrimary: '#FFFFFF',
    onSurface: '#1E1B16',
    outline: '#C9C0B1',
  };
  const darkTheme = {
    isDark: true,
    safeTop: 28,
    safeBottom: 16,
    imeBottom: 0,
    fontScale: 1,
    bg: '#14110F',
    surface: '#1D1916',
    surfaceVariant: '#2B2520',
    primary: '#D4A64A',
    onPrimary: '#1E1608',
    onSurface: '#F3E7CE',
    outline: '#5D5346',
  };

  let currentEnv = Object.assign(
    {},
    search.get('theme') === 'dark' ? darkTheme : lightTheme
  );

  let mockAudioState = { playing: false, mix: {}, timer: null };
  let mockFocusState = { dndGranted: true, strictMode: false, keepScreenOn: false };
  let mockOverlayState = { permissionGranted: true, visible: false, spec: null };
  let mockMediaList = [];

  function applyEnvCssVars(env) {
    if (!env || !document.documentElement) return;
    const root = document.documentElement;
    root.dataset.lhTheme = env.isDark ? 'dark' : 'light';
    const s = root.style;
    s.setProperty('--lh-safe-top', (env.safeTop || 0) + 'px');
    s.setProperty('--lh-safe-bottom', (env.safeBottom || 0) + 'px');
    s.setProperty('--lh-ime-bottom', (env.imeBottom || 0) + 'px');
    s.setProperty('--lh-font-scale', String(env.fontScale || 1));
    if (env.bg) s.setProperty('--lh-bg', env.bg);
    if (env.surface) s.setProperty('--lh-surface', env.surface);
    if (env.surfaceVariant) s.setProperty('--lh-surface-variant', env.surfaceVariant);
    if (env.primary) s.setProperty('--lh-primary', env.primary);
    if (env.onPrimary) s.setProperty('--lh-on-primary', env.onPrimary);
    if (env.onSurface) s.setProperty('--lh-on-surface', env.onSurface);
    if (env.outline) s.setProperty('--lh-outline', env.outline);
  }

  function recordAction(kind, id, params) {
    const entry = {
      time: new Date().toLocaleTimeString(),
      kind,
      id,
      params: params || {},
    };
    actionLogs.unshift(entry);
    if (actionLogs.length > 40) actionLogs.pop();
    if (window.__lhDevUpdateLogs) window.__lhDevUpdateLogs();
    console.info('[LifeHubMock]', kind, id, params || {});
  }

  window.LifeHub = {
    __ready: true,
    __isMock: true,

    callAction: function (actionId, params) {
      recordAction('action', String(actionId || ''), params);
      if (typeof window.__lhMockActionHandler === 'function') {
        try {
          window.__lhMockActionHandler(String(actionId || ''), params || {});
        } catch (e) {
          console.error('[LifeHubMock] action handler error', e);
        }
      }
    },

    callActionAsync: function (actionId, params) {
      recordAction('actionAsync', String(actionId || ''), params);
      return new Promise(function (resolve) {
        if (typeof window.__lhMockActionHandler === 'function') {
          try {
            const out = window.__lhMockActionHandler(String(actionId || ''), params || {});
            if (out && typeof out.then === 'function') {
              out.then(resolve).catch(function (err) {
                resolve({ ok: false, kind: 'failure', message: String(err && err.message || err) });
              });
              return;
            }
            if (out && typeof out === 'object') {
              resolve(out);
              return;
            }
          } catch (e) {
            resolve({ ok: false, kind: 'failure', message: String(e && e.message || e) });
            return;
          }
        }
        resolve({ ok: true, kind: 'success', message: 'mock ok' });
      });
    },

    navigate: function (pageId, params) {
      recordAction('navigate', String(pageId || ''), params);
    },

    haptic: function (style) {
      recordAction('haptic', String(style || 'light'));
    },

    getData: function () {
      return currentData;
    },

    getWebPayload: function () {
      if (!currentData || currentData.webPayload == null) return null;
      if (typeof currentData.webPayload !== 'string') return currentData.webPayload;
      try {
        return JSON.parse(currentData.webPayload);
      } catch (_) {
        return currentData.webPayload;
      }
    },

    onData: function (fn) {
      if (typeof fn === 'function') listeners.push(fn);
    },

    getEnv: function () {
      return Object.assign({}, currentEnv);
    },

    onEnvChange: function (fn) {
      if (typeof fn === 'function') envListeners.push(fn);
    },

    setBackIntercept: function (enabled) {
      backInterceptEnabled = !!enabled;
      recordAction('backIntercept', String(backInterceptEnabled));
    },

    onBackPress: function (fn) {
      if (typeof fn === 'function') backListeners.push(fn);
    },

    pickMedia: function (mimeType) {
      recordAction('pickMedia', String(mimeType || 'audio/*'));
      const item = {
        id: 'mock_' + Date.now(),
        name: '示例音频.mp3',
        url: 'https://plugin.lifehub.local/_user/mock.mp3',
      };
      mockMediaList.push(item);
      window.__lifehubReceiveMediaEvent({ event: 'picked', item });
    },

    listMedia: function () {
      return mockMediaList.slice();
    },

    deleteMedia: function (id) {
      const before = mockMediaList.length;
      mockMediaList = mockMediaList.filter((m) => m.id !== id);
      return mockMediaList.length !== before;
    },

    renameMedia: function (id, newName) {
      const item = mockMediaList.find((m) => m.id === id);
      if (!item) return false;
      item.name = String(newName || item.name);
      return true;
    },

    onMediaEvent: function (fn) {
      if (typeof fn === 'function') mediaListeners.push(fn);
    },

    audioSetMix: function (mix) {
      mockAudioState.mix = mix || {};
      recordAction('audioSetMix', 'mix', mix);
    },

    audioPlayChime: function (kind) {
      recordAction('audioPlayChime', String(kind || 'bell'));
    },

    timerSync: function (state) {
      mockAudioState.timer = state || null;
      recordAction('timerSync', 'sync', state);
    },

    audioGetState: function () {
      return Object.assign({}, mockAudioState);
    },

    focusGetStatus: function () {
      return Object.assign({}, mockFocusState);
    },

    focusRequestDndPermission: function () {
      mockFocusState.dndGranted = true;
      window.__lifehubReceiveFocusEvent(mockFocusState);
    },

    focusSetStrictMode: function (enabled) {
      mockFocusState.strictMode = !!enabled;
      window.__lifehubReceiveFocusEvent(mockFocusState);
    },

    onFocusEvent: function (fn) {
      if (typeof fn === 'function') focusListeners.push(fn);
    },

    setKeepScreenOn: function (enabled) {
      mockFocusState.keepScreenOn = !!enabled;
    },

    overlayGetStatus: function () {
      return Object.assign({}, mockOverlayState);
    },

    overlayRequestPermission: function () {
      mockOverlayState.permissionGranted = true;
      window.__lifehubReceiveOverlayEvent(mockOverlayState);
    },

    overlayUpdate: function (spec) {
      mockOverlayState.visible = true;
      mockOverlayState.spec = spec || {};
      window.__lifehubReceiveOverlayEvent(mockOverlayState);
    },

    overlayHide: function () {
      mockOverlayState.visible = false;
      window.__lifehubReceiveOverlayEvent(mockOverlayState);
    },

    onOverlayEvent: function (fn) {
      if (typeof fn === 'function') overlayListeners.push(fn);
    },
  };

  window.__lifehubReceiveData = function (data) {
    currentData = data;
    listeners.forEach(function (fn) {
      try {
        fn(data);
      } catch (e) {
        console.error('[LifeHubMock] onData listener error:', e);
      }
    });
    window.dispatchEvent(new CustomEvent('lifehub:data', { detail: data }));
  };

  window.__lifehubReceiveEnv = function (env) {
    currentEnv = Object.assign({}, currentEnv, env || {});
    applyEnvCssVars(currentEnv);
    envListeners.forEach(function (fn) {
      try {
        fn(currentEnv);
      } catch (e) {
        console.error('[LifeHubMock] onEnvChange error:', e);
      }
    });
    window.dispatchEvent(new CustomEvent('lifehub:env', { detail: currentEnv }));
  };

  window.__lifehubDispatchBack = function () {
    let consumed = false;
    for (let i = backListeners.length - 1; i >= 0; i--) {
      try {
        if (backListeners[i]() === true) {
          consumed = true;
          break;
        }
      } catch (e) {
        console.error('[LifeHubMock] onBackPress error:', e);
      }
    }
    if (!consumed) {
      const ev = new CustomEvent('lifehub:back', { cancelable: true });
      window.dispatchEvent(ev);
      if (ev.defaultPrevented) consumed = true;
    }
    recordAction('backPress', consumed ? 'consumed' : 'not_consumed');
    return consumed;
  };

  window.__lifehubReceiveMediaEvent = function (ev) {
    mediaListeners.forEach((fn) => {
      try { fn(ev); } catch (e) { console.error(e); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:media', { detail: ev }));
  };

  window.__lifehubReceiveFocusEvent = function (st) {
    focusListeners.forEach((fn) => {
      try { fn(st); } catch (e) { console.error(e); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:focus', { detail: st }));
  };

  window.__lifehubReceiveOverlayEvent = function (st) {
    overlayListeners.forEach((fn) => {
      try { fn(st); } catch (e) { console.error(e); }
    });
    window.dispatchEvent(new CustomEvent('lifehub:overlay', { detail: st }));
  };

  applyEnvCssVars(currentEnv);

  // 自动拉取匹配的 Fixture JSON（如果开发者提供了 --fixtures 目录）
  async function loadInitialFixture() {
    try {
      const target = fixtureName
        ? '/_dev/fixture?name=' + encodeURIComponent(fixtureName)
        : '/_dev/fixture?page=' + encodeURIComponent(window.location.pathname);
      const res = await fetch(target);
      if (res.ok) {
        const data = await res.json();
        if (data && !data.__empty) {
          window.__lifehubReceiveData(data);
        }
      }
    } catch (_) {}
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => {
      setTimeout(loadInitialFixture, 30);
    });
  } else {
    setTimeout(loadInitialFixture, 30);
  }

  if (isAuditMode) return;

  // 非无头模式：开启 SSE 热重载 + 可折叠浮动调试条
  try {
    const es = new EventSource('/_dev/events');
    es.onmessage = function (ev) {
      if (ev.data === 'reload') window.location.reload();
    };
  } catch (_) {}

  function mountDevBar() {
    if (!document.body || document.getElementById('lh-dev-fab')) return;
    const fab = document.createElement('button');
    fab.id = 'lh-dev-fab';
    fab.textContent = 'LH Dev';
    fab.style.cssText =
      'position:fixed;right:10px;bottom:10px;z-index:2147483647;padding:6px 10px;' +
      'border-radius:999px;border:1px solid rgba(255,255,255,.25);background:rgba(24,22,20,.86);' +
      'color:#f4e6c8;font:600 11px/1 system-ui,sans-serif;cursor:pointer;box-shadow:0 4px 12px rgba(0,0,0,.35);';

    const drawer = document.createElement('div');
    drawer.id = 'lh-dev-drawer';
    drawer.style.cssText =
      'position:fixed;right:10px;bottom:44px;z-index:2147483647;width:300px;max-height:60vh;' +
      'overflow:auto;display:none;flex-direction:column;gap:8px;padding:10px;border-radius:12px;' +
      'background:rgba(22,20,18,.95);color:#f3e7ce;font:12px/1.4 system-ui,sans-serif;' +
      'border:1px solid rgba(212,166,74,.35);box-shadow:0 10px 28px rgba(0,0,0,.5);';

    drawer.innerHTML =
      '<div style="display:flex;gap:6px;flex-wrap:wrap">' +
      '<button id="lh-dev-theme" style="flex:1;padding:5px;border-radius:6px;border:0;background:#3a332b;color:#f3e7ce;cursor:pointer">切换深浅色</button>' +
      '<button id="lh-dev-back" style="flex:1;padding:5px;border-radius:6px;border:0;background:#3a332b;color:#f3e7ce;cursor:pointer">模拟返回键</button>' +
      '</div>' +
      '<textarea id="lh-dev-json" rows="4" placeholder="粘贴 PluginDataResult JSON 并点击推送..." style="width:100%;box-sizing:border-box;border-radius:6px;border:1px solid #4a4035;background:#14110f;color:#e8dec9;font:11px/1.3 monospace;padding:6px"></textarea>' +
      '<button id="lh-dev-push" style="padding:5px;border-radius:6px;border:0;background:#c8983f;color:#1b150d;font-weight:700;cursor:pointer">推送数据快照</button>' +
      '<div id="lh-dev-logs" style="font:11px/1.35 monospace;max-height:140px;overflow:auto;background:#12100e;padding:6px;border-radius:6px;color:#b8ad9b">暂无桥接日志</div>';

    fab.onclick = function () {
      drawer.style.display = drawer.style.display === 'none' ? 'flex' : 'none';
    };

    document.body.appendChild(drawer);
    document.body.appendChild(fab);

    drawer.querySelector('#lh-dev-theme').onclick = function () {
      window.__lifehubReceiveEnv(currentEnv.isDark ? lightTheme : darkTheme);
    };
    drawer.querySelector('#lh-dev-back').onclick = function () {
      window.__lifehubDispatchBack();
    };
    drawer.querySelector('#lh-dev-push').onclick = function () {
      const raw = drawer.querySelector('#lh-dev-json').value.trim();
      if (!raw) return;
      try {
        window.__lifehubReceiveData(JSON.parse(raw));
      } catch (e) {
        alert('JSON 解析失败: ' + e.message);
      }
    };
    window.__lhDevUpdateLogs = function () {
      const box = drawer.querySelector('#lh-dev-logs');
      if (!box) return;
      box.textContent = actionLogs
        .slice(0, 12)
        .map((l) => `[${l.time}] ${l.kind}:${l.id} ${JSON.stringify(l.params)}`)
        .join('\n') || '暂无桥接日志';
    };
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', mountDevBar);
  } else {
    mountDevBar();
  }
})();
