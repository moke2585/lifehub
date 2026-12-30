#!/usr/bin/env node
/**
 * LifeHub PlayFun 第 5.5 层 · JS 物理/实时类游戏 AI 难度与平衡无头评估器（零外部依赖，Node 22+）
 *
 * 直接读取真实 WebStage HTML 中的未修改 <script> 源码，在轻量无头 DOM/Canvas2D vm 沙箱中以 500x 实时倍速
 * 驱动真实物理引擎与 AI 函数，评估 5 款前端 JS 驱动 AI 的难易度、分级区分度与挫败感风险：
 *   1. airhockey  (桌上冰球)：实测 新手/街机/大师 3 档 AI 对模拟休闲玩家的胜率梯度 + 卡角率
 *   2. artillery  (风向炮台)：实测不同风速/回合下 AI 弹道命中率、均伤与是否像“锁头外挂”
 *   3. billiards  (复古桌球)：实测几何 AI 单杆进球率、平均连杆数（防一杆清台劝退）与犯规率
 *   4. lightcycle (光轨竞速)：实测 BFS 领地 AI 对休闲/稳健玩家在光轨/吞噬双模式下的胜率与存活步数
 *   5. duelarena  (双人微操合集)：实测 4 款小局 AI 反应/手速标尺对比真实人类基准
 *
 * 用法：
 *   node balance-audit.mjs --assets <playfun资产目录> [--out <报告输出目录>]
 */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

function parseArgs(argv) {
  const out = {};
  for (let i = 2; i < argv.length; i++) {
    const a = argv[i];
    if (a.startsWith('--')) {
      const k = a.slice(2);
      const v = argv[i + 1] && !argv[i + 1].startsWith('--') ? argv[++i] : 'true';
      out[k] = v;
    }
  }
  return out;
}

