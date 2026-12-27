package com.example.translate

import android.content.SharedPreferences
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What can translate, best first. */
enum class Translator(val label: String) { VOXNEXUS("VoxNexus"), FIREFOX("Firefox"), GOOGLE("Google") }

/** What to download before a language can be translated: packs for [languages], or the VoxNexus model. */
data class MissingPacks(val translator: Translator, val languages: Set<String>)

/**
 * Which translator does which languages. The user can prefer one; where that one lacks a language
 * or its files, the others help.
 */
class TranslatorChoice(
    private val prefs: SharedPreferences,
    private val google: LanguagePacks,
    private val firefox: FirefoxPacks,
    /** Installed and not switched off. */
    private val isVoxNexusReady: () -> Boolean
) {
    private val _preferred = MutableStateFlow(prefs.getString(KEY_PREFERRED, null)?.let { saved -> Translator.entries.firstOrNull { it.name == saved } })
    /** Null: the best one that is there. */
    val preferred: StateFlow<Translator?> = _preferred.asStateFlow()

    fun prefer(translator: Translator?) {
        _preferred.value = translator
        prefs.edit().putString(KEY_PREFERRED, translator?.name).apply()
    }

    /** Whether [translator] has both languages. [source] is null while it isn't known. */
    fun covers(translator: Translator, source: String?, target: String): Boolean = source != target && when (translator) {
        Translator.VOXNEXUS -> VoxNexusModel.translates(source ?: anyOtherThan(target), target)
        Translator.FIREFOX -> firefox.catalog.languages.isNotEmpty() && firefox.catalog.modelsFor(source ?: anyOtherThan(target), target) != null
        Translator.GOOGLE -> target in GOOGLE_LANGUAGES && (source == null || source in GOOGLE_LANGUAGES)
    }

    // English and Spanish are in all three
    private fun anyOtherThan(target: String) = if (target == TranslateLanguage.ENGLISH) TranslateLanguage.SPANISH else TranslateLanguage.ENGLISH

    /** Those that have both languages, the one to use first. */
    fun inOrder(source: String?, target: String): List<Translator> {
        val best = Translator.entries.filter { covers(it, source, target) }
        val first = _preferred.value ?: return best
        // VoxNexus needs much more memory than the packs: next to one that was preferred, only when nothing else can do it
        return best.sortedBy { if (it == first) 0 else if (it == Translator.VOXNEXUS) 2 else 1 }
    }

    /** Whether everything it needs for these languages is on the phone. */
    fun isReady(translator: Translator, source: String, target: String): Boolean = covers(translator, source, target) && when (translator) {
        Translator.VOXNEXUS -> isVoxNexusReady()
        Translator.FIREFOX -> firefox.modelsFor(source, target) != null
        Translator.GOOGLE -> google.downloaded.value.containsAll(packsNeeded(source, target))
    }

    /** Whether speech in [source] can be expected: a pack for it is here, or only VoxNexus has it. */
    fun hasPackFor(source: String, target: String): Boolean =
        source in google.downloaded.value || isReady(Translator.FIREFOX, source, target) ||
            (inOrder(source, target) == listOf(Translator.VOXNEXUS) && isVoxNexusReady())

    /** What [translator] still needs. With an unknown [source], only what the subtitle side needs. */
    fun missingFor(translator: Translator, source: String?, target: String): MissingPacks? {
        val languages = when (translator) {
            Translator.VOXNEXUS -> if (isVoxNexusReady()) emptySet() else setOf(target)
            Translator.FIREFOX -> setOfNotNull(source, target) - TranslateLanguage.ENGLISH - firefox.installed.value
            // Not known (ML Kit didn't answer): better no warning than a wrong one
            Translator.GOOGLE -> if (google.isKnown) packsNeeded(source ?: TranslateLanguage.ENGLISH, target) - google.downloaded.value else emptySet()
        }
        return MissingPacks(translator, languages).takeIf { languages.isNotEmpty() }
    }

    /**
     * What to download so these languages work, or null when they do. VoxNexus alone isn't enough
     * where there are packs: those translate while someone is still speaking.
     */
    fun missing(source: String?, target: String): MissingPacks? {
        val able = inOrder(source, target)
        val withPacks = able.filter { it != Translator.VOXNEXUS }.ifEmpty { able }
        if (withPacks.isEmpty() || withPacks.any { missingFor(it, source, target) == null }) return null
        // Google's packs are smaller and go with every other one
        val offered = _preferred.value?.takeIf { it in withPacks } ?: Translator.GOOGLE.takeIf { it in withPacks } ?: withPacks.first()
        return missingFor(offered, source, target)
    }

    private companion object {
        const val KEY_PREFERRED = "preferred_translator"
        val GOOGLE_LANGUAGES = TranslateLanguage.getAllLanguages().toSet()
    }
}
