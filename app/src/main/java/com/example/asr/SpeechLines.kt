package com.example.asr

import com.example.logSpeech
import com.example.text.WritingSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

sealed class AsrUtteranceEvent {
    // language: the language a whole-phrase model heard (null for streaming models), so drafts
    // are translated from the right language too, not guessed from the text
    data class Partial(val text: String, val utteranceId: Long, val language: String? = null) : AsrUtteranceEvent()
    // language: two-letter code of the language the model heard (Accuracy mode), or null
    data class Final(val text: String, val utteranceId: Long, val language: String? = null) : AsrUtteranceEvent()
}

/** What to do with a finished line of a single character. */
object SingleCharacter {
    const val JOIN_NEXT = 0
    const val DROP = 1
    const val KEEP = 2
}

/**
 * Turns what a recognizer writes into subtitle lines: joins pieces into sentences, drops noise,
 * and sends drafts ([AsrUtteranceEvent.Partial]) and finished lines ([AsrUtteranceEvent.Final]).
 * Not thread-safe: the engine calls it while holding its lock.
 */
class SpeechLines(scope: CoroutineScope, private val chosenLanguage: () -> String?) {
    private val _utteranceFlow = MutableSharedFlow<AsrUtteranceEvent>(extraBufferCapacity = 64)
    val utteranceFlow: SharedFlow<AsrUtteranceEvent> = _utteranceFlow.asSharedFlow()

    // Every event goes through this one channel and is re-emitted by a single coroutine, so
    // collectors always see events in the order the recognizer produced them
    private val events = Channel<AsrUtteranceEvent>(Channel.UNLIMITED)

    private val _partialTextFlow = MutableStateFlow("")
    val partialTextFlow: StateFlow<String> = _partialTextFlow.asStateFlow()

    /** The model that writes the text, or null for an imported one. */
    var model: AsrModelConfig? = null

    @Volatile var singleCharacterMode: Int = SingleCharacter.JOIN_NEXT

    // Holds finished pieces until the sentence looks complete, so whole sentences are translated
    private val pieceAssembler = SentenceAssembler()
    // Accuracy mode: phrases come with punctuation, so most complete at once; the waits only
    // matter for a phrase cut at a comma or without punctuation
    private val phraseAssembler = SentenceAssembler(pauseMs = 600L, continuationPauseMs = 1_200L)
    var joinSentencePieces: Boolean
        get() = pieceAssembler.isEnabled
        set(value) {
            pieceAssembler.isEnabled = value
            phraseAssembler.isEnabled = value
        }

    private val noiseTextFilter = NoiseTextFilter()
    var filterNoiseText: Boolean
        get() = noiseTextFilter.isEnabled
        set(value) { noiseTextFilter.isEnabled = value }

    // A one-character line waiting to be joined to the next sentence, and when it was heard
    private var pendingFragment: String? = null
    private var pendingFragmentTime = 0L
    private var pendingFragmentJoined = false

    // The recognizer's own text for the piece in progress (partialTextFlow also shows waiting pieces)
    private var currentDraft = ""
    private var utteranceId = 1L
    private var newestUtteranceId = 1L

    init {
        scope.launch {
            for (event in events) _utteranceFlow.emit(event)
        }
    }

    /** A new capture: what counts as "the speech so far" starts again. */
    fun onCaptureStart() = noiseTextFilter.reset()

    /** Another model was loaded, or none. */
    fun useModel(model: AsrModelConfig?) {
        this.model = model
        phraseAssembler.maxPieces =
            if (model?.hasPunctuation != false) SentenceAssembler.MAX_PIECES else SentenceAssembler.MAX_PIECES_WITHOUT_PUNCTUATION
        _partialTextFlow.value = ""
        currentDraft = ""
        pieceAssembler.clear()
        phraseAssembler.clear()
        noiseTextFilter.reset()
    }

    // ---- Streaming recognizers: a draft that grows, then a finished piece ----

    /** A streaming recognizer's text as it should be shown. */
    fun clean(raw: String): String {
        val text = SpeechText.tidySpaces(raw.trim())
        if (!SpeechValidator.isGenuineSpeech(text)) return ""
        val cased = if (model?.writesUpperCase == true) SpeechText.lowerCaseShouting(text) else text
        val language = chosenLanguage()?.takeIf { model?.isMultilingual == true } ?: return cased
        return WritingSystem.withoutForeignStart(cased, language)
    }

    /** [text] without music and noise scraps (finished pieces are filtered in [finishPiece]). */
    fun withoutNoise(text: String): String = noiseTextFilter.filter(text, learn = false).orEmpty()