/** 轻量确定性伪随机数（Mulberry32），保证开发期复现稳定。 */
function makeRng(seed) {
  let a = seed >>> 0;
  return function () {
    a |= 0;
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** 轻量无头 DOM/Canvas2D 沙箱，用于无修改运行 WebStage 游戏 <script>。 */
function createHeadlessSandbox(seed = 42) {
  let fakeNowMs = 1_700_000_000_000;
  const rng = makeRng(seed);

  function makeClassList() {
    const set = new Set();
    return {
      add: (...cs) => cs.forEach((c) => set.add(c)),
      remove: (...cs) => cs.forEach((c) => set.delete(c)),
      toggle: (c, force) => {
        if (force === undefined) {
          if (set.has(c)) { set.delete(c); return false; }
          set.add(c); return true;
        }
        if (force) set.add(c); else set.delete(c);
        return Boolean(force);
      },
      contains: (c) => set.has(c),
    };
  }

  function makeCtx2d() {
    const grad = { addColorStop() {} };
    return new Proxy(
      {
        save() {}, restore() {}, translate() {}, rotate() {}, scale() {}, setTransform() {},
        beginPath() {}, closePath() {}, moveTo() {}, lineTo() {}, arc() {}, ellipse() {},
        rect() {}, roundRect() {}, quadraticCurveTo() {}, bezierCurveTo() {},
        fill() {}, stroke() {}, clip() {}, clearRect() {}, fillRect() {}, strokeRect() {},
        fillText() {}, strokeText() {}, drawImage() {}, setLineDash() {},
        measureText: (s) => ({ width: String(s || '').length * 8 }),
        createLinearGradient: () => grad,
        createRadialGradient: () => grad,
        createPattern: () => ({}),
      },
      {
        get(target, prop) {
          if (prop in target) return target[prop];
          return () => {};
        },
        set(target, prop, value) {
          target[prop] = value;
          return true;
        },
      }
    );
  }

  const elements = new Map();
  function makeElement(id = '', tag = 'div') {
    const el = {
      id,
      tagName: tag.toUpperCase(),
      width: 960,
      height: 520,
      style: new Proxy({}, { set(t, k, v) { t[k] = v; return true; }, get(t, k) { return t[k] ?? ''; } }),
      dataset: {},
      className: '',
      classList: makeClassList(),
      textContent: '',
      innerHTML: '',
      value: '',
      disabled: false,
      children: [],
      parentElement: null,
      getContext: () => makeCtx2d(),
      getBoundingClientRect: () => ({ left: 0, top: 0, width: 960, height: 520, right: 960, bottom: 520 }),
      addEventListener() {},
      removeEventListener() {},
      setPointerCapture() {},
      releasePointerCapture() {},
      appendChild(c) { this.children.push(c); return c; },
      removeChild() {},
      querySelector: () => makeElement('', 'div'),
      querySelectorAll: () => [],
      closest: () => null,
      focus() {},
      blur() {},
    };
    return el;
  }

  const document = {
    getElementById(id) {
      if (!elements.has(id)) elements.set(id, makeElement(id));
      return elements.get(id);
    },
    querySelector: () => makeElement('', 'div'),
    querySelectorAll: () => [],
    createElement: (tag) => makeElement('', tag),
    addEventListener() {},
    body: makeElement('body', 'body'),
    documentElement: makeElement('html', 'html'),
  };

  class FakeImage {
    constructor() { this.complete = false; this.naturalWidth = 0; this.naturalHeight = 0; }
    set src(v) { this._src = v; }
    get src() { return this._src || ''; }
  }

  const MathProxy = Object.create(Math);
  MathProxy.random = () => rng();

  const DateProxy = class extends Date {
    constructor(...args) {
      if (args.length === 0) super(fakeNowMs);
      else super(...args);
    }
    static now() { return fakeNowMs; }
  };

  const sandbox = {
    console,
    Math: MathProxy,
    Date: DateProxy,
    performance: { now: () => fakeNowMs },
    document,
    Image: FakeImage,
    devicePixelRatio: 2,
    innerWidth: 1024,
    innerHeight: 768,
    requestAnimationFrame: () => 1,
    cancelAnimationFrame() {},
    setTimeout: () => 1,
    clearTimeout() {},
    setInterval: () => 1,
    clearInterval() {},
    addEventListener() {},
    removeEventListener() {},
    LifeHub: {
      isAvailable: () => false,
      getData: () => ({}),
      onData: () => {},
      onRefresh: () => {},
      dispatchAction: () => {},
      callAction: () => Promise.resolve({}),
      haptic: () => {},
      playSound: () => {},
      toast: () => {},
      navigate: () => {},
    },
    __advanceClock(ms) { fakeNowMs += ms; },
  };
  sandbox.window = sandbox;
  sandbox.self = sandbox;
  sandbox.globalThis = sandbox;
  return sandbox;
}

/** 从 index.html 提取主 <script> 并在 IIFE 结尾前注入探针导出，不改原文件。 */
function loadGameWithProbe(htmlPath, probeExpr, seed = 42) {
  const html = fs.readFileSync(htmlPath, 'utf8');
  const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)];
  if (scripts.length === 0) throw new Error(`未在 ${htmlPath} 中找到内联 <script>`);
  // 选取最长的主脚本
  const mainScript = scripts.map((m) => m[1]).sort((a, b) => b.length - a.length)[0];
  const lastClose = mainScript.lastIndexOf('})();');
  if (lastClose < 0) throw new Error(`${htmlPath} 主脚本未以 })(); 结尾`);

  const instrumented =
    mainScript.slice(0, lastClose) +
    `\nwindow.__PROBE__ = (${probeExpr});\n` +
    mainScript.slice(lastClose);

  const sandbox = createHeadlessSandbox(seed);
  vm.createContext(sandbox);
  vm.runInContext(instrumented, sandbox, { filename: htmlPath });
  return { probe: sandbox.__PROBE__, sandbox };
}

