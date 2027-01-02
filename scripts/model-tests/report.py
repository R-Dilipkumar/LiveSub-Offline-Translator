"""Writes the notes of every model and the general note, all from the result files.

    python scripts/model-tests/report.py

docs/research/data/models/<id>.json  ->  research/models/<id>.md   one model: what it is, its languages, its mistakes
                                     ->  research/models/README.md which model for which language
docs/research/data/*.json            ->  research/tested.md        everything that was tested, so that nothing is tested twice
The website makes its pages from the same files: python scripts/research-site/build.py
"""
import json

from common import LANGUAGES, NOTES, RESULTS, app_models, language_name
from ranking import __doc__ as ranking_rules
from ranking import EQUAL_CHRF, TOO_MANY_WRONG, before_and_after, equal_translators, not_tested_yet, our_code, results, speech_advice, speech_ranking, translation_ranking

MADE = "<!-- Made by scripts/model-tests/report.py from docs/research/data/models/. Don't edit: change the test results and run it again. -->"
MODES = {"whole": "the whole sentence at once", "pieces": "pieces of 3 to 5 seconds", "context": "pieces, with the 3 seconds before each one heard again", "live": "live, in small steps", "long": "pieces of 6 to 8 seconds, with the 2 seconds before each one heard again",
         "sentence": "pieces, each heard together with the unfinished sentence before it"}


def nothing_to_use(language):
    """Why a language has no recommendation: an unfinished test must never read like a missing model."""
    if language in not_tested_yet():
        return "not tested yet"
    return "none is good enough" if any(language in codes for codes in app_models().values()) else "no model in the app"


def data(name):
    path = RESULTS.parent / f"{name}.json"
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else {"rows": []}


def mean(values):
    values = list(values)
    return round(sum(values) / len(values), 1) if values else "–"


def other_tests(model):
    """Phone, full stops and noise: what was measured besides the clean sentences."""
    parts = []
    phone = data("tiny_phone")["rows"] if model["id"] == "tinyasr" else []
    if phone:
        parts.append(f"### On the phone, language by language\n\n{len(phone)} languages through the app's own code, two minutes each.\n\n" + table(
            ["Language", "Letters wrong", "Words wrong", "On the PC", "Lines for sentences", "Processor seconds a minute"],
            [[LANGUAGES[r["language"]], percent(r["letters"]), percent(r["words"]), percent(r["pc"]), f"{r['lines']} for {r['sentences']}", r["processor_s_per_minute"]] for r in phone]))
    stops = [r for r in data("stops")["rows"] if r["model"] == model["id"] and "raw" in r and "ours" in r]
    if stops:
        parts.append("### Full stops\n\nPer 100 sentences: marks inside a sentence, and sentences without one at the end.\n\n" + table(
            ["Language", "Too many, raw", "Too many, with our code", "Missing, raw", "Missing, with our code"],
            [[LANGUAGES[r["language"]], r["raw"]["extra"], r["ours"]["extra"], r["raw"]["missing"], r["ours"]["missing"]] for r in stops]))
    noise = [[r["noise"] + ("" if r["decibel"] is None else f" {r['decibel']} dB"), r] for r in data("noise")["rows"] if r["model"] == model["name"]]
    noise += [[r["set"] + " (real)", r] for r in data("noise_real")["rows"] if r["model"] == model["id"]]
    if noise:
        parts.append("### Noise, and the app's noise removal\n\nLetters wrong.\n\n" + table(
            ["Sound", "Language", "Off", "Normal", "Strong"], [[what, LANGUAGES[r["language"]], *(percent(r[k]) for k in ("Off", "Normal", "Strong"))] for what, r in noise]))
    return ["## Other tests", *parts] if parts else []


