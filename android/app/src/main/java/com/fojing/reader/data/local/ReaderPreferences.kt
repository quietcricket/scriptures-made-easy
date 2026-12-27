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
        LITERAL -> "字面"
        PLAIN -> "白话"
        GLOSS -> "详解"
        else -> style
    }
}

/** What a closed line shows in the reader. */
enum class ViewMode(val label: String) { PAIRED("对读"), PLAIN("白话"), ORIGINAL("原文") }

data class Settings(
    val fontSizeStep: Int = 2,
    val defaultStyle: String = Styles.PLAIN,
    val viewMode: ViewMode = ViewMode.PAIRED,
)

class ReaderPreferences(private val dataStore: DataStore<Preferences>) {
    private val fontSizeKey = intPreferencesKey("font_size_step")
    private val defaultStyleKey = stringPreferencesKey("default_style")

    private val viewModeKey = stringPreferencesKey("view_mode")
    private val lastSlugKey = stringPreferencesKey("last_slug")

    private fun progressKey(slug: String) = intPreferencesKey("progress_$slug")

    fun observeSettings(): Flow<Settings> = dataStore.data.map { prefs ->
        Settings(
            fontSizeStep = prefs[fontSizeKey] ?: 2,
            defaultStyle = prefs[defaultStyleKey] ?: Styles.PLAIN,
            viewMode = ViewMode.entries.find { it.name == prefs[viewModeKey] } ?: ViewMode.PAIRED,
        )
    }

    suspend fun setFontSizeStep(step: Int) {
        dataStore.edit { it[fontSizeKey] = step.coerceIn(1, 4) }
    }

    suspend fun setDefaultStyle(style: String) {
        dataStore.edit { it[defaultStyleKey] = style }
    }

    suspend fun setViewMode(mode: ViewMode) {
        dataStore.edit { it[viewModeKey] = mode.name }
    }

    /** The sutra most recently read, or null when nothing has been. */
    fun observeLastSlug(): Flow<String?> = dataStore.data.map { it[lastSlugKey] }

    fun observeProgress(slug: String): Flow<Int> =
        dataStore.data.map { it[progressKey(slug)] ?: 0 }

    suspend fun setProgress(slug: String, seq: Int) {
        dataStore.edit {
            it[progressKey(slug)] = seq
            it[lastSlugKey] = slug
        }
    }

    suspend fun clearProgress() {
        dataStore.edit { prefs ->
            prefs.asMap().keys
                .filter { it.name.startsWith("progress_") }
                .forEach { prefs.remove(it) }
            prefs.remove(lastSlugKey)
        }
    }
}