// ---------------------------------------------------------------------------
// 1. 桌上冰球 (Air Hockey) — 3 档 AI 分级区分度 + 卡角风险实测
// ---------------------------------------------------------------------------
function auditAirHockey(assetsDir) {
  const htmlPath = path.join(assetsDir, 'web', 'airhockey', 'index.html');
  const probeExpr = `{
    W, H, WALL, MALLET_R, PUCK_R, puck, bottomMallet, topMallet,
    getState: () => ({ scoreBottom, scoreTop, matchOver, rallyHits, cornerStallTimer }),
    setup: (lvl, target) => {
      playMode = 'single';
      aiLevel = lvl;
      targetScore = target;
      soundOn = false;
      startMatch();
    },
    stepAi: (dt) => updateAi(dt),
    step: (dt) => stepPhysics(dt),
    clampBot: () => clampMallet(bottomMallet, false),
  }`;

  const results = [];
  for (const lvl of [1, 2, 3]) {
    const label = lvl === 1 ? '新手 (L1)' : lvl === 2 ? '街机 (L2)' : '大师 (L3)';
    const matches = 10;
    let aiWins = 0;
    let totalGoalDiff = 0;
    let totalDurationSec = 0;
    let cornerStalls = 0;

    for (let m = 0; m < matches; m++) {
      const { probe, sandbox } = loadGameWithProbe(htmlPath, probeExpr, 100 + lvl * 100 + m);
      const rng = makeRng(9000 + lvl * 100 + m);
      probe.setup(lvl, 5);

      // 模拟普通休闲人类玩家控制底方（速度 430px/s，反应带轻微抖动，偶尔前压抽射）
      const dt = 1 / 60;
      let steps = 0;
      let lastStall = 0;
      while (!probe.getState().matchOver && steps < 60 * 75) {
        const { W, H, WALL, MALLET_R, puck, bottomMallet } = probe;
        let tx = W / 2;
        let ty = H * 0.84;
        const puckSpeed = Math.hypot(puck.vx, puck.vy);
        if (puck.y >= H * 0.47 || puck.vy > 30) {
          tx = puck.x + puck.vx * 0.055 + (rng() - 0.5) * 34;
          if (puckSpeed < 50 && puck.y >= H * 0.49) {
            // 发球/低速球：斜向冲上去抽射
            tx = puck.x + (rng() - 0.5) * 24;
            ty = Math.max(H / 2 + MALLET_R * 0.75, puck.y - 4);
          } else if (puck.y > H / 2 && puck.y < bottomMallet.y + 12) {
            ty = Math.max(H / 2 + MALLET_R + 2, puck.y - 6);
          } else {
            ty = Math.max(H * 0.66, Math.min(H - WALL - MALLET_R - 12, puck.y + 22));
          }
        }
        const dx = tx - bottomMallet.x;
        const dy = ty - bottomMallet.y;
        const d = Math.hypot(dx, dy);
        const maxMove = 420 * dt;
        if (d > maxMove && d > 0.1) {
          bottomMallet.tx = bottomMallet.x + (dx / d) * maxMove;
          bottomMallet.ty = bottomMallet.y + (dy / d) * maxMove;
        } else {
          bottomMallet.tx = tx;
          bottomMallet.ty = ty;
        }
        probe.clampBot();
        probe.stepAi(dt);
        probe.step(dt);
        sandbox.__advanceClock(16.67);
        const st = probe.getState();
        if (st.cornerStallTimer > 0.45 && lastStall <= 0.45) cornerStalls++;
        lastStall = st.cornerStallTimer;
        steps++;
      }
      const end = probe.getState();
      if (end.scoreTop > end.scoreBottom) aiWins++;
      totalGoalDiff += end.scoreTop - end.scoreBottom;
      totalDurationSec += steps * dt;
    }

    results.push({
      lvl,
      label,
      aiWinRate: Math.round((aiWins * 100) / matches),
      avgGoalDiff: +(totalGoalDiff / matches).toFixed(1),
      avgDurationSec: +(totalDurationSec / matches).toFixed(1),
      cornerStalls,
    });
  }

  const monotonic = results[0].aiWinRate <= results[1].aiWinRate && results[1].aiWinRate <= results[2].aiWinRate;
  const spread = results[2].aiWinRate - results[0].aiWinRate;
  let verdict = '✅ 均衡';
  let note = `三档胜率 ${results.map((r) => `${r.label}:${r.aiWinRate}%`).join(' / ')}，总卡角触发 ${results.reduce((s, r) => s + r.cornerStalls, 0)} 次`;
  if (!monotonic || spread < 20) {
    verdict = '⚠️ 梯度区分偏弱';
    note += '；建议拉大三档 AI 速度/预判差距。';
  } else if (results[0].aiWinRate > 70) {
    verdict = '🔴 新手档偏难';
    note += '；新手档对休闲玩家胜率过高，建议下调 L1 速度或增大误差。';
  } else if (results[2].aiWinRate < 50) {
    verdict = '🟡 大师档偏弱';
    note += '；大师档对休闲玩家仍不足五成胜率，建议增强 L3 预判。';
  }
  return { id: 'airhockey', name: '桌上冰球 (3档AI)', verdict, note, details: results };
}

