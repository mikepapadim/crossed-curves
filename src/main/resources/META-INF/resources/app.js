'use strict';
const $ = id => document.getElementById(id);
const BLUE = '#2a78d6', ORANGE = '#eb6834', DIM = '#59616b';
const FIELDS = [
  ['patients', 'Patients per arm', 20, 2000, 10], ['earlyRatio', 'Hazard ratio at first', .3, 3, .01], ['changeAt', 'Time when the ratio changes', 1, 100, 1], ['hazardRatio', 'Hazard ratio', .3, 1.5, .01], ['shape', 'Shape of the event times', .4, 3, .05], ['scale', 'Scale of the event times', 5, 200, 1],
  ['censoringShape', 'Shape of the censoring', .5, 6, .1], ['censoringScale', 'Scale of the censoring', 10, 400, 1], ['followUp', 'End of follow-up', 10, 1000, 5]];
const STUDY = {patients: 1000, hazardRatio: .7, shape: 1, scale: 40, censoringShape: 3, censoringScale: 80, followUp: 1000, step: .1, seed: 1, interval: 6};
const PRESETS = [
  ['Two arms, 1,000 patients each', {}], ['Two arms, 300 patients each', {patients: 300}], ['No effect, 1,000 patients each', {hazardRatio: 1}],
  ['Effect that starts late', {patients: 300, earlyRatio: 1, changeAt: 12, hazardRatio: .6}], ['Hazards that truly cross', {patients: 300, earlyRatio: 1.6, changeAt: 15, hazardRatio: .5}],
  ['Mixture of two Weibulls', {hazardRatio: 1, shape: 1.6, second: .5, shape2: 3.5, scale2: 20}]];
let smoother = 'muhaz', from = 'weibull', view = 'design', settings = {...STUDY}, planned = settings, trial = null, trialText = '', trialSettings = null, result = null, classic = 'km', single = -1, asked = 0, timer = 0;

function el(name, attributes = {}, text) {
  const e = document.createElement(name);
  for (const [k, v] of Object.entries(attributes)) k === 'class' ? e.className = v : e.setAttribute(k, v);
  if (text !== undefined) e.textContent = text;
  return e;
}
function shape(parent, name, attributes, text) {
  const e = document.createElementNS('http://www.w3.org/2000/svg', name);
  for (const [k, v] of Object.entries(attributes)) e.setAttribute(k, v);
  if (text !== undefined) e.textContent = text;
  parent.append(e);
  return e;
}
const percent = (x, digits = 0) => (100 * x).toFixed(digits) + ' %';
const short = x => x === 0 ? '0' : Math.abs(x) >= 100 ? Math.round(x).toLocaleString('en') : String(+x.toPrecision(3));
function ticks(most, about = 6) {
  const raw = most / about, ten = 10 ** Math.floor(Math.log10(raw)), step = [1, 2, 5, 10].map(m => m * ten).find(s => s >= raw * .999);
  return Array.from({length: Math.floor(most / step + 1e-6) + 1}, (_, i) => i * step);
}

const chance = p => p < .001 ? 'less than 0.001' : p.toFixed(p < .1 ? 3 : 2);

/* An empty plot with axes; x and y turn values into places. */
function plot(svg, {xMost, yMost, xName, yName, height = 330, yText = short, xTicks, xText = short, room = 0}) {
  const width = 900, left = 62, right = 18, top = 26, bottom = 44 + room;
  svg.replaceChildren();
  svg.setAttribute('viewBox', `0 0 ${width} ${height}`);
  const x = v => left + v / xMost * (width - left - right), y = v => height - bottom - v / yMost * (height - top - bottom);
  for (const t of ticks(yMost, 5)) {
    shape(svg, 'line', {x1: left, x2: width - right, y1: y(t), y2: y(t), stroke: t ? '#eceff2' : '#aeb6c0'});
    shape(svg, 'text', {x: left - 8, y: y(t) + 4, 'text-anchor': 'end', fill: DIM}, yText(t));
  }
  for (const t of xTicks || ticks(xMost, 9)) shape(svg, 'text', {x: x(t), y: height - bottom + 19, 'text-anchor': 'middle', fill: DIM}, xText(t));
  shape(svg, 'text', {x: (left + width - right) / 2, y: height - bottom + 38, 'text-anchor': 'middle', fill: DIM}, xName);
  shape(svg, 'text', {x: 4, y: 13, fill: DIM}, yName);
  const clip = 'clip-' + svg.id, defs = shape(svg, 'defs', {}), box = shape(defs, 'clipPath', {id: clip});
  shape(box, 'rect', {x: left, y: top - 4, width: width - left - right, height: height - top - bottom + 4});
  const marks = shape(svg, 'g', {'clip-path': `url(#${clip})`});
  return {x, y, marks, svg, xMost, yMost, left, right, top, bottom, width, height};
}
const path = (points, p) => points.map(([a, b], i) => (i ? 'L' : 'M') + p.x(a).toFixed(1) + ' ' + p.y(b).toFixed(1)).join('');
const line = (p, points, color, more = {}) => points.length && shape(p.marks, 'path', {d: path(points, p), fill: 'none', stroke: color, 'stroke-width': 2, 'stroke-linejoin': 'round', ...more});

