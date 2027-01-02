"""Is a new version of sherpa-onnx safe and better for LiveSub? One command per stage, any Python 3 starts it.

    python scripts/model-tests/library_check.py new                      is there a newer version than the app's?
    python scripts/model-tests/library_check.py quick 2.0.4 [MODEL ...]  minutes: does every model still load, survive odd sounds and write the same?
    python scripts/model-tests/library_check.py full  2.0.4 [MODEL ...]  hours: every language, only for what has no result yet. Stop and start it as you like
    python scripts/model-tests/library_check.py count 2.0.4              better, same or worse, against the app's version

Each version lives in test-files/model-tests/library/<version>/ with its own Python and its results, so the old version is never heard twice.
Each model runs in a process of its own: a native crash ends that one only, and is a result.
After a good "full", the phone test follows: phone/phone.py. Times and memory count only there.
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
LIBRARY = HERE.parent.parent / "test-files" / "model-tests" / "library"
APP_VERSION = "1.12.38"
AT_ONCE = 2
# The quick check hears these. Chosen for what they are, not at random: a change can hide in the quietest or the longest recording
SENTENCES = ("quietest", "loudest", "longest", "shortest")


def python_of(version):
    folder = LIBRARY / "python" / version
    ready = folder / "ready"
    python = folder / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    if not ready.exists():
        subprocess.run([sys.executable, "-m", "venv", folder], check=True)
        subprocess.run([python, "-m", "pip", "install", "-q", f"sherpa-onnx=={version}", "numpy"], check=True)
        ready.touch()
    return python


def new():
    with urllib.request.urlopen("https://pypi.org/pypi/sherpa-onnx/json", timeout=30) as answer:
        found = json.load(answer)
    newest = found["info"]["version"]
    print(f"App: {APP_VERSION}. Newest: {newest}, {found['releases'][newest][0]['upload_time'][:10]}.", "Nothing to do." if newest == APP_VERSION else f"Next: quick {newest}")


def models(chosen):
    """The app's models that this library runs, by name: the list itself needs the library."""
    code = "from speech_models import SPEECH_MODELS as M, IN_APP\nprint(*(k for k, m in M.items() if m['load'] and m['status'] == IN_APP))"
    return chosen or subprocess.run([python_of(APP_VERSION), "-c", code], cwd=HERE, capture_output=True, text=True, check=True).stdout.split()


def in_processes(version, command, chosen):
    """Runs [command] for every model and returns {model: (exit code, last line)}."""
    def one(model):
        done = subprocess.run([python_of(version), HERE / command[0], *command[1:], model], capture_output=True, text=True, encoding="utf-8", errors="replace", env={**os.environ, "PYTHONIOENCODING": "utf-8"})
        lines = (done.stdout + done.stderr).strip().splitlines() or [""]
        print(f"  {version} {model}: {'ok' if done.returncode == 0 else f'ENDED WITH {done.returncode}: {lines[-1][:160]}'}", flush=True)
        return model, (done.returncode, lines[-1])
    python_of(version)  # Before the threads: two of them would install it into the same folder
    with ThreadPoolExecutor(AT_ONCE) as pool:
        return dict(pool.map(one, chosen))


def quick_file(version, model):
    return LIBRARY / version / "quick" / f"{model}.json"


def quick(version, chosen):
    began, chosen = time.time(), models(chosen)
    crashed = []
    for v in (APP_VERSION, version):
        missing = [m for m in chosen if v == version or not quick_file(v, m).exists()]
        crashed += [f"{m} with {v}" for m, (code, _) in in_processes(v, ["library_check.py", "hear-quick"], missing).items() if code]
    same, changed = [], []
    for model in chosen:
        old, now = (json.loads(quick_file(v, model).read_text(encoding="utf-8")) if quick_file(v, model).exists() else {} for v in (APP_VERSION, version))
        both = [k for k in now if k in old]
        different = [k for k in both if now[k] != old[k]]
        (changed if different else same).append(model)
        if different:
            print(f"\n{model}: {len(different)} of {len(both)} changed")
            for k in different[:4]:
                print(f"  {k}\n    {APP_VERSION:8} {old[k]}\n    {version:8} {now[k]}")
    print(f"\n{(time.time() - began) / 60:.1f} minutes. Same text: {', '.join(same) or 'none'}. Changed, so run full for: {' '.join(changed) or 'none'}.")
    print(f"CRASHED: {', '.join(crashed)}" if crashed else "No crash.")


def hear_quick(model_id):
    """In the Python of one version: the chosen sentences of up to three languages, then sounds that broke something before."""
    import numpy as np
    import sherpa_onnx
    from speech import RATE, recordings, run
    from speech_models import SPEECH_MODELS
    model, heard = SPEECH_MODELS[model_id], {}
    path = quick_file(sherpa_onnx.__version__, model_id)
    path.parent.mkdir(parents=True, exist_ok=True)
    known = model["languages"]
    told = lambda language: language if model.get("tell_language") else None
    for language in dict.fromkeys((known[0], known[len(known) // 2], known[-1])):
        _, sounds = recordings(language)
        recognizer = model["load"](language)
        loud = [float(np.sqrt((s ** 2).mean())) for s in sounds]
        order, size = sorted(range(len(sounds)), key=loud.__getitem__), sorted(range(len(sounds)), key=lambda i: len(sounds[i]))
        for name, i in zip(SENTENCES, (order[0], order[-1], size[-1], size[0])):
            heard[f"{language}, {name}"] = run(recognizer, model["as_in_app"], sounds[i], told(language), model.get("longest_sentence", 15))
        path.write_text(json.dumps(heard, ensure_ascii=False, indent=1), encoding="utf-8")
    one, noise = sounds[order[len(order) // 2]], np.random.default_rng(1).normal(0, 0.05, 3 * RATE).astype(np.float32)
    odd = {"silence": np.zeros(3 * RATE, np.float32), "noise": noise, "very quiet": one * 10 ** (-55 / 20) / loud[order[len(order) // 2]], "too loud": np.clip(one * 20, -1, 1), "a blink": one[:300]}
    for name, sound in odd.items():
        heard[f"{language}, {name}"] = run(recognizer, model["as_in_app"], sound.astype(np.float32), told(language), model.get("longest_sentence", 15))
        path.write_text(json.dumps(heard, ensure_ascii=False, indent=1), encoding="utf-8")


def full(version, chosen):
    chosen = models(chosen)
    for v in (APP_VERSION, version):
        in_processes(v, ["library_compare.py", "hear"], chosen)
    count(version)


def count(version, *_):
    subprocess.run([python_of(version), HERE / "library_compare.py", "count", APP_VERSION, version], env={**os.environ, "PYTHONIOENCODING": "utf-8"})


if __name__ == "__main__":
    what, rest = (sys.argv[1] if len(sys.argv) > 1 else ""), sys.argv[2:]
    if what == "new":
        new()
    elif what == "hear-quick":
        hear_quick(rest[0])
    elif what in ("quick", "full", "count") and rest and re.fullmatch(r"[\d.]+", rest[0]):
        {"quick": quick, "full": full, "count": count}[what](rest[0], rest[1:])
    else:
        sys.exit(__doc__)
