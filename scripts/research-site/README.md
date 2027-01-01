# The research site

Makes [docs/research](../../docs/research), the tests behind LiveSub: [read it here](https://r-dilipkumar.github.io/LiveSub-Offline-Translator/research/).

```bash
python scripts/research-site/build.py
```

It needs only Python 3, reads `docs/research/data/*.json` and `pages/*.html`, and writes `docs/research/*.html`. Don't edit those by hand.

**After every test or piece of research:** put the numbers into the data file, the words into the page, build, and check the page in a browser.

| File in `docs/research/data/` | What goes in |
|---|---|
| `findings.json` | the main findings on the first page |
| `cross_languages.json` | `scores[spoken][caption]` = one score per entry of `translators`, `null` if it can't do that pair |
| `random_sentences.json` | `rows`: `language`, `into` and `from` English, each with one score per translator |
| `phone_emulator.json` | `rows`: `what`, `emulator`, `phone`, `unit`, `note` |
| `mistakes.json` | what turned out wrong |

`python scripts/research-site/import_results.py random FOLDER` and `... cross FOLDER` make two of them from raw test answers.