function tip(event, title, rows) {
  const t = $('tip');
  t.replaceChildren(el('span', {}, title), ...rows.map(([color, value, name]) => {
    const row = el('div'), key = el('i');
    key.style.borderColor = color;
    row.append(key, el('b', {}, value), el('span', {}, name));
    return row;
  }));
  t.hidden = false;
  const box = t.getBoundingClientRect();
  t.style.left = Math.min(event.clientX + 16, innerWidth - box.width - 8) + 'px';
  t.style.top = Math.max(8, event.clientY - box.height - 12) + 'px';
}
function hover(p, find) { // a line that follows the pointer, and the values there
  const cross = shape(p.svg, 'line', {y1: p.top, y2: p.height - p.bottom, stroke: '#7c8591', visibility: 'hidden'});
  const area = shape(p.svg, 'rect', {x: p.left, y: p.top, width: p.width - p.left - p.right, height: p.height - p.top - p.bottom, fill: 'transparent'});
  area.addEventListener('pointermove', e => {
    const box = p.svg.getBoundingClientRect(), at = ((e.clientX - box.left) / box.width * p.width - p.left) / (p.width - p.left - p.right) * p.xMost;
    const found = find(at);
    if (!found) return;
    cross.setAttribute('x1', p.x(found.x)); cross.setAttribute('x2', p.x(found.x)); cross.setAttribute('visibility', 'visible');
    tip(e, found.title, found.rows);
  });
  area.addEventListener('pointerleave', () => { cross.setAttribute('visibility', 'hidden'); $('tip').hidden = true; });
}
function legend(entries) {
  $('hazard-legend').replaceChildren(...entries.map(([name, color, kind]) => {
    const span = el('span'), key = el('i');
    key.style.cssText = kind === 'band' ? `height:11px;background:${color};opacity:.22` : `border-top:${kind === 'dash' ? '2px dashed' : '3px solid'} ${color}`;
    span.append(key, name);
    return span;
  }));
}
const curve = (end, values) => Array.from(values, (v, i) => [end * i / (values.length - 1), v]);
function read(points, at) {
  if (at < 0 || at > points.at(-1)[0]) return null;
  const place = at / points.at(-1)[0] * (points.length - 1), i = Math.min(Math.floor(place), points.length - 2);
  return points[i][1] + (place - i) * (points[i + 1][1] - points[i][1]);
}

