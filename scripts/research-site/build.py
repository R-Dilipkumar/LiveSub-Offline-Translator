"""Builds the research site: pages/*.html here + docs/research/data/*.json -> docs/research/*.html. Needs only Python 3.

    python scripts/research-site/build.py
    python scripts/research-site/build.py --data OTHER_FOLDER --out OTHER_FOLDER     to try new data without touching docs/
"""
import html
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from language_pages import LanguagePages  # noqa: E402
from model_pages import not_tested_yet  # noqa: E402
from pictures import Pictures  # noqa: E402

SITE = HERE.parent.parent / "docs" / "research"
PAGES = [
    ("index", "Overview", "How well a phone hears your language"),
    ("models", "Which model", "Which model for which language"),
    ("speech", "Hearing", "How a phone hears"),
    ("translation", "Translating", "How it translates"),
    ("reading", "Reading", "Easy to read"),
    ("new-models", "New models", "New models and mistakes"),
    ("recordings", "Listen", "Listen for yourself"),
    ("method", "How I measure", "How I measure"),
]
EVIDENCE = {"tested": "Tested by me", "claimed": "Claimed by the makers", "untested": "Not tested"}
DATA = {}
e = html.escape


def evidence(kind):
    return f'<span class="ev {kind}">{EVIDENCE[kind]}</span>'


def number(value, unit="", digits=1):
    if value is None:
        return '<span class="none">none</span>'
    return f"{value:.{digits}f}{unit}" if isinstance(value, float) else f"{value}{unit}"


def bar(value, top, best=False, unit="", digits=1):
    """A number with its bar under it: the number is the information, the bar only helps the eye."""
    if value is None:
        return number(value)
    shown = f"<b>{number(value, unit, digits)}</b>" if best else number(value, unit, digits)
    return f'{shown}<span class="bar{" best" if best else ""}" aria-hidden="true"><i style="width:{min(100, 100 * value / top):.1f}%"></i></span>'


def table(caption, heads, rows, numeric=(), cls=""):
    """heads: column titles. rows: ready HTML cells, the first one names the row."""
    side = lambda i: ' class="n"' if i in numeric else ""
    label = next((evidence(k) for k in EVIDENCE if evidence(k) in caption), "")
    caption = " ".join(f"{caption.replace(label, '') if label else caption} {label}".split())
    head = "".join(f'<th scope="col"{side(i)}>{h}</th>' for i, h in enumerate(heads))
    body = "\n".join("<tr>" + "".join(f'<th scope="row">{c}</th>' if i == 0 else f"<td{side(i)}>{c}</td>" for i, c in enumerate(r)) + "</tr>" for r in rows)
    name = e(re.sub(r"<[^>]+>", "", caption).split(". ")[0], quote=True)
    return (f'<div class="scroll" role="region" tabindex="0" aria-label="{name}"><table class="{cls}"><caption>{caption}</caption>\n'
            f"<thead><tr>{head}</tr></thead>\n<tbody>\n{body}\n</tbody></table></div>")


def scores_table(caption, first, translators, rows, top=100.0):
    """rows: (name cells, scores). The highest score of a row is bold."""
    out = []
    for names, values in rows:
        known = [v for v in values if v is not None]
        best = max(known) if len(known) > 1 else None
        out.append([*names, *(bar(v, top, v is not None and v == best) for v in values)])
    k = len(first)
    return table(caption, [*first, *translators], out, range(k, k + len(translators)), "scores")


def more(title, content):
    return f"<details><summary>{title}</summary>\n{content}\n</details>"


def running(text, waiting=()):
    names = f' Still to come: {e(", ".join(waiting))}.' if waiting else ""
    return f'<p class="running"><strong>Running, results follow.</strong> {text}{names}</p>'


# ---- Overview

def lines(s):
    shown = "".join(f"<div><dt>{n}</dt><dd>{e(t)}</dd></div>" for n, t in s["translations"].items())
    return (f'<div><dt>Said</dt><dd lang="{s["code"]}">{e(s["said"])}</dd></div>'
            f'<div><dt>Heard</dt><dd lang="{s["code"]}">{e(s["heard"])}</dd></div>{shown}'
            f'<div><dt>A person wrote</dt><dd>{e(s["human"])}</dd></div>')


def player(s):
    return f'<audio controls preload="none" src="audio/{s["id"]}.mp3" aria-label="{s["language"]} recording, {s["seconds"]} seconds"></audio>'


def hero_sample():
    s = next(x for x in DATA["samples"]["samples"] if x["id"] == "ja-village")
    return f'<figure class="caption-box"><dl>{lines(s)}</dl>{player(s)}<figcaption>{e(s["note"])} Recording: FLEURS, CC BY 4.0.</figcaption></figure>'


# ---- Speech

