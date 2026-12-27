package com.example

import com.example.asr.ModelCatalog
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogTest {

    @Test
    fun `catalog offers French and Bengali models over HTTPS`() {
        val models = ModelCatalog.models
        assertTrue(models.any { it.languageCode == "fr" })
        assertTrue(models.any { it.languageCode == "bn" })
        // Downloads are refused unless the URL is HTTPS
        assertTrue(models.all { it.downloadUrl.startsWith("https://") })
    }
}
