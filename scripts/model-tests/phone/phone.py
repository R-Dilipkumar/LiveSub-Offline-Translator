"""Runs every speech model on a phone through the app's own code, at the speed of real speech, and adds the numbers to the result files.

    python scripts/model-tests/phone/phone.py clips                 makes one minute of speech per language (from the fixed recordings)
    python scripts/model-tests/phone/phone.py push  [-s SERIAL] [MODEL ...]
    python scripts/model-tests/phone/phone.py run   [-s SERIAL] [MODEL ...]
    python scripts/model-tests/phone/phone.py feeding [-s SERIAL] MODEL LANGUAGES WAYS      tries other ways to feed a model on two minutes of speech
                                                                    e.g. feeding omnilingual hi,ta app 0,3,0 (app: its own settings; or seconds heard again, earlier speech, silence after)
    python scripts/model-tests/phone/phone.py publish               writes TinyASR's "feeding" results for the research site
    python scripts/model-tests/phone/phone.py clean [-s SERIAL]     removes the test app and its files from the phone

The test app is LiveSub under another name (see README), so an installed LiveSub and its data stay untouched.
"""
import base64
import json
import os
import subprocess
import sys
import time
import wave
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from common import LANGUAGES, RECORDINGS, RESULTS, WORK, count, fair  # noqa: E402

ADB = Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk/platform-tools/adb.exe"
PACKAGE = "io.github.rdilipkumar.livesub.modeltest"
DEVICE = "/data/local/tmp/livesub-models"
CLIPS = WORK / "phone-clips"
SECONDS, RATE = 60, 16000

# id on the phone: (result file, folder in test-files/model-tests/models, language)
MODELS = {
    "sensevoice": ("sensevoice", "sensevoice", "en"),
    "parakeet_v3": ("parakeet-v3", "parakeet_v3", "de"),
    "parakeet_ultra": ("parakeet-ultra", "ultra", "de"),
    "redux_int4": ("parakeet-redux", "redux_int4", "de"),
    "gigaam_ru": ("gigaam", "gigaam", "ru"),
    "gigaam_v4": ("gigaam-v4", "gigaam_v4", "ru"),
    "omnilingual": ("omnilingual", "omnilingual", "hi"),
    "indic_hi": ("indicconformer", "indic/hi", "hi"),
    "indic_ta": ("indicconformer", "indic/ta", "ta"),
    "indic_te": ("indicconformer", "indic/te", "te"),
    "indic_ml": ("indicconformer", "indic/ml", "ml"),
    "whisper_base": ("whisper-base", "whisper_base", "en"),
    "whisper_small": ("whisper-small", "whisper_small", "en"),
    "moonshine_en": ("moonshine", "moonshine_en", "en"),
    "kroko_en": ("kroko", "kroko_en", "en"),
    "xasr_zh_en": ("x-asr", "xasr", "en"),
    "xasr_960_zh_en": ("x-asr-960", "xasr_960", "en"),
    "zipformer_multilingual_universal": ("multilingual-zipformer", "multilingual", "ja"),
    "vosk_ru": ("vosk-russian", "vosk_ru", "ru"),
    "zipformer_bn": ("vosk-bengali", "vosk_bn", "bn"),
}
# One small file per pack; the language is the one "run" uses
TINY_ASR = {"ta-te-kn-ml": "ta", "hi-mr-ur": "hi", "ja": "ja", "ko": "ko", "en-ru-uk": "en", "el": "el", "ar": "ar", "nl-sv-no-da-is-af": "sv", "bg-sr-hr-bs-sl-mk": "bs", "en-km": "km",
            "bn": "bn", "fa": "fa", "tr-az": "tr", "th-lo": "th", "vi": "vi", "lt-lv": "lv", "zh": "zh", "fr-de": "de", "en-es-it-pt": "es", "gu-bn-pa-si-or-as": "gu", "he": "he",
            "id-ms": "id", "my": "my", "pl-cs-sk": "sk", "ro-sq": "ro", "hu-fi-et": "hu", "be": "be", "ka-hy": "ka"}
MODELS |= {"tinyasr_" + pack.replace("-", "_"): ("tinyasr", f"tinyasr/{pack}.tzf", language) for pack, language in TINY_ASR.items()}
NOT_NEEDED = {"bpe.model", "README.md", "LICENSE", "vocab.txt", "unigram_500.vocab"}