def speech_models():
    rows = [[e(m["name"]), e(m["languages"]), f'{m["size_mb"]} MB'.replace(" each MB", " MB each") if m["size_mb"] else "not noted", m["how"].capitalize(),
             {"yes": "yes", "no": "no", None: "not noted"}[m["punctuation"]], e(m["licence"]),
             f'<span class="verdict {m["verdict"]}">{m["verdict"].capitalize()}</span> {e(m["why"])}'] for m in DATA["speech_models"]["rows"]]
    return table(f'The speech models I tried until December 2026. {evidence("tested")} Sizes are downloads.',
                 ["Model", "Languages in the app", "Size", "How it works", "Punctuation", "Licence", "Verdict and why"], rows, cls="wide")


def letters_by_language():
    d = DATA["letters_by_language"]
    rows = []
    for language, best in d["rows"]:
        other = ", ".join(f"{e(m)} {v}" for m, v in best[1:])
        rows.append([language, e(best[0][0]), bar(best[0][1], 25, unit="%"), other or "no other one good enough"])
    find = '<p class="find" hidden><label>Find a language <input type="search" data-filter="letters"></label> <span role="status"></span></p>'
    main = table(f'Letters wrong per language, best model first. {evidence("tested")} 10 recordings per language. Lower is better.',
                 ["Language", "Best model", "Letters wrong", "Next best, in %"], rows, [2], "letters")
    l = d["later"]
    later = table(f'Six more languages with Omnilingual, {l["clips"]} recordings each. {evidence("tested")}', ["Language", "Letters wrong", "In the app?"],
                  [[n, bar(v, 40, unit="%"), "yes" if v <= l["limit"] else "no, over the limit"] for n, v in l["rows"]], [1])
    return f'{find}<div id="letters">{main}</div>\n{later}'


def whole_vs_pieces():
    return table(f'The same 15 recordings per language, heard whole and in short pieces. {evidence("tested")} Letters wrong.', ["Model and language", "Whole", "Short pieces"],
                 [[f"{m}, {l}", bar(a, 45, unit="%"), bar(b, 45, unit="%")] for m, l, a, b in DATA["whole_vs_pieces"]["rows"]], [1, 2])


def earlier_speech():
    d = DATA["earlier_speech"]
    make = lambda name, rows: table(f'{name}: letters wrong without and with 3 seconds of earlier speech. {evidence("tested")} The better number is bold.', ["Language", "Without", "With"],
                                    [[l, bar(a, 35, a < b, "%"), bar(b, 35, b < a, "%")] for l, a, b in rows], [1, 2])
    better = sum(b < a for _, a, b in d["parakeet"])
    picked = [r for r in d["omnilingual"] if r[0] in ("Kannada", "Belarusian", "Lithuanian", "Persian", "German", "Korean", "French")]
    return (make("Omnilingual, 7 of 47 languages", picked) + more(f'All 47 languages with Omnilingual', make("Omnilingual", d["omnilingual"]))
            + more(f'Parakeet: better in {better} of {len(d["parakeet"])} languages', make("Parakeet", d["parakeet"])))


def whole_sentences():
    rows = DATA["whole_sentences"]["rows"]

    def make(picked, caption):
        out = []
        for r in picked:
            (s0, s1), (l0, l1), (g0, g1), (d0, d1) = r["split"], r["letters"], r["two_people"], r["delay"]
            out.append([f'{r["language"]}, {r["kind"]}<small>{r["model"]}, {r["sentences"]} sentences</small>', bar(s0, 225), bar(s1, 225, True), bar(l0, 16, unit="%"), bar(l1, 16, True, "%"),
                        f"{g0} to {g1}" if r["kind"] == "conversation" else "one speaker", f"{d1 - d0:+.1f} s"])
        return table(caption, ["Recordings", "Wrong breaks before", "Wrong breaks after", "Letters wrong before", "Letters wrong after", "Two people in one line", "Finished line comes"], out, range(1, 7))
    new, known = ([r for r in rows if r["set"] == s] for s in ("new", "known"))
    return (make(new, f'New recordings, not used while building. {evidence("tested")} Breaks and glued lines are counted per 100 sentences.')
            + more("The recordings I used while building", make(known, f'Recordings used while building. {evidence("tested")} Counted per 100 sentences.')))


# ---- Translation

def translators():
    return table("The three translators in LiveSub.", ["Translator", "Languages", "Download", "Licence", "What it does in the app"],
                 [[f'<a href="{t["link"]}">{e(t["name"])}</a>', *(e(t[k]) for k in ("languages", "size", "licence", "role"))] for t in DATA["translators"]["rows"]], cls="wide")


def heard_or_translated():
    d = DATA["heard_or_translated"]
    rows = [[l, bar(a, 100, a > b), bar(b, 100, b > a)] for l, a, b in d["rows"]] + [["Mean", bar(d["means"][0], 100, True), bar(d["means"][1], 100)]]
    return table(f'Google ML Kit into English, {d["sentences"]} sentences per language. {evidence("tested")} Score 0 to 100, higher is better.', ["Spoken", "Correct text", "Text the app heard"], rows, [1, 2], "scores")


