#!/usr/bin/env node
/**
 * LifeHub 第 6 层：美术资源与视觉品质自动审计器（Art & Aesthetic Audit）
 *
 * 零外部依赖（Node 22+ 原生 WebSocket + 本机 Chrome/Edge CDP），结合项目 design.md 规范执行：
 *   A. 静态美术资产库像素体检：尺寸、体积、孤立未引用死资产、假透明白底、抠图白晕/脏边、自动拼出 Contact Sheet；
 *   B. 页面视觉 100 分制量化评分（5 大维度）：
 *      1. 可读性与实拍像素对比度（25 分）— 在真实截图像素上采样文字外圈背景，计算 WCAG 2.1 对比度
 *      2. 去模板化 / 反“AI 味”（25 分）— 检测毛玻璃滥用、霓虹光晕、装饰性 Emoji 堆砌、万能暗底细边模板
 *      3. 几何秩序与同心圆角（20 分）— 嵌套容器同心圆角误差、主舞台外框四边对称度、横向溢出
 *      4. 材质真实感与画面层次（15 分）— 真实贴图占比、画面微纹理熵（防纯色平涂塑料感）、明度动态范围
 *      5. 资产渲染健康度（15 分）— 图片拉伸畸变、低清放大糊图、大图过载、404 断图、零贴图原型识别
 *
 * 用法：
 *   node art-audit.mjs --assets <插件资产目录> [--src <插件源码目录>] [--fixtures <fixture目录>] [--only <a,b>] [--out <报告目录>] [--skip-library]
 */
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { spawn } from 'node:child_process';
import { createWebStageServer, discoverWebEntries } from './server.mjs';

const VIEWPORTS = [
  { id: 'phone_portrait', label: '手机竖屏', width: 390, height: 844, dpr: 2, mobile: true },
  { id: 'tablet_portrait', label: '平板竖屏', width: 800, height: 1280, dpr: 2, mobile: true },
];

const IMG_EXTS = new Set(['.png', '.webp', '.jpg', '.jpeg', '.svg']);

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
  throw new Error('未找到本机 Chrome 或 Edge，可通过 LIFEHUB_AUDIT_BROWSER 指定路径。');
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function launchBrowser() {
  const bin = findBrowserBinary();
  const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lifehub-art-audit-'));
  const proc = spawn(
    bin,
    [
      '--headless=new',
      '--disable-gpu',
      '--no-first-run',
      '--no-default-browser-check',
      '--mute-audio',
      '--remote-debugging-port=0',
      `--user-data-dir=${userDataDir}`,
      'about:blank',
    ],
    { stdio: ['ignore', 'pipe', 'pipe'] }
  );

  let stderrBuf = '';
  const wsUrl = await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`启动无头浏览器超时:\n${stderrBuf}`)), 15000);
    const onData = (chunk) => {
      stderrBuf += chunk.toString('utf8');
      const m = stderrBuf.match(/DevTools listening on (ws:\/\/[^\s]+)/);
      if (m) {
        clearTimeout(timer);
        resolve(m[1]);
      }
    };
    proc.stderr.on('data', onData);
    proc.stdout.on('data', onData);
    proc.once('exit', (code) => {
      clearTimeout(timer);
      reject(new Error(`无头浏览器提前退出 (code=${code}):\n${stderrBuf}`));
    });
  });

  const baseHttp = wsUrl.replace(/^ws:/, 'http:').replace(/\/devtools\/browser\/.*$/, '');
  return {
    baseHttp,
    async close() {
      try { proc.kill(); } catch (_) {}
      await sleep(150);
      try { fs.rmSync(userDataDir, { recursive: true, force: true }); } catch (_) {}
    },
  };
}

async function withCdpPage(baseHttp, fn) {
  const target = await (await fetch(`${baseHttp}/json/new?about:blank`, { method: 'PUT' })).json();
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((res, rej) => {
    ws.addEventListener('open', res, { once: true });
    ws.addEventListener('error', rej, { once: true });
  });
  let nextId = 1;
  const pending = new Map();
  const listeners = new Map();
  ws.addEventListener('message', (ev) => {
    const msg = JSON.parse(ev.data);
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) reject(new Error(`${msg.error.code}: ${msg.error.message}`));
      else resolve(msg.result);
    } else if (msg.method) {
      for (const cb of listeners.get(msg.method) || []) cb(msg.params || {});
    }
  });
  const send = (method, params = {}) =>
    new Promise((resolve, reject) => {
      const id = nextId++;
      pending.set(id, { resolve, reject });
      ws.send(JSON.stringify({ id, method, params }));
    });
  const on = (method, cb) => {
    if (!listeners.has(method)) listeners.set(method, []);
    listeners.get(method).push(cb);
  };
  try {
    return await fn({ send, on });
  } finally {
    try { ws.close(); } catch (_) {}
    try { await fetch(`${baseHttp}/json/close/${target.id}`); } catch (_) {}
  }
}

function walkFiles(dir, out = []) {
  if (!dir || !fs.existsSync(dir)) return out;
  for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, ent.name);
    if (ent.isDirectory()) walkFiles(full, out);
    else out.push(full);
  }
  return out;
}

function collectReferenceCorpus(assetsRoot, srcRoot) {
  const texts = [];
  const exts = new Set(['.json', '.html', '.htm', '.js', '.mjs', '.css', '.kt', '.java', '.xml']);
  for (const root of [assetsRoot, srcRoot].filter(Boolean)) {
    for (const f of walkFiles(root)) {
      if (exts.has(path.extname(f).toLowerCase())) {
        try {
          texts.push(fs.readFileSync(f, 'utf8'));
        } catch (_) {}
      }
    }
  }
  return texts.join('\n');
}

/**
 * 静态美术资产库像素体检 + 生成透明底 Contact Sheet 拼图
 */
