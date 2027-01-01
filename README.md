<h1 align="center">LiveSub: Offline Translator</h1>

<p align="center">
  <b>Video in a language you don't understand? Get live subtitles on top of it, even offline.</b>
</p>

<p align="center">
  LiveSub is a free Android app for live subtitles and translation in 60 spoken and 68 subtitle languages.<br>
  It listens to the video, anime, stream or game playing on your phone, and shows what is said in your language.
</p>

<p align="center">
  <a href="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/releases/latest"><img src="https://img.shields.io/github/v/release/R-Dilipkumar/LiveSub-Offline-Translator?label=Download%20APK&amp;color=success&amp;style=for-the-badge" alt="Download APK"></a>
</p>

<p align="center">
  <img src="docs/images/live-subtitles.webp" width="820" alt="A film playing full screen on a phone. LiveSub's floating box hears the English line and writes the Spanish translation over the film.">
  <br>
  <sub><b>The film has no subtitles.</b> LiveSub hears the English and writes the Spanish live, in its own floating box.</sub>
</p>

<p align="center">
  <img src="docs/images/subtitles-only.webp" width="620" alt="The same film with only LiveSub's English line and Spanish translation showing, controls hidden.">
  <br>
  <sub>Double-tap to hide the controls, and only LiveSub's subtitles stay.</sub>
</p>

<p align="center">
  <b>Runs on your phone · No account · What is said is never sent to a server</b>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-yellow.svg" alt="License: MIT"></a>
  <a href="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/stargazers"><img src="https://img.shields.io/github/stars/R-Dilipkumar/LiveSub-Offline-Translator?style=social" alt="Stars"></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-10%2B-brightgreen.svg" alt="Android 10+"></a>
  <a href="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/actions/workflows/android-jvm-tests.yml?query=branch%3Amain"><img src="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/actions/workflows/android-jvm-tests.yml/badge.svg?branch=main&amp;event=push" alt="Tests"></a>
</p>

<p align="center">
  <sub>Film: <a href="https://mango.blender.org">Tears of Steel</a>, (CC) Blender Foundation, <a href="https://creativecommons.org/licenses/by/3.0/">CC BY 3.0</a>. LiveSub's subtitles added. Recorded on an Android emulator.</sub>
</p>

<p align="center">
  <sub>Latest release: <a href="https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/releases/latest">v1.8.0</a> — choose your translator, 68 languages · <a href="#new-in-180-choose-your-translator">What's new</a></sub>
</p>

## Why LiveSub

Most live-translation apps send your audio to a cloud service, only listen to the microphone, or show text inside their own app. Google's Live Translate only runs on some phones. LiveSub is different:

- **Subtitles over other apps.** A floating box on top of YouTube, games, podcasts and more.
- **Hears your phone's own audio**, not just the microphone.
- **Fully on the phone.** No account, no API key, no audio uploaded.
- **Fast or accurate, your choice.** Instant shows words while people speak; About 1 second waits for each phrase and gets far more right, with punctuation.
- **Works on any Android 10+ phone**, not only Pixels.
- **Free and open source** under the MIT license.

If LiveSub is useful to you, please give it a ⭐ — it helps others find it.

## Download

Get the latest APK from the [latest release](https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/releases/latest) (or browse [all releases](https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/releases)). Open it on your phone and allow installing from that source.

Test builds are signed with a debug key, so Android may warn that the developer is unknown.

**Upgrading from v1.2.0 or older:** from v1.2.1 the app has a new package name (`io.github.rdilipkumar.livesub`), so it installs as a separate app. Uninstall the old LiveSub first; downloaded models and history don't carry over.

## How to use

1. **Pick languages.** On the **Translate** tab, choose the language that is **spoken** (or Auto-Detect) and the language you want to read. Only languages a speech model can really hear are offered as spoken languages.
2. **Follow the big button.** While something is missing, it offers the next step: getting a speech model that understands your language, then the translation pack (about 30 MB each; English is built in). You can also choose a model yourself in the **Models** tab; it lists the ones for your language first. If another model hears the language you picked clearly better, LiveSub says so under the speech model, and the **Models** tab marks the best one for it. For Japanese, Chinese or Korean, **SenseVoice** is the most accurate.
3. **Choose what to listen to:** **Phone audio** (videos, games, other apps) or **Microphone**.
4. **Start.** Press **Start subtitles** and allow audio capture when Android asks. The floating subtitles open by themselves (you can turn that off in Settings).
5. **Use the floating subtitles.** Drag the top bar to move them, drag the corner to resize, and double-tap to hide the controls. The sliders icon sets text size, lines (up to 8), how far back you can scroll, style and theme.

