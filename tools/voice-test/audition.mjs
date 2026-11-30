// Bedtime Stories narration audition: the same story pages read by cloud voices, performed
// like a bedtime storyteller (one sentence at a time, joined with real breaths), next to the
// app's own offline voices. Every clip is loudness-normalised so only the voice differs.
// Keys come from AI Dost's gitignored tools/voice-test/.env (or VOICE_ENV); nothing is copied.
// Output: out/ (gitignored) with manifest.json.
import { readFileSync, writeFileSync, mkdirSync, existsSync, rmSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync } from "node:child_process";

const here = dirname(fileURLToPath(import.meta.url));
const envFile = process.env.VOICE_ENV || join(process.env.HOME, "android_apps/AiDost/tools/voice-test/.env");
for (const line of readFileSync(envFile, "utf8").split("\n")) {
  const m = line.match(/^([A-Z_]+)=(.*)$/);
  if (m && !process.env[m[1]]) process.env[m[1]] = m[2].trim();
}
const out = join(here, "out");
const tmp = join(out, "_tmp");
mkdirSync(tmp, { recursive: true });
const { lines: LINES } = JSON.parse(readFileSync(join(here, "lines.json"), "utf8"));

const LOCALE = { en: "en-US", hi: "hi-IN", mr: "mr-IN" };
const SARVAM_LOCALE = { en: "en-IN", hi: "hi-IN", mr: "mr-IN" };
// Bedtime pace: a little slower than a newsreader, slowest on the sleepy last page.
const pace = (line) => (line.id.endsWith("sleepy") ? 0.82 : 0.88);
// Breath after a sentence; longer on the sleepy page.
const gap = (line) => (line.id.endsWith("sleepy") ? 0.9 : 0.6);

/** Sentences, keeping a closing quote with its sentence. */
const sentences = (text) => text.split(/(?<=[.!?।][”’]?)\s+/).map((s) => s.trim()).filter(Boolean);

async function chirp(voice, line, text) {
  const res = await fetch(`https://texttospeech.googleapis.com/v1/text:synthesize?key=${encodeURIComponent(process.env.GOOGLE_TTS_API_KEY)}`, {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({
      input: { text },
      voice: { languageCode: LOCALE[line.lang], name: `${LOCALE[line.lang]}-Chirp3-HD-${voice}` },
      audioConfig: { audioEncoding: "LINEAR16", sampleRateHertz: 24000, speakingRate: pace(line) },
    }),
  });
  if (!res.ok) throw new Error(`google ${voice}: HTTP ${res.status} ${(await res.text()).slice(0, 200)}`);
  return { wav: Buffer.from((await res.json()).audioContent, "base64") };
}

async function sarvam(speaker, line, text) {
  const res = await fetch("https://api.sarvam.ai/text-to-speech", {
    method: "POST", headers: { "api-subscription-key": process.env.SARVAM_API_KEY, "content-type": "application/json" },
    body: JSON.stringify({ text, language_code: SARVAM_LOCALE[line.lang], model: "bulbul:v3", speaker, speech_sample_rate: 24000, pace: pace(line) }),
  });
  if (!res.ok) throw new Error(`sarvam ${speaker}: HTTP ${res.status} ${(await res.text()).slice(0, 200)}`);
  return { wav: Buffer.from((await res.json()).audios[0], "base64") };
}

const DIRECTION = {
  en: "Read this as a warm, gentle storyteller reading a bedtime story to a sleepy small child: soft and slow, calm, with natural pauses, and lightly different voices for the characters. Speak exactly these words:",
  hi: "Read this in natural Hindi as a warm, gentle storyteller reading a bedtime story to a sleepy small child: soft and slow, calm, with natural pauses, and lightly different voices for the characters. Speak exactly these words:",
  mr: "Read this in natural Marathi as a warm, gentle storyteller reading a bedtime story to a sleepy small child: soft and slow, calm, with natural pauses. Speak exactly these words:",
};
async function gemini(voice, line, text) {
  const res = await fetch("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent", {
    method: "POST", headers: { "x-goog-api-key": process.env.GEMINI_API_KEY, "content-type": "application/json" },
    body: JSON.stringify({
      contents: [{ parts: [{ text: `${DIRECTION[line.lang]}\n${text}` }] }],
      generationConfig: { responseModalities: ["AUDIO"], speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: voice } } } },
    }),
  });
  if (!res.ok) throw new Error(`gemini ${voice}: HTTP ${res.status} ${(await res.text()).slice(0, 200)}`);
  const part = (await res.json()).candidates?.[0]?.content?.parts?.find((p) => p.inlineData);
  if (!part) throw new Error(`gemini ${voice}: no audio`);
  return { pcm: Buffer.from(part.inlineData.data, "base64") };
}

