"""The pictures of the site, drawn from the same data as the tables. One meaning per colour everywhere:
coral is what goes wrong, grey is before or the others, blue is after my code or the best one."""
import html

from common import language_name
from ranking import before_and_after, speech_advice

e = html.escape
# Of 100 letters: under 3 wrong, 3 to 6, 6 to 12, more
BANDS = [(3, "Almost every letter right", "fewer than 3 of 100 letters wrong"), (6, "Good", "3 to 6 wrong"), (12, "Good enough to follow", "6 to 12 wrong"), (101, "Often wrong", "12 or more wrong")]


def letter_field(percent):
    """A hundred squares, one per letter. The last wrong one is filled as far as the number goes."""
    full, part = int(percent), percent - int(percent)
    squares = ['<i class="w"></i>'] * full + ([f'<i class="w" style="--part:{part:.2f}"></i>'] if part else [])
    squares += ["<i></i>"] * (100 - len(squares))
    return (f'<figure class="field"><div role="img" aria-label="{percent} of 100 letters are wrong">{"".join(squares[:100])}</div>'
            f"<figcaption>One square is one letter. <b>{percent} of 100</b> are wrong.</figcaption></figure>")


def shown(value):
    return f"{value:.1f}" if isinstance(value, float) else str(value)


def deep(title, content):
    return f'<details class="deep"><summary>In depth: {title}</summary>\n{content}\n</details>'


def key(*names):
    return '<p class="key">' + "".join(f'<span class="{cls}">{e(text)}</span>' for cls, text in names) + "</p>"


def scale(values):
    """The end of the axis. A few far outliers must not squeeze everything else together: they stand at the edge, as an arrow."""
    usual = sorted(values)[int(0.94 * (len(values) - 1))] * 1.15
    return usual if max(values) > 1.6 * usual else max(values)


def change(title, rows, top, before, after, unit="%", two=False, tone="new"):
    """rows: (name as HTML, before, after). A grey dot moves to a blue one, or to a coral one with the tone "w"."""
    at = lambda v: f"{min(100, 100 * v / top):.1f}%"
    off = lambda v: " off" if v > top else ""
    beyond = [("off", "beyond the picture")] if any(max(a, b) > top for _, a, b in rows) else []
    body = "".join(
        f'<li><span class="who">{name}</span><span class="track" aria-hidden="true" style="--a:{at(min(a, b))};--b:{at(max(a, b))}"><i class="old{off(a)}" style="left:{at(a)}"></i><i class="{tone}{off(b)}" style="left:{at(b)}"></i></span>'
        f'<span class="val"><span class="sr">{e(before)}: </span>{shown(a)} <span aria-hidden="true">to</span> <span class="sr">, {e(after)}: </span><b>{shown(b)}{unit}</b></span></li>' for name, a, b in rows)
    return f'<figure class="chart"><figcaption>{title}</figcaption>{key(("old", before), (tone, after), *beyond)}<ul class="rows{" two" if two else ""}">{body}</ul></figure>'


def bars(title, rows, top, unit="%", cls=""):
    """rows: (name as HTML, value, tone). tone: "" grey, "new" blue, "w" coral."""
    body = "".join(f'<li><span class="who">{name}</span><span class="track bars" aria-hidden="true"><i class="{tone}" style="width:{min(100, 100 * v / top):.1f}%"></i></span><span class="val"><b>{shown(v)}{unit}</b></span></li>' for name, v, tone in rows)
    return f'<figure class="chart {cls}"><figcaption>{title}</figcaption><ul class="rows">{body}</ul></figure>'


def units(title, parts, each):
    """parts: (count, tone, text). One square per case, so nobody has to trust a percentage."""
    squares = "".join(f'<i class="{tone}"></i>' * n for n, tone, _ in parts)
    label = ", ".join(f"{n} {text}" for n, _, text in parts)
    return (f'<figure class="chart"><figcaption>{title}</figcaption>{key(*((tone or "rest", f"{n} {text}") for n, tone, text in parts))}'
            f'<div class="units" role="img" aria-label="{e(label, quote=True)}">{squares}</div><p class="each">{e(each)}</p></figure>')


