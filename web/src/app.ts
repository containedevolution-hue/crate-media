import Hls from 'hls.js';
type Stream = {
    index: number;
    codec_name: string;
    tags?: {
        title?: string;
        language?: string;
    };
};
type Item = {
    id: string;
    kind: string;
    title: string;
    series: string;
    season: number;
    episode: number;
    artist: string;
    album: string;
    track: number;
    duration: number;
    container: string;
    video: string;
    audio: string;
    width: number;
    height: number;
    available: boolean;
    added: number;
    artwork: boolean;
    artwork_version: string;
    description: string;
    position: number;
    updated: number;
    streams: {
        audio: Stream[];
        subtitles: Stream[];
    };
};
type Playlist = {
    id: string;
    name: string;
    items: string[];
};
type Playback = {
    id: string;
    url: string;
    mode: string;
    offset: number;
    position: number;
    item: Item;
    subtitle_url: string | null;
};
const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;
const app = $('app'), dialog = $<HTMLDialogElement>('dialog'), video = $<HTMLVideoElement>('video');
let items: Item[] = [], lists: Playlist[] = [], view = 'home', musicTab = 'albums', owner = false, search = '', group = '', groupType = '', season: number | null = null;
let current: Playback | null = null, hls: Hls | null = null, queue: string[] = [], queueIndex = 0, shuffle = false, repeat = 'off', noticeTimer = 0, poll: number | undefined, recovering = false, playRequest = 0, recoveryAttempts = 0;
const esc = (s: unknown) => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));
const clock = (s: number) => { s = Math.max(0, Math.floor(s || 0)); return s >= 3600 ? `${Math.floor(s / 3600)}:${String(Math.floor(s / 60) % 60).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}` : `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
const art = (i: Item) => `/api/v1/items/${i.id}/artwork?v=${i.artwork_version}`;
const canResume = (i: Item) => i.position > 8 && i.position < i.duration - 20;
async function api(path: string, method = 'GET', body?: unknown): Promise<any> { const response = await fetch('/api/v1/' + path, { method, credentials: 'same-origin', headers: body instanceof Blob ? {} : body === undefined ? {} : { 'Content-Type': 'application/json' }, body: body === undefined ? undefined : body instanceof Blob ? body : JSON.stringify(body) }); const value = await response.json().catch(() => ({ error: 'The home computer is unavailable.' })); if (!response.ok)
    throw new Error(value.error || 'The request could not be completed.'); return value; }
function notice(message: string) { $('notice').textContent = message; $('notice').hidden = false; clearTimeout(noticeTimer); noticeTimer = window.setTimeout(() => $('notice').hidden = true, 9000); }
function modal(html: string) { $('dialog-body').innerHTML = html; if (!dialog.open)
    dialog.showModal(); }
function card(i: Item, opts: {
    title?: string;
    sub?: string;
    group?: string;
    type?: string;
    square?: boolean;
} = {}) { return `<button class="card" ${opts.group !== undefined ? `data-group="${esc(opts.group)}" data-group-type="${opts.type}"` : `data-item="${i.id}"`}><div class="poster${opts.square ? ' square' : ''}">${i.artwork ? `<img src="${art(i)}" alt="" loading="lazy">` : `<span class="letter">${esc((opts.title || i.title).slice(0, 1))}</span>`}${canResume(i) ? `<span class="progress" style="width:${Math.min(100, i.position / i.duration * 100)}%"></span>` : ''}</div><strong>${esc(opts.title || i.title)}</strong><small>${esc(opts.sub || (i.kind === 'music' ? i.artist : i.kind === 'games' ? (i.container === 'gbc' ? 'Game Boy Color' : 'Game Boy') : clock(i.duration)))}</small></button>`; }
function grouped(kind: string, key: 'series' | 'album' | 'artist') { const groups = new Map<string, Item[]>(); for (const i of items.filter(i => i.kind === kind)) {
    const k = key === 'album' ? JSON.stringify([i.artist, i.album]) : i[key] || 'Untitled';
    if (!groups.has(k))
        groups.set(k, []);
    groups.get(k)!.push(i);
} return [...groups].sort((a, b) => a[0].localeCompare(b[0])); }
function cardsFor(kind: string) { if (kind === 'tv')
    return grouped('tv', 'series').map(([name, rows]) => card(rows.find(i => i.artwork) || rows[0], { title: name, sub: `${rows.length} episodes`, group: name, type: 'series' })).join(''); if (kind === 'music')
    return grouped('music', 'album').map(([name, rows]) => card(rows.find(i => i.artwork) || rows[0], { title: rows[0].album, sub: rows[0].artist, group: name, type: 'album', square: true })).join(''); return items.filter(i => i.kind === kind).map(i => card(i)).join(''); }
function section(title: string, body: string) { return body ? `<section><div class="section-head"><h2>${title}</h2></div><div class="row">${body}</div></section>` : ''; }
function song(i: Item, n: number) { return `<div class="song"><span class="song-number">${n + 1}</span>${i.artwork ? `<img src="${art(i)}" alt="" loading="lazy">` : ''}<button data-play="${i.id}"><strong>${esc(i.title)}</strong><small>${esc(i.artist)} · ${esc(i.album)}</small></button><output>${clock(i.duration)}</output><button data-enqueue="${i.id}" aria-label="Add to queue">＋</button><button data-item="${i.id}" aria-label="Song details">•••</button></div>`; }
function empty(title: string, body: string) { return `<div class="empty"><span class="eyebrow">Crate media</span><h1>${title}</h1><p>${body}</p>${owner ? '<button class="primary" data-view="server">Choose media folders</button>' : ''}</div>`; }
function render() {
    document.querySelectorAll('[data-view]').forEach(el => el.classList.toggle('active', (el as HTMLElement).dataset.view === view));
    if (view === 'sessions' && owner) {
        const host = document.createElement('div');
        app.replaceChildren(host);
        void attempt(async () => {
            const sessions = await import('./sessions');
            if (host.isConnected) sessions.mount(host, (body) => api('admin/sessions','POST',body), esc, notice, video);
        });
        return;
    }
    if (view === 'server') {
        void renderServer();
        return;
    }
    if (group) {
        const key = groupType as 'series' | 'album' | 'artist';
        const rows = items.filter(i => (key === 'album' ? JSON.stringify([i.artist, i.album]) : i[key]) === group).sort((a, b) => key === 'series' ? a.season - b.season || a.episode - b.episode : a.track - b.track || a.title.localeCompare(b.title));
        const chosen = key === 'series' && season !== null ? rows.filter(i => i.season === season) : rows;
        app.innerHTML = `<button class="quiet" data-back-group>← Back</button><div class="section-head"><h1>${esc(key === 'album' ? rows[0]?.album : group)}</h1><button class="primary" data-play-list="group">Play ${key === 'series' ? 'episodes' : 'all'}</button></div>${key === 'series' ? `<div class="chips"><button data-season="" class="${season === null ? 'active' : ''}">All seasons</button>${[...new Set(rows.map(i => i.season))].map(s => `<button data-season="${s}" class="${s === season ? 'active' : ''}">Season ${s}</button>`).join('')}</div><div class="grid">${chosen.map(i => card(i, { title: `${i.episode ? `${i.episode}. ` : ''}${i.title}` })).join('')}</div>` : `<div class="songs">${chosen.map(song).join('')}</div>`}`;
        return;
    }
    if (view === 'home') {
        const latest = [...items].sort((a, b) => b.added - a.added);
        const continuing = items.filter(canResume).sort((a, b) => b.updated - a.updated);
        const hero = continuing[0] || latest.find(i => i.kind !== 'music') || latest[0];
        app.innerHTML = hero ? `<section class="hero">${hero.artwork ? `<img src="${art(hero)}" alt="">` : ''}<div class="hero-content"><span class="eyebrow">${canResume(hero) ? 'Pick up where you left off' : 'In your crate'}</span><h1>${esc(hero.title)}</h1><p>${esc(hero.description || 'Your movies, shows and music. At home, wherever you are.')}</p><div class="actions"><button class="primary" data-play="${hero.id}">${canResume(hero) ? '▶ Resume' : '▶ Play'}</button><button data-item="${hero.id}">Details</button></div></div></section>${section('Continue watching', continuing.filter(i => i.kind !== 'music').map(i => card(i)).join(''))}${section('Movies', cardsFor('movies'))}${section('TV shows', cardsFor('tv'))}${section('Music', cardsFor('music'))}${section('Games', cardsFor('games'))}` : empty('Your collection starts here.', owner ? 'Choose your media folders on this computer. Originals stay exactly where you keep them.' : 'Add media folders using Crate media on your home computer.');
        return;
    }
    if (view === 'games') {
        app.innerHTML=`<div class="section-head"><h1>Games</h1><button data-add-games>Add games</button><input id="game-files" type="file" accept=".gb,.gbc,.zip" multiple hidden></div><p>Game Boy and Game Boy Color · Add cartridges or a ZIP collection.</p><div class="grid">${cardsFor('games') || empty('Your games belong here.', 'Add cartridges here, or choose a Games folder on your home computer.')}</div>`;
        document.querySelector<HTMLElement>('[data-add-games]')!.onclick=()=>$<HTMLInputElement>('game-files').click();
        $<HTMLInputElement>('game-files').onchange=()=>{const files=$<HTMLInputElement>('game-files').files;if(files?.length)void attempt(async()=>{const {importGames}=await import('./game-import');await importGames(files,notice);await refresh();});};
        return;
    }
    if (view === 'movies' || view === 'tv') {
        const title = view === 'movies' ? 'Movies' : 'TV shows';
        app.innerHTML = `<div class="section-head"><h1>${title}</h1></div><div class="grid">${cardsFor(view) || empty(`No ${title.toLowerCase()} yet.`, 'Add a folder on your home computer to fill this shelf.')}</div>`;
        return;
    }
    if (view === 'music') {
        let body = '';
        if (musicTab === 'songs')
            body = `<div class="songs">${items.filter(i => i.kind === 'music').map(song).join('')}</div>`;
        else if (musicTab === 'playlists')
            body = `<button class="primary" data-new-playlist>Create playlist</button>${lists.map(p => `<div class="device"><div><strong>${esc(p.name)}</strong><small>${p.items.length} songs</small></div><button data-playlist="${p.id}">Open</button></div>`).join('')}`;
        else {
            const key = musicTab === 'artists' ? 'artist' : 'album';
            body = `<div class="grid">${grouped('music', key).map(([name, rows]) => card(rows.find(i => i.artwork) || rows[0], { title: key === 'album' ? rows[0].album : name, sub: key === 'artist' ? `${rows.length} songs` : rows[0].artist, group: name, type: key, square: true })).join('')}</div>`;
        }
        app.innerHTML = `<h1>Music</h1><div class="chips">${['albums', 'artists', 'songs', 'playlists'].map(t => `<button data-music-tab="${t}" class="${t === musicTab ? 'active' : ''}">${t[0].toUpperCase() + t.slice(1)}</button>`).join('')}</div>${body || empty('No music yet.', 'Add your music folder on the home computer.')}`;
        return;
    }
    if (view === 'search') {
        app.innerHTML = '<h1>Find something in your crate.</h1><input class="search-input" id="search" type="search" placeholder="Movies, shows, artists, albums…" aria-label="Search collection"><div id="search-results" class="grid"></div>';
        $<HTMLInputElement>('search').value = search;
        $('search').addEventListener('input', () => { search = $<HTMLInputElement>('search').value; searchResults(); });
        searchResults();
    }
}
function searchResults() { const q = search.trim().toLowerCase(); $('search-results').innerHTML = q ? items.filter(i => [i.title, i.series, i.artist, i.album].some(s => s.toLowerCase().includes(q))).map(i => card(i, { square: i.kind === 'music' })).join('') || '<p>No matches in your collection.</p>' : ''; }
async function refresh() { const data = await api('library'); items = data.items; lists = await api('playlists'); render(); }
function navigate(next: string) { view = next; group = ''; season = null; window.scrollTo(0, 0); render(); if (next !== 'server' && next !== 'sessions')
    void attempt(refresh); }
function details(id: string) { const i = items.find(x => x.id === id); if (!i)
    return; modal(`<div class="detail">${i.artwork ? `<img class="detail-art" src="${art(i)}" alt="">` : ''}<span class="eyebrow">${i.kind === 'tv' ? `${esc(i.series)} · Season ${i.season}` : i.kind === 'music' ? esc(i.artist) : i.kind === 'games' ? (i.container === 'gbc' ? 'Game Boy Color' : 'Game Boy') : 'Movie'}</span><h1>${esc(i.title)}</h1><p>${i.kind==='games'?'Cartridge':clock(i.duration)}${i.width && i.kind!=='games' ? ` · ${i.width} × ${i.height}` : ''}${!i.available ? ' · Drive unavailable' : ''}</p><p>${esc(i.description)}</p><div class="actions"><button class="primary" data-play="${id}" ${i.available ? '' : 'disabled'}>${canResume(i) ? 'Resume' : 'Play'}</button>${canResume(i) ? `<button data-restart="${id}">Play from beginning</button>` : ''}<button data-edit="${id}">Edit details</button>${i.kind === 'music' ? `<button data-enqueue="${id}">Add to queue</button><button data-add-playlist="${id}">Add to playlist</button>` : ''}</div></div>`); }
function editor(id: string) { const i = items.find(x => x.id === id)!; modal(`<h2>Edit details</h2><form id="edit-form"><div class="fields"><label class="wide">Title<input name="title" value="${esc(i.title)}" required maxlength="300"></label>${i.kind === 'tv' ? `<label class="wide">Show<input name="series" value="${esc(i.series)}" maxlength="300"></label><label>Season<input name="season" type="number" value="${i.season}" min="0"></label><label>Episode<input name="episode" type="number" value="${i.episode}" min="0"></label>` : i.kind === 'music' ? `<label>Artist<input name="artist" value="${esc(i.artist)}"></label><label>Album<input name="album" value="${esc(i.album)}"></label><label>Track<input name="track" type="number" value="${i.track}" min="0"></label>` : ''}<label class="wide">Description<textarea name="description" maxlength="4000">${esc(i.description)}</textarea></label><label class="wide">Artwork (JPEG, PNG or WebP)<input name="art" type="file" accept="image/jpeg,image/png,image/webp"></label></div><button class="primary">Save details</button></form>`); $('edit-form').addEventListener('submit', e => { e.preventDefault(); void attempt(async () => { const form = new FormData(e.target as HTMLFormElement); const body: Record<string, unknown> = {}; for (const [k, v] of form) {
    if (k === 'art')
        continue;
    body[k] = ['season', 'episode', 'track'].includes(k) ? Number(v) : v;
} await api('items/' + id, 'PUT', body); const file = form.get('art') as File; if (file?.size)
    await api(`items/${id}/artwork`, 'PUT', file); dialog.close(); await refresh(); }); }); }
function supportedCodecs() { const v = document.createElement('video'), a = document.createElement('audio'); const codecs: string[] = []; for (const [name, mime] of [['h264', 'video/mp4; codecs="avc1.42E01E"'], ['hevc', 'video/mp4; codecs="hvc1"'], ['vp9', 'video/webm; codecs="vp9"'], ['av1', 'video/mp4; codecs="av01.0.08M.08"']])
    if (v.canPlayType(mime))
        codecs.push(name); for (const [name, mime] of [['aac', 'audio/mp4; codecs="mp4a.40.2"'], ['mp3', 'audio/mpeg'], ['flac', 'audio/flac'], ['opus', 'audio/ogg; codecs="opus"'], ['vorbis', 'audio/ogg; codecs="vorbis"'], ['pcm_s16le', 'audio/wav']])
    if (a.canPlayType(mime))
        codecs.push(name); return codecs; }
async function play(id: string, position?: number, keepQueue = false) {
    const game=items.find(i=>i.id===id);if(game?.kind==='games'){dialog.close();video.pause();const {openGame}=await import('./game-host');openGame(id,game.title,notice);return;}
    recoveryAttempts = 0;
    const item = items.find(i => i.id === id);
    if (!item)
        return;
    if (!item.available)
        throw new Error('Reconnect the media drive on your home computer.');
    if (!keepQueue) {
        queue = item.kind === 'music' ? items.filter(i => i.kind === 'music' && i.album === item.album && i.artist === item.artist).sort((a, b) => a.track - b.track || a.title.localeCompare(b.title)).map(i => i.id) : item.kind === 'tv' ? items.filter(i => i.kind === 'tv' && i.series === item.series).sort((a, b) => a.season - b.season || a.episode - b.episode).map(i => i.id) : [id];
        queueIndex = Math.max(0, queue.indexOf(id));
    }
    await startPlayback(item, position ?? (canResume(item) ? item.position : 0));
}
async function startPlayback(item: Item, position: number) {
    const request = ++playRequest;
    const old = current;
    if (old) {
        await saveProgress();
        if (request !== playRequest)
            return;
        current = null;
        hls?.destroy();
        hls = null;
        video.pause();
        await api('playback/' + old.id, 'DELETE').catch(() => { });
    }
    if (request !== playRequest)
        return;
    video.onloadedmetadata = null;
    const session: Playback = await api('playback', 'POST', { item_id: item.id, position, native: false, codecs: supportedCodecs(), quality: $<HTMLSelectElement>('quality').value, audio_index: $<HTMLSelectElement>('audio').value === '' ? null : Number($<HTMLSelectElement>('audio').value), subtitle_index: $<HTMLSelectElement>('subtitle').value === '' ? null : Number($<HTMLSelectElement>('subtitle').value) });
    if (request !== playRequest) {
        await api('playback/' + session.id, 'DELETE').catch(() => { });
        return;
    }
    current = session;
    dialog.close();
    $('player').hidden = false;
    $('player').classList.toggle('video-playing', item.kind !== 'music');
    $('playing-kind').textContent = item.kind === 'music' ? 'Now listening' : 'Now watching';
    $('playing-title').textContent = item.title;
    $('duration').textContent = clock(item.duration);
    $<HTMLInputElement>('seek').max = String(item.duration);
    $('full').hidden = item.kind === 'music';
    $('quality-label').hidden = item.kind === 'music';
    const oldAudio = $<HTMLSelectElement>('audio').value, oldSub = $<HTMLSelectElement>('subtitle').value;
    $<HTMLSelectElement>('audio').innerHTML = '<option value="">Default</option>' + (item.streams?.audio || []).map(s => `<option value="${s.index}">${esc(s.tags?.title || s.tags?.language || s.codec_name)} (${s.index})</option>`).join('');
    $<HTMLSelectElement>('subtitle').innerHTML = '<option value="">Off</option>' + (item.streams?.subtitles || []).map(s => `<option value="${s.index}">${esc(s.tags?.title || s.tags?.language || s.codec_name)} (${s.index})</option>`).join('');
    $<HTMLSelectElement>('audio').value = oldAudio;
    $<HTMLSelectElement>('subtitle').value = oldSub;
    video.querySelectorAll('track').forEach(t => t.remove());
    if (session.subtitle_url) {
        const track = document.createElement('track');
        track.kind = 'subtitles';
        track.label = 'Subtitles';
        track.src = session.subtitle_url;
        track.default = true;
        video.append(track);
    }
    if (session.mode === 'direct') {
        video.src = session.url;
        video.onloadedmetadata = () => { video.currentTime = session.position; void video.play().catch(e => notice(e.message)); };
    }
    else if (video.canPlayType('application/vnd.apple.mpegurl')) {
        video.src = session.url;
        void video.play().catch(e => notice(e.message));
    }
    else if (Hls.isSupported()) {
        hls = new Hls({ maxBufferLength: 45, maxMaxBufferLength: 60, maxBufferSize: 64 * 1024 * 1024, liveSyncDurationCount: 3, startPosition: 0 });
        hls.loadSource(session.url);
        hls.attachMedia(video);
        hls.on(Hls.Events.MANIFEST_PARSED, () => void video.play().catch(e => notice(e.message)));
        hls.on(Hls.Events.ERROR, (_, e) => { if (e.fatal)
            void recover(); });
    }
    else
        throw new Error('This browser cannot play the stream. Use the Android app or a current browser.');
}
const position = () => current ? Math.min(current.item.duration, current.offset + video.currentTime) : 0;
async function saveProgress() { if (!current)
    return; const p = position(); current.item.position = p; await api('progress', 'PUT', { item_id: current.item.id, position: p, session_id: current.id }).catch(() => { }); }
async function recover() { if (recovering || !current)
    return; recovering = true; const item = current.item, pos = position(); try {
    if (++recoveryAttempts > 3) {
        video.pause();
        notice('Playback stopped. Check the home connection or choose another quality.');
        return;
    }
    if (current.mode !== 'convert')
        $<HTMLSelectElement>('quality').value = '1080p';
    await startPlayback(item, pos);
}
catch (e) {
    notice((e as Error).message);
}
finally {
    recovering = false;
} }
async function seek(to: number) { if (!current)
    return; to = Math.max(0, Math.min(current.item.duration, to)); if (current.mode === 'direct')
    video.currentTime = to;
else
    await startPlayback(current.item, to); }
async function nextSong(direction = 1) { if (!queue.length)
    return; if (repeat === 'one' && direction === 1) {
    await play(queue[queueIndex], 0, true);
    return;
} const n = shuffle ? Math.floor(Math.random() * queue.length) : queueIndex + direction; if (n < 0 || n >= queue.length) {
    if (repeat !== 'all') {
        video.pause();
        return;
    }
    queueIndex = (n + queue.length) % queue.length;
}
else
    queueIndex = n; await play(queue[queueIndex], 0, true); }
async function closePlayer() { ++playRequest; await saveProgress(); const old = current; current = null; hls?.destroy(); hls = null; video.pause(); video.removeAttribute('src'); video.load(); $('player').hidden = true; if (old)
    await api('playback/' + old.id, 'DELETE').catch(() => { }); }
function showQueue() { modal(`<h2>Up next</h2>${queue.map((id, n) => { const i = items.find(i => i.id === id); return i ? `<div class="device"><div>${n === queueIndex ? '▶ ' : ''}${esc(i.title)}</div><button data-queue-play="${n}">Play</button><button data-queue-up="${n}" aria-label="Move up">↑</button><button data-queue-remove="${n}" aria-label="Remove from queue">✕</button></div>` : ''; }).join('') || '<p>Your queue is empty.</p>'}`); }
function playlistDialog(id: string) { const p = lists.find(p => p.id === id)!; modal(`<h2>${esc(p.name)}</h2><div class="actions"><button class="primary" data-play-list="${id}">Play all</button><button data-delete-playlist="${id}">Delete playlist</button></div>${p.items.map((id, n) => { const i = items.find(i => i.id === id); return i ? `<div class="device"><div>${esc(i.title)}</div><button data-play="${id}">Play</button><button data-list-up="${p.id}:${n}">↑</button><button data-list-remove="${p.id}:${n}">✕</button></div>` : ''; }).join('')}`); }
async function renderServer() {
    if (!owner) {
        app.innerHTML = empty('Open the desktop shortcut.', 'Use the Crate media shortcut on your home computer to unlock server administration.');
        return;
    }
    const [status, roots, devices, pending, connection] = await Promise.all([api('admin/status'), api('admin/roots'), api('admin/devices'), api('admin/pending'), api('connection')]);
    const s = status.settings;
    app.innerHTML = `<h1>Your home server</h1><p>Originals stay in your folders. Only approved devices can stream them.</p><section class="panel"><h2>Media folders</h2><p>${status.scanning ? 'Reading the selected folders…' : 'Folders are checked automatically. New files appear after indexing.'}</p>${roots.map((r: any) => `<div class="root-entry"><div><strong>${r.kind === 'tv' ? 'TV Shows' : r.kind === 'music' ? 'Music' : r.kind === 'games' ? 'Games' : 'Movies'}</strong><small>${esc(r.path)}</small></div><button data-remove-root="${r.id}">Disconnect folder</button></div>`).join('')}<div class="actions"><button data-browse="movies">Add movies</button><button data-browse="tv">Add TV shows</button><button data-browse="music">Add music</button><button data-browse="games">Add games</button><button data-scan>Scan now</button></div></section><section class="panel"><h2>Phone storage and direct sync</h2><p>In Android, open <strong>On phone</strong> to add files, watch a selected folder or download chosen titles. Copies from your phone appear automatically in the incoming media folders above.</p><p>For direct Wi-Fi or USB sync, choose this computer's matching private address in the phone app. Connect a USB cable and enable USB tethering on the phone to create a wired network connection.</p>${connection.addresses.map((a: any) => `<p><strong>${esc(a.name)}</strong> · ${esc(a.address)}</p>`).join('')}<p>The secure home hostname and pairing remain in use. USB speed depends on the cable and phone.</p></section><section class="panel"><h2>Connect a device</h2><p>Choose Media for a shared device. Owner also allows access to private Sessions, sending instructions and reviewing approvals. Only choose it for your own phone.</p><div class="actions"><button class="primary" data-invite>Media QR code</button><button data-owner-invite>Owner QR code</button><button data-manual-invite>Create pairing code</button></div><div id="invitation"></div><div id="pending">${pendingRows(pending)}</div><h3>Approved devices</h3>${devices.map((d: any) => `<div class="device"><div><strong>${esc(d.name)}</strong></div><button data-revoke="${d.id}">Revoke access</button></div>`).join('') || '<p>No devices paired yet.</p>'}</section><section class="panel"><h2>Secure internet connection</h2><p>Reserve a free name at <a href="https://www.duckdns.org/" target="_blank" rel="noreferrer">DuckDNS</a>. Enter it and the token here. Forward TCP ports 80 and 443 on your router to this computer. Your media travels directly between home and your device.</p><form id="settings"><div class="fields"><label>DuckDNS name<input name="duckdns_name" value="${esc(s.duckdns_name)}" placeholder="your-home-name"></label><label>DuckDNS token<input name="duckdns_token" type="password" autocomplete="off" placeholder="${s.has_duckdns_token ? 'Saved — leave blank to keep' : 'Paste your token'}"></label><label class="wide">Secure address<input name="public_url" type="url" value="${esc(s.public_url)}" placeholder="https://your-home-name.duckdns.org"></label><label>FFmpeg program<input name="ffmpeg" value="${esc(s.ffmpeg)}"></label><label>FFprobe program<input name="ffprobe" value="${esc(s.ffprobe)}"></label><label class="wide">Caddy program<input name="caddy" value="${esc(s.caddy)}"></label></div><button class="primary">Save connection settings</button></form><p id="network-status">${esc(status.network?.message || 'Local server ready.')}</p><p>Keep the home computer powered on and awake. Crate media does not change your Windows sleep settings.</p></section><section class="panel"><h2>Crate media ${esc(status.version)}</h2><p>Apache 2.0 · Your library and device credentials stay on this computer.</p><a href="https://github.com/containedevolution-hue/crate-media/releases" target="_blank" rel="noreferrer">Release downloads and updates</a></section>`;
    $('settings').addEventListener('submit', e => { e.preventDefault(); void attempt(async () => { const f = new FormData(e.target as HTMLFormElement); const b = Object.fromEntries(f); if (!b.public_url && b.duckdns_name)
        b.public_url = `https://${b.duckdns_name}.duckdns.org`; await api('admin/settings', 'PUT', b); notice('Connection settings saved.'); await renderServer(); }); });
}
function pendingRows(pending: any[]) {
    return pending.map(p => '<div class="device"><div><strong>' + esc(p.name) +
        '</strong><small>' + (p.owner ? 'Owner · media and private Sessions' : 'Media only') +
        ' · Match on the device: ' + esc(p.verification) + '</small></div>' +
        '<button class="primary" data-approve="' + esc(p.id) + '"' +
        (p.owner ? ' data-owner>Approve owner' : '>Approve media') +
        '</button><button data-reject="' + esc(p.id) + '">Decline</button></div>').join('');
}

