// Local DOM fixture only: no device, upstream service or credentials required.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
const overlay=readFileSync(new URL('../app/src/main/assets/pi-web-overlay.js',import.meta.url),'utf8');
const browser=await chromium.launch({headless:true,channel:'chrome'});
const context=await browser.newContext();
let release;
const requests=[];
await context.route('http://fixture.test/**',async route=>{
  requests.push(route.request().url());
  if(route.request().url().endsWith('/submit')) { await new Promise(r=>release=r); return route.fulfill({json:{success:true}}); }
  return route.fulfill({contentType:'text/html',body:'<html><body><aside id="session-sidebar"></aside><textarea class="chat-input-textarea"></textarea></body></html>'});
});
const page=await context.newPage();
const errors=[];page.on('pageerror',e=>errors.push(e.message));
async function open(id,cwd='') {
  await page.goto('http://fixture.test/'+(cwd?'?cwd='+encodeURIComponent(cwd):''));
  await page.evaluate(id=>{
    window.__voiceProfileId=id;window.calls=[];
    window.VoiceNative={postMessage(raw){const value=JSON.parse(raw);window.calls.push(value);
      if(value.type==='saveDraft') queueMicrotask(()=>window.VoiceNative.onmessage({data:JSON.stringify({type:'draftSaved',id:value.draft.id})}));
    }};
  },id);
  await page.evaluate(overlay);
  await state(id);
}
async function state(id) { await page.evaluate(id=>window.VoiceNative.onmessage({data:JSON.stringify({type:'state',profileId:id,profileName:id,defaultCwd:'/default'})}),id); }
async function calls() { return page.evaluate(()=>window.calls); }
try {
  await open('a','/project-a');
  assert.equal(await page.evaluate(()=>localStorage.getItem('voice-overlay:a:target:v1')),'/project-a');
  assert.equal((await calls()).some(c=>c.type==='saveDefaults'),false,'route must not overwrite profile default');
  await page.locator('textarea').fill('keep this unsent');
  assert.equal(await page.locator('[data-voice-profiles]').count(),0,'profiles row removed from sidebar');
  assert.equal(await page.locator('[data-voice-settings]').textContent(),'语音助手设置 · a','settings row carries profile name');
  await page.locator('[data-voice-settings]').click();
  assert.deepEqual((await calls()).at(-1),{type:'openSettings',mayChangeConnection:false});
  assert.equal(await page.locator('textarea').inputValue(),'keep this unsent');
  await page.locator('textarea').fill('');
  // 恢复行：无草稿隐藏，有草稿才出现，点击发送 recoverDraft，清除后再次隐藏
  assert.equal(await page.locator('[data-voice-recover]').isHidden(),true,'recover hidden without draft');
  await page.evaluate(()=>window.VoiceNative.onmessage({data:JSON.stringify({type:'state',profileName:'a',draft:{id:'d1',text:'pending text',cwd:'/project-a',mode:'replace'}})}));
  assert.equal(await page.locator('[data-voice-recover]').isVisible(),true,'recover visible with draft');
  assert.equal(await page.locator('[data-voice-recover]').textContent(),'有未发出的录音，点击填入输入框');
  await page.locator('[data-voice-recover]').click();
  assert.deepEqual((await calls()).at(-1),{type:'recoverDraft'});
  await page.evaluate(()=>window.VoiceNative.onmessage({data:JSON.stringify({type:'draft',draft:{id:'d1',text:'pending text',cwd:'/project-a',mode:'replace',autoSend:false}})}));
  assert.equal(await page.locator('textarea').inputValue(),'pending text','recovered text injected into input');
  await page.evaluate(id=>window.VoiceNative.onmessage({data:JSON.stringify({type:'draftCleared',id})}),'d1');
  assert.equal(await page.locator('[data-voice-recover]').isHidden(),true,'row hides on draftCleared, no dead button');
  await state('a');await page.locator('textarea').fill('');
  await page.evaluate(()=>{void fetch('/submit',{method:'POST'});});
  await page.waitForTimeout(30);
  await page.locator('[data-voice-settings]').click();
  assert.deepEqual((await calls()).at(-1),{type:'openSettings',mayChangeConnection:false},'in-flight mutation blocks connection change');
  release();await page.waitForTimeout(100);
  await page.locator('[data-voice-settings]').click();
  assert.deepEqual((await calls()).at(-1),{type:'openSettings',mayChangeConnection:true});
  assert.equal(await page.evaluate(async()=>{try{await fetch('/submit',{method:'POST'});return false;}catch{return true;}}),true,'transition prevents late submit');
  await page.evaluate(()=>{localStorage.setItem('pi-web:last-open-by-workspace','private-workspace-a');sessionStorage.setItem('pi-web:tab-open-session','private-session-a');});
  await open('b','/project-b');
  assert.equal(await page.evaluate(()=>localStorage.getItem('pi-web:last-open-by-workspace')),null);
  assert.equal(await page.evaluate(()=>sessionStorage.getItem('pi-web:tab-open-session')),null);
  assert.equal(await page.evaluate(()=>localStorage.getItem('voice-overlay:a:target:v1')),'/project-a');
  assert.equal(await page.evaluate(()=>localStorage.getItem('voice-overlay:b:target:v1')),'/project-b');
  // A same-origin previous profile's pending restore must not inject into B.
  await page.evaluate(()=>sessionStorage.setItem('voice-overlay:a:handoff:v1',JSON.stringify({id:'old-a',text:'private A',cwd:'/project-a'})));
  await open('b');
  assert.equal(await page.locator('textarea').inputValue(),'');
  assert.ok(await page.evaluate(()=>sessionStorage.getItem('voice-overlay:a:handoff:v1')));
  await open('a');
  assert.equal(await page.locator('textarea').inputValue(),'private A');
  assert.equal((await calls()).some(c=>c.type==='clearDraft'&&c.id==='old-a'),true);
  assert.equal(await page.evaluate(()=>localStorage.getItem('pi-web:last-open-by-workspace')),'private-workspace-a');
  await page.locator('textarea').fill('');
  await page.evaluate(()=>window.VoiceNative.onmessage({data:JSON.stringify({type:'draft',draft:{id:'empty-cwd',cwd:'',text:'retain without destination',autoSend:true}})}));
  await page.waitForTimeout(50);
  assert.equal(requests.some(url=>url.includes('/api/agent/new')),false,'empty cwd never submits');
  assert.equal(await page.locator('textarea').inputValue(),'retain without destination');
  assert.ok((await calls()).some(c=>c.type==='saveDraft'&&c.draft.id==='empty-cwd'&&c.draft.autoSend===false));
  assert.deepEqual(errors,[]);
  console.log('PROFILE_OVERLAY_PASS: unsent guard, settings access, mutation/late-submit guard, same-origin profile target and restore isolation, sidebar footer rows');
} finally { await browser.close(); }
