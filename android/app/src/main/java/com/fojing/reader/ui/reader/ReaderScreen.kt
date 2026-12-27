package com.fojing.reader.ui.reader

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fojing.reader.data.local.Styles
import com.fojing.reader.data.local.ViewMode
import com.fojing.reader.data.model.Term
import com.fojing.reader.ui.common.DefaultStylePicker
import com.fojing.reader.ui.common.FontSizePicker
import com.fojing.reader.ui.common.fontSizeSp
import kotlinx.coroutines.launch

private enum class Panel { CONTENTS, OPTIONS }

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

    // Shown once per opening; it must not unfold again on every change of view.
    var showExample by rememberSaveable { mutableStateOf(state.openedAtStart) }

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
            itemsIndexed(state.rows, key = { _, row -> row.id }) { index, row ->
                // Keyed by mode: switching view closes any opened lines.
                key(mode) {
                    Line(
                        row = row,
                        mode = mode,
                        fontSize = fontSizeSp(state.settings.fontSizeStep),
                        startOpen = showExample && row.seq == 0,
                        onPick = {
                            viewModel.chooseVariant(row.id, it)
                            // Folding a line whose top is off screen would otherwise land on the next one.
                            if (listState.firstVisibleItemIndex == index) listState.requestScrollToItem(index)
                        },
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
        ViewModeBar(mode) {
            showExample = false
            viewModel.setViewMode(it)
        }
    }

    when (panel) {
        Panel.CONTENTS -> Sheet({ panel = null }) {
            SheetTitle(state.title)
            state.rows.filter { it.section != null }.forEach { row ->
                JumpRow(row.section.orEmpty(), row.seq) { jumpTo(row) }
            }
        }
        // No scrim, so the page behind shows each change as it is made.
        Panel.OPTIONS -> Sheet({ panel = null }, scrim = Color.Transparent) {
            FontSizePicker(state.settings.fontSizeStep, viewModel::setFontSize)
            Text("", Modifier.padding(4.dp))
            DefaultStylePicker(state.settings.defaultStyle, viewModel::setDefaultStyle)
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

@Composable
private fun Line(
    row: ReaderRow,
    mode: ViewMode,
    fontSize: Int,
    startOpen: Boolean,
    onPick: (String) -> Unit,
    onTerm: (Term) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        row.section?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 28.dp),
            )
        }
        if (open || mode != ViewMode.PLAIN) {
            OriginalText(
                text = row.original,
                spans = row.marked,
                fontSizeSp = fontSize * 1.35f,
                onToggle = { open = !open },
                onTerm = onTerm,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            )
        }
        when {
            open -> Ways(row, fontSize) {
                onPick(it)
                open = false
            }
            mode != ViewMode.ORIGINAL -> Text(
                row.text,
                fontSize = fontSize.sp,
                lineHeight = (fontSize * 1.75f).sp,
                color = if (mode == ViewMode.PLAIN) MaterialTheme.colorScheme.onSurface else muted,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = "对照三种读法") { open = true }
                    .padding(vertical = 8.dp),
            )
        }
        if (mode != ViewMode.PLAIN || open) {
            HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** The three depths side by side. Tapping one keeps it for this line. */
@Composable
private fun Ways(row: ReaderRow, fontSize: Int, onPick: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Styles.ALL.filter { it in row.variants }.forEachIndexed { i, style ->
            val selected = style == row.style
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected, role = Role.RadioButton) { onPick(style) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    Styles.displayName(style),
                    fontSize = 14.sp,
                    lineHeight = (fontSize * 1.7f).sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(36.dp),
                )
                Text(row.variants.getValue(style), fontSize = fontSize.sp, lineHeight = (fontSize * 1.7f).sp)
            }
        }
    }
}

@Composable
private fun ViewModeBar(mode: ViewMode, onMode: (ViewMode) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        ViewMode.entries.forEach {
            Text(
                it.label,
                textAlign = TextAlign.Center,
                fontWeight = if (it == mode) FontWeight.SemiBold else FontWeight.Normal,
                color = if (it == mode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .selectable(it == mode, role = Role.Tab) { onMode(it) }
                    .testTag("mode-${it.name}")
                    .padding(vertical = 16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, scrim: Color = Color.Black.copy(alpha = 0.32f), content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        scrimColor = scrim,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) { content() }
    }
}

@Composable
private fun SheetTitle(text: String) =
    Text(text, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 38.sp)

@Composable
private fun JumpRow(label: String, seq: Int, onClick: () -> Unit) {
    HorizontalDivider()
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("第 ${seq + 1} 句", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