async function auditAssetLibrary({ baseHttp, serverUrl, assetsRoot, srcRoot, outDir, filterPrefix }) {
  const allFiles = walkFiles(assetsRoot)
    .filter((f) => IMG_EXTS.has(path.extname(f).toLowerCase()))
    .map((f) => ({
      absPath: f,
      relPath: path.relative(assetsRoot, f).replace(/\\/g, '/'),
      sizeBytes: fs.statSync(f).size,
      ext: path.extname(f).toLowerCase(),
    }))
    .filter((item) => !filterPrefix || item.relPath.includes(filterPrefix));

  const corpus = collectReferenceCorpus(assetsRoot, srcRoot);
  for (const item of allFiles) {
    const baseName = path.basename(item.relPath);
    item.referenced = corpus.includes(item.relPath) || corpus.includes(baseName);
  }

  if (allFiles.length === 0) {
    return { assets: [], issues: [], contactSheetPath: null };
  }

  const pixelInfoList = await withCdpPage(baseHttp, async ({ send, on }) => {
    await send('Page.enable');
    await send('Runtime.enable');
    const loaded = new Promise((res) => {
      const t = setTimeout(res, 4000);
      on('Page.loadEventFired', () => { clearTimeout(t); res(); });
    });
    await send('Page.navigate', { url: `${serverUrl}/_dev/index.html` });
    await loaded;

    const payload = JSON.stringify(
      allFiles.map((it) => ({
        relPath: it.relPath,
        url: `${serverUrl}/${it.relPath}`,
        sizeBytes: it.sizeBytes,
        ext: it.ext,
        referenced: it.referenced,
      }))
    );

    const expr = `(async () => {
      const items = ${payload};
      const results = [];
      const loadedImgs = [];

      for (const it of items) {
        const rec = {
          relPath: it.relPath,
          sizeKB: Math.round((it.sizeBytes / 1024) * 10) / 10,
          referenced: it.referenced,
          width: 0,
          height: 0,
          hasTransparency: false,
          fakeOpaqueBg: false,
          whiteHaloRatio: 0,
          loadError: false,
        };
        try {
          const img = new Image();
          img.crossOrigin = 'anonymous';
          await new Promise((res, rej) => {
            img.onload = res;
            img.onerror = rej;
            img.src = it.url;
          });
          rec.width = img.naturalWidth || 0;
          rec.height = img.naturalHeight || 0;
          loadedImgs.push({ it, rec, img });

          const sw = Math.min(256, Math.max(1, rec.width));
          const sh = Math.min(256, Math.max(1, rec.height));
          const c = document.createElement('canvas');
          c.width = sw; c.height = sh;
          const ctx = c.getContext('2d', { willReadFrequently: true });
          ctx.drawImage(img, 0, 0, sw, sh);
          const data = ctx.getImageData(0, 0, sw, sh).data;

          let transparentCount = 0;
          let semiCount = 0;
          let brightHaloCount = 0;
          for (let i = 0; i < data.length; i += 4) {
            const r = data[i], g = data[i + 1], b = data[i + 2], a = data[i + 3];
            if (a < 250) transparentCount++;
            if (a >= 18 && a <= 215) {
              semiCount++;
              const lum = 0.299 * r + 0.587 * g + 0.114 * b;
              if (lum >= 225) brightHaloCount++;
            }
          }
          rec.hasTransparency = transparentCount > 0;
          rec.whiteHaloRatio = semiCount >= 20 ? Math.round((brightHaloCount / semiCount) * 1000) / 1000 : 0;

          // 四角纯白/纯灰且无透明通道的 PNG/WebP 图标或贴纸 -> 疑似假透明白底
          const nameLower = it.relPath.toLowerCase();
          const expectsAlpha = /(piece|stamp|icon|sticker|badge|sprite|seal|token)/.test(nameLower) &&
            !/(bg|desk|board|paper|cork|wood|table|wall|cover|case_|suspect_)/.test(nameLower);
          if (expectsAlpha && !rec.hasTransparency && it.ext !== '.jpg' && it.ext !== '.jpeg') {
            const corners = [0, (sw - 1) * 4, ((sh - 1) * sw) * 4, ((sh - 1) * sw + (sw - 1)) * 4];
            const nearWhite = corners.every((idx) => {
              const r = data[idx], g = data[idx + 1], b = data[idx + 2], a = data[idx + 3];
              return a > 245 && r > 235 && g > 235 && b > 235;
            });
            if (nearWhite) rec.fakeOpaqueBg = true;
          }
        } catch (_) {
          rec.loadError = true;
        }
        results.push(rec);
      }

      // 拼出透明棋盘格底的美术资产 Contact Sheet
      let sheetDataUrl = null;
      if (loadedImgs.length > 0 && loadedImgs.length <= 120) {
        const cols = Math.min(6, loadedImgs.length);
        const rows = Math.ceil(loadedImgs.length / cols);
        const cellW = 190, cellH = 196;
        const sc = document.createElement('canvas');
        sc.width = cols * cellW;
        sc.height = rows * cellH;
        const sctx = sc.getContext('2d');
        sctx.fillStyle = '#181a1f';
        sctx.fillRect(0, 0, sc.width, sc.height);

        loadedImgs.forEach(({ rec, img }, idx) => {
          const cx = (idx % cols) * cellW;
          const cy = Math.floor(idx / cols) * cellH;
          const pad = 10, box = 140;
          const bx = cx + (cellW - box) / 2;
          const by = cy + pad;
          // 棋盘格透明底
          const sq = 10;
          for (let y = 0; y < box; y += sq) {
            for (let x = 0; x < box; x += sq) {
              sctx.fillStyle = ((x / sq + y / sq) % 2 === 0) ? '#2c3038' : '#3a404a';
              sctx.fillRect(bx + x, by + y, sq, sq);
            }
          }
          const scale = Math.min(box / Math.max(1, rec.width), box / Math.max(1, rec.height));
          const dw = rec.width * scale;
          const dh = rec.height * scale;
          sctx.drawImage(img, bx + (box - dw) / 2, by + (box - dh) / 2, dw, dh);
          sctx.strokeStyle = rec.fakeOpaqueBg ? '#ff5252' : (!rec.referenced ? '#ffb74d' : '#4a5260');
          sctx.lineWidth = 2;
          sctx.strokeRect(bx, by, box, box);

          sctx.fillStyle = '#e5e9f0';
          sctx.font = 'bold 11px system-ui, sans-serif';
          const shortName = rec.relPath.split('/').slice(-2).join('/');
          sctx.fillText(shortName.slice(0, 24), cx + 10, by + box + 16);
          sctx.fillStyle = rec.referenced ? '#9aa5b4' : '#ffb74d';
          sctx.font = '10px monospace';
          const tag = rec.fakeOpaqueBg ? ' [白底!]' : (!rec.referenced ? ' [未引用]' : '');
          sctx.fillText(rec.width + 'x' + rec.height + ' · ' + rec.sizeKB + 'KB' + tag, cx + 10, by + box + 32);
        });
        sheetDataUrl = sc.toDataURL('image/png');
      }
      return { results, sheetDataUrl };
    })()`;

    const evalRes = await send('Runtime.evaluate', {
      expression: expr,
      awaitPromise: true,
      returnByValue: true,
    });
    return evalRes.result?.value || { results: [], sheetDataUrl: null };
  });

  let contactSheetPath = null;
  if (pixelInfoList.sheetDataUrl) {
    contactSheetPath = path.join(outDir, 'asset-contact-sheet.png');
    const b64 = pixelInfoList.sheetDataUrl.replace(/^data:image\/png;base64,/, '');
    fs.writeFileSync(contactSheetPath, Buffer.from(b64, 'base64'));
  }

  const issues = [];
  for (const a of pixelInfoList.results) {
    if (a.loadError) issues.push({ severity: 'error', asset: a.relPath, detail: '图片解码失败' });
    if (a.fakeOpaqueBg) issues.push({ severity: 'error', asset: a.relPath, detail: '疑似假透明白底（四角纯白不透明）' });
    if (a.whiteHaloRatio > 0.55) {
      issues.push({ severity: 'warn', asset: a.relPath, detail: `半透明边缘高亮白晕占比 ${Math.round(a.whiteHaloRatio * 100)}%，疑似抠图白边` });
    }
    if (!a.referenced) issues.push({ severity: 'warn', asset: a.relPath, detail: `孤立未引用死资产 (${a.sizeKB}KB)` });
    if (a.sizeKB > 320) issues.push({ severity: 'warn', asset: a.relPath, detail: `单图体积偏大 (${a.sizeKB}KB, ${a.width}x${a.height})` });
    if (a.width > 1600 || a.height > 1600) {
      issues.push({ severity: 'warn', asset: a.relPath, detail: `分辨率过大 (${a.width}x${a.height})，可适当压缩省包体` });
    }
  }
  return { assets: pixelInfoList.results, issues, contactSheetPath };
}

