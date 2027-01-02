"""Writes the table the app uses to suggest a better model (MISTAKES in SpeechAccuracy.kt) from the test results.

    python scripts/model-tests/app_table.py APP_FOLDER
"""
import re
import sys
from pathlib import Path

from common import APP_IDS
from ranking import results

NEW_IN_APP = {"parakeet_ultra": "parakeet-ultra"}
# Omnilingual hears a sentence again in the app, which this test only has for models with punctuation: longer pieces come closest
MODE = {"omnilingual": "long"}


def table():
    speech, rows = results("speech"), {}
    for app_id, result_id in (APP_IDS | NEW_IN_APP).items():
        model = speech.get(result_id)
        for code, entry in (model["languages"] if model else {}).items():
            rows.setdefault(code, {})[app_id] = entry[MODE.get(result_id, model["as_in_app"])]["letters"]
    for family in ("kroko", "moonshine"):
        for code, entry in speech[family]["languages"].items():
            rows.setdefault(code, {})[f"{family}_{code}"] = entry[speech[family]["as_in_app"]]["letters"]
    return {code: dict(sorted(found.items(), key=lambda x: x[1])) for code, found in sorted(rows.items()) if len(found) > 1}


if __name__ == "__main__":
    path = Path(sys.argv[1]) / "app/src/main/java/com/example/asr/SpeechAccuracy.kt"
    source = path.read_bytes().decode("utf-8")
    end = "\r\n" if "\r\n" in source else "\n"
    lines = [f'    "{code}" to mapOf(' + ", ".join(f'"{m}" to {v}' for m, v in found.items()) + ")" for code, found in table().items()]
    new = re.sub(r"(= mapOf\(\r?\n).*?(\r?\n\)\r?\n)", lambda m: m[1] + f",{end}".join(lines) + m[2], source, count=1, flags=re.S)
    path.write_bytes(new.encode("utf-8"))
    print(len(lines), "languages written to", path.name)
