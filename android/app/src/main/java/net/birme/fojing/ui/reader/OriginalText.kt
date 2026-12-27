package net.birme.fojing.ui.reader

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.birme.fojing.data.model.Term

data class TermSpan(val start: Int, val end: Int, val term: Term)

/** Non-overlapping terms in reading order; where two match at one place, the longer wins. */
fun findTerms(text: String, terms: List<Term>): List<TermSpan> = findTerms(text, indexTerms(terms))

/** Terms by first character, longest first, so a long text need not try every term at every character. */
fun indexTerms(terms: List<Term>): Map<Char, List<Term>> =
    terms.filter { it.term.isNotEmpty() }.sortedByDescending { it.term.length }.groupBy { it.term.first() }

fun findTerms(text: String, index: Map<Char, List<Term>>): List<TermSpan> {
    val spans = mutableListOf<TermSpan>()
    var i = 0
    while (i < text.length) {
        val hit = index[text[i]]?.firstOrNull { text.startsWith(it.term, i) }
        if (hit == null) {
            i++
        } else {
            spans += TermSpan(i, i + hit.term.length, hit)
            i += hit.term.length
        }
    }
    return spans
}

/**
 * The classical line. Dotted words open their note; anywhere else toggles the line, if it can be toggled.
 * Screen readers get the words as named actions, since they cannot aim at one.
 */
@Composable
fun OriginalText(
    text: String,
    spans: List<TermSpan>,
    fontSizeSp: Float,
    onToggle: (() -> Unit)?,
    onTerm: (Term) -> Unit,
    modifier: Modifier = Modifier,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val toggle by rememberUpdatedState(onToggle)
    val open by rememberUpdatedState(onTerm)
    val accent = MaterialTheme.colorScheme.primary

    Text(
        text,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.7f).sp,
        onTextLayout = { layout = it },
        modifier = modifier
            .semantics {
                toggle?.let { onClick(label = "对照译文") { it(); true } }
                customActions = spans.map { span ->
                    CustomAccessibilityAction("解释“${span.term.term}”") { open(span.term); true }
                }
            }
            .pointerInput(spans) {
                detectTapGestures { at ->
                    val hit = layout?.let { l ->
                        spans.firstOrNull { s -> (s.start until s.end).any { l.getBoundingBox(it).inflate(4.dp.toPx()).contains(at) } }
                    }
                    if (hit != null) open(hit.term) else toggle?.invoke()
                }
            }
            .drawBehind {
                val l = layout ?: return@drawBehind
                val dots = PathEffect.dashPathEffect(floatArrayOf(0f, 4.dp.toPx()))
                // Grouped by visual line, because a term can wrap.
                spans.forEach { s ->
                    (s.start until s.end).groupBy { l.getLineForOffset(it) }.forEach { (line, chars) ->
                        val y = l.getLineBaseline(line) + 7.dp.toPx()
                        drawLine(
                            accent,
                            Offset(l.getBoundingBox(chars.first()).left + 2.dp.toPx(), y),
                            Offset(l.getBoundingBox(chars.last()).right - 2.dp.toPx(), y),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            pathEffect = dots,
                        )
                    }
                }
            },
    )
}