function drawHazards() {
  const r = result, own = view === 'trial' && trial, pair = single >= 0 ? r.curves[single % r.curves.length] : null;
  const names = own ? trial.arms : ['Control', 'Treated'];
  const most = r.control.at(-1).time;
  const tops = [...r.control, ...r.treated].flatMap(b => [b.high ?? 0, b.time < most * .9 ? b.truth : 0]).concat(own ? trial.hazards.flat() : [], pair ? [...pair.control, ...pair.treated] : []).filter(Number.isFinite).sort((a, b) => a - b);
  const p = plot($('hazards'), {xMost: most, yMost: 1.05 * tops[Math.floor(tops.length * .985)], xName: 'Time', yName: 'Hazard', height: 380});
  const arms = [[r.control, BLUE], [r.treated, ORANGE]];
  if (!pair) for (const [bands, color] of arms) {
    const inside = bands.filter(b => b.high !== null);
    shape(p.marks, 'path', {d: path([...inside.map(b => [b.time, b.high]), ...inside.map(b => [b.time, b.low]).reverse()], p) + 'Z', fill: color, opacity: .17});
    if (!own) line(p, inside.map(b => [b.time, b.middle]), color);
  }
  for (const [bands, color] of arms) line(p, bands.map(b => [b.time, b.truth]), color, {'stroke-dasharray': '6 5', 'stroke-width': 1.6});
  const shown = own && !pair ? [curve(trial.ends[0], trial.hazards[0]), curve(trial.ends[1], trial.hazards[1])] : pair ? [curve(pair.controlEnd, pair.control), curve(pair.treatedEnd, pair.treated)] : null;
  if (shown) shown.forEach((points, i) => line(p, points, arms[i][1], {'stroke-width': 2.6}));
  if (own && !pair) for (const risk of [50]) {
    const at = Math.min(...trial.atRiskTimes.map(t => t[trial.atRisk.indexOf(risk)]));
    if (at > 0 && at < most) {
      shape(p.svg, 'line', {x1: p.x(at), x2: p.x(at), y1: p.top, y2: p.height - p.bottom, stroke: '#7c8591', 'stroke-dasharray': '2 3'});
      shape(p.svg, 'text', {x: p.x(at) + 6, y: p.top + 10, fill: DIM}, `fewer than ${risk} at risk in one arm`);
    }
  }
  $('hazard-title').textContent = pair ? `Simulated trial ${single % r.curves.length + 1}: the curves ${pair.share > 0 ? 'cross' : 'do not cross'}` : own ? 'Your trial, and what chance does to trials like it' : 'Smoothed hazards of all simulated trials';
  legend(pair ? [['Control', BLUE], ['Treated', ORANGE], ['True hazards', DIM, 'dash']]
    : own ? [[names[0], BLUE], [names[1], ORANGE], ['Nine in ten simulated trials', DIM, 'band'], ['Fitted hazards', DIM, 'dash']]
    : [['Control, middle curve', BLUE], ['Treated, middle curve', ORANGE], ['Nine in ten trials', DIM, 'band'], ['True hazards', DIM, 'dash']]);
  $('hazard-note').textContent = pair ? '' : 'The bands end where fewer than half of the trials still have a curve.';
  hover(p, at => {
    if (at < 0 || at > most) return null;
    const i = Math.round(at / most * (r.control.length - 1)), t = r.control[i].time, rows = [];
    arms.forEach(([bands, color], a) => {
      if (shown) { const v = read(shown[a], t); if (v !== null) rows.push([color, short(v), names[a]]); }
      else if (bands[i].middle !== null) rows.push([color, short(bands[i].middle), `${names[a]}, ${short(bands[i].low)} to ${short(bands[i].high)}`]);
      rows.push([color, short(bands[i].truth), own ? 'fitted' : 'true']);
    });
    return {x: t, title: 'Time ' + short(t), rows};
  });
}
/* Kaplan-Meier with the numbers at risk, or log(-log) against the logarithm of time: parallel lines if the hazards are proportional. */
function drawClassic() {
  const c = trial.classic, colors = [BLUE, ORANGE], km = classic === 'km', svg = $('classic');
  const most = Math.max(...c.arms.map(a => a.seen.at(-1)));
  $('classic-title').textContent = km ? 'Kaplan-Meier curves' : 'Logarithm of the cumulative hazard';
  $('km').setAttribute('aria-pressed', km); $('loglog').setAttribute('aria-pressed', !km);
  $('classic-legend').replaceChildren(...c.arms.map((_, i) => { const span = el('span'), key = el('i'); key.style.cssText = `border-top:3px solid ${colors[i]}`; span.append(key, trial.arms[i]); return span; }));
  if (km) {
    const p = plot(svg, {xMost: most, yMost: 1, xName: 'Time', yName: 'Share without an event', height: 400, yText: v => percent(v), room: 54});
    const risk = (arm, t) => { const s = c.arms[arm].seen; let low = 0, high = s.length; while (low < high) { const m = (low + high) >> 1; s[m] < t ? low = m + 1 : high = m; } return s.length - low; };
    const alive = (arm, t) => { const a = c.arms[arm]; let v = 1; for (let i = 0; i < a.time.length && a.time[i] <= t; i++) v = a.alive[i]; return v; };
    c.arms.forEach((a, i) => {
      const points = [[0, 1]];
      a.time.forEach((t, k) => points.push([t, points.at(-1)[1]], [t, a.alive[k]]));
      points.push([a.seen.at(-1), points.at(-1)[1]]);
      line(p, points, colors[i]);
      shape(svg, 'rect', {x: 4, y: 362 + 19 * i, width: 12, height: 3, fill: colors[i]});
      for (const t of ticks(most, 9)) shape(svg, 'text', {x: p.x(t), y: 368 + 19 * i, 'text-anchor': 'middle', fill: DIM}, risk(i, t));
    });
    $('classic-note').textContent = 'Below the axis: patients still at risk in each arm.';
    hover(p, at => at < 0 || at > most ? null : {x: at, title: 'Time ' + short(at), rows: c.arms.map((_, i) => [colors[i], percent(alive(i, at), 1), `${trial.arms[i]}, ${risk(i, at)} at risk`])});
  } else {
    const lines = c.arms.map(a => a.time.map((t, k) => [Math.log(t), Math.log(-Math.log(a.alive[k]))]).filter(q => q.every(Number.isFinite))), all = lines.flat();
    const x0 = Math.min(...all.map(q => q[0])), y0 = Math.floor(Math.min(...all.map(q => q[1]))), y1 = Math.max(...all.map(q => q[1]));
    const p = plot(svg, {xMost: Math.log(most) - x0, yMost: Math.max(.5, y1 - y0) * 1.04, xName: 'Time, on a logarithmic scale', yName: 'log(-log(share without an event))', height: 346, yText: v => short(+(v + y0).toFixed(2)),
      xTicks: [1, 2, 5].flatMap(m => [-3, -2, -1, 0, 1, 2, 3, 4].map(e => m * 10 ** e)).filter(t => Math.log(t) >= x0 && t <= most).sort((a, b) => a - b).map(t => Math.log(t) - x0), xText: v => short(Math.exp(v + x0))});
    lines.forEach((points, i) => line(p, points.flatMap((q, k) => k ? [[q[0] - x0, points[k - 1][1] - y0], [q[0] - x0, q[1] - y0]] : [[q[0] - x0, q[1] - y0]]), colors[i]));
    $('classic-note').textContent = 'With proportional hazards, the distance between the lines stays the same, apart from chance. The first few events make large steps.';
  }
  const range = (a, b, c) => `${short(a)} (${short(b)} to ${short(c)})`, months = v => v === null ? 'not reached' : short(v);
  $('classic-table').replaceChildren(table(['', 'Value', 'p'], [
    ['Patients, events: ' + trial.arms[0], `${trial.patients[0]}, ${trial.events[0]}`, ''], ['Patients, events: ' + trial.arms[1], `${trial.patients[1]}, ${trial.events[1]}`, ''],
    ['Median time: ' + trial.arms[0], months(c.arms[0].median), ''], ['Median time: ' + trial.arms[1], months(c.arms[1].median), ''],
    ['Hazard ratio, Cox model (95 % interval)', range(c.ratio, c.low, c.high), ''], ['Log-rank test', '', chance(c.logRank)],
    ['Test of proportional hazards (Grambsch and Therneau)', c.proportional < .05 ? c.slope > 0 ? 'the ratio grows with time' : 'the ratio falls with time' : '', chance(c.proportional)],
    [`Gain in restricted mean time, up to ${short(c.until)} (95 % interval)`, range(c.gain, c.gainLow, c.gainHigh), chance(c.gainP)]]));
  $('classic-words').textContent = (trial.crossed && c.proportional >= .05 ? 'The smoothed hazards cross, but the test finds no clear sign of a changing ratio. A large p is no proof of proportional hazards, as the test misses much in small trials.'
    : c.proportional < .05 ? 'The test speaks against one ratio for all times. Then the hazard ratio of the Cox model is an average over time, and the restricted mean time is easier to interpret.' : 'The test finds no clear sign of a changing ratio. That is no proof that there is none.');
}
function drawTrusted() {
  const t = result.trusted.filter(a => a.atRisk <= 200), most = t.at(-1).atRisk, p = plot($('trusted'), {xMost: most, yMost: Math.max(.1, 1.1 * Math.max(...t.map(a => a.high))), xName: 'Smallest number of patients at risk in either arm', yName: 'Trials whose curves cross', height: 250, yText: v => percent(v)});
  shape(p.marks, 'path', {d: path([...t.map(a => [a.atRisk, a.high]), ...t.map(a => [a.atRisk, a.low]).reverse()], p) + 'Z', fill: '#1f5fae', opacity: .15});
  line(p, t.map(a => [a.atRisk, a.rate]), '#1f5fae');
  shape(p.marks, 'circle', {cx: p.x(t[0].atRisk), cy: p.y(t[0].rate), r: 4.5, fill: '#1f5fae'});
  shape(p.svg, 'text', {x: p.x(t[0].atRisk) + 10, y: p.y(t[0].rate) - 4, fill: '#191c20'}, percent(t[0].rate) + ' to the end of the curves');
  hover(p, at => { const a = t.reduce((b, c) => Math.abs(c.atRisk - at) < Math.abs(b.atRisk - at) ? c : b); return {x: a.atRisk, title: `At least ${a.atRisk} at risk`, rows: [['#1f5fae', percent(a.rate, 1), `cross (${percent(a.low, 1)} to ${percent(a.high, 1)})`]]}; });
}
function drawErrors() {
  $('errors-text').textContent = `Mean absolute error of the smoothed hazard of the control arm, over ${result.trials.toLocaleString('en')} trials. The errors in one trial are first averaged within each interval, as in the study.`;
  for (const [id, rows, name] of [['by-risk', result.controlByRisk, 'Patients at risk'], ['by-time', result.controlByTime.filter(e => e.trials >= result.trials / 2), 'Time']]) {
    if (!rows.length) continue;
    const sorted = rows.map(e => e.error).sort((a, b) => a - b), p = plot($(id), {xMost: rows.at(-1).upper, yMost: 1.1 * Math.min(sorted.at(-1), 6 * sorted[Math.floor(sorted.length / 2)]), xName: name, yName: 'Mean absolute error of the hazard', height: 260});
    for (const e of rows) {
      const x = p.x(e.lower) + 1, w = Math.max(1, p.x(e.upper) - p.x(e.lower) - 2), y = Math.max(p.y(e.error), p.top - 4);
      if (e.error > p.yMost) shape(p.svg, 'text', {x: x + w / 2, y: p.top - 9, 'text-anchor': 'middle', fill: '#191c20'}, short(e.error)); // taller than the chart
      const bar = shape(p.marks, 'path', {d: `M${x} ${p.y(0)}V${y + 3}q0 -3 3 -3H${x + w - 3}q3 0 3 3V${p.y(0)}Z`, fill: BLUE});
      bar.addEventListener('pointermove', v => tip(v, `${name}: ${short(e.lower)} to ${short(e.upper)}`, [[BLUE, short(e.error), 'mean error'], [BLUE, short(e.percent) + ' %', 'of the true hazard']]));
      bar.addEventListener('pointerleave', () => { $('tip').hidden = true; });
    }
    $(id === 'by-risk' ? 'risk-table' : 'time-table').replaceChildren(table([name, 'Error', 'Percent', 'Trials'], rows.map(e => [`${short(e.lower)} to ${short(e.upper)}`, e.error.toFixed(5), e.percent.toFixed(2), e.trials])));
  }
}
function table(names, rows) {
  const t = el('table'), head = el('tr');
  names.forEach((n, i) => head.append(el('th', i ? {class: 'n'} : {}, n)));
  t.append(head, ...rows.map(r => { const tr = el('tr'); r.forEach((c, i) => tr.append(el('td', i ? {class: 'n'} : {}, c))); return tr; }));
  return t;
}
const bandRows = () => result.control.map((c, i) => { const t = result.treated[i]; return [c.time, c.truth, c.low, c.middle, c.high, t.truth, t.low, t.middle, t.high]; });
const BANDS = ['time', 'control true', 'control 5 %', 'control middle', 'control 95 %', 'treated true', 'treated 5 %', 'treated middle', 'treated 95 %'];