# What each other result file holds: (what was tested, script or note)
OTHER_TESTS = {
    "stops": ("Full stops in the right place, per model and language", "stops.py"), "noise": ("Noise removal with made-up noise (voices, hiss, music)", "noise.py"),
    "noise_real": ("Noise removal with real meetings and street noise", "noise.py, AMI and ESC-50"), "tiny_phone": ("TinyASR on the phone through the app's code", "phone/phone.py feeding"),
    "feeding": ("Omnilingual on the phone: old and new way of feeding", "phone/phone.py feeding"), "verb_cut": ("Translating sentences cut before the verb", "research/11"),
    "letters_by_language": ("Older speech test, 56 languages", "research/02, 08"), "earlier_speech": ("3 seconds of earlier speech before a piece", "research/03"),
    "whole_vs_pieces": ("Whole recordings against short pieces", "research/03"), "whole_sentences": ("Hearing the sentence again: wrong breaks, two speakers, delay", "research/03"),
    "sixteen_languages": ("Firefox against Google, everyday lines", "research/12"), "heard_lines": ("740 lines the app heard, three translators", "research/11, 12"),
    "heard_or_translated": ("How much comes from mishearing, how much from translating", "research/11"), "random_sentences": ("Random everyday sentences, 26 languages both ways", "translation.py"),
    "cross_languages": ("Speech in one language, captions in another", "translation.py"), "casual_lines": ("Casual lines into English", "research/11"), "pairs_470": ("VoxNexus against Hy-MT3, 470 pairs", "research/09"),
    "central_asia": ("Central Asian languages", "research/09"), "other_translators": ("Seven translators on the PC", "research/09"), "changing_words": ("Words that change on screen, four ways to show a translation", "research/10"),
    "phone_emulator": ("The phone against the emulator", "research/07"), "speed": ("Translators on the phone: time and memory", "research/12"), "tiny_asr": ("TinyASR: pieces, whole recordings, its live mode", "research/13"),
}


def tested_note(speech, translators):
    names = lambda codes: ", ".join(sorted(language_name(c) for c in codes))
    clean = [[f"[{m['name']}](models/{m['id']}.md)", m["tested"], len(m["languages"]), ", ".join(m["modes"]), names(m["languages"])] for m in speech.values()]
    phone = [[f"[{m['name']}](models/{m['id']}.md)", p["date"], p["device"], language_name(p["language"]), percent(p["raw"]["letters"]), percent(p["app"]["letters"])] for m in speech.values() if (p := m.get("on_phone"))]
    lines = [[f"[{m['name']}](models/{m['id']}.md)", m["tested"], names(m["languages"]), names(m.get("written_texts", {})), names(m["heard_speech"])] for m in translators.values()]
    others = [[what, found.get("date", "–"), f"`docs/research/data/{name}.json`", where] for name, (what, where) in OTHER_TESTS.items() if (found := data(name)).get("rows") or len(found) > 2]
    return "\n\n".join([
        MADE, "# Everything that was tested", "Look here before starting a test. If it is listed, use the result; test again only when the model, our code or the recordings changed.",
        "## Speech models on the same read-aloud sentences (PC)", table(["Model", "Date", "Languages", "Ways it was fed", "Which"], clean),
        "## Speech models on the phone, one minute, raw and with our code", table(["Model", "Date", "Device", "Language", "Raw", "With our code"], phone),
        "## Translators", table(["Translator", "Date", "Everyday sentences", "Written texts", "Speech the app heard"], lines),
        "## Everything else", table(["What", "Date", "Result", "How"], others),
        "## Tried and closed", "See the table \"Turned out wrong\" and \"Not worth it\" in the numbered notes, and [decisions.md](decisions.md)."]) + "\n"


def table(heads, rows):
    line = lambda cells: "| " + " | ".join(str(c).replace("|", "/").replace("\n", " ") for c in cells) + " |"
    return "\n".join([line(heads), line(["---"] * len(heads)), *map(line, rows)])


def percent(value):
    return "–" if value is None else f"{value}%"


