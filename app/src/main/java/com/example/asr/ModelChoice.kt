package com.example.asr

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which latency is used, and which model each latency uses. Remembered across restarts. The
 * speech engine loads exactly the selected model; it never falls back to another installed one.
 */
class ModelChoice(private val prefs: SharedPreferences) {
    private val lock = Any()

    private val _mode = MutableStateFlow(
        prefs.getString(KEY_MODE, null)?.let { saved -> RecognitionMode.entries.firstOrNull { it.name == saved } }
            ?: RecognitionMode.SPEED
    )
    val mode: StateFlow<RecognitionMode> = _mode.asStateFlow()

    private val _selectedModel = MutableStateFlow(chosenFor(_mode.value))
    val selectedModel: StateFlow<AsrModelConfig> = _selectedModel.asStateFlow()

    // The model each latency uses (its remembered choice, or its default), for both latencies
    private val _chosenModelIds = MutableStateFlow(RecognitionMode.entries.associateWith { chosenFor(it).id })
    val chosenModelIds: StateFlow<Map<RecognitionMode, String>> = _chosenModelIds.asStateFlow()

    // Whether VoxNexus translates finished sentences once it is installed
    private val _usesTranslator = MutableStateFlow(prefs.getBoolean(KEY_USES_TRANSLATOR, true))
    val usesTranslator: StateFlow<Boolean> = _usesTranslator.asStateFlow()

    fun setUsesTranslator(uses: Boolean) {
        _usesTranslator.value = uses
        prefs.edit().putBoolean(KEY_USES_TRANSLATOR, uses).apply()
    }

    /**
     * Switches the latency. The selection becomes the model last used with it (or its default);
     * the speech engine loads it on the next initEngine().
     */
    fun setMode(mode: RecognitionMode) {
        synchronized(lock) {
            if (_mode.value == mode) return
            useMode(mode)
            _selectedModel.value = chosenFor(mode)
        }
    }

    /** Selects [model]. Picking one of the other latency also switches the latency. */
    fun selectModel(model: AsrModelConfig) {
        synchronized(lock) {
            if (model.mode != _mode.value) useMode(model.mode)
            remember(model)
            _selectedModel.value = model
        }
    }

    /**
     * When there is no saved selection (first run, or the saved model was retired), prefer the
     * default model if it is installed, otherwise any installed model.
     */
    fun chooseFirstIfUnset(ready: Set<String>) {
        synchronized(lock) {
            val mode = _mode.value
            if (savedFor(mode) != null) return
            val installed = ModelCatalog.models.filter { it.mode == mode && it.id in ready }
            val pick = installed.firstOrNull { it.id == defaultIdFor(mode) } ?: installed.firstOrNull() ?: return
            remember(pick)
            _selectedModel.value = pick
        }
    }

    /**
     * [model] was downloaded: if its latency has no installed model yet, it becomes that latency's
     * model. Downloading is not choosing, so the latency only changes when the current one has
     * no installed model either.
     */
    fun onInstalled(model: AsrModelConfig, ready: Set<String>) {
        synchronized(lock) {
            val chosen = chosenFor(model.mode)
            if (chosen.id in ready && chosen.id != model.id) return
            remember(model)
            if (_mode.value == model.mode) {
                _selectedModel.value = model
            } else if (_selectedModel.value.id !in ready) {
                // Nothing usable was selected (first download): without this the main screen
                // kept asking for a model although one had just been installed
                useMode(model.mode)
                _selectedModel.value = model
            }
        }
    }

    /** [model] was deleted: its latency uses another installed model instead. The latency stays. */
    fun onDeleted(model: AsrModelConfig, ready: Set<String>) {
        synchronized(lock) {
            if (chosenFor(model.mode).id != model.id) return
            val fallback = ModelCatalog.models.firstOrNull { it.mode == model.mode && it.id in ready } ?: return
            remember(fallback)
            if (_mode.value == model.mode) _selectedModel.value = fallback
        }
    }

    private fun useMode(mode: RecognitionMode) {
        _mode.value = mode
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    private fun remember(model: AsrModelConfig) {
        prefs.edit().putString(keyFor(model.mode), model.id).apply()
        _chosenModelIds.value = _chosenModelIds.value + (model.mode to model.id)
    }

    private fun chosenFor(mode: RecognitionMode): AsrModelConfig =
        savedFor(mode) ?: ModelCatalog.models.first { it.id == defaultIdFor(mode) }

    private fun savedFor(mode: RecognitionMode): AsrModelConfig? {
        val saved = prefs.getString(keyFor(mode), null)
        return ModelCatalog.models.firstOrNull { it.id == saved && it.mode == mode }
    }

    private fun keyFor(mode: RecognitionMode) = if (mode == RecognitionMode.SPEED) KEY_SELECTED_MODEL_ID else KEY_SELECTED_ACCURATE_MODEL_ID

    private fun defaultIdFor(mode: RecognitionMode) = if (mode == RecognitionMode.SPEED) DEFAULT_MODEL_ID else DEFAULT_ACCURATE_MODEL_ID

    companion object {
        // Default selection on a fresh install
        const val DEFAULT_MODEL_ID = "zipformer_multilingual_universal"
        const val DEFAULT_ACCURATE_MODEL_ID = "sensevoice"
        private const val KEY_SELECTED_MODEL_ID = "selected_model_id"
        private const val KEY_SELECTED_ACCURATE_MODEL_ID = "selected_accurate_model_id"
        private const val KEY_MODE = "recognition_mode"
        private const val KEY_USES_TRANSLATOR = "uses_voxnexus"
    }
}
