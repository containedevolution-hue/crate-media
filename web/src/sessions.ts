type Data = Record<string, any>;
type Request = (body: Data) => Promise<Data>;
type Task = () => unknown;

let request: Request;
let escapeText: (text: unknown) => string;
let notify: (text: string) => void;
let media: HTMLVideoElement;
let toolbar: HTMLElement;
let page: HTMLElement;
let selected = 'Conversations';
let refreshTimer = 0;
const drafts = new Map<string, string>();

function section(parent: HTMLElement, markup = '', className = '') {
    const node = document.createElement('div');
    node.className = className;
    node.innerHTML = markup;
    parent.append(node);
    return node;
}

function button(parent: HTMLElement, label: string, task: Task, style = '') {
    const control = document.createElement('button');
    control.type = 'button';
    control.textContent = label;
    control.className = style;
    control.onclick = async () => {
        control.disabled = true;
        try { await task(); }
        catch (error) { notify((error as Error).message); }
        finally { control.disabled = false; }
    };
    parent.append(control);
    return control;
}

function input(parent: HTMLElement, label: string, value = '', type = 'text') {
    const wrapper = document.createElement('label');
    wrapper.textContent = label;
    const field = document.createElement('input');
    field.type = type;
    field.value = value;
    field.autocomplete = 'off';
    wrapper.append(field);
    parent.append(wrapper);
    return field;
}

function actions(parent: HTMLElement) { return section(parent, '', 'actions'); }
function panel(parent: HTMLElement, title: string) {
    return section(parent, '<h2>'+escapeText(title)+'</h2>', 'panel');
}

function schedule(node: HTMLElement, task: () => Promise<void>, delay: number) {
    if (!node.isConnected || !page.contains(node)) return;
    clearTimeout(refreshTimer);
    refreshTimer = window.setTimeout(() => {
        if (node.isConnected && page.contains(node)) task().catch(e => notify(e.message));
    }, delay);
}

const tabs: Record<string, (host: HTMLElement) => Promise<void>> = {
    Conversations: conversations, Replies: replies, Dictionary: dictionary,
    Connections: connections, Settings: settings, 'Owner access': ownerAccess
};

export function mount(host: HTMLElement, api: Request, esc: typeof escapeText, notice: typeof notify, video: HTMLVideoElement) {
    request = api;
    escapeText = esc;
    notify = notice;
    media = video;
    host.className = 'sessions';
    const head = section(host, '<h1>Sessions</h1>', 'section-head');
    toolbar = actions(head);
    transport();
    const navigation = section(host, '', 'actions chips');
    page = section(host);
    for (const name of Object.keys(tabs)) button(navigation, name, () => show(name));
    void show(selected);
}

async function show(name: string) {
    selected = name;
    clearTimeout(refreshTimer);
    page.previousElementSibling!.querySelectorAll('button').forEach(b => b.classList.toggle('active', b.textContent === name));
    page.replaceChildren();
    const host = section(page);
    try { await tabs[name](host); }
    catch (e) {
        section(host, escapeText((e as Error).message), 'panel');
    }
}

async function ownerAccess(host: HTMLElement) {
    const box = panel(host, 'Owner access');
    section(box, '<p>Only pair your own phone. Owner access lets it read private conversations, send instructions and review approvals.</p><p>Choose Owner QR code to connect media and Sessions together. On Android choose Scan QR code, then match the text and approve here. For manual entry, pair media through Server first, then use Connection → Owner access on Android.</p>');
    const count = section(box);
    const code = section(box, '', 'pair-number');
    const info = section(box);
    const controls = actions(box);
    section(controls, '<button class="primary" data-owner-invite>Owner QR code</button>').firstElementChild!.addEventListener('click', () => { secret = ''; code.textContent = ''; info.textContent = ''; });
    const invitation = section(box);
    invitation.id = 'invitation';
    section(box).id = 'pending';
    let secret = '';
    function update(data: Data) {
        count.textContent = data.count + (data.count === 1 ? ' owner device' : ' owner devices');
        const remaining = Math.ceil(data.expires - Date.now()/1000);
        if (remaining <= 0) secret = '';
        code.textContent = secret;
        info.textContent = !data.enabled ? 'Enable the Sessions connection on this computer to pair a phone.' :
            secret ? 'One use · expires in '+Math.ceil(remaining/60)+' min' : '';
    }
    let version = 0;
    async function poll() {
        const current = version;
        const state = await request({op:'owner'});
        if (current === version) update(state);
        schedule(box, poll, 3000);
    }
    button(controls, 'Create code', async () => {
        invitation.replaceChildren();
        const state = await request({op:'issue'});
        version++;
        secret = state.code;
        update(state);
    }, 'primary');
    button(controls, 'Revoke access', async () => {
        if (!confirm('Disconnect every Sessions owner device and cancel the current code?')) return;
        const state = await request({op:'revoke'});
        invitation.replaceChildren();
        version++;
        secret = '';
        update(state);
    });
    await poll();
}