def sixteen_languages():
    d = DATA["sixteen_languages"]

    def make(key, caption):
        rows = []
        for r in d[key]:
            lo, hi = r["range"]
            rows.append([r["language"], bar(r["google"], 100, r["google"] > r["firefox"]), bar(r["firefox"], 100, r["firefox"] > r["google"]),
                         f'{r["difference"]:+.1f}<small>{lo:+.1f} to {hi:+.1f}</small>', r["clear"] or "not clear"])
        g, f = d["means"][key]
        rows.append(["Mean", bar(g, 100), bar(f, 100, True), f"{f - g:+.1f}", ""])
        return table(caption, ["Language", "Google ML Kit", "Firefox", "Difference and range", "Clearly higher"], rows, [1, 2, 3], "scores")
    return (make("into", f'Into English, {d["lines"]} everyday lines per language. {evidence("tested")} Score 0 to 100.')
            + make("from", f'From English, the same {d["lines"]} lines. {evidence("tested")} Score 0 to 100.'))


def heard_lines():
    d = DATA["heard_lines"]
    rows = [([f'{r["from"]} to {r["to"]}, {r["kind"]}<small>{r["lines"]} lines from {r["recordings"]} recording{"s" if r["recordings"] > 1 else ""}</small>'], r["scores"]) for r in d["rows"]]
    return scores_table(f'{d["lines"]} lines as the app heard them. {evidence("tested")} Score 0 to 100, the highest in each row is bold.', ["Speech"], d["translators"], rows)


def example_lines():
    out = []
    for r in DATA["example_lines"]["rows"]:
        shown = "".join(f"<div><dt>{n}</dt><dd>{e(r[n])}</dd></div>" for n in ("VoxNexus", "Firefox", "Google"))
        out.append(f'<li><dl class="lines"><div><dt>Heard, {r["language"]}</dt><dd lang="{r["code"]}">{e(r["heard"])}</dd></div>{shown}'
                   f'<div><dt>A person wrote</dt><dd>{e(r["human"])}</dd></div></dl><p>{e(r["note"])}</p></li>')
    return '<ul class="examples">\n' + "\n".join(out) + "\n</ul>"


def feeding():
    d = DATA["feeding"]
    return table(f'Omnilingual on the phone, through the app\'s own code. {evidence("tested")} Two minutes of speech per language.',
                 ["Spoken", "Sentences", "Letters wrong before", "Letters wrong after", "Words wrong before", "Words wrong after", "Processor time per minute, before", "After"],
                 [[l, n, bar(a, 25, unit="%"), bar(b, 25, True, "%"), f"{c}%", f"{w}%", f"{p} s", f"{q} s"] for l, n, a, b, c, w, p, q in d["rows"]], range(1, 8), "scores")


def noise():
    rows, names = DATA["noise"]["rows"], {"clean": "no noise", "voices": "other people talking", "hiss": "hiss, like a fan", "music": "computer-made music"}
    from model_pages import language
    out = []
    for r in rows:
        best = min(r[k] for k in ("Off", "Normal", "Strong"))
        out.append([f"{e(r['model'])}, {language(r['language'])}", names[r["noise"]] + ("" if r["decibel"] is None else ", clearly behind the speaker" if r["decibel"] == 10 else ", nearly as loud"),
                    *(bar(r[k], 40, r[k] == best, "%") for k in ("Off", "Normal", "Strong"))])
    mean = {k: round(sum(r[k] for r in rows if r["decibel"]) / max(1, sum(1 for r in rows if r["decibel"])), 1) for k in ("Off", "Normal", "Strong")}
    short = f"<p>Over all {sum(1 for r in rows if r['decibel'])} noisy tests the mean was {mean['Off']}% of letters wrong with noise removal off, {mean['Normal']}% with Normal and {mean['Strong']}% with Strong.</p>"
    return short + more("Every test", table(f'Letters wrong with the app\'s three settings. {evidence("tested")} 12 sentences each, on a PC.', ["Model", "Noise", "Off", "Normal", "Strong"], out, [2, 3, 4], "scores"))


def noise_real():
    from model_pages import language
    names = {"meetings": "Meetings, one far-away microphone", "street 10 dB": "Street and household noise, clearly behind", "street 3 dB": "Street and household noise, nearly as loud"}
    rows = []
    for r in sorted(DATA["noise_real"]["rows"], key=lambda r: (list(names).index(r["set"]), r["model"], r["language"])):
        best = min(r[k] for k in ("Off", "Normal", "Strong"))
        rows.append([f"{names[r['set']]}<small>{e(r['name'])}, {language(r['language'])}, {r['sentences']} sentences</small>", *(bar(r[k], 20, r[k] == best, "%") for k in ("Off", "Normal", "Strong"))])
    return table(f'Real noise: letters wrong with the app\'s three settings. {evidence("tested")} On a PC.', ["Sound", "Off", "Normal", "Strong"], rows, [1, 2, 3], "scores")


