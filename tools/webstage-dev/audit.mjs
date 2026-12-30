#!/usr/bin/env node
/**
 * LifeHub WebStage 电脑端无头多视口自动巡检器（零外部依赖，Node 22+ 原生 WebSocket + Chrome/Edge CDP）
 *
 * 自动按 手机竖屏 / 平板竖屏 / 平板横屏 三种视口打开目标插件的全部 WebStage 页面，
 * 无需打包 APK、无需连接真机即可自动捕获：
 *   1. JS 运行时异常 / 未捕获 Promise 拒绝 / console.error
 *   2. 静态资源 404 或加载失败
 *   3. 白屏或空舞台
 *   4. 横向溢出（scrollWidth > innerWidth）
 *   5. 顶栏/按钮文字挤压裁切或控件严重重叠
 *   6. 正圆/徽章/图标容器被 flex 压扁畸变
 *   7. 主画布/棋盘超出视口裁切
 * 同时导出全套三端高清 PNG 截图、JSON 报告与 Markdown 汇总报告。
 *
 * 用法：
 *   node audit.mjs --assets <插件资产目录> [--fixtures <fixture目录>] [--out <报告目录>] [--only <a,b>] [--fail-on-warn]
 */
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { spawn } from 'node:child_process';
import { createWebStageServer, discoverWebEntries } from './server.mjs';

const VIEWPORTS = [
  { id: 'phone_portrait', label: '手机竖屏', width: 390, height: 844, dpr: 2, mobile: true },
  { id: 'tablet_portrait', label: '平板竖屏', width: 800, height: 1280, dpr: 2, mobile: true },
  { id: 'tablet_landscape', label: '平板横屏', width: 1280, height: 800, dpr: 2, mobile: true },
];

function findBrowserBinary() {
  const candidates = [
    process.env.LIFEHUB_AUDIT_BROWSER,
    'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    '/usr/bin/chromium',
    '/usr/bin/chromium-browser',
    '/usr/bin/google-chrome',
  ].filter(Boolean);
  for (const p of candidates) {
    if (fs.existsSync(p)) return p;
  }
  throw new Error('未找到本机 Chrome 或 Edge，可通过环境变量 LIFEHUB_AUDIT_BROWSER 指定可执行文件路径。');
}

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function launchHeadlessBrowser() {
  const bin = findBrowserBinary();
  const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lifehub-cdp-'));
  const proc = spawn(
    bin,
    [
      '--headless=new',
      '--disable-gpu',
      '--no-first-run',
      '--no-default-browser-check',
      '--disable-background-networking',
      '--disable-extensions',
      '--mute-audio',
      '--remote-debugging-port=0',
      `--user-data-dir=${userDataDir}`,
      'about:blank',
    ],
    { stdio: ['ignore', 'pipe', 'pipe'] }
  );

  let stderrBuf = '';
  const wsUrl = await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => {
      reject(new Error(`启动无头浏览器超时。\nstderr:\n${stderrBuf}`));
    }, 15000);

    const onData = (chunk) => {
      stderrBuf += chunk.toString('utf8');
      const m = stderrBuf.match(/DevTools listening on (ws:\/\/[^\s]+)/);
      if (m) {
        clearTimeout(timeout);
        resolve(m[1]);
      }
    };
    proc.stderr.on('data', onData);
    proc.stdout.on('data', onData);
    proc.once('exit', (code) => {
      clearTimeout(timeout);
      reject(new Error(`无头浏览器提前退出 code=${code}\n${stderrBuf}`));
    });
  });

  const baseHttp = wsUrl.replace(/^ws:/, 'http:').replace(/\/devtools\/browser\/.*$/, '');
  return {
    proc,
    baseHttp,
    async close() {
      try { proc.kill(); } catch (_) {}
      await sleep(150);
      try { fs.rmSync(userDataDir, { recursive: true, force: true }); } catch (_) {}
    },
  };
}