async function showPairing(ownerAccess: boolean, manual: boolean) {
    const box = $('invitation');
    const slot = document.createElement('div');
    box.replaceChildren(slot);
    const p = await api(ownerAccess ? 'admin/owner-invitation' : 'admin/invitations', 'POST');
    if (!slot.isConnected) return;
    if (manual) {
        slot.innerHTML = '<p class="pair-code">' + esc(groupCode(p.code)) + '</p><p>Media only · Enter this code in the app or browser. ' + esc(p.public_url || 'Set a secure address below.') + '</p>';
    } else {
        if (!p.public_url) throw new Error('Set the secure address in Server first.');
        const {default: qr} = await import('qrcode-generator');
        const matrix = qr(0, 'M');
        matrix.addData(JSON.stringify({crate:1, server:p.public_url, access:ownerAccess ? 'owner' : 'media', ticket:ownerAccess ? p.ticket : p.code}));
        matrix.make();
        const image = new Image();
        image.src = matrix.createDataURL(6,24);
        image.alt = ownerAccess ? 'Owner QR code' : 'Media QR code';
        image.style.cssText = 'width:min(100%,320px);height:auto;image-rendering:pixelated';
        slot.innerHTML = '<p><strong>' + (ownerAccess ? 'Owner · media and private Sessions' : 'Media only') + '</strong> · On Android tap Scan QR code under Connection or on the pairing screen. Compare the matching text before approval.</p>';
        slot.append(image);
    }
    const expiry = document.createElement('p');
    expiry.textContent = 'One use · expires in five minutes';
    slot.append(expiry);
    window.setTimeout(() => { slot.textContent = 'Code expired. Create another to pair a device.'; }, p.expires_in * 1000);
}