    /** Shows the text of the piece being spoken. Returns true if that changed what is shown. */
    fun showDraft(text: String, now: Long): Boolean {
        // The recognizer's own text: on flush, finishPiece adds a held piece itself, so storing it
        // with the piece added doubled that piece
        currentDraft = text
        // Show a held one-character piece in front of the new sentence, and any finished pieces
        // still waiting for the sentence to end
        val draft = pieceAssembler.onDraft(withPendingFragment(text, now, consume = false), utteranceId)
        if (draft.text == _partialTextFlow.value) return false
        _partialTextFlow.value = draft.text
        sendDraft(draft.text, draft.utteranceId, draft.language ?: onlyLanguage())
        return true
    }

    /**
     * A streaming recognizer finished a piece. A one-character piece is held and joined to the
     * start of the next sentence (default), dropped, or kept, per [singleCharacterMode]:
     * splitting a sentence after its first character would otherwise change its meaning.
     */
    fun finishPiece(rawText: String, now: Long) {
        if (rawText.isBlank()) return
        val text = noiseTextFilter.filter(rawText, learn = true)
        if (text == null) {
            logSpeech(TAG) { "Dropped likely music/noise text: $rawText" }
            return
        }
        if (text.codePointCount(0, text.length) == 1 && singleCharacterMode != SingleCharacter.KEEP) {
            if (singleCharacterMode == SingleCharacter.JOIN_NEXT) hold(text, now) else logSpeech(TAG) { "Dropped one-character result: $text" }
            return
        }
        // Models with punctuation (Kroko, X-ASR) can put several sentences in one piece: each
        // becomes its own subtitle, as in Accuracy mode. The first keeps the draft's id, so it
        // replaces the draft line; the others get newer ids.
        val parts = SentenceAssembler.splitSentences(withPendingFragment(text, now, consume = true))
        for ((index, part) in parts.withIndex()) {
            add(part, if (index == 0) utteranceId else ++newestUtteranceId, now, pieceAssembler, onlyLanguage())
        }
    }

    private fun hold(character: String, now: Long) {
        // Two lone characters in a row are noise, not a split sentence: keep only the newest
        pendingFragment?.let { logSpeech(TAG) { "Dropped one-character result (another followed it): $it" } }
        pendingFragment = character
        pendingFragmentTime = now
        pendingFragmentJoined = false
        logSpeech(TAG) { "Holding one-character result to join with the next sentence: $character" }
    }

    /** The recognizer starts its next piece; pieces waiting for the rest of their sentence stay shown. */
    fun startNextPiece() {
        _partialTextFlow.value = pieceAssembler.pendingText()
        currentDraft = ""
        utteranceId = ++newestUtteranceId
    }

    /** Ends the waiting sentence once the speaker was quiet long enough. */
    fun endAfterPause(now: Long, isSpeaking: Boolean) = endAfterPause(pieceAssembler, now, isSpeaking)

    /** Capture stopped: finishes the draft, or [lastText] if the recognizer had more. */
    fun finishDraft(lastText: String?, now: Long) {
        lastText?.let { currentDraft = it }
        val text = currentDraft.trim()
        if (text.isNotEmpty()) {
            finishPiece(text, now)
            _partialTextFlow.value = ""
        }
    }

    /** Doesn't leave the last pieces waiting when capture stops. */
    fun endWaitingSentence() {
        pieceAssembler.flush()?.let { sendLine(it) }
        // A held one-character piece only joins speech that follows it, and none will now
        // (same rule as withPendingFragment's time limit); don't carry it into the next capture
        pendingFragment?.let { logSpeech(TAG) { "Dropped one-character result (capture stopped): $it" } }
        pendingFragment = null
        pendingFragmentJoined = false
        _partialTextFlow.value = ""
        currentDraft = ""
    }

    /** Puts a recent held fragment in front of [text]. With [consume], the fragment is used up. */
    private fun withPendingFragment(text: String, now: Long, consume: Boolean): String {
        val fragment = pendingFragment ?: return text
        if (!pendingFragmentJoined && now - pendingFragmentTime > PENDING_FRAGMENT_MAX_AGE_MS) {
            logSpeech(TAG) { "Dropped one-character result (no speech right after it): $fragment" }
            pendingFragment = null
            return text
        }
        if (consume) pendingFragment = null
        pendingFragmentJoined = !consume
        return SpeechText.joinFragments(fragment, text)
    }

    // ---- Whole-phrase recognizers: finished pieces only ----

    fun addPhrase(phrase: OfflinePhraseRecognizer.Phrase, now: Long) {
        phrase.sentences?.let { return addSentences(it, phrase.language ?: onlyLanguage(), now) }
        if (!phrase.isSpeech) {
            logSpeech(TAG) { "Dropped music/laughter: ${phrase.text}" }
            return
        }
        if (!SpeechValidator.isGenuineSpeech(phrase.text)) return
        val text = noiseTextFilter.filter(phrase.text, learn = true)
        if (text == null) {
            logSpeech(TAG) { "Dropped likely music/noise text: ${phrase.text}" }
            return
        }
        // A piece cut while the speaker kept talking: its full stop is the model's guess, not
        // the end of the sentence, so it must not end the sentence
        val piece = if (phrase.cutMidSpeech || SentenceAssembler.hasFalseFullStop(text)) SpeechText.trimCutPieceEnding(text) else text
        if (piece.isBlank()) return
        // Each sentence in the piece becomes its own subtitle (line, card and history entry);
        // an unfinished last part waits for the rest of its sentence. A sentence is translated
        // from the language most of it was heard in (see SentenceAssembler).
        for (part in SentenceAssembler.splitSentences(piece)) {
            val id = takeId()
            // Shown and translated right away as a draft, so subtitles show up every few seconds; the
            // whole sentence replaces it once complete (and only that is saved to history)
            val sentence = add(part, id, now, phraseAssembler, phrase.language ?: onlyLanguage())
            _partialTextFlow.value = if (sentence.isFinal) "" else sentence.text
        }
    }