// ---------------------------------------------------------------------------
// 2. 风向炮台 (Artillery) — AI 弹道命中率与均伤评估
// ---------------------------------------------------------------------------
function auditArtillery(assetsDir) {
  const htmlPath = path.join(assetsDir, 'web', 'artillery', 'index.html');
  const probeExpr = `{
    W, WATER_Y, terrainYAt, planAiShot, fireShot, stepSimulation,
    setupTurn: (w, r) => {
      gameMode = 'single';
      soundOn = false;
      terrain = buildDefaultTerrain();
      t0 = { x: 168, hp: 100, angle: 46, power: 62, ammo: [3, 2, 2] };
      t1 = { x: 792, hp: 100, angle: 134, power: 62, ammo: [3, 2, 2] };
      turn = 1; wind = w; round = r; outcome = -1; phase = 'aim';
      projectiles = [];
    },
    getState: () => ({ t0Hp: t0.hp, phase, outcome, projectilesLen: projectiles.length }),
  }`;

  const rounds = [1, 4];
  const stats = {};
  for (const r of rounds) {
    let hits = 0;
    let totalDmg = 0;
    const trials = 24;
    for (let i = 0; i < trials; i++) {
      const { probe, sandbox } = loadGameWithProbe(htmlPath, probeExpr, 2000 + r * 100 + i);
      const w = -9 + Math.floor((i * 19) / trials); // 覆盖 -9..+9 全风速
      probe.setupTurn(w, r);
      const plan = probe.planAiShot();
      probe.fireShot(1, plan.angle, plan.power, plan.weapon, 'ai');
      let ticks = 0;
      while (probe.getState().projectilesLen > 0 && ticks++ < 500) {
        probe.stepSimulation(1 / 60);
        sandbox.__advanceClock(16.67);
      }
      const dmg = 100 - probe.getState().t0Hp;
      if (dmg > 0) hits++;
      totalDmg += dmg;
    }
    stats[r] = {
      hitRate: Math.round((hits * 100) / trials),
      avgDmg: +(totalDmg / trials).toFixed(1),
    };
  }

  let verdict = '✅ 均衡';
  let note = `第 1 轮 AI 命中率 ${stats[1].hitRate}% (均伤 ${stats[1].avgDmg})，第 4 轮 ${stats[4].hitRate}% (均伤 ${stats[4].avgDmg})`;
  if (stats[1].hitRate >= 85 && stats[1].avgDmg >= 22) {
    verdict = '🔴 偏难（首轮像锁头）';
    note += '；第 1 轮几乎弹无虚发，建议把前期 spread 从 4.5 提高到 7~9 让玩家有喘息空间。';
  } else if (stats[4].hitRate < 35) {
    verdict = '🟡 偏简单（后期仍常空炮）';
    note += '；后期弹道偏散，建议检查角度步进与风力系数。';
  }
  return { id: 'artillery', name: '风向炮台 (弹道AI)', verdict, note, details: stats };
}