/**
 * 注入页面内执行的视觉采集表达式（结合真实截图像素计算 WCAG 对比度与材质纹理熵）
 */
function buildVisualInspectExpr(screenshotBase64, dpr) {
  return `(async () => {
    const vw = window.innerWidth, vh = window.innerHeight;
    const dpr = ${dpr};

    // 1. 加载真实截图像素，用于精确测量背景色与材质纹理熵
    const shotImg = new Image();
    await new Promise((res, rej) => {
      shotImg.onload = res; shotImg.onerror = rej;
      shotImg.src = 'data:image/png;base64,${screenshotBase64}';
    });
    const sc = document.createElement('canvas');
    sc.width = shotImg.width; sc.height = shotImg.height;
    const sctx = sc.getContext('2d', { willReadFrequently: true });
    sctx.drawImage(shotImg, 0, 0);
    const fullPixels = sctx.getImageData(0, 0, sc.width, sc.height);

    function getPx(x, y) {
      const ix = Math.max(0, Math.min(sc.width - 1, Math.round(x)));
      const iy = Math.max(0, Math.min(sc.height - 1, Math.round(y)));
      const off = (iy * sc.width + ix) * 4;
      return [fullPixels.data[off], fullPixels.data[off + 1], fullPixels.data[off + 2]];
    }

    function parseCssColor(str) {
      const m = str && str.match(/rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)(?:,\\s*([\\d.]+))?\\)/);
      if (!m) return null;
      return [Number(m[1]), Number(m[2]), Number(m[3]), m[4] === undefined ? 1 : Number(m[4])];
    }

    function relLum(r, g, b) {
      const f = (v) => {
        const s = v / 255;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
      };
      return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
    }

    function contrastRatio(c1, c2) {
      const l1 = relLum(c1[0], c1[1], c1[2]);
      const l2 = relLum(c2[0], c2[1], c2[2]);
      return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }

    function isVisible(el) {
      const st = getComputedStyle(el);
      if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) < 0.05) return false;
      const r = el.getBoundingClientRect();
      return r.width > 1 && r.height > 1 && r.right > 0 && r.bottom > 0 && r.left < vw && r.top < vh;
    }

    function descEl(el) {
      const tag = el.tagName.toLowerCase();
      const id = el.id ? '#' + el.id : '';
      const cls = typeof el.className === 'string' && el.className.trim()
        ? '.' + el.className.trim().split(/\\s+/).slice(0, 2).join('.')
        : '';
      return tag + id + cls;
    }

    // ---- 维度 A: 真实像素 WCAG 对比度采样 ----
    const lowContrastItems = [];
    let checkedTextCount = 0;
    const textEls = Array.from(document.querySelectorAll('*')).filter((el) => {
      if (!isVisible(el)) return false;
      const directText = Array.from(el.childNodes)
        .filter((n) => n.nodeType === Node.TEXT_NODE)
        .map((n) => n.textContent.trim())
        .join('');
      return directText.length > 0;
    });

    for (const el of textEls) {
      const st = getComputedStyle(el);
      const fg = parseCssColor(st.color);
      if (!fg) continue;
      const r = el.getBoundingClientRect();
      const text = (el.innerText || '').trim().replace(/\\s+/g, ' ').slice(0, 24);
      if (!text) continue;
      checkedTextCount++;

      // 在元素内部四周边缘（离边 2px）采样背景色，取中位数避开文字笔画本身
      const samples = [];
      const pad = 2;
      const xs = [r.left + pad, r.left + r.width * 0.25, r.left + r.width * 0.5, r.left + r.width * 0.75, r.right - pad];
      const ys = [r.top + pad, r.bottom - pad];
      for (const x of xs) {
        for (const y of ys) samples.push(getPx(x * dpr, y * dpr));
      }
      // 去掉最接近 fg 的极值样本，取剩余平均背景
      samples.sort((a, b) => {
        const da = Math.abs(a[0] - fg[0]) + Math.abs(a[1] - fg[1]) + Math.abs(a[2] - fg[2]);
        const db = Math.abs(b[0] - fg[0]) + Math.abs(b[1] - fg[1]) + Math.abs(b[2] - fg[2]);
        return db - da;
      });
      const bgSlice = samples.slice(0, Math.max(3, Math.floor(samples.length * 0.6)));
      const avgBg = [0, 1, 2].map((k) => Math.round(bgSlice.reduce((s, p) => s + p[k], 0) / bgSlice.length));
      const ratio = Math.round(contrastRatio(fg, avgBg) * 100) / 100;
      const fontSize = parseFloat(st.fontSize) || 14;
      const bold = parseInt(st.fontWeight, 10) >= 700;
      const threshold = (fontSize >= 18 || (bold && fontSize >= 14)) ? 3.0 : 4.5;
      if (ratio < threshold) {
        lowContrastItems.push({ el: descEl(el), text, ratio, threshold, fontSize: Math.round(fontSize) });
      }
    }

    // ---- 维度 B: 反“AI 味”模板指纹 ----
    // 排除纯几何箭头/方向符 (◀▶▲▼←→↑↓↩)，仅统计真正的彩色图形 Emoji
    const emojiRegex = /[\\p{Extended_Pictographic}]/gu;
    const monoSymbolRe = /^[\\u2190-\\u21FF\\u25A0-\\u25FF\\u2700-\\u27BF]$/;
    let backdropBlurCount = 0;
    let neonGlowCount = 0;
    let emojiHits = [];
    let darkThinBorderCards = 0;
    let totalStyledBoxes = 0;

    for (const el of document.querySelectorAll('*')) {
      if (!isVisible(el)) continue;
      const st = getComputedStyle(el);
      if ((st.backdropFilter && st.backdropFilter !== 'none') || (st.webkitBackdropFilter && st.webkitBackdropFilter !== 'none')) {
        backdropBlurCount++;
      }
      if (st.boxShadow && st.boxShadow !== 'none') {
        // 识别零偏移大模糊发光（霓虹光晕）
        if (/0px\\s+0px\\s+(?:[89]|\\d{2,})px/.test(st.boxShadow) && !/rgba\\(0,\\s*0,\\s*0/.test(st.boxShadow)) {
          neonGlowCount++;
        }
      }
      const bg = parseCssColor(st.backgroundColor);
      const bw = parseFloat(st.borderTopWidth) || 0;
      if (bg && bg[3] > 0.1 && bw > 0 && parseFloat(st.borderTopLeftRadius) >= 6) {
        totalStyledBoxes++;
        const bgLum = relLum(bg[0], bg[1], bg[2]);
        const bc = parseCssColor(st.borderTopColor);
        if (bgLum < 0.08 && bc) {
          const bSat = Math.max(bc[0], bc[1], bc[2]) - Math.min(bc[0], bc[1], bc[2]);
          if (bw <= 2 && bSat >= 40) darkThinBorderCards++;
        }
      }
      const directText = Array.from(el.childNodes)
        .filter((n) => n.nodeType === Node.TEXT_NODE)
        .map((n) => n.textContent)
        .join('');
      const ems = (directText.match(emojiRegex) || []).filter((ch) => !monoSymbolRe.test(ch));
      if (ems.length > 0) {
        emojiHits.push({ el: descEl(el), emojis: ems.join(''), text: directText.trim().slice(0, 20) });
      }
    }

    // ---- 维度 C: 几何秩序（同心圆角 + 主框对称度 + 溢出）----
    const radiusMismatches = [];
    const asymFrames = [];
    for (const el of document.querySelectorAll('*')) {
      if (!isVisible(el)) continue;
      const st = getComputedStyle(el);
      const outR = parseFloat(st.borderTopLeftRadius) || 0;
      if (outR < 4) continue;
      const pr = el.getBoundingClientRect();
      // 找直接子元素中占主体面积的容器（如 canvas / frame / screen）
      for (const ch of el.children) {
        if (!isVisible(ch)) continue;
        const cr = ch.getBoundingClientRect();
        if (cr.width < pr.width * 0.7 || cr.height < pr.height * 0.6) continue;
        const cst = getComputedStyle(ch);
        const inR = parseFloat(cst.borderTopLeftRadius) || 0;
        const bL = parseFloat(st.borderLeftWidth) || 0;
        const bR = parseFloat(st.borderRightWidth) || 0;
        const bT = parseFloat(st.borderTopWidth) || 0;
        const bB = parseFloat(st.borderBottomWidth) || 0;
        const padL = cr.left - (pr.left + bL);
        const padR = (pr.right - bR) - cr.right;
        const padT = cr.top - (pr.top + bT);
        const padB = (pr.bottom - bB) - cr.bottom;
        const minPad = Math.max(0, Math.min(padL, padR, padT, padB));
        const expectedInR = Math.max(0, outR - minPad);
        if (inR > 0 && Math.abs(expectedInR - inR) > 6 && minPad >= 4) {
          radiusMismatches.push({
            parent: descEl(el), child: descEl(ch),
            outR: Math.round(outR), pad: Math.round(minPad), inR: Math.round(inR), expected: Math.round(expectedInR),
          });
        }
        // 主画布/棋盘框对称性检查（仅针对仅含单视觉主体的包装框）
        if (ch.tagName === 'CANVAS' || ch.tagName === 'SVG' || /screen|board|frame/i.test(ch.className || '')) {
          const diffLR = Math.abs(padL - padR);
          const diffTB = Math.abs(padT - padB);
          if (diffLR > 4 || diffTB > 6) {
            asymFrames.push({
              parent: descEl(el), child: descEl(ch),
              pads: [Math.round(padT), Math.round(padR), Math.round(padB), Math.round(padL)],
            });
          }
        }
      }
    }

    const sw = Math.max(document.documentElement.scrollWidth, document.body ? document.body.scrollWidth : 0);
    const sh = Math.max(document.documentElement.scrollHeight, document.body ? document.body.scrollHeight : 0);
    const overflowX = sw > vw + 3;
    const overflowY = sh > vh + 12;

    // ---- 维度 D: 材质真实感与画面微纹理熵 ----
    // 统计页面是否使用真实外部图像资源（img / backgroundImage url）
    let imgElements = [];
    let cssBgImageCount = 0;
    for (const img of document.querySelectorAll('img')) {
      if (!isVisible(img)) continue;
      const r = img.getBoundingClientRect();
      const nw = img.naturalWidth || 0, nh = img.naturalHeight || 0;
      const upscale = nw > 0 ? Math.max((r.width * dpr) / nw, (r.height * dpr) / nh) : 0;
      const downscale = nw > 0 ? Math.min(nw / Math.max(1, r.width * dpr), nh / Math.max(1, r.height * dpr)) : 0;
      const natRatio = nh > 0 ? nw / nh : 1;
      const renRatio = r.height > 0 ? r.width / r.height : 1;
      const objFit = getComputedStyle(img).objectFit;
      const stretchErr = (objFit === 'cover' || objFit === 'contain') ? 0 : Math.abs(natRatio - renRatio) / Math.max(0.01, natRatio);
      imgElements.push({
        src: (img.getAttribute('src') || '').slice(0, 60),
        natural: nw + 'x' + nh,
        rendered: Math.round(r.width) + 'x' + Math.round(r.height),
        upscale: Math.round(upscale * 100) / 100,
        downscale: Math.round(downscale * 100) / 100,
        stretchErr: Math.round(stretchErr * 100) / 100,
        broken: !img.complete || nw === 0,
      });
    }
    for (const el of document.querySelectorAll('*')) {
      if (!isVisible(el)) continue;
      const bgImg = getComputedStyle(el).backgroundImage;
      if (bgImg && /url\\(/.test(bgImg) && !/data:image\\/svg/.test(bgImg)) {
        cssBgImageCount++;
      }
    }

    // 采样整张截图 + 主 Canvas 区域的像素微纹理度与明度分布
    const step = 3;
    let flatSampleCount = 0;
    let microTexturedCount = 0;
    let totalSamples = 0;
    const lums = [];
    const hueBins = new Array(12).fill(0);

    // 找出主视觉区（优先 canvas 或 svg，否则取全屏中部）
    const mainVisual = document.querySelector('canvas, svg');
    const mvRect = mainVisual ? mainVisual.getBoundingClientRect() : { left: 0, top: vh * 0.15, width: vw, height: vh * 0.65 };
    const x0 = Math.max(2, Math.floor(mvRect.left * dpr));
    const y0 = Math.max(2, Math.floor(mvRect.top * dpr));
    const x1 = Math.min(sc.width - 3, Math.ceil((mvRect.left + mvRect.width) * dpr));
    const y1 = Math.min(sc.height - 3, Math.ceil((mvRect.top + mvRect.height) * dpr));

    for (let y = y0; y < y1; y += step) {
      for (let x = x0; x < x1; x += step) {
        const p = getPx(x, y);
        const pr = getPx(x + 2, y);
        const pd = getPx(x, y + 2);
        const diff = (Math.abs(p[0] - pr[0]) + Math.abs(p[1] - pr[1]) + Math.abs(p[2] - pr[2]) +
          Math.abs(p[0] - pd[0]) + Math.abs(p[1] - pd[1]) + Math.abs(p[2] - pd[2])) / 6;
        totalSamples++;
        if (diff < 2.2) flatSampleCount++;
        else if (diff >= 2.2 && diff <= 26) microTexturedCount++;
        const lum = 0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2];
        lums.push(lum);

        const maxc = Math.max(p[0], p[1], p[2]);
        const minc = Math.min(p[0], p[1], p[2]);
        const sat = maxc === 0 ? 0 : (maxc - minc) / maxc;
        if (sat > 0.22 && maxc > 35) {
          let h = 0;
          const d = maxc - minc;
          if (maxc === p[0]) h = ((p[1] - p[2]) / d + (p[1] < p[2] ? 6 : 0)) * 60;
          else if (maxc === p[1]) h = ((p[2] - p[0]) / d + 2) * 60;
          else h = ((p[0] - p[1]) / d + 4) * 60;
          hueBins[Math.floor(h / 30) % 12]++;
        }
      }
    }

    lums.sort((a, b) => a - b);
    const p05 = lums.length ? lums[Math.floor(lums.length * 0.05)] : 0;
    const p95 = lums.length ? lums[Math.floor(lums.length * 0.95)] : 0;
    const flatRatio = totalSamples ? Math.round((flatSampleCount / totalSamples) * 1000) / 1000 : 1;
    const microTextureRatio = totalSamples ? Math.round((microTexturedCount / totalSamples) * 1000) / 1000 : 0;
    const activeHueBins = hueBins.filter((c) => c > totalSamples * 0.015).length;

    return {
      vw, vh, sw, sh, overflowX, overflowY,
      checkedTextCount, lowContrastItems: lowContrastItems.slice(0, 8),
      backdropBlurCount, neonGlowCount, emojiHits: emojiHits.slice(0, 12),
      darkThinBorderCards, totalStyledBoxes,
      radiusMismatches: radiusMismatches.slice(0, 6),
      asymFrames: asymFrames.slice(0, 6),
      imgElements, cssBgImageCount,
      hasExternalArt: imgElements.length > 0 || cssBgImageCount > 0,
      flatRatio, microTextureRatio,
      lumDynamicRange: Math.round(p95 - p05),
      activeHueBins,
      canvasCount: document.querySelectorAll('canvas').length,
      svgCount: document.querySelectorAll('svg').length,
    };
  })()`;
}

