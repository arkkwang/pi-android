// Local DOM fixture only: no device, upstream service or credentials required.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
const overlay=readFileSync(new URL('../app/src/main/assets/pi-web-overlay.js',import.meta.url),'utf8');
const browser=await chromium.launch({headless:true,channel:'chrome'});
const context=await browser.newContext();
let release;
const requests=[];
// /api/agent/* 响应脚本：{status?,json?,gate?,abort?}；空则默认 2xx {success:true,data}；gate 延迟响应用于迟到响应场景
// /api/agent/* 响应脚本按路径指定：{status?,json?,gate?,abort?}；未指定路径默认 2xx {success:true,data}；gate 延迟响应用于迟到/交错场景
const agentSpecs={};
const agent=(path,spec)=>{agentSpecs[path]=spec;};
await context.route('http://fixture.test/**',async route=>{
  const url=route.request().url();
  requests.push(url);
  const path=new URL(url).pathname;
  if(path.startsWith('/api/agent/')) {
    const spec=agentSpecs[path]; delete agentSpecs[path];
    if(spec?.abort) return route.abort('failed');
    if(spec?.gate) await spec.gate;
    return route.fulfill({status:spec?.status||200,contentType:'application/json',body:JSON.stringify(spec?.json??{success:true,data:{}})});
  }
  if(path==='/submit') { await new Promise(r=>release=r); return route.fulfill({json:{success:true}}); }
  if(path==='/other-api') return route.fulfill({json:{success:true,data:{}}}); // 非 /api/agent 端点也返回合法业务成功，验证路径收敛而非响应形状
  return route.fulfill({contentType:'text/html',body:'<html><body><aside id="session-sidebar"></aside><textarea class="chat-input-textarea"></textarea></body></html>'});
});
const page=await context.newPage();
const errors=[];page.on('pageerror',e=>errors.push(e.message));
const poke=()=>page.evaluate(()=>{const n=document.createElement('span');document.body.append(n);n.remove();});
async function open(id,cwd='') {
  await page.goto('http://fixture.test/'+(cwd?'?cwd='+encodeURIComponent(cwd):''));
  await page.evaluate(id=>{
    window.__voiceProfileId=id;window.calls=[];
    window.VoiceNative={postMessage(raw){window.calls.push(JSON.parse(raw));}};
  },id);
  await page.evaluate(overlay);
  await state(id);
}
async function state(id, name=id) { await page.evaluate(({id,name})=>window.VoiceNative.onmessage({data:JSON.stringify({type:'state',profileId:id,profileName:name,defaultCwd:'/default'})}),{id,name}); }
async function calls() { return page.evaluate(()=>window.calls); }
async function injectTranscript(text, route) {
  await page.evaluate(({text,route})=>window.VoiceNative.onmessage({data:JSON.stringify({type:'transcript',text,route:route ?? location.href})}),{text,route});
}
async function postPrompt(path,message) {
  await page.evaluate(([path,message])=>fetch(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message})}),[path,message]);
  await page.waitForTimeout(50); // sent 在响应业务确认后异步上报
}
const sentCalls=async()=>(await calls()).filter(c=>c.type==='sent');
const sentTotal=async()=>(await calls()).filter(c=>c.type==='sent').length;
try {
  await open('a','/project-a');
  assert.equal(await page.evaluate(()=>localStorage.getItem('voice-overlay:a:target:v1')),'/project-a');
  assert.equal((await calls()).some(c=>c.type==='saveDefaults'),false,'route must not overwrite profile default');
  await page.locator('textarea').fill('keep this unsent');
  assert.equal(await page.locator('[data-voice-profiles]').count(),0,'profiles row removed from sidebar');
  await state('a','');
  assert.equal(await page.locator('[data-voice-settings]').textContent(),'PiAndroid 设置','settings row without profile name');
  await state('a');
  assert.equal(await page.locator('[data-voice-settings]').textContent(),'PiAndroid 设置 · a','settings row carries profile name');
  await page.locator('[data-voice-settings]').click();
  assert.deepEqual((await calls()).at(-1),{type:'openSettings',mayChangeConnection:false});
  assert.equal(await page.locator('textarea').inputValue(),'keep this unsent');
  await page.locator('textarea').fill('');
  // Results append only to the original composer and never create a recovery record.
  assert.equal(await page.locator('[data-voice-recover]').count(),0,'no recovery entry');
  await page.locator('textarea').fill('typed text');
  await injectTranscript('new recording');
  assert.equal(await page.locator('textarea').inputValue(),'typed text\nnew recording');
  const currentUrl=page.url();
  await injectTranscript('wrong session','http://fixture.test/?session=elsewhere');
  assert.equal(page.url(),currentUrl,'failed handoff never navigates');
  assert.equal(await page.locator('textarea').inputValue(),'typed text\nnew recording','failed handoff preserves current input');
  assert.equal((await calls()).at(-1).type,'notify','failed handoff reports an error');
  await page.locator('textarea').evaluate(e=>e.remove());
  await injectTranscript('missing composer');
  assert.equal((await calls()).at(-1).type,'notify','missing composer reports an error');
  await page.evaluate(()=>{const e=document.createElement('textarea');e.className='chat-input-textarea';document.body.append(e);});
  await poke();await page.waitForTimeout(50);
  assert.equal(await page.locator('textarea').inputValue(),'','late composer does not recover old text');
  const stored=await page.evaluate(()=>[...Object.values(localStorage),...Object.values(sessionStorage)].join(' '));
  for(const text of ['new recording','wrong session','missing composer'])assert.equal(stored.includes(text),false,'transcript never stored');
  // Older WebViews may still have a handoff key; the new overlay never consumes it.
  await page.evaluate(()=>sessionStorage.setItem('voice-overlay:a:handoff:v1',JSON.stringify({id:'old',text:'obsolete recording',cwd:'/project-a'})));
  await open('a','/project-a');
  assert.equal(await page.locator('textarea').inputValue(),'','reloaded overlay never restores a recording');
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
  await open('a');
  assert.equal(await page.locator('textarea').inputValue(),'');
  assert.equal(await page.evaluate(()=>localStorage.getItem('pi-web:last-open-by-workspace')),'private-workspace-a');
  await injectTranscript('ordinary recording');
  assert.equal(requests.some(url=>url.includes('/api/agent/new')),false,'transcription never submits');
  assert.equal((await calls()).some(c=>/Draft/.test(c.type)),false,'no persistence or recovery bridge calls');
  // 统一发送信号：同源 /api/agent prompt POST 且 2xx + success:true 才上报 sent；注入后编辑附带 original 供 diff 学习
  await page.locator('textarea').fill('');
  await injectTranscript('三神很好用');
  assert.equal(await page.locator('textarea').inputValue(),'三神很好用','transcript injected');
  await postPrompt('/api/agent/sess-main','session很好用');
  assert.deepEqual(await sentCalls(),[{type:'sent',text:'session很好用',original:'三神很好用'}],'edited injection carries original after business confirmation');
  await postPrompt('/api/agent/sess-main','第二条手动消息');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'第二条手动消息'},'no original without injection');
  const sentCount=await sentTotal();
  await page.evaluate(async()=>{ await fetch('/api/agent/sess-main',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'get_state'})}); });
  await page.evaluate(()=>{ void fetch('/api/agent/sess-main',{method:'POST'}); });
  await page.waitForTimeout(50);
  assert.equal(await sentTotal(),sentCount,'non-prompt mutations never report sent');
  // 失败重试：prompt 失败不消费基线（500 / 2xx 但 success:false / 网络中断），重试成功仍带 original
  let soFar=await sentTotal();
  await page.locator('textarea').fill('');
  await injectTranscript('失败保留基线');
  agent('/api/agent/sess-retry',{status:500,json:{success:false,error:'boom'}});
  await postPrompt('/api/agent/sess-retry','失败保留基线已编辑');
  assert.equal(await sentTotal(),soFar,'500 prompt never reports sent');
  agent('/api/agent/sess-retry',{json:{success:false}});
  await postPrompt('/api/agent/sess-retry','失败保留基线已编辑');
  assert.equal(await sentTotal(),soFar,'2xx but success:false is business failure, no sent');
  agent('/api/agent/sess-retry',{abort:true});
  await page.evaluate(async()=>{ try { await fetch('/api/agent/sess-retry',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message:'失败保留基线已编辑'})}); } catch {} });
  await page.waitForTimeout(50);
  assert.equal(await sentTotal(),soFar,'aborted prompt never reports sent');
  await postPrompt('/api/agent/sess-retry','失败保留基线已编辑');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'失败保留基线已编辑',original:'失败保留基线'},'retry after failures still carries original');
  // 并发迟到响应：旧请求只上报自己的快照，迟到成功/失败都不动新注入的基线
  await page.locator('textarea').fill('');
  await injectTranscript('第一段录音');
  let openGate; const gate=new Promise(r=>openGate=r);
  agent('/api/agent/sess-late',{gate});
  const lateFirst=page.evaluate(()=>fetch('/api/agent/sess-late',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message:'第一段录音已编辑'})}));
  await page.waitForTimeout(30);
  await injectTranscript('第二段录音');
  assert.equal(await page.locator('textarea').inputValue(),'第一段录音\n第二段录音','new recording lands while old prompt pending');
  openGate(); await lateFirst; await page.waitForTimeout(50);
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'第一段录音已编辑',original:'第一段录音'},'late success learns its own snapshot only');
  await postPrompt('/api/agent/sess-late','第一段录音\n第二段录音已编辑');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'第一段录音\n第二段录音已编辑',original:'第一段录音\n第二段录音'},'late success never touches newer injection baseline');
  await page.locator('textarea').fill('');
  await injectTranscript('迟到失败基线');
  let openFail; const failGate=new Promise(r=>openFail=r);
  agent('/api/agent/sess-late',{gate:failGate,status:500,json:{success:false}});
  const lateFail=page.evaluate(()=>fetch('/api/agent/sess-late',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message:'迟到失败基线已编辑'})}));
  await page.waitForTimeout(30);
  await injectTranscript('失败后新录音');
  openFail(); await lateFail; await page.waitForTimeout(50);
  await postPrompt('/api/agent/sess-late','迟到失败基线\n失败后新录音已编辑');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'迟到失败基线\n失败后新录音已编辑',original:'迟到失败基线\n失败后新录音'},'late failure keeps newer baseline, old snapshot not restored');
  // 三请求交错：注入推进 epoch，旧 claim 失败不得复活已被新认领取代的快照
  await page.locator('textarea').fill('');
  await injectTranscript('交错第一段');
  let race1Open; const race1Gate=new Promise(r=>race1Open=r);
  agent('/api/agent/sess-race1',{gate:race1Gate,status:500,json:{success:false}});
  const race1=page.evaluate(()=>fetch('/api/agent/sess-race1',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message:'交错第一段已编辑'})}));
  await page.waitForTimeout(30);
  await injectTranscript('交错第二段');
  let race2Open; const race2Gate=new Promise(r=>race2Open=r);
  agent('/api/agent/sess-race2',{gate:race2Gate});
  const race2=page.evaluate(()=>fetch('/api/agent/sess-race2',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message:'交错第一段\n交错第二段已编辑'})}));
  await page.waitForTimeout(30);
  race1Open(); await race1; await page.waitForTimeout(50);
  race2Open(); await race2; await page.waitForTimeout(50);
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'交错第一段\n交错第二段已编辑',original:'交错第一段\n交错第二段'},'second claim learns its own baseline');
  await postPrompt('/api/agent/sess-race3','交错后的全新消息');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'交错后的全新消息'},'failed old claim never revives after newer claim took over');
  // 用户主动清空重写：全选删除后重写的消息不带旧 original
  await page.locator('textarea').fill('');
  await injectTranscript('待清空的旧基线');
  const editor=page.locator('textarea');
  await editor.press(process.platform === 'darwin' ? 'Meta+a' : 'Control+a');
  await editor.press('Backspace');
  assert.equal(await editor.inputValue(),'','user actively cleared the textarea');
  await editor.fill('清空后重新手打的内容');
  await postPrompt('/api/agent/sess-main','清空后重新手打的内容');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'清空后重新手打的内容'},'cleared-then-retyped message carries no original');
  // 切换 route/session 同样使旧基线失效
  await page.locator('textarea').fill('');
  await injectTranscript('旧会话基线');
  await page.evaluate(()=>history.replaceState(null,'','/?session=switched-away'));
  await poke();await page.waitForTimeout(80);
  await page.locator('textarea').fill('新会话里手打的消息');
  await postPrompt('/api/agent/sess-main','新会话里手打的消息');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'新会话里手打的消息'},'session switch drops the old baseline');
  // 同一 task 内切 session 后立即 fetch：认领时同步核对绑定路由，不等 DOM 观察者
  await page.locator('textarea').fill('');
  await injectTranscript('旧路由快照');
  await page.evaluate(async()=>{
    history.replaceState(null,'','/?session=same-task-switch');
    await fetch('/api/agent/sess-task',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message:'同task切换后消息'})});
  });
  await page.waitForTimeout(50);
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'同task切换后消息'},'same-task session switch drops old baseline synchronously');
  // 路径收敛：非 /api/agent 端点的同形 prompt 请求不消费基线、不误报 sent
  soFar=await sentTotal();
  await page.locator('textarea').fill('');
  await injectTranscript('路径外基线');
  await postPrompt('/other-api','路径外消息');
  assert.equal(await sentTotal(),soFar,'non-agent prompt path never reports sent');
  await postPrompt('/api/agent/sess-main','路径外消息');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'路径外消息',original:'路径外基线'},'non-agent request does not consume the baseline');
  // 已有输入 + 多段录音追加：original 为整份编辑基线，而非最后一段
  await page.locator('textarea').fill('已有手打文字');
  await injectTranscript('第一段录音');
  await injectTranscript('第二段录音');
  const editingBaseline=await page.locator('textarea').inputValue();
  assert.equal(editingBaseline,'已有手打文字\n第一段录音\n第二段录音');
  await page.locator('textarea').fill('已有手打文字\n第一段录音已改\n第二段录音');
  await postPrompt('/api/agent/sess-multi',await page.locator('textarea').inputValue());
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'已有手打文字\n第一段录音已改\n第二段录音',original:editingBaseline},'original is the whole editing baseline, not the last segment');
  // 第一段手改后再录第二段：基线保留最初原文，此前手改仍在 diff 中可学习
  await page.locator('textarea').fill('');
  await injectTranscript('第一段原文');
  await page.locator('textarea').fill('第一段已改');
  await injectTranscript('第二段原文');
  await page.locator('textarea').fill('第一段已改\n第二段已改');
  await postPrompt('/api/agent/sess-keep','第一段已改\n第二段已改');
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'第一段已改\n第二段已改',original:'第一段原文\n第二段原文'},'baseline keeps original wording, earlier edits stay learnable');
  // 会话 ID 行：URL ?session= 变化后显示，点击发 copySessionId；无会话时不发
  // （fill 只改 value 属性不触发观察者；真实切换会话会重渲染页面，这里用真实 DOM 变化模拟）
  await page.evaluate(()=>history.replaceState(null,'','/?session=sess-1234abcd'));
  await poke();await page.waitForTimeout(80);
  const sessionRow=page.locator('[data-voice-session]');
  assert.equal(await sessionRow.count(),1,'session row injected exactly once');
  assert.ok((await sessionRow.textContent()).includes('sess-1234abcd'),'session row shows current id');
  await sessionRow.click();
  assert.deepEqual((await calls()).at(-1),{type:'copySessionId',id:'sess-1234abcd'});
  await page.evaluate(()=>history.replaceState(null,'','/'));
  await poke();await page.waitForTimeout(80);
  assert.ok((await sessionRow.textContent()).includes('尚未创建'),'session row falls back without session');
  await sessionRow.click();
  assert.equal((await calls()).at(-1).type,'notify','tap without session only notifies');
  // 业务确认（响应体解析）在途也计入切换闸门，且不改变原 fetch 返回时机
  await page.evaluate(()=>{
    window.__jsonGate=new Promise(r=>{window.__jsonOpen=r;});
    const orig=Response.prototype.json;
    Response.prototype.json=function(...args){return window.__jsonGate.then(()=>orig.apply(this,args));};
    window.__jsonRestore=()=>{Response.prototype.json=orig;};
  });
  await page.locator('textarea').fill('');
  await injectTranscript('闸门基线');
  const gatedConfirm=page.evaluate(()=>fetch('/api/agent/sess-gate',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({type:'prompt',message:'闸门基线已编辑'})}));
  await gatedConfirm; // 响应已按原时机返回，业务 body 解析挂在闸上
  await page.locator('textarea').fill('');
  await page.locator('[data-voice-settings]').click();
  assert.deepEqual((await calls()).at(-1),{type:'openSettings',mayChangeConnection:false},'body-parse window blocks connection change');
  await page.evaluate(()=>window.__jsonOpen());
  await page.waitForTimeout(50);
  await page.evaluate(()=>window.__jsonRestore());
  assert.deepEqual((await sentCalls()).at(-1),{type:'sent',text:'闸门基线已编辑',original:'闸门基线'},'sent reported once body confirmation completes');
  await page.locator('[data-voice-settings]').click();
  assert.deepEqual((await calls()).at(-1),{type:'openSettings',mayChangeConnection:true},'gate released after confirmation');
  assert.deepEqual(errors,[]);
  console.log('PROFILE_OVERLAY_PASS: unsent guard, settings access, mutation/late-submit guard, profile isolation, sidebar rows, direct transcript delivery, wrong-route/missing-composer errors, no persistence or recovery, business-confirmed sent signal with failure retry, late-response isolation, three-request interleave, active-clear/route-switch/same-task-route invalidation, endpoint convergence, whole-baseline original with preserved earlier edits, confirm-window switch gate');
} finally { await browser.close(); }
