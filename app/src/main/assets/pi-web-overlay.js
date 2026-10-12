(() => {
  'use strict';
  if (window.top !== window || window.__voiceOverlay || !window.VoiceNative) return;
  window.__voiceOverlay = { version: 1 };
  const bridge = window.VoiceNative;
  const send = value => bridge.postMessage(JSON.stringify(value));
  const input = () => document.querySelector('textarea.chat-input-textarea');
  const profileId = window.__voiceProfileId || 'test';
  // Pi Web 0.11.1 stores workspace/session/cwd/terminal memories with this prefix.
  // Install at document start, before its scripts read same-origin browser storage.
  const scopedKey = key => String(key).startsWith('pi-web:') ? `voice-profile:${profileId}:${key}` : key;
  for (const method of ['getItem', 'setItem', 'removeItem']) {
    const original = Storage.prototype[method];
    Storage.prototype[method] = function(key, ...args) { return original.call(this, scopedKey(key), ...args); };
  }
  const ATTEMPTS = `voice-overlay:${profileId}:attempts:v1`;
  const RESTORE = `voice-overlay:${profileId}:handoff:v1`;
  const TARGET = `voice-overlay:${profileId}:target:v1`;
  const HINT = `voice-overlay:${profileId}:hint:v1`;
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
    hint.textContent = '🎤 长按此输入框说话，松开后自动填入；点本条隐藏';
    hint.style.cssText = 'flex-basis:100%;width:100%;padding:0 0 6px;font-size:12px;line-height:1.4;opacity:.7;cursor:pointer';
    hint.onclick = dismissHint;
    editor.parentElement.insertBefore(hint, editor);
  }
  let transition = false, submitting = 0, externalBusy = false;
  // Include the original frontend's mutating fetches in the switch gate.
  const originalFetch = window.fetch.bind(window);
  window.fetch = async (resource, options) => {
    const method = (options?.method || resource?.method || 'GET').toUpperCase();
    const mutation = !['GET', 'HEAD', 'OPTIONS'].includes(method);
    if (mutation && transition) throw Error('Profile transition');
    if (mutation) submitting++;
    try { return await originalFetch(resource, options); }
    finally { if (mutation) submitting--; }
  };
  function canChangeConnection() {
    return !input()?.value && !submitting && !externalBusy && !acknowledgments.size && !sessionStorage.getItem(RESTORE);
  }
  function openSettings() {
    const allowed = canChangeConnection();
    transition = allowed;
    send({ type: 'openSettings', mayChangeConnection: allowed });
  }
  let target = { cwd: '', sessionId: undefined }, route = '', epoch = 0;
  const acknowledgments = new Map();
  function notify(message) {
    send({ type: 'notify', message });
  }
  async function syncTarget() {
    if (transition || route === location.href) return;
    route = location.href;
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
  const inserted = new Set();
  function injectText(draft) {
    if (inserted.has(draft.id)) return true;
    const editor = input();
    if (!editor) return false;
    // Use the public DOM input contract, not React internals or a synthetic Send click.
    const before = editor.value;
    const value = before + (before && !/\s$/.test(before) ? '\n' : '') + draft.text;
    Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set.call(editor, value);
    editor.dispatchEvent(new Event('input', { bubbles: true }));
    inserted.add(draft.id);
    editor.style.height = 'auto'; editor.style.height = `${Math.min(editor.scrollHeight, 200)}px`;
    return true;
  }
  function showTranscript(draft) {
    if (draft.sessionId && new URLSearchParams(location.search).get('session') !== draft.sessionId) {
      sessionStorage.setItem(RESTORE, JSON.stringify(draft));
      location.assign(`/?session=${encodeURIComponent(draft.sessionId)}`);
      return;
    }
    if (injectText(draft)) { send({ type: 'clearDraft', id: draft.id }); return; }
    sessionStorage.setItem(RESTORE, JSON.stringify(draft));
    if (!new URLSearchParams(location.search).has('cwd') && draft.cwd) location.assign(`/?cwd=${encodeURIComponent(draft.cwd)}`);
  }
  function saveWithoutAuthorization(draft) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => { acknowledgments.delete(draft.id); reject(Error('保存未确认')); }, 5000);
      acknowledgments.set(draft.id, { resolve, reject, timer });
      send({ type: 'saveDraft', draft: { ...draft, autoSend: false } });
    });
  }
  async function externalCapture(draft) {
    if (transition || externalBusy) return;
    if (typeof draft.cwd !== 'string' || !draft.cwd.trim()) {
      notify('尚未选择项目或默认目录：本次未发送，请先选择项目；录音已保留为文字');
      await saveWithoutAuthorization(draft).catch(() => {});
      showTranscript({ ...draft, autoSend: false });
      return;
    }
    externalBusy = true;
    try {
    // At-most-once local intent: record before either native ACK or the HTTP request.
    let attempts;
    try {
      attempts = JSON.parse(localStorage.getItem(ATTEMPTS) || '{}');
      if (Object.hasOwn(attempts, draft.id)) return;
      attempts[draft.id] = 'pending';
      localStorage.setItem(ATTEMPTS, JSON.stringify(attempts));
    } catch { notify('无法保存发送记录，本次未发送'); showTranscript(draft); return; }
    try {
      await saveWithoutAuthorization(draft);
      const response = await fetch('/api/agent/new', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ cwd: draft.cwd, type: 'prompt', message: draft.text })
      });
      const result = await response.json();
      if (!response.ok || result.success !== true || typeof result.sessionId !== 'string') throw Error('发送未确认');
      attempts[draft.id] = result.sessionId;
      localStorage.setItem(ATTEMPTS, JSON.stringify(attempts));
      send({ type: 'clearDraft', id: draft.id });
      location.assign(`/?session=${encodeURIComponent(result.sessionId)}`);
    } catch {
      notify('发送未确认，请先查看会话列表；不会自动重发');
      showTranscript({ ...draft, autoSend: false });
    }
    } finally { externalBusy = false; }
  }
  bridge.onmessage = event => {
    let value; try { value = JSON.parse(event.data); } catch { return; }
    if (value.type === 'draftSaved') {
      const ack = acknowledgments.get(value.id);
      if (ack) { clearTimeout(ack.timer); acknowledgments.delete(value.id); ack.resolve(); }
    } else if (value.type === 'error') {
      for (const ack of acknowledgments.values()) { clearTimeout(ack.timer); ack.reject(Error(value.message)); }
      acknowledgments.clear(); notify(value.message || '操作未完成');
    } else if (value.type === 'draftCleared') {
      // 注入/送达后草稿已清：行随即隐藏，不残留死按钮
      window.__voiceOverlay.hasDraft = false; applyFooter();
    } else if (value.type === 'state') {
      transition = false;
      window.__voiceOverlay.profileName = value.profileName || '';
      window.__voiceOverlay.hasDraft = Boolean(value.draft && typeof value.draft.text === 'string' && value.draft.text.trim());
      applyFooter();
      if (!target.cwd) target.cwd = localStorage.getItem(TARGET) || '';
      if (!target.cwd && typeof value.defaultCwd === 'string') target.cwd = value.defaultCwd;
      // A stored state is not a new capture. Never resurrect it or authorize a replay.
    } else if (value.type === 'draft' && value.draft && typeof value.draft.text === 'string') {
      const draft = value.draft;
      if (!draft.text.trim()) return;
      if (draft.autoSend === true && !draft.sessionId) void externalCapture(draft);
      else showTranscript(draft);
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
      send({ type: 'startRecording', cwd: target.cwd, sessionId: target.sessionId, mode: 'replace' });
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

  function inspect() {
    ensureHint();
    void syncTarget();
    const stored=sessionStorage.getItem(RESTORE);
    if(stored){try{const value=JSON.parse(stored);if((!value.sessionId||value.sessionId===new URLSearchParams(location.search).get('session'))&&injectText(value)){sessionStorage.removeItem(RESTORE);send({type:'clearDraft',id:value.id});}}catch{}}
    // This is development tooling, not Pi Web UI. Keep full error dialogs available.
    document.querySelectorAll('nextjs-portal').forEach(portal=>{
      const root=portal.shadowRoot;if(!root||root.querySelector('[data-voice-badge-style]'))return;
      const style=document.createElement('style');style.dataset.voiceBadgeStyle='';
      style.textContent='[data-next-badge],[data-nextjs-dev-tools-button],#nextjs-dev-tools-menu{display:none!important;pointer-events:none!important}';root.append(style);
    });
    const panel=drawer();
    if(panel&&!panel.querySelector('[data-voice-settings]')){
      const button=document.createElement('button');button.dataset.voiceSettings='';
      button.style.cssText='flex-shrink:0;min-height:44px;border:0;background:transparent;color:inherit;font:inherit';
      button.onclick=openSettings;panel.append(button);
      const recover=document.createElement('button');recover.dataset.voiceRecover='';recover.textContent='有未发出的录音，点击填入输入框';
      recover.style.cssText=button.style.cssText;
      recover.onclick=()=>{ toggle()?.click(); send({type:'recoverDraft'}); };panel.append(recover);
      applyFooter();
    }
  }
  function applyFooter(){
    const settings=document.querySelector('[data-voice-settings]');
    if(settings) settings.textContent=window.__voiceOverlay.profileName?`语音助手设置 · ${window.__voiceOverlay.profileName}`:'语音助手设置';
    const recover=document.querySelector('[data-voice-recover]');
    if(recover) recover.style.display=window.__voiceOverlay.hasDraft?'':'none';
  }
  function boot(){
    inspect();let scheduled=false;
    new MutationObserver(()=>{if(scheduled)return;scheduled=true;requestAnimationFrame(()=>{scheduled=false;inspect();});}).observe(document.body,{childList:true,subtree:true});
    send({type:'getState'});
  }
  if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',boot,{once:true});else boot();
})();