def adb(serial, *command, check=True):
    done = subprocess.run([ADB, *(["-s", serial] if serial else []), *command], capture_output=True, text=True, encoding="utf-8", env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    if check and done.returncode:
        sys.exit(f"adb {' '.join(map(str, command))}: {done.stderr or done.stdout}")
    return done.stdout


def make_clips(languages, seconds=SECONDS, name="{}"):
    CLIPS.mkdir(parents=True, exist_ok=True)
    for language in languages:
        folder, sound, said = RECORDINGS / LANGUAGES[language] / "read-sentences", b"", []
        texts = json.loads((folder / "texts.json").read_text(encoding="utf-8"))
        for number, text in ((i, texts[i]) for i in fair(language, texts)):
            with wave.open(str(folder / f"{number:02d}.wav")) as part:
                sound += part.readframes(part.getnframes()) + bytes(2 * RATE)
            said.append(text)
            if len(sound) >= 2 * RATE * seconds:
                break
        with wave.open(str(CLIPS / f"{name.format(language)}.wav"), "wb") as out:
            out.setparams((1, 2, RATE, 0, "NONE", ""))
            out.writeframes(sound)
        (CLIPS / f"{name.format(language)}.json").write_text(json.dumps(said, ensure_ascii=False), encoding="utf-8")
        print(language, len(said), "sentences,", len(sound) // 2 // RATE, "s")


def safe_tokens(tokens):
    """The word list JniSafeTokens.kt would make: the test app can't write next to the models."""
    lines = []
    for line in tokens.read_text(encoding="utf-8").splitlines():
        word, _, number = line.rpartition(" ")
        raw = base64.b64decode(word)
        try:
            raw.decode("utf-8")
        except UnicodeDecodeError:
            word = base64.b64encode("".join(f"{{{{#{b:02X}}}}}" for b in raw).encode()).decode()
        lines.append(f"{word} {number}")
    target = WORK / "tokens.jni-safe.txt"
    target.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    return target


def push(serial, models):
    adb(serial, "shell", "mkdir", "-p", DEVICE)
    adb(serial, "push", str(WORK / "tinyasr-phone" / "app_vad.onnx"), f"{DEVICE}/silero_vad.onnx")
    for language in {MODELS[m][2] for m in models}:
        adb(serial, "push", str(CLIPS / f"{language}.wav"), f"{DEVICE}/{language}.wav")
    for model in models:
        source = WORK / "models" / MODELS[model][1]
        adb(serial, "shell", "mkdir", "-p", f"{DEVICE}/{model}")
        if source.is_file():
            adb(serial, "push", str(source), f"{DEVICE}/{model}/{source.name}")
            adb(serial, "push", str(source.parent / "silero_vad.onnx"), f"{DEVICE}/tinyasr_vad.onnx")
            print(model, "copied", flush=True)
            continue
        for file in (f for f in source.rglob("*") if f.is_file() and f.name not in NOT_NEEDED and f.suffix in (".onnx", ".ort", ".txt", ".weights")):
            name = file.name
            if model.startswith("indic_"):
                wanted = "sherpa.int8.onnx" if (source / "sherpa.int8.onnx").exists() else "model.int8.onnx"
                if name not in (wanted, "tokens.txt"):
                    continue
                name = "model.onnx" if name == wanted else name
            adb(serial, "push", str(file), f"{DEVICE}/{model}/{name}")
        if model.startswith(("moonshine", "whisper")):
            adb(serial, "push", str(safe_tokens(next(source.rglob("*tokens.txt")))), f"{DEVICE}/{model}/tokens.jni-safe.txt")
        print(model, "copied", flush=True)
    adb(serial, "shell", "chmod", "-R", "755", DEVICE)


def run(serial, models):
    for model in models:
        result_id, _, language = MODELS[model]
        said = " ".join(json.loads((CLIPS / f"{language}.json").read_text(encoding="utf-8")))
        measured = {}
        for mode in ("raw", "app"):
            got = instrument(serial, model, language, mode)
            if got is None:
                break
            heard = " ".join(line["text"] for line in got["finals"])
            measured[mode] = {"letters": count([(said, heard)], language)["letters"], "load_s": round(got["load_ms"] / 1000, 1), "memory_mb": got["memory_mb"],
                              "processor_s_per_minute": round(60 * got["cpu_ms"] / 1000 / got["seconds"], 1), "lines": len(got["finals"]),
                              "heat": [got["heat_before"], got["heat_after"]], "thermal_status": got["thermal_status"]}
            folder = WORK / "phone-results"
            folder.mkdir(exist_ok=True)
            (folder / f"{model}-{language}-{mode}.json").write_text(json.dumps(got, ensure_ascii=False, indent=1), encoding="utf-8")
            print(f"{model:34} {mode:4} {measured[mode]}", flush=True)
        path = RESULTS / f"{result_id}.json"
        if len(measured) == 2 and path.exists():
            result = json.loads(path.read_text(encoding="utf-8"))
            result["on_phone"] = {"device": adb(serial, "shell", "getprop", "ro.product.marketname").strip() or "emulator", "date": time.strftime("%Y-%m-%d"), "language": language, **measured}
            path.write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")


def instrument(serial, model, language, mode, *more):
    """Runs the test app once and returns what it measured, or None."""
    log = adb(serial, "shell", "am", "instrument", "-w", "-e", "class", "com.example.PhoneModelTest#speech", "-e", "model", model, "-e", "language", language,
              "-e", "mode", mode, *more, f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner", check=False)
    if "OK (1 test)" not in log:
        print(f"{model} {language} {mode} FAILED: {log.strip()[:600]}", flush=True)
        return None
    return json.loads(adb(serial, "shell", "run-as", PACKAGE, "cat", f"files/phone-{model}-{language}-{mode}.json"))


def try_feeding(serial, model, languages, ways):
    path = WORK / "feeding" / "phone.json"
    found = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}
    make_clips([l for l in languages if not (CLIPS / f"two-{l}.wav").exists()], 120, "two-{}")
    for language in languages:
        adb(serial, "push", str(CLIPS / f"two-{language}.wav"), f"{DEVICE}/two-{language}.wav")
        adb(serial, "shell", "chmod", "644", f"{DEVICE}/two-{language}.wav")
        said = json.loads((CLIPS / f"two-{language}.json").read_text(encoding="utf-8"))
        for way in ways:
            got = instrument(serial, model, language, "app", *(["-e", "feeding", way] if way != "app" else []), "-e", "clip", f"two-{language}")
            if got:
                heard = [line["text"] for line in got["finals"]]
                score = count([(" ".join(said), " ".join(heard))], language)
                row = {"letters": score["letters"], "words": score["words"], "missing": score["missing"], "sentences": len(said), "lines": len(heard),
                       "processor_s_per_minute": round(60 * got["cpu_ms"] / 1000 / got["seconds"], 1), "heard": heard}
                found.setdefault(model, {}).setdefault(language, {})[way] = row
                path.write_text(json.dumps(found, ensure_ascii=False, indent=1), encoding="utf-8")
                print(f"{model} {language} {way:10} {score['letters']}% letters, {score['words']}% words, {len(heard)} lines for {len(said)} sentences, {row['processor_s_per_minute']} processor s a minute", flush=True)


def publish():
    """TinyASR's results in the app's own way, for the research site."""
    found, rows = json.loads((WORK / "feeding" / "phone.json").read_text(encoding="utf-8")), []
    on_pc = json.loads((RESULTS / "tinyasr.json").read_text(encoding="utf-8"))["languages"]
    for model, languages in found.items():
        for language, ways in languages.items():
            if model.startswith("tinyasr_") and "app" in ways:
                rows.append({"language": language, **{k: ways["app"][k] for k in ("sentences", "letters", "words", "missing", "lines", "processor_s_per_minute")}, "pc": on_pc[language]["sentence"]["letters"]})
    (RESULTS.parent / "tiny_phone.json").write_text(json.dumps({"date": time.strftime("%Y-%m-%d"), "evidence": "tested", "rows": rows}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    print(len(rows), "languages")


def clean(serial):
    for package in (PACKAGE, f"{PACKAGE}.test"):
        adb(serial, "uninstall", package, check=False)
    adb(serial, "shell", "rm", "-rf", DEVICE)


if __name__ == "__main__":
    arguments = sys.argv[1:]
    phone = None
    if "-s" in arguments:
        at = arguments.index("-s")
        phone = arguments[at + 1]
        del arguments[at:at + 2]
    what, chosen = (arguments or [""])[0], arguments[1:] or list(MODELS)
    if what == "clips":
        make_clips(sorted({language for _, _, language in MODELS.values()}))
    elif what in ("push", "run"):
        {"push": push, "run": run}[what](phone, chosen)
    elif what == "feeding":
        try_feeding(phone, arguments[1], arguments[2].split(","), arguments[3:])
    elif what == "publish":
        publish()
    elif what == "clean":
        clean(phone)
    else:
        sys.exit(__doc__)
