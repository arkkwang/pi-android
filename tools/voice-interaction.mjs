// Local public-DOM contract tests: no real server, microphone, credentials or agent prompts.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
const overlay = readFileSync(new URL('../app/src/main/assets/pi-web-overlay.js', import.meta.url), 'utf8');
const browser = await chromium.launch({ headless: true, channel: 'chrome' });
const context = await browser.newContext();
const page = await context.newPage();
const errors = [];
page.on('pageerror', e => errors.push(e.message));
await context.route('http://voice.test/**', route => route.fulfill({ contentType: 'text/html; charset=utf-8', body:
  '<html><body><aside id="session-sidebar"></aside><fieldset class="chat-input-shell"><textarea class="chat-input-textarea"></textarea><button aria-label="发送" disabled>发送</button></fieldset></body></html>' }));
const deliver = value => page.evaluate(value => window.VoiceNative.onmessage({ data: JSON.stringify(value) }), value);
const events = () => page.evaluate(() => window.events);
const clicks = () => page.evaluate(() => window.sends);
async function open() {
  await page.goto('http://voice.test/?cwd=%2Fproject');
  await page.evaluate(() => {
    window.events = []; window.sends = [];
    window.EventSource = class extends EventTarget {
      constructor(url) { super(); this.url = url; window.testStream = this; }
      emit(value) { this.dispatchEvent(new MessageEvent('message', { data: JSON.stringify(value) })); }
    };
    window.VoiceNative = { postMessage: raw => window.events.push(JSON.parse(raw)) };
    const editor = document.querySelector('textarea'), button = document.querySelector('button');
    // A DOM input event updates the frontend's send state, as ChatInput.onChange does.
    editor.addEventListener('input', () => { button.disabled = !editor.value.trim(); });
    button.onclick = () => window.sends.push(editor.value);
  });
  await page.evaluate(overlay);
  await deliver({ type: 'state', profileId: 'test', defaultCwd: '/project' });
}
try {
  await open();
  assert.ok((await events()).some(e => e.type === 'composerReady'));
  await page.evaluate(() => {
    const stream = new EventSource('/api/agent/test-session/events?holder=fixture');
    stream.emit({ type: 'agent_start' });
    stream.emit({ type: 'agent_settled' }); // not yet the end of the logical prompt
    stream.emit({ type: 'prompt_done' });
    stream.emit({ type: 'prompt_done' });
    stream.emit({ type: 'agent_start' });
    stream.emit({ type: 'prompt_done', aborted: true });
    stream.emit({ type: 'agent_start' });
    stream.emit({ type: 'prompt_error' });
    stream.emit({ type: 'prompt_done' });
  });
  assert.deepEqual((await events()).filter(e => e.type === 'agentCompleted'),
    [{ type: 'agentCompleted', id: 'test-session' }], 'successful prompts notify once; aborted or failed runs do not');
  const hint = await page.locator('[data-voice-hint]').textContent();
  assert.ok(hint.includes('停顿 2 秒自动结束') && !hint.includes('松开后'));
  await page.locator('textarea').dispatchEvent('pointerdown', { pointerType: 'touch', isPrimary: true, clientX: 20, clientY: 20 });
  await page.waitForTimeout(550);
  await page.locator('textarea').dispatchEvent('pointerup', { pointerType: 'touch', isPrimary: true });
  assert.equal((await events()).filter(e => e.type === 'startRecording').length, 1, 'long press starts once; release is not a send');
  assert.deepEqual(await clicks(), []);

  await page.locator('textarea').fill('已有内容');
  await deliver({ type: 'transcript', text: '识别文字', route: page.url() });
  assert.equal(await page.locator('textarea').inputValue(), '已有内容\n识别文字');
  assert.deepEqual(await clicks(), [], 'fill is never a send');
  await page.locator('textarea').fill('修改后的文字');
  await deliver({ type: 'transcript', text: '补充口述', route: page.url(), submit: true });
  await page.waitForTimeout(50);
  assert.deepEqual(await clicks(), ['修改后的文字\n补充口述'], 'explicit send uses the existing frontend control and whole composer');

  await open();
  await deliver({ type: 'transcript', text: '发一次', route: page.url(), submit: true });
  await page.waitForTimeout(50);
  assert.deepEqual(await clicks(), ['发一次']);
  await deliver({ type: 'state', profileId: 'test' });
  assert.equal((await clicks()).length, 1, 'state notifications cannot replay a send');

  await open();
  await page.locator('button[aria-label="发送"]').evaluate(button => button.remove());
  await deliver({ type: 'transcript', text: '保留在输入框', route: page.url(), submit: true });
  await page.waitForTimeout(50);
  assert.deepEqual(await clicks(), []);
  assert.equal(await page.locator('textarea').inputValue(), '保留在输入框');
  assert.ok((await events()).some(e => e.type === 'notify' && e.message.includes('无法发送')));

  await open();
  await page.locator('fieldset').evaluate(e => e.disabled = true);
  await deliver({ type: 'transcript', text: '等待编辑', route: page.url(), submit: true });
  await page.waitForTimeout(50);
  assert.deepEqual(await clicks(), [], 'disabled composer must not submit');

  await open();
  await page.evaluate(() => {
    window.VoiceNative.onmessage({ data: JSON.stringify({ type: 'transcript', text: '原文', route: location.href, submit: true }) });
    history.replaceState({}, '', '?session=other');
  });
  await page.waitForTimeout(50);
  assert.deepEqual(await clicks(), [], 'route change before the click invalidates send');

  await open();
  await page.evaluate(() => {
    window.VoiceNative.onmessage({ data: JSON.stringify({ type: 'transcript', text: '原文', route: location.href, submit: true }) });
    document.querySelector('textarea').value = '用户的新修改';
  });
  await page.waitForTimeout(50);
  assert.deepEqual(await clicks(), [], 'editing during delivery revokes automatic click');
  assert.equal(await page.locator('textarea').inputValue(), '用户的新修改');

  await open();
  await deliver({ type: 'transcript', text: '不应出现在其他页面', route: 'http://voice.test/?session=other', submit: true });
  assert.equal(await page.locator('textarea').inputValue(), '');
  assert.deepEqual(await clicks(), []);
  await page.locator('textarea').fill('不要覆盖');
  await deliver({ type: 'transcript', text: '外部录音', route: page.url(), requireEmpty: true });
  assert.equal(await page.locator('textarea').inputValue(), '不要覆盖');
  await deliver({ type: 'prepareComposer', token: 'capture-a' });
  assert.deepEqual((await events()).at(-1), { type: 'composerNavigation', token: 'capture-a', allowed: false });
  await page.locator('textarea').fill('');
  await deliver({ type: 'prepareComposer', token: 'capture-a' });
  assert.deepEqual((await events()).at(-1), { type: 'composerNavigation', token: 'capture-a', allowed: true });
  await deliver({ type: 'transcript', text: '旧页面不能再接收', route: page.url() });
  assert.equal(await page.locator('textarea').inputValue(), '', 'navigation gate rejects late handoffs');

  await open();
  await deliver({ type: 'transcript', text: '外部录音可修改', route: page.url(), requireEmpty: true });
  assert.equal(await page.locator('textarea').inputValue(), '外部录音可修改');
  assert.deepEqual(await clicks(), []);
  const stored = await page.evaluate(() => [...Object.values(localStorage), ...Object.values(sessionStorage)].join(' '));
  assert.ok(!stored.includes('外部录音可修改'), 'handoff is not saved');
  assert.deepEqual(errors, []);
  console.log('VOICE_INTERACTION_PASS');
} finally { await browser.close(); }
