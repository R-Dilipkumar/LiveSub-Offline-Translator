"""Runs a speech model over the fixed recordings and writes its result file.

    python scripts/model-tests/speech.py indicconformer           all its languages
    python scripts/model-tests/speech.py omnilingual hi ta        only these
    python scripts/model-tests/speech.py omnilingual --missing    only the languages that have no result yet
    python scripts/model-tests/speech.py tinyasr --heard FILE     counts texts another program has heard:
                                                                  {"hi": {"whole": ["...", ...], "pieces": [...]}}
    python scripts/model-tests/speech.py --recount                counts all heard texts again, without running a model
    python scripts/model-tests/speech.py --speed                  speed of every model, one after the other (nothing else may run)

Then: python scripts/model-tests/report.py
"""
import json
import re
import sys
import time
import wave
from pathlib import Path

import numpy as np

from common import LANGUAGES, RECORDINGS, RESULTS, WORK, count, fair, letters, mistakes, one_alphabet
from speech_models import SPEECH_MODELS

RATE = 16000


def read(path):
    with wave.open(str(path)) as sound:
        return np.frombuffer(sound.readframes(sound.getnframes()), np.int16).astype(np.float32) / 32768


def recordings(language):
    folder = RECORDINGS / LANGUAGES[language] / "read-sentences"
    said = json.loads((folder / "texts.json").read_text(encoding="utf-8"))
    return said, [read(folder / f"{i:02d}.wav") for i in range(len(said))]


