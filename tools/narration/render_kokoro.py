"""Records the English traditional tales with the app's own English storytellers (Kokoro v0.19
int8, the model bundled in the app), so phones download and play them like the Chirp recordings
instead of voicing every sentence themselves, which many phones cannot do as fast as it is read.

Each sentence is voiced the way the app voices it (NeuralNarrator.speak): the same speaker, pace
and playback rate, the silence the model puts around it trimmed (40 ms kept), and 250 ms between
sentences.

The stories about the child say the child's name, which only the phone knows. Their sentences are
recorded in pieces around each `{name}`, and the page's file holds the pieces apart (0.3 s of
silence between them), with a "seq" listing what to play in order: a piece of the file
({"clip": [start ms, end ms]}), a pause ({"gap": ms}) or the name ({"name": what follows it, such
as "," or "'s"}), which the phone voices and puts in. "starts" lists where each sentence begins in
"seq", for the highlighting. Pass --name Maya to also write <page>-Maya.mp3, the page as the
phone would put it together, to listen to.

Input:  app/build/narration/stories.json (the NarrationExport unit test)
Output: tools/narration/out/<voice>/en/<story>/<key>/{0..n}.mp3 + index.json (same layout as render.mjs)
Run:    ~/.cache/bedtime-voice/venv/bin/python -I render_kokoro.py [--voice bella,nicole] [--story lion-mouse]
Finished stories (an index.json) are skipped, so a stopped run can be resumed.
"""
import json, os, re, subprocess, sys
import numpy as np
import sherpa_onnx as so

here = os.path.dirname(os.path.abspath(__file__))
model = os.path.expanduser(os.environ.get("KOKORO_DIR", "~/.cache/bedtime-voice/kokoro-int8-en-v0_19"))

# Must match STORY_VOICES in NeuralNarrator.kt: speaker, pace, playback rate.
VOICES = {
    "bella": (1, 0.72, 24000),
    "emma": (7, 0.72, 24000),
    "george": (9, 0.72, 24000),
}
RATE = 24000  # the model's own rate, and the files'
BREATH, LEAD, TAIL, MARGIN = 0.25, 0.15, 0.2, 0.04


def arg(name):
    return sys.argv[sys.argv.index(f"--{name}") + 1].split(",") if f"--{name}" in sys.argv else None


def trimmed(a):
    loud = np.where(np.abs(a) > 0.01)[0]
    if len(loud) == 0:
        return a
    m = int(RATE * MARGIN)
    return a[max(0, loud[0] - m): loud[-1] + m + 1]


NAME = re.compile(r"\{name\}('s|[,.!?])?")
APART = 0.3                     # silence between the pieces in a story-about-the-child file
NAME_GAP, COMMA_GAP = 30, 120   # ms around a name: plain, and where a comma is


def say(tts, text, sid, pace):
    return trimmed(np.array(tts.generate(text, sid=sid, speed=pace).samples, dtype=np.float32))


def encode(pcm, rate, path):
    raw = (np.clip(pcm, -1, 1) * 32767).astype("<i2").tobytes()
    # The samples are played at [rate]; resampling to 24 kHz keeps that pitch and speed.
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "s16le", "-ar", str(rate), "-ac", "1", "-i", "-",
                    "-af", "loudnorm=I=-18:TP=-1.5:LRA=11", "-ar", str(RATE), "-ac", "1", "-b:a", "48k", path],
                   input=raw, check=True)


def pieces(spoken):
    """A sentence split around each name: ("text", piece) and ("name", what follows the name)."""
    out, at = [], 0
    for m in NAME.finditer(spoken):
        before = spoken[at:m.start()].strip()
        if re.search(r"\w", before):
            out.append(("text", before))
        out.append(("name", m.group(1) or ""))
        at = m.end()
    rest = spoken[at:].strip()
    if re.search(r"\w", rest):
        out.append(("text", rest))
    return out


def template_page(tts, page, sid, pace, rate, path):
    """One page of a story about the child: the pieces, apart, and the order to play them in."""
    parts, at, seq, starts = [np.zeros(int(APART * rate))], int(APART * rate), [{"gap": round(LEAD * 1000)}], []
    for n, sent in enumerate(page):
        starts.append(len(seq))
        bits = pieces(sent["spoken"])
        for k, (kind, value) in enumerate(bits):
            if k > 0:
                prev = bits[k - 1]
                comma = prev[1].endswith(",")
                seq.append({"gap": COMMA_GAP if comma else NAME_GAP})
            if kind == "name":
                seq.append({"name": value})
            else:
                a = say(tts, value, sid, pace)
                seq.append({"clip": [round(at / rate * 1000), round((at + len(a)) / rate * 1000)]})
                gap = np.zeros(int(APART * rate))
                parts += [a, gap]
                at += len(a) + len(gap)
        seq.append({"gap": round((BREATH if n < len(page) - 1 else TAIL) * 1000)})
    encode(np.concatenate(parts), rate, path)
    return seq, starts