class CdpSession {
  constructor(ws) {
    this.ws = ws;
    this.nextId = 1;
    this.pending = new Map();
    this.listeners = new Map();
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(typeof ev.data === 'string' ? ev.data : ev.data.toString());
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(`${msg.error.code}: ${msg.error.message}`));
        else resolve(msg.result);
      } else if (msg.method) {
        const list = this.listeners.get(msg.method) || [];
        for (const fn of list) fn(msg.params || {});
      }
    });
  }

  static async connect(wsUrl) {
    const ws = new WebSocket(wsUrl);
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve, { once: true });
      ws.addEventListener('error', reject, { once: true });
    });
    return new CdpSession(ws);
  }

  send(method, params = {}) {
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`CDP timeout: ${method}`));
      }, 15000);
      this.pending.set(id, {
        resolve: (v) => { clearTimeout(timer); resolve(v); },
        reject: (e) => { clearTimeout(timer); reject(e); },
      });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }

  on(method, fn) {
    if (!this.listeners.has(method)) this.listeners.set(method, []);
    this.listeners.get(method).push(fn);
  }

  close() {
    try { this.ws.close(); } catch (_) {}
  }
}

/** 注入页面内执行的深度布局体检脚本，返回结构化异常与指标。 */
const DOM_AUDIT_EXPR = `(function() {
  const issues = [];
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  const docEl = document.documentElement;
  const body = document.body;

  function isVisible(el) {
    if (!el || el.nodeType !== 1) return false;
    const style = getComputedStyle(el);
    if (style.display === 'none' || style.visibility === 'hidden' || Number(style.opacity) === 0) return false;
    const r = el.getBoundingClientRect();
    return r.width > 0.5 && r.height > 0.5;
  }

  function selectorOf(el) {
    const tag = el.tagName.toLowerCase();
    const id = el.id ? '#' + el.id : '';
    const cls = (typeof el.className === 'string' && el.className.trim())
      ? '.' + el.className.trim().split(/\\s+/).slice(0, 2).join('.')
      : '';
    return tag + id + cls;
  }

  // 1. 白屏 / 空内容检查
  const textLen = (body ? body.innerText || '' : '').trim().length;
  const canvases = Array.from(document.querySelectorAll('canvas')).filter(isVisible);
  const svgs = Array.from(document.querySelectorAll('svg')).filter(isVisible);
  if (textLen === 0 && canvases.length === 0 && svgs.length === 0) {
    issues.push({ severity: 'error', code: 'BLANK_STAGE', message: '页面无可见文本、Canvas 或 SVG，疑似白屏' });
  }

  // 2. 横向溢出检测
  const scrollW = Math.max(docEl.scrollWidth, body ? body.scrollWidth : 0);
  if (scrollW > vw + 3) {
    const culprits = [];
    for (const el of document.querySelectorAll('*')) {
      if (!isVisible(el)) continue;
      const r = el.getBoundingClientRect();
      if (r.right > vw + 4 && r.width < scrollW * 0.99) {
        culprits.push(selectorOf(el) + '(right=' + Math.round(r.right) + ')');
        if (culprits.length >= 3) break;
      }
    }
    issues.push({
      severity: 'error',
      code: 'HORIZONTAL_OVERFLOW',
      message: '页面横向溢出: scrollWidth=' + scrollW + ' > viewport=' + vw + (culprits.length ? ' [' + culprits.join(', ') + ']' : '')
    });
  }

  // 3. 正圆/徽章被 flex 压扁畸变检测
  for (const el of document.querySelectorAll('*')) {
    if (!isVisible(el)) continue;
    const style = getComputedStyle(el);
    const r = el.getBoundingClientRect();
    const br = style.borderRadius || '';
    const looksCircle = br.includes('50%') || (parseFloat(br) >= Math.min(r.width, r.height) * 0.48 && Math.max(r.width, r.height) <= 96);
    const hasNoText = !(el.innerText || '').trim();
    if (looksCircle && hasNoText && r.width >= 10 && r.height >= 10 && Math.max(r.width, r.height) <= 96) {
      const ratio = r.width / r.height;
      if (ratio > 1.38 || ratio < 0.72) {
        issues.push({
          severity: 'warn',
          code: 'DISTORTED_CIRCLE',
          message: '疑似圆形图标/徽章被压缩变形: ' + selectorOf(el) + ' (' + Math.round(r.width) + 'x' + Math.round(r.height) + ')'
        });
      }
    }
  }

  // 4. 按钮/顶栏交互控件文字溢出或严重重叠检测
  const buttons = Array.from(document.querySelectorAll('button, [role="button"]')).filter(isVisible);
  for (const btn of buttons) {
    const r = btn.getBoundingClientRect();
    const style = getComputedStyle(btn);
    if ((style.overflowX === 'hidden' || style.overflow === 'hidden') && btn.scrollWidth > btn.clientWidth + 6 && r.width > 24) {
      issues.push({
        severity: 'warn',
        code: 'BUTTON_TEXT_CLIPPED',
        message: '按钮文字被横向裁切: ' + selectorOf(btn) + ' "' + (btn.innerText || '').trim().slice(0, 16) + '"'
      });
    }
  }

  // 检测同父级下可见按钮之间的严重重叠
  for (let i = 0; i < buttons.length; i++) {
    const a = buttons[i];
    const ra = a.getBoundingClientRect();
    for (let j = i + 1; j < buttons.length; j++) {
      const b = buttons[j];
      if (a.contains(b) || b.contains(a)) continue;
      if (a.parentElement !== b.parentElement) continue;
      const rb = b.getBoundingClientRect();
      const ox = Math.max(0, Math.min(ra.right, rb.right) - Math.max(ra.left, rb.left));
      const oy = Math.max(0, Math.min(ra.bottom, rb.bottom) - Math.max(ra.top, rb.top));
      const overlap = ox * oy;
      const minArea = Math.min(ra.width * ra.height, rb.width * rb.height);
      if (minArea > 100 && overlap / minArea > 0.35) {
        issues.push({
          severity: 'error',
          code: 'BUTTON_OVERLAP',
          message: '同级按钮严重重叠: ' + selectorOf(a) + ' 与 ' + selectorOf(b)
        });
      }
    }
  }

  // 5. Canvas / 主画布越界裁切检查
  for (const cv of canvases) {
    const r = cv.getBoundingClientRect();
    if (r.right > vw + 4 || r.left < -4) {
      issues.push({
        severity: 'error',
        code: 'CANVAS_CLIPPED_X',
        message: 'Canvas 横向越界: ' + selectorOf(cv) + ' [' + Math.round(r.left) + '..' + Math.round(r.right) + '] vs vw=' + vw
      });
    }
    if (r.width < 20 || r.height < 20) {
      issues.push({
        severity: 'error',
        code: 'CANVAS_COLLAPSED',
        message: 'Canvas 尺寸塌陷: ' + selectorOf(cv) + ' (' + Math.round(r.width) + 'x' + Math.round(r.height) + ')'
      });
    }
  }

  // 去重同 code+message
  const dedup = [];
  const seen = new Set();
  for (const it of issues) {
    const k = it.code + '|' + it.message;
    if (!seen.has(k)) { seen.add(k); dedup.push(it); }
  }

  return {
    vw, vh, scrollW,
    scrollH: Math.max(docEl.scrollHeight, body ? body.scrollHeight : 0),
    textLen,
    canvasCount: canvases.length,
    svgCount: svgs.length,
    buttonCount: buttons.length,
    issues: dedup,
  };
})()`;