def stops():
    from model_pages import language
    groups = {}
    for r in DATA["stops"]["rows"]:
        if "raw" in r and "ours" in r and r["raw"] != r["ours"]:
            groups.setdefault(r["model"], []).append(r)
    mean = lambda rows, way, what: round(sum(r[way][what] for r in rows) / len(rows))
    from ranking import results
    names = {i: m["name"] for i, m in results("speech").items()}
    main = table(f'Full stops in the wrong place, before and after my code. {evidence("tested")} Mean of all languages, per 100 sentences.', ["Model", "Languages", "Too many, raw", "Too many, with my code", "Missing at the end, raw", "Missing, with my code"],
                 [[f'<a href="model-{m}.html">{e(names[m])}</a>', len(rows), bar(mean(rows, "raw", "extra"), 180), bar(mean(rows, "ours", "extra"), 180, True), f"{mean(rows, 'raw', 'missing')}%", f"{mean(rows, 'ours', 'missing')}%"]
                  for m, rows in sorted(groups.items(), key=lambda x: mean(x[1], "ours", "extra"))], range(1, 6), "scores")
    every = [[f"{language(r['language'])}<small>{e(names[m])}</small>", r["sentences"], r["raw"]["extra"], r["ours"]["extra"], f"{r['raw']['missing']}%", f"{r['ours']['missing']}%"] for m, rows in sorted(groups.items()) for r in rows]
    return main + more("Every model and language", table("Per 100 sentences.", ["Spoken", "Sentences", "Too many, raw", "With my code", "Missing, raw", "With my code"], every, range(1, 6)))


def tiny_phone():
    from model_pages import language
    d = DATA["tiny_phone"]
    rows = [[language(r["language"]), f"{r['sentences']}", bar(r["letters"], 25, True, "%"), "no spaces" if r["words"] is None else f"{r['words']}%", f"{r['processor_s_per_minute']} s", number(r["pc"], "%")] for r in sorted(d["rows"], key=lambda r: language(r["language"]))]
    return table(f'TinyASR on the phone, through the app\'s own code. {evidence("tested")} Two minutes of speech per language, at the speed of real speech.',
                 ["Spoken", "Sentences", "Letters wrong", "Words wrong", "Processor time per minute", "Letters wrong on the PC"], rows, range(1, 6), "scores")


def fewest_most():
    from ranking import results
    n = [x["sentences"] for m in results("speech").values() for x in m["languages"].values()]
    return f"{min(n)} to {max(n)}"


def tiny_mean(key):
    rows = [r for r in DATA["tiny_phone"]["rows"] if r["pc"] is not None]
    return f"{sum(r[key] for r in rows) / len(rows):.1f}%"


def tiny_phone_mean():
    return tiny_mean("letters")


def tiny_pc_mean():
    return tiny_mean("pc")


def tiny_phone_count():
    return str(len(DATA["tiny_phone"]["rows"]))


def hard_sound():
    from model_pages import language
    rows = [[f"{language(r['language'])}<small>{e(r['name'])}</small>", r["sentences"], *(bar(r[k], 40, False, "%") for k in ("clean", "music", "talk"))] for r in sorted(DATA["hard_sound"]["rows"], key=lambda r: language(r["language"]))]
    return table(f'Letters wrong. {evidence("tested")} On a PC.', ["Spoken, and the model", "Sentences", "Clean", "With music", "With another voice"], rows, range(1, 5), "scores")


def talk_phone():
    from model_pages import language
    from ranking import results
    names = {i: m["name"] for i, m in results("speech").items()}
    rows = [[f"{language(r['language'])}<small>{e(names[r['model']])}</small>", r["sentences"], bar(r["clean"], 70, False, "%"), bar(r["pc"], 70, False, "%"), bar(r["phone"], 70, False, "%"), f"{r['missing']}%"] for r in sorted(DATA["talk_phone"]["rows"], key=lambda r: -r["phone"])]
    return table(f'A second voice behind the speaker. {evidence("tested")} The PC heard more sentences than the phone.', ["Spoken, and the model", "Sentences on the phone", "Without it, PC", "With it, PC", "With it, phone", "Letters missing, phone"], rows, range(1, 6), "scores")


