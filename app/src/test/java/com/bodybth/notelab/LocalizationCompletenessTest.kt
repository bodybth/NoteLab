package com.bodybth.notelab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Verifies 100% key parity, non-empty translations, and matching format specifiers between
 * default English `values/strings.xml` and Arabic `values-ar/strings.xml`.
 */
class LocalizationCompletenessTest {

    private val placeholderRegex = Regex("""%(?:\d+\$)?[sdfxX]""")

    private fun resolveResFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from working directory ${File(".").absolutePath}")
    }

    private fun parseStringsXml(file: File): Map<String, String> {
        val factory = DocumentBuilderFactory.newInstance()
        val doc = factory.newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val name = node.attributes?.getNamedItem("name")?.nodeValue ?: continue
            val value = node.textContent ?: ""
            map[name] = value
        }
        return map
    }

    @Test
    fun arabicAndEnglishStringsHaveCompleteKeyParityAndMatchingPlaceholders() {
        val enFile = resolveResFile("src/main/res/values/strings.xml")
        val arFile = resolveResFile("src/main/res/values-ar/strings.xml")

        val enStrings = parseStringsXml(enFile)
        val arStrings = parseStringsXml(arFile)

        assertTrue("Expected non-empty English strings.xml", enStrings.size >= 80)

        val missingInArabic = enStrings.keys - arStrings.keys
        val extraInArabic = arStrings.keys - enStrings.keys
        assertEquals("Missing Arabic translations for keys: $missingInArabic", emptySet<String>(), missingInArabic)
        assertEquals("Extra orphan keys in Arabic strings.xml: $extraInArabic", emptySet<String>(), extraInArabic)

        for ((key, enValue) in enStrings) {
            val arValue = arStrings.getValue(key)
            assertFalse("English string '$key' must not be blank", enValue.isBlank())
            assertFalse("Arabic string '$key' must not be blank", arValue.isBlank())

            val enPlaceholders = placeholderRegex.findAll(enValue).map { it.value }.toList()
            val arPlaceholders = placeholderRegex.findAll(arValue).map { it.value }.toList()
            assertEquals(
                "Format placeholders mismatch for key '$key': en=$enPlaceholders vs ar=$arPlaceholders",
                enPlaceholders,
                arPlaceholders,
            )
        }
    }
}
