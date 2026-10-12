// Run a single explicit expression in the connected debug WebView. No app lifecycle changes.
const pages=await (await fetch('http://127.0.0.1:9225/json/list')).json();
const target=pages.find(p=>p.type==='page'&&new URL(p.url).port===(process.env.PI_WEB_PORT || '30141'));
if(!target)throw Error('Voice WebView is not open');
const ws=new WebSocket(target.webSocketDebuggerUrl);
await new Promise((resolve,reject)=>{ws.onopen=resolve;ws.onerror=reject});
const result=await new Promise((resolve,reject)=>{const timeout=setTimeout(()=>reject(Error('CDP timeout')),15000);ws.onmessage=e=>{const r=JSON.parse(e.data);if(r.id===1){clearTimeout(timeout);resolve(r)}};ws.send(JSON.stringify({id:1,method:'Runtime.evaluate',params:{expression:process.argv[2]||'({url:location.href,text:document.body.innerText,viewport:{width:innerWidth,height:innerHeight},native:!!window.VoiceNative})',returnByValue:true,awaitPromise:true}}))});
console.log(JSON.stringify(result));ws.close();
