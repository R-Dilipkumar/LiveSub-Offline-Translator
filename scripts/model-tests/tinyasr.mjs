// Runs TinyASR's own web build over the fixed recordings and writes what it heard, for speech.py --heard.
//   node scripts/model-tests/tinyasr.mjs test-files/model-tests/models/tinyasr test-files/recordings heard.json [hi,ta] [sentence]
// With "sentence" only the way the app does it, which is three times quicker.
// Files: models/*.tzf and silero_vad.onnx from huggingface.co/TelegramMessenger/TinyASR, tinyasr-relaxed.wasm from its GitHub repo.
import fs from 'node:fs';
import path from 'node:path';

const [models, recordings, target, only, mode] = process.argv.slice(2);
const PACKS = {
  ar: ['Arabic', 'ar'], bg: ['Bulgarian', 'bg-sr-hr-bs-sl-mk'], bn: ['Bengali', 'bn'], cs: ['Czech', 'pl-cs-sk'], da: ['Danish', 'nl-sv-no-da-is-af'],
  de: ['German', 'fr-de'], el: ['Greek', 'el'], en: ['English', 'en-ru-uk'], es: ['Spanish', 'en-es-it-pt'], fa: ['Persian', 'fa'], fi: ['Finnish', 'hu-fi-et'],
  fr: ['French', 'fr-de'], gu: ['Gujarati', 'gu-bn-pa-si-or-as'], he: ['Hebrew', 'he'], hi: ['Hindi', 'hi-mr-ur'], hr: ['Croatian', 'bg-sr-hr-bs-sl-mk'],
  hu: ['Hungarian', 'hu-fi-et'], id: ['Indonesian', 'id-ms'], it: ['Italian', 'en-es-it-pt'], ja: ['Japanese', 'ja'], kn: ['Kannada', 'ta-te-kn-ml'],
  ko: ['Korean', 'ko'], ml: ['Malayalam', 'ta-te-kn-ml'], mr: ['Marathi', 'hi-mr-ur'], nl: ['Dutch', 'nl-sv-no-da-is-af'], no: ['Norwegian', 'nl-sv-no-da-is-af'],
  pl: ['Polish', 'pl-cs-sk'], pt: ['Portuguese', 'en-es-it-pt'], ro: ['Romanian', 'ro-sq'], ru: ['Russian', 'en-ru-uk'], sr: ['Serbian', 'bg-sr-hr-bs-sl-mk'],
  sv: ['Swedish', 'nl-sv-no-da-is-af'], ta: ['Tamil', 'ta-te-kn-ml'], te: ['Telugu', 'ta-te-kn-ml'], th: ['Thai', 'th-lo'], tr: ['Turkish', 'tr-az'],
  uk: ['Ukrainian', 'en-ru-uk'], ur: ['Urdu', 'hi-mr-ur'], vi: ['Vietnamese', 'vi'], zh: ['Chinese', 'zh'],
  af: ['Afrikaans', 'nl-sv-no-da-is-af'], az: ['Azerbaijani', 'tr-az'], be: ['Belarusian', 'be'], et: ['Estonian', 'hu-fi-et'], is: ['Icelandic', 'nl-sv-no-da-is-af'],
  ka: ['Georgian', 'ka-hy'], lt: ['Lithuanian', 'lt-lv'], lv: ['Latvian', 'lt-lv'], mk: ['Macedonian', 'bg-sr-hr-bs-sl-mk'], ms: ['Malay', 'id-ms'], my: ['Burmese', 'my'],
  sk: ['Slovak', 'pl-cs-sk'], sl: ['Slovenian', 'bg-sr-hr-bs-sl-mk'], bs: ['Bosnian', 'bg-sr-hr-bs-sl-mk'], km: ['Khmer', 'en-km'], sq: ['Albanian', 'ro-sq'],
};
const RATE = 16000;

const engine = new WebAssembly.Instance(
  new WebAssembly.Module(fs.readFileSync(path.join(models, 'tinyasr-relaxed.wasm'))), { env: { now: () => performance.now() / 1000 } }).exports;
const memory = () => new Uint8Array(engine.memory.buffer);
const textAt = p => { if (!p) return null; const m = memory(); let e = p; while (m[e]) e++; return new TextDecoder().decode(m.slice(p, e)); };
const put = bytes => { const p = engine.tinyasr_alloc(bytes.length); memory().set(bytes, p); return [p, bytes.length]; };
const free = ([p, n]) => engine.tinyasr_dealloc(p, n);

