// Isolated rendering probe. All API requests are fixtures; never runs a model.
import { chromium } from 'playwright';
import assert from 'node:assert/strict';
import {fileURLToPath} from 'node:url';
import { mkdirSync, writeFileSync } from 'node:fs';
const origin=process.env.PI_WEB_URL || 'http://127.0.0.1:30141';
const output='test-results/voice-overlay';mkdirSync(output,{recursive:true});
const browser=await chromium.launch({headless:true,channel:'chrome'});
const context=await browser.newContext({viewport:{width:349,height:597},locale:'zh-CN',serviceWorkers:'block'});
// Reuse the authenticated device session only in memory; never print or save cookies.
const debugPages=await (await fetch((process.env.CDP_URL || 'http://127.0.0.1:9225')+'/json/list')).json();
const device=debugPages.find(p=>p.type==='page'&&new URL(p.url).port===new URL(origin).port);
if(!device)throw Error('Open original Pi Web in the installed app first');
const socket=new WebSocket(device.webSocketDebuggerUrl);await new Promise((r,j)=>{socket.onopen=r;socket.onerror=j});
const cookies=await new Promise(resolve=>{socket.onmessage=e=>{const r=JSON.parse(e.data);if(r.id===1)resolve(r.result.cookies)};socket.send(JSON.stringify({id:1,method:'Network.getCookies',params:{urls:[device.url]}}))});socket.close();
await context.addCookies(cookies.filter(c=>c.name==='pi_web_session').map(c=>({name:c.name,value:c.value,domain:new URL(origin).hostname,path:'/',httpOnly:true,secure:false})));
const calls=[],errors=[],unhandled=[];
const cwd='D:/voice-spike-fixture';const sid='voice-fixture-session';const now=Date.now();
const usage={input:10,output:20,cacheRead:0,cacheWrite:0,totalTokens:30,cost:{input:0,output:0,cacheRead:0,cacheWrite:0,total:0}};
const assistant=content=>({role:'assistant',content,api:'openai-completions',provider:'fixture',model:'fixture-model',usage,stopReason:'stop',timestamp:now});
const image='iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aL1sAAAAASUVORK5CYII=';
const messages=[
 {role:'user',content:[{type:'text',text:'请整理语音助手的交互说明。'},{type:'image',source:{type:'base64',data:image,media_type:'image/png'}}],timestamp:now},
 assistant([{type:'thinking',thinking:'FIXTURE_THINKING：先检查现有流程。'},{type:'text',text:'准备读取并修改说明。'},{type:'toolCall',toolCallId:'tool-read',toolName:'read',input:{path:'notes.md'}}]),
 {role:'toolResult',toolCallId:'tool-read',toolName:'read',content:[{type:'text',text:'FIXTURE_READ_RESULT：现有录音交互说明'}],isError:false,timestamp:now},
 assistant([{type:'toolCall',toolCallId:'tool-edit',toolName:'edit',input:{path:'notes.md',oldText:'立即发送',newText:'确认草稿后发送'}}]),
 {role:'toolResult',toolCallId:'tool-edit',toolName:'edit',content:[{type:'text',text:'FIXTURE_EDIT_RESULT'}],details:{diff:'-1 立即发送\n+1 确认草稿后发送',firstChangedLine:1},isError:false,timestamp:now},
 assistant([{type:'toolCall',toolCallId:'tool-error',toolName:'bash',input:{command:'fixture-command'}}]),
 {role:'toolResult',toolCallId:'tool-error',toolName:'bash',content:[{type:'text',text:'FIXTURE_ERROR：演示命令失败'}],isError:true,timestamp:now},
 assistant([{type:'text',text:'# 已整理\n\n**FIXTURE_FINAL**：先确认草稿，再执行任务。\n\n```js\nconst approved = true;\n```\n\n| 状态 | 下一步 |\n| --- | --- |\n| 草稿 | 确认 |'}])
];
const session={id:sid,path:'fixture.jsonl',cwd,created:new Date(now).toISOString(),modified:new Date(now).toISOString(),messageCount:messages.length,firstMessage:'交互说明',name:'语音复用探针'};
const historySessions=[session,...Array.from({length:999},(_,i)=>({...session,id:`history-${i}`,name:`FIXTURE_HISTORY_${String(i).padStart(4,'0')}`,firstMessage:'history fixture',messageCount:1}))];
let running=false;
const agentState=()=>({sessionId:sid,isStreaming:running,isPromptRunning:running,isCompacting:false,model:{id:'fixture-model',provider:'fixture'},thinkingLevel:'off',messages:[],queuedMessages:{steering:[],followUp:[]}});
await context.addInitScript(()=>{
 localStorage.setItem('pi-locale','zh-CN');
 window.__voiceStreams=[];
 window.__nativeCalls=[];window.__nativeDraft=null;
 window.__nativeReply=data=>window.VoiceNative.onmessage?.({data:JSON.stringify(data)});
 window.VoiceNative={postMessage(raw){const msg=JSON.parse(raw);window.__nativeCalls.push(msg);queueMicrotask(()=>{
  if(msg.type==='getState')window.__nativeReply({type:'state',draft:window.__nativeDraft,defaultCwd:'D:/voice-spike-fixture',recording:false,bridgeVersion:1});
  if(msg.type==='saveDraft'){window.__nativeDraft=msg.draft;window.__nativeReply({type:'draftSaved',id:msg.draft.id});}
  if(msg.type==='clearDraft'){window.__nativeDraft=null;window.__nativeReply({type:'draftCleared',id:msg.id});}
 });}};
 class FixtureEventSource {
  static CONNECTING=0;static OPEN=1;static CLOSED=2;
  constructor(url){this.url=url;this.readyState=1;window.__voiceStreams.push(this);setTimeout(()=>this.emit({type:'connected',isStreaming:false}),80)}
  emit(data){this.onmessage?.({data:JSON.stringify(data)})}
  close(){this.readyState=2}
  addEventListener(){} removeEventListener(){}
 }
 window.EventSource=FixtureEventSource;
});
await context.route('**/api/**',async route=>{
 const req=route.request(),url=new URL(req.url()),path=url.pathname;let data;
 const body=req.postData()?JSON.parse(req.postData()):null;calls.push({method:req.method(),path,body});
 if(path==='/api/sessions/ui-state')data={state:{version:1,revision:0,sessions:{},projects:{},projectOrder:[],projectNames:{}}};
 else if(path==='/api/web-auth')data={enabled:true,authenticated:true};
 else if(path==='/api/models')data={models:{'fixture-model':'Fixture model'},modelList:[{id:'fixture-model',provider:'fixture',name:'Fixture model',reasoning:false,contextWindow:32000},{id:'fixture-alt',provider:'fixture',name:'Fixture alternate',reasoning:true,contextWindow:32000}],defaultModel:{provider:'fixture',modelId:'fixture-model'},defaultThinkingLevel:'off'};
 else if(path.startsWith('/api/files/'))data={entries:[],path:cwd};
 else if(path==='/api/git/status')data={isGitRepo:false,files:[]};
 else if(path==='/api/agent/running')data={sessionListVersion:1,runningSessionIds:[]};
 else if(path==='/api/open-in-explorer')data={available:false};
 else if(path==='/api/home')data={home:cwd};
 else if(path==='/api/worktrees')data={projectRoot:cwd,projectKey:cwd,isGit:false,worktrees:[]};
 else if(path==='/api/project-trust')data={cwd,trusted:true,requiresTrust:false,mcpServers:[]};
 else if(path==='/api/app-update')data={updateAvailable:false};
 else if(path==='/api/file-index')data={files:[],directories:[]};
 else if(path==='/api/sessions')data={sessions:historySessions,runningSessionIds:[],sessionListVersion:1};
 else if(path===`/api/sessions/${sid}`)data={...session,info:session,sessionId:sid,filePath:session.path,totalActiveMs:0,tree:[],leafId:'e7',context:{messages,entryIds:messages.map((_,i)=>'e'+i),oldestEntryId:'e0',hasMore:false,turnsBefore:0,thinkingLevel:'off',model:{provider:'fixture',modelId:'fixture-model'}}};
 else if(path===`/api/sessions/${sid}/state`)data={running,state:agentState()};
 else if(path===`/api/agent/${sid}`&&req.method()==='GET')data={running,state:agentState()};
 else if(path==='/api/agent/new')data={success:true,sessionId:sid,model:{provider:'fixture',modelId:'fixture-model'},thinkingLevel:'off'};
 else if(path===`/api/agent/${sid}/lease`)data={success:true};
 else if(path===`/api/agent/${sid}`&&req.method()==='POST'){
  if(body.type==='get_tools')data={success:true,data:[]};
  else if(body.type==='get_commands')data={success:true,data:{commands:[]}};
  else if(body.type==='get_state')data={success:true,data:agentState()};
  else if(body.type==='prompt'){running=true;data={success:true,data:{}};}
  else if(body.type==='abort'){running=false;data={success:true,data:{}};}
  else if(body.type==='set_model')data={success:true,data:{provider:'fixture',id:body.modelId}};
  else if(body.type==='set_thinking_level')data={success:true,data:{level:body.level}};
  else {unhandled.push({path,body});data={success:true,data:{}};}
 }
 else {unhandled.push({path,body});return route.fulfill({status:503,contentType:'application/json',body:JSON.stringify({error:'Unmapped fixture API'})});}
 await route.fulfill({status:200,contentType:'application/json',body:JSON.stringify(data)});
});
await context.addInitScript({path:fileURLToPath(new URL('../app/src/main/assets/pi-web-overlay.js',import.meta.url))});
const page=await context.newPage();page.on('pageerror',e=>errors.push(e.message));
try {
 await page.goto(origin+'/?session='+sid);
 const editor=page.locator('textarea.chat-input-textarea');
 await editor.waitFor({state:'visible'});
 await page.waitForFunction(()=>window.__voiceOverlay?.version===1);
 await page.waitForTimeout(400);
 assert.equal(await page.locator('[data-pi-profile]').count(),0,'Original upstream UI, no fork/profile');
 assert.equal(await page.locator('.chat-voice-shell').count(),0,'Original composer, no replacement controls');
 await editor.click(); assert.equal(await editor.evaluate(e=>e===document.activeElement),true,'Ordinary tap still focuses original textarea');
 assert.equal(await page.evaluate(()=>window.__nativeCalls.filter(c=>c.type==='startRecording').length),0,'Tap does not record');
 await editor.fill('EXISTING_TYPED');
 await editor.evaluate(e=>{e.setSelectionRange(0,8);e.blur()});
 const cdp=await context.newCDPSession(page);
 const touch=async(type,x,y)=>cdp.send('Input.dispatchTouchEvent',{type,touchPoints:type==='touchEnd'?[]:[{x,y}]});
 const swipe=async(x1,y1,x2,y2)=>{await touch('touchStart',x1,y1);for(let i=1;i<=8;i++)await touch('touchMove',x1+(x2-x1)*i/8,y1+(y2-y1)*i/8);await touch('touchEnd');};
 const r=await editor.boundingBox();await touch('touchStart',r.x+r.width/2,r.y+r.height/2);await page.waitForTimeout(620);await touch('touchEnd');
 await page.waitForFunction(()=>window.__nativeCalls.some(c=>c.type==='startRecording'));
 assert.equal(await page.evaluate(()=>window.__nativeCalls.filter(c=>c.type==='startRecording').length),1,'Hold triggers one recording');
 const request=await page.evaluate(()=>window.__nativeCalls.find(c=>c.type==='startRecording'));
 assert.equal(request.sessionId,sid);assert.equal(request.cwd,cwd);assert.equal(request.mode,'replace');
 assert.equal(await page.evaluate(()=>window.__nativeCalls.filter(c=>c.type==='saveDraft').length),0,'Recording never waits for old draft save');
 await page.evaluate(({sid,cwd})=>window.__nativeReply({type:'draft',draft:{id:'capture-fresh-1',text:'FRESH_RECORDING',cwd,sessionId:sid,mode:'replace',autoSend:false}}),{sid,cwd});
 await page.waitForFunction(()=>document.querySelector('textarea.chat-input-textarea')?.value==='EXISTING_TYPED\nFRESH_RECORDING');
 await page.evaluate(({sid,cwd})=>window.__nativeReply({type:'draft',draft:{id:'capture-fresh-1',text:'FRESH_RECORDING',cwd,sessionId:sid,mode:'replace',autoSend:false}}),{sid,cwd});
 assert.equal(await editor.inputValue(),'EXISTING_TYPED\nFRESH_RECORDING','Repeated delivery does not append twice');
 await page.evaluate(({sid,cwd})=>window.__nativeReply({type:'draft',draft:{id:'capture-fresh-2',text:'FRESH_RECORDING',cwd,sessionId:sid,mode:'replace',autoSend:false}}),{sid,cwd});
 assert.equal(await editor.inputValue(),'EXISTING_TYPED\nFRESH_RECORDING\nFRESH_RECORDING','New recording appends even when the words are identical');
 await editor.fill('EDIT_AFTER_RECORDING');assert.equal(await editor.inputValue(),'EDIT_AFTER_RECORDING','Native transcription preserves React editing');
 assert.equal(calls.filter(c=>c.body?.type==='prompt').length,0,'In-app recording does not auto-send');
 // Gesture tests use a plain message-background hit target, away from buttons/code/input.
 await page.evaluate(()=>{const e=document.createElement('div');e.id='gesture-fixture';e.style.cssText='position:absolute;left:70px;top:80px;width:230px;height:70px;z-index:2;background:white';document.querySelector('.chat-content').append(e)});
 await swipe(120,110,125,175);
 assert.equal(await page.locator('#session-sidebar').evaluate(e=>e.classList.contains('sidebar-open')),false,'Vertical movement remains reading scroll');
 await swipe(120,110,220,110);
 await page.waitForFunction(()=>document.querySelector('#session-sidebar').classList.contains('sidebar-open'));
 await page.screenshot({path:output+'/drawer-open.png'});
 // Pick a session row, not a draggable project header.
 const row=page.locator('.session-tree-row').filter({has:page.getByText('语音复用探针',{exact:true})});
 const rr=await row.first().boundingBox();
 await swipe(rr.x+rr.width*.7,rr.y+rr.height/2,rr.x+10,rr.y+rr.height/2);
 await page.waitForFunction(()=>document.querySelector('#session-sidebar').classList.contains('sidebar-closed'));
 await page.waitForTimeout(300);
 assert.equal(await page.locator('.sidebar-overlay-backdrop').evaluate(e=>getComputedStyle(e).opacity),'0','Closed drawer must restore transparent backdrop');
 assert.equal(await page.locator('.sidebar-overlay-backdrop').evaluate(e=>getComputedStyle(e).pointerEvents),'none','Closed backdrop cannot intercept taps');
 await touch('touchStart',120,110);await touch('touchMove',140,110);await page.waitForTimeout(180);await touch('touchEnd');
 await page.waitForTimeout(300);
 assert.equal(await page.locator('#session-sidebar').evaluate(e=>e.classList.contains('sidebar-open')),false,'Short slow gesture cancels');
 assert.equal(await page.locator('.sidebar-overlay-backdrop').evaluate(e=>getComputedStyle(e).opacity),'0','Cancelled gesture restores backdrop');
 await touch('touchStart',120,110);await touch('touchMove',180,110);
 await cdp.send('Input.dispatchTouchEvent',{type:'touchCancel',touchPoints:[]});
 await page.waitForTimeout(100);
 assert.equal(await page.locator('.sidebar-overlay-backdrop').evaluate(e=>getComputedStyle(e).opacity),'0','Interrupted gesture restores backdrop');
 // Non-scrolling code and clickable tool-like bars are valid swipe starts.
 for (const tag of ['pre','button','a']) {
   await page.evaluate(tag=>{const host=document.getElementById('gesture-fixture');host.replaceChildren();const e=document.createElement(tag);e.id='bar-probe';e.textContent='short command';e.style.cssText='display:block;width:220px;height:60px;margin:0;overflow-x:auto';if(tag==='a')e.href='#probe';window.__barClicks=0;e.onclick=event=>{event.preventDefault();window.__barClicks++};host.append(e)},tag);
   await swipe(120,110,220,110);await page.waitForTimeout(150);
   assert.equal(await page.locator('#session-sidebar').evaluate(e=>e.classList.contains('sidebar-open')),true,tag+' without overflow allows drawer swipe');
   assert.equal(await page.evaluate(()=>window.__barClicks),0,'Swipe never activates underlying bar');
   await swipe(rr.x+rr.width*.7,rr.y+rr.height/2,rr.x+10,rr.y+rr.height/2);
   await page.waitForTimeout(300);
   if(tag==='button'){await touch('touchStart',120,110);await touch('touchEnd');await page.waitForFunction(()=>window.__barClicks===1)}
 }
 await page.evaluate(()=>{const e=document.getElementById('bar-probe');e.style.whiteSpace='nowrap';e.textContent='long command '.repeat(80)});
 assert.equal(await page.locator('#bar-probe').evaluate(e=>e.scrollWidth>e.clientWidth),true);
 await swipe(220,110,120,110);await swipe(120,110,220,110);
 assert.equal(await page.locator('#session-sidebar').evaluate(e=>e.classList.contains('sidebar-open')),false,'Actually scrollable bar retains horizontal gestures');
 await page.evaluate(()=>document.getElementById('gesture-fixture').remove());
 // Snapshot recovery cannot grant automatic-send authorization.
 await page.evaluate(cwd=>window.__nativeReply({type:'state',defaultCwd:cwd,draft:{id:'stale',cwd,text:'OLD',mode:'replace',autoSend:true}}),cwd);
 assert.equal(calls.filter(c=>c.path==='/api/agent/new').length,0,'Old state does not create a session');
 const capture={id:'external-once',cwd,text:'EXTERNAL_FIRST_MESSAGE',mode:'replace',autoSend:true};
 await page.evaluate(capture=>{window.__nativeReply({type:'draft',draft:capture});window.__nativeReply({type:'draft',draft:capture});},capture);
 await page.waitForFunction(()=>new URLSearchParams(location.search).has('session'));
 await page.waitForTimeout(500);
 assert.equal(calls.filter(c=>c.path==='/api/agent/new'&&c.body?.message==='EXTERNAL_FIRST_MESSAGE').length,1,'Fresh external recording creates and sends exactly once');
 await page.reload();await editor.waitFor({state:'visible'});
 await page.evaluate(capture=>window.__nativeReply({type:'draft',draft:capture}),capture);
 await page.waitForTimeout(200);
 assert.equal(calls.filter(c=>c.path==='/api/agent/new'&&c.body?.message==='EXTERNAL_FIRST_MESSAGE').length,1,'Reload and repeated delivery never resend');
 assert.equal(await page.evaluate(()=>[...document.querySelectorAll('nextjs-portal')].some(p=>[...p.shadowRoot.querySelectorAll('[data-next-badge]')].some(b=>b.getBoundingClientRect().width>0))),false,'No development badge hit target');
 await page.screenshot({path:output+'/original-ui.png'});
 assert.deepEqual(errors,[]);assert.deepEqual(unhandled,[]);
 console.log('OVERLAY_PASS');
} catch(error) {await page.screenshot({path:output+'/failure.png'});writeFileSync(output+'/failure.txt',await page.locator('body').innerText());throw error;} finally {writeFileSync(output+'/report.json',JSON.stringify({calls,unhandled,errors},null,2));await browser.close();}