async function auditEntryOnViewport(browser, baseUrl, entry, vp, screenshotsDir) {
  const targetResp = await fetch(`${browser.baseHttp}/json/new?about:blank`, { method: 'PUT' });
  const target = await targetResp.json();
  const cdp = await CdpSession.connect(target.webSocketDebuggerUrl);

  const issues = [];
  const failedRequests = new Map();

  try {
    await cdp.send('Page.enable');
    await cdp.send('Runtime.enable');
    await cdp.send('Network.enable');
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width: vp.width,
      height: vp.height,
      deviceScaleFactor: vp.dpr,
      mobile: vp.mobile,
    });

    cdp.on('Runtime.exceptionThrown', (params) => {
      const ex = params.exceptionDetails || {};
      const desc = ex.exception?.description || ex.text || 'Uncaught JS exception';
      issues.push({ severity: 'error', code: 'JS_EXCEPTION', message: desc.split('\n')[0] });
    });

    cdp.on('Runtime.consoleAPICalled', (params) => {
      if (params.type === 'error') {
        const msg = (params.args || []).map((a) => a.value ?? a.description ?? '').join(' ');
        issues.push({ severity: 'error', code: 'CONSOLE_ERROR', message: msg.slice(0, 240) });
      }
    });

    cdp.on('Network.requestWillBeSent', (params) => {
      failedRequests.set(params.requestId, params.request?.url || '');
    });

    cdp.on('Network.responseReceived', (params) => {
      const status = params.response?.status || 0;
      const url = params.response?.url || '';
      if (status >= 400 && !url.endsWith('/favicon.ico') && !url.includes('/_dev/fixture')) {
        issues.push({
          severity: 'error',
          code: 'HTTP_' + status,
          message: `资源加载失败 (${status}): ${url}`,
        });
      }
    });

    cdp.on('Network.loadingFailed', (params) => {
      if (params.canceled) return;
      const url = failedRequests.get(params.requestId) || '';
      if (url.endsWith('/favicon.ico') || url.includes('/_dev/events')) return;
      issues.push({
        severity: 'error',
        code: 'NETWORK_FAILED',
        message: `资源请求失败 (${params.errorText || 'unknown'}): ${url}`,
      });
    });

    const loadDone = new Promise((resolve) => {
      const t = setTimeout(resolve, 6000);
      cdp.on('Page.loadEventFired', () => { clearTimeout(t); resolve(); });
    });

    const pageUrl = `${baseUrl}/${entry.path}?audit=1`;
    await cdp.send('Page.navigate', { url: pageUrl });
    await loadDone;
    // 等待页面初始化动画、Canvas 首帧渲染与 fixture 推送稳定
    await sleep(450);

    const evalRes = await cdp.send('Runtime.evaluate', {
      expression: DOM_AUDIT_EXPR,
      returnByValue: true,
    });
    const domMetrics = evalRes.result?.value || { issues: [] };
    for (const domIssue of domMetrics.issues || []) {
      issues.push(domIssue);
    }

    let screenshotFile = null;
    if (screenshotsDir) {
      const shot = await cdp.send('Page.captureScreenshot', { format: 'png' });
      const fileName = `${entry.name}_${vp.id}.png`;
      screenshotFile = path.join(screenshotsDir, fileName);
      fs.writeFileSync(screenshotFile, Buffer.from(shot.data, 'base64'));
    }

    return {
      entry: entry.name,
      path: entry.path,
      viewport: vp.id,
      viewportLabel: vp.label,
      metrics: {
        scrollW: domMetrics.scrollW,
        scrollH: domMetrics.scrollH,
        textLen: domMetrics.textLen,
        canvasCount: domMetrics.canvasCount,
        buttonCount: domMetrics.buttonCount,
      },
      issues,
      screenshot: screenshotFile,
    };
  } finally {
    cdp.close();
    try { await fetch(`${browser.baseHttp}/json/close/${target.id}`); } catch (_) {}
  }
}

