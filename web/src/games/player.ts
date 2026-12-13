export {};
type Core={press:(key:string,down:boolean)=>void;pause:()=>void;resume:()=>void;stop:()=>void;mute:(value:boolean)=>void;saveState:()=>Uint8Array;saveBattery:()=>Uint8Array};
type Native={close:()=>void;orientation:(value:string)=>void;identity:()=>string;title:()=>string};
declare global {interface Window {GameBoyPlayer:{start:(options:unknown)=>Promise<Core>};CrateGameNative?:Native;CratePause:()=>void;CrateClose:()=>void}}
const $=<T extends HTMLElement=HTMLElement>(id:string)=>document.getElementById(id) as T;
let core:Core|undefined,paused=false,muted=false,dead=false,stateKey='',saving:Promise<unknown>=Promise.resolve();
const native=window.CrateGameNative;
const status=(s:string)=>{$('status').textContent=s;$('status').hidden=!s;};
const encode=(bytes:Uint8Array)=>{let s='';for(let i=0;i<bytes.length;i+=32768)s+=String.fromCharCode(...bytes.subarray(i,i+32768));return btoa(s);};
const decode=(text:string)=>Uint8Array.from(atob(text),s=>s.charCodeAt(0));
const db=new Promise<IDBDatabase>((resolve,reject)=>{const request=indexedDB.open('crate-game-progress',1);request.onupgradeneeded=()=>request.result.createObjectStore('states');request.onsuccess=()=>resolve(request.result);request.onerror=()=>reject(Error('Game progress could not be opened on this device.'));});
async function readState(key:string):Promise<any>{const database=await db;return new Promise((resolve,reject)=>{const t=database.transaction('states','readonly');const r=t.objectStore('states').get(key);r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);});}
function checkpoint(){if(!core||!stateKey||dead)return saving;const state={snapshot:encode(core.saveState()),battery:encode(core.saveBattery())};saving=saving.catch(()=>{}).then(async()=>{const database=await db;await new Promise<void>((resolve,reject)=>{const t=database.transaction('states','readwrite');t.objectStore('states').put(state,stateKey);t.oncomplete=()=>resolve();t.onerror=()=>reject(Error('Game progress could not be kept on this device.'));});});saving.catch(()=>{$('hint').textContent='Game progress could not be kept. Leave the player open until storage is available.';$('options').hidden=false;});return saving;}
const owners=new Map<string,Set<string>>();
const pointers=new Map<number,{surface:HTMLElement,keys:string[],reset:()=>void}>();
function press(key:string,down:boolean,source:string){
    if(!core||paused||dead)return;
    const set=owners.get(key)||new Set<string>();if(down)set.add(source);else set.delete(source);
    if(set.size)owners.set(key,set);else owners.delete(key);
    core.press(key,set.size>0);
    document.querySelectorAll<HTMLElement>(`[data-key="${key}"]`).forEach(n=>n.setAttribute('aria-pressed',String(set.size>0)));
}
function pointerKeys(id:number,keys:string[]){const current=pointers.get(id);if(!current)return;const source='touch:'+id;for(const key of current.keys)if(!keys.includes(key))press(key,false,source);for(const key of keys)if(!current.keys.includes(key))press(key,true,source);current.keys=keys;}
function release(){for(const key of owners.keys())core?.press(key,false);owners.clear();for(const pointer of pointers.values())pointer.reset();pointers.clear();document.querySelectorAll('[data-key]').forEach(n=>n.setAttribute('aria-pressed','false'));}
function bindSurface(surface:HTMLElement,resolve:(e:PointerEvent)=>string[],reset:()=>void=()=>{},single=false){
    surface.onpointerdown=e=>{
        if(!core||paused||dead||e.button!==0||single&&[...pointers.values()].some(p=>p.surface===surface))return;
        e.preventDefault();surface.setPointerCapture(e.pointerId);
        pointers.set(e.pointerId,{surface,keys:[],reset});pointerKeys(e.pointerId,resolve(e));
    };
    surface.onpointermove=e=>{if(pointers.get(e.pointerId)?.surface===surface){e.preventDefault();pointerKeys(e.pointerId,resolve(e));}};
    for(const event of ['pointerup','pointercancel','lostpointercapture'])surface.addEventListener(event,e=>{
        const id=(e as PointerEvent).pointerId;if(pointers.get(id)?.surface!==surface)return;
        pointerKeys(id,[]);pointers.delete(id);reset();
    });
}
function pause(){release();core?.pause();paused=true;$('pause').textContent='Resume';void checkpoint();}
window.CratePause=pause;
window.CrateClose=async()=>{if(dead)return;pause();try{await checkpoint();}catch{}dead=true;core?.stop();if(native)native.close();else window.parent.postMessage({type:'crate-game-close'},location.origin);};
$('close').onclick=()=>window.CrateClose();
$('pause').onclick=()=>{if(!core)return;if(paused){paused=false;core.resume();$('pause').textContent='Pause';}else pause();};
$('sound').onclick=()=>{muted=!muted;core?.mute(muted);$('sound').textContent=muted?'Sound off':'Sound on';$('sound').setAttribute('aria-pressed',String(muted));};
$('settings').onclick=()=>{const open=$('options').hidden;$('options').hidden=!open;$('settings').setAttribute('aria-expanded',String(open));};
$('control').onclick=()=>{release();const dpad=$('dpad').hidden;$('dpad').hidden=!dpad;$('sticks').hidden=dpad;$('control').textContent=dpad?'Use joysticks':'Use D-pad';$('control').setAttribute('aria-pressed',String(dpad));localStorage.setItem('crate-game-controls',dpad?'dpad':'joystick');};
$<HTMLSelectElement>('orientation').onchange=async()=>{const value=$<HTMLSelectElement>('orientation').value;release();$('game').dataset.layout=value;if(native){native.orientation(value);return}try{const o=screen.orientation as ScreenOrientation & {lock?:(s:string)=>Promise<void>};if(value==='auto')o.unlock();else if(o.lock)await o.lock(value);else throw Error();$('hint').textContent='';}catch{$('hint').textContent='Use device rotation settings.';}};
for(const axis of ['horizontal','vertical']){
    const stick=$(axis),thumb=stick.querySelector<HTMLElement>('.thumb')!;
    bindSurface(stick,e=>{const box=stick.getBoundingClientRect();const raw=axis==='horizontal'?(e.clientX-box.left-box.width/2)/(box.width/2):(e.clientY-box.top-box.height/2)/(box.height/2);const amount=Math.max(-1,Math.min(1,raw));thumb.style.transform=axis==='horizontal'?`translateX(${amount*20}px)`:`translateY(${amount*20}px)`;return Math.abs(amount)<.23?[]:[axis==='horizontal'?(amount<0?'left':'right'):(amount<0?'up':'down')];},()=>{thumb.style.transform='';},true);
}
bindSurface($('dpad'),e=>{const box=$('dpad').getBoundingClientRect(),x=(e.clientX-box.left-box.width/2)/(box.width/2),y=(e.clientY-box.top-box.height/2)/(box.height/2);if(Math.hypot(x,y)<.18)return [];const sector=[['right'],['right','down'],['down'],['down','left'],['left'],['left','up'],['up'],['up','right']];return sector[(Math.round(Math.atan2(y,x)/(Math.PI/4))+8)%8];},()=>{},true);
const actions=$('ab');
bindSurface(actions,e=>{const radius=Math.max(6,Math.min(18,e.width/2));return [...actions.querySelectorAll<HTMLElement>('[data-key]')].filter(button=>{const b=button.getBoundingClientRect();return e.clientX>=b.left-radius&&e.clientX<=b.right+radius&&e.clientY>=b.top-radius&&e.clientY<=b.bottom+radius;}).map(b=>b.dataset.key!);});
for(const button of document.querySelectorAll<HTMLElement>('.system [data-key]'))bindSurface(button,()=>[button.dataset.key!]);
for(const button of document.querySelectorAll<HTMLElement>('button[data-key]'))button.onclick=e=>{if(e.detail===0){const source='accessible:'+button.dataset.key;press(button.dataset.key!,true,source);requestAnimationFrame(()=>requestAnimationFrame(()=>press(button.dataset.key!,false,source)));}};
if(localStorage.getItem('crate-game-controls')==='dpad')$('control').click();
const keys:Record<string,string>={ArrowUp:'up',ArrowDown:'down',ArrowLeft:'left',ArrowRight:'right',w:'up',s:'down',a:'left',d:'right',z:'b',x:'a',Enter:'start',Shift:'select'};
for(const event of ['keydown','keyup'])window.addEventListener(event,e=>{const k=e as KeyboardEvent;if((k.target as HTMLElement).closest('select,input'))return;const key=keys[k.key]||keys[k.key.toLowerCase()];if(key){k.preventDefault();if(!k.repeat)press(key,event==='keydown','keyboard:'+k.code);}});
window.addEventListener('blur',pause);document.addEventListener('visibilitychange',()=>{if(document.hidden)pause();});window.addEventListener('pagehide',pause);
setInterval(()=>{if(core&&!paused&&!dead)void checkpoint();},2000);
async function start(rom:ArrayBuffer,title:string,identity:string){try{if(rom.byteLength<0x150||rom.byteLength>16_000_000)throw Error('Choose a Game Boy or Game Boy Color ROM under 16 MB.');$('title').textContent=title;const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',rom))).map(n=>n.toString(16).padStart(2,'0')).join('');stateKey=identity+'|'+hash;const saved=await readState(stateKey);if(dead)return;core=await window.GameBoyPlayer.start({canvas:$('screen'),rom,state:saved?.snapshot?decode(saved.snapshot):undefined,extRam:saved?.battery?decode(saved.battery).buffer:undefined,onStatus:status});if(dead){core.stop();return}paused=false;status('');}catch(e){status(e instanceof Error?e.message:'This cartridge could not be opened.');}}
if(native){void fetch('/game.rom').then(async r=>{if(!r.ok)throw Error('This game is unavailable. Keep a phone copy or reconnect to the MSI.');await start(await r.arrayBuffer(),native.title(),native.identity());}).catch(e=>status(e.message));}
else {let initialized=false;window.addEventListener('message',event=>{if(event.source!==window.parent||event.origin!==location.origin)return;if(event.data?.type==='crate-game-pause'){pause();return;}if(initialized||event.data?.type!=='crate-game-start'||!(event.data.rom instanceof ArrayBuffer))return;initialized=true;void start(event.data.rom,String(event.data.title),String(event.data.identity));});window.parent.postMessage({type:'crate-game-ready'},location.origin);}