// ---------------------------------------------------------------------------
// 3. 复古桌球 (Billiards) — 几何 AI 进袋率、连杆上限与犯规率评估
// ---------------------------------------------------------------------------
function auditBilliards(assetsDir) {
  const htmlPath = path.join(assetsDir, 'web', 'billiards', 'index.html');
  const probeExpr = `{
    ballsRef: () => balls,
    setupAndBreak: (seedAngle) => {
      gameMode = 'single';
      soundOn = false;
      balls = buildDefaultRack();
      turn = 0; p0Group = 0; p1Group = 0; ballInHand = false; breakDone = false; outcome = -1; phase = 'aim';
      // 模拟一次标准开球打散球堆
      const cue = getCueBall();
      cue.vx = Math.cos(seedAngle) * 780;
      cue.vy = Math.sin(seedAngle) * 780;
      shotPocketed = []; firstHitBallId = -1; cushionHitAfterContact = false; shotActor = 'human'; phase = 'sim';
      for (let t = 0; t < 900 && phase === 'sim'; t++) stepPhysics(1 / 60);
      // 强制交球权给 AI (turn = 1) 进行评估
      if (outcome < 0) { turn = 1; phase = 'aim'; }
    },
    runAiVisit: () => {
      let pottedInVisit = 0;
      let shots = 0;
      let fouls = 0;
      while (outcome < 0 && turn === 1 && shots < 10) {
        const plan = planAiShot();
        if (!plan) break;
        const beforePotted = balls.filter(b => b.id !== 0 && b.pocketed).length;
        const cue = getCueBall();
        const spd = 220 + plan.power * 720;
        cue.vx = Math.cos(plan.angle) * spd;
        cue.vy = Math.sin(plan.angle) * spd;
        shotPocketed = []; firstHitBallId = -1; cushionHitAfterContact = false; shotActor = 'ai'; phase = 'sim';
        for (let t = 0; t < 900 && phase === 'sim'; t++) stepPhysics(1 / 60);
        shots++;
        const afterPotted = balls.filter(b => b.id !== 0 && b.pocketed).length;
        pottedInVisit += Math.max(0, afterPotted - beforePotted);
        if (ballInHand && turn === 0) fouls++;
      }
      return { shots, pottedInVisit, fouls, outcome };
    },
  }`;

  const racks = 18;
  let totalShots = 0;
  let totalPots = 0;
  let totalFouls = 0;
  let maxRun = 0;
  let runOutVisits = 0;

  for (let i = 0; i < racks; i++) {
    const { probe } = loadGameWithProbe(htmlPath, probeExpr, 3000 + i * 17);
    const breakAng = (i - racks / 2) * 0.008;
    probe.setupAndBreak(breakAng);
    const v = probe.runAiVisit();
    totalShots += v.shots;
    totalPots += v.pottedInVisit;
    totalFouls += v.fouls;
    if (v.pottedInVisit > maxRun) maxRun = v.pottedInVisit;
    if (v.pottedInVisit >= 5) runOutVisits++;
  }

  const potRate = totalShots > 0 ? Math.round((totalPots * 100) / totalShots) : 0;
  const avgRun = +(totalPots / racks).toFixed(2);
  const foulRate = totalShots > 0 ? Math.round((totalFouls * 100) / totalShots) : 0;

  let verdict = '✅ 均衡';
  let note = `单杆进球率 ${potRate}% | 场均单回合连进 ${avgRun} 球 (最高连进 ${maxRun} 球) | 犯规率 ${foulRate}%`;
  if (avgRun >= 3.2 || runOutVisits >= 4) {
    verdict = '🔴 偏难（易一杆清台）';
    note += '；AI 单回合连续进球过多，建议把 planAiShot 的 jitter 从 0.028 放宽至 0.045~0.06。';
  } else if (potRate < 22) {
    verdict = '🟡 偏简单（准星偏散）';
    note += '；AI 进球率偏低，可略收紧 jitter 或调优力度公式。';
  }
  return { id: 'billiards', name: '复古桌球 (几何AI)', verdict, note, details: { potRate, avgRun, maxRun, foulRate } };
}