    /** [heard] includes the waiting sentence, so it takes that one's place. */
    private fun addSentences(heard: SentenceAudio.Heard, language: String?, now: Long) {
        var id = phraseAssembler.dropWaiting() ?: takeId()
        for (text in heard.finished) {
            val sentence = withoutNoise(text, learn = true) ?: continue
            sendLine(SentenceAssembler.Sentence(sentence, id, isFinal = true, language = language))
            id = takeId()
        }
        val waiting = withoutNoise(heard.waiting, learn = false)
        if (waiting != null) phraseAssembler.replaceWaiting(waiting, id, now, language).let { sendDraft(it.text, it.utteranceId, it.language) }
        _partialTextFlow.value = waiting.orEmpty()
    }

    /** False also when the waiting text was dropped as noise. */
    val isPhraseWaiting: Boolean get() = phraseAssembler.pendingText().isNotEmpty()

    private fun withoutNoise(text: String, learn: Boolean): String? =
        text.takeIf { it.isNotBlank() && SpeechValidator.isGenuineSpeech(it) }?.let { noiseTextFilter.filter(it, learn) }

    private fun takeId(): Long = utteranceId.also { utteranceId = ++newestUtteranceId }

    /** A phrase waits briefly for the rest of its sentence. */
    fun endPhraseAfterPause(now: Long, isSpeaking: Boolean) {
        val sentence = phraseAssembler.onTick(now, isSpeaking) ?: return
        sendSentencesOf(sentence)
        _partialTextFlow.value = ""
    }

    /** Text heard as a whole can hold several sentences; each becomes a line of its own. */
    private fun sendSentencesOf(sentence: SentenceAssembler.Sentence) =
        SentenceAssembler.splitSentences(sentence.text).forEachIndexed { index, text ->
            sendLine(sentence.copy(text = text, utteranceId = if (index == 0) sentence.utteranceId else takeId()))
        }

    fun endWaitingPhrase() {
        phraseAssembler.flush()?.let { sendSentencesOf(it) }
        _partialTextFlow.value = ""
    }

    // ---- Both ----

    private fun add(part: String, id: Long, now: Long, assembler: SentenceAssembler, language: String?): SentenceAssembler.Sentence {
        // A piece in another writing system (English after Japanese) starts its own sentence: a
        // mixed sentence can only be translated from one of its languages
        assembler.breakBefore(part)?.let { sendLine(it) }
        val sentence = assembler.onPiece(part, id, now, language)
        if (sentence.isFinal) sendLine(sentence) else sendDraft(sentence.text, sentence.utteranceId, sentence.language)
        return sentence
    }

    private fun endAfterPause(assembler: SentenceAssembler, now: Long, isSpeaking: Boolean) {
        val sentence = assembler.onTick(now, isSpeaking) ?: return
        sendLine(sentence)
        _partialTextFlow.value = ""
    }

    /** The only language the loaded model hears, or null if it hears several (or we can't know). */
    private fun onlyLanguage(): String? = model?.spokenCodes?.singleOrNull()

    /** Capital first letter for models whose text was put into small letters. */
    private fun asSentence(text: String): String =
        if (model?.writesUpperCase == true) text.trim().replaceFirstChar { it.titlecase(Locale.ROOT) } else text.trim()

    private fun sendDraft(draft: String, id: Long, language: String?) {
        val text = asSentence(draft)
        events.trySend(AsrUtteranceEvent.Partial(text, utteranceId = id, language = language))
    }

    private fun sendLine(sentence: SentenceAssembler.Sentence) {
        val text = asSentence(sentence.text)
        logSpeech(TAG) { "Finished line (utteranceId=${sentence.utteranceId}): $text" }
        events.trySend(AsrUtteranceEvent.Final(text, utteranceId = sentence.utteranceId, language = sentence.language))
    }

    private companion object {
        const val TAG = "SpeechRecognizerEngine"
        // A held character is only joined if the next sentence starts within this time.
        // Longer gaps glued stray mishearings onto unrelated lines and changed their meaning
        // (e.g. "N" + "どこで乗りますか" became "N Where do you ride").
        const val PENDING_FRAGMENT_MAX_AGE_MS = 1_200L
    }
}
