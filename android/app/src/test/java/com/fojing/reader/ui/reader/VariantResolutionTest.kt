package com.fojing.reader.ui.reader

import com.fojing.reader.data.local.Styles
import org.junit.Assert.assertEquals
import org.junit.Test

class VariantResolutionTest {
    private val all = setOf(Styles.LITERAL, Styles.PLAIN, Styles.GLOSS)
    @Test fun savedChoiceWinsOverTheDefault() = assertEquals(Styles.GLOSS, resolveStyle(Styles.GLOSS, Styles.PLAIN, all))
    @Test fun defaultAppliesWhenNothingIsSaved() = assertEquals(Styles.PLAIN, resolveStyle(null, Styles.PLAIN, all))
    @Test fun fallsBackToTheDefaultWhenSavedStyleIsUnavailable() = assertEquals(Styles.PLAIN, resolveStyle(Styles.GLOSS, Styles.PLAIN, setOf(Styles.LITERAL, Styles.PLAIN)))
    @Test fun fallsBackToAnyAvailableStyle() = assertEquals(Styles.LITERAL, resolveStyle(null, Styles.PLAIN, setOf(Styles.LITERAL)))
    @Test fun returnsDefaultWhenNothingIsAvailable() = assertEquals(Styles.PLAIN, resolveStyle(null, Styles.PLAIN, emptySet()))
}