function approvals(host: HTMLElement, rows: Data[], refresh: Task) {
    host.replaceChildren();
    for (const row of rows) {
        const box = panel(host, 'Approval requested · '+String(row.thread).slice(-6));
        section(box, '', 'session-text').textContent = [row.cwd,row.detail,row.text].filter(Boolean).join('\n');
        if (row.supported) {
            const buttons = actions(box);
            for (const approve of [true,false]) button(buttons, approve?'Approve once':'Decline', async () => {
                await request({op:'approval',id:row.id,fingerprint:row.fingerprint,approve});
                await refresh();
            });
        }
    }
}

async function conversations(host: HTMLElement) {
    const controls = actions(host);
    button(controls, 'New session', () => conversation({id:'',name:'New session'}), 'primary');
    button(controls, 'Refresh', () => show('Conversations'));
    const search = input(host,'Find a session');
    const pending = section(host);
    const list = panel(host, 'Conversations');
    const rows = section(list);
    const more = button(list, 'More', load);
    more.hidden = true;
    let cursor: string | null = null;
    function filter() {
        for (const node of rows.children) (node as HTMLElement).hidden = !node.textContent?.toLowerCase().includes(search.value.toLowerCase());
    }
    search.oninput = filter;
    async function load() {
        const response = await request({op:'list',cursor});
        approvals(pending,response.requests,()=>show('Conversations'));
        for (const row of response.rows) {
            const line = section(rows, '', 'device');
            button(line,row.name,()=>conversation(row),'quiet session-title');
            const toggle = button(line,'',async ()=>{
                await request({op:row.followed?'unfollow':'follow',thread:row.id,name:row.name});
                row.followed = !row.followed;
                toggle.textContent = row.followed?'Unfollow':'Follow';
            });
            toggle.textContent = row.followed?'Unfollow':'Follow';
        }
        cursor = response.cursor;
        more.hidden = !cursor;
        filter();
    }
    await load();
}