def hard_section():
    if "hard_sound" not in DATA:
        return ""
    return f"""<h2 id="films" data-toc="Music and voices">Another voice is worse than music</h2>
<p class="say">Films add music, and people talk over each other. I put both behind the same sentences, clearly quieter than the speaker, in every language. Music hardly matters. A second voice does.</p>
{BLOCKS["pic_hard"]()}
<p>In the app on my phone it was less bad on average: 12.2% in eight languages, against 26.3% in the same ones on the PC. TinyASR got much more right in Icelandic, Belarusian, Gujarati and Tamil, probably because the app hears a new piece alone when a whole sentence comes back empty.</p>
{BLOCKS["pic_talk_phone"]()}
<details class="deep"><summary>In depth: every language</summary>
<p>Each language was heard by the best model the app has for it. The music and the other voice were {DATA["hard_sound"]["decibel"]} decibels below the speaker. On the PC, TinyASR sometimes wrote nothing at all when a second voice was there: that happened in 69 of 663 sentences. Parakeet Ultra copes well. The music is by Kevin MacLeod.</p>
{hard_sound()}
<p>On the phone I tried eight languages, two minutes each. In German and Korean it did worse than the PC. Sometimes a model also writes down bits of what the second person says.</p>
{talk_phone()}
</details>"""


def louder_table():
    from model_pages import language
    from ranking import results
    names = {i: m["name"] for i, m in results("speech").items()}
    rows = [[f"{language(r['language'])}<small>{e(names[r['model']])}</small>", bar(r["before"], 20, r["before"] < r["after"], "%"), bar(r["after"], 20, r["after"] < r["before"], "%"), {"better": "the fix", "worse": "without it", None: "could be luck"}[r["clearly"]]]
            for r in sorted(DATA["louder"]["rows"], key=lambda r: (r["model"], language(r["language"])))]
    return table(f'Normal recordings with sherpa-onnx {DATA["louder"]["library"]}. {evidence("tested")} On a PC.', ["Spoken, and the model", "Letters wrong, as it is", f"{DATA['louder']['times']} times louder", "Better"], rows, [1, 2], "scores")


def louder_mean(key):
    rows = [r[key] for r in DATA["louder"]["rows"] if r["model"] == "parakeet-ultra"]
    return f"{sum(rows) / len(rows):.1f}%"


def louder_before():
    return louder_mean("before")


def louder_after():
    return louder_mean("after")


def library_table():
    from model_pages import language
    from ranking import results
    names, d = {i: m["name"] for i, m in results("speech").items()}, DATA["library"]
    rows = [[f"{language(r['language'])}<small>{e(names[r['model']])}</small>", r["sentences"], bar(r["old"], 40, r["old"] < r["new"], "%"), bar(r["new"], 40, r["new"] < r["old"], "%"), r["nothing_old"] or "none", r["nothing_new"] or "none",
             {"old": "the old one", "new": "the new one", None: "could be luck"}[r["clearly"]]] for r in d["rows"]]
    return table(f'The same model files with two versions of the library. {evidence("tested")} On a PC.', ["Spoken, and the model", "Sentences", f"Letters wrong, {d['old']}", f"Letters wrong, {d['new']}", f"Nothing written, {d['old']}", f"Nothing written, {d['new']}", "Better"], rows, range(1, 6), "scores")


def conversations():
    if "conversations" not in DATA:
        return ""
    from model_pages import language
    rows = [[f"{language(r['language'])}, {e(r['what'])}<small>{e(r['name'])}</small>", f"{r['sentences']} in {r['seconds'] // 60} min", bar(r["letters"], 45, r["best"], "%"), f"{r['missing']}%", r["lines"], f"{r['cpu']} s"] for r in DATA["conversations"]["rows"]]
    return (f"<p>{e(DATA['conversations']['summary'])}</p>" + table(f'Quick talk and street noise on the phone, through the app. {evidence("tested")}', ["Speech, and the model", "Sentences", "Letters wrong", "Letters missing", "Lines", "Processor time per minute"], rows, range(1, 6), "scores"))


def newer_tests():
    if "newer_tests" not in DATA:
        return "<p>I have only read about these. The numbers come from different tests, so don't compare one row with another. \"Words wrong\" is usually higher than \"letters wrong\".</p>"
    return f"<p>{e(DATA['newer_tests']['summary'])}</p>"


def phone_speed():
    from ranking import results
    rows = []
    for m in sorted((m for m in results("speech").values() if m.get("on_phone") and m["status"] == "in the app"), key=lambda m: m["on_phone"]["app"]["processor_s_per_minute"]):
        p = m["on_phone"]["app"]
        rows.append([f'<a href="model-{m["id"]}.html">{e(m["name"])}</a>', f"{p['processor_s_per_minute']} s", f"{m['phone']} s" if m.get("phone") else "not timed on its own", f"{p['memory_mb']} MB", f"{p['load_s']} s"])
    return table("Every model in the app, with my code, on the POCO X7 Pro.", ["Model", "Processor time for a minute of speech, all cores together", "Time for 1 second of sound", "Memory", "Loading"], rows, range(1, 5), "scores")


