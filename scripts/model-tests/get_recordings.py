"""Fetches the fixed test recordings: the first sentences of FLEURS' test part (CC BY 4.0), 16 kHz, one folder per language.

    python scripts/model-tests/get_recordings.py            every language that is missing
    python scripts/model-tests/get_recordings.py hi ta      only these

Needs ffmpeg. The same recordings every time, so results stay comparable.
"""
import csv
import io
import json
import subprocess
import sys
import tarfile
import urllib.request
from concurrent.futures import ThreadPoolExecutor

from common import LANGUAGES, RECORDINGS

SOURCE = "https://huggingface.co/datasets/google/fleurs/resolve/main/data"
FOLDERS = {
    "ar": "ar_eg", "bg": "bg_bg", "bn": "bn_in", "cs": "cs_cz", "da": "da_dk", "de": "de_de", "el": "el_gr", "en": "en_us", "es": "es_419", "fa": "fa_ir",
    "fi": "fi_fi", "fr": "fr_fr", "gu": "gu_in", "he": "he_il", "hi": "hi_in", "hr": "hr_hr", "hu": "hu_hu", "id": "id_id", "it": "it_it", "ja": "ja_jp",
    "kn": "kn_in", "ko": "ko_kr", "ml": "ml_in", "mr": "mr_in", "nl": "nl_nl", "no": "nb_no", "pl": "pl_pl", "pt": "pt_br", "ro": "ro_ro", "ru": "ru_ru",
    "sr": "sr_rs", "sv": "sv_se", "ta": "ta_in", "te": "te_in", "th": "th_th", "tr": "tr_tr", "uk": "uk_ua", "ur": "ur_pk", "vi": "vi_vn", "zh": "cmn_hans_cn",
    "af": "af_za", "az": "az_az", "be": "be_by", "ca": "ca_es", "cy": "cy_gb", "et": "et_ee", "gl": "gl_es", "is": "is_is", "ka": "ka_ge", "lt": "lt_lt", "lv": "lv_lv",
    "mk": "mk_mk", "ms": "ms_my", "mt": "mt_mt", "my": "my_mm", "sk": "sk_sk", "sl": "sl_si", "sw": "sw_ke", "tl": "fil_ph",
    "bs": "bs_ba", "km": "km_kh",
}
# More where the speech models are weakest
SENTENCES = {"hi": 30, "ta": 30, "te": 30, "ml": 30}


def fetch(language):
    folder = RECORDINGS / LANGUAGES[language] / "read-sentences"
    wanted = SENTENCES.get(language, 20)
    texts = folder / "texts.json"
    if texts.exists() and len(json.loads(texts.read_text(encoding="utf-8"))) >= wanted:
        return f"{LANGUAGES[language]}: here"
    folder.mkdir(parents=True, exist_ok=True)
    table = urllib.request.urlopen(f"{SOURCE}/{FOLDERS[language]}/test.tsv", timeout=90).read().decode("utf-8")
    rows = {r[1]: r for r in csv.reader(io.StringIO(table), delimiter="\t", quoting=csv.QUOTE_NONE)}
    said, seen = [], set()
    with urllib.request.urlopen(f"{SOURCE}/{FOLDERS[language]}/audio/test.tar.gz", timeout=90) as stream, tarfile.open(fileobj=stream, mode="r|gz") as archive:
        for member in archive:
            name = member.name.rsplit("/", 1)[-1]
            # Several people read the same sentence
            if not member.isfile() or name not in rows or rows[name][0] in seen:
                continue
            seen.add(rows[name][0])
            raw = folder / "raw.wav"
            raw.write_bytes(archive.extractfile(member).read())
            target = folder / f"{len(said):02d}.wav"
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", raw, "-af", "loudnorm=I=-20", "-ar", "16000", "-ac", "1", target], check=True)
            raw.unlink()
            said.append(rows[name][2])
            if len(said) == wanted:
                break
    texts.write_text(json.dumps(said, ensure_ascii=False), encoding="utf-8")
    return f"{LANGUAGES[language]}: {len(said)} sentences"


if __name__ == "__main__":
    with ThreadPoolExecutor(5) as pool:
        for line in pool.map(fetch, sys.argv[1:] or FOLDERS):
            print(line, flush=True)
