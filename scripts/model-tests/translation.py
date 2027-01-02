"""Scores a translator on the fixed sentences and writes its result file.

    python scripts/model-tests/translation.py NEW_MODEL       reads test-files/model-tests/translation/answers/NEW_MODEL/{random,cross}.json

To test a new translator: let it translate every job of test-files/model-tests/translation/random-jobs.json and cross-jobs.json
(fields: from, to, text), and save its answers in the same order as [{"out": "...", "status": "TRANSLATED", "ms": 120}, ...].
A language it doesn't know stays as {}. Then add it to TRANSLATORS below, run this, and: python scripts/model-tests/report.py

  random  1,360 everyday sentences with a human translation (Tatoeba), 26 languages into and out of English
  every   4,560 sentences from written texts (FLEURS): up to 40 in each of 58 languages, into and out of English (every.json, may be missing)
  cross   5,261 lines heard by the app's speech models in 18 languages, into 17 caption languages (human texts: FLEURS)
"""
import json
import sys
import time
from collections import defaultdict

from common import RESULTS, ROOT, WORK

sys.path.insert(0, str(ROOT / "scripts" / "research-site"))
from import_results import LOOP, NO_SPACES, chrf, clean, read  # noqa: E402

FOLDER = WORK / "translation"
TRANSLATORS = {
    "voxnexus": dict(
        name="VoxNexus-MT 0.6B", maker="VoxNexus AI", link="https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B", size="384 MB for all its languages", size_mb=384,
        licence="VoxNexus MT Community License 1.0 and Gemma Terms (free for non-commercial use)", status="in the app",
        about="One model for 32 languages, straight from any of them to any other.", phone="0.5 to 0.75 s per line, 600 to 680 MB of memory"),
    "firefox": dict(
        name="Firefox's models", maker="Mozilla", link="https://github.com/mozilla/translations", size="14 to 38 MB per direction", size_mb=None,
        licence="MPL-2.0", status="in the app",
        about="One small model per direction. Between two languages other than English it goes through English.", phone="0.02 to 0.05 s per line, 40 to 140 MB of memory"),
    "google-mlkit": dict(
        name="Google ML Kit", maker="Google", link="https://developers.google.com/ml-kit/language/translation", size="about 30 MB per language", size_mb=None,
        licence="Google's ML Kit terms", status="in the app",
        about="A pack per language. Between two languages other than English it goes through English.", phone="about 0.05 s for a long written sentence"),
}


def random_scores(answers):
    lines = defaultdict(list)
    for job, answer in zip(read(FOLDER / "random-jobs.json"), answers):
        if job.get("ref") and answer.get("out") is not None:
            lines[job["from"], job["to"]].append((clean(answer["out"]), clean(job["ref"]), job["text"]))
    languages = defaultdict(dict)
    for (source, target), rows in lines.items():
        direction, language = ("into_english", source) if target == "en" else ("from_english", target)
        entry = languages[language]
        entry[direction] = chrf([r[0] for r in rows], [r[1] for r in rows])
        entry[f"{direction}_sentences"] = len(rows)
        each = sorted((chrf([out], [ref]), text, ref, out) for out, ref, text in rows)
        entry[f"{direction}_examples"] = [
            {"which": which, "said": x[1], "human": x[2], "translated": x[3], "score": x[0]} for which, x in (("typical", each[len(each) // 2]), ("worst", each[0]))]
    return dict(sorted(languages.items()))


def written_scores(answers):
    lines = defaultdict(list)
    for job, answer in zip(read(FOLDER / "every-jobs.json"), answers):
        if answer.get("out"):
            lines[job["from"], job["to"]].append((clean(answer["out"]), clean(job["ref"])))
    scores = defaultdict(dict)
    for (source, target), rows in lines.items():
        direction, language = ("into_english", source) if target == "en" else ("from_english", target)
        scores[language][direction] = chrf([r[0] for r in rows], [r[1] for r in rows])
        scores[language]["sentences"] = len(rows)
    return dict(sorted(scores.items()))


def heard_scores(answers):
    jobs, (plan, texts) = read(FOLDER / "cross-jobs.json"), read(FOLDER / "cross-plan.json")
    said, lines = {entry[0]: entry[3] for entry in plan}, defaultdict(list)
    for job, answer in zip(jobs, answers):
        lines[job["from"], job["to"]].append(answer)
    scores = defaultdict(dict)
    for (spoken, caption), got in lines.items():
        if any(x.get("out") is None and x.get("status") != "FAILED" for x in got):
            continue
        join = "" if caption in NO_SPACES else " "
        human = clean(join.join(texts[caption][i] for i in said[spoken] if i in texts[caption]))
        scores[spoken][caption] = chrf([clean(join.join(x.get("out") or "" for x in got))], [human])
    return scores


def main(model_id):
    folder = FOLDER / "answers" / model_id
    answers = {test: read(folder / f"{test}.json") for test in ("random", "cross")}
    for test, got in answers.items():
        wanted = len(read(FOLDER / f"{test}-jobs.json"))
        if len(got) != wanted:
            sys.exit(f"{test}: {len(got)} answers for {wanted} sentences")
    done = [x for got in answers.values() for x in got if x.get("out")]
    result = {
        "id": model_id, "kind": "translation", **TRANSLATORS[model_id], "tested": time.strftime("%Y-%m-%d"),
        "lines": {"translated": len(done), "failed": sum(x.get("status") == "FAILED" for got in answers.values() for x in got),
                  "stuck_repeating": sum(bool(LOOP.search(x["out"])) for x in done)},
        "languages": random_scores(answers["random"]), "heard_speech": heard_scores(answers["cross"]),
    }
    if (folder / "every.json").exists():
        result["written_texts"] = written_scores(read(folder / "every.json"))
    path = RESULTS / f"{model_id}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    pairs = [score for row in result["heard_speech"].values() for score in row.values()]
    print(f"{model_id}: {len(result['languages'])} languages, {len(pairs)} pairs of heard speech, mean {sum(pairs) / len(pairs):.1f}")


if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in TRANSLATORS:
        sys.exit(f"{__doc__}\nTranslators: {', '.join(TRANSLATORS)}")
    main(sys.argv[1])