def verb_cut():
    d = DATA["verb_cut"]
    groups = table(f'Points lost when a sentence is cut before it is translated. {evidence("tested")} Firefox\'s models, {d["sentences"]} sentences per language.', ["Where the verb stands", "Cut in three", "Cut in half"],
                   [[g, bar(a, 10), bar(b, 10)] for g, a, b in d["groups"]], [1, 2], "scores")
    return groups + more("Every language", table("Score into English, from 0 to 100.", ["Language", "Whole", "Cut in three", "Cut in half"], [[l, bar(w, 100, True), bar(a, 100), bar(b, 100)] for l, w, a, b in d["rows"]], [1, 2, 3], "scores"))


def speed():
    return table(f'Time and memory on the phone. {evidence("tested")} 1,000 ms are 1 second.', ["Translator", "When", "Time per line", "Memory"],
                 [[e(t), e(w), e(s or "no number"), e(m or "no number")] for t, _, w, s, m in DATA["speed"]["rows"]], cls="wide")


def other_translators():
    rows = [[e(n), f"{s} MB".replace(" each MB", " MB each"), f"{t} s", f"{m:,} MB", e(l), e(li), e(v)] for n, s, t, m, l, li, v in DATA["other_translators"]["rows"]]
    return table(f'Seven models on my PC, 134 lines each. {evidence("tested")} Two processor threads, Firefox one. Other programs were running, so the times are rough.',
                 ["Model", "Size on disk", "Middle time per line", "Most memory", "Languages", "Licence", "Result"], rows, [1, 2, 3], "wide")


def casual_lines():
    d = DATA["casual_lines"]
    top = max(v for _, v in d["rows"])
    return table(f'Casual lines into English, mean of {d["languages"]} languages with {d["lines"]} lines each. {evidence("tested")}', ["Translator", "Score"], [[n, bar(v, 100, v == top)] for n, v in d["rows"]], [1], "scores")


def pairs_470():
    rows = DATA["pairs_470"]["rows"]
    total = sum(v for _, v in rows)
    return table(f'VoxNexus against Hy-MT3 in {total} language pairs, 12 sentences each. {evidence("tested")}', ["Result", "Pairs"], [[n, bar(v, total)] for n, v in rows], [1])


def central_asia():
    d = DATA["central_asia"]
    return scores_table(f'Four Central Asian languages into English, {d["lines"]} sentences each. {evidence("tested")} Score 0 to 100.', ["Language"], d["models"], [([r[0]], r[1:]) for r in d["rows"]])


def counts_table(rows):
    return table("How the lines came out.", ["Translator", "Translated", "Failed", "Skipped", "Repeated itself", "Middle time, emulator"],
                 [[r["translator"], r["translated"], r["failed"], r["skipped"], r["repeating"], f'{r["median_ms"]} ms'] for r in rows], range(1, 6))


def random_sentences():
    d = DATA["random_sentences"]
    text = "25 random everyday sentences per language, in 26 languages, in both directions."
    out = [running(text, d.get("waiting", ())) if d["status"] == "running" else ""]
    if d.get("summary"):
        out.append(f'<p>{e(d["summary"])}</p>')
    if d.get("rows"):
        have = [i for i in range(len(d["translators"])) if any(v[i] is not None for r in d["rows"] for v in (r["into"], r["from"]))]
        names = [d["translators"][i] for i in have]
        for key, title in (("into", "Into English"), ("from", "From English")):
            out.append(scores_table(f'{title}, 25 random sentences per language. {evidence("tested")} Score 0 to 100.', ["Language"], names, [([r["language"]], [r[key][i] for i in have]) for r in d["rows"]]))
        out.append(counts_table(d["counts"]))
    return "\n".join(out)


def cross_languages():
    d = DATA["cross_languages"]
    names, out = d["translators"], []
    if d["status"] == "running":
        out.append(running("12 spoken languages, each translated into the main caption languages.", d.get("waiting", ())))
    if d.get("summary"):
        out.append(f'<p>{e(d["summary"])}</p>')
    if not d["scores"]:
        return "\n".join(out)
    have = [i for i in range(len(names)) if any(v[i] is not None for row in d["scores"].values() for v in row.values())]
    wins, pairs = [0] * len(names), 0

    def best(values):
        nonlocal pairs
        known = [i for i in have if values and values[i] is not None]
        if not known:
            return '<span class="none">none</span>'
        top = max(known, key=lambda i: values[i])
        if len(known) == len(have):
            pairs += 1
            wins[top] += 1
        return f"{values[top]:.1f}<small>{names[top]}</small>"
    grid = lambda cell: [[s, *("" if s == c else cell(d["scores"][s].get(c)) for c in d["captions"])] for s in d["spoken"]]
    span = range(1, len(d["captions"]) + 1)
    if len(have) > 1:
        rows = grid(best)
        out.append("<p>" + "; ".join(f"{names[i]} scored highest in {wins[i]}" for i in have) + f" of the {pairs} pairs that all of them can do.</p>")
        out.append(table(f'The highest score for each pair, and who got it. {evidence("tested")} Compare scores only within one caption language.', ["Spoken"] + d["captions"], rows, span, "matrix"))
    for i in have:
        out.append(more(f"All scores of {names[i]}", table(f'{names[i]}: score 0 to 100. {evidence("tested")}', ["Spoken"] + d["captions"], grid(lambda v: number(v[i] if v else None)), span, "matrix")))
    if d.get("counts"):
        out.append(counts_table(d["counts"]))
    return "\n".join(out)


