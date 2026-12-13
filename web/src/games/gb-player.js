'use strict';
// Game Boy / Game Boy Color player over the bundled binjgb WebAssembly core (MIT, vendor/binjgb).
(() => {
  const W = 160, H = 144, AUDIO_FRAMES = 4096, LATENCY = 0.1;
  const TICKS_PER_SEC = 4194304, TICKS_PER_60 = Math.floor(TICKS_PER_SEC / 60), MAX_UPDATE_SEC = 5 / 60;
  const EV_NEW_FRAME = 1, EV_AUDIO_FULL = 2, EV_UNTIL = 4;
  let modulePromise = null;
  function loadModule() {
    modulePromise ||= (async () => {
      const base = new URL('vendor/binjgb/', new URL('./', document.baseURI)).href;
      await new Promise((resolve, reject) => { const s = document.createElement('script'); s.src = base + 'binjgb.js'; s.onload = resolve; s.onerror = () => reject(Error('Could not load the Game Boy core.')); document.head.append(s); });
      const response = await fetch(base + 'binjgb.wasm');
      if(!response.ok)throw Error('Could not load the Game Boy core.');
      const wasmBinary = await response.arrayBuffer();
      return await Binjgb({ wasmBinary });
    })();
    modulePromise.catch(() => { modulePromise = null; });
    return modulePromise;
  }
  const view = (m, ptr, size) => new Uint8Array(m.HEAP8.buffer, ptr, size);

  async function start({ canvas, rom, extRam, state, onBatteryRam, onStatus }) {
    const m = await loadModule();
    const ctx = canvas.getContext('2d');
    canvas.width = W; canvas.height = H;
    const image = ctx.createImageData(W, H);
    const audioCtx = new (window.AudioContext || window.webkitAudioContext)();
    const gain = audioCtx.createGain(); gain.connect(audioCtx.destination);
    const size = (rom.byteLength + 0x7fff) & ~0x7fff;
    const romPtr = m._malloc(size);
    view(m, romPtr, size).fill(0).set(new Uint8Array(rom));
    const e = m._emulator_new_simple(romPtr, size, audioCtx.sampleRate, AUDIO_FRAMES, 2);
    if (!e) { m._free(romPtr); audioCtx.close(); throw Error('This does not look like a valid Game Boy ROM.'); }
    const joypad = m._joypad_new();
    m._emulator_set_default_joypad_callback(e, joypad);
    // WebAssembly memory can grow (e.g. when saving battery RAM), which detaches old views; re-view on every use.
    const frame = () => view(m, m._get_frame_buffer_ptr(e), m._get_frame_buffer_size(e));
    const audio = () => view(m, m._get_audio_buffer_ptr(e), m._get_audio_buffer_capacity(e));
    const withFile = (ptr, cb) => { const buf = view(m, m._get_file_data_ptr(ptr), m._get_file_data_size(ptr)); const out = cb(ptr, buf); m._file_data_delete(ptr); m._free(ptr); return out; };
    if (extRam) withFile(m._ext_ram_file_data_new(e), (ptr, buf) => { if (buf.byteLength === extRam.byteLength) { buf.set(new Uint8Array(extRam)); m._emulator_read_ext_ram(e, ptr); } });
    const readState = () => withFile(m._state_file_data_new(e), (ptr, buf) => { m._emulator_write_state(e, ptr); return new Uint8Array(buf); });
    const writeState = bytes => withFile(m._state_file_data_new(e), (ptr, buf) => { if (buf.byteLength !== bytes.byteLength) return false; buf.set(bytes); m._emulator_read_state(e, ptr); return true; });
    if(state&&!writeState(state)){m._joypad_delete(joypad);m._emulator_delete(e);m._free(romPtr);void audioCtx.close();throw Error('This saved game state is incompatible. Its original bytes are kept.');}
    const readExtRam = () => withFile(m._ext_ram_file_data_new(e), (ptr, buf) => { m._emulator_write_ext_ram(e, ptr); return new Uint8Array(buf); });

    const buttons = { up: m._set_joyp_up, down: m._set_joyp_down, left: m._set_joyp_left, right: m._set_joyp_right, a: m._set_joyp_A, b: m._set_joyp_B, start: m._set_joyp_start, select: m._set_joyp_select };
    // Keep independent button edges until an emulated frame can observe them.
    // No wall-clock release timers: an old tap must never release a newer hold.
    const pending = {}, desired = {};
    for (const name of Object.keys(buttons)) { pending[name] = []; desired[name] = false; }
    const press = (name, down) => {
      if (!buttons[name] || dead || desired[name] === down) return;
      desired[name] = down; pending[name].push(down);
    };
    const inputFrame = () => { for (const name of Object.keys(buttons)) if (pending[name].length) buttons[name](e, pending[name].shift()); };
    const releaseInputs = () => { for (const name of Object.keys(buttons)) { pending[name].length = 0; desired[name] = false; buttons[name](e, false); } };

    const ticks = () => m._emulator_get_ticks_f64(e);
    const next60 = t => { const mod = t - Math.floor(t / TICKS_PER_SEC) * TICKS_PER_SEC; return t + (Math.ceil(Math.ceil((mod + 1) / TICKS_PER_60) * TICKS_PER_60) - mod); };
    let ran = false, audioStart = 0, lastRaf = 0, leftover = 0, raf = 0, paused = false, dead = false, saveTimer = 0;
    const pushAudio = () => {
      const now = audioCtx.currentTime;
      audioStart ||= now + LATENCY;
      if (audioStart >= now) {
        const buffer = audioCtx.createBuffer(2, AUDIO_FRAMES, audioCtx.sampleRate);
        const c0 = buffer.getChannelData(0), c1 = buffer.getChannelData(1), samples = audio();
        for (let i = 0; i < AUDIO_FRAMES; i++) { c0[i] = samples[2 * i] / 255; c1[i] = samples[2 * i + 1] / 255; }
        const source = audioCtx.createBufferSource(); source.buffer = buffer; source.connect(gain); source.start(audioStart);
        audioStart += AUDIO_FRAMES / audioCtx.sampleRate;
      } else audioStart = now + LATENCY;
    };
    let inputStarted = false;
    const runUntil = until => {
      if (!inputStarted) { inputFrame(); inputStarted = true; }
      let n60 = next60(ticks());
      for (;;) {
        const ev = m._emulator_run_until_f64(e, Math.min(until, n60));
        if (ev & EV_NEW_FRAME) { image.data.set(frame()); ctx.putImageData(image, 0, 0); inputFrame(); }
        if (ev & EV_AUDIO_FULL) pushAudio();
        if (ev & EV_UNTIL) { const t = ticks(); if (t >= n60) n60 = next60(t); else break; }
      }
    };
    const flushSave = () => { if (m._emulator_was_ext_ram_updated(e)) onBatteryRam?.(readExtRam()); };
    const tick = ms => {
      if (dead) return;
      raf = requestAnimationFrame(tick);
      const sec = ms / 1000, delta = Math.max(sec - (lastRaf || sec), 0);
      const from = ticks(), until = from + Math.min(delta, MAX_UPDATE_SEC) * TICKS_PER_SEC - leftover;
      try { runUntil(until); leftover = (ticks() - until) | 0; lastRaf = sec; if (!ran) { ran = true; onStatus?.(''); } } catch (error) { paused=true;cancelAnimationFrame(raf);audioCtx.suspend();onStatus?.('Emulator stopped: ' + (error?.message || error)); }
    };
    raf = requestAnimationFrame(tick);
    saveTimer = setInterval(flushSave, 2000);
    audioCtx.resume().catch(() => {});

    return {
      press,
      saveBattery: readExtRam,
      mute(value) { gain.gain.value = value ? 0 : 1; },
      saveState() { flushSave(); return readState(); },
      pause() { if (paused || dead) return; paused = true; releaseInputs(); cancelAnimationFrame(raf); audioCtx.suspend(); flushSave(); },
      resume() { if (!paused || dead) return; paused = false; lastRaf = 0; audioStart = 0; audioCtx.resume(); raf = requestAnimationFrame(tick); },
      stop() {
        if (dead) return; releaseInputs(); dead = true; cancelAnimationFrame(raf); clearInterval(saveTimer); flushSave();
        m._joypad_delete(joypad); m._emulator_delete(e); m._free(romPtr); audioCtx.close().catch(() => {});
      },
    };
  }
  window.GameBoyPlayer = { start };
})();
