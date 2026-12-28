"""Voices for the emulator test: phrases by many synthetic speakers, look-alikes and an hour of real speech."""
import glob, os, random, sys
import numpy as np, sherpa_onnx, soundfile as sf
random.seed(7)
SAID = {"hey_hermes": "Hey Hermes", "hey_conduit": "Hey Conduit", "okay_computer": "Okay computer", "good_morning_hermes": "Good morning Hermes"}
ALIKE = ["Hey Herman", "Hey homies", "Hey heroes", "Hey Kermit", "Hey computer", "Hi Thomas", "Okay commuter", "Hey can do it", "Hey conductor", "Good morning Herman", "Say Hermes", "The Hermes bag"]
for d in ("wavs", "eval/said", "eval/unsaid"): os.makedirs("tools/" + d, exist_ok=True)
def save(path, x): sf.write("tools/" + path, np.concatenate([np.zeros(16000, "f"), x, np.zeros(16000, "f")]), 16000, subtype="PCM_16")
for v in ("vits-piper-en_US-libritts_r-medium", "vits-piper-en_GB-vctk-medium"):
    m = glob.glob(v + "/*.onnx")[0]
    t = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(vits=sherpa_onnx.OfflineTtsVitsModelConfig(model=m, tokens=v + "/tokens.txt", data_dir=v + "/espeak-ng-data"), num_threads=4)))
    def say(text, sid):
        a = t.generate(text + ".", sid=sid, speed=random.uniform(.85, 1.15)); x = np.array(a.samples, "f"); n = int(len(x) * 16000 / a.sample_rate)
        x = np.interp(np.arange(n) * a.sample_rate / 16000, np.arange(len(x)), x).astype("f"); return x / max(1e-3, abs(x).max()) * .4
    people = random.sample(range(t.num_speakers), 50)
    for k, p in SAID.items():
        for s in people: save(f"eval/said/{k}__{v[11:13]}{s}.wav", say(p, s))
    for i, p in enumerate(ALIKE):
        for s in people[:12]: save(f"eval/unsaid/alike__{i:02}{v[11:13]}{s}.wav", say(p, s))
    if "US" in v:
        for i, s in enumerate(people[:4]): save(f"wavs/phrase{i}.wav", say("Hey Hermes", s) * 1.5)
        save("wavs/other.wav", say("The soup needs another twenty minutes, so set the table and call everybody", people[5]) * 1.5)
speech = np.concatenate([sf.read(f, dtype="float32")[0] for f in sorted(glob.glob("LibriSpeech/dev-clean/*/*/*.flac"))])[: 3600 * 16000]
for i in range(0, len(speech), 960000): sf.write(f"tools/eval/unsaid/speech__{i // 960000:03}.wav", speech[i:i + 960000], 16000, subtype="PCM_16")
