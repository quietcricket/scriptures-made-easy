package com.fojing.reader.ui.shelf
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
@Composable
fun ShelfScreen(
    viewModel: ShelfViewModel,
    onOpenSutra: (String, Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ShelfScreen(state, onOpenSutra, onOpenSettings)
}

@Composable
fun ShelfScreen(
    state: ShelfUiState,
    onOpenSutra: (String, Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("佛典白话", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onOpenSettings) { Text("设置") }
        }
        if (state.rows.isEmpty()) {
            Text(if (state.loading) "加载中…" else "暂无经文,请检查网络后重试")
        } else {
            state.rows.forEach { row ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clickable { onOpenSutra(row.slug, if (row.started) row.seq else 0) },
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(row.title)
                        Text("共 ${row.chunkCount} 段")
                    }
                }
            }
        }
    }
}
