package com.fojing.reader

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.fojing.reader.data.ScriptureRepository
import com.fojing.reader.data.local.FojingDatabase
import com.fojing.reader.data.local.ReaderPreferences
import com.fojing.reader.data.remote.RemoteContentSource
import com.fojing.reader.data.seed.SeedContentSource

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "reader")

/**
 * Base URL of the static content host. Must be HTTPS: Android blocks cleartext
 * by default and this app does not opt out.
 */
const val CONTENT_BASE_URL = "https://REPLACE_ME.example.com/"

class AppContainer(context: Context) {
    private val seed = SeedContentSource(context)
    private val db = FojingDatabase.get(context)

    val repository = ScriptureRepository(
        dao = db.contentDao(),
        seed = seed,
        remote = RemoteContentSource(CONTENT_BASE_URL),
    )
    val loadTerms = seed::terms
    val choiceDao = db.choiceDao()
    val preferences = ReaderPreferences(context.dataStore)
}
