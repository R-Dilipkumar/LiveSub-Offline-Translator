package com.example.asr

import com.example.text.WritingSystem

/**
 * A few seconds of speech that was just recognized, put in front of the next piece.
 *
 * Omnilingual and Parakeet can't be told which language to expect, and a piece of 1-3 seconds is
 * often too short for them to tell: Omnilingual then writes Tamil speech in Hindi or Latin
 * letters. With known speech in front they stay in the language. Letters wrong, with the pieces
 * this app makes: Tamil 37% -> 17%, Bengali 39% -> 13%, Hindi 20% -> 10%, Lithuanian 27% -> 12%.
 *
 * [expectedScript] is the writing system of the chosen language. With Auto-Detect (null) it is
 * the one most recent pieces were written in. Used only on the recognizer thread.
 */
class SpeechContext(private val sampleRate: Int, private val expectedScript: String?) {
    private var lead = FloatArray(0)
    private val recentScripts = ArrayDeque<String>()

    /** Audio to put in front of the next piece, ending in a short pause. Empty at the start. */
    fun lead(): FloatArray = lead

    /** Keeps [samples] as context if they are long enough and were written in the right script. */
    fun onRecognized(samples: FloatArray, text: String) {
        val script = WritingSystem.mainOf(text) ?: return
        recentScripts.addLast(script)
        if (recentScripts.size > REMEMBERED_PIECES) recentScripts.removeFirst()
        val wanted = expectedScript ?: usualScript()
        if (script != wanted || samples.size < MIN_LEAD_SEC * sampleRate) {
            // Several pieces in a row in another script: the speaker changed language
            if (expectedScript == null && wanted == null) lead = FloatArray(0)
            return
        }
        val kept = minOf(samples.size, (LEAD_SEC * sampleRate).toInt())
        lead = FloatArray(kept + (PAUSE_SEC * sampleRate).toInt())
        System.arraycopy(samples, samples.size - kept, lead, 0, kept)
    }

    /**
     * True for text in a script the chosen language never uses (Hindi letters for Tamil speech):
     * the model got lost. Pieces only in Latin letters count too: the models that need context
     * write English words in the language's own letters, and got lost if they don't.
     */
    fun isMisread(text: String): Boolean {
        val script = WritingSystem.mainOf(text)
        return expectedScript != null && script != null && script != expectedScript && expectedScript != WritingSystem.LATIN
    }

    /** The script of at least two thirds of the recent pieces, or null while they disagree. */
    private fun usualScript(): String? {
        val (script, count) = recentScripts.groupingBy { it }.eachCount().maxBy { it.value }
        return script.takeIf { count * 3 >= recentScripts.size * 2 }
    }

    fun reset() {
        lead = FloatArray(0)
        recentScripts.clear()
    }

    companion object {
        private const val LEAD_SEC = 3f
        private const val MIN_LEAD_SEC = 2f
        private const val PAUSE_SEC = 0.2f
        private const val REMEMBERED_PIECES = 3
        // A token may be timed a little before its sound
        private const val TIMING_SLACK_SEC = 0.05f

        /** The text of the tokens after the first [leadSec] seconds. */
        fun textAfter(tokens: Array<String>, timestamps: FloatArray, leadSec: Float): String = buildString {
            for (i in tokens.indices) {
                if (i < timestamps.size && timestamps[i] >= leadSec - TIMING_SLACK_SEC) append(tokens[i])
            }
        }.replace('▁', ' ')
    }
}
