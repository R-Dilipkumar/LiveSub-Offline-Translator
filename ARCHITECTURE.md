# How LiveSub works

LiveSub hears the phone's sound or the microphone, turns speech into text, translates it, and shows it as subtitles over any app. Everything runs on the phone. The code is one Android app in Kotlin, in `app/src/main/java/com/example/`.

## From sound to subtitle

1. **Start** ([service/AudioCaptureService.kt](app/src/main/java/com/example/service/AudioCaptureService.kt)): `onStartCommand` opens the recording (`AudioInput`), loads the speech model and starts an `AudioReader`.
2. **Clean the sound** ([audio/AudioReader.kt](app/src/main/java/com/example/audio/AudioReader.kt)): `read` runs on its own thread: 16 kHz mono, background noise removed (`NoiseReducer`), then rumble filter, voice boost and noise gate (`VoiceIsolationProcessor`).
3. **Recognize** ([asr/SpeechRecognizerEngine.kt](app/src/main/java/com/example/asr/SpeechRecognizerEngine.kt)): `feedAudioSamples` hands the sound to the loaded `RecognizerSession`:
   - `StreamingSession`: "Instant" (`RecognitionMode.SPEED`), words while they are spoken.
   - `PhraseSession`: "About 1 second" (`RecognitionMode.ACCURACY`). `SpeechCutter` finds speech and cuts it at pauses, `OfflinePhraseRecognizer` recognizes each piece.
   - `VoskSession`: a model the user imported.
4. **Make lines** ([asr/SpeechLines.kt](app/src/main/java/com/example/asr/SpeechLines.kt)): joins pieces into sentences, drops noise, and sends drafts and finished lines to `utteranceFlow`.
5. **Translate** ([service/SpeechPipeline.kt](app/src/main/java/com/example/service/SpeechPipeline.kt)): passes them to `LocalTranslatorEngine.translateText` and saves finished translations to the history. [translate/TranslatorChoice.kt](app/src/main/java/com/example/translate/TranslatorChoice.kt) says which translator does a line: the one the user picked, or the best one that is there (VoxNexus, then Firefox, then ML Kit). If one lacks a language or its files, or isn't ready in time, the next one takes the line. VoxNexus does finished lines (`SentenceTranslator`), Firefox's models run in `FirefoxTranslator`. With `TranslationPace.SMOOTH`, `SteadyWords` lets drafts through only as far as two translations in a row agree, and VoxNexus goes on from those words, so nothing that was read changes.
6. **Show** ([overlay/FloatingSubtitleService.kt](app/src/main/java/com/example/overlay/FloatingSubtitleService.kt)): `feedWindow` gives translations to the floating window (`SubtitleOverlay`). The app's own screen shows them too (`LiveFeed`).

## The parts

| Folder | Job |
|---|---|
| `service/` | Listening in the background, the process-wide engines (`SharedEngines`), the Quick Settings tile, notifications. |
| `audio/` | Reading and cleaning sound. |
| `asr/` | Speech models (list, download, choice, crash guard) and recognition. |
| `text/` | Which writing system a text is in. |
| `translate/` | The three translators and the choice between them, language detection and language packs. |
| `overlay/` | The floating window: position, size, settings, and paging of movie-style subtitles. In the Roll-up style it gets longer at the bottom with the text (`WindowGrowth` in `ui/components/`), so the lines being read stay in place. |
| `ui/` | The app's screens and the drawing of subtitles. Screens talk only to `AudioTranslatorViewModel` (the update question to `UpdateViewModel`). |
| `data/` | Saved settings (`SettingsRepository`) and history (Room). |
| `i18n/` | The app's own language. |
| `app/src/github/` | The updater, only in the GitHub version. `app/src/play/` leaves it out, because Google Play forbids it. |

## Speech models

- **Add one:** add an `AsrModelConfig` to `ModelCatalog.models` ([asr/ModelCatalog.kt](app/src/main/java/com/example/asr/ModelCatalog.kt)) and its text to `strings.xml` (English and Russian). It must come from `RELEASE_URL`, and there is one Instant model per language (`ModelSelectionTest` checks both). A new kind of model also needs a branch in `RecognizerLoader`.
- **Install:** `ModelInstaller.downloadAndInstall` downloads and unpacks into a side folder, tries the model, and only then moves it into place.
- **Broken model:** the native library ends the whole process when a file is bad, and Kotlin can't catch that. So `ModelTrialService` tries each new model in a process of its own: if that dies, the model isn't installed, `TrialRecords` remembers the file and the user sees why. If an installed model ends the app while it loads or recognizes for the first time, `LoadCrashGuard.removeModelThatCrashed` removes it at the next start. (An imported Vosk model is only switched off, and a model that Android closed the app over for memory is kept.) A crash later than that isn't caught.

## The downloadable translator

`VoxNexusModel` ([translate/VoxNexusModel.kt](app/src/main/java/com/example/translate/VoxNexusModel.kt)) is a `DownloadableModel` like the speech models, so it shares their installer, trial and crash guard. `VoxNexusLoader` decides if it may be loaded, and tells the user when it can't. No sherpa-onnx release can run it yet, so `app/src/main/jniLibs/*/libsherpa-onnx-mt.so` holds only that part of the library. `scripts/translator-library/build.sh` builds it from one fixed commit, for the `libonnxruntime.so` that the app already has, with one addition of ours (`target-prefix.patch`): a translation can be made to go on from given words. If the sherpa-onnx package changes, build it again for the new version, or drop it once a release contains machine translation.

## Research site

[docs/research](docs/research) is the [public research site](https://r-dilipkumar.github.io/LiveSub-Offline-Translator/research/), made by [scripts/research-site](scripts/research-site/README.md). Every new test or piece of research updates it.

## Firefox's models

- **Add one:** add one line to [firefox-models.tsv](app/src/main/assets/firefox-models.tsv), tab-separated: id (like `sv-en`), folder on Mozilla's storage, download bytes, then "name size SHA-256" of each unpacked file. A language the app doesn't know yet also goes into `Languages.kt`, and an id that differs from the app's code into `FirefoxCatalog`.
- **Install:** `FirefoxPacks` downloads into a side folder, checks every file's SHA-256, and only then moves it into place.
- **Engine:** `libfoxlet.so` from Foxlet Translate, for 64-bit ARM only. `FirefoxLoader` loads it under the crash guard.

## Updates (GitHub version)

`scripts/release.py` makes the APK, patches from the last releases and `update.json`, with the changes from `scripts/whats-new.txt` for the update box. `UpdateViewModel` looks for a newer release, downloads the patch, and `rebuildApk` turns the installed APK into the new one. Its SHA-256 must match before `UpdateSession` hands it to Android, which asks the user. The box also offers the full APK in the browser; without a matching patch, or if the patch turns out wrong, that is the only button. After a lost connection the small update can be tried again. Whatever fails, the installed app stays as it is.

## Never change

The app ID, signing key, service and activity names, setting names in quotes, database tables, model folder names and the release file name `LiveSub-v<version>.apk`: they are on people's phones.
