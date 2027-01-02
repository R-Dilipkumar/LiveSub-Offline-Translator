"""Shared by the model tests: folders, language names, and how mistakes are counted."""
import os
import re
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
# The app whose lists are read; another copy of it while a version is being prepared
APP = Path(os.environ.get("LIVESUB_APP", ROOT))
# Recordings, models and everything that was heard stay on this PC; only the results are published
WORK = ROOT / "test-files" / "model-tests"
RECORDINGS = ROOT / "test-files" / "recordings"
RESULTS = ROOT / "docs" / "research" / "data" / "models"
# What the app's own code does around the models, written by hand
AROUND = ROOT / "docs" / "research" / "data" / "around_models.json"
NOTES = ROOT / "research" / "models"

LANGUAGES = {
    "ar": "Arabic", "bg": "Bulgarian", "bn": "Bengali", "cs": "Czech", "da": "Danish", "de": "German", "el": "Greek", "en": "English",
    "es": "Spanish", "fa": "Persian", "fi": "Finnish", "fr": "French", "gu": "Gujarati", "he": "Hebrew", "hi": "Hindi", "hr": "Croatian",
    "hu": "Hungarian", "id": "Indonesian", "it": "Italian", "ja": "Japanese", "kn": "Kannada", "ko": "Korean", "ml": "Malayalam",
    "mr": "Marathi", "nl": "Dutch", "no": "Norwegian", "pl": "Polish", "pt": "Portuguese", "ro": "Romanian", "ru": "Russian", "sr": "Serbian",
    "sv": "Swedish", "ta": "Tamil", "te": "Telugu", "th": "Thai", "tr": "Turkish", "uk": "Ukrainian", "ur": "Urdu", "vi": "Vietnamese", "zh": "Chinese",
    "af": "Afrikaans", "az": "Azerbaijani", "be": "Belarusian", "ca": "Catalan", "cy": "Welsh", "et": "Estonian", "gl": "Galician", "is": "Icelandic", "ka": "Georgian",
    "lt": "Lithuanian", "lv": "Latvian", "mk": "Macedonian", "ms": "Malay", "mt": "Maltese", "my": "Burmese", "sk": "Slovak", "sl": "Slovenian", "sw": "Swahili", "tl": "Filipino",
    "bs": "Bosnian", "km": "Khmer", "sq": "Albanian", "eo": "Esperanto",
}
# The app offers these too, but there are no recordings of them
NO_RECORDINGS = {}
# Not in FLEURS: these recordings are from Common Voice, read by many people with their own microphones
COMMON_VOICE = {"sq", "eo"}
# Only as subtitles
MORE_NAMES = {"eu": "Basque", "ga": "Irish", "ht": "Haitian Creole", "ug": "Uyghur", "ur": "Urdu", "zh-Hant": "Chinese (Traditional)"}


# Written without spaces between words, so "words wrong" means nothing there
NO_SPACES = {"ja", "km", "my", "th", "zh"}


# Result id of each model in the app's own list; the app has one entry per language for some
APP_IDS = {
    "sensevoice": "sensevoice", "parakeet_v3": "parakeet-v3", "parakeet_ultra": "parakeet-ultra", "gigaam_ru": "gigaam", "omnilingual": "omnilingual", "whisper_base": "whisper-base", "whisper_small": "whisper-small",
    "zipformer_multilingual_universal": "multilingual-zipformer", "xasr_zh_en": "x-asr", "vosk_ru": "vosk-russian", "zipformer_bn": "vosk-bengali",
}


def tiny_asr_packs(app=APP):
    """{language: app id of the TinyASR pack that hears it}, from the app's own TinyAsrModels.kt."""
    source = (Path(app) / "app/src/main/java/com/example/asr/TinyAsrModels.kt").read_text(encoding="utf-8")
    return {code: "tinyasr_" + file.replace("-", "_") for file, codes in re.findall(r'tinyAsr\("([\w-]+)", "[^"]*", listOf\((.*?)\)', source) for code in re.findall(r'"(\w+)"', codes)}


def app_models():
    """{result id: languages} as the app offers them, read from its own ModelCatalog.kt."""
    source = (APP / "app/src/main/java/com/example/asr/ModelCatalog.kt").read_text(encoding="utf-8")
    offered = {"tinyasr": set(tiny_asr_packs())}
    european = set(re.findall(r'"(\w+)"', re.search(r"private fun parakeet\(.*?spokenCodes = listOf\((.*?)\)", source, re.S)[1]))
    for entry in re.split(r"\n        (?=AsrModelConfig\(|kroko\(|moonshine\(|parakeet\()", source[source.index("val models: List"):source.index("fun modelsFor")])[1:]:
        if "isRetired = true" in entry:
            continue
        one_language = re.match(r'(kroko|moonshine)\("(\w+)"', entry)
        if entry.startswith("parakeet("):
            offered[APP_IDS[re.search(r'"(\w+)"', entry)[1]]] = european
        elif one_language:
            offered.setdefault(one_language[1], set()).add(one_language[2])
        else:
            app_id = re.search(r'id = "(\w+)"', entry)[1]
            codes = re.search(r"spokenCodes = listOf\((.*?)\)", entry, re.S)[1]
            offered[APP_IDS[app_id]] = set(re.findall(r'"(\w+)"', codes))
    return offered