let folderKind = '', folderPath = '';
async function folders(path = '') { const data = await api('admin/directories?path=' + encodeURIComponent(path)); folderPath = data.path; modal(`<h2>Choose ${folderKind === 'tv' ? 'TV shows' : folderKind} folder</h2><p class="folder-path">${esc(data.path || 'This computer')}</p><div class="actions"><button data-folder="">This computer</button>${data.path ? `<button data-folder="${esc(data.parent)}">Up one folder</button><button class="primary" data-choose-folder>Use this folder</button>` : ''}</div><div class="folder-list">${data.directories.map((d: any) => `<button data-folder="${esc(d.path)}">▰ ${esc(d.name)}</button>`).join('') || '<p>No subfolders.</p>'}</div>`); }
function mediaCode(raw: string) {
    return raw.toUpperCase().replace(/[\s-]/g, '');
}
function groupCode(raw: string) {
    return (raw.match(/.{1,4}/g) || []).join('-') + (raw.length === 4 || raw.length === 8 ? '-' : '');
}
async function pairing() { app.innerHTML = `<div class="welcome"><span class="eyebrow">Welcome to your crate</span><h1>Bring your collection<br>closer.</h1><p>On your home computer, open Crate media → Server → Create pairing code. Enter that code below, then approve this device on the computer.</p><form id="pair-form" class="panel"><label>This device's name<input name="name" required maxlength="80" value="${esc(navigator.platform || 'My browser')}"></label><label>Media pairing code (10 characters)<input id="media-code" name="code" required autocomplete="one-time-code" autocapitalize="characters" spellcheck="false"></label><button class="primary">Request connection</button></form><div id="pair-status"></div></div>`;
    const field = $('media-code') as HTMLInputElement;
    field.addEventListener('input', e => {
        const left = groupCode(mediaCode(field.value.slice(0, field.selectionStart ?? field.value.length)));
        field.value = groupCode(mediaCode(field.value));
        const caret = left.length - ((e as InputEvent).inputType === 'deleteContentBackward' && left.endsWith('-') ? 1 : 0);
        field.setSelectionRange(caret, caret);
    });
    $('pair-form').addEventListener('submit', e => { e.preventDefault(); void attempt(async () => { const form = new FormData(e.target as HTMLFormElement);
        const raw = mediaCode(field.value);
        if (raw.length !== 10) throw new Error(raw.length === 16 ? 'That looks like a Sessions owner code. Use Server → Create pairing code first.' : 'Enter all 10 characters from Server → Create pairing code.');
        form.set('code', raw);
        const p = await api('pairing/request', 'POST', Object.fromEntries(form)); $('pair-status').innerHTML = `<p>Approve this device on the home computer. Match: <strong>${esc(p.verification)}</strong></p>`; clearInterval(poll); poll = window.setInterval(() => void attempt(async () => { const result = await api('pairing/claim', 'POST', { id: p.id, poll: p.poll }); if (!result.pending) {
    clearInterval(poll);
    await refresh();
} }), 2000); }); }); }
async function attempt(fn: () => Promise<void>) { try {
    await fn();
}
catch (e) {
    notice((e as Error).message);
} }
document.addEventListener('click', event => {
    const el = (event.target as HTMLElement).closest<HTMLElement>('button');
    if (!el)
        return;
    const d = el.dataset;
    void attempt(async () => {
        if (d.view) {
            navigate(d.view);
            return;
        }
        if (d.item) {
            details(d.item);
            return;
        }
        if (d.play) {
            $<HTMLSelectElement>('audio').value = '';
            $<HTMLSelectElement>('subtitle').value = '';
            await play(d.play);
            return;
        }
        if (d.restart) {
            await play(d.restart, 0);
            return;
        }
        if (d.edit) {
            editor(d.edit);
            return;
        }
        if (d.group !== undefined) {
            group = d.group;
            groupType = d.groupType || 'album';
            season = null;
            render();
            return;
        }
        if ('backGroup' in d) {
            group = '';
            render();
            return;
        }
        if ('season' in d) {
            season = d.season === '' ? null : Number(d.season);
            render();
            return;
        }
        if (d.musicTab) {
            musicTab = d.musicTab;
            render();
            return;
        }
        if (d.enqueue) {
            queue.push(d.enqueue);
            notice('Added to the queue.');
            return;
        }
        if (d.playList) {
            if (d.playList === 'group')
                queue = items.filter(i => (groupType === 'album' ? JSON.stringify([i.artist, i.album]) : i[groupType as 'series' | 'album' | 'artist']) === group && (season === null || i.season === season)).sort((a, b) => a.season - b.season || a.episode - b.episode || a.track - b.track).map(i => i.id);
            else
                queue = lists.find(p => p.id === d.playList)?.items || [];
            queueIndex = 0;
            if (queue.length)
                await play(queue[0], 0, true);
            return;
        }
        if ('queuePlay' in d) {
            queueIndex = Number(d.queuePlay);
            await play(queue[queueIndex], 0, true);
            return;
        }
        if ('queueUp' in d) {
            const n = Number(d.queueUp);
            if (n > 0)
                [queue[n - 1], queue[n]] = [queue[n], queue[n - 1]];
            queueIndex = current ? queue.indexOf(current.item.id) : 0;
            showQueue();
            return;
        }
        if ('queueRemove' in d) {
            queue.splice(Number(d.queueRemove), 1);
            queueIndex = current ? queue.indexOf(current.item.id) : 0;
            showQueue();
            return;
        }
        if ('newPlaylist' in d) {
            modal('<h2>Create playlist</h2><form id="new-playlist"><label>Name<input name="name" required maxlength="120"></label><button class="primary">Create</button></form>');
            $('new-playlist').addEventListener('submit', e => { e.preventDefault(); void attempt(async () => { await api('playlists', 'POST', { name: new FormData(e.target as HTMLFormElement).get('name'), items: [] }); dialog.close(); await refresh(); }); });
            return;
        }
        if (d.playlist) {
            playlistDialog(d.playlist);
            return;
        }
        if (d.addPlaylist) {
            modal(`<h2>Add to playlist</h2>${lists.map(p => `<button class="wide-action" data-list-add="${p.id}:${d.addPlaylist}">${esc(p.name)}</button>`).join('') || '<p>Create a playlist in Music → Playlists first.</p>'}`);
            return;
        }
        if (d.listAdd) {
            const [p, id] = d.listAdd.split(':');
            const list = lists.find(l => l.id === p)!;
            list.items.push(id);
            await api('playlists', 'POST', list);
            dialog.close();
            notice('Added to playlist.');
            return;
        }
        if (d.listRemove || d.listUp) {
            const [id, num] = (d.listRemove || d.listUp)!.split(':');
            const list = lists.find(l => l.id === id)!;
            const n = Number(num);
            if (d.listRemove)
                list.items.splice(n, 1);
            else if (n > 0)
                [list.items[n - 1], list.items[n]] = [list.items[n], list.items[n - 1]];
            await api('playlists', 'POST', list);
            playlistDialog(id);
            return;
        }
        if (d.deletePlaylist) {
            if (confirm('Delete this playlist? Your songs stay on disk.')) {
                await api('playlists/' + d.deletePlaylist, 'DELETE');
                dialog.close();
                await refresh();
            }
            return;
        }
        if (d.browse) {
            folderKind = d.browse;
            await folders();
            return;
        }
        if ('folder' in d) {
            await folders(d.folder);
            return;
        }
        if ('chooseFolder' in d) {
            if (folderKind === 'workspace') {
                const workspace = $<HTMLInputElement>('session-workspace');
                if (workspace) workspace.value = folderPath;
                dialog.close();
                return;
            }
            await api('admin/roots', 'POST', { kind: folderKind, path: folderPath });
            dialog.close();
            await renderServer();
            return;
        }
        if (d.removeRoot) {
            if (confirm('Disconnect this folder? All original files stay where they are.')) {
                await api('admin/roots/' + d.removeRoot, 'DELETE');
                await renderServer();
            }
            return;
        }
        if ('scan' in d) {
            await api('admin/scan', 'POST');
            await renderServer();
            return;
        }
        if ('invite' in d || 'ownerInvite' in d || 'manualInvite' in d) {
            await showPairing('ownerInvite' in d, 'manualInvite' in d);
            return;
        }
        if (d.approve || d.reject) {
            const action = !d.approve ? '' : 'owner' in d ? '/approve-owner' : '/approve';
            await api('admin/pending/' + (d.approve || d.reject) + action, d.approve ? 'POST' : 'DELETE');
            if ($('invitation')) $('invitation').textContent = d.approve ? 'Approved. Check your phone for confirmation.' : 'Request declined.';
            const rows = await api('admin/pending');
            if ($('pending')) $('pending').innerHTML = pendingRows(rows);
            return;
        }
        if (d.revoke) {
            if (confirm('Revoke this device and stop its playback?')) {
                await api('admin/devices/' + d.revoke, 'DELETE');
                await renderServer();
            }
            return;
        }
    });
});
$('close-dialog').onclick = () => dialog.close();
dialog.addEventListener('click', e => { if (e.target === dialog)
    dialog.close(); });
