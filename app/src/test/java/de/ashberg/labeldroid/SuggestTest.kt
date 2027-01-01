package de.ashberg.labeldroid

import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestTest {
    private fun name(template: String?, vararg texts: String, taken: Set<String> = emptySet()) =
        Library.suggest(template, texts.toList(), "Unbenannt", "2027-01-02") { it in taken }

    @Test fun suggestsNames() {
        assertEquals("Paprika", name(null, "Paprika", "scharf"))
        assertEquals("Gewürz Paprika", name("Gewürz", "Paprika"))
        assertEquals("Gewürz", name("Gewürz")); assertEquals("Gewürz", name("Gewürz", "Gewürz"))
        assertEquals("Unbenannt", name(null)); assertEquals("Unbenannt", name(null, " ", "***"))
        assertEquals("Tel 0123 45", name(null, "\n  Tel.: 0123/45\nzweite Zeile"))
        // Lange Texte enden möglichst mit einem ganzen Wort.
        assertEquals("Schrauben und Muttern für den", name(null, "Schrauben und Muttern für den Dachboden"))
        assertEquals("x".repeat(30), name(null, "x".repeat(50)))
    }

    @Test fun staysUnique() {
        assertEquals("A 2027-01-02", name(null, "A", taken = setOf("A")))
        assertEquals("A 2027-01-02 2", name(null, "A", taken = setOf("A", "A 2027-01-02")))
        assertEquals("A 2027-01-02 3", name(null, "A", taken = setOf("A", "A 2027-01-02", "A 2027-01-02 2")))
    }
}
