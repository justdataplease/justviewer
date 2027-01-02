package com.justdataplease.justviewer.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTranslatorTest {
    private fun lines(vararg text: String) = text.map { LyricLine(null, null, it) }

    @Test fun greekAndOtherLinesAreTranslatedApart() {
        val (greek, other) = LyricsTranslator.split(lines("Καλημέρα ήλιε", "", "Good morning", "♪ ♪", "1, 2, 3", "ὦ φίλε", "Good morning", "Πάμε DJ"))
        assertEquals(listOf("Καλημέρα ήλιε", "ὦ φίλε", "Πάμε DJ"), greek)
        // A chorus is translated once, and a line without words not at all.
        assertEquals(listOf("Good morning"), other)
        assertEquals(listOf("Ne", "Добро утро", "さくら"), LyricsTranslator.split(lines("Ne", "Добро утро", "さくら")).second)
    }

    @Test fun subtitleCuesAreTranslatedLineByLine() {
        assertEquals(listOf("One two", "three"), LyricsTranslator.split(lines("One two\nthree")).second)
        val known = mapOf("One two" to "Ένα δύο")
        assertEquals("Ένα δύο", LyricsTranslator.under(" One two ", known))
        // A line that stays as it is keeps its place in the cue.
        assertEquals("Ένα δύο\nla la", LyricsTranslator.under("One two\nla la", known))
    }

    @Test fun nothingGoesUnderALineThatWasNotTranslated() {
        assertNull(LyricsTranslator.under("la la", mapOf("One" to "Ένα")))
        assertNull(LyricsTranslator.under("", mapOf("One" to "Ένα")))
        assertNull(LyricsTranslator.under("One", emptyMap()))
    }

    @Test fun wordsEndInTheRightSigma() {
        assertEquals("Όλες οι γραμμές μας, σ' εσένα σας", LyricsTranslator.finalSigma("Όλεσ οι γραμμέσ μασ, σ' εσένα σασ"))
        assertEquals("σωστός ΟΛΟΣ sos", LyricsTranslator.finalSigma("σωστός ΟΛΟΣ sos"))
    }

    @Test fun aRefrainWithoutWordsIsNoSecondLanguage() {
        assertFalse(LyricsTranslator.sayEnough(listOf("La la la la la la la la la la la la", "Oh yeah, baby")))
        assertTrue(LyricsTranslator.sayEnough(listOf("I love you so much baby")))
    }

    @Test fun savedLanguageIsReadBack() {
        assertEquals(LyricsIn.Greek, LyricsIn.of("el"))
        assertNull(LyricsIn.of(null))
        assertNull(LyricsIn.of("fr"))
    }
}