$('server').onclick = () => navigate('server');
$('close-player').onclick = () => void closePlayer();
$('play-pause').onclick = () => { if (video.paused)
    void video.play().catch(e => notice(e.message));
else
    video.pause(); };
$('backward').onclick = () => void attempt(() => seek(position() - 10));
$('forward').onclick = () => void attempt(() => seek(position() + 10));
$('previous').onclick = () => void attempt(() => nextSong(-1));
$('next').onclick = () => void attempt(() => nextSong());
$('seek').addEventListener('change', () => void attempt(() => seek(Number($<HTMLInputElement>('seek').value))));
$('volume').addEventListener('input', () => video.volume = Number($<HTMLInputElement>('volume').value));
$('full').onclick = () => { if (document.fullscreenElement)
    void document.exitFullscreen();
else
    void $('player').requestFullscreen(); };
$('shuffle').onclick = () => { $('shuffle').textContent = (shuffle = !shuffle) ? 'Shuffle on' : 'Shuffle off'; };
$('repeat').onclick = () => { repeat = repeat === 'off' ? 'all' : repeat === 'all' ? 'one' : 'off'; $('repeat').textContent = 'Repeat ' + repeat; };
$('show-queue').onclick = showQueue;
for (const id of ['quality', 'audio', 'subtitle'])
    $(id).addEventListener('change', () => { if (current)
        void attempt(() => startPlayback(current!.item, position())); });
