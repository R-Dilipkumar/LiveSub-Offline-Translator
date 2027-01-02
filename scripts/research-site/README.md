# The research site

Makes [docs/research](../../docs/research), the tests behind LiveSub: [read it here](https://r-dilipkumar.github.io/LiveSub-Offline-Translator/research/).

```bash
python scripts/research-site/build.py
```

`pictures.py` draws the charts, `model_pages.py` and `language_pages.py` make a page for every model and language.

While `upcoming.json` exists, the next version's code is not on `main` yet. The lists of models and languages come from the app's code, so point to it: `LIVESUB_APP=FOLDER python scripts/research-site/build.py`.

It needs only Python 3, reads `docs/research/data/*.json` and `pages/*.html`, and writes `docs/research/*.html`. Don't edit those by hand.

**After every test or piece of research:** put the numbers into the data file, the words into the page, build, and check the page in a browser.

| File in `docs/research/data/` | What goes in |
|---|---|
| `cross_languages.json` | `scores[spoken][caption]` = one score per entry of `translators`, `null` if it can't do that pair |
| `random_sentences.json` | `rows`: `language`, `into` and `from` English, each with one score per translator |
| `phone_emulator.json` | `rows`: `what`, `emulator`, `phone`, `unit`, `note` |
| `mistakes.json` | what turned out wrong |
| `upcoming.json` | the next version of the app and the models only it has, while the site is ahead of the app. Delete it with the release |

`python scripts/research-site/import_results.py random FOLDER` and `... cross FOLDER` make two of them from raw test answers.
