package net.birme.fojing.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val FONT_STEPS = listOf("小" to 16, "中" to 18, "大" to 21, "特大" to 25)

fun fontSizeSp(step: Int): Int = FONT_STEPS[(step - 1).coerceIn(FONT_STEPS.indices)].second

@Composable
fun FontSizePicker(step: Int, onPick: (Int) -> Unit) {
    Column {
        Text("字号", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FONT_STEPS.forEachIndexed { i, (label, _) ->
                FilterChip(selected = step == i + 1, onClick = { onPick(i + 1) }, label = { Text(label) })
            }
        }
    }
}