async function conversation(row: Data) {
    clearTimeout(refreshTimer);
    page.replaceChildren();
    const host = section(page);
    const key = row.id || 'new';
    const controls = actions(host);
    button(controls,'← Conversations',()=>show('Conversations'),'quiet');
    if (row.id) {
        button(controls,'Rename',async ()=>{
            const name = prompt('Session name',row.name)?.trim();
            if (!name) return;
            await request({op:'rename',thread:row.id,name});
            await conversation({...row,name});
        });
        button(controls,'Archive',async ()=>{
            if (!confirm('Archive '+row.name+'?')) return;
            await request({op:'archive',thread:row.id});
            await show('Conversations');
        });
    }
    const box = panel(host,row.name);
    const draft = document.createElement('textarea');
    draft.rows=4;
    draft.placeholder = row.id?'Reply to this session':'First message';
    draft.value = drafts.get(key)||'';
    let nonce = crypto.randomUUID();
    draft.oninput=()=>{drafts.set(key,draft.value);nonce=crypto.randomUUID();};
    box.append(draft);
    const compose = actions(box);
    button(compose,'Send',async ()=>{
        const text = draft.value.trim();
        if (!text) return;
        draft.disabled=true;
        try {
            const result=await request({op:row.id?'send':'create',thread:row.id,name:row.id?row.name:text.slice(0,55),text,nonce});
            drafts.delete(key);
            if (host.isConnected) await conversation({id:result.thread,name:row.id?row.name:text.slice(0,55)});
        } finally { draft.disabled=false; }
    },'primary');
    button(compose,'Review',()=>readText('To '+row.name+'. '+draft.value));
    button(compose,'Dictate',()=>{draft.focus();notify('Press Windows + H to dictate into your message.');});
    if (!row.id) return;
    const pending=section(host);
    const history=section(host);
    const more=button(host,'Older messages',()=>load(true));
    let cursor: string|null=null;
    let latest='';
    more.hidden=true;
    async function load(older=false) {
        const result=await request({op:'history',thread:row.id,cursor:older?cursor:null});
        if (!host.isConnected) return;
        approvals(pending,result.requests.filter((r:Data)=>r.thread===row.id),()=>load());
        const signature=JSON.stringify(result.rows);
        if (older || signature!==latest) {
            if (!older) {history.replaceChildren();latest=signature;}
            for (const msg of result.rows.reverse()) {
                const card=panel(history,msg.role);
                section(card,'','session-text').textContent=msg.text;
                const bar=actions(card);
                button(bar,'Read',()=>readText(msg.text));
                button(bar,'Summarize with OpenRouter',async ()=>{
                    const result=await request({op:'summary',text:msg.text});
                    section(card,'','session-text').textContent=result.text;
                });
            }
            cursor=result.cursor;
            more.hidden=!cursor;
        }
        if (!older) schedule(host,()=>load(),12000);
        else clearTimeout(refreshTimer);
    }
    await load();
}

async function replies(host:HTMLElement) {
    const list=panel(host,'Replies');
    const data=await request({op:'recent'});
    if (!data.rows.length) section(list,'Follow a conversation to collect new replies.');
    for(const row of data.rows){
        const line=section(list,'','device');
        const title=section(line,'','session-title');
        title.textContent=row.name;
        section(title).textContent=new Date(row.finished*1000).toLocaleString()+' · '+(row.heard?'Heard':row.position?'Started':'Waiting');
        button(line,'Play',()=>playRow(row));
    }
}

async function dictionary(host:HTMLElement){
    const tools=actions(host);
    const search=input(tools,'Find a term');
    const filter=document.createElement('select');
    filter.setAttribute('aria-label','Subject');
    tools.append(filter);
    const form=section(host);
    const list=section(host);
    function edit(entry:Data={}){
        form.replaceChildren();
        const box=panel(form,entry.term?'Edit term':'Add term');
        const fields:Data={};
        for(const [key,label] of Object.entries({term:'Term',full:'Full name',subject:'Subject',meaning:'What it means',source:'Where we discussed it'})){
            const field=input(box,label,entry[key]||'');
            field.readOnly=!!entry.term && ['term','full'].includes(key);
            fields[key]=field;
        }
        const controls=actions(box);
        button(controls,'Save',async ()=>{
            const values=Object.fromEntries(Object.entries(fields).map(([k,v])=>[k,v.value]));
            await request({...values,op:'define'});
            await show('Dictionary');
        },'primary');
        button(controls,'Cancel',()=>form.replaceChildren());
        box.scrollIntoView({block:'center'});
    }
    button(tools,'Add term',()=>edit(),'primary');
    const {entries}=await request({op:'dictionary'});
    filter.add(new Option('All subjects',''));
    for(const s of new Set<string>(entries.map((e:Data)=>e.subject))) filter.add(new Option(s,s));
    function draw(){
        list.replaceChildren();
        for(const entry of entries){
            if(filter.value && filter.value!==entry.subject) continue;
            if(!Object.values(entry).join(' ').toLowerCase().includes(search.value.toLowerCase()))continue;
            const card=panel(list,entry.term+' — '+entry.full);
            section(card).textContent=entry.meaning;
            section(card,'','session-source').textContent=entry.source;
            const bar=actions(card);
            button(bar,'Read',()=>readText(entry.full+'. '+entry.meaning));
            button(bar,'Edit',()=>edit(entry));
        }
    }
    filter.onchange=search.oninput=draw;
    draw();
}