def size(model):
    return model.get("size") or f"{model['size_mb']} MB"


def facts(model):
    rows = [["Made by", f"[{model['maker']}]({model['link']})"], ["Licence", model["licence"]], ["Download", size(model)], ["Status", model["status"]]]
    if model.get("missing"):
        rows.append(["Before the app can use it", model["missing"]])
    if model["kind"] == "speech":
        rows.append(["Punctuation", "yes" if model["punctuation"] else "no"])
        rows.append(["Scores below are for", MODES[model["as_in_app"]] + ", the closest to what the app does"])
    if model.get("speed"):
        speed = model["speed"]
        rows.append(["Speed on the PC", f"1 second of speech takes {speed['raw']} s raw and {speed['with_our_code']} s with our code ({speed['where']})"])
    if model.get("on_phone"):
        p = model["on_phone"]
        show = lambda x: f"{x['letters']}% letters wrong, {x['lines']} lines, loads in {x['load_s']} s, {x['memory_mb']} MB, {x['processor_s_per_minute']} s of processor time per minute of speech"
        rows += [[f"On the phone, raw ({p['device']}, {language_name(p['language'])})", show(p["raw"])], ["On the phone, with our code", show(p["app"])]]
    if model.get("phone"):
        rows.append(["Speed on the phone (POCO X7 Pro)", f"1 second of speech takes {model['phone']} s" if model["kind"] == "speech" else model["phone"]])
    return table(["", ""], [*rows, ["Tested", model["tested"]]])


def around(model):
    rows = our_code(model["id"])
    if not rows:
        return "## What we add around this model\n\nNothing yet: the app doesn't use it. The test ran it " + (
            MODES[model["as_in_app"]] if model["kind"] == "speech" else "as it is") + "."
    parts = []
    for row in rows:
        history = "; ".join(f"{version} ({date}): {change}" for date, version, change in row["history"])
        parts.append("\n".join([
            f"### {row['name']}", "", row["what"], "", f"- **Why:** {row['why']}", f"- **Code:** {row['where']}", *([f"- **Settings:** {row['settings']}"] if row["settings"] else []),
            f"- **Measured effect:** {row['effect'] or ('see the before and after table' if row['id'] in ('sentence', 'context') else 'not measured on its own')}",
            f"- **On in this test:** {row['in_test']}", f"- **History:** {history}"]))
    return "## What we add around this model\n\n" + "\n\n".join(parts)


def before_after(model):
    rows = before_and_after(model)
    title = "## Before and after our code\n\n"
    if not rows:
        return title + "Not measured on these recordings: the test ran the model as it is."
    change = lambda a, b: "the same" if a == b else f"{abs(100 * (b - a) / a):.0f}% {'fewer' if b < a else 'more'} mistakes"
    return (title + "Letters wrong on the same recordings. Before: the raw model gets live pieces of 3 to 5 seconds. After: "
            + MODES[model["as_in_app"]] + ". The last column is the best it could do, with no hurry.\n\n"
            + table(["Language", "Before", "After", "Change", "Whole sentence at once"],
                    [[LANGUAGES[l], percent(a), percent(b), change(a, b), percent(w)] for l, a, b, w in rows]))


def place(rows, model_id):
    mine = next(r for r in rows if r["id"] == model_id)
    if len(rows) == 1:
        return "only one tested"
    if mine["place"] == 1:
        return f"best of {len(rows)}"
    return f"{mine['place']} of {len(rows)}" + (", as good as the best" if mine["equal_to_best"] else "")