function load(pack) {
  const model = put(fs.readFileSync(path.join(models, `${pack}.tzf`))), vad = put(fs.readFileSync(path.join(models, 'silero_vad.onnx')));
  const error = engine.tinyasr_alloc(256), handle = engine.tinyasr_load(model[0], model[1], vad[0], vad[1], error, 256);
  free(model); free(vad);
  if (!handle) throw new Error(textAt(error));
  return handle;
}

function hear(model, language, sound) {
  const code = put(new TextEncoder().encode(language + '\0')), error = engine.tinyasr_alloc(512);
  memory()[error] = 0;
  const file = engine.tinyasr_file_new(model, code[0], 4, error, 512);
  if (!file) throw new Error(`${language}: ${textAt(error)}`);
  free(code); engine.tinyasr_dealloc(error, 512);
  let text = '';
  const drain = () => { for (let r; (r = engine.tinyasr_file_next(file));) text += JSON.parse(textAt(r)).map(w => (w.join ? '' : ' ') + w.text).join(''); };
  const p = engine.tinyasr_alloc(sound.length * 4);
  new Float32Array(engine.memory.buffer, p, sound.length).set(sound);
  engine.tinyasr_file_push(file, p, sound.length);
  engine.tinyasr_dealloc(p, sound.length * 4);
  drain(); engine.tinyasr_file_finish(file); drain(); engine.tinyasr_file_free(file);
  return text.trim();
}

function read(file) {
  const b = fs.readFileSync(file), start = b.indexOf('data') + 8, n = (b.length - start) >> 1, sound = new Float32Array(n);
  for (let i = 0; i < n; i++) sound[i] = b.readInt16LE(start + 2 * i) / 32768;
  return sound;
}

// The same cuts as in speech.py
function pieces(sound) {
  const parts = [];
  for (let start = 0; start < sound.length;) {
    let end = sound.length;
    if (end - start > 5 * RATE) {
      let best = Infinity, at = 0;
      for (let i = start + 3 * RATE; i < start + 5 * RATE - RATE / 10; i += 400) {
        let energy = 0;
        for (let k = 0; k < RATE / 10; k++) energy += sound[i + k] ** 2;
        if (energy < best) { best = energy; at = i; }
      }
      end = at + RATE / 20;
    }
    parts.push(sound.subarray(start, end));
    start = end;
  }
  return parts;
}

// The same as sentences_again in speech.py
function sentencesAgain(sound) {
  const parts = [];
  let began = 0, end = 0;
  for (const piece of pieces(sound)) {
    end += piece.length;
    if (end - began > 15 * RATE || end === sound.length) {
      parts.push(sound.subarray(began, end));
      began = end;
    }
  }
  return parts;
}

const heard = fs.existsSync(target) ? JSON.parse(fs.readFileSync(target)) : {}, loaded = {};
for (const language of only ? only.split(',') : Object.keys(PACKS).filter(l => !heard[l])) {
  const [name, pack] = PACKS[language], folder = path.join(recordings, name, 'read-sentences');
  const model = loaded[pack] ??= load(pack), count = JSON.parse(fs.readFileSync(path.join(folder, 'texts.json'))).length;
  const sounds = Array.from({ length: count }, (_, i) => read(path.join(folder, `${String(i).padStart(2, '0')}.wav`)));
  if (mode === 'sentence') {
    heard[language] = { sentence: sounds.map(s => sentencesAgain(s).map(p => hear(model, language, p)).join(' ')) };
    fs.writeFileSync(target, JSON.stringify(heard));
    console.log(language);
    continue;
  }
  const began = performance.now();
  const whole = sounds.map(s => hear(model, language, s)), seconds = sounds.reduce((a, s) => a + s.length, 0) / RATE, share = (performance.now() - began) / 1000 / seconds;
  // A recording of up to 15 seconds is the same in "whole" and "sentence"
  const inParts = cut => sounds.map((s, i) => cut(s).map(p => p.length === s.length ? whole[i] : hear(model, language, p)).join(' '));
  heard[language] = { whole, pieces: inParts(pieces), sentence: inParts(sentencesAgain) };
  fs.writeFileSync(target, JSON.stringify(heard));
  console.log(language, pack, `${share.toFixed(3)} of real time`);
}