/**
 * 按 design.md 严格计算 100 分制美术与视觉品质评分
 */
function scorePageMetrics(metricsList, failedRequests) {
  // 取多视口中的最严项 + 平均项综合评估
  const phone = metricsList[0];
  const findings = [];

  // 1. 可读性与对比度 (25 分)
  let scoreContrast = 25;
  const allLowContrast = metricsList.flatMap((m) => m.lowContrastItems.map((it) => ({ vp: m.vpLabel, ...it })));
  if (allLowContrast.length > 0) {
    const worst = Math.min(...allLowContrast.map((x) => x.ratio));
    const penalty = Math.min(18, allLowContrast.length * 3 + (worst < 2.5 ? 5 : 0));
    scoreContrast -= penalty;
    findings.push({
      dim: '可读性与对比度',
      severity: worst < 3.0 ? 'error' : 'warn',
      penalty,
      detail: `发现 ${allLowContrast.length} 处低对比度文字（最低 ${worst}:1，例如「${allLowContrast[0].text}」${allLowContrast[0].el}）`,
    });
  }

  // 2. 去模板化 / 反“AI 味” (25 分)
  let scoreAntiAi = 25;
  const totalBlur = Math.max(...metricsList.map((m) => m.backdropBlurCount));
  const totalGlow = Math.max(...metricsList.map((m) => m.neonGlowCount));
  const totalEmojiHits = Math.max(...metricsList.map((m) => m.emojiHits.length));
  const totalEmojiChars = Math.max(
    ...metricsList.map((m) => m.emojiHits.reduce((s, h) => s + Array.from(h.emojis).length, 0))
  );
  const darkCards = Math.max(...metricsList.map((m) => m.darkThinBorderCards));

  if (totalBlur > 0) {
    const p = Math.min(10, totalBlur * 4);
    scoreAntiAi -= p;
    findings.push({ dim: '去模板化(反AI味)', severity: 'warn', penalty: p, detail: `使用了 ${totalBlur} 处 backdrop-filter 毛玻璃` });
  }
  if (totalGlow > 0) {
    const p = Math.min(8, totalGlow * 3);
    scoreAntiAi -= p;
    findings.push({ dim: '去模板化(反AI味)', severity: 'warn', penalty: p, detail: `存在 ${totalGlow} 处霓虹发光阴影` });
  }
  if (totalEmojiChars > 0) {
    const p = Math.min(9, totalEmojiChars * 2);
    scoreAntiAi -= p;
    const sample = phone.emojiHits.slice(0, 4).map((h) => `${h.emojis}(${h.el})`).join('、');
    findings.push({
      dim: '去模板化(反AI味)',
      severity: 'warn',
      penalty: p,
      detail: `界面标签/说明堆砌了 ${totalEmojiChars} 枚彩色 Emoji（违反 design.md 克制规范）：${sample}`,
    });
  }
  if (darkCards >= 3 && !phone.hasExternalArt) {
    const p = Math.min(8, darkCards * 2);
    scoreAntiAi -= p;
    findings.push({
      dim: '去模板化(反AI味)',
      severity: 'warn',
      penalty: p,
      detail: `检测到 ${darkCards} 个暗底 + 细彩边通用卡片容器且无实物贴图，偏模板化“AI 味”`,
    });
  }

  // 3. 几何秩序与同心圆角 (20 分)
  let scoreGeometry = 20;
  const anyOverflowX = metricsList.some((m) => m.overflowX);
  const anyOverflowY = metricsList.some((m) => m.overflowY);
  const radiusIssues = metricsList.flatMap((m) => m.radiusMismatches);
  const asymIssues = metricsList.flatMap((m) => m.asymFrames);
  if (anyOverflowX) {
    scoreGeometry -= 10;
    findings.push({ dim: '几何秩序', severity: 'error', penalty: 10, detail: '存在横向溢屏 (scrollWidth > innerWidth)' });
  }
  if (anyOverflowY) {
    scoreGeometry -= 5;
    findings.push({ dim: '几何秩序', severity: 'warn', penalty: 5, detail: '存在纵向溢出截断' });
  }
  if (radiusIssues.length > 0) {
    const p = Math.min(6, radiusIssues.length * 3);
    scoreGeometry -= p;
    const r0 = radiusIssues[0];
    findings.push({
      dim: '几何秩序',
      severity: 'warn',
      penalty: p,
      detail: `同心圆角未对齐：${r0.parent} (R=${r0.outR}, pad=${r0.pad}) -> ${r0.child} 实测 R=${r0.inR}（建议≈${r0.expected}）`,
    });
  }
  if (asymIssues.length > 0) {
    const p = Math.min(6, asymIssues.length * 3);
    scoreGeometry -= p;
    const a0 = asymIssues[0];
    findings.push({
      dim: '几何秩序',
      severity: 'warn',
      penalty: p,
      detail: `主舞台外框留白不对称：${a0.parent} -> ${a0.child} 四边边距 [上,右,下,左]=${JSON.stringify(a0.pads)}`,
    });
  }

  // 4. 材质真实感与画面层次 (15 分)
  let scoreMaterial = 15;
  const avgFlat = metricsList.reduce((s, m) => s + m.flatRatio, 0) / metricsList.length;
  const avgMicro = metricsList.reduce((s, m) => s + m.microTextureRatio, 0) / metricsList.length;
  const minDyn = Math.min(...metricsList.map((m) => m.lumDynamicRange));
  const maxHues = Math.max(...metricsList.map((m) => m.activeHueBins));

  if (!phone.hasExternalArt) {
    // 纯代码绘制，按微纹理丰富度判断是否“平涂原型感”
    if (avgFlat > 0.72 || avgMicro < 0.08) {
      const p = 9;
      scoreMaterial -= p;
      findings.push({
        dim: '材质真实感与层次',
        severity: 'warn',
        penalty: p,
        detail: `主舞台无任何外部纹理贴图，且平涂纯色像素占比高达 ${Math.round(avgFlat * 100)}%（微纹理占比仅 ${Math.round(avgMicro * 100)}%），缺乏石材/木质/器物真实质感，明显偏代码原型`,
      });
    } else if (avgFlat > 0.55) {
      const p = 5;
      scoreMaterial -= p;
      findings.push({
        dim: '材质真实感与层次',
        severity: 'warn',
        penalty: p,
        detail: `纯代码绘制且平涂区域占比 ${Math.round(avgFlat * 100)}%，表面肌理感偏薄`,
      });
    }
  }
  if (minDyn < 70) {
    const p = 3;
    scoreMaterial -= p;
    findings.push({ dim: '材质真实感与层次', severity: 'warn', penalty: p, detail: `主视觉区明度动态范围偏窄 (${minDyn}/255)，画面偏灰平` });
  }
  if (maxHues >= 7) {
    const p = 2;
    scoreMaterial -= p;
    findings.push({ dim: '材质真实感与层次', severity: 'warn', penalty: p, detail: `主视觉区同时出现 ${maxHues} 个活跃色相桶，色板偏杂` });
  }

  // 5. 资产渲染健康度 (15 分)
  let scoreAsset = 15;
  if (failedRequests.length > 0) {
    const p = Math.min(10, failedRequests.length * 5);
    scoreAsset -= p;
    findings.push({ dim: '资产渲染健康', severity: 'error', penalty: p, detail: `存在 ${failedRequests.length} 个资源加载失败` });
  }
  const allImgs = metricsList.flatMap((m) => m.imgElements);
  const brokenImgs = allImgs.filter((i) => i.broken);
  const blurryImgs = allImgs.filter((i) => i.upscale > 1.6);
  const stretchedImgs = allImgs.filter((i) => i.stretchErr > 0.12);
  if (brokenImgs.length > 0) {
    scoreAsset -= 8;
    findings.push({ dim: '资产渲染健康', severity: 'error', penalty: 8, detail: `${brokenImgs.length} 张图片断裂无法渲染` });
  }
  if (blurryImgs.length > 0) {
    const p = Math.min(6, blurryImgs.length * 3);
    scoreAsset -= p;
    findings.push({ dim: '资产渲染健康', severity: 'warn', penalty: p, detail: `图片低清放大模糊：${blurryImgs[0].src} (${blurryImgs[0].upscale}x)` });
  }
  if (stretchedImgs.length > 0) {
    const p = Math.min(6, stretchedImgs.length * 3);
    scoreAsset -= p;
    findings.push({ dim: '资产渲染健康', severity: 'warn', penalty: p, detail: `图片非等比拉伸畸变：${stretchedImgs[0].src}` });
  }
  if (!phone.hasExternalArt) {
    const p = 7;
    scoreAsset -= p;
    findings.push({
      dim: '资产渲染健康',
      severity: 'warn',
      penalty: p,
      detail: '页面外部美术资源数为 0（0 张 WebP/PNG 贴图、0 处材质底图），全靠基础 CSS 与 Canvas 简笔画撑场',
    });
  }

  const dims = {
    contrast: Math.max(0, scoreContrast),
    antiAi: Math.max(0, scoreAntiAi),
    geometry: Math.max(0, scoreGeometry),
    material: Math.max(0, scoreMaterial),
    asset: Math.max(0, scoreAsset),
  };
  const total = dims.contrast + dims.antiAi + dims.geometry + dims.material + dims.asset;
  const grade =
    total >= 90 ? 'S (精品级)' :
    total >= 80 ? 'A (良好)' :
    total >= 68 ? 'B (可用但偏素/有瑕疵)' :
    total >= 55 ? 'C (原型感重，建议重做美术)' : 'D (不合格，急需整改)';

  return { total, grade, dims, findings, avgFlat: Math.round(avgFlat * 100), avgMicro: Math.round(avgMicro * 100) };
}

