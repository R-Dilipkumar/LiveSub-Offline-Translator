"""Reads every model's result file and says which model is best for which language. Used by report.py and by the research site.

The rules:
  1. Speech: the share of wrong letters in the mode closest to the app decides. A model with more than 25% wrong is not recommended.
  2. Two models count as equal unless one of them is better in at least 95 of 100 random redraws of the same sentences.
  3. The recommendation is the best model the app has, and next to it the best live one, for "Instant" latency.
     A model the app doesn't have is named only if it is worth adding: rule 2, and at least 2 points and a quarter fewer wrong letters.
  4. Translators: everyday sentences decide, or written texts in a language that has none. The higher chrF score (0 to 100) decides, and less than 2 points apart counts as equal.
"""
import json
import random

from common import AROUND, LANGUAGES, RESULTS, app_models

TOO_MANY_WRONG = 25.0
REDRAWS = 1000
WORTH_POINTS, WORTH_SHARE = 2.0, 0.25
EQUAL_CHRF = 2.0
IN_APP = "in the app"


def results(kind):
    found = [json.loads(p.read_text(encoding="utf-8")) for p in sorted(RESULTS.glob("*.json"))]
    return {m["id"]: m for m in found if m["kind"] == kind}


def our_code(model_id):
    """What the app's own code adds around this model."""
    return [row for row in json.loads(AROUND.read_text(encoding="utf-8"))["rows"] if model_id in row["models"]]


def before_and_after(model):
    """[(language, raw pieces, with the app's code, whole sentence at once)] of letters wrong, or [] if this test can't tell."""
    after = model["as_in_app"]
    if after in ("pieces", "live"):
        return []
    rows = [(l, *(x[m]["letters"] for m in ("pieces", after, "whole"))) for l, x in model["languages"].items()]
    return sorted(rows, key=lambda r: r[2])


def clearly_better(a, b, said):
    """Whether wrong-letter counts [a] beat [b] in at least 95% of random redraws of the sentences."""
    gaps, draw = [y - x for x, y in zip(a, b)], random.Random(1)
    wins = sum(sum(draw.choices(gaps, k=len(said))) > 0 for _ in range(REDRAWS))
    return wins >= 0.95 * REDRAWS


def worth_adding(new, ours):
    gain = ours["letters"] - new["letters"]
    return gain >= WORTH_POINTS and gain >= WORTH_SHARE * ours["letters"] and clearly_better(new["wrong"], ours["wrong"], new["said"])


def speech_ranking(models):
    """{language: [{id, name, letters, in_app, place, equal_to_best}]}, best first."""
    ranking = {}
    for language in LANGUAGES:
        rows = []
        for model in models.values():
            entry = model["languages"].get(language)
            if entry:
                mode = entry[model["as_in_app"]]
                rows.append({"id": model["id"], "name": model["name"], "letters": mode["letters"], "in_app": model["status"] == IN_APP, "live": model["as_in_app"] == "live",
                             "wrong": mode["wrong_by_sentence"], "said": entry["letters_by_sentence"]})
        rows.sort(key=lambda r: r["letters"])
        for place, row in enumerate(rows, 1):
            row["place"] = place
            row["equal_to_best"] = place == 1 or not clearly_better(rows[0]["wrong"], row["wrong"], row["said"])
        if rows:
            ranking[language] = rows
    return ranking


def not_tested_yet():
    """{language: [result ids]}: what the app offers but these results don't cover."""
    speech, gaps = results("speech"), {}
    for model_id, codes in app_models().items():
        for code in codes & set(LANGUAGES):
            if code not in speech.get(model_id, {"languages": {}})["languages"]:
                gaps.setdefault(code, []).append(model_id)
    return gaps


def speech_advice(rows):
    """What to use for one language: the app's best, its best for words while someone speaks, equals, and better ones it doesn't have."""
    usable = [r for r in rows if r["in_app"] and r["letters"] <= TOO_MANY_WRONG]
    best = usable[0] if usable else None
    live = next((r for r in usable if r["live"]), None)
    others = [r for r in rows if r is not best and r["letters"] <= TOO_MANY_WRONG]
    equal = [r for r in others if best and r["in_app"] and not clearly_better(best["wrong"], r["wrong"], r["said"])]
    better = [r for r in others if not r["in_app"] and (best is None or worth_adding(r, best))]
    return {"best": best, "best_live": live, "equal": equal, "better_outside": better}


def translation_ranking(models, direction):
    """{language: [(name, id, score)]}, best first. direction: "into_english" or "from_english"."""
    ranking, tests = {}, [{m["id"]: m.get(test, {}) for m in models.values()} for test in ("languages", "written_texts")]
    for language in sorted({l for test in tests for known in test.values() for l in known}):
        # Everyday sentences are closer to subtitles; where there are none, written texts decide
        test = next(t for t in tests if any(known.get(language, {}).get(direction) is not None for known in t.values()))
        rows = [(m["name"], m["id"], test[m["id"]].get(language, {}).get(direction)) for m in models.values()]
        rows = sorted((r for r in rows if r[2] is not None), key=lambda r: -r[2])
        if rows:
            ranking[language] = rows
    return ranking


def equal_translators(rows):
    return [r for r in rows if rows[0][2] - r[2] < EQUAL_CHRF]
