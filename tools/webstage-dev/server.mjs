#!/usr/bin/env node
/**
 * LifeHub WebStage 本地开发预览 & 真机热重载静态服务器（零外部依赖，Node 22+）
 *
 * 用法：
 *   node server.mjs --assets <插件资产目录> [--fixtures <fixture目录>] [--port 18421] [--mode preview|device]
 *
 * - preview 模式（默认）：向 HTML 注入 mock-lifehub.js，提供 /_dev/index.html 多视口预览壳和 SSE 自动刷新。
 * - device  模式：返回纯净原始资产（不注入 mock，供真机宿主 Debug 热重载通过 adb reverse 拉取）。
 */
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const MOCK_JS_PATH = path.join(__dirname, 'mock-lifehub.js');

const MIME_MAP = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml; charset=utf-8',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.woff2': 'font/woff2',
  '.wav': 'audio/wav',
  '.ogg': 'audio/ogg',
  '.mp3': 'audio/mpeg',
  '.m4a': 'audio/mp4',
  '.aac': 'audio/aac',
  '.flac': 'audio/flac',
  '.opus': 'audio/opus',
};

export function discoverWebEntries(assetsRoot) {
  const webRoot = path.join(assetsRoot, 'web');
  if (!fs.existsSync(webRoot)) return [];
  const entries = [];
  function walk(dir) {
    for (const item of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, item.name);
      if (item.isDirectory()) {
        walk(full);
      } else if (item.isFile() && item.name.toLowerCase().endsWith('.html')) {
        const rel = path.relative(assetsRoot, full).replace(/\\/g, '/');
        const name = path.basename(path.dirname(full));
        entries.push({ name, path: rel });
      }
    }
  }
  walk(webRoot);
  entries.sort((a, b) => a.path.localeCompare(b.path));
  return entries;
}

