package com.fojing.reader.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

object Styles {
    const val LITERAL = "literal"
    const val PLAIN = "plain"
    const val GLOSS = "gloss"

    val ALL = listOf(LITERAL, PLAIN, GLOSS)

    fun displayName(style: String): String = when (style) {
        LITERAL -> "直译严谨"
        PLAIN -> "白话流畅"
        GLOSS -> "解释加注"
        else -> style
    }
}

data class Settings(
    val fontSizeStep: Int = 2,
    val defaultStyle: String = Styles.PLAIN,
)

class ReaderPreferences(private val dataStore: DataStore<Preferences>) {
    private val fontSizeKey = intPreferencesKey("font_size_step")
    private val defaultStyleKey = stringPreferencesKey("default_style")

    private fun progressKey(slug: String) = intPreferencesKey("progress_$slug")

    fun observeSettings(): Flow<Settings> = dataStore.data.map { prefs ->
        Settings(
            fontSizeStep = prefs[fontSizeKey] ?: 2,
            defaultStyle = prefs[defaultStyleKey] ?: Styles.PLAIN,
        )
    }

    suspend fun setFontSizeStep(step: Int) {
        dataStore.edit { it[fontSizeKey] = step.coerceIn(1, 4) }
    }

    suspend fun setDefaultStyle(style: String) {
        dataStore.edit { it[defaultStyleKey] = style }
    }

    fun observeProgress(slug: String): Flow<Int> =
        dataStore.data.map { it[progressKey(slug)] ?: 0 }

    suspend fun setProgress(slug: String, seq: Int) {
        dataStore.edit { it[progressKey(slug)] = seq }
    }

    suspend fun clearProgress() {
        dataStore.edit { prefs ->
            prefs.asMap().keys
                .filter { it.name.startsWith("progress_") }
                .forEach { prefs.remove(it) }
        }
    }
}
