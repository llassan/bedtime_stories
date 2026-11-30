// Records each recorded voice's short greeting for the storyteller list (hello.mp3 per voice and
// language). The words match ui/VoicePicker.kt. Output: out/<voice>/<lang>/hello.mp3.
import { readFileSync, writeFileSync, mkdirSync, rmSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync } from "node:child_process";

const here = dirname(fileURLToPath(import.meta.url));
const envFile = process.env.VOICE_ENV || join(process.env.HOME, "android_apps/AiDost/tools/voice-test/.env");
for (const line of readFileSync(envFile, "utf8").split("\n")) {
  const m = line.match(/^([A-Z_]+)=(.*)$/);
  if (m && !process.env[m[1]]) process.env[m[1]] = m[2].trim();
}
const HELLO = {
  hi: "नमस्ते। चलो, साथ में एक कहानी सुनते हैं।",
  mr: "नमस्कार. चला, आपण एक गोष्ट ऐकूया.",
  gu: "નમસ્તે. ચાલો, આપણે એક વાર્તા સાંભળીએ.",
  ta: "வணக்கம். வா, நாம் ஒரு கதை கேட்போம்.",
  te: "నమస్తే. రా, మనం ఒక కథ విందాం.",
  bn: "নমস্কার। চলো, আমরা একটা গল্প শুনি।",
  kn: "ನಮಸ್ಕಾರ. ಬಾ, ನಾವು ಒಂದು ಕಥೆ ಕೇಳೋಣ.",
  ml: "നമസ്കാരം. വരൂ, നമുക്ക് ഒരു കഥ കേൾക്കാം.",
  pa: "ਨਮਸਤੇ। ਆਓ, ਆਪਾਂ ਇੱਕ ਕਹਾਣੀ ਸੁਣੀਏ।",
};
const VOICES = { achernar: "Achernar", algieba: "Algieba" };
for (const [voice, name] of Object.entries(VOICES)) for (const [lang, text] of Object.entries(HELLO)) {
  const res = await fetch(`https://texttospeech.googleapis.com/v1/text:synthesize?key=${encodeURIComponent(process.env.GOOGLE_TTS_API_KEY)}`, {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ input: { text }, voice: { languageCode: `${lang}-IN`, name: `${lang}-IN-Chirp3-HD-${name}` },
      audioConfig: { audioEncoding: "LINEAR16", sampleRateHertz: 24000, speakingRate: 0.88 } }),
  });
  if (!res.ok) { console.log("FAIL", voice, lang, res.status); continue; }
  const dir = join(here, "out", voice, lang); mkdirSync(dir, { recursive: true });
  const wav = join(dir, "_hello.wav");
  writeFileSync(wav, Buffer.from((await res.json()).audioContent, "base64"));
  execFileSync("ffmpeg", ["-y", "-loglevel", "error", "-i", wav, "-af", "loudnorm=I=-18:TP=-1.5:LRA=11", "-ar", "24000", "-ac", "1", "-b:a", "48k", join(dir, "hello.mp3")]);
  rmSync(wav);
  console.log("ok  ", voice, lang);
}
