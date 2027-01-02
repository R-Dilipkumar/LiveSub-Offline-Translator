"""Adds everyday sentences with a human translation (Tatoeba, CC BY 2.0 FR) for languages that have none, 25 each, in both directions.

    python scripts/model-tests/get_sentences.py

They go to the end of test-files/model-tests/translation/random-jobs.json; what is there stays, so old answers still fit.
"""
import json
import random
import urllib.request
from concurrent.futures import ThreadPoolExecutor

from common import WORK

TARGET = WORK / "translation" / "random-jobs.json"
NEW = dict(af="afr", az="aze", be="bel", bg="bul", bn="ben", bs="bos", ca="cat", cs="ces", cy="cym", eo="epo", et="est", eu="eus", fa="pes", ga="gle", gl="glg", hr="hrv", ht="hat", id="ind",
           it="ita", ka="kat", km="khm", lt="lit", lv="lvs", mk="mkd", mr="mar", ms="zsm", mt="mlt", my="mya", nl="nld", pl="pol", pt="por", sk="slk", sl="slv", sw="swh", tl="tgl", tr="tur",
           uk="ukr", ur="urd", vi="vie", **{"is": "isl", "zh-Hant": "cmn"})
WANTED = 25


def sentences(language):
    found = {}
    for _ in range(8):
        url = f"https://api.tatoeba.org/unstable/sentences?lang={NEW[language]}&trans:lang=eng&trans:is_direct=yes&limit=40&sort=random"
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "translation-test/1.0"})
            rows = json.loads(urllib.request.urlopen(request, timeout=60).read())["data"]
        except OSError as error:
            print(language, error)
            continue
        for row in rows:
            english = [t["text"] for t in row.get("translations") or [] if isinstance(t, dict) and t.get("lang") == "eng"]
            if english and 12 <= len(english[0]) <= 120 and (language != "zh-Hant" or row.get("script") == "Hant"):
                found[row["id"]] = (row["text"], english[0])
        if len(found) >= WANTED:
            break
    return language, random.sample(list(found.values()), min(WANTED, len(found)))


if __name__ == "__main__":
    jobs = json.loads(TARGET.read_text(encoding="utf-8"))
    have = {j["from"] for j in jobs} | {j["to"] for j in jobs}
    with ThreadPoolExecutor(4) as pool:
        new = dict(pool.map(sentences, [l for l in NEW if l not in have]))
    print({language: len(rows) for language, rows in new.items()})
    jobs += [job for language, rows in new.items() for text, english in rows
             for job in ({"from": language, "to": "en", "text": text, "ref": english}, {"from": "en", "to": language, "text": english, "ref": text})]
    TARGET.write_text(json.dumps(jobs, ensure_ascii=False), encoding="utf-8")
    print(len(jobs), "jobs")
