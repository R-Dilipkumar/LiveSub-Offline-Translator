"""The speech models the kit knows. A new one: put its files into test-files/model-tests/models/<folder>, add an entry, run speech.py.

`modes`: how it is tested.
  whole    each sentence at once: the best it can do
  pieces   cut at the quietest moment 3 to 5 seconds in, like live speech in the app
  context  pieces, with the 3 seconds before each one heard again (the app does this for Omnilingual)
  long     pieces of 6 to 8 seconds, with the 2 seconds before each one heard again
  sentence each piece heard together with the unfinished sentence before it (the app does this for models with punctuation)
  live     fed in small steps, as a live model hears it

`as_in_app`: the mode that comes closest to what the app does; the ranking uses this one.
`longest_sentence`: seconds of sound the app hears again in "sentence" mode. 15, or less if that takes the phone over 2 s.
`missing`: what has to happen before the app could use the model.
`phone`: share of real time on a POCO X7 Pro, where it was measured.
"""
import sherpa_onnx

from common import WORK

THREADS = 2
MODELS = WORK / "models"


def find(folder, name):
    return str(next((MODELS / folder).rglob(name)))


def nemo_transducer(folder):
    return sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=find(folder, "encoder.int8.onnx"), decoder=find(folder, "decoder.int8.onnx"), joiner=find(folder, "joiner.int8.onnx"),
        tokens=find(folder, "tokens.txt"), num_threads=THREADS, model_type="nemo_transducer")


def omnilingual(language):
    return sherpa_onnx.OfflineRecognizer.from_omnilingual_asr_ctc(
        model=find("omnilingual", "model.int8.onnx"), tokens=find("omnilingual", "tokens.txt"), num_threads=THREADS)


def sensevoice(language):
    return sherpa_onnx.OfflineRecognizer.from_sense_voice(
        model=find("sensevoice", "model.int8.onnx"), tokens=find("sensevoice", "tokens.txt"), num_threads=THREADS, use_itn=True, language=language)


def whisper_small(language):
    return sherpa_onnx.OfflineRecognizer.from_whisper(
        encoder=find("whisper_small", "small-encoder.int8.onnx"), decoder=find("whisper_small", "small-decoder.int8.onnx"),
        tokens=find("whisper_small", "small-tokens.txt"), num_threads=THREADS, language=language, task="transcribe")


def indicconformer(language):
    name = "sherpa.int8.onnx" if (MODELS / "indic" / language / "sherpa.int8.onnx").exists() else "model.int8.onnx"
    return sherpa_onnx.OfflineRecognizer.from_nemo_ctc(
        model=find(f"indic/{language}", name), tokens=find(f"indic/{language}", "tokens.txt"), num_threads=THREADS)


def whisper_base(language):
    return sherpa_onnx.OfflineRecognizer.from_whisper(
        encoder=find("whisper_base", "base-encoder.int8.onnx"), decoder=find("whisper_base", "base-decoder.int8.onnx"),
        tokens=find("whisper_base", "base-tokens.txt"), num_threads=THREADS, language=language, task="transcribe")


def gigaam(language):
    return sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=find("gigaam", "encoder.int8.onnx"), decoder=find("gigaam", "decoder.onnx"), joiner=find("gigaam", "joiner.onnx"),
        tokens=find("gigaam", "tokens.txt"), num_threads=THREADS, model_type="nemo_transducer")


def transducer(folder, encoder, decoder, joiner, model_type=""):
    return sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=find(folder, encoder), decoder=find(folder, decoder), joiner=find(folder, joiner), tokens=find(folder, "tokens.txt"), num_threads=THREADS, model_type=model_type)


def moonshine(language):
    folder = f"moonshine_{language}"
    return sherpa_onnx.OfflineRecognizer.from_moonshine_v2(
        encoder=find(folder, "encoder_model.ort"), decoder=find(folder, "decoder_model_merged.ort"), tokens=find(folder, "tokens.txt"), num_threads=THREADS)


def zipformer(folder, encoder="encoder.onnx", decoder="decoder.onnx", joiner="joiner.onnx"):
    return sherpa_onnx.OnlineRecognizer.from_transducer(
        encoder=find(folder, encoder), decoder=find(folder, decoder), joiner=find(folder, joiner), tokens=find(folder, "tokens.txt"), num_threads=THREADS)


def multilingual(language):
    part = "epoch-75-avg-11-chunk-16-left-128"
    return zipformer("multilingual", f"encoder-{part}.int8.onnx", f"decoder-{part}.onnx", f"joiner-{part}.int8.onnx")


def nemotron(language):
    return sherpa_onnx.OnlineRecognizer.from_transducer(
        encoder=find("nemotron", "encoder.int8.onnx"), decoder=find("nemotron", "decoder.int8.onnx"), joiner=find("nemotron", "joiner.int8.onnx"),
        tokens=find("nemotron", "tokens.txt"), num_threads=THREADS)