function buildMarkdownReport(assetsRoot, results) {
  const pluginName = path.basename(path.resolve(assetsRoot));
  const totalErrors = results.reduce((s, r) => s + r.issues.filter((i) => i.severity === 'error').length, 0);
  const totalWarns = results.reduce((s, r) => s + r.issues.filter((i) => i.severity === 'warn').length, 0);
  const lines = [
    `# WebStage 自动巡检报告 · ${pluginName}`,
    '',
    `- 巡检时间: ${new Date().toLocaleString()}`,
    `- 检查组合: ${results.length}（页面 × 3 视口）`,
    `- 严重错误 (Error): **${totalErrors}**`,
    `- 布局警告 (Warn): **${totalWarns}**`,
    '',
    '| 页面 | 视口 | 结果 | Error | Warn | 详情 |',
    '| --- | --- | --- | ---: | ---: | --- |',
  ];
  for (const r of results) {
    const errs = r.issues.filter((i) => i.severity === 'error');
    const warns = r.issues.filter((i) => i.severity === 'warn');
    const status = errs.length > 0 ? 'FAIL' : warns.length > 0 ? 'WARN' : 'PASS';
    const summary = r.issues.slice(0, 2).map((i) => `${i.code}: ${i.message}`).join('; ') || '正常';
    lines.push(`| ${r.entry} | ${r.viewportLabel} | ${status} | ${errs.length} | ${warns.length} | ${summary.replace(/\|/g, '/')} |`);
  }
  return lines.join('\n') + '\n';
}