function show() {
  if (!result) return;
  if (view === 'errors') return drawErrors();
  drawHazards();
  drawTrusted();
  const s = result.settings, ratio = s.second > 0 ? 1 : s.hazardRatio;
  $('headline').textContent = `The curves cross in ${percent(result.rate, result.trials > 5000 ? 1 : 0)} of the trials`;
  const why = s.changeAt ? `The true hazard ratio is ${short(s.earlyRatio ?? 1)} until time ${short(s.changeAt)}, then ${short(ratio)}, so a crossing need not be chance.`
    : ratio >= 1 ? 'A trial counts as crossed when the treated hazard reaches that of control; without a benefit, nearly all do.' : `The true hazard ratio is ${short(ratio)} at all times, so every crossing is chance.`;
  $('sub').textContent = `${why} ${result.trials.toLocaleString('en')} simulated trials, 95 % interval ${percent(result.low, 1)} to ${percent(result.high, 1)}.`;
  $('speed').textContent = `${result.trials.toLocaleString('en')} trials in ${result.seconds < 1 ? Math.round(result.seconds * 1000) + ' ms' : result.seconds.toFixed(1) + ' s'} on the ${result.device}`;
  $('numbers').replaceChildren(table(BANDS, bandRows().map(r => r.map(v => v === null ? '' : short(v)))));
  if (view === 'trial' && trial) { verdict(); drawClassic(); }
}
function verdict() {
  const strong = result.asStrong / result.trials, of = `Of ${result.trials.toLocaleString('en')} simulated trials with the same assumptions and a hazard ratio that never changes,`;
  const limits = 'This describes what chance can do under the assumptions below. It does not prove that the hazards are proportional, or that they are not.';
  $('verdict').hidden = false;
  if (!trial.crossed || trial.strength === 0) {
    $('verdict-text').textContent = trial.crossed && trial.fit.ratio < 1 ? 'The smoothed hazards of this trial hardly cross.' : 'The smoothed hazards of this trial do not cross.';
    $('verdict-more').textContent = !trial.crossed ? `${of} ${percent(result.rate)} cross.` : trial.fit.ratio >= 1 ? `${trial.arms[1]} has the higher hazard at all times with enough patients at risk.` : `They only touch or cross where very few patients are left, or the treated arm starts higher for a moment. ${of} ${percent(result.rate)} do that or more.`;
  } else {
    $('verdict-text').textContent = strong >= .2 ? 'A crossing as strong as this one is common, even if the hazard ratio never changes.' : strong >= .05 ? 'A crossing as strong as this one is not unusual, even if the hazard ratio never changes.' : 'A crossing as strong as this one is uncommon if the hazard ratio never changes.';
    $('verdict-more').textContent = `${of} ${percent(strong, 1)} cross at least as strongly. A crossing is strong if the treatment looks clearly better at some times and clearly worse at others, while many patients are at risk. ${limits}`;
  }
  const f = trial.fit;
  $('settings-note').textContent = trial.settings.starts ? `Fitted to your trial: a hazard that is constant in each of ${trial.settings.starts.length} steps, with a hazard ratio of ${short(trial.settings.hazardRatio)}, and Weibull censoring. So no shape is assumed for the hazards.`
    : `Fitted to your trial: Weibull times with a hazard ratio of ${short(f.ratio)} (about ${short(f.low)} to ${short(f.high)}), and Weibull censoring. Change them to see how much the answer depends on them.`;
}