def pieces(sound, shortest=3, longest=5):
    """Cut at the quietest tenth of a second, 3 to 5 seconds in."""
    start = 0
    while start < len(sound):
        end = len(sound)
        if end - start > longest * RATE:
            places = range(start + shortest * RATE, start + longest * RATE - RATE // 10, 400)
            end = min(places, key=lambda i: float((sound[i:i + RATE // 10] ** 2).mean())) + RATE // 20
        yield start, end
        start = end


def sentences_again(sound, limit_seconds):
    """The app hears each new piece together with the unfinished sentence before it, until that is [limit_seconds] long."""
    began = 0
    for _, end in pieces(sound):
        if end - began > limit_seconds * RATE or end == len(sound):
            yield began, end
            began = end


def hear(recognizer, sound, skip_seconds=0.0):
    stream = recognizer.create_stream()
    stream.accept_waveform(RATE, sound)
    recognizer.decode_stream(stream)
    result = stream.result
    if not skip_seconds:
        return result.text.strip()
    later = (token for token, at in zip(result.tokens, result.timestamps) if at >= skip_seconds - 0.04)
    return "".join(later).replace("\u2581", " ")


def hear_live(recognizer, sound, language):
    stream = recognizer.create_stream()
    if language:
        stream.set_option("language", language)
    for chunk in np.array_split(np.concatenate([sound, np.zeros(RATE, np.float32)]), len(sound) // 1600 + 10):
        stream.accept_waveform(RATE, chunk)
        while recognizer.is_ready(stream):
            recognizer.decode_stream(stream)
    stream.input_finished()
    while recognizer.is_ready(stream):
        recognizer.decode_stream(stream)
    result = recognizer.get_result(stream)
    return (result if isinstance(result, str) else result.text).strip()


def run(recognizer, mode, sound, language, longest_sentence=15, known=None):
    """[known] keeps what was heard in the same stretch of sound in another mode."""
    if mode == "live":
        return hear_live(recognizer, sound, language)
    known = {} if known is None else known
    cuts = {"whole": lambda: [(0, len(sound))], "sentence": lambda: sentences_again(sound, longest_sentence), "long": lambda: pieces(sound, 6, 8)}.get(mode, lambda: pieces(sound))
    parts = []
    for start, end in cuts():
        before = sound[:0]
        seconds_before = {"context": 3, "long": 2}.get(mode, 0)
        if seconds_before and start:
            before = np.concatenate([sound[max(0, start - seconds_before * RATE):start], np.zeros(RATE // 5, np.float32)])
        key = (start, end, len(before))
        if key not in known:
            known[key] = hear(recognizer, np.concatenate([before, sound[start:end]]), len(before) / RATE)
        parts.append(known[key])
    return " ".join(part.strip() for part in parts)


def examples(said, heard, language):
    """The middle sentence when all are sorted by mistakes, and the worst one."""
    plain = lambda text: letters(one_alphabet(text, language))
    order = sorted(range(len(said)), key=lambda i: sum(mistakes(plain(said[i]), plain(heard[i]))) / max(1, len(plain(said[i]))))
    return [{"which": name, "said": said[i], "heard": heard[i]} for name, i in (("typical", order[len(order) // 2]), ("worst", order[-1]))]


def showcase(said, raw, ours):
    """One sentence, raw and with the app's code: the one where the code helped as much as it usually does."""
    wrong = lambda a, b: sum(mistakes(letters(a), letters(b))) / max(1, len(letters(a)))
    gains = [wrong(s, r) - wrong(s, o) for s, r, o in zip(said, raw, ours)]
    mean = sum(gains) / len(gains)
    i = min((i for i in range(len(said)) if len(said[i]) <= 160), key=lambda i: abs(gains[i] - mean), default=0)
    return {"said": said[i], "raw": raw[i], "heard": ours[i]}


def load_json(path, default):
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else default


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    # Never half a file: another program (a virus scanner) can hold the old one for a moment
    new = path.with_suffix(".new")
    for attempt in range(6):
        try:
            new.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
            new.replace(path)
            return
        except OSError:
            if attempt == 5:
                raise
            time.sleep(1)


def fill_unknown_letters(text):
    """SpeechText.fillUnknownLetters in the app: letters the model has no token for, put back where the place tells which one."""
    text = re.sub("(?<=[\u0370-\u03ff\u1f00-\u1fff])<unk>(?![\u0370-\u03ff\u1f00-\u1fff])", "\u03c2", text)
    return re.sub("(?<=[\u0e01-\u0e2e])<unk>", "\u0e34", text).replace("<unk>", "")


def without_stray_quotes(text):
    """TinyAsr.withoutStrayQuotes in the app, and the second full stop of its older web build ("\u3002.")."""
    text = re.sub(r"([\u3002\uff01\uff1f\u104b\u06d4])\s?\.$", r"\1", text)
    return text if re.search(r"(?:^|\s)'", text) else re.sub(r"([.?!])'\.?(?=(\S?))", lambda m: m[1] + (" " if m[2] else ""), text)


def record(model_id, language, heard_by_mode, said, seconds):
    model, path = SPEECH_MODELS[model_id], RESULTS / f"{model_id}.json"
    result = load_json(path, {"id": model_id, "kind": "speech", "languages": {}})
    result |= {k: v for k, v in model.items() if k not in ("load", "languages", "tell_language")}
    if "missing" not in model:
        result.pop("missing", None)
    entry, everything_said, everything_heard = result["languages"].setdefault(language, {}), said, heard_by_mode
    # "pieces" is the model without the app's code
    heard_by_mode = {mode: heard if mode == "pieces" else [without_stray_quotes(fill_unknown_letters(text)) for text in heard] for mode, heard in heard_by_mode.items()}
    scored = fair(language, said)
    said, heard_by_mode = [said[i] for i in scored], {mode: [heard[i] for i in scored] for mode, heard in heard_by_mode.items()}
    entry |= {"recordings": len(everything_said), "sentences": len(said), "seconds": round(seconds)}
    for mode, heard in heard_by_mode.items():
        entry[mode] = count(list(zip(said, heard)), language)
    entry["letters_by_sentence"] = [len(letters(text)) for text in said]
    entry["examples"] = examples(said, heard_by_mode[model["as_in_app"]], language)
    if "pieces" in heard_by_mode:
        entry["showcase"] = showcase(said, heard_by_mode["pieces"], heard_by_mode[model["as_in_app"]])
    result["tested"] = time.strftime("%Y-%m-%d")
    result["languages"] = dict(sorted(result["languages"].items(), key=lambda x: LANGUAGES[x[0]]))
    save(path, result)
    everything = load_json(WORK / "heard" / f"{model_id}.json", {})
    everything.setdefault(language, {}).update(everything_heard)
    save(WORK / "heard" / f"{model_id}.json", everything)
    print(f"{model_id:15} {LANGUAGES[language]:11}", " | ".join(f"{m} {entry[m]['letters']}% letters {entry[m]['words']}% words" for m in heard_by_mode), flush=True)


def test(model_id, languages):
    model = SPEECH_MODELS[model_id]
    for language in languages or model["languages"]:
        said, sounds = recordings(language)
        recognizer = model["load"](language)
        told = language if model.get("tell_language") else None
        longest = model.get("longest_sentence", 15)
        known = [{} for _ in sounds]
        heard = {mode: [run(recognizer, mode, sound, told, longest, k) for sound, k in zip(sounds, known)] for mode in model["modes"]}
        record(model_id, language, heard, said, sum(map(len, sounds)) / RATE)


def work_like_the_app(recognizer, mode, sound, told, longest):
    """What the app has to compute while someone speaks: in "sentence" mode the sentence so far is heard again with every piece."""
    if mode != "sentence":
        return run(recognizer, mode, sound, told, longest)
    began = 0
    for _, end in pieces(sound):
        hear(recognizer, sound[began:end])
        if end - began > longest * RATE:
            began = end


def measure_speed():
    for model_id, model in SPEECH_MODELS.items():
        path = RESULTS / f"{model_id}.json"
        if model["load"] is None or not path.exists():
            continue
        language = next((l for l in ("en", "hi") if l in model["languages"]), model["languages"][0])
        sounds, recognizer = recordings(language)[1][:8], model["load"](language)
        told, longest = language if model.get("tell_language") else None, model.get("longest_sentence", 15)
        raw, ours = "live" if "live" in model["modes"] else "pieces", model["as_in_app"]
        run(recognizer, raw, sounds[0], told, longest)
        share = {}
        for mode in dict.fromkeys((raw, ours)):
            began = time.perf_counter()
            for sound in sounds:
                work_like_the_app(recognizer, mode, sound, told, longest)
            share[mode] = round((time.perf_counter() - began) / (sum(map(len, sounds)) / RATE), 3)
        result = load_json(path, {})
        result["speed"] = {"raw": share[raw], "with_our_code": share[ours], "language": language, "where": "PC, Core i5-12450H, 2 threads"}
        save(path, result)
        print(f"{model_id:24} raw {share[raw]:.3f}, with our code {share[ours]:.3f} of real time ({LANGUAGES[language]})", flush=True)


def count_heard(model_id, heard):
    for language, by_mode in heard.items():
        said, sounds = recordings(language)
        record(model_id, language, by_mode, said, sum(map(len, sounds)) / RATE)


if __name__ == "__main__":
    arguments = sys.argv[1:]
    if arguments == ["--speed"]:
        measure_speed()
    elif arguments == ["--recount"]:
        for model_id in SPEECH_MODELS:
            count_heard(model_id, load_json(WORK / "heard" / f"{model_id}.json", {}))
    elif "--heard" in arguments:
        count_heard(arguments[0], load_json(Path(arguments[2]), {}))
    elif arguments and arguments[0] in SPEECH_MODELS:
        chosen = arguments[1:]
        if chosen == ["--missing"]:
            have = load_json(RESULTS / f"{arguments[0]}.json", {"languages": {}})["languages"]
            chosen = [l for l in SPEECH_MODELS[arguments[0]]["languages"] if l not in have or any(m not in have[l] for m in SPEECH_MODELS[arguments[0]]["modes"])]
        if chosen or len(arguments) == 1:
            test(arguments[0], chosen)
    else:
        sys.exit(f"{__doc__}\nModels: {', '.join(SPEECH_MODELS)}")
