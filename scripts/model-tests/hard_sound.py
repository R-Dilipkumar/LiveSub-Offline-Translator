"""Music or another voice behind the speaker, in every language, with the best model the app has for it.

    python scripts/model-tests/hard_sound.py mix                       writes the mixed recordings
    node scripts/model-tests/tinyasr.mjs test-files/model-tests/models/tinyasr test-files/model-tests/hard/music hard-music.json    (and talk)
    python scripts/model-tests/hard_sound.py score                     hears the rest and writes docs/research/data/hard_sound.json

Music: orchestra, Musopen (public domain), in test-files/model-tests/hard/src/*.mp3. Another voice: a recording in the next language of the list.
Both are 10 dB quieter than the speaker.
"""
import json
import shutil
import subprocess
import sys
import time
import wave

import numpy as np

from common import LANGUAGES, RECORDINGS, RESULTS, WORK, count, fair
from ranking import results, speech_advice, speech_ranking
from speech import RATE, fill_unknown_letters, load_json, recordings, run, without_stray_quotes
from speech_models import SPEECH_MODELS

HARD, KINDS, DECIBEL = WORK / "hard", ("music", "talk"), 10


def loudness(sound):
    """Of the loud parts only: pauses say nothing about how loud somebody speaks."""
    parts = np.array([np.sqrt((sound[i:i + 1600] ** 2).mean()) for i in range(0, max(1, len(sound) - 1600), 1600)])
    return np.sqrt((parts[parts >= np.median(parts)] ** 2).mean())


def mix():
    music = []
    for file in sorted((HARD / "src").glob("*.mp3")):
        raw = subprocess.run(["ffmpeg", "-v", "error", "-i", file, "-ar", str(RATE), "-ac", "1", "-f", "f32le", "-"], capture_output=True, check=True).stdout
        music.append(np.frombuffer(raw, np.float32)[10 * RATE:])
    music, at = np.concatenate(music), 0
    codes = sorted(LANGUAGES)
    for number, code in enumerate(codes):
        said, sounds = recordings(code)
        other = np.concatenate(recordings(codes[(number + 7) % len(codes)])[1][:8])
        for kind in KINDS:
            folder = HARD / kind / LANGUAGES[code] / "read-sentences"
            folder.mkdir(parents=True, exist_ok=True)
            shutil.copy(RECORDINGS / LANGUAGES[code] / "read-sentences" / "texts.json", folder)
            for i, sound in enumerate(sounds):
                behind = np.resize(np.roll(music, -at), len(sound)) if kind == "music" else np.resize(np.roll(other, -i * 5 * RATE), len(sound))
                at += len(sound) if kind == "music" else 0
                mixed = sound + behind * loudness(sound) / max(1e-6, loudness(behind)) * 10 ** (-DECIBEL / 20)
                with wave.open(str(folder / f"{i:02d}.wav"), "wb") as out:
                    out.setparams((1, 2, RATE, 0, "NONE", ""))
                    out.writeframes((np.clip(mixed, -1, 1) * 32767).astype(np.int16).tobytes())
        print(code, end=" ", flush=True)


def score():
    speech = results("speech")
    ranking, tiny, rows = speech_ranking(speech), {k: load_json(WORK / f"hard-{k}.json", {}) for k in KINDS}, []
    for code in sorted(ranking):
        best = speech_advice(ranking[code])["best"]
        if not best:
            continue
        model, said = SPEECH_MODELS[best["id"]], recordings(code)[0]
        mode, chosen = model["as_in_app"], fair(code, said)
        row = {"language": code, "model": best["id"], "name": model["name"], "sentences": len(chosen), "clean": best["letters"]}
        recognizer = None
        for kind in KINDS:
            if best["id"] == "tinyasr":
                heard = tiny[kind][code]["sentence"]
            else:
                recognizer = recognizer or model["load"](code)
                sounds = [read_wave(HARD / kind / LANGUAGES[code] / "read-sentences" / f"{i:02d}.wav") for i in range(len(said))]
                heard = [run(recognizer, mode, sound, code if model.get("tell_language") else None, model.get("longest_sentence", 15)) for sound in sounds]
            heard = [without_stray_quotes(fill_unknown_letters(text)) for text in heard]
            row[kind] = count([(said[i], heard[i]) for i in chosen], code)["letters"]
        rows.append(row)
        print({k: row[k] for k in ("language", "model", "clean", *KINDS)}, flush=True)
    data = {"date": time.strftime("%Y-%m-%d"), "evidence": "tested", "decibel": DECIBEL, "rows": rows}
    (RESULTS.parent / "hard_sound.json").write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")


def read_wave(path):
    with wave.open(str(path)) as file:
        return np.frombuffer(file.readframes(file.getnframes()), np.int16).astype(np.float32) / 32768


if __name__ == "__main__":
    {"mix": mix, "score": score}[sys.argv[1]]()