function rewriteLocalOrigin(text) {
  return text.replace(/https:\/\/plugin\.lifehub\.local\//gi, '/');
}

function injectMockScript(html) {
  const rewritten = rewriteLocalOrigin(html);
  const tag = '<script src="/_dev/mock-lifehub.js"></script>';
  const idx = rewritten.search(/<head[^>]*>/i);
  if (idx >= 0) {
    const end = rewritten.indexOf('>', idx) + 1;
    return rewritten.slice(0, end) + tag + rewritten.slice(end);
  }
  return tag + rewritten;
}

function safeResolve(root, reqPathname) {
  const cleaned = decodeURIComponent(reqPathname).replace(/^\/+/, '');
  const resolved = path.resolve(root, cleaned);
  const canonicalRoot = path.resolve(root);
  if (resolved !== canonicalRoot && !resolved.startsWith(canonicalRoot + path.sep)) {
    return null;
  }
  return resolved;
}

function renderWorkbenchHtml(entries, assetsRoot) {
  const pluginLabel = path.basename(path.resolve(assetsRoot));
  const options = entries
    .map((e) => `<option value="/${e.path}">${e.name} (${e.path})</option>`)
    .join('');
  return `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>LifeHub WebStage Workbench · ${pluginLabel}</title>
<style>
  *{box-sizing:border-box}
  body{margin:0;height:100vh;display:flex;flex-direction:column;background:#121110;color:#efe6d5;font:13px/1.4 system-ui,sans-serif}
  header{display:flex;align-items:center;gap:10px;padding:10px 14px;background:#1b1815;border-bottom:1px solid #312a22;flex-wrap:wrap}
  select,button{background:#2a241e;color:#f3e7ce;border:1px solid #473d31;border-radius:8px;padding:6px 10px;font:inherit;cursor:pointer}
  button.active{background:#c99940;color:#1b1409;border-color:#c99940;font-weight:700}
  main{flex:1;display:flex;align-items:center;justify-content:center;padding:16px;overflow:auto;background:radial-gradient(circle at 50% 0%,#26211c,#11100e)}
  .frame-shell{background:#000;border-radius:20px;padding:8px;box-shadow:0 20px 50px rgba(0,0,0,.6),0 0 0 1px rgba(255,255,255,.1);transition:width .2s,height .2s}
  iframe{border:0;border-radius:14px;background:#14110f;display:block;width:100%;height:100%}
  .badge{margin-left:auto;color:#a89b87;font-size:12px}
</style>
</head>
<body>
<header>
  <strong>LifeHub WebStage</strong>
  <select id="pageSel">${options}</select>
  <button data-vp="390x844" class="active">手机竖屏 390×844</button>
  <button data-vp="800x1280">平板竖屏 800×1280</button>
  <button data-vp="1280x800">平板横屏 1280×800</button>
  <button id="reloadBtn">刷新</button>
  <span class="badge" id="dimBadge">390 × 844</span>
</header>
<main>
  <div class="frame-shell" id="shell" style="width:406px;height:860px">
    <iframe id="stage"></iframe>
  </div>
</main>
<script>
  const sel = document.getElementById('pageSel');
  const stage = document.getElementById('stage');
  const shell = document.getElementById('shell');
  const badge = document.getElementById('dimBadge');
  function loadCurrent(){ if(sel.value) stage.src = sel.value + '?t=' + Date.now(); }
  sel.onchange = loadCurrent;
  document.getElementById('reloadBtn').onclick = loadCurrent;
  document.querySelectorAll('button[data-vp]').forEach(btn => {
    btn.onclick = () => {
      document.querySelectorAll('button[data-vp]').forEach(b => b.classList.remove('active'));
      btn.classList.add('active');
      const [w,h] = btn.dataset.vp.split('x').map(Number);
      shell.style.width = (w + 16) + 'px';
      shell.style.height = (h + 16) + 'px';
      badge.textContent = w + ' × ' + h;
    };
  });
  loadCurrent();
</script>
</body>
</html>`;
}

export function createWebStageServer({
  assetsRoot,
  fixturesDir = null,
  mode = 'preview',
  port = 18421,
  watch = true,
}) {
  const absAssets = path.resolve(assetsRoot);
  if (!fs.existsSync(absAssets)) {
    throw new Error(`资产目录不存在: ${absAssets}`);
  }
  const absFixtures = fixturesDir ? path.resolve(fixturesDir) : null;
  const sseClients = new Set();
  let watcher = null;
  let debounceTimer = null;

  if (watch && mode === 'preview') {
    const watchRoot = fs.existsSync(path.join(absAssets, 'web'))
      ? path.join(absAssets, 'web')
      : absAssets;
    try {
      watcher = fs.watch(watchRoot, { recursive: true }, () => {
        clearTimeout(debounceTimer);
        debounceTimer = setTimeout(() => {
          for (const res of sseClients) {
            try {
              res.write('data: reload\n\n');
            } catch (_) {}
          }
        }, 120);
      });
    } catch (_) {}
  }

  function findFixtureForRequest(urlObj) {
    if (!absFixtures || !fs.existsSync(absFixtures)) return null;
    const explicit = urlObj.searchParams.get('name');
    if (explicit) {
      const candidate = safeResolve(absFixtures, explicit.endsWith('.json') ? explicit : `${explicit}.json`);
      if (candidate && fs.existsSync(candidate) && fs.statSync(candidate).isFile()) {
        return candidate;
      }
    }
    const pagePath = urlObj.searchParams.get('page') || '';
    const folder = path.basename(path.dirname(pagePath));
    const candidates = [
      `${folder}.json`,
      `${folder}_play.json`,
      `${folder}_state.json`,
      'default.json',
    ];
    for (const c of candidates) {
      const fp = path.join(absFixtures, c);
      if (fs.existsSync(fp) && fs.statSync(fp).isFile()) return fp;
    }
    return null;
  }

  const server = http.createServer((req, res) => {
    const urlObj = new URL(req.url || '/', 'http://127.0.0.1');
    const pathname = urlObj.pathname;

    res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate');
    res.setHeader('X-LifeHub-Dev-Server', '1');

    if (mode === 'preview') {
      if (pathname === '/' || pathname === '/_dev/index.html') {
        const entries = discoverWebEntries(absAssets);
        res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
        res.end(renderWorkbenchHtml(entries, absAssets));
        return;
      }
      if (pathname === '/_dev/mock-lifehub.js') {
        res.writeHead(200, { 'Content-Type': 'application/javascript; charset=utf-8' });
        res.end(fs.readFileSync(MOCK_JS_PATH));
        return;
      }
      if (pathname === '/_dev/entries.json') {
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify(discoverWebEntries(absAssets), null, 2));
        return;
      }
      if (pathname === '/_dev/events') {
        res.writeHead(200, {
          'Content-Type': 'text/event-stream',
          Connection: 'keep-alive',
          'Cache-Control': 'no-cache',
        });
        res.write(': connected\n\n');
        sseClients.add(res);
        req.on('close', () => sseClients.delete(res));
        return;
      }
      if (pathname === '/_dev/fixture') {
        const fp = findFixtureForRequest(urlObj);
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(fp ? fs.readFileSync(fp) : '{"__empty":true}');
        return;
      }
    }

    if (pathname === '/_dev/health') {
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ ok: true, mode, assetsRoot: absAssets }));
      return;
    }

    const filePath = safeResolve(absAssets, pathname);
    if (!filePath || !fs.existsSync(filePath) || !fs.statSync(filePath).isFile()) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not Found: ' + pathname);
      return;
    }

    const ext = path.extname(filePath).toLowerCase();
    const contentType = MIME_MAP[ext] || 'application/octet-stream';

    if (ext === '.html' && mode === 'preview') {
      const html = fs.readFileSync(filePath, 'utf8');
      res.writeHead(200, { 'Content-Type': contentType });
      res.end(injectMockScript(html));
      return;
    }

    if ((ext === '.css' || ext === '.js') && mode === 'preview') {
      const text = rewriteLocalOrigin(fs.readFileSync(filePath, 'utf8'));
      res.writeHead(200, { 'Content-Type': contentType });
      res.end(text);
      return;
    }

    const stat = fs.statSync(filePath);
    const range = req.headers.range;
    if (range && range.startsWith('bytes=') && stat.size > 0) {
      const [sStr, eStr] = range.replace('bytes=', '').split(',')[0].trim().split('-');
      const start = Math.max(0, Math.min(stat.size - 1, Number(sStr) || 0));
      const end = eStr ? Math.max(start, Math.min(stat.size - 1, Number(eStr))) : stat.size - 1;
      res.writeHead(206, {
        'Content-Type': contentType,
        'Accept-Ranges': 'bytes',
        'Content-Range': `bytes ${start}-${end}/${stat.size}`,
        'Content-Length': end - start + 1,
      });
      fs.createReadStream(filePath, { start, end }).pipe(res);
      return;
    }

    res.writeHead(200, {
      'Content-Type': contentType,
      'Accept-Ranges': 'bytes',
      'Content-Length': stat.size,
    });
    fs.createReadStream(filePath).pipe(res);
  });

  return {
    server,
    start() {
      return new Promise((resolve, reject) => {
        server.once('error', reject);
        server.listen(port, '127.0.0.1', () => {
          const addr = server.address();
          resolve({
            port: typeof addr === 'object' && addr ? addr.port : port,
            url: `http://127.0.0.1:${typeof addr === 'object' && addr ? addr.port : port}`,
          });
        });
      });
    },
    close() {
      if (watcher) {
        try { watcher.close(); } catch (_) {}
      }
      for (const client of sseClients) {
        try { client.end(); } catch (_) {}
      }
      sseClients.clear();
      return new Promise((resolve) => server.close(() => resolve()));
    },
  };
}

// CLI 直接运行入口
if (process.argv[1] && path.resolve(process.argv[1]) === __filename) {
  const args = process.argv.slice(2);
  const getArg = (flag, def = null) => {
    const i = args.indexOf(flag);
    return i >= 0 && i + 1 < args.length ? args[i + 1] : def;
  };
  const assets = getArg('--assets');
  if (!assets) {
    console.error('用法: node server.mjs --assets <插件资产目录> [--fixtures <目录>] [--port 18421] [--mode preview|device]');
    process.exit(2);
  }
  const port = Number(getArg('--port', '18421'));
  const mode = getArg('--mode', 'preview');
  const fixturesDir = getArg('--fixtures', null);
  const srv = createWebStageServer({ assetsRoot: assets, fixturesDir, mode, port });
  srv.start().then(({ url }) => {
    console.log(`[LifeHub WebStage ${mode}] running at ${url}`);
    if (mode === 'preview') {
      console.log(`  Workbench: ${url}/_dev/index.html`);
      const entries = discoverWebEntries(path.resolve(assets));
      console.log(`  Discovered ${entries.length} WebStage page(s): ${entries.map((e) => e.name).join(', ')}`);
    }
  });
}
