package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** A text missing in one language shows up in English; a missing "%1$s" crashes or loses a name. */
class TranslatedTextsTest {
    private fun texts(folder: String): Map<String, String> {
        val file = listOf("src/main/res", "app/src/main/res").map { File(it, "$folder/strings.xml") }.first { it.exists() }
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
        return (0 until nodes.length).associate { nodes.item(it).attributes.getNamedItem("name").nodeValue to nodes.item(it).textContent }
    }

    private val english = texts("values")
    private val russian = texts("values-ru")

    @Test
    fun everyTextExistsInBothLanguages() {
        assertEquals(english.keys.sorted(), russian.keys.sorted())
        assertTrue(russian.values.none { it.isBlank() })
    }

    @Test
    fun bothLanguagesFillInTheSameValues() {
        val placeholder = Regex("%(\\d)\\$[sd]")
        for ((name, text) in english) {
            val expected = placeholder.findAll(text).map { it.value }.toSet()
            assertEquals(name, expected, placeholder.findAll(russian.getValue(name)).map { it.value }.toSet())
        }
    }

    @Test
    fun percentSignsMatchHowTheTextIsUsed() {
        for ((name, text) in english.toList() + russian.toList()) {
            val withoutValues = text.replace(Regex("%\\d\\$[sd]"), "")
            if (withoutValues != text) assertTrue(name, !withoutValues.replace("%%", "").contains('%'))
            else assertTrue(name, !text.contains("%%"))
        }
    }
}
