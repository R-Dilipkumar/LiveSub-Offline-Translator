# Model tests

Runs every speech and translation model on the same recordings and sentences, counts the mistakes, and writes one note per model and one note that says which model is best for which language. The [research site](https://r-dilipkumar.github.io/LiveSub-Offline-Translator/research/) shows the same numbers.

```
recordings + model  ->  docs/research/data/models/<id>.json  ->  one note per model
what our code adds  ->  docs/research/data/around_models.json ->  which model for which language
                                                              ->  the website
```

Only the JSON files are ever changed by hand or by a test. The notes and pages are made from them, so they always agree.

## Setup

```bash
python -m venv test-files/model-tests/venv
test-files/model-tests/venv/Scripts/pip install sherpa-onnx numpy
python scripts/model-tests/get_recordings.py
```

`get_recordings.py` needs ffmpeg and fetches 20 to 30 sentences in 59 languages from [FLEURS](https://huggingface.co/datasets/google/fleurs) (CC BY 4.0), always the same ones. Recordings and models stay in `test-files/`, outside the repository.

## A new speech model

1. Put its files into `test-files/model-tests/models/<folder>/`.
2. Add an entry to `speech_models.py`: how to load it, its languages, licence and size.
3. Run it, then make the notes and the site:

```bash
test-files/model-tests/venv/Scripts/python scripts/model-tests/speech.py NEW_MODEL
test-files/model-tests/venv/Scripts/python scripts/model-tests/speech.py --speed
python scripts/model-tests/report.py
python scripts/research-site/build.py
```

Nothing else may run during `--speed`. A model that only runs in another program can hand in what it heard: see `--heard` in `speech.py`, and `tinyasr.mjs` as an example.

## A new translator

See the top of `translation.py`: it translates two fixed sets of sentences, then `translation.py NEW_MODEL` scores the answers.

## When the app's code around a model changes

Change the row in `docs/research/data/around_models.json` (setting, history, effect), run the model again if this test covers it, then `report.py` and `build.py`.

## How a model is tested

| Mode | What the model gets |
|---|---|
| `whole` | the whole sentence at once: the best it can do |
| `pieces` | cut at the quietest moment 3 to 5 seconds in: the raw model with live speech |
| `sentence` | each piece together with the unfinished sentence before it: what the app does for models with punctuation |
| `context` | each piece with the 3 seconds before it: what the app does for Omnilingual |
| `long` | pieces of 6 to 8 seconds with the 2 seconds before: an idea being tested |
| `live` | small steps, for live models |

The rules for "best" are at the top of `ranking.py`.

**What this doesn't show:** the recordings are clean read-aloud sentences. Films, music, noise and people talking over each other are harder. Speed is measured on a PC.

## On a phone

`phone/PhoneModelTest.kt` runs a model through the app's own code at the speed of real speech. Copy the two files of `phone/` ending in `.kt` into `app/src/androidTest/java/com/example/`, give the app another `applicationId` ending in `.modeltest` (so an installed LiveSub stays untouched), build `assembleGithubDebug` and `assembleGithubDebugAndroidTest`, install both, then see `phone/phone.py`. Don't commit those changes.

## The app's suggestions

`app_table.py APP_FOLDER` writes the results into `SpeechAccuracy.kt`, which decides when the app suggests a better model.