class Pictures:
    """[models] are the LanguagePages: they know the rankings and the links."""

    def __init__(self, data, models):
        self.data, self.models = data, models

    def blocks(self):
        return {name: getattr(self, name) for name in dir(self) if name.startswith("pic_")}

    def pic_wall(self):
        """Every language in one look, best heard first."""
        heard, groups = {c: self.models.best(c) for c in self.models.codes}, []
        known = sorted((c for c in heard if heard[c]), key=lambda c: heard[c][1])
        low = 0
        for number, (limit, title, what) in enumerate(BANDS):
            codes = [c for c in known if low <= heard[c][1] < limit]
            low = limit
            if codes:
                groups.append((f"{title}<small>{what}</small>", "".join(f'<li><a class="t{number}" href="language-{c.lower()}.html">{e(language_name(c))} <b>{shown(heard[c][1])}</b></a></li>' for c in codes), len(codes)))
        rest = [c for c in self.models.codes if not heard[c]]
        groups.append(("Subtitles only<small>LiveSub can write it, not hear it</small>", "".join(f'<li><a href="language-{c.lower()}.html">{e(language_name(c))}</a></li>' for c in rest), len(rest)))
        return '<div class="wall" id="wall">' + "".join(f'<section><h3>{n} {"language" if n == 1 else "languages"}: {title}</h3><ul>{tiles}</ul></section>' for title, tiles, n in groups) + "</div>"

    def pic_tiny(self):
        n = self.models.counts()
        return units("Languages where TinyASR was compared with the best other model", [(n["tiny_lower"], "new", "fewer mistakes with TinyASR"), (n["tiny_all"] - n["tiny_lower"], "", "as many or more")], "One square is one language.")

    def pic_tiny_languages(self):
        rows = []
        for code, found in self.models.ranking.items():
            tiny = next((r for r in found if r["id"] == "tinyasr"), None)
            other = next((r for r in found if r["in_app"] and r["id"] != "tinyasr"), None)
            if tiny and other:
                rows.append((self.models.language_link(code), other["letters"], tiny["letters"]))
        rows.sort(key=lambda r: r[2] - r[1])
        return change("Letters wrong, biggest gain first", rows, scale([v for r in rows for v in r[1:]]), "best other model in the app", "TinyASR", two=True)

    def pic_ultra(self):
        new, old = self.models.speech["parakeet-ultra"]["languages"], self.models.speech["parakeet-v3"]["languages"]
        rows = sorted(((self.models.language_link(c), old[c]["sentence"]["letters"], new[c]["sentence"]["letters"]) for c in new if c in old), key=lambda r: r[2] - r[1])
        return change("Letters wrong, biggest gain first", rows, max(max(r[1:]) for r in rows), "Parakeet v3", "Parakeet Ultra", two=True)

    def gains(self):
        out = []
        for model in self.models.speech.values():
            found = before_and_after(model)
            if found and model["status"] == "in the app":
                mean = lambda k: round(sum(r[k] for r in found) / len(found), 1)
                out.append((self.models.link(model["id"]), mean(1), mean(2)))
        return sorted(out, key=lambda r: r[2])

    def pic_code(self):
        rows = self.gains()
        return change("Letters wrong, mean of all languages of each model", rows, max(r[1] for r in rows), "the raw model", "with my code")

    def pic_pieces(self):
        rows = [(f"{e(m)}<small>{e(l)}</small>", a, b) for m, l, a, b in self.data["whole_vs_pieces"]["rows"]]
        return change("Letters wrong, the same recordings heard in two ways", sorted(rows, key=lambda r: r[1] - r[2]), max(max(r[1:]) for r in rows), "whole recording", "short pieces", tone="w")

    def pic_breaks(self):
        rows = [(f'{e(r["language"])}<small>{e(r["kind"])}, {e(r["model"])}</small>', *r["split"]) for r in self.data["whole_sentences"]["rows"] if r["set"] == "new"]
        rows.sort(key=lambda r: r[1] - r[2], reverse=True)
        return change("Lines that end inside a sentence, per 100 sentences", rows, max(r[1] for r in rows), "each piece alone", "with the unfinished sentence", unit="")

    def pic_feeding(self):
        rows = sorted(((e(r[0]), r[2], r[3]) for r in self.data["feeding"]["rows"]), key=lambda r: r[2] - r[1])
        return change("Omnilingual on my phone, letters wrong", rows, 20, "each piece once", "with the unfinished sentence")

    def pic_stops(self):
        groups = {}
        for r in self.data["stops"]["rows"]:
            if "raw" in r and "ours" in r and r["raw"] != r["ours"]:
                groups.setdefault(r["model"], []).append(r)
        mean = lambda rows, way: round(sum(r[way]["extra"] for r in rows) / len(rows))
        rows = sorted(((self.models.link(m), mean(r, "raw"), mean(r, "ours")) for m, r in groups.items()), key=lambda r: r[2])
        return change("Full stops inside a sentence, per 100 sentences", rows, max(r[1] for r in rows), "the raw model", "with my code", unit="")

    def pic_noise(self):
        rows = self.data["noise_real"]["rows"]
        mean = {k: round(sum(r[k] for r in rows) / len(rows), 1) for k in ("Off", "Normal", "Strong")}
        return bars(f"Letters wrong in real noise, mean of {len(rows)} tests", [("Off", mean["Off"], "new"), ("Normal", mean["Normal"], ""), ("Strong", mean["Strong"], "")], 10, cls="big")

    def pic_hard(self):
        if "hard_sound" not in self.data:
            return ""
        rows = self.data["hard_sound"]["rows"]
        mean = {k: round(sum(r[k] for r in rows) / len(rows), 1) for k in ("clean", "music", "talk")}
        return bars(f"Letters wrong, mean of {len(rows)} languages", [("Clean recording", mean["clean"], "new"), ("Music behind it", mean["music"], "w"), ("Somebody else talking", mean["talk"], "w")], max(mean.values()) * 1.1, cls="big")

    def pic_louder(self):
        return change("Parakeet Ultra with very quiet recordings, letters wrong", sorted(self.data["louder"]["quiet"], key=lambda r: r[2] - r[1]), 40, "as the library gets it now", f"{self.data['louder']['times']} times louder")

    def library(self):
        groups = {}
        for r in self.data["library"]["rows"]:
            groups.setdefault(r["model"], []).append(r)
        return groups

    def pic_library(self):
        """The same model files with the speech library of the app and with a newer one."""
        mean = lambda rows, key: round(sum(r[key] for r in rows) / len(rows), 1)
        rows = sorted(((self.models.link(m), mean(r, "old"), mean(r, "new")) for m, r in self.library().items()), key=lambda r: r[2] - r[1])
        return change("Letters wrong, mean of the languages tested", rows, scale([v for r in rows for v in r[1:]]), f"sherpa-onnx {self.data['library']['old']}, in the app now", f"sherpa-onnx {self.data['library']['new']}")

    def pic_talk_phone(self):
        rows = sorted(self.data["talk_phone"]["rows"], key=lambda r: -r["phone"])
        return bars("Letters wrong on my phone with a second voice, two minutes each", [(f"{self.models.language_link(r['language'])}<small>{e(self.models.speech[r['model']]['name'])}</small>", r["phone"], "w") for r in rows], 30)

    def pic_cost(self):
        """Processor time of every model in the app, one minute of speech on the phone."""
        rows = [(self.models.link(m["id"]), m["on_phone"]["app"]["processor_s_per_minute"], "new" if m["id"] == "tinyasr" else "") for m in self.models.speech.values() if m.get("on_phone") and m["status"] == "in the app"]
        rows.sort(key=lambda r: r[1])
        return bars("Seconds of processor work for one minute of speech, all cores together", rows, max(r[1] for r in rows), unit=" s")

    def pic_misheard(self):
        rows = sorted(self.data["heard_or_translated"]["rows"], key=lambda r: r[2] - r[1])
        return change("Translation score into English, 0 to 100, higher is better", [(e(l), a, b) for l, a, b in rows], 100, "with the correct text", "with what the app heard", unit="", tone="w")

    def pic_verb(self):
        name = lambda g: f"{e(g.split(':')[0])}<small>{e(g.split(': ')[1])}</small>" if ":" in g else e(g)
        return bars("Points lost when a sentence is cut in three before it is translated", [(name(g), a, "w" if g.startswith("Verb last") else "") for g, a, _ in self.data["verb_cut"]["groups"]], 8, unit="")

    def pic_sixteen(self):
        results = [r["clear"] for k in ("into", "from") for r in self.data["sixteen_languages"][k]]
        count = lambda name: sum(r == name for r in results)
        fox, google = count("Firefox"), count("Google")
        parts = [(fox, "new", "clearly better with Firefox"), (len(results) - fox - google, "", "too close to call"), (google, "w", "clearly better with Google")]
        return units("Firefox against Google ML Kit, 16 languages to and from English", [p for p in parts if p[0]] , "One square is one direction, such as Japanese to English.")

    def pic_translators(self):
        """Only languages that all the shown translators were scored in, so the means can be compared."""
        models = [m for m in self.models.translators.values()]
        out = []
        for way, title in (("into_english", "Into English"), ("from_english", "From English")):
            have = [c for c in models[0]["languages"] if all(m["languages"].get(c, {}).get(way) is not None for m in models)]
            scores = [(self.models.link(m["id"]), round(sum(m["languages"][c][way] for c in have) / len(have), 1)) for m in models]
            best = max(v for _, v in scores)
            out.append(bars(f"{title}, mean of {len(have)} languages", [(n, v, "new" if best - v < 2 else "") for n, v in sorted(scores, key=lambda s: -s[1])], 100, unit="", cls="big"))
        return f'<div class="side">{"".join(out)}</div>'

    def pic_calm(self):
        return self.calm()[0]

    def pic_lines(self):
        return f'<div class="side">{"".join(self.calm())}</div>'

    def calm(self):
        names = {"1.6.1: Google's translator only": "LiveSub 1.6.1", "1.7.0: Google while speaking, VoxNexus at the end": "LiveSub 1.7.0", "Only finished sentences": "Finished sentences only", "1.7.1, Smooth: whole sentences, settled words after 3 seconds": "Smooth, since 1.7.1"}
        rows = self.data["changing_words"]["rows"]
        words = bars("Words that change after you have read them, per 100", [(names[n], c, "w" if c else "new") for n, c, _, _, _ in rows], 180, unit="")
        wait = bars("Wait for the first words", [(names[n], w, "w" if w else "new") for n, _, w, _, _ in rows], 6, unit=" s")
        return words, wait

    def pic_path(self):
        steps = [("Listen", "to the phone's sound or the microphone", ""), ("Clean", "if you switch on noise removal", "speech.html#noise"), ("Cut", "where the speaker pauses", "speech.html#pieces"), ("Hear", "each piece with a speech model", "speech.html"),
                 ("Join", "the pieces into whole sentences", "speech.html#again"), ("Translate", "with one of three translators", "translation.html"), ("Show", "at a pace you can read", "reading.html")]
        return '<ol class="path">' + "".join(f'<li>{f"<a href={chr(34)}{link}{chr(34)}>{name}</a>" if link else f"<b>{name}</b>"}<span>{what}</span></li>' for name, what, link in steps) + "</ol>"

    def pic_ranking(self, code):
        """A language page: every model that heard it, best first."""
        found = self.models.ranking.get(code, [])
        if len(found) < 2:
            return ""
        outside = lambda r: "" if r["in_app"] else "<small>not in the app</small>"
        return bars("Letters wrong with each model, the way the app uses it", [(self.models.link(r["id"]) + outside(r), r["letters"], "new" if r["place"] == 1 else "") for r in found], max(5, *(r["letters"] for r in found)))

    def pic_model(self, model):
        """A model page: every language it was tested in."""
        changed = before_and_after(model)
        two = len(model["languages"]) > 12
        if changed:
            return change("Letters wrong, best heard first", [(self.models.language_link(c), a, b) for c, a, b, _ in changed], scale([v for r in changed for v in r[1:3]]), "the raw model", "with my code" if model["status"] == "in the app" else "fed the app's way", two=two)
        rows = sorted(((c, x[model["as_in_app"]]["letters"]) for c, x in model["languages"].items()), key=lambda r: r[1])
        return bars("Letters wrong", [(self.models.language_link(c), v, "new") for c, v in rows], max(5, *(v for _, v in rows)))

    def tiles(self, model):
        """The numbers people ask for first."""
        phone, scores = model.get("on_phone"), [x[model["as_in_app"]]["letters"] for x in model["languages"].values()] if model["kind"] == "speech" else []
        facts = [("letters wrong, mean of its languages", f"{sum(scores) / len(scores):.1f}%")] if scores else []
        facts += [("languages tested", str(len(model["languages"]))), ("download", e(model.get("size") or f"{model['size_mb']} MB"))]
        if phone:
            facts.append(("memory on my phone", f"{phone['app']['memory_mb']} MB"))
        return '<dl class="tiles">' + "".join(f"<div><dt>{what}</dt><dd>{value}</dd></div>" for what, value in facts) + "</dl>"

    def mistakes(self, model):
        """Which of the three kinds of mistakes is the usual one."""
        scores = [x[model["as_in_app"]] for x in model["languages"].values()]
        mean = {k: round(sum(s[k] for s in scores) / len(scores), 1) for k in ("replaced", "missing", "extra")}
        top = max(mean.values())
        return bars("Of 100 letters, mean of its languages", [(name, mean[k], "w" if mean[k] == top else "") for k, name in (("replaced", "Heard as another letter"), ("missing", "Left out"), ("extra", "Added"))], max(4, top), unit="")
