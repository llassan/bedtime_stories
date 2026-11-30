"""Renders the audition pages with the app's own offline voices, the way the app plays them:
Kokoro v0.19 Bella for English (speed 0.72) and Kokoro v1.0 Meera (hf_alpha) for Hindi
(speed 0.75), one sentence at a time with the app's 450 ms gap. Marathi has no offline
storyteller (the phone's own voice reads it), so it is skipped.

Run with ~/.cache/bedtime-voice/venv/bin/python -I baseline.py
"""
import json, os, re, subprocess, sys
import numpy as np
import sherpa_onnx as so
import soundfile as sf

here = os.path.dirname(os.path.abspath(__file__))
models = os.path.expanduser("~/.cache/bedtime-voice")
out = os.path.join(here, "out", "app-now")
os.makedirs(out, exist_ok=True)
lines = json.load(open(os.path.join(here, "lines.json")))["lines"]


def engine(name, lang=""):
    d = os.path.join(models, name)
    k = so.OfflineTtsKokoroModelConfig(model=f"{d}/model.int8.onnx", voices=f"{d}/voices.bin", tokens=f"{d}/tokens.txt",
                                       data_dir=f"{d}/espeak-ng-data", lang=lang)
    return so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(kokoro=k, num_threads=4)))


voices = {"en": (engine("kokoro-int8-en-v0_19"), 1, 0.72), "hi": (engine("kokoro-int8-multi-lang-v1_0", "hi"), 31, 0.75)}
manifest_file = os.path.join(here, "out", "manifest.json")
manifest = json.load(open(manifest_file)) if os.path.exists(manifest_file) else {"clips": {}}
for line in lines:
    if line["lang"] not in voices:
        manifest["clips"][f"app-now/{line['id']}"] = False
        continue
    tts, sid, speed = voices[line["lang"]]
    parts = []
    for s in re.split(r"(?:(?<=[.!?।])|(?<=[.!?।][”’]))\s+", line["text"]):
        spoken = s.replace("“", "").replace("”", "").replace("।", ".").strip()
        if spoken:
            parts += [np.array(tts.generate(spoken, sid=sid, speed=speed).samples, dtype=np.float32), np.zeros(int(24000 * 0.45))]
    wav = os.path.join(out, "tmp.wav")
    sf.write(wav, np.concatenate([np.zeros(int(24000 * 0.3))] + parts), 24000)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", wav, "-af", "loudnorm=I=-18:TP=-1.5:LRA=11", "-ar", "24000", "-ac", "1",
                    "-b:a", "64k", os.path.join(out, f"{line['id']}.mp3")], check=True)
    os.remove(wav)
    manifest["clips"][f"app-now/{line['id']}"] = True
    print("ok   app-now", line["id"])
json.dump(manifest, open(manifest_file, "w"), indent=1, ensure_ascii=False)
