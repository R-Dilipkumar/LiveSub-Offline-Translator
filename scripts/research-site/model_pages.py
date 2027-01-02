"""The page "Which model" and one page per model, from docs/research/data/models/*.json. See scripts/model-tests/README.md."""
import difflib
import html
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "model-tests"))
from common import NO_SPACES, app_models, letters, one_alphabet  # noqa: E402
from common import language_name as language  # noqa: E402
from report import nothing_to_use  # noqa: E402
from pictures import deep  # noqa: E402
from ranking import before_and_after, equal_translators, not_tested_yet, our_code, results, speech_advice, speech_ranking, translation_ranking  # noqa: E402

e = html.escape
# Each test recording is one sentence. In the app speech goes on, and a sentence can also be ended in the wrong place
PC_NOTE = "<p>Measured on a PC, with one sentence per recording. In the app, where people go on talking, expect more mistakes.</p>"
MODES = {"whole": "Whole sentence at once", "pieces": "Live pieces, raw model", "context": "Pieces with 3 seconds before", "long": "Longer pieces, 6 to 8 seconds", "sentence": "Sentence heard again", "live": "Live, in small steps"}
HOW = {"pieces": "in pieces of 3 to 5 seconds", "context": "in pieces, each with the 3 seconds of speech before it", "live": "live, in small steps",
       "long": "in pieces of 6 to 8 seconds, each with the 2 seconds before it, which is close to what the app does",
       "sentence": "in pieces, each heard together with the unfinished sentence before it"}


def marked(said, heard, code):
    """[heard] as HTML: wrong words are underlined, and a missing one leaves a gap."""
    split = (lambda t: [c for c in t if c.strip()]) if code in NO_SPACES else str.split
    a, b, out = split(said), split(heard), []
    plain = lambda words: ["".join(letters(one_alphabet(w, code))) or w for w in words]
    for what, i, j, k, l in difflib.SequenceMatcher(None, plain(a), plain(b), autojunk=False).get_opcodes():
        join = "" if code in NO_SPACES else " "
        if what == "equal":
            out.append(e(join.join(b[k:l])))
        elif what == "delete":
            out.append(f'<span class="gap"><span class="sr">missing: </span><span>{e(join.join(a[i:j]))}</span></span>')
        else:
            out.append(f"<mark>{e(join.join(b[k:l]))}</mark>")
    return ("" if code in NO_SPACES else " ").join(out)