def short_speech(model, ranking):
    advice = {l: speech_advice(ranking[l]) for l in model["languages"]}
    names = lambda test: ", ".join(LANGUAGES[l] for l in model["languages"] if test(l))
    mine = lambda rows: any(r["id"] == model["id"] for r in rows)
    lines = [("Recommended for", names(lambda l: advice[l]["best"] and advice[l]["best"]["id"] == model["id"])),
             ("As good as the recommended model for", names(lambda l: mine(advice[l]["equal"]))),
             ("Better than anything in the app for", names(lambda l: mine(advice[l]["better_outside"]))),
             (f"Not good enough (over {TOO_MANY_WRONG:.0f}% of letters wrong) for", names(lambda l: model["languages"][l][model["as_in_app"]]["letters"] > TOO_MANY_WRONG))]
    return "\n".join(f"- **{title}:** {text}" for title, text in lines if text) or "- Another model does better in every language it was tested in."


def speech_note(model, ranking):
    mode, rows, details, samples = model["as_in_app"], [], [], []
    for language, entry in sorted(model["languages"].items(), key=lambda x: x[1][mode]["letters"]):
        name, score = LANGUAGES[language], entry[mode]
        rows.append([name, percent(score["letters"]), percent(score["words"]), f"{score['perfect']} of {entry['sentences']}", place(ranking[language], model["id"])])
        details.append([name, percent(score["replaced"]), percent(score["missing"]), percent(score["extra"]),
                        *(percent(entry[m]["letters"]) if m in entry else "–" for m in model["modes"]), f"{entry['sentences']} / {entry['seconds']} s"])
        for example in entry["examples"]:
            samples.append(f"- **{name}, {example['which']}**\n  - said: {example['said']}\n  - heard: {example['heard'] or '(nothing)'}")
    return "\n\n".join([
        MADE, f"# {model['name']}", model["about"], facts(model), "## In short", short_speech(model, ranking),
        before_after(model), around(model), *other_tests(model),
        "## Languages", table(["Language", "Letters wrong", "Words wrong", "Sentences without a mistake", "Place"], rows),
        "## In depth", "What kind of mistakes, and how the same recordings go when they are cut differently (letters wrong).",
        table(["Language", "Wrong letter", "Missing", "Extra", *(MODES[m] for m in model["modes"]), "Recordings"], details),
        "## Examples", "\n".join(samples), sources()]) + "\n"


def translation_note(model, into, out_of):
    def standing(rows):
        mine = next((r for r in rows if r[1] == model["id"]), None)
        if not mine:
            return "–"
        return f"{mine[2]}" + (" (best)" if rows[0] == mine else " (as good as the best)" if mine in equal_translators(rows) else "")
    rows = [[language_name(l), standing(into.get(l, [])), standing(out_of.get(l, [])), entry.get("into_english_sentences", "–")] for l, entry in model["languages"].items()]
    heard = []
    for spoken, scores in model["heard_speech"].items():
        heard.append([language_name(spoken), round(sum(scores.values()) / len(scores), 1), *(f"{language_name(c)} {scores[c]}" for c in (max(scores, key=scores.get), min(scores, key=scores.get)))])
    samples = [f"- **{language_name(l)} to English, {x['which']}** ({x['score']})\n  - said: {x['said']}\n  - a person: {x['human']}\n  - the model: {x['translated']}"
               for l, entry in model["languages"].items() for x in entry.get("into_english_examples", [])]
    lines = model["lines"]
    return "\n\n".join([
        MADE, f"# {model['name']}", model["about"], facts(model),
        f"Of its lines, {lines['translated']} were translated, {lines['failed']} failed and {lines['stuck_repeating']} got stuck repeating words.",
        around(model), "## Everyday sentences", "Score (chrF, 0 to 100) against a human translation. Higher is better.", table(["Language", "Into English", "From English", "Sentences"], rows),
        *(["## Written texts", "FLEURS, up to 40 sentences each way. Longer and harder than everyday talk.",
           table(["Language", "Into English", "From English", "Sentences"], [[language_name(l), x.get("into_english", "–"), x.get("from_english", "–"), x["sentences"]] for l, x in model["written_texts"].items()])]
          if model.get("written_texts") else []),
        "## Speech heard by the app, into other languages", "The mean over all caption languages, and the best and worst one.", table(["Spoken", "Mean", "Best", "Worst"], heard),
        "## Examples", "\n".join(samples), sources()]) + "\n"