def assemble(path, seq, name_pcm, rate):
    """The page as the phone puts it together, for listening on the Mac."""
    pcm = subprocess.run(["ffmpeg", "-loglevel", "error", "-i", path, "-f", "f32le", "-ar", str(rate), "-ac", "1", "-"],
                         capture_output=True, check=True).stdout
    a, out = np.frombuffer(pcm, dtype=np.float32), []
    for t in seq:
        if "gap" in t:
            out.append(np.zeros(int(t["gap"] * rate / 1000)))
        elif "name" in t:
            out.append(name_pcm[t["name"]])
        else:
            s, e = t["clip"]
            out.append(a[int(s * rate / 1000):int(e * rate / 1000)])
    return np.concatenate(out)


def main():
    voices = arg("voice") or list(VOICES)
    stories = [s for s in json.load(open(os.path.join(here, "../../app/build/narration/stories.json")))
               if s["lang"] == "en" and (not arg("story") or s["story"] in arg("story"))]
    threads = int(os.environ.get("THREADS", "4"))
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(kokoro=so.OfflineTtsKokoroModelConfig(
        model=f"{model}/model.int8.onnx", voices=f"{model}/voices.bin", tokens=f"{model}/tokens.txt",
        data_dir=f"{model}/espeak-ng-data"), num_threads=threads)))
    for v in voices:
        sid, pace, rate = VOICES[v]
        for s in stories:
            d = os.path.join(here, "out", v, "en", s["story"], s["key"])
            if os.path.exists(os.path.join(d, "index.json")):
                continue
            os.makedirs(d, exist_ok=True)
            pages = []
            if any("{name}" in x["spoken"] for page in s["pages"] for x in page):
                for i, page in enumerate(s["pages"]):
                    seq, starts = template_page(tts, page, sid, pace, rate, os.path.join(d, f"{i}.mp3"))
                    pages.append({"file": f"{i}.mp3", "sentences": [], "seq": seq, "starts": starts})
                    if arg("name"):
                        nm = arg("name")[0]
                        voiced = {k: say(tts, nm + k, sid, pace) for k in ("", ",", ".", "'s", "!", "?")}
                        encode(assemble(os.path.join(d, f"{i}.mp3"), seq, voiced, RATE), RATE, os.path.join(d, f"{i}-{nm}.mp3"))
                json.dump({"voice": v, "lang": "en", "story": s["story"], "key": s["key"], "pages": pages},
                          open(os.path.join(d, "index.json"), "w"))
                print(f"ok   {v} en {s['story']} (around the name)", flush=True)
                continue
            for i, page in enumerate(s["pages"]):
                parts, sentences, at = [np.zeros(int(LEAD * rate))], [], int(LEAD * rate)
                for n, sent in enumerate(page):
                    a = trimmed(np.array(tts.generate(sent["spoken"], sid=sid, speed=pace).samples, dtype=np.float32))
                    sentences.append([round(at / rate * 1000), round((at + len(a)) / rate * 1000)])
                    gap = np.zeros(int((BREATH if n < len(page) - 1 else TAIL) * rate))
                    parts += [a, gap]
                    at += len(a) + len(gap)
                pcm = (np.clip(np.concatenate(parts), -1, 1) * 32767).astype("<i2").tobytes()
                # The samples are played at [rate]; resampling to 24 kHz keeps that pitch and speed.
                subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "s16le", "-ar", str(rate), "-ac", "1", "-i", "-",
                                "-af", "loudnorm=I=-18:TP=-1.5:LRA=11", "-ar", str(RATE), "-ac", "1", "-b:a", "48k",
                                os.path.join(d, f"{i}.mp3")], input=pcm, check=True)
                pages.append({"file": f"{i}.mp3", "ms": round(at / rate * 1000), "sentences": sentences})
            json.dump({"voice": v, "lang": "en", "story": s["story"], "key": s["key"], "pages": pages},
                      open(os.path.join(d, "index.json"), "w"))
            print(f"ok   {v} en {s['story']}", flush=True)


if __name__ == "__main__":
    main()