/* How the crossing rate moves as one assumption changes, with the others as they are. */
const SWEEPS = {
  patients: {values: () => [60, 150, 300, 600, 1000, 2000], name: 'Patients per arm'},
  hazardRatio: {values: () => [1, .9, .8, .7, .6, .5], name: 'True hazard ratio'},
  followUp: {values: s => [.25, .5, .75, 1, 1.5, 2].map(f => +(f * Math.min(s.followUp, 2 * s.censoringScale)).toFixed(2)), name: 'Follow-up'},
  censoringScale: {values: s => [.25, .5, .75, 1, 1.5, 2].map(f => +(f * s.censoringScale).toFixed(2)), name: 'Censoring scale'},
  shape: {values: () => [.5, .75, 1, 1.25, 1.5, 2], name: 'Weibull shape'},
  changeAt: {values: s => [0, .1, .2, .3, .4, .5].map(f => +(f * s.censoringScale).toFixed(1)), name: 'Time the hazard ratio changes'},
};
let swept = null;
async function drawSweep() {
  const over = $('sweep-over').value, how = SWEEPS[over], values = how.values(settings).filter(v => over !== 'hazardRatio' || !settings.second);
  $('sweep-note').textContent = 'Running the trials…';
  document.body.classList.add('busy');
  try {
    const tests = $('sweep-tests').checked;
    const it = await post(`/api/sweep?over=${over}&values=${values.join(',')}&tests=${tests}`, JSON.stringify({...settings, smoother, trials: 2000}));
    swept = {...it, name: how.name};
    // the settings are steps of a sweep, not a scale: spacing them evenly keeps the labels apart and the shape honest
    const points = it.points, at = i => i + .5, top = Math.max(.1, 1.1 * Math.max(...points.map(a => a.high), ...(tests ? points.map(a => a.logRank) : [])));
    const p = plot($('sweep'), {xMost: points.length, yMost: top, xName: how.name, yName: 'Share of the trials', height: 280, yText: v => percent(v),
      xTicks: points.map((a, i) => at(i)), xText: v => short(points[Math.floor(v)].value)});
    shape(p.marks, 'path', {d: path([...points.map((a, i) => [at(i), a.high]), ...points.map((a, i) => [at(i), a.low]).reverse()], p) + 'Z', fill: '#1f5fae', opacity: .15});
    line(p, points.map((a, i) => [at(i), a.rate]), '#1f5fae');
    for (const [i, a] of points.entries()) shape(p.marks, 'circle', {cx: p.x(at(i)), cy: p.y(a.rate), r: 4, fill: '#1f5fae'});
    if (tests) {
      line(p, points.map((a, i) => [at(i), a.logRank]), ORANGE, {'stroke-dasharray': '5 4'});
      for (const [i, a] of points.entries()) shape(p.marks, 'circle', {cx: p.x(at(i)), cy: p.y(a.logRank), r: 3.5, fill: ORANGE});
    }
    $('sweep-legend').replaceChildren(...[['Curves cross', '#1f5fae', 'solid'], ...(tests ? [['Log-rank test finds the benefit', ORANGE, 'dashed']] : [])].map(([name, color, kind]) => {
      const span = el('span'), key = el('i');
      key.style.cssText = `border-top:3px ${kind} ${color}`;
      span.append(key, name);
      return span;
    }));
    hover(p, where => {
      const a = points[Math.min(points.length - 1, Math.max(0, Math.floor(where)))];
      const rows = [['#1f5fae', percent(a.rate, 1), `cross (${percent(a.low, 1)} to ${percent(a.high, 1)})`]];
      if (tests) rows.push([ORANGE, percent(a.logRank, 1), 'log-rank finds the benefit']);
      return {x: at(points.indexOf(a)), title: `${how.name} ${short(a.value)}`, rows};
    });
    const lowest = points.reduce((b, c) => c.rate < b.rate ? c : b), highest = points.reduce((b, c) => c.rate > b.rate ? c : b);
    $('sweep-note').textContent = `${(2000 * points.length).toLocaleString('en')} trials in ${it.seconds.toFixed(1)} s on the ${it.device}. `
      + `Crossing is least common at ${how.name.toLowerCase()} ${short(lowest.value)} (${percent(lowest.rate, 1)}) and most common at ${short(highest.value)} (${percent(highest.rate, 1)}). `
      + 'Every other assumption is as it is on the left.';
    $('sweep-csv').hidden = false;
  } catch (problem) {
    $('sweep-note').textContent = String(problem.message || problem);
  } finally {
    document.body.classList.remove('busy');
  }
}