async function connections(host:HTMLElement){
    const config=await request({op:'connections'});
    const source=panel(host,'Codex');
    section(source,'Uses the account signed in on this computer.');
    async function configure(name:string,value:string){
        await request({op:'configure',name,value});
        if(name==='ElevenLabs')voice='';
        await show('Connections');
    }
    for(const name of ['ElevenLabs','OpenRouter']){
        const box=panel(host,name);
        section(box,name==='ElevenLabs'?'A selected voice sends spoken text to ElevenLabs.':'Only selected messages and media details go to OpenRouter.');
        const field=input(box,'API key','','password');
        const bar=actions(box);
        button(bar,'Save key',()=>{if(field.value.trim())return configure(name,field.value.trim());},'primary');
        if(!config[name])continue;
        button(bar,'Disconnect',()=>configure(name,''));
        if(name==='OpenRouter'){
            const model=input(box,'Model',config.model||'openrouter/auto');
            button(actions(box),'Save model',()=>configure('Model',model.value));
        }else{
            button(bar,'Choose voice',async ()=>{
                const result=await request({op:'voices'});
                const select=document.createElement('select');
                select.add(new Option('Device voice',''));
                for(const item of result.rows)select.add(new Option(item.name,item.id));
                select.value=voice;
                select.onchange=()=>{voice=select.value;};
                bar.replaceChildren(select);
            });
        }
    }
    const assistant=panel(host,'MCP · Model Context Protocol');
    section(assistant,'Let connected local assistants search your collection and propose changes for review.');
    const bar=actions(assistant);
    button(bar,config.MCP?'Disconnect MCP':'Enable MCP',()=>configure('MCP',config.MCP?'':'enabled'));
    const suggestions=section(assistant);
    async function review(){
        const response=await request({op:'proposals'});
        suggestions.replaceChildren();
        if(!response.rows.length)section(suggestions,'No pending suggestions.');
        for(const row of response.rows){
            const item=panel(suggestions,row.title+' · '+row.field);
            if(row.field==='artwork'){
                const image=new Image();
                image.src='data:image/jpeg;base64,'+row.value;
                image.width=180;
                item.append(image);
            }else section(item,'','session-text').textContent=row.value;
            const controls=actions(item);
            for(const approve of [true,false])button(controls,approve?'Apply':'Reject',async ()=>{
                await request({op:'decide',id:row.id,approve});
                await review();
            });
        }
    }
    button(bar,'Review suggestions',review);
    const search=input(assistant,'Media title or artist');
    const results=section(assistant);
    button(actions(assistant),'Find media',async ()=>{
        const response=await request({op:'media',search:search.value});
        results.replaceChildren();
        for(const row of response.rows){
            const line=section(results,'','device');
            section(line,'','session-title').textContent=row.title+(row.artwork?'':' · Missing artwork');
            button(line,'Lyrics',async ()=>{
                section(line,'','session-text').textContent=(await request({op:'lyrics',id:row.id})).text;
            });
            if(config.OpenRouter)button(line,'Suggest description',async ()=>{
                await request({op:'suggest',id:row.id,text:JSON.stringify(row)});
                await review();
            });
        }
    });
}

let automatic=true;
let speed=Number(localStorage.getItem('crate-speech-speed'))||1;
let voice='';
async function settings(host:HTMLElement){
    const state=await request({op:'settings'});
    const box=panel(host,'Listening on this computer');
    const bar=actions(box);
    const mode=document.createElement('select');
    mode.add(new Option('Read automatically','auto'));
    mode.add(new Option('Announce and wait','wait'));
    mode.value=state.automatic?'auto':'wait';
    bar.append(mode);
    const rate=input(bar,'Speech speed',String(speed),'number');
    rate.min='0.6';rate.max='2';rate.step='0.1';
    const folder=input(box,'Workspace for new sessions',state.workspace);
    folder.id='session-workspace';
    const browse=document.createElement('button');
    browse.dataset.browse='workspace';
    browse.textContent='Choose folder';
    box.append(browse);
    button(actions(box),'Save settings',async ()=>{
        if(!rate.reportValidity())return;
        const result=await request({op:'saveSettings',automatic:mode.value==='auto',workspace:folder.value});
        automatic=result.automatic;
        speed=Number(rate.value)||1;
        localStorage.setItem('crate-speech-speed',String(speed));
        notify('Settings saved.');
    },'primary');
}