async function main() {
  const args = process.argv.slice(2);
  const getArg = (flag, def = null) => {
    const i = args.indexOf(flag);
    return i >= 0 && i + 1 < args.length ? args[i + 1] : def;
  };
  const hasFlag = (flag) => args.includes(flag);

  const assets = getArg('--assets');
  if (!assets) {
    console.error('用法: node audit.mjs --assets <插件资产目录> [--fixtures <目录>] [--out <报告目录>] [--only <a,b>] [--fail-on-warn]');
    process.exit(2);
  }
  const absAssets = path.resolve(assets);
  const fixturesDir = getArg('--fixtures', null);
  const outDir = path.resolve(getArg('--out', path.join(os.tmpdir(), 'lifehub-webstage-audit')));
  const onlyFilter = getArg('--only', null)
    ? new Set(getArg('--only').split(',').map((s) => s.trim()).filter(Boolean))
    : null;
  const failOnWarn = hasFlag('--fail-on-warn');

  const allEntries = discoverWebEntries(absAssets);
  const entries = onlyFilter ? allEntries.filter((e) => onlyFilter.has(e.name)) : allEntries;
  if (entries.length === 0) {
    console.error(`未在 ${absAssets} 下发现匹配的 web/*.html 页面。`);
    process.exit(2);
  }

  const screenshotsDir = path.join(outDir, 'screenshots');
  fs.mkdirSync(screenshotsDir, { recursive: true });

  const srv = createWebStageServer({
    assetsRoot: absAssets,
    fixturesDir,
    mode: 'preview',
    port: 0,
    watch: false,
  });
  const { url: baseUrl } = await srv.start();
  const browser = await launchHeadlessBrowser();

  const results = [];
  try {
    for (const entry of entries) {
      for (const vp of VIEWPORTS) {
        const res = await auditEntryOnViewport(browser, baseUrl, entry, vp, screenshotsDir);
        results.push(res);
        const errs = res.issues.filter((i) => i.severity === 'error').length;
        const warns = res.issues.filter((i) => i.severity === 'warn').length;
        const badge = errs > 0 ? 'FAIL' : warns > 0 ? 'WARN' : 'PASS';
        console.log(`[${badge}] ${entry.name.padEnd(16)} @ ${vp.id.padEnd(16)} (err=${errs}, warn=${warns})`);
        for (const issue of res.issues) {
          console.log(`       ${issue.severity.toUpperCase()} [${issue.code}] ${issue.message}`);
        }
      }
    }
  } finally {
    await browser.close();
    await srv.close();
  }

  const jsonPath = path.join(outDir, 'audit-report.json');
  const mdPath = path.join(outDir, 'audit-report.md');
  fs.writeFileSync(jsonPath, JSON.stringify({ assetsRoot: absAssets, results }, null, 2), 'utf8');
  fs.writeFileSync(mdPath, buildMarkdownReport(absAssets, results), 'utf8');

  const totalErrors = results.reduce((s, r) => s + r.issues.filter((i) => i.severity === 'error').length, 0);
  const totalWarns = results.reduce((s, r) => s + r.issues.filter((i) => i.severity === 'warn').length, 0);
  console.log(`\n巡检完成：共 ${results.length} 项 | Error=${totalErrors} | Warn=${totalWarns}`);
  console.log(`报告: ${mdPath}`);
  console.log(`截图: ${screenshotsDir}`);

  if (totalErrors > 0 || (failOnWarn && totalWarns > 0)) {
    process.exit(1);
  }
}

main().catch((err) => {
  console.error('[WebStage Audit Fatal]', err);
  process.exit(1);
});