/* Log-rank test, restricted means and the test of proportional hazards, in the same simulated trials. */
async function drawPower() {
  const mine = asked, s = JSON.stringify(settings);
  try {
    const p = await post('/api/power', JSON.stringify({...settings, trials: 4000}));
    if (mine !== asked || s !== JSON.stringify(settings)) return;
    $('power').replaceChildren(table(['', 'Share of trials'], [
      ['Log-rank test: treatment better', percent(p.logRank, 1)], ['Log-rank test: control better', percent(p.harm, 1)], ['Restricted mean time: treatment better', percent(p.mean, 1)],
      ['Test of proportional hazards: ratio changes with time', percent(p.changing, 1)]]));
    $('power-note').textContent = `Each test at the two-sided 5 % level, in ${p.trials.toLocaleString('en')} trials with ${Math.round(p.events).toLocaleString('en')} events on average. Nine in ten Cox hazard ratios lie between ${short(p.ratioLow)} and ${short(p.ratioHigh)}; the middle one is ${short(p.ratio)}.`;
    $('power').classList.remove('stale');
  } catch (e) { $('power').replaceChildren(); $('power-note').textContent = e.message; }
}
/* The map: one cell after another, so that the page stays quick and the map fills while one looks. */
const MAP_PATIENTS = [100, 150, 200, 300, 400, 600, 800, 1200], MAP_RATIOS = [.5, .55, .6, .65, .7, .75, .8, .85, .9];
let map = null, mapping = 0;
async function makeMap() {
  const mine = ++mapping, base = {...settings}, trials = 1000;
  delete base.treatedPatients;
  map = {cells: new Map(), base, smoother};
  $('map-go').textContent = 'Stop';
  try {
    for (const ratio of MAP_RATIOS) for (const patients of MAP_PATIENTS) {
      const s = {...base, patients, hazardRatio: ratio, trials};
      const r = await post('/api/simulate', JSON.stringify({...s, smoother})), p = await post('/api/power', JSON.stringify(s));
      if (mine !== mapping) return;
      map.cells.set(`${patients} ${ratio}`, {patients, ratio, cross: r.rate, cross50: r.trusted.find(t => t.atRisk >= 50)?.rate, logRank: p.logRank, mean: p.mean, events: p.events});
      drawMap();
    }
    $('map-csv').hidden = false;
  } catch (e) { problem(e.message); }
  $('map-go').textContent = 'Draw the map';
}
function stopMap() { mapping++; map = null; $('map').replaceChildren(); $('map').removeAttribute('viewBox'); $('map-go').textContent = 'Draw the map'; $('map-csv').hidden = true; }
function drawMap() {
  if (!map) return;
  const svg = $('map'), what = $('map-what').value, left = 62, top = 8, w = (900 - left - 18) / MAP_PATIENTS.length, h = 30, bottom = top + h * MAP_RATIOS.length;
  svg.replaceChildren();
  svg.setAttribute('viewBox', `0 0 900 ${bottom + 48}`);
  MAP_PATIENTS.forEach((n, i) => shape(svg, 'text', {x: left + w * (i + .5), y: bottom + 18, 'text-anchor': 'middle', fill: DIM}, n));
  shape(svg, 'text', {x: left + w * MAP_PATIENTS.length / 2, y: bottom + 40, 'text-anchor': 'middle', fill: DIM}, 'Patients per arm');
  MAP_RATIOS.forEach((r, j) => shape(svg, 'text', {x: left - 8, y: top + h * (j + .5) + 4, 'text-anchor': 'end', fill: DIM}, r.toFixed(2)));
  shape(svg, 'text', {x: 12, y: (top + bottom) / 2, 'text-anchor': 'middle', transform: `rotate(-90 12 ${(top + bottom) / 2})`, fill: DIM}, map.base.changeAt ? 'Hazard ratio after the change' : 'Hazard ratio');
  for (const c of map.cells.values()) {
    const v = c[what];
    if (v === undefined) continue;
    const x = left + w * MAP_PATIENTS.indexOf(c.patients), y = top + h * MAP_RATIOS.indexOf(c.ratio), mix = [[240, 245, 251], [24, 79, 149]].reduce((a, b) => a.map((k, i) => Math.round(k + (b[i] - k) * v)));
    const cell = shape(svg, 'rect', {x: x + 1, y: y + 1, width: w - 2, height: h - 2, rx: 3, fill: `rgb(${mix})`});
    shape(svg, 'text', {x: x + w / 2, y: y + h / 2 + 5, 'text-anchor': 'middle', style: `fill:${v > .7 ? '#fff' : '#191c20'};pointer-events:none`}, percent(v));
    cell.addEventListener('pointermove', e => tip(e, `${c.patients} per arm, hazard ratio ${c.ratio}`, [[BLUE, percent(c.cross, 1), 'cross'], ...(c.cross50 === undefined ? [] : [[BLUE, percent(c.cross50, 1), 'cross with 50 or more at risk']]), [BLUE, percent(c.logRank, 1), 'log-rank test finds it'], [BLUE, percent(c.mean, 1), 'restricted mean time finds it'], [BLUE, Math.round(c.events), 'events']]));
    cell.addEventListener('pointerleave', () => { $('tip').hidden = true; });
  }
}

/* A page of its own with everything that is needed to understand and repeat the result. */
async function report() {
  const s = await (await fetch('/api/status')).json(), own = view === 'trial', page = document.implementation.createHTMLDocument('Crossed Curves report'), body = page.body, add = (name, text) => { const e = page.createElement(name); if (text !== undefined) e.textContent = text; body.append(e); return e; };
  const meta = page.createElement('meta'); meta.setAttribute('charset', 'utf-8'); page.head.prepend(meta);
  const style = page.createElement('style');
  style.textContent = 'body{max-width:900px;margin:30px auto;padding:0 20px;font:15px/1.5 system-ui,"Segoe UI",sans-serif;color:#191c20}h1{font-size:24px}h2{font-size:18px;margin:28px 0 8px;break-after:avoid}svg{width:100%;height:auto;break-inside:avoid}svg text{font:13px system-ui,"Segoe UI",sans-serif;fill:#59616b}table{border-collapse:collapse;font-size:14px}th,td{padding:3px 14px 3px 0;text-align:left;border-bottom:1px solid #d9dde3}.n{text-align:right}.legend{display:flex;gap:20px;font-size:14px}.legend i{display:inline-block;width:22px;margin-right:7px;vertical-align:middle}.stale{opacity:1}pre{white-space:pre-wrap;font-size:12px;background:#f6f7f9;padding:10px}small{color:#59616b}';
  page.head.append(style);
  const copy = (...ids) => ids.forEach(id => { const c = $(id).cloneNode(true); c.removeAttribute('id'); c.querySelectorAll('[visibility=hidden]').forEach(e => e.remove()); body.append(page.importNode(c, true)); });
  add('h1', own ? $('verdict-text').textContent : $('headline').textContent);
  add('p', own ? $('verdict-more').textContent : $('sub').textContent);
  add('h2', $('hazard-title').textContent); copy('hazard-legend', 'hazards');
  if (own) { add('p', `${$('read-note').textContent} ${$('settings-note').textContent}`); add('h2', $('classic-title').textContent); copy('classic-legend', 'classic'); add('h2', 'The usual numbers'); copy('classic-table', 'classic-words'); }
  add('h2', 'How far can the curves be trusted?'); add('p', 'Share of simulated trials whose curves cross while at least this many patients are at risk in both arms.'); copy('trusted');
  if (!own && !$('power').classList.contains('stale')) { add('h2', 'What the usual tests would find'); copy('power', 'power-note'); }
  if (!own && map && map.cells.size === MAP_PATIENTS.length * MAP_RATIOS.length) { add('h2', `Patients against hazard ratio: ${$('map-what').selectedOptions[0].textContent.toLowerCase()}`); copy('map'); }
  if (!own && swept) { add('h2', `How much does ${SWEEPS[swept.over].name.toLowerCase()} matter?`); copy('sweep-legend', 'sweep', 'sweep-note'); }
  add('h2', 'Settings, to repeat it'); add('p', `Smoother: as ${smoother}. ${result.trials.toLocaleString('en')} trials with seed ${result.settings.seed ?? 1} on the ${result.device}. Crossed Curves ${s.release}, ${new Date().toISOString().slice(0, 10)}. Save this text as a .json file and open it with "Open settings".`);
  add('pre', JSON.stringify({...settings, trials: result.trials, smoother}, null, 1));
  const end = add('p'); end.append(Object.assign(page.createElement('small'), {textContent: 'For research and exploration, not a validated system for regulatory submissions or medical decisions. Crossed Curves is an independent project, not affiliated with AstraZeneca. https://github.com/mikepapadim/crossed-curves'}));
  save('crossed-curves-report.html', '<!doctype html>\n' + page.documentElement.outerHTML, 'text/html');
}
async function post(address, body, type = 'application/json') {
  const answer = await fetch(address, {method: 'POST', headers: {'Content-Type': type}, body}), value = await answer.json().catch(() => ({}));
  if (!answer.ok) throw new Error(value.problem || 'The server could not do that');
  return value;
}
function problem(text) { $('problem').hidden = !text; $('problem').textContent = text || ''; }
/* One request at a time: while a slider moves, each answer is shown and the newest settings are asked for next. */
let flying = false, wanted = false;
async function run(trials) {
  if (flying) { wanted = true; return; }
  flying = true; wanted = false;
  const mine = asked, late = setTimeout(() => $('work').classList.add('busy'), 400);
  try {
    const r = await post('/api/simulate', JSON.stringify({...settings, smoother, trials, curves: 60}));
    if (mine === asked) { result = r; problem(''); show(); if (trials === 10000 && !wanted && view === 'design') drawPower(); }
  } catch (e) { if (mine === asked) { problem(e.message); trials = 10000; } }
  clearTimeout(late); $('work').classList.remove('busy'); flying = false;
  if (wanted) run(1000);
  else if (trials < 10000) timer = setTimeout(() => run(10000), 350); // first fast, then exact
}
function change() { clearTimeout(timer); stopMap(); $('power').classList.add('stale'); writeR(); run(1000); }