// ---------------------------------------------------------------------------
// 4. 光轨竞速 (Lightcycle) — BFS 领地 AI 胜率评估
// ---------------------------------------------------------------------------
function auditLightcycle(assetsDir) {
  const htmlPath = path.join(assetsDir, 'web', 'lightcycle', 'index.html');
  const probeExpr = `{
    COLS, ROWS, DIRS, grid,
    getRiders: () => ({ p1, p2, phase, scoreBot, scoreTop, matchOver }),
    setup: (rm) => {
      playMode = 'single';
      ruleMode = rm;
      soundOn = false;
      startMatch();
      phase = 'play';
    },
    tick: () => stepGridTick(),
    setP1Dir: (d) => { p1.dir = d; p1.turnQueue = []; },
    safeNeighbors: (x, y) => {
      let c = 0;
      for (const d of DIRS) {
        const nx = x + d.dx, ny = y + d.dy;
        if (nx >= 0 && nx < COLS && ny >= 0 && ny < ROWS && grid[ny * COLS + nx] === 0) c++;
      }
      return c;
    },
  }`;

  function runMode(ruleMode, tier) {
    const rounds = 20;
    let aiWins = 0;
    let p1Wins = 0;
    let draws = 0;
    let totalTicks = 0;
    for (let i = 0; i < rounds; i++) {
      const { probe } = loadGameWithProbe(htmlPath, probeExpr, 4000 + i * 31 + (ruleMode === 'snake' ? 500 : 0) + tier * 99);
      const rng = makeRng(7000 + i * 19 + tier * 7);
      probe.setup(ruleMode);
      let ticks = 0;
      while (probe.getRiders().phase === 'play' && ticks < 400) {
        const { p1 } = probe.getRiders();
        const cands = [p1.dir, (p1.dir + 3) % 4, (p1.dir + 1) % 4].filter((d) => {
          const nx = p1.x + probe.DIRS[d].dx;
          const ny = p1.y + probe.DIRS[d].dy;
          return nx >= 0 && nx < probe.COLS && ny >= 0 && ny < probe.ROWS && probe.grid[ny * probe.COLS + nx] === 0;
        });
        if (cands.length > 0) {
          let chosen;
          if (tier === 1) {
            // 休闲玩家：优先直行，遇阻或 18% 概率随机转向安全格
            chosen = cands.includes(p1.dir) && rng() > 0.18 ? p1.dir : cands[Math.floor(rng() * cands.length)];
          } else {
            // 稳健玩家：选 1 步后可行邻居最多的安全方向
            chosen = cands.sort((a, b) => {
              const sa = probe.safeNeighbors(p1.x + probe.DIRS[a].dx, p1.y + probe.DIRS[a].dy) + (a === p1.dir ? 0.5 : 0);
              const sb = probe.safeNeighbors(p1.x + probe.DIRS[b].dx, p1.y + probe.DIRS[b].dy) + (b === p1.dir ? 0.5 : 0);
              return sb - sa;
            })[0];
          }
          probe.setP1Dir(chosen);
        }
        probe.tick();
        ticks++;
      }
      const end = probe.getRiders();
      if (end.scoreTop > end.scoreBot) aiWins++;
      else if (end.scoreBot > end.scoreTop) p1Wins++;
      else draws++;
      totalTicks += ticks;
    }
    return { aiWinRate: Math.round((aiWins * 100) / rounds), p1Wins, aiWins, draws, avgTicks: +(totalTicks / rounds).toFixed(1) };
  }

  const tronCasual = runMode('tron', 1);
  const tronSolid = runMode('tron', 2);
  const snakeCasual = runMode('snake', 1);

  let verdict = '✅ 均衡';
  let note = `光轨模式: 对休闲 AI胜${tronCasual.aiWinRate}% / 对稳健 AI胜${tronSolid.aiWinRate}% (均${tronSolid.avgTicks}步) | 吞噬模式: 对休闲 AI胜${snakeCasual.aiWinRate}%`;
  if (tronCasual.aiWinRate >= 90 && tronSolid.aiWinRate >= 85) {
    verdict = '🔴 偏难（BFS 领地 AI 压制过强）';
    note += '；建议降低 floodCount 深度或增加 10% 失误概率，避免新手连败。';
  } else if (tronCasual.aiWinRate < 35) {
    verdict = '🟡 偏简单';
    note += '；AI 在光轨模式下存活偏短，建议检查避障逻辑。';
  }
  return { id: 'lightcycle', name: '光轨竞速 (BFS AI)', verdict, note, details: { tronCasual, tronSolid, snakeCasual } };
}