EUROPE = "bg cs da de el en es et fi fr hr hu it lt lv mt nl pl pt ro ru sk sv uk".split()

IN_APP = "in the app"
TESTED = "tested, not in the app"

SPEECH_MODELS = {
    "omnilingual": dict(
        name="Omnilingual 300M v2", maker="Meta", link="https://github.com/facebookresearch/omnilingual-asr", licence="Apache-2.0", size_mb=279, status=IN_APP,
        about="One small model for over 1,600 languages. It can't be told which language to expect.",
        load=omnilingual, modes=["whole", "pieces", "context", "long"], as_in_app="context", punctuation=False, phone="0.39 to 0.45",
        languages="ar bg bn cs da de el en es fa fi fr gu he hi hr hu id it kn ko ml mr nl no pl pt ro ru sr sv ta te th tr uk ur vi af az be ca cy et gl is ka lt lv mk ms mt my sk sl sw tl".split()),
    "parakeet-v3": dict(
        name="Parakeet TDT 0.6B v3", maker="NVIDIA", link="https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3", licence="CC-BY-4.0", size_mb=465, status=IN_APP,
        about="The app's model for European languages.",
        load=lambda language: nemo_transducer("parakeet_v3"), modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages=EUROPE),
    "parakeet-ultra": dict(
        name="Parakeet TDT 0.6B Ultra", maker="Moondream", link="https://huggingface.co/moondream/parakeet-ultra", licence="CC-BY-4.0", size_mb=465, status=TESTED,
        missing="Nothing: it comes with the next version of the app.",
        about="Parakeet v3, trained further by Moondream: the same languages and the same size.",
        load=lambda language: nemo_transducer("ultra"), modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages=EUROPE),
    "sensevoice": dict(
        name="SenseVoice Small (2024-07-17)", maker="Alibaba FunAudioLLM", link="https://github.com/FunAudioLLM/SenseVoice", licence="FunASR model licence", size_mb=155, status=IN_APP,
        about="The app's model for Japanese, Chinese, English and Korean. Very quick.",
        load=sensevoice, modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, phone="about 0.05", languages="en ja ko zh".split()),
    "gigaam": dict(
        name="GigaAM v3", maker="Salute (Sber)", link="https://github.com/salute-developers/GigaAM", licence="MIT", size_mb=162, status=IN_APP,
        about="The app's Russian model.",
        load=gigaam, modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages=["ru"]),
    "gigaam-v4": dict(
        name="GigaAM v4", maker="Salute (Sber)", link="https://github.com/salute-developers/GigaAM", licence="MIT", size_mb=158, status=TESTED,
        missing="An entry in the app's model list. It runs in the app's speech library.",
        about="The successor of the app's Russian model, now also for English.",
        load=lambda language: transducer("gigaam_v4", "encoder.int8.onnx", "decoder.onnx", "joiner.onnx", "nemo_transducer"),
        modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages=["ru", "en"]),
    "parakeet-redux": dict(
        name="Parakeet Redux (int4)", maker="Moondream", link="https://huggingface.co/moondream/parakeet-redux", licence="CC-BY-4.0", size_mb=174, status=TESTED,
        missing="An entry in the app's model list. It ran on the phone, slower than Parakeet v3 and with more mistakes.",
        about="A much smaller Parakeet for the same European languages.",
        load=lambda language: transducer("redux_int4", "encoder*.onnx", "decoder*.onnx", "joiner*.onnx", "nemo_transducer"),
        modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages=EUROPE),
    "x-asr-phrases": dict(
        name="X-ASR for whole phrases", maker="Gilgamesh-J", link="https://github.com/Gilgamesh-J/X-ASR", licence="Apache-2.0", size_mb=130, status=TESTED,
        missing="A newer version of the app's speech library.",
        about="The same X-ASR, in the version that hears a phrase at once. Chinese and English.",
        load=lambda language: transducer("xasr_offline", "encoder*.onnx", "decoder*.onnx", "joiner*.onnx"),
        modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages=["en", "zh"]),
    "x-asr-960": dict(
        name="X-ASR (960 ms)", maker="Gilgamesh-J", link="https://github.com/Gilgamesh-J/X-ASR", licence="Apache-2.0", size_mb=127, status=TESTED,
        missing="An entry in the app's model list.",
        about="X-ASR with longer steps: words come half a second later. In my test the difference to the quicker one could be luck.",
        load=lambda language: zipformer("xasr_960", "encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx"), modes=["live"], as_in_app="live", punctuation=True, languages=["en", "zh"]),
    "whisper-small": dict(
        name="Whisper Small", maker="OpenAI", link="https://github.com/openai/whisper", licence="MIT", size_mb=610, status=IN_APP,
        about="A known model for many languages. Slow on phones, and it can invent text.",
        load=whisper_small, modes=["whole", "pieces"], as_in_app="pieces", punctuation=True, phone="0.74",
        languages="ca de en es fi fr id it ms nl no pl pt ru sv tr uk".split()),
    "whisper-base": dict(
        name="Whisper Base", maker="OpenAI", link="https://github.com/openai/whisper", licence="MIT", size_mb=198, status=IN_APP,
        about="The smaller Whisper: quicker, with more mistakes.",
        load=whisper_base, modes=["whole", "pieces", "sentence"], as_in_app="sentence", longest_sentence=6, punctuation=True, languages="de en es fi fr id it nl pt ru tl tr".split()),
    "moonshine": dict(
        name="Moonshine v2", maker="Moonshine AI", link="https://github.com/moonshine-ai/moonshine", licence="MIT for English, Moonshine Community License for the others (not for commercial use)", size_mb=106, status=IN_APP,
        about="One small model per language, 47 to 114 MB each. Korean is the tiny size, the others are base.",
        load=moonshine, modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages="ar en es ko uk vi".split()),
    "kroko": dict(
        name="Kroko", maker="Banafo", link="https://huggingface.co/Banafo/Kroko-ASR", licence="CC-BY-SA", size_mb=55, status=IN_APP,
        about="Small live models, one per language. Spanish is 119 MB, the others about 55 MB.",
        load=lambda language: zipformer(f"kroko_{language}"), modes=["live"], as_in_app="live", punctuation=True, languages="de en es fr".split()),
    "x-asr": dict(
        name="X-ASR (480 ms)", maker="Gilgamesh-J", link="https://github.com/Gilgamesh-J/X-ASR", licence="Apache-2.0", size_mb=128, status=IN_APP,
        about="A live model for Chinese and English.",
        load=lambda language: zipformer("xasr", "encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx"), modes=["live"], as_in_app="live", punctuation=True, languages="en zh".split()),
    "multilingual-zipformer": dict(
        name="Multilingual Zipformer", maker="sherpa-onnx community", link="https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models", licence="Apache-2.0", size_mb=247, status=IN_APP,
        about="A live model for eight languages. It writes capital letters only.",
        load=multilingual, modes=["live"], as_in_app="live", punctuation=False, languages="ar en id ja ru th vi zh".split()),
    "vosk-russian": dict(
        name="Vosk Russian, small", maker="Alpha Cephei", link="https://alphacephei.com/vosk/models", licence="Apache-2.0", size_mb=86, status=IN_APP,
        about="A small live model for Russian.",
        load=lambda language: zipformer("vosk_ru"), modes=["live"], as_in_app="live", punctuation=False, languages=["ru"]),
    "vosk-bengali": dict(
        name="Vosk Bengali", maker="Alpha Cephei", link="https://alphacephei.com/vosk/models", licence="Apache-2.0", size_mb=83, status=IN_APP,
        about="A live model for Bengali.",
        load=lambda language: zipformer("vosk_bn"), modes=["live"], as_in_app="live", punctuation=False, languages=["bn"]),
    "indicconformer": dict(
        name="IndicConformer 120M", maker="AI4Bharat", link="https://huggingface.co/ai4bharat/indicconformer_stt_hi_hybrid_ctc_rnnt_large", licence="MIT", size_mb=131, status=TESTED,
        missing="A safe place to download it from: the ready files are on private people's pages. It runs in the app's speech library.",
        about="A model for each of 22 Indian languages, 131 MB each. Four are tested here.",
        load=indicconformer, modes=["whole", "pieces", "context", "long", "sentence"], as_in_app="sentence", punctuation=False, languages="hi ml ta te".split()),
    "nemotron-3.5": dict(
        name="Nemotron 3.5 ASR streaming 0.6B", maker="NVIDIA", link="https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b", licence="OpenMDW-1.1", size_mb=453, status=TESTED,
        missing="A newer version of the app's speech library.",
        about="A live model, tested with 560 ms steps and with the language set.",
        load=nemotron, modes=["live"], as_in_app="live", punctuation=True, tell_language=True, languages="ar de en es fr hi it ja ko pl pt ru sv tr vi zh".split()),
    "tinyasr": dict(
        name="TinyASR", maker="Dmytro Karaush, Telegram", link="https://github.com/dkaraush/tinyasr", licence="Apache-2.0", size_mb=35, status=TESTED,
        missing="Its own library, written in Rust, has to be built into the app. Converted files for the app's library exist for 15 languages, none of them Indian, and not all of them work yet.",
        about="38 small packs for 75 languages, 29 to 38 MB each. Tested on a PC only, with its makers' own web build.",
        load=None, modes=["whole", "pieces", "sentence"], as_in_app="sentence", punctuation=True, languages=[]),
}
