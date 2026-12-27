package net.birme.fojing.ui.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.birme.fojing.data.local.ViewMode
import net.birme.fojing.data.model.Term
import net.birme.fojing.ui.common.FontSizePicker
import net.birme.fojing.ui.common.fontSizeSp
import kotlinx.coroutines.launch

private enum class Panel { CONTENTS, OPTIONS }

private val JUMP_ROW_HEIGHT = 52.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(viewModel: ReaderViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var termName by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    if (state.loading || state.rows.isEmpty()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TextButton(onClick = onBack) { Text("‹ 首页") }
            Text(if (state.loading) "加载中…" else "暂无经文", Modifier.padding(24.dp))
        }
        return
    }

    // Created only once rows exist, so the list can start at the saved line directly.
    val listState = rememberLazyListState(state.rows.indexOfFirst { it.seq == state.currentSeq }.coerceAtLeast(0))
    ReportPosition(listState, state.rows, viewModel::onVisibleChunkChanged)
    val jumpTo = { row: ReaderRow ->
        panel = null
        termName = null
        scope.launch { listState.scrollToItem(state.rows.indexOf(row)) }
        Unit
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ 首页") }
            TextButton(onClick = { panel = Panel.CONTENTS }, modifier = Modifier.weight(1f)) {
                Text(
                    "${state.title} · 第 ${state.currentSeq + 1} / ${state.rows.size} 句 ▾",
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { panel = Panel.OPTIONS }) { Text("字号") }
        }

        val mode = state.settings.viewMode
        // Lines change height between views, so hold the line being read rather than the pixel offset.
        var shownMode by rememberSaveable { mutableStateOf(mode) }
        if (mode != shownMode) {
            shownMode = mode
            listState.requestScrollToItem(state.rows.indexOfFirst { it.seq == state.currentSeq }.coerceAtLeast(0))
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("lines"),
        ) {
            items(state.rows, key = { it.id }) { row ->
                // Keyed by mode: switching view closes any opened lines.
                key(mode) {
                    Line(
                        row = row,
                        mode = mode,
                        fontSize = fontSizeSp(state.settings.fontSizeStep),
                        onTerm = { termName = it.term },
                    )
                }
            }
            item(key = "end") {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("《${state.title}》读完了", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { jumpTo(state.rows.first()) }) { Text("从头再读") }
                }
            }
        }

        HorizontalDivider()
        ViewModeBar(mode, viewModel::setViewMode)
    }

    when (panel) {
        Panel.CONTENTS -> {
            val sections = state.rows.filter { it.section != null }
            val current = sections.indexOfLast { it.seq <= state.currentSeq }
            // A long text has dozens of sections: open the list with the current one in view.
            val start = with(LocalDensity.current) { (JUMP_ROW_HEIGHT * (current - 2).coerceAtLeast(0)).roundToPx() }
            Sheet({ panel = null }, scroll = rememberScrollState(start)) {
                SheetTitle(state.title)
                sections.forEachIndexed { i, row ->
                    JumpRow(row.section.orEmpty(), row.seq, current = i == current) { jumpTo(row) }
                }
            }
        }
        // No scrim, so the page behind shows each change as it is made.
        Panel.OPTIONS -> Sheet({ panel = null }, scrim = Color.Transparent) {
            FontSizePicker(state.settings.fontSizeStep, viewModel::setFontSize)
        }
        null -> Unit
    }

    state.terms.firstOrNull { it.term == termName }?.let { term ->
        Sheet({ termName = null }) {
            SheetTitle(term.term)
            Text(term.reading, color = MaterialTheme.colorScheme.primary)
            Text(term.meaning, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            Text(term.note, lineHeight = 28.sp, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
            state.rows.filter { it.terms.any { s -> s.term == term } && it.seq != state.currentSeq }.take(3).forEach { row ->
                JumpRow(row.original, row.seq) { jumpTo(row) }
            }
        }
    }
}

/** The line being read is the last one that starts near the top; the end of the list counts as the last. */
@Composable
private fun ReportPosition(listState: LazyListState, rows: List<ReaderRow>, onSeq: (Int) -> Unit) {
    val currentRows by rememberUpdatedState(rows)
    val report by rememberUpdatedState(onSeq)
    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    LaunchedEffect(listState) {
        snapshotFlow {
            if (!listState.canScrollForward && listState.canScrollBackward) {
                currentRows.lastIndex
            } else {
                listState.layoutInfo.visibleItemsInfo.lastOrNull { it.offset <= threshold }?.index
                    ?: listState.firstVisibleItemIndex
            }
        }.collect { i -> report(currentRows[i.coerceIn(currentRows.indices)].seq) }
    }
}

/** 对读 always shows both texts. In the other two modes a tap reveals the one that is hidden. */
@Composable
private fun Line(row: ReaderRow, mode: ViewMode, fontSize: Int, onTerm: (Term) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val toggle = { open = !open }.takeIf { mode != ViewMode.PAIRED }
    val showOriginal = open || mode != ViewMode.PLAIN

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        row.section?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 28.dp),
            )
        }
        if (showOriginal) {
            OriginalText(
                text = row.original,
                spans = row.marked,
                fontSizeSp = fontSize * 1.35f,
                onToggle = toggle,
                onTerm = onTerm,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            )
        }
        // A mantra is read by sound, so both texts are the same: show it once.
        val repeated = showOriginal && row.text == row.original
        if (!repeated && (open || mode != ViewMode.ORIGINAL)) {
            Text(
                row.text,
                fontSize = fontSize.sp,
                lineHeight = (fontSize * 1.75f).sp,
                color = MaterialTheme.colorScheme.run { if (mode == ViewMode.PLAIN) onSurface else onSurfaceVariant },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (toggle != null) Modifier.clickable(onClickLabel = "对照原文", onClick = toggle) else Modifier)
                    .padding(vertical = 8.dp),
            )
        }
        if (showOriginal) {
            HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** One solid segment on a quiet track: the current mode has to be visible without reading the labels. */
@Composable
private fun ViewModeBar(mode: ViewMode, onMode: (ViewMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainerHighest)
            .padding(4.dp),
    ) {
        ViewMode.entries.forEach {
            val selected = it == mode
            Text(
                it.label,
                textAlign = TextAlign.Center,
                fontSize = 17.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (selected) colors.primary else Color.Transparent)
                    .selectable(selected, role = Role.Tab) { onMode(it) }
                    .testTag("mode-${it.name}")
                    .padding(vertical = 12.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(
    onDismiss: () -> Unit,
    scrim: Color = Color.Black.copy(alpha = 0.32f),
    scroll: ScrollState = rememberScrollState(),
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        scrimColor = scrim,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Column(Modifier.verticalScroll(scroll).padding(horizontal = 24.dp).padding(bottom = 24.dp)) { content() }
    }
}

@Composable
private fun SheetTitle(text: String) =
    Text(text, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 38.sp)

@Composable
private fun JumpRow(label: String, seq: Int, current: Boolean = false, onClick: () -> Unit) {
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = JUMP_ROW_HEIGHT),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (current) MaterialTheme.colorScheme.primary else Color.Unspecified,
            fontWeight = if (current) FontWeight.Bold else null,
            modifier = Modifier.weight(1f).semantics { selected = current },
        )
        Text("第 ${seq + 1} 句", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