def sources():
    return ("## Recordings and how to repeat this\n\nSpeech: read-aloud sentences from FLEURS' test part (Google, CC BY 4.0), the same ones for every model, "
            "in `test-files/recordings/<Language>/read-sentences/`. Translation: Tatoeba and FLEURS sentences in `test-files/model-tests/translation/`. "
            "Commands: `scripts/model-tests/README.md`.\n\nClear read-aloud speech is easier than a film: expect more mistakes with music, noise or people talking over each other.")


def general_note(speech, ranking, into, out_of, translators):
    rows = []
    for language, found in sorted(ranking.items(), key=lambda x: LANGUAGES[x[0]]):
        advice, name = speech_advice(found), lambda r: f"[{r['name']}]({r['id']}.md) {r['letters']}%"
        rows.append([LANGUAGES[language], f"**{name(advice['best'])}**" if advice["best"] else nothing_to_use(language),
                     name(advice["best_live"]) if advice["best_live"] else "–",
                     ", ".join(map(name, advice["equal"])) or "–", ", ".join(map(name, advice["better_outside"])) or "–"])
    full = [[LANGUAGES[l], ", ".join(f"{r['name']} {r['letters']}%" for r in found)] for l, found in sorted(ranking.items(), key=lambda x: LANGUAGES[x[0]])]
    best = lambda found: " / ".join(f"[{n}]({i}.md) {s}" for n, i, s in equal_translators(found)) if found else "–"
    translation = [[language_name(l), best(into.get(l)), best(out_of.get(l))] for l in sorted({*into, *out_of}, key=language_name)]
    models = [[f"[{m['name']}]({m['id']}.md)", kind, size(m), len(m["languages"]), m["status"]] for kind, group in (("speech", speech), ("translation", translators)) for m in group.values()]
    return "\n\n".join([
        MADE, "# Which model for which language",
        "Put together from the result file of every model, so it changes when a model is added or tested again. Each model has its own note, linked below.",
        "## Speech: the recommendation", "Numbers are letters wrong, lower is better. \"As good\" means the difference could be luck with this many recordings.",
        table(["Language", "Use this", "For Instant (words while someone speaks)", "As good, also in the app", "Clearly better, but not in the app yet"], rows),
        "## Translation: the recommendation", f"Score (chrF, 0 to 100), higher is better. Less than {EQUAL_CHRF:.0f} points apart counts as equal, so both are named.",
        table(["Language", "Into English", "From English"], translation),
        "## Every model", table(["Model", "Kind", "Download", "Languages tested", "Status"], models),
        "## Speech: the full ranking", table(["Language", "Letters wrong, best first"], full),
        "## The rules", ranking_rules.split("The rules:")[1].strip("\n"), sources()]) + "\n"


def main():
    speech, translators = results("speech"), results("translation")
    ranking, into, out_of = speech_ranking(speech), translation_ranking(translators, "into_english"), translation_ranking(translators, "from_english")
    notes = {"README": general_note(speech, ranking, into, out_of, translators)}
    notes |= {m["id"]: speech_note(m, ranking) for m in speech.values()} | {m["id"]: translation_note(m, into, out_of) for m in translators.values()}
    NOTES.mkdir(parents=True, exist_ok=True)
    for name, text in notes.items():
        (NOTES / f"{name}.md").write_text(text, encoding="utf-8", newline="\n")
    (NOTES.parent / "tested.md").write_text(tested_note(speech, translators), encoding="utf-8", newline="\n")
    print(f"{len(notes)} notes and tested.md written to {NOTES.parent}")
    for code, models in sorted(not_tested_yet().items()):
        print(f"NOT TESTED YET: {LANGUAGES[code]} with {', '.join(models)}")


if __name__ == "__main__":
    main()
