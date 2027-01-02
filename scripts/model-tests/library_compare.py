"""The same models on the same recordings with two versions of sherpa-onnx. Run it once with each version's Python, then count.

    PYTHON_A scripts/model-tests/library_compare.py hear [MODEL[:en,hi] ...]
    PYTHON_B scripts/model-tests/library_compare.py hear [MODEL[:en,hi] ...]
    PYTHON_B scripts/model-tests/library_compare.py count 1.12.38 2.0.4          prints it, "publish" also writes docs/research/data/library.json
"""
import sys
import time

from common import LANGUAGES, RESULTS, WORK, count, fair
from ranking import clearly_better
from speech import RATE, fill_unknown_letters, load_json, recordings, run, save

HEARD = WORK / "library"


def hear(chosen):
    import sherpa_onnx
    from speech_models import SPEECH_MODELS
    version = sherpa_onnx.__version__
    for name in chosen:
        model_id, _, some = name.partition(":")
        model = SPEECH_MODELS[model_id]
        path = HEARD / version / f"{model_id}.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        found = load_json(path, {})
        for language in some.split(",") if some else model["languages"]:
            if language in found:
                continue
            _, sounds = recordings(language)
            recognizer, began = model["load"](language), time.perf_counter()
            told, longest = language if model.get("tell_language") else None, model.get("longest_sentence", 15)
            found[language] = {"heard": [run(recognizer, model["as_in_app"], sound, told, longest) for sound in sounds],
                               "share": round((time.perf_counter() - began) * RATE / sum(map(len, sounds)), 3)}
            save(path, found)
            print(version, model_id, language, found[language]["share"], flush=True)


def compare(old, new):
    print("model, language: letters wrong old -> new, sentences that differ, and who wins beyond luck")
    everything = []
    for path in sorted((HEARD / new).glob("*.json")):
        a, b = load_json(HEARD / old / path.name, {}), load_json(path, {})
        rows = []
        for language in sorted(set(a) & set(b)):
            said = recordings(language)[0]
            chosen = fair(language, said)
            text = lambda side: [(said[i], fill_unknown_letters(side[language]["heard"][i])) for i in chosen]
            x, y = (count(text(side), language) for side in (a, b))
            wrong = lambda side: [count([pair], language)["letters"] * len(pair[0]) for pair in text(side)]
            p, q = wrong(a), wrong(b)
            sure = new if clearly_better(q, p, chosen) else old if clearly_better(p, q, chosen) else ""
            rows.append((language, x["letters"], y["letters"], sum(s != t for s, t in zip(text(a), text(b))), len(chosen), sure))
            everything.append({"model": path.stem, "language": language, "old": x["letters"], "new": y["letters"], "sentences": len(chosen), "nothing_old": sum(not t.strip() for _, t in text(a)),
                               "nothing_new": sum(not t.strip() for _, t in text(b)), "clearly": {old: "old", new: "new"}.get(sure)})
        if rows:
            mean = lambda k: sum(r[k] for r in rows) / len(rows)
            print(f"\n{path.stem}: {mean(1):.2f} -> {mean(2):.2f} over {len(rows)} languages; better {sum(r[2] < r[1] for r in rows)}, same {sum(r[2] == r[1] for r in rows)}, worse {sum(r[2] > r[1] for r in rows)}")
            for r in rows:
                if r[3]:
                    print(f"  {LANGUAGES[r[0]]:12} {r[1]:5} -> {r[2]:5}  {r[3]} of {r[4]} differ  {r[5]}")
    return everything


def publish(old, new):
    """The comparison as data for the research site."""
    save(RESULTS.parent / "library.json", {"date": time.strftime("%Y-%m-%d"), "evidence": "tested", "old": old, "new": new, "rows": compare(old, new)})


if __name__ == "__main__":
    hear(sys.argv[2:]) if sys.argv[1] == "hear" else {"count": compare, "publish": publish}[sys.argv[1]](*sys.argv[2:4])
