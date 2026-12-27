package com.fojing.reader.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fojing.reader.data.ScriptureRepository
import com.fojing.reader.data.local.ChoiceDao
import com.fojing.reader.data.local.ChunkEntity
import com.fojing.reader.data.local.ReaderPreferences
import com.fojing.reader.data.local.Settings
import com.fojing.reader.data.local.ViewMode
import com.fojing.reader.data.model.Term
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Which rendering a chunk shows: the reader's saved choice for that chunk, else
 * the global default, else whatever exists. Pure so it can be tested directly.
 */
fun resolveStyle(saved: String?, default: String, available: Set<String>): String = when {
    saved != null && saved in available -> saved
    default in available -> default
    else -> available.firstOrNull() ?: default
}

data class ReaderRow(
    val id: String,
    val seq: Int,
    val original: String,
    val text: String,
    val style: String,
    val section: String?,
    val variants: Map<String, String>,
    /** Every known word in the line. */
    val terms: List<TermSpan> = emptyList(),
    /** The words dotted here: only the first time each appears in a section. */
    val marked: List<TermSpan> = emptyList(),
)

data class LineTerms(val all: List<TermSpan>, val marked: List<TermSpan>)

/** Long texts repeat a few words constantly; dotting each one would bury the line. */
fun markTerms(chunks: List<ChunkEntity>, terms: List<Term>): Map<String, LineTerms> {
    val seen = mutableSetOf<String>()
    return chunks.associate { chunk ->
        if (chunk.section != null) seen.clear()
        val all = findTerms(chunk.original, terms)
        chunk.id to LineTerms(all, all.filter { seen.add(it.term.term) })
    }
}

data class ReaderUiState(
    val title: String = "",
    val rows: List<ReaderRow> = emptyList(),
    val settings: Settings = Settings(),
    val currentSeq: Int = 0,
    val terms: List<Term> = emptyList(),
    /** Opened from the first line, where one line is shown unfolded to teach the gesture. */
    val openedAtStart: Boolean = false,
    val loading: Boolean = true,
)

class ReaderViewModel(
    private val slug: String,
    startSeq: Int,
    private val repository: ScriptureRepository,
    private val choiceDao: ChoiceDao,
    private val preferences: ReaderPreferences,
    private val loadTerms: suspend () -> List<Term> = { emptyList() },
) : ViewModel() {
    private val _uiState = MutableStateFlow(ReaderUiState(currentSeq = startSeq, openedAtStart = startSeq == 0))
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
            val spans = markTerms(loaded.chunks, terms)

            combine(choiceDao.observeChoices(), preferences.observeSettings(), ::Pair)
                .collect { (choices, settings) ->
                    val savedByChunk = choices.associate { it.chunkId to it.style }
                    val rows = loaded.chunks.map { chunk ->
                        val variants = loaded.translations[chunk.id].orEmpty()
                        val style = resolveStyle(savedByChunk[chunk.id], settings.defaultStyle, variants.keys)
                        ReaderRow(
                            id = chunk.id,
                            seq = chunk.seq,
                            original = chunk.original,
                            text = variants[style] ?: "（暂无译文）",
                            style = style,
                            section = chunk.section,
                            variants = variants,
                            terms = spans.getValue(chunk.id).all,
                            marked = spans.getValue(chunk.id).marked,
                        )
                    }
                    // Update in place: switching a variant must not move the reading position.
                    _uiState.update {
                        it.copy(
                            title = title,
                            terms = terms,
                            rows = rows,
                            settings = settings,
                            loading = false,
                        )
                    }
                }
        }
    }

    fun chooseVariant(chunkId: String, style: String) {
        viewModelScope.launch { choiceDao.setChoice(chunkId, style) }
    }

    fun setFontSize(step: Int) {
        viewModelScope.launch { preferences.setFontSizeStep(step) }
    }

    fun setDefaultStyle(style: String) {
        viewModelScope.launch { preferences.setDefaultStyle(style) }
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