# ---- Recordings

def samples():
    out = []
    for s in DATA["samples"]["samples"]:
        out.append(f'<li><h3 id="{s["id"]}">{s["language"]}<small>heard by {s["model"]}</small></h3>{player(s)}<dl class="lines">{lines(s)}</dl><p>{e(s["note"])}</p></li>')
    return '<ul class="samples">\n' + "\n".join(out) + "\n</ul>"


def recordings():
    rows = [[f'<a href="{r["link"]}">{e(r["name"])}</a>', e(r["what"]), e(r["used"]), f'<a href="{r["licence_link"]}">{e(r["licence"])}</a>', e(r["here"])] for r in DATA["recordings"]["rows"]]
    return table("Every source of recordings and sentences.", ["Source", "What it is", "How I used it", "Licence", "On this site"], rows, cls="wide")


# ---- Reading

def reading():
    return table("What the default style does.", ["What", "How", "Why"], [[e(c) for c in r] for r in DATA["reading"]["rows"]], cls="wide")


def changing_words():
    d = DATA["changing_words"]
    rows = [[e(n), bar(c, 180), f"{w:.1f} s", f"{m:.1f} s", number(q)] for n, c, w, m, q in d["rows"]]
    return table(f'{d["sentences"]} long sentences in Japanese, German and Korean. {evidence("tested")} Quality is the score against a human translation.',
                 ["What is shown", "Words that changed, per 100", "Wait for the first words", "Longest wait", "Quality"], rows, [1, 2, 3, 4])


# ---- New models

def tiny_asr():
    d = DATA["tiny_asr"]
    if d["status"] == "running":
        return running("I am looking at Tiny ASR, a small speech model from Telegram.")
    cell = lambda v: number(v, "%")
    main = table(f'Tiny ASR on my recordings: letters wrong. {evidence("tested")} On a PC only.', ["Language", "Recordings", "Whole sentences", "Pieces up to 5 s", "Whole recording", "The models in the app"],
                 [[a, n, cell(s), cell(p), cell(w), e(o)] for a, n, s, p, w, o in d["rows"]], [1, 2, 3, 4])
    live = table(f'Its own live mode: letters wrong. {evidence("tested")}', ["Language", "Recordings", "Tiny ASR live", "The models in the app"], [[a, n, cell(v), e(o)] for a, n, v, o in d["live"]], [1, 2])
    return main + more("Its live mode", live)


def new_models():
    rows = [[f'<a href="{r["link"]}">{e(r["model"])}</a>', e(r["gap"]), e(r["size"]), r["live"], r["punctuation"], r["licence"], f'{evidence("claimed")} {e(r["claim"])}'] for r in DATA["new_models"]["rows"]]
    return table(f'Models I read about in January 2027. {evidence("untested")}', ["Model", "What it could help with", "Download", "Live", "Punctuation", "Licence", "Published numbers"], rows, cls="wide")


def mistakes():
    return '<dl class="mistakes">\n' + "\n".join(f"<div><dt>{e(a)}</dt><dd>{e(b)}</dd></div>" for a, b in DATA["mistakes"]["rows"]) + "\n</dl>"


# ---- Method

def phone_emulator():
    d = DATA["phone_emulator"]
    out = [running("The same lines on the phone and on the emulator.")] if d["status"] == "running" else []
    if d.get("summary"):
        out.append(f'<p>{e(d["summary"])}</p>')
    if d["rows"]:
        rows = [[e(r["what"]), e(f'{r["emulator"]} {r["unit"]}'), e(f'{r["phone"]} {r["unit"]}'), e(r.get("note", ""))] for r in d["rows"]]
        out.append(table(f'The same test on both. {evidence("tested")}', ["Test", "Emulator", "Phone", "Note"], rows, [1, 2]))
    return "\n".join(out)


BLOCKS = {f.__name__: f for f in (feeding, noise, noise_real, stops, tiny_phone, tiny_phone_count, tiny_phone_mean, tiny_pc_mean, library_table, louder_table, louder_before, louder_after, fewest_most, hard_sound, conversations, newer_tests, phone_speed, verb_cut, hard_section, hero_sample, speech_models, letters_by_language, whole_vs_pieces, earlier_speech, whole_sentences, translators,
                                  heard_or_translated, sixteen_languages, heard_lines, example_lines, speed, other_translators, casual_lines, pairs_470, central_asia, random_sentences,
                                  cross_languages, samples, recordings, reading, changing_words, tiny_asr, new_models, mistakes, phone_emulator)}


