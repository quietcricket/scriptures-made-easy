package com.fojing.reader.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReaderPreferencesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun prefs(): ReaderPreferences {
        val store: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            produceFile = { File(tmp.newFolder(), "test.preferences_pb") },
        )
        return ReaderPreferences(store)
    }

    @Test fun defaultsAreReturnedWhenNothingIsStored() = runTest {
        val settings = prefs().observeSettings().first()
        assertEquals(2, settings.fontSizeStep)
        assertEquals(Styles.PLAIN, settings.defaultStyle)
    }

    @Test fun fontSizeRoundTrips() = runTest {
        val p = prefs(); p.setFontSizeStep(4)
        assertEquals(4, p.observeSettings().first().fontSizeStep)
    }

    @Test fun defaultStyleRoundTripsIndependentlyOfFontSize() = runTest {
        val p = prefs(); p.setDefaultStyle(Styles.GLOSS)
        val settings = p.observeSettings().first()
        assertEquals(Styles.GLOSS, settings.defaultStyle)
        assertEquals(2, settings.fontSizeStep)
    }

    @Test fun progressIsZeroForAnUnreadSutra() = runTest {
        assertEquals(0, prefs().observeProgress("xinjing").first())
    }

    @Test fun progressIsKeptSeparatelyPerSutra() = runTest {
        val p = prefs(); p.setProgress("xinjing", 3); p.setProgress("jingang", 11)
        assertEquals(3, p.observeProgress("xinjing").first())
        assertEquals(11, p.observeProgress("jingang").first())
    }

    @Test fun clearProgressWipesPositionsButKeepsSettings() = runTest {
        val p = prefs(); p.setProgress("xinjing", 5); p.setFontSizeStep(4); p.clearProgress()
        assertEquals(0, p.observeProgress("xinjing").first())
        assertEquals(4, p.observeSettings().first().fontSizeStep)
    }
}
