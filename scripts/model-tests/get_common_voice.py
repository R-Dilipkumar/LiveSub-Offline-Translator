"""Test recordings for the languages that FLEURS doesn't have: 25 sentences from Common Voice 17 (CC0), each read by another volunteer.

    python scripts/model-tests/get_common_voice.py            needs ffmpeg
"""
import csv
import io
import json
import re
import subprocess
import tarfile
import urllib.request

from common import LANGUAGES, RECORDINGS

SOURCE = "https://huggingface.co/datasets/fsicoli/common_voice_17_0/resolve/main"
WANTED = 25


def fetch(language):
    folder = RECORDINGS / LANGUAGES[language] / "read-sentences"
    folder.mkdir(parents=True, exist_ok=True)
    table = urllib.request.urlopen(f"{SOURCE}/transcript/{language}/test.tsv", timeout=90).read().decode("utf-8")
    rows = {r["path"]: r for r in csv.DictReader(io.StringIO(table), delimiter="\t", quoting=csv.QUOTE_NONE)}
    said, people = [], set()
    with urllib.request.urlopen(f"{SOURCE}/audio/{language}/test/{language}_test_0.tar", timeout=90) as stream, tarfile.open(fileobj=stream, mode="r|") as archive:
        for member in archive:
            row = rows.get(member.name.rsplit("/", 1)[-1])
            if not member.isfile() or not row or row["client_id"] in people or len(row["sentence"].split()) < 6 or re.search(r"\d", row["sentence"]):
                continue
            people.add(row["client_id"])
            target = folder / f"{len(said):02d}.wav"
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", "-", "-af", "loudnorm=I=-20", "-ar", "16000", "-ac", "1", target], input=archive.extractfile(member).read(), check=True)
            said.append(row["sentence"].strip())
            if len(said) == WANTED:
                break
    (folder / "texts.json").write_text(json.dumps(said, ensure_ascii=False), encoding="utf-8")
    return f"{LANGUAGES[language]}: {len(said)} sentences by {len(people)} people"


if __name__ == "__main__":
    for code in ("sq", "eo"):
        print(fetch(code), flush=True)