function sliders() {
  $('sliders').replaceChildren(...FIELDS.filter(([k]) => settings[k] !== undefined && !(settings.second > 0 && (k === 'hazardRatio' || k === 'shape' || k === 'scale')) && !(view === 'errors' && k === 'hazardRatio')).map(([key, name, low, high, step]) => {
    if (key === 'hazardRatio' && settings.changeAt) name = 'Hazard ratio after that';
    const label = el('label', {}, name), value = settings[key], top = Math.max(high, value * 2), bottom = Math.min(low, value / 2);
    const slider = el('input', {type: 'range', min: bottom, max: top, step: value > high || value < low ? 'any' : step, 'aria-label': name}), number = el('input', {type: 'number', step: 'any', 'aria-label': name + ', as a number'});
    slider.value = value; number.value = +value.toPrecision(4);
    const set = v => { settings[key] = key === 'patients' ? Math.round(v) : v; if (key === 'patients') delete settings.treatedPatients; change(); };
    slider.oninput = () => { number.value = +(+slider.value).toPrecision(4); set(+slider.value); };
    number.onchange = () => { if (+number.value > 0) { slider.value = number.value; set(+number.value); } };
    label.append(number, slider);
    return label;
  }));
}
function open(name) {
  view = name;
  document.querySelectorAll('nav button').forEach(b => b.setAttribute('aria-selected', b.dataset.view === name));
  document.querySelectorAll('[data-panel]').forEach(p => { p.hidden = !p.dataset.panel.split(' ').includes(name); });
  if (name === 'trial') { $('work').hidden = !trial; if (trial) settings = trialSettings; } else settings = planned;
  $('stops').textContent = smoother === 'muhaz' ? 'This smoother itself stops at 10.' : 'This smoother goes on to the last patient.';
  $('settings-note').textContent = name === 'trial' ? '' : settings.second > 0 ? 'Half of the patients have Weibull times of shape 1.6 and scale 40, half of shape 3.5 and scale 20, in both arms.' : 'Weibull times. Shape 1 is a constant hazard, 1 / scale. The starting values are those of the study.';
  single = -1; press();
  if (['design', 'errors'].includes(name) || name === 'trial' && trial) { sliders(); result = null; asked++; $('work').classList.add('busy'); change(); }
}
function press() { $('one').setAttribute('aria-pressed', single >= 0); $('next').hidden = single < 0; }

async function check(text, chosen = {}) {
  try {
    const t = await post('/api/trial?' + new URLSearchParams({...chosen, smoother, hazards: from}), text, 'text/csv');
    trial = t; trialText = text;
    trialSettings = Object.fromEntries(Object.entries(t.settings).filter(([k, v]) => v !== null && k !== 'smoother'));
    problem('');
    const fill = (id, names, value) => { $(id).replaceChildren(...names.map(a => el('option', {value: a}, a))); $(id).value = value; };
    fill('control', t.allArms, t.arms[0]); fill('treated', t.allArms, t.arms[1]); fill('endpoint', t.endpoints, t.endpoint);
    $('endpoint-label').hidden = t.endpoints.length < 2;
    $('choices').hidden = false;
    $('read-note').textContent = t.note;
    open('trial');
  } catch (e) { problem(e.message); }
}
const chosen = () => ({control: $('control').value, treated: $('treated').value, endpoint: $('endpoint').value});
function save(name, content, type) {
  const a = el('a', {download: name});
  a.href = URL.createObjectURL(content instanceof Blob ? content : new Blob([content], {type}));
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 5000);
}
const csv = rows => rows.map(r => r.map(v => v ?? '').join(',')).join('\n') + '\n';
function picture() {
  const copy = $('hazards').cloneNode(true);
  copy.setAttribute('xmlns', 'http://www.w3.org/2000/svg'); copy.setAttribute('width', 900); copy.setAttribute('height', 380);
  copy.querySelectorAll('text').forEach(t => t.setAttribute('font-family', 'Helvetica, Arial, sans-serif') || t.setAttribute('font-size', 13));
  copy.prepend(Object.assign(document.createElementNS('http://www.w3.org/2000/svg', 'rect'), {}));
  const back = copy.firstChild; back.setAttribute('width', 900); back.setAttribute('height', 380); back.setAttribute('fill', '#fff');
  return new XMLSerializer().serializeToString(copy);
}
const EXPORTS = {
  csv: () => save('crossed-curves.csv', csv([BANDS.map(n => n.replaceAll(' %', '%').replaceAll(' ', '_')), ...bandRows()]), 'text/csv'),
  json: () => save('crossed-curves.json', JSON.stringify(result, null, 1), 'application/json'),
  errors: () => save('errors.csv', csv([['by', 'lower', 'upper', 'error', 'percent', 'trials'], ...result.controlByRisk.map(e => ['at risk', e.lower, e.upper, e.error, e.percent, e.trials]), ...result.controlByTime.map(e => ['time', e.lower, e.upper, e.error, e.percent, e.trials])]), 'text/csv'),
  svg: () => save('hazards.svg', picture(), 'image/svg+xml'),
  png: () => {
    const image = new Image(), canvas = el('canvas', {width: 1800, height: 760});
    image.onload = () => { canvas.getContext('2d').drawImage(image, 0, 0, 1800, 760); canvas.toBlob(b => save('hazards.png', b)); };
    image.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(picture());
  }};

