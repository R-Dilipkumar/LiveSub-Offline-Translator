"""Full stops: does a model end sentences where the speaker does? Counted in the texts speech.py saved, so it needs no model.

    python scripts/model-tests/stops.py        writes docs/research/data/stops.json

"extra": marks that end a sentence in the middle of one, per 100 sentences. "missing": sentences without a mark at their end, in %.
Raw: pieces of 3 to 5 seconds, each alone. Ours: heard the way the app does it. Only languages whose human texts are punctuated.
"""
import json
import re
import time

from common import LANGUAGES, RECORDINGS, RESULTS, ROOT, WORK, fair

TARGET = ROOT / "docs" / "research" / "data" / "stops.json"
# A point between digits or after a single letter ("3.5", "D.C.") ends nothing
ENDS = re.compile(r"(?<!\.)(?<![\s.]\w)(?:[.!?。！？।॥۔؟។။…]+)(?=[\s\"'”’»)\]]|$|(?<=[。！？]))")


def ends_in(text):
    return [m.end() for m in ENDS.finditer(text.strip())]


def measure(said, heard):
    extra = missing = 0
    for truth, text in zip(said, heard):
        text = text.strip()
        wanted, got = max(1, len(ends_in(truth))), ends_in(text)
        closes = bool(got) and not any(c.isalnum() for c in text[got[-1]:])
        missing += not closes
        extra += max(0, len(got) - (1 if closes else 0) - (wanted - 1))
    return {"extra": round(100 * extra / len(said)), "missing": round(100 * missing / len(said))}


def main():
    rows = []
    for path in sorted(RESULTS.glob("*.json")):
        model = json.loads(path.read_text(encoding="utf-8"))
        saved = WORK / "heard" / path.name
        if model["kind"] != "speech" or not model.get("punctuation") or not saved.exists():
            continue
        for code, modes in json.loads(saved.read_text(encoding="utf-8")).items():
            said = json.loads((RECORDINGS / LANGUAGES[code] / "read-sentences" / "texts.json").read_text(encoding="utf-8"))
            chosen = fair(code, said)
            if sum(bool(ends_in(said[i])) for i in chosen) < 0.8 * len(chosen):
                continue
            raw, ours = "pieces" if "pieces" in modes else None, model["as_in_app"]
            row = {"model": model["id"], "language": code, "sentences": len(chosen)}
            for name, mode in (("raw", raw), ("ours", ours)):
                if mode in modes:
                    row[name] = measure([said[i] for i in chosen], [modes[mode][i] for i in chosen])
            rows.append(row)
    TARGET.write_text(json.dumps({"date": time.strftime("%Y-%m-%d"), "evidence": "tested", "rows": rows}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    by_model = {}
    for row in rows:
        by_model.setdefault(row["model"], []).append(row)
    for model, mine in by_model.items():
        mean = lambda way, what: round(sum(r[way][what] for r in mine if way in r) / max(1, sum(way in r for r in mine)))
        print(f"{model:22} {len(mine):2} languages | extra per 100: raw {mean('raw', 'extra'):3} ours {mean('ours', 'extra'):3} | missing: raw {mean('raw', 'missing'):3}% ours {mean('ours', 'missing'):3}%")


if __name__ == "__main__":
    main()
