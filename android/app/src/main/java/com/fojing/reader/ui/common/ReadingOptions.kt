package com.fojing.reader.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.fojing.reader.data.local.Styles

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

@Composable
fun DefaultStylePicker(current: String, onPick: (String) -> Unit) {
    Column {
        Text("默认读法", style = MaterialTheme.typography.titleMedium)
        Text(
            "没有单独选过的句子，都用这种读法",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Styles.ALL.forEach { style ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(current == style, role = Role.RadioButton) { onPick(style) }
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = current == style, onClick = null)
                Text(Styles.displayName(style))
            }
        }
    }
}