let listening=false, paused=false, generation=0;
let row:Data|null=null;
let index=0;
let remote:HTMLAudioElement|null=null;
let interrupted='';
let timer=0;
let status='';

function transport(){
    toolbar.replaceChildren();
    button(toolbar,listening?'Stop listening':'Start listening',async ()=>{
        if(listening){stop();return;}
        const state=await request({op:'settings'});
        automatic=state.automatic;
        listening=true;
        transport();
        if(!row)await poll();
    },'primary');
    if(row){
        button(toolbar,paused?'Play':'Pause',()=>{
            paused=!paused;
            cancel();
            if(paused)restore();else step();
            transport();
        });
        button(toolbar,'Repeat',()=>{index=0;paused=false;step();});
        button(toolbar,'Next',()=>finish());
        if(!listening)button(toolbar,'Stop',stop);
    }
    section(toolbar,'','session-status').textContent=status;
}

function cancel(){
    generation++;
    clearTimeout(timer);
    if(remote){remote.pause();remote=null;}
    window.speechSynthesis?.cancel();
}
function restore(){
    if(interrupted && interrupted===media.currentSrc && media.paused)void media.play().catch(()=>{});
    interrupted='';
}
function stop(){
    cancel();restore();
    listening=false;paused=false;row=null;status='';
    transport();
}
function fail(error:Error){
    stop();
    notify(error.message);
}
async function speak(text:string,done:()=>void){
    cancel();
    if(!media.paused){interrupted=media.currentSrc;media.pause();}
    const token=generation;
    const complete=()=>{if(token===generation)done();};
    const error=()=>{if(token===generation)fail(new Error('Could not read aloud. Check the selected voice.'));};
    if(voice){
        const result=await request({op:'speech',text,voice});
        if(token!==generation)return;
        remote=new Audio('data:audio/mpeg;base64,'+result.audio);
        remote.playbackRate=speed;
        remote.onended=complete;
        remote.onerror=error;
        await remote.play();
    }else{
        const utterance=new SpeechSynthesisUtterance(text);
        utterance.rate=speed;
        utterance.onend=complete;
        utterance.onerror=error;
        speechSynthesis.speak(utterance);
    }
}
function readText(text:string){
    const resume=!!row && !paused;
    void speak(text,()=>{if(resume)step();else restore();}).catch(fail);
}
function playRow(reply:Data,announce=false){
    row=reply;
    paused=false;
    index=reply.heard?0:reply.position;
    status=reply.name;
    transport();
    if(announce){
        void speak(reply.name+'. New reply.',()=>{
            if(automatic)step();
            else{paused=true;restore();transport();}
        }).catch(fail);
    }else step();
}
function step(){
    if(!row || paused)return;
    if(index>=row.parts.length){void finish().catch(fail);return;}
    transport();
    void speak(row.parts[index],()=>{
        index++;
        if(index===row!.parts.length){void finish().catch(fail);return;}
        const version=generation;
        void request({op:'progress',seq:row!.seq,position:index,heard:false}).then(()=>{
            if(version===generation)step();
        }).catch(fail);
    }).catch(fail);
}
async function finish(){
    if(!row)return;
    cancel();
    const version=generation;
    await request({op:'progress',seq:row.seq,position:0,heard:true});
    if(version!==generation)return;
    row=null;status='';restore();transport();
    if(listening)await poll();
}
async function poll(){
    if(!listening || row)return;
    const version=generation;
    try{
        const response=await request({op:'queue'});
        if(version!==generation || !listening)return;
        if(response.rows.length){playRow(response.rows[0],true);return;}
        status='Waiting for replies';
    }catch{
        status='Waiting for the home computer';
    }
    transport();
    timer=window.setTimeout(poll,5000);
}
