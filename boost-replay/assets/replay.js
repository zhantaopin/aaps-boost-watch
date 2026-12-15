// 动态回放引擎：血糖曲线 / IOB / SMB 事件 / 停针区 / 状态机条 / 刹车灯
(function () {
  var NS = 'http://www.w3.org/2000/svg';
  var svg = document.getElementById('replaySvg');
  var clockEl = document.getElementById('clock');
  var capEl = document.getElementById('caption');
  var scrub = document.getElementById('scrub');
  var btnPlay = document.getElementById('btnPlay');
  var btnRestart = document.getElementById('btnRestart');
  var speedBox = document.getElementById('speeds');

  // ---- 坐标系 ----
  var T0 = 0, T_END = 245;               // 分钟（16:30 → 20:35）
  var PL = 46, PR = 40, PT = 16, PB = 56;
  var W = 1000, H = 470;
  var plotW = W - PL - PR, plotH = 356 - PT;
  var G_MIN = 3.2, G_MAX = 13.2;         // 血糖轴 mmol/L
  var I_MAX = 2.8;                       // IOB 轴 U

  function X(t) { return PL + (t - T0) / (T_END - T0) * plotW; }
  function Y(g) { return PT + (1 - (g - G_MIN) / (G_MAX - G_MIN)) * plotH; }
  function YI(u) { return PT + (1 - u / I_MAX) * plotH; }
  function fmt(t) { var m = 16 * 60 + 30 + Math.round(t); return Math.floor(m / 60) + ':' + ('0' + (m % 60)).slice(-2); }

  function el(name, attrs, parent) {
    var e = document.createElementNS(NS, name);
    for (var k in attrs) e.setAttribute(k, attrs[k]);
    (parent || svg).appendChild(e);
    return e;
  }

  // ---- 数据（来自 NS reason 逐周期）----
  var BG = [[1,10.4],[6,10.9],[10,11.4],[15,11.8],[20,12.1],[30,12.2],[35,11.3],[40,10.8],[45,10.1],[50,9.2],[55,8.0],[60,7.1],[65,6.0],[70,5.4],[75,5.1],[80,5.3],[85,5.6],[90,6.0],[95,6.6],[100,6.6],[105,7.0],[110,7.1],[115,7.2],[125,7.3],[130,7.2],[135,7.0],[140,6.9],[145,6.6],[150,6.4],[155,6.2],[160,6.3],[170,6.2],[175,6.3],[181,6.4],[185,6.5],[190,6.6],[195,7.0],[200,7.4],[205,7.6],[210,7.8],[215,7.9],[220,7.9],[225,7.9],[230,8.2],[235,8.2],[240,8.3],[245,8.3]];
  var IOB_EST = [[0,0.30],[10,0.90],[20,1.50],[30,2.00],[40,2.30],[55,2.40],[75,2.20],[95,1.52]]; // 17:00 前无逐周期 IOB，按 2.5U 活动曲线估读
  var IOB_REAL = [[95,1.52],[110,1.30],[125,1.00],[140,0.64],[150,0.48],[155,0.41],[160,0.33],[170,0.22],[181,0.16],[185,0.18],[190,0.20],[200,0.57],[210,0.83],[220,0.72],[225,0.75],[230,0.69],[240,0.73]];
  // [t, U, 说明, 标准剂量或 null]
  var BOLUS = [[1,0.5,'减速刹车 1.2→0.5',1.2],[6,0.6,'减速刹车 1.2→0.6',1.2],[10,0.6,'减速刹车 1.2→0.6',1.2],[15,0.2,'减速刹车 0.7→0.2',0.7],[20,0.2,'减速刹车 0.7→0.2',0.7],[30,0.4,'餐体量 · 高糖保持',null],[190,0.1,'速度刹车 0.2→0.1',0.2],[195,0.2,'试针 primer（标准1.3）',1.3],[200,0.2,'速度刹车 1.2→0.2',1.2]];
  var SUSPEND = [55, 145];
  var BRAKE_VEL = [[95,105],[180,186],[188,206]];
  var BRAKE_DEC = [[1,25],[150,152],[185,190],[210,245]];
  var BRAKE_IOB = [[55,145],[223,245]];
  var STATES = [
    [0, 30, 'UAM 猛升响应', 'var(--confirm)'],
    [30, 55, '峰值 · 餐体量', 'var(--glucose)'],
    [55, 145, '低糖预测停针', 'var(--suspend)'],
    [145, 190, '消化 · 恢复观察', 'var(--muted)'],
    [190, 206, 'OBSERVING 试针', 'var(--accent)'],
    [206, 245, '假设未证实 · 刹车', 'var(--muted)']
  ];
  var PHASES = [
    [1, '16:30 <b>餐前冲高</b>：10.4 ↗ +0.4/5min。UAM 猛升路径直接开火——但减速刹车把每个周期的标准剂量 1.2U 砍到 0.5–0.6U。'],
    [30, 'P2 · <b>17:00 峰值 12.2</b>：引擎给"餐体量" 0.4U（+高糖保持）。此时 IOB 已 2.0U+，而 <span class="q">COB = 0</span>——引擎不知道下面还有碳水在吸收。'],
    [55, 'P3 · <b>血糖暴跌 10.1 → 5.1</b>（-5 mmol/30min）：IOB 预测线掉穿 3.6 停针阈值 → <span class="q">连续停针 90 分钟</span>，即使血糖回到 7–8 也不给。'],
    [145, 'P4 · <b>谷底回升</b>：IOB 从 1.52U 一路消化到 0.2U。引擎解除停针，回到观察位。'],
    [190, 'P5 · <b>你问的时段 19:40–20:30</b>：餐尾回升 6.6 → 8.3。引擎给试针 0.5U（OBSERVING 0.3×），三把刹车全程亮着。'],
    [245, '<b>20:30 收盘</b>：8.3 平稳 · IOB 0.73U · 预测 6.7–7.4 自洽回落。<span class="q">升到 8.3 为什么还在试探？</span> 升速 +0.2/5min 且减速、IOB 预测已覆盖、超调仅 1.6——观察期内假设未被证实，标准 1.2U 会把预测压穿 3.6。']
  ];

  // ---- 静态图层 ----
  var style = getComputedStyle(document.documentElement);
  var C = { ink: style.getPropertyValue('--ink').trim(), muted: style.getPropertyValue('--muted').trim(), rule: style.getPropertyValue('--rule').trim(), gluc: style.getPropertyValue('--glucose').trim(), iob: style.getPropertyValue('--iob').trim(), acc: style.getPropertyValue('--accent').trim(), acc2: style.getPropertyValue('--accent2').trim(), sus: style.getPropertyValue('--suspend').trim(), brake: style.getPropertyValue('--brake').trim() };

  [4,6,8,10,12].forEach(function (g) {
    el('line', { x1: PL, x2: W - PR, y1: Y(g), y2: Y(g), stroke: C.rule, 'stroke-width': 1, opacity: .6 });
    el('text', { x: PL - 8, y: Y(g) + 4, fill: C.muted, 'font-size': 11, 'text-anchor': 'end' }).textContent = g;
  });
  [0,1,2].forEach(function (u) {
    el('line', { x1: PL, x2: W - PR, y1: YI(u), y2: YI(u), stroke: C.iob, 'stroke-width': .5, opacity: .12 });
    el('text', { x: W - PR + 6, y: YI(u) + 4, fill: C.iob, 'font-size': 10, opacity: .8 }).textContent = u + 'U';
  });
  // 目标线 & 停针阈值
  el('line', { x1: PL, x2: W - PR, y1: Y(6.7), y2: Y(6.7), stroke: C.muted, 'stroke-width': 1, 'stroke-dasharray': '3 5', opacity: .8 });
  el('text', { x: W - PR - 4, y: Y(6.7) - 4, fill: C.muted, 'font-size': 10, 'text-anchor': 'end' }).textContent = '目标 6.7';
  el('line', { x1: PL, x2: W - PR, y1: Y(3.6), y2: Y(3.6), stroke: C.sus, 'stroke-width': 1, 'stroke-dasharray': '6 4', opacity: .7 });
  el('text', { x: W - PR - 4, y: Y(3.6) - 4, fill: C.sus, 'font-size': 10, 'text-anchor': 'end' }).textContent = '停针 3.6';
  // 时间刻度
  for (var t = 0; t <= 240; t += 30) {
    el('text', { x: X(t), y: 368, fill: C.muted, 'font-size': 11, 'text-anchor': 'middle' }).textContent = fmt(t);
    el('line', { x1: X(t), x2: X(t), y1: PT, y2: 356, stroke: C.rule, opacity: .35 });
  }

  // 停针区
  var clipAll = el('clipPath', { id: 'clipAll' });
  var clipRect = el('rect', { x: PL, y: 0, width: 0, height: H }, clipAll);
  var gSuspend = el('g', { 'clip-path': 'url(#clipAll)' });
  el('rect', { x: X(SUSPEND[0]), y: PT, width: X(SUSPEND[1]) - X(SUSPEND[0]), height: plotH, fill: C.sus, opacity: .1 }, gSuspend);
  el('text', { x: (X(SUSPEND[0]) + X(SUSPEND[1])) / 2, y: PT + 16, fill: C.sus, 'font-size': 11, 'text-anchor': 'middle', 'font-weight': 700 }, gSuspend).textContent = '停针 90 min（IOB 预测 < 3.6）';

  // IOB 曲线（估读虚线 + 实测实线）
  var gIOB = el('g', { 'clip-path': 'url(#clipAll)' });
  var ioPath = 'M' + IOB_EST.map(function (p) { return X(p[0]) + ',' + YI(p[1]); }).join(' L');
  el('path', { d: ioPath, fill: 'none', stroke: C.iob, 'stroke-width': 1.6, 'stroke-dasharray': '4 4', opacity: .55 }, gIOB);
  var ioReal = 'M' + IOB_REAL.map(function (p) { return X(p[0]) + ',' + YI(p[1]); }).join(' L');
  el('path', { d: ioReal, fill: 'none', stroke: C.iob, 'stroke-width': 2, opacity: .9 }, gIOB);
  el('text', { x: X(35), y: YI(2.45) - 6, fill: C.iob, 'font-size': 10, opacity: .8 }, gIOB).textContent = 'IOB（估读）';
  el('text', { x: X(105), y: YI(1.52) - 8, fill: C.iob, 'font-size': 10 }, gIOB).textContent = '1.52U';

  // 血糖曲线（渐进绘制）
  var bgPath = el('path', { d: 'M' + BG.map(function (p) { return X(p[0]) + ',' + Y(p[1]); }).join(' L'), fill: 'none', stroke: C.gluc, 'stroke-width': 2.6, 'stroke-linejoin': 'round', 'clip-path': 'url(#clipAll)' });
  var gFill = el('g', { 'clip-path': 'url(#clipAll)' });
  var fillD = 'M' + X(BG[0][0]) + ',' + Y(BG[0][1]) + ' L' + BG.map(function (p) { return X(p[0]) + ',' + Y(p[1]); }).join(' L') + ' L' + X(BG[BG.length - 1][0]) + ',' + (356) + ' L' + X(BG[0][0]) + ',356 Z';
  el('path', { d: fillD, fill: C.gluc, opacity: .07 }, gFill);

  // 引擎预测 ghost（20:10 起）
  var gGhost = el('g', { opacity: 0 });
  el('path', { d: 'M' + X(220) + ',' + Y(7.9) + ' L' + X(245) + ',' + Y(6.5), fill: 'none', stroke: C.acc, 'stroke-width': 1.8, 'stroke-dasharray': '5 5' }, gGhost);
  var ghostT = el('text', { x: X(243) - 4, y: Y(6.5) - 6, fill: C.acc, 'font-size': 10.5, 'text-anchor': 'end', 'font-weight': 700 }, gGhost);
  ghostT.textContent = '引擎预测 → 6.3';

  // SMB 事件标记
  var gBolus = el('g', {});
  BOLUS.forEach(function (b) {
    var g = el('g', { opacity: 0 }, gBolus);
    var yy = Y(BG.filter(function (p) { return p[0] <= b[0]; }).slice(-1)[0][1]);
    var above = b[0] >= 180;
    var my = above ? 340 : PT + 6;
    el('line', { x1: X(b[0]), x2: X(b[0]), y1: yy, y2: above ? 328 : my + 14, stroke: C.acc2, 'stroke-width': 1, opacity: .5 }, g);
    el('circle', { cx: X(b[0]), cy: above ? 336 : my, r: 5.5, fill: C.acc2, stroke: '#0a0e14', 'stroke-width': 1.5 }, g);
    var lab = el('text', { x: X(b[0]), y: above ? 322 : my - 6, fill: C.acc2, 'font-size': 11, 'font-weight': 800, 'text-anchor': 'middle' }, g);
    lab.textContent = b[1].toFixed(1) + 'U';
    var ti = el('title', {}, lab); ti.textContent = b[2];
  });

  // 状态机条
  var gStates = el('g', {});
  var stateRects = [];
  STATES.forEach(function (s) {
    var r = el('rect', { x: X(s[0]), y: 392, width: X(s[1]) - X(s[0]) - 2, height: 26, rx: 4, fill: s[3], opacity: .18, stroke: 'none' }, gStates);
    var tx = el('text', { x: (X(s[0]) + X(s[1])) / 2, y: 409, fill: s[3], 'font-size': 10.5, 'text-anchor': 'middle', opacity: .8 }, gStates);
    tx.textContent = s[2];
    stateRects.push([s, r, tx]);
  });
  el('text', { x: PL - 8, y: 409, fill: C.muted, 'font-size': 10, 'text-anchor': 'end' }).textContent = '状态';
  el('text', { x: PL - 8, y: 440, fill: C.muted, 'font-size': 10, 'text-anchor': 'end' }).textContent = '刹车';
  // 刹车条（三行小灯）
  var gBrakes = el('g', {});
  function brakeRow(list, rowY, color) {
    list.forEach(function (w) {
      el('rect', { x: X(w[0]), y: rowY, width: X(w[1]) - X(w[0]), height: 6, rx: 3, fill: color, opacity: .8 }, gBrakes);
    });
  }
  brakeRow(BRAKE_VEL, 428, C.brake);
  brakeRow(BRAKE_DEC, 438, C.brake);
  brakeRow(BRAKE_IOB, 448, C.iob);
  el('text', { x: X(0), y: 448 + 3, fill: C.brake, 'font-size': 9, 'text-anchor': 'start' }).textContent = '速度 / 减速 / IOB余量（亮段=生效中）';

  // 播放头
  var playhead = el('line', { x1: PL, x2: PL, y1: PT, y2: 456, stroke: C.ink, 'stroke-width': 1.2, opacity: .85 });
  var dot = el('circle', { r: 4.5, fill: C.gluc, stroke: '#0a0e14', 'stroke-width': 1.5 });

  // ---- 播放控制 ----
  var playing = false, speed = 1, tCur = 0, raf = null, lastTs = null;
  var RATE = 5.2; // 分钟/秒 @1×

  function inWindows(list, t) { for (var i = 0; i < list.length; i++) if (t >= list[i][0] && t <= list[i][1]) return true; return false; }

  function render() {
    clipRect.setAttribute('width', Math.max(0, X(tCur) - PL));
    playhead.setAttribute('x1', X(tCur)); playhead.setAttribute('x2', X(tCur));
    var bgNow = BG.filter(function (p) { return p[0] <= tCur; }).slice(-1)[0];
    dot.setAttribute('cx', X(tCur)); dot.setAttribute('cy', Y(bgNow ? bgNow[1] : 10));
    clockEl.textContent = fmt(Math.min(tCur, 240));
    gGhost.setAttribute('opacity', tCur >= 220 ? 1 : 0);
    gBolus.childNodes.forEach(function (g, i) { g.setAttribute('opacity', BOLUS[i][0] <= tCur ? 1 : 0); });
    stateRects.forEach(function (s) {
      var on = tCur >= s[0][0] && tCur <= s[0][1];
      s[1].setAttribute('opacity', on ? .38 : .16);
      s[2].setAttribute('opacity', on ? 1 : .55);
      s[2].setAttribute('font-weight', on ? 800 : 400);
    });
    // 当前 phase：最后一个 start ≤ tCur 的条目
    var idx = 0;
    for (var j = 0; j < PHASES.length; j++) if (tCur >= PHASES[j][0]) idx = j;
    capEl.innerHTML = PHASES[idx][1];
    scrub.value = Math.round(tCur / T_END * 1000);
  }

  function tick(ts) {
    if (!playing) return;
    if (lastTs == null) lastTs = ts;
    var dt = (ts - lastTs) / 1000; lastTs = ts;
    tCur += dt * RATE * speed;
    if (tCur >= T_END) { tCur = T_END; playing = false; btnPlay.textContent = '播放'; }
    render();
    if (playing) raf = requestAnimationFrame(tick);
  }
  function play() { if (tCur >= T_END) tCur = 0; playing = true; lastTs = null; btnPlay.textContent = '暂停'; raf = requestAnimationFrame(tick); }
  function pause() { playing = false; btnPlay.textContent = '播放'; if (raf) cancelAnimationFrame(raf); }

  btnPlay.addEventListener('click', function () { playing ? pause() : play(); });
  btnRestart.addEventListener('click', function () { pause(); tCur = 0; render(); play(); });
  scrub.addEventListener('input', function () { pause(); tCur = Number(scrub.value) / 1000 * T_END; render(); });
  speedBox.addEventListener('click', function (e) {
    if (e.target.dataset.s) {
      speed = Number(e.target.dataset.s);
      speedBox.querySelectorAll('button').forEach(function (b) { b.classList.toggle('on', b === e.target); });
    }
  });
  window.addEventListener('keydown', function (e) { if (e.code === 'Space') { e.preventDefault(); playing ? pause() : play(); } });

  render();
})();