**Preferred latency** (Settings): **Instant** uses a streaming model, so words appear while spoken. **About 1 second** uses a whole-phrase model: text appears sentence by sentence, usually within a few seconds, with punctuation and far fewer mistakes. Each latency keeps its own model.

**Background noise removal** (Settings): cleans crowd, street and other background sound out of the audio before speech is recognized. **Normal** is the default; try **Strong** for loud backgrounds, or **Off** to compare. The first Start downloads its small model (0.5 MB).

Some apps don't let other apps hear them (Netflix and other protected video, for example), and Android never shares the audio of phone or internet calls. LiveSub then receives only silence and says so. For a call on loudspeaker, use the microphone.

## Features

- **Captures app audio or the microphone.** Internal capture uses Android's audio playback capture (Android 10+).
- **Two kinds of speech recognition** from Sherpa-ONNX:
  - **Instant:** streaming models; words appear while they are spoken.
  - **About 1 second:** speech is cut into pieces at sentence breaks (judged from the speaker's own rhythm) or, in long non-stop speech, at a gap between words; how long a piece may get depends on how fast the model runs on your phone. A stronger model (SenseVoice, Moonshine, Parakeet, GigaAM, Omnilingual or Whisper) recognizes each piece in the background, with punctuation. A translated draft shows right away; the whole sentence replaces it when complete. Music and laughter are ignored, and the model can be locked to the spoken language.
- **Bring your own Vosk model:** import a Vosk ZIP from the phone for a language the built-in list lacks (see [Speech models](#speech-models)).
- **Whole-sentence translation:** pieces split by short pauses are joined before translating, so meaning isn't cut in half.
- **On-device translation** into 68 languages, with automatic detection of the spoken language. Three translators: **VoxNexus**, **Firefox's models** and **Google ML Kit**. Pick **Best** or one of them in **Models → Translation** or on the home screen. Speech is understood in 60 languages (see [Translators](#translators) and [Languages](#languages)).
- **Tells you what it heard:** with Auto-Detect, once a few lines in a row are in the same language, LiveSub names it and offers to pick it. It never switches by itself, and it still shows the last heard language after Stop.
- **Remembers your languages:** the spoken and subtitle languages you pick stay set the next time you open the app.
- **Floating subtitles** over any app, in three styles:
  - **Roll-up:** sentences follow each other and roll up, word by word at an easy pace, so a bigger window shows more text; scroll back to reread, and it returns to live by itself.
  - **Movie:** whole cards that stay long enough to read.
  - **Live:** one line rewritten as words arrive.
  Drag the corner to resize it (sideways for width, up or down for up to 8 lines); the letters keep their size and the text fills the window. You can also choose how many past subtitles you can scroll back to (10–200), and change text size, text position, background (down to none, so only the outlined letters show) and themes. Arabic and other right-to-left languages sit on the right by themselves; Text position can also force Left, Center or Right. Double-tap hides the controls.
- **Smooth or fast** (Settings → Show the translation): **Smooth** shows whole sentences, so the words you have read hardly ever change; a long sentence starts with the words that have settled. **Fast** shows the translation while people are still speaking, and its words can change until the sentence is finished.
- **A box that grows** (Settings → Grow with the text): with more text it gets up to four lines longer at the bottom, then short again; the lines you are reading stay in place.
- **Live feed and history** in the app, saved on the phone. Tap a line to copy it. A deleted line can be brought back with Undo, and clearing all history asks first.
- **Downloads that survive interruptions:** a dropped connection continues where it stopped, also after closing the app.
- **App in English or Russian**, by the phone's language or your choice in Settings. This is separate from the spoken and subtitle languages.
- **Quick Settings tile** to start and stop without opening the app.
- **Background noise removal** before speech recognition (GTCRN speech-enhancement model, 0.5 MB): Off, Normal or Strong.
- **Audio clean-up tuned for speech**: rumble filter, a boost for quiet or husky voices, and an optional noise gate.
- **Simple settings** for subtitles, plus **Developer settings** for recognition tuning (pause length, restart timing, shortest sentence, handling of one-character results) and a recorder that saves exactly what the speech engine hears.

## New in 1.8.0: choose your translator

```text
 /\   /\
(  o.o  )   The fox has arrived.
 \  ^  /
  `---`
```

- **Firefox's translation models**, made by Mozilla, now work in LiveSub: 57 languages plus English, quick and light, one pack per language for both directions.
- **You choose:** VoxNexus, Firefox or Google, or **Best**, which uses the best one you have for each language. Pick it on the home screen or in Models. The home screen shows only the translators that have your languages, and one tap switches or downloads.
- **Nine more subtitle languages:** Malayalam, Serbian, Bosnian, Basque, Azerbaijani, Uyghur, Khmer, Burmese and Traditional Chinese.
- **Four more spoken languages:** Malayalam, Serbian, Azerbaijani and Burmese.
- **The language list tells you more:** which speech models hear a language, and which translators have it.

## New in 1.7.1: subtitles that hold still

- **Words you have read hardly ever change.** Before, a translation could be rewritten several times while someone was speaking. Now whole sentences are shown, and a long one starts with the words that have settled. This is the new default with the "About 1 second" models. Prefer speed? Choose **Fast** in Settings → Show the translation.
- **The box grows with the text.** A long sentence makes it longer at the bottom, and the lines you are reading stay where they are. You can switch this off in Settings → Grow with the text.
- **More room to read:** more space between and around the lines, and long sentences come in at a calmer pace.

## New in 1.7.0: the biggest leap in translation yet

**Translation quality is greatly improved.** Lines are more meaningful than in any version before.

With the "About 1 second" models that write punctuation, such as SenseVoice and Parakeet, LiveSub now listens to the whole sentence, so it understands more and translates it better.

For even better translations, open **Models** and get the new **VoxNexus** model (384 MB). It runs on your phone and covered 30 languages at launch (now 32 with Khmer and Burmese); your next Start uses it.

**The subtitles are new too, and easy on your eyes.** Words flow in one by one at a steady pace, lines glide up instead of jumping, and text stays long enough to finish reading it, even in a fast conversation.

## A note from the developer

Hey everyone! I just found some new translation models, so I'm trying them out. To be clear, I didn't build any of these models: LiveSub runs on open models that other people made and shared. If time allows, I may build one of my own someday, because I'd love to add my native language too.

If something doesn't work, feel free to [drop an issue](https://github.com/R-Dilipkumar/LiveSub-Offline-Translator/issues). I read them, and I'll try to fix things and make LiveSub better for everyone. See you guys!

## Speech models

All models come from the official [Sherpa-ONNX model release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models) and are downloaded inside the app. Sizes are download sizes.

**Instant** (streaming, words appear while spoken)

| Model | Languages | Download | Notes |
|---|---|---|---|
| Multilingual | Japanese, Chinese, English, Russian, Arabic, Thai, Vietnamese, Indonesian | 247 MB | Switches language automatically |
| Kroko English, French, German | One language each | 55 MB each | Punctuation and capitals |
| Kroko Spanish | Spanish | 119 MB | Punctuation and capitals |
| X-ASR Chinese | Chinese with English | 128 MB | Punctuation |
| Vosk Russian | Russian | 86 MB | |
| Vosk Bengali | Bengali | 83 MB | |

**About 1 second** (whole phrases, most accurate)

| Model | Languages | Download | Notes |
|---|---|---|---|
| SenseVoice | Japanese, Chinese, English, Korean, Cantonese | 155 MB | Best for anime and dramas; ignores music and laughter |
| Moonshine | English, Spanish, Arabic, Vietnamese, Ukrainian, Korean (one model each) | 47–114 MB | Small and fast |
| Parakeet v3 | 24 European languages | 465 MB | NVIDIA, punctuation and capitals |
| GigaAM v3 | Russian | 162 MB | |
| Omnilingual | 57 languages, from Hindi, Tamil and Telugu to Persian, Hebrew and Swahili | 279 MB | Meta; no punctuation, numbers as words |
| Whisper Base | 12 languages | 198 MB | Punctuation |
| Whisper Small | 17 languages | 610 MB | More accurate than Base, but too slow for live speech on many phones |

### Translators

These are translation models, not speech models. Find them in the Models tab under **Translation**.

| Translator | Languages | What you download |
|---|---|---|
| VoxNexus | 32 | One download (384 MB) for all of them. Best for whole sentences |
| Firefox's models, by Mozilla | 58, English included | A pack per language, for both directions. English is built in |
| Google ML Kit | 59 | A pack per language, about 30 MB. English is built in |

**Best** uses the best one you have for each line: VoxNexus for whole sentences, then Firefox, then Google. You can also pick one of the three. The home screen shows only the translators that have your two languages: one tap switches, or downloads what is missing. If the one you picked doesn't have a language, another one helps out.

**VoxNexus** works between any two of its 32 languages: Arabic, Bengali, Burmese, Chinese, Czech, Dutch, English, French, German, Gujarati, Hebrew, Hindi, Indonesian, Italian, Japanese, Khmer, Korean, Malay, Marathi, Persian, Polish, Portuguese, Russian, Spanish, Tagalog, Tamil, Telugu, Thai, Turkish, Ukrainian, Urdu and Vietnamese. It is made for finished sentences. Firefox or Google translate most of the words shown while someone is speaking, and any line VoxNexus can't finish in time. It needs about 700 MB of free memory while you listen, so on a phone with little memory LiveSub stays with the language packs and tells you.

**Firefox's models** work on 64-bit ARM phones only, which nearly all phones are. Between two languages other than English they go through English.

### Languages

A model's own language list says what it was trained on, not what it gets right. So each model was tried on 15 real recordings per language, cut into short pieces the way the app does, and only languages with at most about a quarter of the letters wrong are offered.

- **Spoken:** 60 languages. The most accurate are the ones with a model of their own above and the large European ones. Small languages that only Omnilingual hears come out rougher.
- **Heard through Omnilingual, new:** Azerbaijani, Burmese, Malayalam and Serbian.
- **Subtitles:** 68 languages: the 59 that Google ML Kit translates, and Azerbaijani, Basque, Bosnian, Burmese, Chinese (Traditional), Khmer, Malayalam, Serbian and Uyghur. Burmese and Khmer need VoxNexus. The other seven of these need Firefox's models.
- **Subtitles only:** Irish, Urdu, Bosnian and Khmer (every model gets too much wrong), and Haitian Creole, Basque and Uyghur (not tested with recordings). Chinese (Traditional) is a way of writing, so it is for subtitles.

About-1-second models also download the Silero speech detector (under 1 MB).

**Your own Vosk model.** Any [Vosk model](https://alphacephei.com/vosk/models) can be imported from a ZIP on the phone: **Models → Vosk models → Import Vosk ZIP model**. Download the ZIP in a browser first; the import itself stays on the phone. This covers languages the list above doesn't, and is another choice for the ones it does. Pick a small model; the big ones are built for servers and need gigabytes of memory. A Vosk model only hears its own language (LiveSub reads it from the file name and selects it), and it ignores the latency setting. The Vosk engine adds about 11 MB to the app. If an imported model crashes the app while loading, LiveSub switches it off on the next start and keeps its files, so you can delete it or try it again. Vosk models carry their own licenses (most are Apache-2.0), listed on the Vosk page.

| License | Models |
|---|---|
| Apache-2.0 | Multilingual, X-ASR Chinese, Vosk Russian, Vosk Bengali, Omnilingual |
| CC-BY-SA (Kroko community) | Kroko English, Spanish, French, German |
| FunASR model license | SenseVoice |
| Moonshine Community License | Moonshine. The Japanese, Chinese, Spanish, Arabic, Vietnamese, Ukrainian and Korean models are for non-commercial use only |
| CC-BY-4.0 | Parakeet v3 |
| MIT | GigaAM v3, Whisper, Silero speech detector, GTCRN noise remover |
| [VoxNexus MT Community License 1.0](https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B/blob/main/LICENSE) and [Gemma Terms](https://ai.google.dev/gemma/terms) | VoxNexus. Free for personal and other non-commercial use; businesses must register with VoxNexus first, and above USD 1,000,000 a year need its paid license |
| [MPL-2.0](https://github.com/mozilla/translations) | Firefox's translation models, by Mozilla |

Big models such as Parakeet v3 and Whisper Small can take a few minutes to unpack after downloading; the Models screen shows the progress.

Translation packs are Google ML Kit models, about 30 MB each. They download from Google's servers, so a network that blocks Google stops them; after 4 minutes without finishing, the app stops trying and says so.

Firefox's models download from Mozilla's public storage over HTTPS. Each file is checked by SHA-256 before it is used.

## How it was tested

Every model in the app was measured first: with recordings in many languages, cut the way the app does it, and with three translators side by side. The numbers, the recordings and the mistakes are on the [LiveSub research site](https://r-dilipkumar.github.io/LiveSub-Offline-Translator/research/).

## How it works

```mermaid
flowchart LR
    A[App audio or mic] --> B[16 kHz resampling,<br/>noise removal, clean-up]
    B --> C1[Instant:<br/>streaming recognizer]
    B --> C2[About 1 second:<br/>speech detector +<br/>whole-phrase model]
    C1 --> S[Whole sentences]
    C2 --> S
    S --> D[Ordered translation queue<br/>VoxNexus, Firefox, ML Kit]
    D --> E[Floating subtitles]
    D --> F[Live feed and history]
```

- **Capture** (`service/AudioCaptureService.kt`): a foreground service reads audio, converts it to 16 kHz mono with an anti-aliasing resampler, removes background noise first (`audio/NoiseReducer.kt`), then applies the optional filter, boost and gate. It also forwards recognized speech to the translator and saves finished lines to history.
- **Recognition** (`asr/`):
  - `SpeechRecognizerEngine.kt` runs the chosen model and emits draft and finished sentences in order. Instant models use the streaming recognizer; About-1-second models use `OfflinePhraseRecognizer.kt` (Silero speech detector plus a whole-phrase model).
  - `SentenceAssembler.kt` joins pieces into sentences (a piece in another alphabet starts a new one), and `NoiseTextFilter.kt` drops text that is really music or noise.
  - `ModelManager.kt` downloads, installs (only when complete) and selects models; each model lives in its own folder.
- **Translation** (`translate/`): one ordered queue with a time limit, the heard language (checked against the text's alphabet) or ML Kit language detection for Auto-Detect, and clear messages when a language pack is missing. `TranslatorChoice.kt` decides whether VoxNexus, Firefox's models or ML Kit does a line. When one can't do it in time, the next one takes it.
- **Display** (`overlay/`, `ui/`): the overlay service and the app read the same results; older or out-of-order results are ignored. `overlay/SubtitlePager.kt` times Movie-style cards.

## Building

Requirements: JDK 17+, Android SDK (platform 36.1, build-tools 36.0.0). Android Studio is optional.

```bash
git clone https://github.com/R-Dilipkumar/LiveSub-Offline-Translator.git
cd LiveSub-Offline-Translator
```

Create `local.properties` with `sdk.dir=<path to your Android SDK>`. Debug builds are signed with `debug.keystore` in the project root if it exists (it is not in the repository); otherwise Android's default debug key is used. To make one: `keytool -genkeypair -keystore debug.keystore -alias androiddebugkey -storepass android -keypass android -keyalg RSA -validity 10000 -dname "CN=Android Debug"`.

```bash
./gradlew :app:assembleGithubDebug                # app/build/outputs/apk/github/debug/app-github-debug.apk
./gradlew :app:testGithubDebugUnitTest            # unit tests
./gradlew :app:connectedGithubDebugAndroidTest    # UI tests: emulator only, see below
```

There are two versions: `github` updates itself from the releases here, `play` leaves that out because Google Play does not allow it.

Run the UI tests on an emulator with no phone connected. Gradle uninstalls the app when they finish, and with it all models and history; the tests themselves skip real phones.

`./gradlew :app:assembleGithubRelease` makes a smaller, faster build. It reads `KEYSTORE_PATH`, `STORE_PASSWORD` and `KEY_PASSWORD` from environment variables; without them it is signed like the debug build. `python scripts/release.py` builds a whole release: the APK, the small patches from the last releases, and `update.json`.

What was said is not written to the system log, and the app logs only warnings and errors. To see everything while debugging, run `adb shell setprop log.tag.LocalTranslatorEngine DEBUG` before opening the app (and the same for `SpeechRecognizerEngine`, `OfflinePhraseRecognizer` and `AudioCaptureService`).

## Permissions

| Permission | Why |
|---|---|
| Record audio | Capture app audio or the microphone |
| Display over other apps | Show the floating subtitles |
| Foreground service (media projection, microphone, data sync) | Keep capturing while you use other apps, and finish a model download in the background |
| Notifications | Show the capture notification and errors |
| Internet | Download speech models and translation packs, and look for a new version |
| Install apps (asked only when you tap Update) | Install LiveSub's own small updates; without it, updates open in the browser |

## Privacy

- Audio, transcripts and translations are processed on the phone and are not uploaded.
- When you open the app, it asks GitHub for the number of the latest version and offers an update if there is one. **Update** downloads only what changed, usually a few MB, and Android asks you before installing it. **Download from GitHub** gets the whole app in your browser. Both keep your models, settings and history. Nothing about you or what you listen to is sent; like any website, GitHub sees your IP address. Without internet, nothing happens and the app works as usual.
- The internet is used to download models (HTTPS only) and language packs: speech models and VoxNexus from GitHub, Firefox's models from Mozilla's public storage, and Google's packs from Google. Like any server, these see your IP address and which file you ask for. The app has no cloud or analytics SDKs of its own.
- On Android 10 only, Google's translator writes the sentences it translates to the phone's system log, which other apps can't read but a bug report contains. Newer versions let LiveSub switch that off, and it does.
- Google ML Kit may send anonymous usage statistics to Google, as described in its terms.
- History is stored on the phone until you clear it. It is left out of Android cloud backups (a phone-to-phone transfer brings it to your new phone). Downloaded and imported models and recorded debug audio are left out of backups and transfers.

## Contributing

Bug reports and pull requests are welcome. Please run `./gradlew :app:testGithubDebugUnitTest` before opening a pull request; GitHub runs it again, and builds the app, on every pull request.

Texts live in `app/src/main/res/values/strings.xml` (English) and `values-ru/` (Russian). A new text needs both, or a test fails.

Thanks to [zibul444](https://github.com/zibul444) for the Russian translation, the app language setting, the clearer subtitle background and the automatic checks, and to [Soebb](https://github.com/Soebb) for importing Vosk models.

## License

LiveSub's code is released under the [MIT License](LICENSE). Speech models and translation packs are downloaded separately and keep their own licenses (see [Speech models](#speech-models)).

LiveSub uses these open-source libraries:
- [Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0) with ONNX Runtime (MIT).
- [Eigen](https://eigen.tuxfamily.org) (MPL-2.0), [JSON for Modern C++](https://github.com/nlohmann/json) (MIT) and [utf8proc](https://github.com/JuliaStrings/utf8proc) (MIT), inside the library that runs VoxNexus.
- [Foxlet Translate](https://github.com/yinvoke/foxlet-translate) 0.5.0 (MIT), with Mozilla's [Bergamot](https://github.com/mozilla/translations) engine (MPL-2.0), runs Firefox's models. The notices of the parts inside it, and where to get the source, are in [app/src/main/assets/licenses](app/src/main/assets/licenses).
- AndroidX, Jetpack Compose, Room, DataStore, Kotlin coroutines, OkHttp and Apache Commons Compress (Apache-2.0).
- Translation and language detection use [Google ML Kit](https://developers.google.com/ml-kit/terms), under Google's ML Kit terms.

The optional translator is Powered by VoxNexus. Gemma is provided under and subject to the Gemma Terms of Use found at gemma.ai/resources/terms.