class ModelPages:
    """[table], [bar], [number] and [more] are the building blocks of build.py."""

    def __init__(self, table, bar, number, more):
        self.table, self.bar, self.number, self.more = table, bar, number, more
        self.speech, self.translators = results("speech"), results("translation")
        self.ranking = speech_ranking(self.speech)
        self.offered = set().union(*app_models().values())
        self.into, self.out_of = (translation_ranking(self.translators, d) for d in ("into_english", "from_english"))

    def blocks(self):
        return {f.__name__: f for f in (self.tiny_against_ours, self.ultra_against_v3, self.best_in_short, self.best_speech, self.best_translation, self.all_models, self.full_ranking, self.our_code_gain)}

    def status(self, model):
        """A model that only the next version has must not look as if people could use it today."""
        next_one = self.data.get("upcoming", {"models": [], "hidden": []})
        if model["id"] in next_one["hidden"]:
            return f"no longer offered from version {next_one['version']}; people who have it keep it"
        return f"comes with version {next_one['version']}" if model["id"] in next_one["models"] else e(model["status"])

    def link(self, model_id, text=None):
        name = (self.speech.get(model_id) or self.translators[model_id])["name"]
        return f'<a href="model-{model_id}.html">{e(text or name)}</a>'

    def named(self, rows):
        return "<br>".join(f"{self.link(r['id'])} {r['letters']}%" for r in rows) or self.number(None)

    def best_in_short(self):
        """Every model with the languages it is the best choice for, most languages first."""
        best = {}
        for code, found in self.ranking.items():
            advice = speech_advice(found)
            best.setdefault(advice["best"]["id"] if advice["best"] else nothing_to_use(code).capitalize(), []).append(language(code))
        rows = sorted(best.items(), key=lambda x: (x[0] not in self.speech, -len(x[1])))
        return '<dl class="picks">' + "".join(
            f"<div><dt>{self.link(i) if i in self.speech else i}</dt><dd>{', '.join(sorted(names))}</dd></div>" for i, names in rows) + "</dl>"

    def best_speech(self):
        rows = []
        for code, found in sorted(self.ranking.items(), key=lambda x: language(x[0])):
            advice = speech_advice(found)
            only = " <small>the only one in the app</small>" if advice["best"] and sum(r["in_app"] for r in found) == 1 else ""
            best = f"<b>{self.link(advice['best']['id'])}</b> {advice['best']['letters']}%{only}" if advice["best"] else nothing_to_use(code).capitalize()
            live = self.named([advice["best_live"]] if advice["best_live"] else [])
            rows.append([language(code), best, live, self.named(advice["equal"]), self.named(advice["better_outside"])])
        return self.table("Speech: the best model per language, with letters wrong.", ["Spoken", "Use this", "For words while someone speaks", "As good, also in the app", "Clearly better, not in the app yet"], rows)

    def best_translation(self):
        def cell(found):
            if not found:
                return self.number(None)
            alone = " <small>the only one scored</small>" if len(found) == 1 else ""
            return "<br>".join(f"{self.link(i)} {score}{alone}" for _, i, score in equal_translators(found))
        rows = [[language(c), cell(self.into.get(c)), cell(self.out_of.get(c))] for c in sorted({*self.into, *self.out_of}, key=language)]
        return self.table("Translation: the highest score per language, from 0 to 100.", ["Language", "Into English", "From English"], rows)

    def all_models(self):
        rows = [[self.link(m["id"]), kind, e(m.get("size") or f"{m['size_mb']} MB"), len(m["languages"]), self.status(m)]
                for kind, group in (("Speech", self.speech), ("Translation", self.translators)) for m in group.values()]
        return self.table("Every model with a page of its own.", ["Model", "Kind", "Download", "Languages tested", "Status"], rows, [3])

    def full_ranking(self):
        rows = [[language(c), ", ".join(f"{self.link(r['id'])} {r['letters']}%" for r in found)] for c, found in sorted(self.ranking.items(), key=lambda x: language(x[0]))]
        return self.more("Every model for every language", self.table("Letters wrong, best first.", ["Spoken", "Models"], rows))

    def against(self, caption, model_id, ours, top):
        """One row per language: a tested model next to the app's best one, or next to the model [ours]."""
        rows = []
        for code, found in self.ranking.items():
            new = next((r for r in found if r["id"] == model_id), None)
            old = next((r for r in found if (r["id"] == ours if ours else r["in_app"] and r["id"] != model_id)), None)
            if new:
                rows.append([language(code), self.bar(new["letters"], top, not old or new["letters"] < old["letters"], "%"), self.bar(old["letters"], top, old["letters"] < new["letters"], "%") if old else self.number(None),
                             self.link(old["id"]) if old else "no other model in the app"])
        rows.sort(key=lambda r: r[0])
        return self.table(caption, ["Spoken", self.speech[model_id]["name"], "Letters wrong with the other", "Which one"], rows, [1, 2], "scores")

    def counts(self):
        """Numbers that the first page quotes."""
        pairs = [(next(r["letters"] for r in found if r["id"] == "tinyasr"), next(r["letters"] for r in found if r["in_app"] and r["id"] != "tinyasr"))
                 for code, found in self.ranking.items() if {"tinyasr"} < {r["id"] for r in found if r["in_app"]}]
        return {"tiny_lower": sum(new < old for new, old in pairs), "tiny_all": len(pairs), "tiny_all_languages": len(app_models()["tinyasr"])}

    def tiny_against_ours(self):
        return self.against("TinyASR and the best other model in the app, on the same recordings. Letters wrong, lower is better.", "tinyasr", None, 25)

    def ultra_against_v3(self):
        return self.more("Parakeet Ultra and v3, language by language", self.against("The same recordings, letters wrong.", "parakeet-ultra", "parakeet-v3", 20))

    def our_code_gain(self):
        rows = []
        for model in self.speech.values():
            found = before_and_after(model)
            if found and model["status"] == "in the app":
                mean = lambda k: round(sum(r[k] for r in found) / len(found), 1)
                rows.append([self.link(model["id"]), len(found), self.bar(mean(1), 25, False, "%"), self.bar(mean(2), 25, True, "%")])
        return self.table("Letters wrong with the raw model and with my code around it. Mean of all languages, on the same recordings.", ["Model", "Languages", "Raw model", "With my code"], rows, [1, 2, 3], "scores")

    # ---- One page per model: the answer first, the numbers next, the details last

    def pages(self):
        for model in (*self.speech.values(), *self.translators.values()):
            speech = model["kind"] == "speech"
            top = self.speech_top(model) if speech else self.translation_top(model)
            body = self.speech_page(model) if speech else self.translation_page(model)
            yield (f"model-{model['id']}", model["name"],
                   f'<h1>{e(model["name"])}</h1>\n<p class="lead">{e(model["about"])}</p>\n{self.pictures.tiles(model)}\n{top}\n{body}\n<p class="next"><a href="models.html">Compare all models</a></p>')

    def facts(self, model):
        rows = [["Made by", f'<a href="{e(model["link"], quote=True)}">{e(model["maker"])}</a>'], ["Licence", e(model["licence"])], ["Status", self.status(model)]]
        if model.get("missing"):
            rows.append(["Needed first", e(model["missing"])])
        rows.append(["Download", e(model.get("size") or f"{model['size_mb']} MB")])
        if model["kind"] == "speech":
            rows.append(["Punctuation", "Yes" if model["punctuation"] else "No"])
            rows.append(["Words appear", "While somebody speaks" if model["as_in_app"] == "live" else "After a short pause"])
        rows.append(["Tested", model["tested"]])
        return '<dl class="facts">' + "".join(f"<div><dt>{k}</dt><dd>{v}</dd></div>" for k, v in rows) + "</dl>"

    def verdict(self, model):
        advice = {c: speech_advice(self.ranking[c]) for c in model["languages"]}
        names = lambda test: ", ".join(language(c) for c in model["languages"] if test(advice[c]))
        mine = lambda rows: any(r["id"] == model["id"] for r in rows)
        standing = {c: next(r for r in self.ranking[c] if r["id"] == model["id"]) for c in model["languages"]}
        rivals = {c: len(self.ranking[c]) > 1 for c in model["languages"]}
        listed = lambda test: ", ".join(language(c) for c in model["languages"] if test(c))
        if model["status"] != "in the app":
            first = listed(lambda c: rivals[c] and standing[c]["place"] == 1)
            close = listed(lambda c: standing[c]["place"] > 1 and standing[c]["equal_to_best"])
            better = names(lambda a: mine(a["better_outside"]))
            points = "".join(f"<li><strong>{title}</strong> {text}</li>" for title, text in (
                ("Clearly better than the app's models for", better), ("Fewest mistakes of all models I tested for", first), ("As good as the best one for", close)) if text)
            return f'<ul class="verdicts">{points}</ul>' if points else '<p class="verdicts">In every language I tested, another model does better.</p>'
        found = [("Best in the app for", names(lambda a: a["best"] and a["best"]["id"] == model["id"])), ("As good as the best for", names(lambda a: mine(a["equal"]))),
                 ("Clearly better than the app's models for", names(lambda a: mine(a["better_outside"])))]
        points = "".join(f"<li><strong>{title}</strong> {text}</li>" for title, text in found if text)
        return f'<ul class="verdicts">{points}</ul>' if points else '<p class="verdicts">In every language I tested, another model does better.</p>'

    def speech_top(self, model):
        code = next((c for c in ("en", "hi") if c in model["languages"]), next(iter(model["languages"])))
        entry, text = model["languages"][code], lambda t: f'<dd lang="{code}" dir="auto">{t}</dd>'
        show = entry.get("showcase") if model["as_in_app"] not in ("pieces", "live") else None
        if show:
            how = "my code helped" if model["status"] == "in the app" else "the app's way of feeding helped"
            chosen = f"{language(code)}: a sentence where {how} about as much as it does on average."
            lines = [("Said", text(e(show["said"]))), ("Raw model", text(marked(show["said"], show["raw"], code))), ("With my code" if model["status"] == "in the app" else "Fed the app's way", text(marked(show["said"], show["heard"], code)))]
        else:
            typical = entry["examples"][0]
            chosen = f"The middle one of the {language(code)} test sentences, sorted by mistakes."
            lines = [("Said", text(e(typical["said"]))), ("What it wrote", text(marked(typical["said"], typical["heard"], code)))]
        rows = "".join(f"<div><dt>{k}</dt>{v}</div>" for k, v in lines)
        return (f'<figure class="caption-box"><dl>{rows}</dl><figcaption>{chosen} '
                f"Wrong words are underlined, a gap is a missing word.</figcaption></figure>\n<div>{self.verdict(model)}</div>")

    def our_code(self, model):
        rows = our_code(model["id"])
        if not rows:
            return "<p>Nothing yet: the app does not use this model.</p>"
        parts = []
        for row in rows:
            history = "; ".join(f"{e(version)} ({date}): {e(change)}" for date, version, change in row["history"])
            effect = row["effect"] or ("See the table above." if row["id"] in ("sentence", "context") else "Not measured on its own.")
            details = [("Why", row["why"]), ("Measured", effect), ("Settings", row["settings"]), ("On in this test", row["in_test"]), ("Code", row["where"]), ("History", history)]
            points = "".join(f"<div><dt>{k}</dt><dd>{e(v) if k != 'History' else v}</dd></div>" for k, v in details if v)
            parts.append(f'<section class="part"><h3>{e(row["name"])}</h3>\n<p>{e(row["what"])}</p>\n<dl class="facts">{points}</dl></section>')
        short = "<ul>" + "".join(f"<li><strong>{e(row['name'])}.</strong> {e(row['what'])}</li>" for row in rows) + "</ul>"
        return short + deep("settings, reasons and measurements, for anyone who wants to build on this", "\n".join(parts))

    def speech_numbers(self, model):
        """One row per language: raw, with the app's code, and the best model for it."""
        mode, changed = model["as_in_app"], {c: a for c, a, _, _ in before_and_after(model)}
        entries = sorted(model["languages"].items(), key=lambda x: x[1][mode]["letters"])
        top, rows = max([5, *changed.values(), *(x[mode]["letters"] for _, x in entries)]), []
        for code, entry in entries:
            first, score = self.ranking[code][0], entry[mode]
            best = "This one" if first["id"] == model["id"] else f"{self.link(first['id'])} {first['letters']}%"
            words = '<span class="none">no spaces</span>' if code in NO_SPACES else self.number(score["words"], "%")
            rows.append([language(code), *([self.bar(changed[code], top, False, "%")] if changed else []), self.bar(score["letters"], top, True, "%"),
                         words, f"{score['perfect']} of {entry['sentences']}", best])
        heads = ["Spoken", *(["Raw model"] if changed else []), ("With my code" if model["status"] == "in the app" else "Fed the app's way") if changed else "Letters wrong", "Words wrong", "Perfect sentences", "Best of all I tested"]
        caption = "Letters wrong per language. Lower is better." + (" The last three columns are with my code." if changed else "")
        return self.table(caption, heads, rows, range(1, len(heads) - 1), "scores")

    def on_phone(self, model):
        """One minute of speech on the phone, through the app's own code."""
        p = model.get("on_phone")
        if not p:
            return "<p>Not measured on the phone yet.</p>"
        raw, ours = p["raw"], p["app"]
        row = lambda what, key, unit: [what, f"{raw[key]}{unit}", f"{ours[key]}{unit}"]
        return self.table(f"About one minute of {language(p['language'])} on the {e(p['device'])}, {p['date']}, with a test build of the app.", ["What", "Raw model", "With my code"], [
            row("Letters wrong", "letters", "%"), row("Lines on screen", "lines", ""), row("Loading the model", "load_s", " s"),
            row("Memory for the model", "memory_mb", " MB"), row("Processor time per minute of speech, all cores together", "processor_s_per_minute", " s")], [1, 2])

    def speed(self, model):
        rows = []
        if model.get("phone"):
            rows.append(["Phone (POCO X7 Pro)", '<span class="none">not measured</span>', f"{e(model['phone'])} s"])
        if model.get("speed"):
            rows.append(["My PC", f"{model['speed']['raw']} s", f"{model['speed']['with_our_code']} s"])
        if not rows:
            return "<p>Not measured yet.</p>"
        return self.table("Time it needs for one second of speech. Under 1 s it keeps up.", ["Where", "Raw model", "The way the app uses it"], rows, [1, 2])

    def speech_page(self, model):
        details, samples = [], []
        for code, entry in sorted(model["languages"].items(), key=lambda x: language(x[0])):
            score = entry[model["as_in_app"]]
            details.append([language(code), *(self.number(score[k], "%") for k in ("replaced", "missing", "extra")),
                            *(self.number(entry[m]["letters"] if m in entry else None, "%") for m in model["modes"]), f"{entry['sentences']}, {entry['seconds']} s"])
            for x in entry["examples"]:
                samples.append([f"{language(code)}, {x['which'].replace('typical', 'middle')}", f'<span lang="{code}" dir="auto">{e(x["said"])}</span>', f'<span lang="{code}" dir="auto">{marked(x["said"], x["heard"], code)}</span>'])
        changed = bool(before_and_after(model))
        intro = (f"<p>The raw model got live pieces of 3 to 5 seconds. With my code it heard speech {HOW[model['as_in_app']]}.</p>" if changed
                 else f"<p>The model heard speech {HOW[model['as_in_app']]}.</p>")
        return "\n".join([
            '<h2 id="numbers" data-toc="Languages">How well it hears each language</h2>', self.pictures.pic_model(model),
            deep("whole words, perfect sentences, and the best model for each", intro + self.speech_numbers(model) + PC_NOTE),
            '<h2 id="speed" data-toc="Speed">How fast it is</h2>', self.on_phone(model), deep("time for one second of speech", self.speed(model)),
            '<h2 id="about">About the model</h2>', self.facts(model),
            '<h2 id="code" data-toc="My code">What my code does around it</h2>', self.our_code(model),
            '<h2 id="mistakes" data-toc="Mistakes">What kind of mistakes it makes</h2>', self.pictures.mistakes(model),
            deep("every language, and the same recordings cut in other ways", self.table("Share of all letters.", ["Spoken", "Wrong", "Missing", "Extra", *(MODES[m] for m in model["modes"]), "Recordings"], details, range(1, 5 + len(model["modes"])))),
            '<h2 id="examples" data-toc="Examples">What it wrote</h2>', '<p class="say">For each language the middle sentence, sorted by mistakes, and the worst one.</p>',
            deep("the sentences", self.table("Wrong words are underlined, a gap is a missing word.", ["Sentence", "Said", "Heard"], samples))])

    def translation_top(self, model):
        scores = {c: x for c, x in model["languages"].items() if x.get("into_english_examples")}
        code = next((c for c in ("es", "de") if c in scores), next(iter(scores)))
        x = scores[code]["into_english_examples"][0]
        rows = f'<div><dt>Said</dt><dd lang="{code}">{e(x["said"])}</dd></div><div><dt>A person</dt><dd>{e(x["human"])}</dd></div><div><dt>The model</dt><dd>{e(x["translated"])}</dd></div>'
        best = lambda ranking: ", ".join(language(c) for c in sorted(ranking, key=language) if any(r[1] == model["id"] for r in equal_translators(ranking[c])))
        points = "".join(f"<li><strong>{t}</strong> {names}</li>" for t, names in (("Best, or as good as the best, into English from", best(self.into)), ("And from English into", best(self.out_of))) if names)
        return (f'<figure class="caption-box"><dl>{rows}</dl><figcaption>The middle one of the {language(code)} test sentences, sorted by score. Text and human translation: Tatoeba, CC BY 2.0 FR.</figcaption></figure>\n'
                f'<div><ul class="verdicts">{points}</ul></div>')

    def written(self, model):
        scores = model.get("written_texts")
        if not scores:
            return "<p>Not tested with written texts yet.</p>"
        rows = [[language(c), self.bar(x["into_english"], 100) if "into_english" in x else self.number(None), self.bar(x["from_english"], 100) if "from_english" in x else self.number(None), x["sentences"]]
                for c, x in sorted(scores.items(), key=lambda x: language(x[0]))]
        return ("<p>Written texts are longer and harder than everyday talk, so these scores are not comparable with the ones above. They cover more languages.</p>"
                + self.table("Written texts (FLEURS), score from 0 to 100.", ["Language", "Into English", "From English", "Sentences each way"], rows, [1, 2, 3], "scores"))

    def translation_page(self, model):
        def cell(ranking, code):
            found = ranking.get(code, [])
            mine = next((r for r in found if r[1] == model["id"]), None)
            return self.bar(mine[2], 100, found[0] == mine and len(found) > 1) if mine else self.number(None)
        rows = [[language(c), cell(self.into, c), cell(self.out_of, c), entry.get("into_english_sentences", 0) + entry.get("from_english_sentences", 0)] for c, entry in model["languages"].items()]
        heard = []
        for spoken, scores in model["heard_speech"].items():
            best, worst = max(scores, key=scores.get), min(scores, key=scores.get)
            heard.append([language(spoken), self.bar(round(sum(scores.values()) / len(scores), 1), 100), f"{language(best)} {scores[best]}", f"{language(worst)} {scores[worst]}"])
        samples = [[f"{language(c)}, {x['which'].replace('typical', 'middle')}", f'<span lang="{c}" dir="auto">{e(x["said"])}</span>', e(x["human"]), e(x["translated"]), x["score"]]
                   for c, entry in model["languages"].items() for x in entry.get("into_english_examples", [])]
        lines = model["lines"]
        return "\n".join([
            '<h2 id="numbers" data-toc="Languages">How well it translates</h2>', '<p class="say">Everyday sentences, compared with a translation by a person. 100 would be the same words. Blue is the highest score of all my translators.</p>',
            self.table("Score from 0 to 100. Higher is better.", ["Language", "Into English", "From English", "Sentences"], rows, [1, 2, 3], "scores"),
            deep("written texts", self.written(model)),
            '<h2 id="speed" data-toc="Speed">How fast it is</h2>', f"<p>On the phone (POCO X7 Pro): {e(model['phone'])}.</p>",
            '<h2 id="heard" data-toc="With mishearing">With speech the app really heard</h2>', "<p>These lines still have the speech model's mistakes in them, as in real use. Each spoken language went into up to 17 caption languages.</p>",
            self.table("Mean score over all caption languages.", ["Spoken", "Mean", "Best", "Worst"], heard, [1], "scores"),
            '<h2 id="about">About the model</h2>', self.facts(model), f"<p>In the tests {lines['translated']:,} lines were translated, {lines['failed']} failed and {lines['stuck_repeating']} got stuck repeating words.</p>",
            '<h2 id="code" data-toc="My code">What my code does around it</h2>', self.our_code(model),
            '<h2 id="examples" data-toc="Examples">What it wrote</h2>', "<p>For each language the middle sentence, sorted by score, and the worst one. Texts and human translations: Tatoeba, CC BY 2.0 FR.</p>",
            deep("the sentences", self.table("Into English.", ["Sentence", "Said", "A person", "The model", "Score"], samples, [4]))])