def coming():
    """The site can be ahead of the app that people can download."""
    if "upcoming" not in DATA:
        return ""
    return f"""<div class="coming"><div class="in"><p>These are the results for LiveSub {DATA["upcoming"]["version"]}, which is not out yet. You can download <a href="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/releases/latest">version {DATA["upcoming"]["current"]}</a>.</p></div></div>
"""


def page(name, title, body):
    body = re.sub(r"\{\{(\w+)\}\}", lambda m: evidence(m[1][3:]) if m[1].startswith("ev_") else BLOCKS[m[1]](), body)
    menu = "".join(f'<li><a href="{n}.html"{" aria-current=" + chr(34) + "page" + chr(34) if n == (name if not name.startswith(("model-", "language-")) else "models" if name.startswith("model-") else "index") else ""}>{t}</a></li>' for n, t, _ in PAGES)
    parts = re.findall(r'<h2 id="([\w-]+)"(?: data-toc="([^"]+)")?>(.+?)</h2>', body)
    toc = '<nav class="toc" aria-label="On this page"><ul>' + "".join(f'<li><a href="#{i}">{short or t}</a></li>' for i, short, t in parts) + "</ul></nav>" if name != "index" else ""
    body = re.sub(r' data-toc="[^"]+"', "", body)
    if name.startswith(("model-", "language-")):
        body = body.replace("<h2", toc + "\n<h2", 1)
    else:
        body = re.sub(r'(<p class="lead">.+?</p>)', lambda m: m[1] + toc, body, count=1, flags=re.S)
    following = next((after for now, after in zip(PAGES, PAGES[1:]) if now[0] == name), None)
    after = f'<p class="next">Next: <a href="{following[0]}.html">{following[2]}</a></p>' if following else ""
    summary = e(re.sub(r"\s+", " ", re.sub(r"<[^>]+>", "", re.search(r'<p class="(?:lead|answer)"[^>]*>(.+?)</p>', body, re.S)[1])).strip(), quote=True)
    full = "LiveSub research" if name == "index" else f"{title} | LiveSub research"
    return f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>{full}</title>
<meta name="description" content="{summary}">
<link rel="icon" href="icon.svg" type="image/svg+xml">
<link rel="preload" href="font/atkinson-next.woff2" as="font" type="font/woff2" crossorigin>
<link rel="stylesheet" href="style.css">
<script>try {{ const c = localStorage.getItem("colours"); if (c) document.documentElement.dataset.theme = c }} catch {{}}</script>
<script src="site.js" defer></script>
</head>
<body class="{name}">
<a class="skip" href="#main">Skip to the text</a>
<header><div class="in"><a class="home" href="index.html"><img src="icon.svg" alt="" width="27" height="27">LiveSub research</a>
<label class="colours" hidden>Colours <select id="colours"><option value="">like my device</option><option value="light">light</option><option value="dark">dark</option></select></label>
<nav aria-label="Pages"><ul>{menu}</ul></nav></div></header>
{coming()}<div class="in">
<main id="main">
{body.strip()}
{after}
</main>
</div>
<footer><div class="in">
<p>By Dilipkumar R, developer of <a href="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator">LiveSub</a>, a free Android app for live subtitles. <a href="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/tree/main/docs/research">Data and source of this site</a>.</p>
<p>Code and text: MIT. Recordings keep their own licences, see <a href="recordings.html#sources">the sources</a>.</p>
</div></footer>
</body>
</html>
"""


def main():
    option = lambda name, default: Path(sys.argv[sys.argv.index(name) + 1]) if name in sys.argv else default
    data, out = option("--data", SITE / "data"), option("--out", SITE)
    DATA.update({p.stem: json.loads(p.read_text(encoding="utf-8")) for p in sorted(data.glob("*.json"))})
    out.mkdir(parents=True, exist_ok=True)
    gaps = not_tested_yet()
    if gaps and "--draft" not in sys.argv:
        sys.exit("Not built: the app offers models that are not tested yet in "
                 + "; ".join(f"{code} ({', '.join(ids)})" for code, ids in sorted(gaps.items())) + ". Test them, or use --draft --out FOLDER to look at it.")
    models = LanguagePages(DATA, table, bar, number, more)
    models.pictures = Pictures(DATA, models)
    counts = models.counts()
    BLOCKS.update(models.blocks() | models.pictures.blocks() | {k: lambda k=k: str(counts[k]) for k in counts})
    pages = [(name, title, (HERE / "pages" / f"{name}.html").read_text(encoding="utf-8")) for name, _, title in PAGES] + list(models.pages())
    for name, title, body in pages:
        (out / f"{name}.html").write_text(page(name, title, body), encoding="utf-8", newline="\n")
    (out / "picker.json").write_text(json.dumps(models.picker_data(), ensure_ascii=False), encoding="utf-8", newline="\n")
    print(f"{len(pages)} pages written to {out}")


if __name__ == "__main__":
    main()
