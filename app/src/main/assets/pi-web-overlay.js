(() => {
  'use strict';
  if (window.top !== window || window.__voiceOverlay || !window.VoiceNative) return;
  window.__voiceOverlay = { version: 1 };
  const bridge = window.VoiceNative;
  const send = value => bridge.postMessage(JSON.stringify(value));
  // Observe Pi Web's own session stream, without changing its event handler or requiring Web Push.
  // Only prompt_done ends a user prompt: agent_settled may precede a retry or queued work.
  const NativeEventSource = window.EventSource;
  window.EventSource = class extends NativeEventSource {
    constructor(url, options) {
      super(url, options);
      const endpoint = new URL(url, document.baseURI);
      if (endpoint.origin !== location.origin) return;
      const match = /^\/api\/agent\/([A-Za-z0-9._-]{1,128})\/events$/.exec(endpoint.pathname);
      if (!match) return;
      const id = match[1];
      let active = false;
      this.addEventListener('message', message => {
        let event;
        try { event = JSON.parse(message.data); } catch { return; }
        if (event.type === 'connected') active = event.isStreaming === true;
        else if (event.type === 'agent_start') active = true;
        else if (event.type === 'prompt_error') active = false;
        else if (event.type === 'prompt_done') {
          if (active && !event.aborted) send({ type: 'agentCompleted', id });
          active = false;
        }
      });
    }
  };
  const input = () => document.querySelector('textarea.chat-input-textarea');
  const profileId = window.__voiceProfileId || 'test';
  // Pi Web 0.11.1 stores workspace/session/cwd/terminal memories with this prefix.
  // Install at document start, before its scripts read same-origin browser storage.
  const scopedKey = key => String(key).startsWith('pi-web:') ? `voice-profile:${profileId}:${key}` : key;
  for (const method of ['getItem', 'setItem', 'removeItem']) {
    const original = Storage.prototype[method];
    Storage.prototype[method] = function(key, ...args) { return original.call(this, scopedKey(key), ...args); };
  }
  const TARGET = `voice-overlay:${profileId}:target:v1`;
  const HINT = `voice-overlay:${profileId}:hint:v2`;
  function dismissHint() {
    try { localStorage.setItem(HINT, '1'); } catch {}
    document.querySelector('[data-voice-hint]')?.remove();
  }
  function ensureHint() {
    let known = false;
    try { known = localStorage.getItem(HINT) === '1'; } catch {}
    if (known || document.querySelector('[data-voice-hint]')) return;
    const editor = input();
    if (!editor?.parentElement) return;
    const hint = document.createElement('div');
    hint.dataset.voiceHint = '';
    hint.style.cssText = 'flex-basis:100%;width:100%;padding:0 0 6px;font-size:12px;line-height:1.4;opacity:.7;cursor:pointer;display:flex;align-items:center;gap:5px';
    hint.innerHTML = '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" '
      + 'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" style="flex-shrink:0">'
      + '<path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/>'
      + '<line x1="12" y1="19" x2="12" y2="23"/><line x1="8" y1="23" x2="16" y2="23"/></svg>'
      + '<span>长按开始说话，停顿 2 秒自动结束，再选择发送或填入；点本条隐藏</span>';
    hint.onclick = dismissHint;
    editor.parentElement.insertBefore(hint, editor);
  }
  let transition = false, submitting = 0;
  // 统一发送信号：只有网页发送动作或录音面板的显式“发送”才能提交；
  // 同源 /api/agent/(new|:id) 请求体 {type:"prompt"} 且响应 2xx + JSON success:true 才算该消息已发出，上报 native 做自动学习。
  // source 是注入后的完整编辑基线，并绑定注入时的路由；发送时先认领（暂离，防止并发重复携带同一录音）；
  // 仅在业务确认成功时消费，失败保留供重试；主动清空/路由切换/新录音注入都推进 epoch 使旧快照不再复活。
  let source = null, sourceEpoch = 0;
  function promptFromBody(body) {
    if (typeof body !== 'string' || body.length > 200000) return null;
    try {
      const value = JSON.parse(body);
      if (value && value.type === 'prompt' && typeof value.message === 'string' && value.message.trim()) return value.message;
    } catch {}
    return null;
  }
  // 只认真实 prompt 端点，避免其他同形请求误触发送信号。
  function promptEndpoint(resource) {
    try {
      const url = new URL(typeof resource?.url === 'string' ? resource.url : resource, location.href);
      return url.origin === location.origin && /^\/api\/agent\/(new|[^/]+)$/.test(url.pathname);
    } catch { return false; }
  }
  // 业务确认只读 clone，原响应与请求体原样交还页面；非 2xx 或 success!=true 都算失败。
  async function confirmSent(response) {
    try {
      if (!response || !response.ok) return false;
      const value = await response.clone().json();
      return Boolean(value && value.success === true);
    } catch { return false; }
  }
  // Include the original frontend's mutating fetches in the switch gate.
  const originalFetch = window.fetch.bind(window);
  window.fetch = async (resource, options) => {
    const method = (options?.method || resource?.method || 'GET').toUpperCase();
    const mutation = !['GET', 'HEAD', 'OPTIONS'].includes(method);
    if (mutation && transition) throw Error('Profile transition');
    if (mutation) submitting++;
    const prompt = mutation && promptEndpoint(resource) ? promptFromBody(options?.body ?? (typeof resource === 'object' && resource !== null ? resource.body : null)) : null;
    let claim = null, claimEpoch = 0;
    if (prompt) {
      // 认领前同步核对绑定路由：history 改 URL 后同一 task 的 fetch 不等 DOM 观察者
      if (source && source.route !== location.href) { source = null; sourceEpoch++; }
      claim = source; claimEpoch = sourceEpoch; source = null;
    }
    // 失败恢复同样核对当前路由：切换后不复活旧快照
    const keepOnFailure = () => { if (claim && claim.route === location.href && sourceEpoch === claimEpoch && source === null) source = claim; };
    try {
      const response = await originalFetch(resource, options);
      if (prompt) {
        // 业务确认（含响应体解析）在途也计入切换闸门；不改变原 fetch 返回时机
        submitting++;
        void confirmSent(response).then(confirmed => {
          try {
            if (!confirmed) { keepOnFailure(); return; }
            try { send({ type: 'sent', text: prompt, ...(claim && claim.baseline !== prompt ? { original: claim.baseline } : {}) }); } catch {}
          }
          finally { submitting--; }
        });
      }
      return response;
    }
    catch (error) { keepOnFailure(); throw error; }
    finally { if (mutation) submitting--; }
  };
  // 前端程序清空（发送后重置）不产生 input 事件；只有真实用户编辑的删除输入才算主动清空，此时基线失效。
  document.addEventListener('input', event => {
    const editor = event.target;
    if (!(editor instanceof HTMLTextAreaElement) || editor.value !== '') return;
    if (!(event.isTrusted || String(event.inputType || '').startsWith('delete'))) return;
    if (editor === input()) { source = null; sourceEpoch++; }
  }, true);
  function canChangeConnection() {
    return !input()?.value && !submitting;
  }
  function openSettings() {
    const allowed = canChangeConnection();
    transition = allowed;
    send({ type: 'openSettings', mayChangeConnection: allowed });
  }
  let target = { cwd: '', sessionId: undefined }, route = '', epoch = 0;
  function notify(message) {
    send({ type: 'notify', message });
  }
  async function syncTarget() {
    if (transition || route === location.href) return;
    route = location.href;
    source = null; sourceEpoch++; // 切换路由/会话：旧基线不再套用到新会话的消息
    const stamp = ++epoch, query = new URLSearchParams(location.search);
    const id = query.get('session'), cwd = query.get('cwd');
    if (cwd && !id) target = { cwd, sessionId: undefined };
    else if (id) {
      try {
        const response = await fetch(`/api/sessions/${encodeURIComponent(id)}?tree=summary&tail=1`);
        if (!response.ok) throw Error('session');
        const value = await response.json();
        if (epoch !== stamp) return;
        if (typeof value.info?.cwd === 'string') target = { cwd: value.info.cwd, sessionId: id };
        else return;
      } catch { return; }
    } else target = { cwd: target.cwd, sessionId: undefined };
    if (target.cwd && !transition) { localStorage.setItem(TARGET, target.cwd); send({ type: 'rememberTarget', cwd: target.cwd }); }
  }
  function injectText(text) {
    const editor = input();
    if (!editor) return false;
    // Use the public DOM input contract, not React internals or a synthetic Send click.
    const before = editor.value;
    const separator = before && !/\s$/.test(before) ? '\n' : '';
    const value = before + separator + text;
    Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set.call(editor, value);
    editor.dispatchEvent(new Event('input', { bubbles: true }));
    // 每次注入都推进 epoch：更早在途的 claim 失败后不得复活已被新认领取代的旧快照
    sourceEpoch++;
    // 同一路由仍有未认领基线：保留原基线并按实际分隔符追加本段，此前手改仍留在 diff 里可学习；
    // 基线已被认领、失效或绑定路由已变：以当前完整输入重建基线
    source = source && source.route === location.href
      ? { baseline: source.baseline + separator + text, route: location.href }
      : { baseline: value, route: location.href };
    editor.style.height = 'auto'; editor.style.height = `${Math.min(editor.scrollHeight, 200)}px`;
    return true;
  }
  // Pi Web 0.11.1 ChatInput's public Send control; keep its attachments/commands/session behavior.
  const sendButton = editor => [...(editor?.closest('.chat-input-shell')?.querySelectorAll('button') || [])]
    .find(button => ['Send', '发送', '傳送', '發送'].includes(button.getAttribute('aria-label')));
  let pendingSubmit = false;
  function submitTranscript(editor, route, expected) {
    pendingSubmit = true;
    // Let React apply the input event before using its existing click handler.
    requestAnimationFrame(() => {
      const button = sendButton(editor);
      pendingSubmit = false;
      if (transition || submitting || location.href !== route || input() !== editor || editor.value !== expected
          || !button || button.matches(':disabled')) {
        notify('当前无法发送，文字已填入，请在输入框检查后发送');
        return;
      }
      held = false; // Explicit native Send is not the trailing click of the long-press gesture.
      button.click();
    });
  }
  bridge.onmessage = event => {
    let value; try { value = JSON.parse(event.data); } catch { return; }
    if (value.type === 'error') {
      notify(value.message || '操作未完成');
    } else if (value.type === 'state') {
      transition = false;
      window.__voiceOverlay.profileName = value.profileName || '';
      applyFooter();
      if (!target.cwd) target.cwd = localStorage.getItem(TARGET) || '';
      if (!target.cwd && typeof value.defaultCwd === 'string') target.cwd = value.defaultCwd;
    } else if (value.type === 'prepareComposer' && typeof value.token === 'string') {
      const allowed = canChangeConnection() && !pendingSubmit;
      if (allowed) transition = true;
      send({ type: 'composerNavigation', token: value.token, allowed });
    } else if (value.type === 'transcript' && typeof value.text === 'string' && value.text.trim()) {
      // Only the original composer receives this one-time result. No persistence or navigation.
      const editor = input();
      if (value.route !== location.href || transition || pendingSubmit || !editor
          || (value.requireEmpty && editor.value.trim()) || !injectText(value.text)) {
        notify('录音文字未能填入原输入框，请重新录音');
      } else if (value.submit === true) submitTranscript(editor, value.route, editor.value);
      else editor.focus();
    }
  };

  // Transparent gesture layer. Ordinary tap, focus, keyboard, typing and Send are untouched.
  let press = null, holdTimer, held = false;
  const cancelPress = () => { clearTimeout(holdTimer); press = null; };
  document.addEventListener('pointerdown', event => {
    if (event.pointerType !== 'touch' || !event.isPrimary || event.target !== input()) return;
    cancelPress(); held = false;
    press = { x: event.clientX, y: event.clientY };
    holdTimer = setTimeout(async () => {
      if (!press) return;
      held = true; input()?.blur();
      await syncTarget();
      if (transition) return;
      if (!target.cwd) { notify('请先选择项目'); return; }
      dismissHint(); // 用户已经发现手势，不再提示
      send({ type: 'startRecording', route: location.href });
    }, 500);
  }, true);
  document.addEventListener('pointermove', event => { if (press && Math.hypot(event.clientX-press.x,event.clientY-press.y)>12) cancelPress(); }, true);
  document.addEventListener('pointerup', event => { if (held) { event.preventDefault(); event.stopPropagation(); } cancelPress(); }, true);
  document.addEventListener('pointercancel', () => { held = false; cancelPress(); }, true);
  window.addEventListener('blur', () => { held = false; cancelPress(); });
  document.addEventListener('click', event => { if (held) { held = false; event.preventDefault(); event.stopPropagation(); } }, true);
  document.addEventListener('contextmenu', event => { if (press || held) event.preventDefault(); }, true);

  // Drawer gesture translates the existing panel; completion invokes Pi Web's own toggle.
  let swipe = null;
  function drawer() { return document.getElementById('session-sidebar'); }
  function toggle() {
    return [...document.querySelectorAll('button')].find(b => ['显示侧边栏','隐藏侧边栏','Show sidebar','Hide sidebar'].includes(b.getAttribute('aria-label')));
  }
  function resetDrawer() {
    const panel = drawer(), shade = document.querySelector('.sidebar-overlay-backdrop');
    panel?.style.removeProperty('transform'); panel?.style.removeProperty('transition');
    if (shade) { shade.style.opacity = panel?.classList.contains('sidebar-open') ? '1' : '0'; shade.style.removeProperty('transition'); }
  }
  document.addEventListener('touchstart', event => {
    if (innerWidth>640 || event.touches.length!==1 || [...document.querySelectorAll('[role=dialog],[role=listbox]')].some(e=>e.getBoundingClientRect().height>0)) return;
    if (event.target.closest('input,textarea,select,[contenteditable=true],[role=slider],.xterm,.session-tree-group,.is-group-dragging')) return;
    const panel=drawer(); if (!panel || !toggle()) return;
    const open=panel.classList.contains('sidebar-open'), t=event.touches[0];
    if (!open && !event.target.closest('.chat-content')) return;
    if (open && !panel.contains(event.target) && !event.target.closest('.sidebar-overlay-backdrop')) return;
    for(let node=event.target;node&&node!==document.body;node=node.parentElement){
      if(node.scrollWidth>node.clientWidth+4 && /auto|scroll/.test(getComputedStyle(node).overflowX)) return;
    }
    swipe={x:t.clientX,y:t.clientY,dx:0,width:panel.getBoundingClientRect().width,open,horizontal:false,started:performance.now()};
  }, {passive:true});
  document.addEventListener('touchmove', event => {
    if (!swipe || event.touches.length!==1) return;
    const t=event.touches[0],dx=t.clientX-swipe.x,dy=t.clientY-swipe.y;
    if (!swipe.horizontal) {
      if (Math.abs(dy)>18 && Math.abs(dy)>Math.abs(dx)*1.25) { swipe=null;return; }
      if (Math.abs(dx)<16 || Math.abs(dx)<Math.abs(dy)*1.25) return;
      if (swipe.open ? dx>0 : dx<0) { swipe=null;return; }
      swipe.horizontal=true;
    }
    event.preventDefault(); swipe.dx=dx;
    const offset=Math.max(-swipe.width,Math.min(0,(swipe.open?0:-swipe.width)+dx));
    const panel=drawer(),shade=document.querySelector('.sidebar-overlay-backdrop');
    panel.style.transition='none';panel.style.transform=`translateX(${offset}px)`;
    if(shade){shade.style.transition='none';shade.style.opacity=String(1+offset/swipe.width);}
  }, {passive:false});
  document.addEventListener('touchend', event => {
    const current=swipe;swipe=null;
    if(!current?.horizontal)return;
    event.preventDefault();
    if(Math.abs(current.dx)>=36 || Math.abs(current.dx)>=18 && Math.abs(current.dx)/Math.max(1,performance.now()-current.started)>.35) toggle()?.click();
    requestAnimationFrame(resetDrawer);
  }, {passive:false});
  document.addEventListener('touchcancel',()=>{swipe=null;resetDrawer();});

  let readyEditor = null, readyRoute = '';
  function inspect() {
    const editor = input();
    if (editor && (editor !== readyEditor || readyRoute !== location.href)) {
      readyEditor = editor; readyRoute = location.href;
      send({ type: 'composerReady', route: location.href });
    }
    ensureHint();
    void syncTarget();
    // This is development tooling, not Pi Web UI. Keep full error dialogs available.
    document.querySelectorAll('nextjs-portal').forEach(portal=>{
      const root=portal.shadowRoot;if(!root||root.querySelector('[data-voice-badge-style]'))return;
      const style=document.createElement('style');style.dataset.voiceBadgeStyle='';
      style.textContent='[data-next-badge],[data-nextjs-dev-tools-button],#nextjs-dev-tools-menu{display:none!important;pointer-events:none!important}';root.append(style);
    });
    const panel=drawer();
    if(panel&&!panel.querySelector('[data-voice-settings]')){
      const session=document.createElement('button');session.dataset.voiceSession='';
      // 与设置行保持相同的按钮样式
      session.style.cssText='flex-shrink:0;min-height:44px;border:0;background:transparent;color:inherit;font:inherit';
      session.onclick=()=>{const id=currentSessionId();if(id)send({type:'copySessionId',id});else notify('当前没有会话');};
      panel.append(session);
      const button=document.createElement('button');button.dataset.voiceSettings='';
      button.style.cssText='flex-shrink:0;min-height:44px;border:0;background:transparent;color:inherit;font:inherit';
      button.onclick=openSettings;panel.append(button);
      applyFooter();
    }
    updateSessionRow();
  }
  function currentSessionId(){ return new URLSearchParams(location.search).get('session') || ''; }
  function updateSessionRow(){
    const row=document.querySelector('[data-voice-session]');if(!row)return;
    const id=currentSessionId();
    const label=id?`当前会话 · ${id.length>14?id.slice(0,14)+'…':id}`:'当前会话 · 尚未创建';
    if(row.textContent!==label)row.textContent=label;
  }
  function applyFooter(){
    const settings=document.querySelector('[data-voice-settings]');
    if(settings) settings.textContent=window.__voiceOverlay.profileName?`PiAndroid 设置 · ${window.__voiceOverlay.profileName}`:'PiAndroid 设置';
  }

  function boot(){
    inspect();let scheduled=false;
    new MutationObserver(()=>{if(scheduled)return;scheduled=true;requestAnimationFrame(()=>{scheduled=false;inspect();});}).observe(document.body,{childList:true,subtree:true});
    send({type:'getState'});
  }
  if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',boot,{once:true});else boot();
})();