video.addEventListener('timeupdate', () => { if (current) {
    $('time').textContent = clock(position());
    $<HTMLInputElement>('seek').value = String(position());
} });
video.addEventListener('play', () => $('play-pause').textContent = 'Pause');
video.addEventListener('pause', () => { $('play-pause').textContent = 'Play'; void saveProgress(); });
video.addEventListener('ended', () => { void attempt(async () => { await saveProgress(); await nextSong(); }); });
video.addEventListener('error', () => { if (current)
    void recover(); });
setInterval(() => void saveProgress(), 10000);
document.addEventListener('visibilitychange', () => { if (document.hidden)
    void saveProgress(); });
setInterval(() => { if (owner && $('pending') && !dialog.open)
    void api('admin/pending').then(p => { const el = document.getElementById('pending'); if (el)
        el.innerHTML = pendingRows(p); }).catch(() => { }); }, 3000);
void (async () => { try {
    const params = new URLSearchParams(location.hash.slice(1));
    const key = params.get('owner');
    if (key) {
        history.replaceState(null, '', location.pathname);
        await api('admin/unlock', 'POST', { key });
    }
    try {
        await api('admin/status');
        owner = true;
        $('server').hidden = false;
        $('sessions').hidden = false;
    }
    catch { }
    await refresh();
}
catch {
    await pairing();
} })();
