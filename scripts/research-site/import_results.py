"""Turns the raw answers of a translation test into a data file of this site.

    python scripts/research-site/import_results.py random FOLDER            writes docs/research/data/random_sentences.json
    python scripts/research-site/import_results.py cross FOLDER             writes docs/research/data/cross_languages.json
    python scripts/research-site/import_results.py random FOLDER --only FIREFOX,GOOGLE

FOLDER holds <test>-jobs.json and one <test>-<TRANSLATOR>.json per translator (VOXNEXUS, FIREFOX, GOOGLE),
in the same order as the jobs. "cross" also needs cross-plan.json with the human texts. A translator whose
file is missing or too short stays listed as "waiting". Then run: python scripts/research-site/build.py
"""
import json
import re
import sys
import unicodedata
from collections import Counter, defaultdict
from itertools import combinations
from pathlib import Path

DATA = Path(__file__).resolve().parent.parent.parent / "docs" / "research" / "data"
SHOWN = {"VOXNEXUS": "VoxNexus", "FIREFOX": "Firefox", "GOOGLE": "Google"}
NO_SPACES = {"ja", "zh", "th"}
LOOP = re.compile(r"(\S{2,}|\S+ \S+)(?:[\s,.、]*\1){5,}")


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def chrf(outputs, references):
    """Shared letter groups of 1 to 6 letters, without spaces; finding the reference counts twice as much."""
    scores = []
    for n in range(1, 7):
        same = found = wanted = 0
        for output, reference in zip(outputs, references):
            a, b = (Counter(t[i:i + n] for i in range(len(t) - n + 1)) for t in (output.replace(" ", ""), reference.replace(" ", "")))
            same += sum((a & b).values())
            found += sum(a.values())
            wanted += sum(b.values())
        if found and wanted:
            p, r = same / found, same / wanted
            scores.append(5 * p * r / (4 * p + r) if p + r else 0)
    return round(100 * sum(scores) / len(scores), 1) if scores else 0


def clean(text):
    return unicodedata.normalize("NFC", text or "")


def load(test, folder, only):
    jobs, answers = read(folder / f"{test}-jobs.json"), {}
    for key in SHOWN:
        path = folder / f"{test}-{key}.json"
        if key in only and path.exists() and path.stat().st_size > 10:
            got = read(path)
            if len(got) == len(jobs):
                answers[key] = got
            else:
                print(f"{key}: {len(got)} of {len(jobs)} answers, left out")
    warn_about_copies(jobs, answers)
    return jobs, answers


def warn_about_copies(jobs, answers):
    """The app lets another translator help out, so identical answers can mean that the wrong one did the work."""
    for a, b in combinations(answers, 2):
        same, both = Counter(), Counter()
        for job, x, y in zip(jobs, answers[a], answers[b]):
            if x.get("out") and y.get("out"):
                pair = f'{job["from"]}-{job["to"]}'
                both[pair] += 1
                same[pair] += x["out"] == y["out"]
        copied = [p for p in both if both[p] >= 5 and same[p] >= 0.9 * both[p]]
        if copied:
            print(f"CHECK: {SHOWN[a]} and {SHOWN[b]} gave the same answers in {', '.join(copied)}")


def counts(answers):
    rows = []
    for key, got in answers.items():
        done = [x for x in got if x.get("out")]
        times = sorted(x["ms"] for x in done if "ms" in x)
        rows.append({
            "translator": SHOWN[key], "translated": len(done),
            "failed": sum(x.get("status") == "FAILED" for x in got),
            "skipped": sum("out" not in x and x.get("status") != "FAILED" for x in got),
            "repeating": sum(bool(LOOP.search(x["out"])) for x in done),
            "median_ms": times[len(times) // 2] if times else None,
        })
    return rows


def header(answers):
    waiting = [SHOWN[k] for k in SHOWN if k not in answers]
    return {"status": "running" if waiting else "done", "waiting": waiting, "translators": list(SHOWN.values())}


def random_sentences(folder, only, names):
    jobs, answers = load("random", folder, only)
    score = defaultdict(dict)
    for key, got in answers.items():
        lines = defaultdict(list)
        for job, answer in zip(jobs, got):
            if job.get("ref") and answer.get("out") is not None:
                lines[job["from"], job["to"]].append((clean(answer["out"]), clean(job["ref"])))
        for pair, rows in lines.items():
            score[pair][key] = chrf(*zip(*rows))
    languages = list(dict.fromkeys(j["from"] for j in jobs if j["to"] == "en"))
    cell = lambda pair: [score[pair].get(k) for k in SHOWN]
    return {**header(answers), "lines": len(jobs), "scored": sum(bool(j.get("ref")) for j in jobs), "counts": counts(answers),
            "rows": [{"language": names[l], "into": cell((l, "en")), "from": cell(("en", l))} for l in sorted(languages, key=names.get)]}


def cross_languages(folder, only, names):
    jobs, answers = load("cross", folder, only)
    plan, texts = read(folder / "cross-plan.json")
    said = {entry[0]: entry[3] for entry in plan}
    lines, scores = defaultdict(list), defaultdict(dict)
    for number, job in enumerate(jobs):
        lines[job["from"], job["to"]].append(number)
    captions = [l for l in texts if any(pair[1] == l for pair in lines)]
    for (spoken, caption), numbers in lines.items():
        join = "" if caption in NO_SPACES else " "
        human = clean(join.join(texts[caption][i] for i in said[spoken] if i in texts[caption]))
        row = []
        for key in SHOWN:
            got = [answers[key][n] for n in numbers] if key in answers else []
            missing = not got or any(x.get("out") is None and x.get("status") != "FAILED" for x in got)
            row.append(None if missing else chrf([clean(join.join(x.get("out") or "" for x in got))], [human]))
        scores[names[spoken]][names[caption]] = row
    return {**header(answers), "lines": len(jobs), "counts": counts(answers), "spoken": list(scores),
            "captions": [names[l] for l in captions], "scores": scores}


def main():
    if len(sys.argv) < 3 or sys.argv[1] not in ("random", "cross"):
        sys.exit(__doc__)
    only = sys.argv[sys.argv.index("--only") + 1].split(",") if "--only" in sys.argv else list(SHOWN)
    make, name = (random_sentences, "random_sentences") if sys.argv[1] == "random" else (cross_languages, "cross_languages")
    result = make(Path(sys.argv[2]), only, read(DATA / "languages.json"))
    (DATA / f"{name}.json").write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    print(f"{name}.json written, {result['status']}", "waiting for " + ", ".join(result["waiting"]) if result["waiting"] else "")


if __name__ == "__main__":
    main()
