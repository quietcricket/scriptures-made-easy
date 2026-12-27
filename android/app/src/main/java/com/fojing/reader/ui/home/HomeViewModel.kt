package com.fojing.reader.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fojing.reader.data.ScriptureRepository
import com.fojing.reader.data.local.ReaderPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeRow(
    val slug: String,
    val title: String,
    val description: String,
    val lengthNote: String,
    val lineCount: Int,
    val seq: Int,
) {
    val started get() = seq > 0
    val status get() = when {
        !started -> "未读"
        seq >= lineCount - 1 -> "已读完"
        else -> "读到第 ${seq + 1} 句"
    }
}

/** The line the reader stopped at in the sutra they read last. */
data class Resume(val row: HomeRow, val line: String)

data class HomeUiState(
    val rows: List<HomeRow> = emptyList(),
    val resume: Resume? = null,
    val loading: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val repository: ScriptureRepository,
    private val preferences: ReaderPreferences,
) : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        observeContent()
        refresh()
    }

    /** Progress is observed, not read once, so this is current when the reader closes. */
    private fun observeContent() {
        viewModelScope.launch {
            repository.observeSutras().flatMapLatest { sutras ->
                if (sutras.isEmpty()) return@flatMapLatest flowOf(emptyList<HomeRow>() to null)
                val rows = combine(sutras.map { preferences.observeProgress(it.slug) }) { progress ->
                    sutras.mapIndexed { i, s ->
                        HomeRow(s.slug, s.shortTitle, s.description, s.lengthNote, s.chunkCount, progress[i])
                    }
                }
                combine(rows, preferences.observeLastSlug()) { list, last ->
                    val row = list.firstOrNull { it.slug == last && it.started }
                    val line = row?.let { r -> repository.loadSutra(r.slug).chunks.firstOrNull { it.seq == r.seq } }
                    list to line?.let { Resume(row, it.original) }
                }
            }.collect { (rows, resume) -> _uiState.update { it.copy(rows = rows, resume = resume) } }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            try {
                repository.applySeed()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An unreadable seed still leaves the network as a source.
            }
            repository.sync() // Silent on failure: the reader keeps what is already stored.
            _uiState.update { it.copy(loading = false) }
        }
    }
}