function parseCliArgs(argv) {
  const args = {};
  for (let i = 2; i < argv.length; i++) {
    const k = argv[i];
    if (k.startsWith('--')) {
      const name = k.slice(2);
      const next = argv[i + 1];
      if (!next || next.startsWith('--')) args[name] = true;
      else { args[name] = next; i++; }
    }
  }
  return args;
}

async function main() {
  const args = parseCliArgs(process.argv);
  if (!args.assets) {
    console.error('用法: node art-audit.mjs --assets <插件资产目录> [--src <源码目录>] [--fixtures <fixture目录>] [--only <a,b>] [--out <输出目录>] [--skip-library]');
    process.exit(2);
  }
  const assetsRoot = path.resolve(args.assets);
  const srcRoot = args.src ? path.resolve(args.src) : path.resolve(assetsRoot, '../../../..');
  const fixturesDir = args.fixtures ? path.resolve(args.fixtures) : null;
  const outDir = path.resolve(args.out || path.join(process.cwd(), 'art-audit-report'));
  const shotsDir = path.join(outDir, 'screenshots');
  fs.mkdirSync(shotsDir, { recursive: true });

  const onlyFilter = args.only ? new Set(String(args.only).split(',').map((s) => s.trim()).filter(Boolean)) : null;
  let entries = discoverWebEntries(assetsRoot);
  if (onlyFilter) entries = entries.filter((e) => onlyFilter.has(e.name));
  if (entries.length === 0) throw new Error('未找到匹配的 WebStage 页面');

  const server = createWebStageServer({ assetsRoot, fixturesDir, mode: 'preview', port: 0, watch: false });
  const { url: serverUrl } = await server.start();
  const browser = await launchBrowser();

  try {
    // 1. 静态美术资产库体检（支持 --skip-library 跳过全库扫描）
    const libAudit = args['skip-library']
      ? { assets: [], issues: [], contactSheetPath: null }
      : await auditAssetLibrary({ baseHttp: browser.baseHttp, serverUrl, assetsRoot, srcRoot, outDir });

    // 2. 逐页多视口美术品质审计
    const pageReports = [];
    for (const entry of entries) {
      const vpMetrics = [];
      const failedReqs = [];
      const shotPaths = {};

      for (const vp of VIEWPORTS) {
        const res = await withCdpPage(browser.baseHttp, async ({ send, on }) => {
          await send('Page.enable');
          await send('Runtime.enable');
          await send('Network.enable');
          await send('Emulation.setDeviceMetricsOverride', {
            width: vp.width, height: vp.height, deviceScaleFactor: vp.dpr, mobile: vp.mobile,
          });
          on('Network.loadingFailed', (p) => {
            if (!p.canceled && p.type !== 'EventSource') failedReqs.push(p.errorText || 'load_failed');
          });
          on('Network.responseReceived', (p) => {
            if (p.response && p.response.status >= 400 && !p.response.url.endsWith('/favicon.ico')) {
              failedReqs.push(`HTTP ${p.response.status}: ${p.response.url}`);
            }
          });
          const loaded = new Promise((r) => {
            const t = setTimeout(r, 5000);
            on('Page.loadEventFired', () => { clearTimeout(t); r(); });
          });
          const fixtureQuery = fixturesDir ? `&fixture=${encodeURIComponent(entry.name)}` : '';
          await send('Page.navigate', { url: `${serverUrl}/${entry.path}?audit=1${fixtureQuery}` });
          await loaded;
          await sleep(550);

          const shot = await send('Page.captureScreenshot', { format: 'png' });
          const shotPath = path.join(shotsDir, `${entry.name}_${vp.id}.png`);
          fs.writeFileSync(shotPath, Buffer.from(shot.data, 'base64'));

          const inspect = await send('Runtime.evaluate', {
            expression: buildVisualInspectExpr(shot.data, vp.dpr),
            awaitPromise: true,
            returnByValue: true,
          });
          return { metrics: inspect.result?.value || {}, shotPath };
        });

        vpMetrics.push({ vpId: vp.id, vpLabel: vp.label, ...res.metrics });
        shotPaths[vp.id] = res.shotPath;
      }

      const scored = scorePageMetrics(vpMetrics, failedReqs);
      pageReports.push({ page: entry.name, scored, vpMetrics, shotPaths, failedReqs });
      console.log(
        `[ART ${String(scored.total).padStart(3)}/100 | ${scored.grade}] ${entry.name.padEnd(16)} ` +
          `对比度=${scored.dims.contrast}/25 反AI=${scored.dims.antiAi}/25 几何=${scored.dims.geometry}/20 材质=${scored.dims.material}/15 资产=${scored.dims.asset}/15`
      );
      for (const f of scored.findings) {
        console.log(`    - [${f.dim} -${f.penalty}] ${f.detail}`);
      }
    }

    // 3. 写出 Markdown & JSON 报告
    const md = [
      `# 第 6 层美术资源与视觉品质审计报告`,
      ``,
      `- 审计时间: ${new Date().toLocaleString('zh-CN')}`,
      `- 目标资产根目录: \`${assetsRoot}\``,
      libAudit.assets.length > 0
        ? `- 静态美术资产库: 共 **${libAudit.assets.length}** 张图片，异常项 **${libAudit.issues.length}** 条`
        : `- 静态美术资产库: 已跳过或无静态图片`,
      ``,
      `## 页面量化评分汇总`,
      ``,
      `| 页面 | 总分 | 评级 | 对比度(25) | 反AI味(25) | 几何秩序(20) | 材质层次(15) | 资产健康(15) | 平涂率 | 微纹理率 |`,
      `| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |`,
      ...pageReports.map((r) =>
        `| ${r.page} | **${r.scored.total}** | ${r.scored.grade} | ${r.scored.dims.contrast} | ${r.scored.dims.antiAi} | ${r.scored.dims.geometry} | ${r.scored.dims.material} | ${r.scored.dims.asset} | ${r.scored.avgFlat}% | ${r.scored.avgMicro}% |`
      ),
      ``,
      `## 逐页扣分明细`,
      ``,
    ];
    for (const r of pageReports) {
      md.push(`### ${r.page} — ${r.scored.total}/100 (${r.scored.grade})`);
      if (r.scored.findings.length === 0) md.push(`- 各项硬指标满分通过！`);
      else {
        for (const f of r.scored.findings) {
          md.push(`- **[${f.dim} -${f.penalty}分]** ${f.detail}`);
        }
      }
      md.push(``);
    }
    if (libAudit.issues.length > 0) {
      md.push(`## 插件静态资产库异常 (${libAudit.issues.length})`);
      for (const is of libAudit.issues.slice(0, 40)) {
        md.push(`- \`${is.asset}\`: [${is.severity}] ${is.detail}`);
      }
      md.push(``);
    }

    fs.writeFileSync(path.join(outDir, 'art-audit-report.md'), md.join('\n'), 'utf8');
    fs.writeFileSync(path.join(outDir, 'art-audit-report.json'), JSON.stringify({ libAudit, pageReports }, null, 2), 'utf8');
    console.log(`\n报告: ${path.join(outDir, 'art-audit-report.md')}`);
    if (libAudit.contactSheetPath) console.log(`接触表: ${libAudit.contactSheetPath}`);
  } finally {
    await browser.close();
    await server.close();
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