const PCM = ["-ar", "24000", "-ac", "1", "-c:a", "pcm_s16le"];
const silence = (sec, file) => execFileSync("ffmpeg", ["-y", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=24000:cl=mono", "-t", String(sec), ...PCM, file]);
const TRIM = "silenceremove=start_periods=1:start_threshold=-45dB,areverse,silenceremove=start_periods=1:start_threshold=-45dB,areverse";

function toWav(piece, i) {
  const raw = join(tmp, `r${i}.raw`), f = join(tmp, `p${i}.wav`);
  if (piece.pcm) {
    writeFileSync(raw, piece.pcm);
    execFileSync("ffmpeg", ["-y", "-loglevel", "error", "-f", "s16le", "-ar", "24000", "-ac", "1", "-i", raw, "-af", TRIM, ...PCM, f]);
  } else {
    writeFileSync(raw, piece.wav);
    execFileSync("ffmpeg", ["-y", "-loglevel", "error", "-i", raw, "-af", TRIM, ...PCM, f]);
  }
  return f;
}

/** Joins pieces with the given silences, normalises loudness to -18 LUFS, writes mp3. */
function assemble(pieces, dest) {
  const list = [];
  const lead = join(tmp, "lead.wav"); silence(0.3, lead); list.push(lead);
  pieces.forEach((p, i) => {
    if (p.gap) { const f = join(tmp, `s${i}.wav`); silence(p.gap, f); list.push(f); } else list.push(toWav(p, i));
  });
  const txt = join(tmp, "list.txt");
  writeFileSync(txt, list.map((f) => `file '${f}'`).join("\n"));
  const joined = join(tmp, "joined.wav");
  execFileSync("ffmpeg", ["-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", txt, ...PCM, joined]);
  execFileSync("ffmpeg", ["-y", "-loglevel", "error", "-i", joined, "-af", "loudnorm=I=-18:TP=-1.5:LRA=11", "-ar", "24000", "-ac", "1", "-b:a", "64k", dest]);
}

/** Sentence by sentence with our own breaths (the storyteller pacing used in the other apps). */
async function bySentence(synth, line) {
  const pieces = [];
  for (const s of sentences(line.text)) pieces.push(await synth(line, s), { gap: gap(line) });
  return pieces;
}
/** The whole page in one request, so a directed model can perform it as a whole. */
async function whole(synth, line) {
  return [await synth(line, line.text), { gap: 0.4 }];
}

const VOICES = [
  { id: "chirp-gacrux", label: "Google Chirp 3 HD · Gacrux (female)", run: (l) => bySentence((ln, t) => chirp("Gacrux", ln, t), l) },
  { id: "chirp-sulafat", label: "Google Chirp 3 HD · Sulafat (female)", run: (l) => bySentence((ln, t) => chirp("Sulafat", ln, t), l) },
  { id: "chirp-achernar", label: "Google Chirp 3 HD · Achernar (female)", run: (l) => bySentence((ln, t) => chirp("Achernar", ln, t), l) },
  { id: "chirp-algieba", label: "Google Chirp 3 HD · Algieba (male)", run: (l) => bySentence((ln, t) => chirp("Algieba", ln, t), l) },
  { id: "sarvam-roopa", label: "Sarvam Bulbul v3 · roopa (female)", run: (l) => bySentence((ln, t) => sarvam("roopa", ln, t), l) },
  { id: "sarvam-shubh", label: "Sarvam Bulbul v3 · shubh (male)", run: (l) => bySentence((ln, t) => sarvam("shubh", ln, t), l) },
  { id: "gemini-sulafat", label: "Gemini 2.5 Flash TTS · Sulafat, directed as a bedtime storyteller", run: (l) => whole((ln, t) => gemini("Sulafat", ln, t), l) },
];

const manifestFile = join(out, "manifest.json");
const manifest = existsSync(manifestFile) ? JSON.parse(readFileSync(manifestFile, "utf8")) : { clips: {} };
manifest.lines = LINES;
manifest.voices = [{ id: "app-now", label: "The app today · Kokoro Bella (English) / Meera (Hindi), offline" }, ...VOICES.map(({ id, label }) => ({ id, label }))];
for (const v of VOICES) {
  mkdirSync(join(out, v.id), { recursive: true });
  for (const l of LINES) {
    const dest = join(out, v.id, `${l.id}.mp3`);
    if (existsSync(dest)) { manifest.clips[`${v.id}/${l.id}`] = true; continue; }
    try {
      assemble(await v.run(l), dest);
      manifest.clips[`${v.id}/${l.id}`] = true;
      console.log("ok  ", v.id, l.id);
    } catch (e) {
      manifest.clips[`${v.id}/${l.id}`] = false;
      console.log("FAIL", v.id, l.id, String(e.message).slice(0, 180));
    }
  }
}
rmSync(tmp, { recursive: true, force: true });
writeFileSync(manifestFile, JSON.stringify(manifest, null, 1));
