package net.birme.fojing.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import net.birme.fojing.data.ScriptureRepository
import net.birme.fojing.data.local.ReaderPreferences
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
    val hidden: Boolean = false,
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
    /** Every sutra, including hidden ones. */
    val allRows: List<HomeRow> = emptyList(),
    val resume: Resume? = null,
    val loading: Boolean = true,
) {
    val rows get() = allRows.filterNot { it.hidden }
}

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
                val progress = combine(sutras.map { preferences.observeProgress(it.slug) }) { it.toList() }
                val rows = combine(progress, preferences.observeHidden()) { seqs, hidden ->
                    sutras.mapIndexed { i, s ->
                        HomeRow(s.slug, s.shortTitle, s.description, s.lengthNote, s.chunkCount, seqs[i], s.slug in hidden)
                    }
                }
                combine(rows, preferences.observeLastSlug()) { list, last ->
                    val row = list.firstOrNull { it.slug == last && it.started && !it.hidden }
                    val line = row?.let { r -> repository.loadSutra(r.slug).chunks.firstOrNull { it.seq == r.seq } }
                    list to line?.let { Resume(row, it.original) }
                }
            }.collect { (rows, resume) -> _uiState.update { it.copy(allRows = rows, resume = resume) } }
        }
    }

    fun setHidden(slug: String, hidden: Boolean) {
        viewModelScope.launch { preferences.setHidden(slug, hidden) }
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
