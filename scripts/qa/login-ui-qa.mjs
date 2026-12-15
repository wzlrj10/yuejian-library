import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const origin = 'http://127.0.0.1:5173';
const output = new URL('../../data/qa/', import.meta.url);
await mkdir(output, { recursive: true });
const profile = await mkdtemp(join(tmpdir(), 'campus-login-qa-'));
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--headless=new', '--no-first-run', '--no-default-browser-check', '--disable-gpu',
  '--remote-debugging-port=0', '--user-data-dir=' + profile, 'about:blank',
], { windowsHide: true, stdio: 'ignore' });
let ws;
const waitFor = async (action, name) => {
  for (let i = 0; i < 110; i++) {
    const result = await Promise.resolve().then(action).catch(() => false);
    if (result) return result;
    await delay(100);
  }
  throw Error('Timed out: ' + name);
};

try {
  const [port] = (await waitFor(() => readFile(join(profile, 'DevToolsActivePort'), 'utf8'), 'Chrome startup')).trim().split(/\r?\n/);
  const pages = await (await fetch('http://127.0.0.1:' + port + '/json/list')).json();
  ws = new WebSocket(pages.find(page => page.type === 'page').webSocketDebuggerUrl);
  await new Promise((resolve, reject) => { ws.onopen = resolve; ws.onerror = reject; });
  let serial = 0;
  const pending = new Map(), exceptions = [];
  ws.onmessage = ({ data }) => {
    const m = JSON.parse(data);
    if (m.id) {
      const [resolve, reject] = pending.get(m.id);
      pending.delete(m.id);
      if (m.error) reject(Error(m.error.message)); else resolve(m.result);
    } else if (m.method === 'Runtime.exceptionThrown') exceptions.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
  };
  const call = (method, params = {}) => new Promise((resolve, reject) => {
    pending.set(++serial, [resolve, reject]);
    ws.send(JSON.stringify({ id: serial, method, params }));
  });
  const run = async (expression) => {
    const r = await call('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
    if (r.exceptionDetails) throw Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text);
    return r.result.value;
  };
  const viewport = (width, height) => call('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
  const shot = async path => {
    const { data } = await call('Page.captureScreenshot', { format: 'png' });
    await writeFile(path, Buffer.from(data, 'base64'));
  };
  await call('Page.enable');
  await call('Runtime.enable');
  await viewport(1440, 900);
  await call('Page.navigate', { url: origin + '/login' });
  await waitFor(() => run("document.querySelector('h1')?.textContent === '读者登录' && document.querySelector('.auth-art')?.naturalWidth === 1700"), 'new login page');
  await run('document.fonts.ready.then(() => true)');
  assert.equal(await run("document.querySelector('.auth-topline a').getAttribute('href')"), '/');
  assert.equal(await run("document.querySelector('.auth-help').textContent.trim()"), '忘记密码？请联系图书馆工作人员。');
  await delay(240);
  await shot(new URL('login-desktop-qa.png', output));

  for (const [width, height] of [[1440, 900], [1280, 720], [1024, 768]]) {
    await viewport(width, height);
    const layout = await run("JSON.stringify({overflow: document.documentElement.scrollWidth > innerWidth, card: document.querySelector('.auth-layout').getBoundingClientRect().width, cardBottom: document.querySelector('.auth-layout').getBoundingClientRect().bottom, button: document.querySelector('.auth-submit').getBoundingClientRect().bottom, toggle: document.querySelector('.password-box button').getBoundingClientRect().height, columns: getComputedStyle(document.querySelector('.auth-layout')).gridTemplateColumns})").then(JSON.parse);
    assert.equal(layout.overflow, false);
    assert.ok(layout.button < height, 'submit below the fold at ' + width);
    assert.ok(layout.toggle >= 44);
    assert.ok(layout.cardBottom < height, 'card below the fold at ' + width);
    console.log(width + '×' + height, layout);
    if (width === 1280) await shot(new URL('login-compact-desktop-qa.png', output));
  }
  await viewport(1440, 900);
  await call('Page.navigate', { url: origin + '/catalog?query=Python' });
  await waitFor(() => run("location.pathname === '/login' && document.querySelector('.auth-intro')?.textContent.includes('馆藏检索')"), 'protected destination');
  await run("document.querySelector('#auth-username').focus()");
  const tab = async () => {
    for (const type of ['keyDown', 'keyUp']) await call('Input.dispatchKeyEvent', { type, key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 });
  };
  await tab();
  assert.equal(await run('document.activeElement.name'), 'password');
  await tab();
  assert.equal(await run("document.activeElement.getAttribute('aria-label')"), '显示密码');
  assert.equal(await run("document.querySelector('[name=password]').autocomplete"), 'current-password');
  await run("document.activeElement.click(); true");
  assert.equal(await run("document.querySelector('[name=password]').type"), 'text');
  await run("document.activeElement.click(); true");
  assert.equal(await run("document.querySelector('[name=password]').type"), 'password');
  await tab();
  assert.equal(await run("document.activeElement.type"), 'submit');
  await run("document.querySelector('[name=username]').value='qa-nonexistent-reader'; document.querySelector('[name=password]').value='incorrect-test-password'; document.querySelector('#auth-form').requestSubmit(); true");
  await waitFor(() => run("document.activeElement.matches('.feedback') && document.activeElement.textContent.includes('账号或密码不正确')"), 'invalid form feedback and focus');
  const [username, password] = process.argv.slice(2);
  if (username && password) {
    await run('document.querySelector("[name=username]").value=' + JSON.stringify(username) + '; document.querySelector("[name=password]").value=' + JSON.stringify(password) + '; document.querySelector("#auth-form").requestSubmit(); true');
    await waitFor(() => run("location.pathname === '/catalog' && location.search === '?query=Python' && document.querySelector('.profile-link')"), 'valid demo login and exact return address');
    const logout = await run('(async()=>{const t=await fetch("/api/auth/csrf").then(r=>r.json());return (await fetch("/api/auth/logout",{method:"POST",headers:{[t.headerName]:t.token}})).status})()');
    assert.equal(logout, 204);
    console.log('Valid login and redirect passed.');
  }
  await call('Page.addScriptToEvaluateOnNewDocument', { source: "const liveFetch=window.fetch; window.fetch=(path, options)=>path==='/api/auth/options'?Promise.resolve(new Response(JSON.stringify({registrationEnabled:true}),{headers:{'Content-Type':'application/json'}})):liveFetch(path,options)" });
  await call('Page.navigate', { url: origin + '/login?next=%2Fcatalog%3Fquery%3DPython' });
  await waitFor(() => run("document.querySelector('.auth-swap')?.textContent.includes('学生注册')"), 'registration enabled flag');
  await run("document.querySelector('.auth-swap').click(); true");
  await waitFor(() => run("document.querySelector('h1')?.textContent === '学生注册' && document.querySelector('#auth-password-rule')"), 'registration form');
  assert.equal(await run("new URLSearchParams(location.search).get('next')"), '/catalog?query=Python');
  assert.equal(await run("document.querySelector('[name=password]').getAttribute('aria-describedby')"), 'auth-password-rule');
  assert.equal(await run("document.querySelector('[name=password]').autocomplete"), 'new-password');
  await run("document.querySelector('.auth-swap').click(); true");
  await waitFor(() => run("document.querySelector('h1')?.textContent === '读者登录'"), 'return to login');
  assert.equal(await run("new URLSearchParams(location.search).get('next')"), '/catalog?query=Python');
  console.log('Registration navigation passed with mocked options; no account created.');
  assert.deepEqual(exceptions, []);
  console.log('Desktop layout, keyboard flow, password visibility and login error passed.');
} finally {
  ws?.close();
  chrome.kill();
  await rm(profile, { recursive: true, force: true, maxRetries: 4, retryDelay: 250 }).catch(() => {});
}