function writeR() {
  const s = planned, fields = Object.entries(s).filter(([k, v]) => v !== undefined && !['curves', 'trials'].includes(k)).map(([k, v]) => `${k} = ${Array.isArray(v) ? `c(${v})` : v}`).join(', ') + `, smoother = "${smoother}"`;
  $('r-code').textContent = `library(httr2)
server <- "${location.origin}/api"

# Plan a trial: how often do the smoothed hazards cross by chance?
r <- request(server) |> req_url_path_append("simulate") |>
  req_body_json(list(${fields}, trials = 10000)) |>
  req_perform() |> resp_body_json(simplifyVector = TRUE)
c(r$rate, r$low, r$high)   # crossing rate and its 95 % interval
r$trusted                  # the rate, if the curves are read only while so many are at risk
r$controlByTime            # mean absolute errors, as in the study

# What would the log-rank test, the restricted mean time and the test of proportional hazards find?
p <- request(server) |> req_url_path_append("power") |>
  req_body_json(list(${fields}, trials = 10000)) |>
  req_perform() |> resp_body_json()
c(p$logRank, p$mean, p$changing)

# Check a trial: a data frame with the columns time, event and arm
trial <- read.csv(text = resp_body_string(req_perform(request(paste0(server, "/example")))))
mine <- request(server) |> req_url_path_append("trial") |>
  req_body_raw(paste(capture.output(write.csv(trial, row.names = FALSE)), collapse = "\\n"), "text/csv") |>
  req_perform() |> resp_body_json(simplifyVector = TRUE)
settings <- Filter(Negate(is.null), mine$settings)
settings$trials <- 10000
s <- request(server) |> req_url_path_append("simulate") |> req_body_json(settings) |>
  req_perform() |> resp_body_json(simplifyVector = TRUE)
s$asStrong / s$trials # share of simulated trials that cross at least as strongly as yours`;
}

document.querySelectorAll('nav button').forEach(b => { b.onclick = () => open(b.dataset.view); });
document.querySelectorAll('[data-export]').forEach(b => { b.onclick = () => result && EXPORTS[b.dataset.export](); });
PRESETS.forEach(([name], i) => $('preset').append(el('option', {value: i}, name)));
$('preset').onchange = () => { planned = {...STUDY, ...PRESETS[$('preset').value][1]}; open(view); };
$('smoother').onchange = () => { smoother = $('smoother').value; if (view === 'trial' && trial) check(trialText, chosen()); else { writeR(); open(view); } };
$('one').onclick = () => { single = single < 0 ? 0 : -1; press(); show(); };
$('next').onclick = () => { single++; show(); };
$('file').onchange = async e => { const f = e.target.files[0]; $('example-note').hidden = true; if (f) check(await f.text()); e.target.value = ''; };
$('example').onclick = async () => { await check(await (await fetch('/api/example')).text()); $('example-note').hidden = false; };
for (const [id, other, before] of [['control', 'treated', 0], ['treated', 'control', 1]]) $(id).onchange = () => { // choosing the other arm swaps them
  if ($(id).value === $(other).value) $(other).value = trial.arms[before];
  check(trialText, chosen());
};
$('hazards-from').onchange = () => { from = $('hazards-from').value; if (trial) check(trialText, chosen()); };
$('endpoint').onchange = () => check(trialText, chosen());
$('km').onclick = () => { classic = 'km'; drawClassic(); };
$('loglog').onclick = () => { classic = 'loglog'; drawClassic(); };
$('save').onclick = () => save('settings.json', JSON.stringify({...settings, smoother}, null, 1), 'application/json');
$('open').onchange = async e => {
  try {
    const s = JSON.parse(await e.target.files[0].text());
    if (['muhaz', 'bshazard'].includes(s.smoother)) smoother = $('smoother').value = s.smoother;
    planned = {...STUDY, ...Object.fromEntries(Object.entries(s).filter(([k, v]) => (typeof v === 'number' || ['starts', 'hazards'].includes(k) && Array.isArray(v)) && k !== 'trials' && k !== 'curves'))};
    open(view === 'trial' ? 'design' : view);
  } catch { problem('This file does not hold settings'); }
  e.target.value = '';
};
$('map-go').onclick = () => $('map-go').textContent === 'Stop' ? stopMap() : makeMap();
$('map-what').onchange = drawMap;
$('sweep-go').onclick = () => drawSweep();
$('sweep-csv').onclick = () => swept && save(`sweep-${swept.over}.csv`, csv([[swept.over, 'trials', 'crossed', 'rate', 'low', 'high', 'log_rank', 'changing_ratio'],
  ...swept.points.map(a => [a.value, a.trials, a.crossed, a.rate, a.low, a.high, a.logRank ?? '', a.changing ?? ''])]), 'text/csv');
$('map-csv').onclick = () => save('map.csv', csv([['patients', 'hazard_ratio', 'curves_cross', 'cross_with_50_at_risk', 'log_rank', 'restricted_mean', 'events'], ...[...map.cells.values()].map(c => [c.patients, c.ratio, c.cross, c.cross50, c.logRank, c.mean, c.events])]), 'text/csv');
$('report').onclick = () => result && report().catch(e => problem(e.message));
$('copy').onclick = () => navigator.clipboard.writeText($('r-code').textContent);

(async function start() {
  for (;;) {
    try {
      const s = await (await fetch('/api/status')).json();
      $('device').textContent = s.ready ? `Simulates on the ${s.device}` : s.problem ? '' : 'Preparing the simulation';
      if (s.problem) return problem('The simulation did not start: ' + s.problem);
      if (s.ready) break;
    } catch { $('device').textContent = 'No answer from the server'; }
    await new Promise(r => setTimeout(r, 250));
  }
  const code = await (await fetch('/api/code')).json();
  $('code').textContent = code.hazard + '\n\n' + code.cross + '\n\n' + code.spline;
  open(location.hash.slice(1) || 'design');
})();
