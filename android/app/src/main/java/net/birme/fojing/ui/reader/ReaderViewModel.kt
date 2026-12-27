package net.birme.fojing.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import net.birme.fojing.data.LoadedSutra
import net.birme.fojing.data.ScriptureRepository
import net.birme.fojing.data.local.ChunkEntity
import net.birme.fojing.data.local.ReaderPreferences
import net.birme.fojing.data.local.Settings
import net.birme.fojing.data.local.ViewMode
import net.birme.fojing.data.model.Term
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** The one translation shown. The content format can carry others, keyed by name. */
private const val PLAIN = "plain"

data class ReaderRow(
    val id: String,
    val seq: Int,
    val original: String,
    val text: String,
    val section: String?,
    /** Every known word in the line. */
    val terms: List<TermSpan> = emptyList(),
    /** The words dotted here: only the first time each appears in a section. */
    val marked: List<TermSpan> = emptyList(),
)

data class LineTerms(val all: List<TermSpan>, val marked: List<TermSpan>)

/** Long texts repeat a few words constantly; dotting each one would bury the line. */
fun markTerms(chunks: List<ChunkEntity>, terms: List<Term>): Map<String, LineTerms> {
    val seen = mutableSetOf<String>()
    val index = indexTerms(terms)
    return chunks.associate { chunk ->
        if (chunk.section != null) seen.clear()
        val all = findTerms(chunk.original, index)
        chunk.id to LineTerms(all, all.filter { seen.add(it.term.term) })
    }
}

data class ReaderUiState(
    val title: String = "",
    val rows: List<ReaderRow> = emptyList(),
    val settings: Settings = Settings(),
    val currentSeq: Int = 0,
    val terms: List<Term> = emptyList(),
    val loading: Boolean = true,
)

class ReaderViewModel(
    private val slug: String,
    startSeq: Int,
    private val repository: ScriptureRepository,
    private val preferences: ReaderPreferences,
    private val loadTerms: suspend () -> List<Term> = { emptyList() },
) : ViewModel() {
    private val _uiState = MutableStateFlow(ReaderUiState(currentSeq = startSeq))
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    /** Conflated, so a fast fling only persists the positions the disk can keep up with. */
    private val progressWrites = Channel<Int>(Channel.CONFLATED)

    init {
        observeContent()
        viewModelScope.launch {
            for (seq in progressWrites) {
                try {
                    preferences.setProgress(slug, seq)
                } catch (_: IOException) {
                    // Progress is best-effort and never blocks reading.
                }
            }
        }
    }

    private fun observeContent() {
        viewModelScope.launch {
            val loaded = repository.loadSutra(slug)
            val title = repository.observeSutras().first().firstOrNull { it.slug == slug }?.shortTitle.orEmpty()
            val terms = runCatching { loadTerms() }.getOrDefault(emptyList())
            val rows = withContext(Dispatchers.Default) { buildRows(loaded, terms) }

            preferences.observeSettings().collect { settings ->
                // Update in place: a change of settings must not move the reading position.
                _uiState.update {
                    it.copy(title = title, terms = terms, rows = rows, settings = settings, loading = false)
                }
            }
        }
    }

    private fun buildRows(loaded: LoadedSutra, terms: List<Term>): List<ReaderRow> {
        // A mantra line is the same in both texts: sound only, so words inside it carry no meaning to explain.
        val (sound, worded) = loaded.chunks.partition { loaded.translations[it.id]?.get(PLAIN) == it.original }
        val spans = markTerms(worded, terms) + sound.associate { it.id to LineTerms(emptyList(), emptyList()) }
        return loaded.chunks.map { chunk ->
            ReaderRow(
                id = chunk.id,
                seq = chunk.seq,
                original = chunk.original,
                text = loaded.translations[chunk.id]?.get(PLAIN) ?: "（暂无译文）",
                section = chunk.section,
                terms = spans.getValue(chunk.id).all,
                marked = spans.getValue(chunk.id).marked,
            )
        }
    }

    fun setFontSize(step: Int) {
        viewModelScope.launch { preferences.setFontSizeStep(step) }
    }

    fun setViewMode(mode: ViewMode) {
        viewModelScope.launch { preferences.setViewMode(mode) }
    }

    fun onVisibleChunkChanged(seq: Int) {
        if (seq == _uiState.value.currentSeq) return
        _uiState.update { it.copy(currentSeq = seq) }
        progressWrites.trySend(seq)
    }
}
