package com.example.translate

import android.os.Build
import android.os.Process
import com.google.mlkit.nl.translate.TranslateLanguage

/** [bytes] and [sha256] of the unpacked file. */
data class FirefoxFile(val name: String, val bytes: Long, val sha256: String)

/** One of the models Mozilla made for Firefox: translates [language] into English. */
data class FirefoxModel(
    val language: String,
    // Of the training run, on Mozilla's server
    private val folder: String,
    val downloadMb: Int,
    val model: FirefoxFile,
    val shortlist: FirefoxFile,
    val vocabulary: FirefoxFile
) {
    val files: List<FirefoxFile> get() = listOf(model, shortlist, vocabulary)

    fun urlOf(file: FirefoxFile) = "$SERVER/models/$language-en/$folder/exported/${file.name}.gz"

    private companion object {
        const val SERVER = "https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data"
    }
}

/**
 * The languages in which Firefox's models were better than ML Kit into English (60 everyday lines
 * each, 2026-12-27) and that VoxNexus doesn't know.
 */
object FirefoxModels {
    const val PROJECT_URL = "https://github.com/mozilla/translations"

    val all = listOf(
        FirefoxModel(
            "da", "spring-2024_U1vVpsWWT-K4L9pRfP1K1g", downloadMb = 15,
            FirefoxFile("model.daen.intgemm.alphas.bin", 17141051, "2c1ace24220c905404bbb1de14bfeda8a391ef8d6c56f3b193a9d3e340d99b12"),
            FirefoxFile("lex.50.50.daen.s2t.bin", 4489412, "e5f50fba646e0d3cedf2957575aa84c3bdca6798ce32ccd63c956fc043d774a3"),
            FirefoxFile("vocab.daen.spm", 796018, "b9392fcd9c53b802628d33a160f6eb52ca3d25a07ec9e015ab93b6bd5c7e8033")
        ),
        FirefoxModel(
            "el", "spring-2024_RJucgx7LRMKB9E4oSSzdtA", downloadMb = 15,
            FirefoxFile("model.elen.intgemm.alphas.bin", 17141051, "0a43c3716156061494d995d0c88113e789f8d919e0c88a15bc1ad360e0482a8c"),
            FirefoxFile("lex.50.50.elen.s2t.bin", 4295860, "2c969b069b3d230feddd17db2d74eb658a9b33b960d2d40adbca5496c9784e85"),
            FirefoxFile("vocab.elen.spm", 894960, "e1a1298cc2cf3968f3d7cc3b36bc463a4e1bf154272e8fb2f15142b54edc4349")
        ),
        FirefoxModel(
            "fi", "retrain_hr_C7-zSzS7Tm6zkOfVP7k0Gw", downloadMb = 26,
            FirefoxFile("model.fien.intgemm.alphas.bin", 31561787, "e3887341f18bcc7787d9b59eb1229b56eefce18d49b7ebf1e62c55d65a377321"),
            FirefoxFile("lex.50.50.fien.s2t.bin", 5195132, "8bad431e07b062ba47f363b76e4656cc743fd608316d8a4830a4315e44ac9abb"),
            FirefoxFile("vocab.fien.spm", 818770, "6a866911427f2916609ae89c7f2f04a78de3fdd8aa183039ecba986635d4f246")
        ),
        FirefoxModel(
            "hu", "andre_xxxxxxxxRxSxxxxxxxxxxA", downloadMb = 16,
            FirefoxFile("model.huen.intgemm.alphas.bin", 17140899, "518356dbb0c071739318601963a87580fb41732652f52bd3635246330c186d9e"),
            FirefoxFile("lex.50.50.huen.s2t.bin", 5162428, "fff56b2501258ec4c46a8fc715caee7aeb15d853f859cdfacd3ef9903ed2fff1"),
            FirefoxFile("vocab.huen.spm", 820746, "0db772702235b02d1f29abafb7a49ed77e54c60245b3a46e90716e74263aedd6")
        ),
        FirefoxModel(
            "kn", "h1-2025_Ql24XjW0Sp-zWsmLrV5TGQ", downloadMb = 16,
            FirefoxFile("model.knen.intgemm.alphas.bin", 17141051, "49e8d3bd794b098047f7b177d9d0e6d3e49ac798c2b75bc132149cb46c5bfbfd"),
            FirefoxFile("lex.50.50.knen.s2t.bin", 4655776, "aa50a74f15e9ef8cf27a5b905c17037bd9d67883afde71b34c4138f9507fedfc"),
            FirefoxFile("vocab.knen.spm", 1065636, "d729397a42dba5801f330927a9956527161d6e0711b59fcea7cd2e862e6f36cc")
        ),
        FirefoxModel(
            "no", "h1-2025_YKogHXi6Q4es3P7fEWEaBw", downloadMb = 16,
            FirefoxFile("model.noen.intgemm.alphas.bin", 17141051, "00ab7b969156f6c948be59dad4755e47a24eeb31aa39f02f1de7bce43081cc2a"),
            FirefoxFile("lex.50.50.noen.s2t.bin", 4517876, "cc07976874c905e859918be71d3fe993c9ec8696d986db2418bb1a16ff4ea500"),
            FirefoxFile("vocab.noen.spm", 802367, "23eb1743070efac5a447f4f72aafda69b1985af272cece85a2f0bb08e6fcdeef")
        ),
        FirefoxModel(
            "ro", "spring-2024_RwH0W_MDRK2BmZA6VzAmBg", downloadMb = 15,
            FirefoxFile("model.roen.intgemm.alphas.bin", 17141051, "e7542557fc6dbafacddae7b48e67fcdb07bd67b3fb55a76139edf366eca5dbdb"),
            FirefoxFile("lex.50.50.roen.s2t.bin", 4691708, "d242745eadff6f345784fccf1d58046061501b28c8190ba5912a9da5f056cd2f"),
            FirefoxFile("vocab.roen.spm", 800832, "2a690fbcd1b79bc9b99c43d582252720e0900245c82ecc813c8eb05cf063fd0c")
        ),
        FirefoxModel(
            "sv", "spring-2024_ObaRXwXeSW6HA_-J5_dE-g", downloadMb = 15,
            FirefoxFile("model.sven.intgemm.alphas.bin", 17141051, "92d79e2725718b84aed486473bdfcbe6bba3e7094922d4bead8a121cfa346372"),
            FirefoxFile("lex.50.50.sven.s2t.bin", 4645680, "1c4640765e806d905cdc4f51158f6f869c78709b9e8a43070877965fa13c160e"),
            FirefoxFile("vocab.sven.spm", 793049, "93427195fac4125722ed778707478ef78cb77b3fdf1ed5b93bee9fd36e30a8ec")
        )
    )

    /** The engine is there for 64-bit ARM only, which nearly all phones are. First in the list: others may run ARM apps too, but get this app's own build. */
    val isSupported: Boolean by lazy { Process.is64Bit() && Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" }

    fun forPair(source: String, target: String): FirefoxModel? =
        if (target == TranslateLanguage.ENGLISH) all.firstOrNull { it.language == source } else null
}