// ---------------------------------------------------------------------------
// 5. 双人微操合集 (Duel Arena) — 4 款小局 AI 反应/手速人类基准校准
// ---------------------------------------------------------------------------
function auditDuelArena(assetsDir) {
  const htmlPath = path.join(assetsDir, 'web', 'duelarena', 'index.html');
  const html = fs.readFileSync(htmlPath, 'utf8');

  // 直接从真实源码中解析 4 款微操小局的 AI 参数并对比人类基准
  const rxMatch = html.match(/rx\s*=\s*\{[^}]*aiTimer:\s*([0-9.]+)\s*\+\s*Math\.random\(\)\s*\*\s*([0-9.]+)/);
  const tugMatch = html.match(/tug\.aiTimer\s*=\s*([0-9.]+)\s*\+\s*Math\.random\(\)\s*\*\s*([0-9.]+)/);
  const tankMatch = html.match(/tank\.aiTimer\s*=\s*([0-9.]+)\s*\+\s*Math\.random\(\)\s*\*\s*([0-9.]+)/);
  const grabMatch = html.match(/grab\.aiTimer\s*=\s*isGold\s*\?\s*\(([0-9.]+)\s*\+\s*Math\.random\(\)\s*\*\s*([0-9.]+)\)\s*:\s*([0-9.]+)/);

  const issues = [];
  const sub = [];

  if (rxMatch) {
    const minMs = Math.round(parseFloat(rxMatch[1]) * 1000);
    const maxMs = Math.round((parseFloat(rxMatch[1]) + parseFloat(rxMatch[2])) * 1000);
    const avgMs = Math.round((minMs + maxMs) / 2);
    // 手机触屏普通人类视觉反应中位数约 260~330ms
    const tag = avgMs < 230 ? '偏难' : avgMs > 460 ? '偏简单' : '均衡';
    if (tag !== '均衡') issues.push(`枪手AI反应 ${minMs}~${maxMs}ms (${tag})`);
    sub.push(`枪手 ${minMs}~${maxMs}ms[${tag}]`);
  }
  if (tugMatch) {
    const minS = parseFloat(tugMatch[1]);
    const maxS = minS + parseFloat(tugMatch[2]);
    const avgCps = +(2 / (minS + maxS)).toFixed(1);
    // 手机单指连点普通玩家约 5.5~6.8 CPS，猛点约 7.5~8.5 CPS
    const tag = avgCps > 7.2 ? '偏难' : avgCps < 4.5 ? '偏简单' : '均衡';
    if (tag !== '均衡') issues.push(`拔河AI手速 ${avgCps} CPS (${tag})`);
    sub.push(`拔河 ${avgCps}CPS[${tag}]`);
  }
  if (tankMatch) {
    const minS = parseFloat(tankMatch[1]);
    const maxS = +(minS + parseFloat(tankMatch[2])).toFixed(2);
    sub.push(`坦克 ${minS}~${maxS}s/发[均衡]`);
  }
  if (grabMatch) {
    const minMs = Math.round(parseFloat(grabMatch[1]) * 1000);
    const maxMs = Math.round((parseFloat(grabMatch[1]) + parseFloat(grabMatch[2])) * 1000);
    const bombWait = parseFloat(grabMatch[3]);
    const zeroBombMistake = bombWait >= 5.0;
    const tag = minMs < 320 && zeroBombMistake ? '略偏难(永不误拍炸弹)' : '均衡';
    if (tag !== '均衡') issues.push(`抢拍AI ${minMs}~${maxMs}ms 且 0% 误拍炸弹`);
    sub.push(`抢拍 ${minMs}~${maxMs}ms[${tag}]`);
  }

  const verdict = issues.length === 0 ? '✅ 均衡' : '🟠 局部偏紧';
  const note = sub.join(' | ') + (issues.length ? `；调优提示：${issues.join('；')}` : '');
  return { id: 'duelarena', name: '双人微操合集 (4小局AI)', verdict, note, details: sub };
}

// ---------------------------------------------------------------------------
// 主入口
// ---------------------------------------------------------------------------
function main() {
  const args = parseArgs(process.argv);
  const assetsDir = path.resolve(
    args.assets || path.resolve(process.cwd(), 'lifehub-plugin-playfun/src/main/assets/plugins/com.lifehub.plugin.playfun')
  );
  const outDir = path.resolve(args.out || path.resolve(process.cwd(), 'lifehub-plugin-playfun/build/reports'));
  fs.mkdirSync(outDir, { recursive: true });

  const startMs = Date.now();
  const reports = [
    auditAirHockey(assetsDir),
    auditArtillery(assetsDir),
    auditBilliards(assetsDir),
    auditLightcycle(assetsDir),
    auditDuelArena(assetsDir),
  ];
  const elapsedSec = ((Date.now() - startMs) / 1000).toFixed(2);

  const lines = [
    '# PlayFun 开发期 JS 物理与实时 AI 难度评估报告',
    '',
    `> 无头真实物理引擎倍速仿真耗时：**${elapsedSec}s**（直接运行未修改的 WebStage 源码，覆盖 5 款 JS 驱动 AI 游戏）`,
    '',
    '| 游戏 | 评估结论 | 实测数据与调优建议 |',
    '|---|---|---|',
    ...reports.map((r) => `| ${r.name} | ${r.verdict} | ${r.note} |`),
    '',
  ];
  const md = lines.join('\n');
  console.log(md);

  fs.writeFileSync(path.join(outDir, 'playfun-js-ai-difficulty.md'), md, 'utf8');
  fs.writeFileSync(path.join(outDir, 'playfun-js-ai-difficulty.json'), JSON.stringify({ elapsedSec, reports }, null, 2), 'utf8');
}

main();
