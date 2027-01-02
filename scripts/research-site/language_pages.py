"""One page per language the app knows, and the list of them for the first page. Everything comes from the test results and the app's own lists."""
import html

from model_pages import PC_NOTE, ModelPages, marked, nothing_to_use
from common import COMMON_VOICE, NO_RECORDINGS, NO_SPACES, app_models, app_translators, language_name
from pictures import deep, letter_field
from ranking import equal_translators, speech_advice

e = html.escape
OLDER_NAMES = {"Filipino": "tl"}
FIRST_SHOWN = "ja"
# Tried in December 2026 and not offered: letters wrong with Omnilingual, 15 recordings
TRIED_BEFORE = {"ga": 44}


class LanguagePages(ModelPages):
    """[data] holds the older test results, by file name."""

    def __init__(self, data, *blocks):
        super().__init__(*blocks)
        self.data, self.translate = data, app_translators()
        self.spoken = set().union(*app_models().values())
        self.captions = set().union(*self.translate.values())
        self.codes = sorted(self.spoken | self.captions, key=language_name)
        named = {language_name(c): c for c in self.codes} | OLDER_NAMES
        older = data["letters_by_language"]
        self.older = {named[name]: (older["date"], "10", rows) for name, rows in older["rows"] if name in named}
        later = older["later"]
        for name, value in later["rows"]:
            self.older.setdefault(named.get(name), (later["date"], later["clips"], [["Omnilingual", value]]))

    def blocks(self):
        return super().blocks() | {"picker": self.picker, "languages": self.languages, "language_counts": self.language_counts}

    def picker(self):
        """The question at the top of the first page. Another language comes from picker.json."""
        options = "".join(f'<option value="{c}"{" selected" if c == FIRST_SHOWN else ""}>{e(language_name(c))}</option>' for c in self.codes if c in self.spoken)
        return (f'<div class="start"><div><h1 class="ask"><label for="ask">How well does a phone hear</label> <select id="ask">{options}</select></h1>\n<p class="answer" aria-live="polite">{self.answer(FIRST_SHOWN)}</p></div>\n'
                f'<div id="letters-wrong">{self.letters_wrong(FIRST_SHOWN)}</div></div>\n<div id="shown">{self.example(FIRST_SHOWN)}</div>')

    def letters_wrong(self, code):
        best = self.best(code)
        return letter_field(best[1]) if best else ""

    def answer(self, code):
        return f'{self.summary(code)} <a href="language-{code.lower()}.html">Every result for {e(language_name(code))}</a>'

    def picker_data(self):
        return {c: [self.answer(c), self.example(c), self.letters_wrong(c)] for c in self.codes if c in self.spoken}

    def language_link(self, code):
        return f'<a href="language-{code.lower()}.html">{e(language_name(code))}</a>'

    def best(self, code):
        """(model, letters wrong, how it is known) of the best model the app has for hearing this language."""
        advice = speech_advice(self.ranking[code]) if code in self.ranking else None
        if advice and advice["best"]:
            return self.link(advice["best"]["id"]), advice["best"]["letters"], ""
        # An older, better number must never hide a newer one
        if code not in self.ranking and code in self.older and code in self.spoken:
            date, _, rows = self.older[code]
            return e(rows[0][0]), rows[0][1], f"earlier test, {date}"
        return None

    def translator_names(self, code):
        return [self.link(t) for t, known in self.translate.items() if code in known]

    def language_counts(self):
        return f"{len(self.spoken)} spoken languages and {len(self.captions)} subtitle languages"

    def languages(self):
        rows = []
        for code in self.codes:
            best = self.best(code)
            hears = f"{best[0]}{f' <small>{best[2]}</small>' if best[2] else ''}" if best else "Subtitles only" if code not in self.spoken else "Not tested yet"
            rows.append([self.language_link(code), hears, self.bar(best[1], 25, False, "%") if best else self.number(None), ", ".join(self.translator_names(code))])
        return self.table("Every language in the app.", ["Language", "Hears it best", "Letters wrong", "Translators"], rows, [2], "scores")

    # ---- One page per language

    def pages(self):
        yield from super().pages()
        for code in self.codes:
            name = language_name(code)
            yield f"language-{code.lower()}", name, f'<div class="start">\n<div>\n<h1>{e(name)}</h1>\n<p class="lead">{self.summary(code)}</p>\n</div>\n{self.letters_wrong(code)}\n</div>\n{self.example(code)}\n{self.language_page(code)}\n<p class="next"><a href="index.html#languages">All languages</a></p>'

    def summary(self, code):
        best, name = self.best(code), e(language_name(code))
        if code not in self.spoken:
            return f"LiveSub can write subtitles in {name}, but it cannot hear {name} speech yet."
        if not best:
            return f"LiveSub can hear {name}, but it is {nothing_to_use(code)}."
        share = f"with {best[1]}% of letters wrong{f' ({best[2]})' if best[2] else ''}"
        if sum(code in codes for codes in app_models().values()) == 1:
            return f"{best[0]} is the only model in the app that hears {name}, {share}."
        return f"{best[0]} hears {name} best in the app, {share}."

    def example(self, code):
        sample = next((s for s in self.data["samples"]["samples"] if s["code"] == code), None)
        advice = speech_advice(self.ranking[code]) if code in self.ranking else None
        entry = self.speech[advice["best"]["id"]]["languages"][code] if advice and advice["best"] else None
        if not entry:
            return ""
        x = entry.get("showcase") or entry["examples"][0]
        text = lambda t: f'<dd lang="{code}" dir="auto">{t}</dd>'
        raw = f'<div><dt>Raw model</dt>{text(marked(x["said"], x["raw"], code))}</div>' if "raw" in x and x["raw"] != x["heard"] else ""
        audio = (f'<p>A recording from the same collection:</p><audio controls preload="none" src="audio/{sample["id"]}.mp3" aria-label="{e(language_name(code))} recording"></audio>' if sample else "")
        return (f'<figure class="caption-box"><dl><div><dt>Said</dt>{text(e(x["said"]))}</div>{raw}<div><dt>{"With my code" if raw else "Heard"}</dt>{text(marked(x["said"], x["heard"], code))}</div></dl>'
                f'<figcaption>{e(self.speech[advice["best"]["id"]]["name"])}: {"a sentence where my code helped about as much as on average" if "showcase" in entry else "the middle one of the test sentences, sorted by mistakes"}. Wrong words are underlined, a gap is a missing word.</figcaption>{audio}</figure>')

    def language_page(self, code):
        heard, hearing = self.pictures.pic_ranking(code), self.speech_part(code)
        return "\n".join([
            '<h2 id="speech" data-toc="Hearing">Hearing it</h2>', heard + deep("raw models, whole words, and earlier tests", hearing) if "<table" in hearing else hearing,
            '<h2 id="translation" data-toc="Translating">Translating it</h2>', self.translation_part(code),
            '<h2 id="code" data-toc="My code">What my code does only for this language</h2>', self.rules_part(code),
            '<h2 id="recordings" data-toc="Tested or not">What was tested, and what was not</h2>', self.tested_part(code)])

    def speech_part(self, code):
        if code not in self.spoken and code not in self.ranking:
            older = self.data["letters_by_language"]["later"]
            tried = next((v for n, v in older["rows"] if n == language_name(code)), None)
            return (f"<p>I tried it: Omnilingual had {tried}% of letters wrong ({older['date']}, {older['clips']} recordings). My limit is {older['limit']}%, so the app does not offer it.</p>" if tried
                    else f"<p>I tried it in December 2026: Omnilingual had {TRIED_BEFORE[code]}% of letters wrong, too many to offer it.</p>" if code in TRIED_BEFORE
                    else "<p>I have not tested a speech model for it.</p>")
        rows = []
        for row in self.ranking.get(code, []):
            model, entry = self.speech[row["id"]], self.speech[row["id"]]["languages"][code]
            score = entry[model["as_in_app"]]
            raw = entry["pieces"]["letters"] if "pieces" in entry and model["as_in_app"] != "pieces" else None
            words = '<span class="none">no spaces</span>' if code in NO_SPACES else self.number(score["words"], "%")
            rows.append([self.link(row["id"]), self.number(raw, "%") if raw is not None else '<span class="none">used as it is</span>', self.bar(row["letters"], 25, row["place"] == 1, "%"), words,
                         f"{score['perfect']} of {entry['sentences']}", "Words appear while somebody speaks" if row["live"] else "After a short pause", self.status(model)])
        out = [self.table("Every model on the same recordings. Letters wrong, lower is better.", ["Model", "Raw model", "The way the app uses it", "Words wrong", "Perfect sentences", "How", "Status"], rows, [1, 2, 3, 4], "scores") + PC_NOTE] if rows else []
        waiting = [m for m, codes in app_models().items() if code in codes and code not in self.speech.get(m, {"languages": {}})["languages"]]
        if waiting and code not in NO_RECORDINGS:
            out.append(f"<p>Not tested yet on these recordings: {', '.join(self.link(m) if m in self.speech else e(m) for m in waiting)}.</p>")
        if code in NO_RECORDINGS:
            out.append("<p>FLEURS, the collection I use for the other languages, has no recordings of it, so there is only the earlier test.</p>")
        if code in self.older:
            date, clips, rows = self.older[code]
            out.append(self.table(f"An earlier test ({date}), with {clips} other recordings and without hearing whole sentences again.", ["Model", "Letters wrong"], [[e(m), self.bar(v, 25, False, "%")] for m, v in rows], [1], "scores"))
        return "\n".join(out)

    def translation_part(self, code):
        direction = {"both": "To and from English", "into": "Only into English", "from": "Only from English"}
        scores = {m["id"]: m["languages"].get(code, {}) for m in self.translators.values()}
        cell = lambda t, d: self.bar(scores[t][d], 100, len([1 for s in scores.values() if s.get(d) is not None]) > 1 and any(r[1] == t for r in equal_translators((self.into if d == "into_english" else self.out_of)[code]))) if scores[t].get(d) is not None else '<span class="none">not scored</span>'
        rows = [[self.link(t), direction[known[code]] if code != "en" else "Yes", cell(t, "into_english"), cell(t, "from_english")] for t, known in self.translate.items() if code in known]
        out = [self.table("Translators in the app that know it. Score from 0 to 100 against a person's translation, higher is better.", ["Translator", "Directions", "Into English", "From English"], rows, [2, 3], "scores")]
        first, out = out[0], []
        written = {m["name"]: m.get("written_texts", {}).get(code, {}) for m in self.translators.values()}
        if any(written.values()):
            out.append(self.table("Written texts, up to 40 sentences each way. Longer and harder than everyday talk, so don't compare it with the table above.", ["Translator", "Into English", "From English"],
                                  [[e(name), *(self.bar(x[d], 100) if d in x else '<span class="none">not scored</span>' for d in ("into_english", "from_english"))] for name, x in written.items() if x], [1, 2], "scores"))
        older = {k: next((r for r in self.data["sixteen_languages"][k] if r["language"] == language_name(code)), None) for k in ("into", "from")}
        if older["into"]:
            out.append(self.table(f"An earlier test ({self.data['sixteen_languages']['date']}) with {self.data['sixteen_languages']['lines']} other everyday lines.", ["Direction", "Google ML Kit", "Firefox"],
                                  [[t, self.bar(older[k]["google"], 100), self.bar(older[k]["firefox"], 100)] for k, t in (("into", "Into English"), ("from", "From English"))], [1, 2], "scores"))
        heard = {m["name"]: m["heard_speech"].get(code) for m in self.translators.values()}
        if any(heard.values()):
            targets = sorted({c for s in heard.values() if s for c in s}, key=language_name)
            out.append(self.more(f"Speech in {e(language_name(code))}, translated into {len(targets)} languages", self.table(
                "Lines the app really heard, with the speech model's mistakes in them.", ["Into", *heard], [[language_name(c), *(self.number((s or {}).get(c)) for s in heard.values())] for c in targets], range(1, 1 + len(heard)))))
        return first + (deep("written texts, earlier tests, and speech into other languages", "\n".join(out)) if out else "")

    def rules_part(self, code):
        rules = self.data["language_rules"]["rules"].get(code)
        if not rules:
            return "<p>Nothing of its own. The general code around each model does the work, see the page of the model.</p>"
        return "<ul>" + "".join(f"<li>{e(text)} <small>{e(where)}</small></li>" for text, where in rules) + "</ul>"

    def tested_part(self, code):
        entry = next((m["languages"][code] for m in self.speech.values() if code in m["languages"]), None)
        scored = any(m["languages"].get(code) or m.get("written_texts", {}).get(code) for m in self.translators.values())
        translations = ("Nobody who speaks the language has judged the translations. The score only compares them with one human translation." if scored
                        else "<strong>Translations:</strong> not tested yet in this language.")
        recordings = f"<li><strong>Recordings:</strong> {entry['sentences']} read-aloud sentences, {entry['seconds']} seconds in all, from {"Common Voice by Mozilla (CC0), each read by another person" if code in COMMON_VOICE else "FLEURS by Google (CC BY 4.0)"}. Every model heard the same ones.</li>" if entry else ""
        return (f"<ul>{recordings}<li><strong>Not tested yet:</strong> a live voice into the microphone, and every model on the phone. Films with loud music are harder than these recordings.</li>"
                f"<li>{translations}</li></ul>"
                '<p>How the scores work is on the <a href="method.html">method page</a>.</p>')
