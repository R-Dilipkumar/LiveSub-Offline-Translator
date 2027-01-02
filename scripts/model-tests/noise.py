"""Does noise removal help? The fixed recordings with noise mixed in, heard with the app's three settings: Off, Normal (25% of the original stays), Strong.

    python scripts/model-tests/noise.py sensevoice en ja        writes docs/research/data/noise.json

Noises, all made here so that anyone can repeat it: four other recordings talking at once ("voices"), soft hiss like wind or a fan ("hiss"),
and computer-made chords with a beat ("music"). 10 dB: clearly behind the speaker. 3 dB: nearly as loud.
"""
import json
import sys
import time

import numpy as np
import sherpa_onnx

from common import ROOT, WORK, count, fair
from speech import RATE, recordings, run
from speech_models import SPEECH_MODELS

TARGET = ROOT / "docs" / "research" / "data" / "noise.json"
SENTENCES, KEPT = 12, {"Off": None, "Normal": 0.25, "Strong": 0.0}
OTHERS = ["fr", "ru", "hi", "es"]


def denoiser():
    config = sherpa_onnx.OfflineSpeechDenoiserConfig(model=sherpa_onnx.OfflineSpeechDenoiserModelConfig(
        gtcrn=sherpa_onnx.OfflineSpeechDenoiserGtcrnModelConfig(model=str(WORK / "noise" / "gtcrn_simple.onnx")), num_threads=1))
    return sherpa_onnx.OfflineSpeechDenoiser(config)


def noises(length):
    voices = np.zeros(length, np.float32)
    for language in OTHERS:
        voices += np.resize(np.concatenate(recordings(language)[1][:6]), length)
    random = np.random.default_rng(1)
    spectrum = np.fft.rfft(random.standard_normal(length))
    hiss = np.fft.irfft(spectrum / np.sqrt(np.maximum(np.arange(len(spectrum)), 1)), length)
    at, music = np.arange(length) / RATE, np.zeros(length)
    for bar, chord in enumerate(([220, 277, 330], [196, 247, 294], [175, 220, 262], [196, 247, 330])):
        on = (at // 2).astype(int) % 4 == bar
        music += on * sum(np.sin(2 * np.pi * f * k * at) / k for f in chord for k in (1, 2, 3))
    music += 4 * random.standard_normal(length) * np.exp(-18 * (at % 0.5))
    return {"voices": voices, "hiss": hiss, "music": music}


def mixed(sound, noise, decibel):
    part = noise[:len(sound)]
    gain = np.sqrt((sound ** 2).mean() / max(1e-9, (part ** 2).mean())) * 10 ** (-decibel / 20)
    return (sound + gain * part).astype(np.float32)


def cleaned(remover, sound, kept):
    if kept is None:
        return sound
    out = np.array(remover.run(sound, RATE).samples, np.float32)
    out = np.pad(out, (0, max(0, len(sound) - len(out))))[:len(sound)]
    return (1 - kept) * out + kept * sound


def test(model_id, language, remover):
    model = SPEECH_MODELS[model_id]
    said, sounds = recordings(language)
    chosen = fair(language, said)[:SENTENCES]
    said, sounds = [said[i] for i in chosen], [sounds[i] for i in chosen]
    recognizer, noise, rows = model["load"](language), noises(max(map(len, sounds))), []
    for kind, decibel in (("clean", None), *((k, d) for k in noise for d in (10, 3))):
        row = {"model": model["name"], "language": language, "noise": kind, "decibel": decibel, "sentences": len(said)}
        for setting, kept in KEPT.items():
            heard = [run(recognizer, model["as_in_app"], cleaned(remover, s if decibel is None else mixed(s, noise[kind], decibel), kept), None, model.get("longest_sentence", 15)) for s in sounds]
            row[setting] = count(list(zip(said, heard)), language)["letters"]
        rows.append(row)
        print(model_id, language, kind, decibel, *(f"{s} {row[s]}%" for s in KEPT), flush=True)
    return rows


if __name__ == "__main__":
    name, languages = sys.argv[1], sys.argv[2:]
    found = json.loads(TARGET.read_text(encoding="utf-8")) if TARGET.exists() else {"evidence": "tested", "rows": []}
    for code in languages:
        new = test(name, code, denoiser())
        found["rows"] = [r for r in found["rows"] if (r["model"], r["language"]) != (new[0]["model"], code)] + new
        found["date"] = time.strftime("%Y-%m-%d")
        TARGET.write_text(json.dumps(found, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
