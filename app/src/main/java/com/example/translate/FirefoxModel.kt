package com.example.translate

import android.content.Context

/** [bytes] and [sha256] of the unpacked file. */
data class FirefoxFile(val name: String, val bytes: Long, val sha256: String)

/** One direction of the models Mozilla made for Firefox, like "sv-en". One side is always English. */
data class FirefoxModel(val id: String, private val folder: String, val downloadBytes: Long, val files: List<FirefoxFile>) {
    val model: FirefoxFile get() = files.first { it.name.startsWith("model.") }
    val shortlist: FirefoxFile get() = files.first { it.name.startsWith("lex.") }
    // Languages with their own writing have one word list per side
    val sourceWords: FirefoxFile get() = files.first { it.name.startsWith("srcvocab.") || it.name.startsWith("vocab.") }
    val targetWords: FirefoxFile get() = files.first { it.name.startsWith("trgvocab.") || it.name.startsWith("vocab.") }

    fun urlOf(file: FirefoxFile) = "$SERVER/$folder/${file.name}.gz"

    private companion object {
        const val SERVER = "https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data"
    }
}

/** Every released Firefox model, and Mozilla's test version for Azerbaijani into English. The files are checked against this list, so a changed one is refused. */
class FirefoxCatalog(models: List<FirefoxModel>) {
    private val byId = models.associateBy { it.id }

    /** The languages it has, English left out: that is on one side of every model. */
    val languages: Set<String> = allTranslatableLanguages().map { it.code }.filter { modelsOf(it).isNotEmpty() }.toSet()

    private fun intoEnglish(language: String) = byId[(IDS_INTO_ENGLISH[language] ?: language) + "-en"]
    private fun fromEnglish(language: String) = byId["en-" + (IDS_FROM_ENGLISH[language] ?: language)]

    /** The pack of [language]: both directions, as far as there are models. */
    fun modelsOf(language: String): List<FirefoxModel> = listOfNotNull(intoEnglish(language), fromEnglish(language))

    /** What it takes, in order: between two languages other than English it goes through English. Null if it can't. */
    fun modelsFor(source: String, target: String): List<FirefoxModel>? {
        if (source == target) return null
        val first = if (source == ENGLISH) null else intoEnglish(source) ?: return null
        val second = if (target == ENGLISH) null else fromEnglish(target) ?: return null
        return listOfNotNull(first, second)
    }

    companion object {
        const val PROJECT_URL = "https://github.com/mozilla/translations"
        /** The engine with its source and licences, which its licence asks to point to. */
        const val ENGINE_URL = "https://github.com/yinvoke/foxlet-translate/tree/v0.5.0"
        private const val ENGLISH = "en"
        // One model hears Croatian, Bosnian and Serbian
        private val IDS_INTO_ENGLISH = mapOf("hr" to "hbs", "bs" to "hbs", "sr" to "hbs", "zh-Hant" to "zh_hant")
        private val IDS_FROM_ENGLISH = mapOf("zh-Hant" to "zh_hant")

        /**
         * The models for this phone. The engine is there for 64-bit ARM only, which nearly all phones
         * are; the folder of the app's own native files says how it was installed.
         */
        fun forThisPhone(context: Context): FirefoxCatalog =
            FirefoxCatalog(if (context.applicationInfo.nativeLibraryDir.orEmpty().endsWith("arm64")) read(context) else emptyList())

        fun read(context: Context): List<FirefoxModel> = context.assets.open("firefox-models.tsv").bufferedReader().useLines { lines ->
            lines.filterNot { it.startsWith("#") }.map(::parse).toList()
        }

        private fun parse(line: String): FirefoxModel {
            val columns = line.split('\t')
            val files = columns.drop(3).map { file ->
                val (name, bytes, sha256) = file.split(' ')
                FirefoxFile(name, bytes.toLong(), sha256)
            }
            return FirefoxModel(id = columns[0], folder = columns[1], downloadBytes = columns[2].toLong(), files)
        }
    }
}
