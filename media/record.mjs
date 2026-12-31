// Records the page at real speed: node 22 or newer, Chrome and ffmpeg. The app must run on port 8109.
import {spawn, execFileSync} from 'node:child_process';
import {mkdirSync, rmSync, writeFileSync} from 'node:fs';
const dir = 'target/frames';
rmSync(dir, {recursive: true, force: true}); mkdirSync(dir, {recursive: true});
const chrome = spawn('google-chrome', ['--headless=new', '--remote-debugging-port=9333', '--user-data-dir=' + process.cwd() + '/target/chrome', '--window-size=1280,800', '--hide-scrollbars', '--no-first-run', 'about:blank'], {stdio: 'ignore'});
const wait = ms => new Promise(r => setTimeout(r, ms));
let page;
for (let i = 0; i < 50 && !page; i++) { await wait(200); try { page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(t => t.type === 'page'); } catch {} }
const socket = new WebSocket(page.webSocketDebuggerUrl);
await new Promise(r => { socket.onopen = r; });
let id = 0; const open = new Map(), frames = [];
const send = (method, params = {}) => new Promise(r => { open.set(++id, r); socket.send(JSON.stringify({id, method, params})); });
socket.onmessage = m => {
  const d = JSON.parse(m.data);
  if (d.id) { open.get(d.id)?.(d.result); open.delete(d.id); }
  if (d.method === 'Page.screencastFrame') {
    const name = `${String(frames.length).padStart(5, '0')}.jpg`;
    writeFileSync(`${dir}/${name}`, Buffer.from(d.params.data, 'base64'));
    frames.push([name, d.params.metadata.timestamp]);
    send('Page.screencastFrameAck', {sessionId: d.params.sessionId});
  }
};
const run = code => send('Runtime.evaluate', {expression: `(async () => { ${code} })()`, awaitPromise: true});
await send('Emulation.setDeviceMetricsOverride', {width: 1280, height: 800, deviceScaleFactor: 1, mobile: false});
await send('Page.enable');
await send('Page.navigate', {url: 'http://localhost:8109/#trial'});
await wait(1500);
await run(`const dot = document.createElement('div'); dot.id = 'dot'; dot.style.cssText = 'position:fixed;z-index:99;width:18px;height:18px;margin:-9px;border-radius:50%;background:#19202899;pointer-events:none;left:640px;top:500px;transition:all .6s ease'; document.body.append(dot);
 window.go = async e => { const b = e.getBoundingClientRect(); dot.style.left = b.x + b.width / 2 + 'px'; dot.style.top = b.y + b.height / 2 + 'px'; await new Promise(r => setTimeout(r, 700)); };
 window.press2 = async s => { const e = document.querySelector(s); await go(e); e.click(); };
 window.slide = async (name, to) => { const e = document.querySelector('input[type=range][aria-label="' + name + '"]'); await go(e); const from = +e.value; for (let i = 1; i <= 60; i++) { e.value = from + (to - from) * i / 60; e.oninput(); await new Promise(r => setTimeout(r, 35)); } };
 window.roll = async y => { const from = scrollY; for (let i = 1; i <= 30; i++) { scrollTo(0, from + (y - from) * i / 30); await new Promise(r => setTimeout(r, 16)); } };`);
const still = async name => writeFileSync(`media/${name}.png`, Buffer.from((await send('Page.captureScreenshot', {format: 'png'})).data, 'base64'));
await send('Page.startScreencast', {format: 'jpeg', quality: 92, everyNthFrame: 1});
await wait(700);
await run(`await press2('#example')`); await wait(4500);
await still('check');
await run(`await roll(330)`); await wait(1500);
await run(`await press2('#one')`); await wait(900);
for (let i = 0; i < 4; i++) { await run(`document.querySelector('#next').click(); await go(document.querySelector('#next'))`); await wait(500); }
await run(`await roll(0); await press2('[data-view=design]')`); await wait(2200);
await run(`await slide('Patients per arm', 150)`); await wait(1500);
await still('plan');
await run(`await slide('Hazard ratio', 0.45)`); await wait(1500);
await run(`await roll(420)`); await wait(2500);
await run(`await roll(0)`);
await run(`await press2('[data-view=validation]')`); await wait(2500);
await send('Page.stopScreencast'); await wait(300);
frames.push([frames.at(-1)[0], frames.at(-1)[1] + 0.5]);
writeFileSync(`${dir}/list.txt`, frames.map(([n, t], i) => `file '${n}'\nduration ${i + 1 < frames.length ? Math.max(0.001, frames[i + 1][1] - t).toFixed(4) : 0.1}`).join('\n'));
socket.close(); chrome.kill();
const ff = (...a) => execFileSync('ffmpeg', ['-y', '-loglevel', 'error', ...a]);
ff('-f', 'concat', '-i', `${dir}/list.txt`, '-vf', 'fps=30,format=yuv420p', '-c:v', 'libx264', '-crf', '20', '-movflags', '+faststart', 'media/crossed-curves.mp4');
ff('-i', 'media/crossed-curves.mp4', '-vf', 'fps=10,scale=900:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=96[p];[b][p]paletteuse=dither=none', 'media/crossed-curves.gif');
console.log(frames.length, 'frames');
process.exit(0);
