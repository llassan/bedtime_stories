// Records the traditional tales with Google Chirp 3 HD voices, ahead of time, for the app to
// download and play (see audio/RecordedStory.kt).
//
// Input: app/build/narration/stories.json, written by the NarrationExport unit test:
//   ./gradlew :app:testDebugUnitTest --tests '*NarrationExport*'
// Output: tools/narration/out/<voice>/<lang>/<story>/<key>/{0..n}.mp3 + index.json
//   index.json = {voice, lang, story, key, pages: [{file, ms, sentences: [[startMs, endMs], ...]}]}
//   The sentence list matches the app's own sentence split, so the app can highlight them.
// Keys: AI Dost's gitignored tools/voice-test/.env (or VOICE_ENV); nothing is copied.
// Usage: node render.mjs [--lang hi,mr] [--story lion-mouse] [--voice achernar] [--jobs 6]
// Already-finished recordings (an index.json) are skipped, so a stopped run can be resumed.
import { readFileSync, writeFileSync, mkdirSync, existsSync, rmSync, statSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { execFile } from "node:child_process";
import { promisify } from "node:util";

const run = promisify(execFile);
const here = dirname(fileURLToPath(import.meta.url));
const envFile = process.env.VOICE_ENV || join(process.env.HOME, "android_apps/AiDost/tools/voice-test/.env");
for (const line of readFileSync(envFile, "utf8").split("\n")) {
  const m = line.match(/^([A-Z_]+)=(.*)$/);
  if (m && !process.env[m[1]]) process.env[m[1]] = m[2].trim();
}
const arg = (name) => { const i = process.argv.indexOf(`--${name}`); return i > 0 ? process.argv[i + 1] : null; };
const only = (name) => arg(name)?.split(",") ?? null;

const VOICES = { achernar: "Achernar", algieba: "Algieba" };
const LOCALE = { hi: "hi-IN", mr: "mr-IN", gu: "gu-IN", ta: "ta-IN", te: "te-IN", bn: "bn-IN", kn: "kn-IN", ml: "ml-IN", pa: "pa-IN" };
const RATE = 24000;
// Bedtime pacing, as auditioned: a little slower than normal, slowest and with longer
// breaths on the last two (sleepy) pages.
const pace = (sleepy) => (sleepy ? 0.82 : 0.88);
const breath = (sleepy) => (sleepy ? 0.9 : 0.6);
const LEAD = 0.15, TAIL = 0.2;

const stories = JSON.parse(readFileSync(join(here, "../../app/build/narration/stories.json"), "utf8"))
  .filter((s) => s.lang in LOCALE) // English is recorded by render_kokoro.py
  .filter((s) => !only("lang") || only("lang").includes(s.lang))
  .filter((s) => !only("story") || only("story").includes(s.story));
const voices = Object.keys(VOICES).filter((v) => !only("voice") || only("voice").includes(v));
const out = join(here, "out");
let chars = 0, requests = 0;

/** The words of a sentence as the voice should read them: the page's own text, without quote marks. */
const say = (s) => {
  const t = s.text.replace(/[“”"]/g, "").replace(/\s+/g, " ").trim() || s.spoken;
  // A one-letter cry ("ऊ!") comes back almost silent; drawn out ("ऊऊऊ!") it is voiced.
  const core = t.replace(/[!?.।,…\s]/g, "");
  return [...core].length === 1 ? t.replace(core, core.repeat(3)) : t;
};

async function chirp(voice, lang, text, rate) {
  for (let attempt = 1; ; attempt++) {
    const res = await fetch(`https://texttospeech.googleapis.com/v1/text:synthesize?key=${encodeURIComponent(process.env.GOOGLE_TTS_API_KEY)}`, {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({
        input: { text },
        voice: { languageCode: LOCALE[lang], name: `${LOCALE[lang]}-Chirp3-HD-${VOICES[voice]}` },
        audioConfig: { audioEncoding: "LINEAR16", sampleRateHertz: RATE, speakingRate: rate },
      }),
    });
    if (res.ok) { chars += text.length; requests++; return Buffer.from((await res.json()).audioContent, "base64"); }
    const body = (await res.text()).slice(0, 200);
    if ((res.status === 429 || res.status >= 500) && attempt < 12) { await new Promise((r) => setTimeout(r, 5000 * attempt)); continue; }
    throw new Error(`google ${voice} ${lang}: HTTP ${res.status} ${body}`);
  }
}

const TRIM = "silenceremove=start_periods=1:start_threshold=-45dB,areverse,silenceremove=start_periods=1:start_threshold=-45dB,areverse";
/** WAV in, trimmed 16-bit mono PCM out. */
async function trimmed(wav, tmp) {
  writeFileSync(`${tmp}.wav`, wav);
  await run("ffmpeg", ["-y", "-loglevel", "error", "-i", `${tmp}.wav`, "-af", TRIM, "-f", "s16le", "-ar", String(RATE), "-ac", "1", `${tmp}.pcm`]);
  const pcm = readFileSync(`${tmp}.pcm`);
  rmSync(`${tmp}.wav`); rmSync(`${tmp}.pcm`);
  return pcm;
}
const silence = (sec) => Buffer.alloc(Math.round(sec * RATE) * 2);
const ms = (bytes) => Math.round((bytes / 2 / RATE) * 1000);

async function recordPage(voice, story, i, dir) {
  const sleepy = i >= story.pages.length - 2;
  const tmp = join(dir, `_t${i}`);
  const parts = [silence(LEAD)];
  const sentences = [];
  let at = parts[0].length;
  for (const [n, s] of story.pages[i].entries()) {
    const pcm = await trimmed(await chirp(voice, story.lang, say(s), pace(sleepy)), `${tmp}_${n}`);
    sentences.push([ms(at), ms(at + pcm.length)]);
    parts.push(pcm); at += pcm.length;
    const gap = n < story.pages[i].length - 1 ? silence(breath(sleepy)) : silence(TAIL);
    parts.push(gap); at += gap.length;
  }
  const raw = `${tmp}.pcm`;
  writeFileSync(raw, Buffer.concat(parts));
  const file = `${i}.mp3`;
  // Every page at the same loudness as the auditioned clips (-18 LUFS); length is unchanged.
  await run("ffmpeg", ["-y", "-loglevel", "error", "-f", "s16le", "-ar", String(RATE), "-ac", "1", "-i", raw,
    "-af", "loudnorm=I=-18:TP=-1.5:LRA=11", "-ar", String(RATE), "-ac", "1", "-b:a", "48k", join(dir, file)]);
  rmSync(raw);
  return { file, ms: ms(at), sentences };
}

async function record(voice, story) {
  const dir = join(out, voice, story.lang, story.story, story.key);
  if (existsSync(join(dir, "index.json"))) return "skip";
  mkdirSync(dir, { recursive: true });
  const pages = [];
  for (let i = 0; i < story.pages.length; i++) pages.push(await recordPage(voice, story, i, dir));
  writeFileSync(join(dir, "index.json"), JSON.stringify({ voice, lang: story.lang, story: story.story, key: story.key, pages }));
  return "ok";
}

const jobs = voices.flatMap((v) => stories.map((s) => [v, s]));
let next = 0, done = 0, failed = 0;
const started = Date.now();
async function worker() {
  while (next < jobs.length) {
    const [v, s] = jobs[next++];
    try {
      const r = await record(v, s);
      done++;
      if (r === "ok") console.log(`ok   ${v} ${s.lang} ${s.story} (${done}/${jobs.length}, ${Math.round((Date.now() - started) / 1000)} s)`);
    } catch (e) {
      failed++;
      console.log(`FAIL ${v} ${s.lang} ${s.story}: ${String(e.message).slice(0, 200)}`);
    }
  }
}
await Promise.all(Array.from({ length: Number(arg("jobs") || 6) }, worker));
console.log(`\n${done} done, ${failed} failed, ${requests} requests, ${chars} characters sent`);