# Google ML Kit 17.0.3, TranslateLanguage.getAllLanguages()
ML_KIT = set("""af ar be bg bn ca cs cy da de el en eo es et fa fi fr ga gl gu he hi hr ht hu id is it ja ka kn ko lt lv mk mr ms mt nl no pl pt ro ru sk sl sq sv sw
                ta te th tl tr uk ur vi zh""".split())


def app_translators():
    """{translator id: {language: "both", "into" or "from" English}}, read from the app's own lists."""
    main = APP / "app/src/main"
    codes = re.search(r"languageCodes = setOf\((.*?)\)", (main / "java/com/example/translate/VoxNexusModel.kt").read_text(encoding="utf-8"), re.S)[1]
    firefox = {}
    for line in (main / "assets/firefox-models.tsv").read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#"):
            source, target = line.split("\t")[0].split("-")
            code = (source if target == "en" else target).replace("zh_hant", "zh-Hant")
            # Croatian, Bosnian and Serbian share one model into English
            for c in ("hr", "bs", "sr") if code == "hbs" else (code,):
                firefox.setdefault(c, set()).add("into" if target == "en" else "from")
    return {"voxnexus": dict.fromkeys(re.findall(r'"([\w-]+)"', codes), "both"),
            "firefox": {c: "both" if len(d) == 2 else next(iter(d)) for c, d in firefox.items()} | {"en": "both"}, "google-mlkit": dict.fromkeys(ML_KIT, "both")}


def language_name(code):
    return LANGUAGES.get(code) or NO_RECORDINGS.get(code) or MORE_NAMES.get(code, code)


# The speaker says the sentence twice: every model hears it twice, and that is right
SAID_TWICE = {"ta": {2}, "te": {12}}


# Serbian is compared in one alphabet, see one_alphabet
OWN_SCRIPT = set("ar be bg bn el fa gu he hi ja ka km kn ko mk ml mr my ru ta te th uk ur zh".split())


def fair(language, said):
    """Numbers of the sentences that can be scored. Left out is what can be written in two right ways: "2011" or "two thousand eleven", and
    a foreign name in Latin letters or in the language's own."""
    two_ways = re.compile(r"\d|[A-Za-z]{2,}" if language in OWN_SCRIPT else r"\d")
    return [i for i, text in enumerate(said) if not two_ways.search(text) and i not in SAID_TWICE.get(language, ())]


SERBIAN = dict(zip("абвгдђежзијклљмнњопрстћуфхцчџш", "a b v g d đ e ž z i j k l lj m n nj o p r s t ć u f h c č dž š".split()))


def one_alphabet(text, language):
    """Serbian has two alphabets, and a text in the other one is not wrong."""
    return "".join(SERBIAN.get(c, c) for c in text.lower()) if language == "sr" else text


def plain(text):
    return unicodedata.normalize("NFKC", text.lower()).replace("\u200c", "").replace("\u200d", "")


def letters(text):
    return [c for c in plain(text) if unicodedata.category(c)[0] in "LMN"]


def words(text):
    return re.sub(r"\s+", " ", "".join(c if unicodedata.category(c)[0] in "LMN" else " " for c in plain(text))).split()


def mistakes(said, heard):
    """Fewest changes that turn [heard] into [said], split into (replaced, missing, extra)."""
    above = [(j, 0, 0, j) for j in range(len(heard) + 1)]
    for i, a in enumerate(said, 1):
        row = [(i, 0, i, 0)]
        for j, b in enumerate(heard, 1):
            if a == b:
                row.append(above[j - 1])
                continue
            other, missing, extra = above[j - 1], above[j], row[j - 1]
            best = min(other[0], missing[0], extra[0])
            if best == other[0]:
                row.append((best + 1, other[1] + 1, other[2], other[3]))
            elif best == missing[0]:
                row.append((best + 1, missing[1], missing[2] + 1, missing[3]))
            else:
                row.append((best + 1, extra[1], extra[2], extra[3] + 1))
        above = row
    return above[-1][1:]


def count(pairs, language):
    """Percentages over all (said, heard) pairs of one test, and the wrong letters of every sentence."""
    pairs = [(one_alphabet(said, language), one_alphabet(heard, language)) for said, heard in pairs]
    by_sentence = [mistakes(letters(said), letters(heard)) for said, heard in pairs]
    total = sum(len(letters(said)) for said, _ in pairs)
    percent = lambda n: round(100 * n / total, 1)
    replaced, missing, extra = (sum(s[k] for s in by_sentence) for k in range(3))
    result = {"letters": percent(replaced + missing + extra), "replaced": percent(replaced), "missing": percent(missing), "extra": percent(extra),
              "words": None, "perfect": sum(not any(s) for s in by_sentence), "wrong_by_sentence": [sum(s) for s in by_sentence]}
    if language not in NO_SPACES:
        wrong = sum(sum(mistakes(words(said), words(heard))) for said, heard in pairs)
        result["words"] = round(100 * wrong / sum(len(words(said)) for said, _ in pairs), 1)
    return result
