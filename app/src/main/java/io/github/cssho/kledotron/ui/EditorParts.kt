package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import kotlinx.coroutines.delay

/** 押し続けた時に、くり返し始めるまでの時間と、その間隔。 */
private const val HOLD_MILLIS = 400L
private const val REPEAT_MILLIS = 80L

/** 指で押しやすい、いちばん低い高さ。 */
val LeastHeight = 48.dp

@Composable
fun EditorSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.semantics { heading() }, Color.White, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

/** 同じ幅で並べる。最後の段の余りは空けておく。 */
@Composable
fun <T> EvenRows(
    items: List<T>,
    columns: Int,
    columnGap: Dp = 8.dp,
    content: @Composable RowScope.(index: Int, item: T) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        items.withIndex().chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(columnGap)) {
                for ((index, item) in row) content(index, item)
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 選べる項目。[isSounding] の間は、内側が光る。 */
@Composable
fun ChoiceCell(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    isSounding: Boolean = false,
) {
    Column(
        modifier
            .heightIn(min = LeastHeight)
            .clip(ItemShape)
            .background(if (isSounding) UserColor.copy(alpha = 0.3f) else Color.Transparent)
            .border(1.dp, if (isSelected) UserColor else QuietLine, ItemShape)
            .selectable(isSelected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Text(
            text,
            color = Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (detail != null) Text(detail, color = QuietText, maxLines = 1, style = MaterialTheme.typography.labelSmall)
    }
}

/** 画面の中の切り替え。その下の選択肢と見分けられるように、ひと続きの面にする。 */
@Composable
fun <T> Segments(items: List<T>, selected: T, nameOf: @Composable (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(modifier.fillMaxWidth().clip(ItemShape).background(Color.Black).selectableGroup()) {
        for (item in items) {
            val isSelected = item == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = LeastHeight)
                    .selectable(isSelected, role = Role.Tab) { onSelect(item) }
                    .padding(4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isSelected) SelectedFill else Color.Transparent)
                    .heightIn(min = LeastHeight - 8.dp),
                Alignment.Center,
            ) {
                Text(
                    nameOf(item),
                    color = if (isSelected) Color.White else QuietText,
                    maxLines = 1,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** 名前と今の値を見せ、タップすると候補を出す。 */
@Composable
fun <T> Picker(
    label: String,
    selected: T,
    options: List<T>,
    nameOf: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        LabeledBox(label, Modifier.clickable(role = Role.DropdownList) { isOpen = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(nameOf(selected), Modifier.weight(1f), Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Symbol(Symbols.ChevronDown, label = null, tint = Color.White, size = 18.dp)
            }
        }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }) {
            for (option in options) {
                DropdownMenuItem(
                    text = { Text(nameOf(option), color = Color.White) },
                    onClick = {
                        isOpen = false
                        onSelect(option)
                    },
                    modifier = Modifier
                        .background(if (option == selected) SelectedFill else Color.Transparent)
                        .semantics { this.selected = option == selected },
                )
            }
        }
    }
}

/** 数を 1 つずつ変える。押し続けると続けて変わる。 */
@Composable
fun Stepper(
    label: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) = StepperFrame(
    label,
    value.toString(),
    onLess = { onChange(value - 1) }.takeIf { value > range.first },
    onMore = { onChange(value + 1) }.takeIf { value < range.last },
    modifier,
)

/**
 * @param onLess 減らせない時は null。[onMore] も同じ。
 * @param spoken 読み上げでの名前。
 */
@Composable
fun StepperFrame(
    label: String,
    text: String,
    onLess: (() -> Unit)?,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
    spoken: String = label,
) {
    LabeledBox(label, modifier, padding = 0) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RepeatButton("−", stringResource(R.string.less, spoken), onLess, Modifier.weight(1f))
            Text(text, Modifier.widthIn(min = 28.dp), Color.White, maxLines = 1, textAlign = TextAlign.Center)
            RepeatButton("+", stringResource(R.string.more, spoken), onMore, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RepeatButton(symbol: String, description: String, onStep: (() -> Unit)?, modifier: Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    val currentStep by rememberUpdatedState(onStep)
    var hasRepeated by remember { mutableStateOf(false) }
    LaunchedEffect(isPressed) {
        if (!isPressed) return@LaunchedEffect
        hasRepeated = false
        delay(HOLD_MILLIS)
        while (true) {
            hasRepeated = true
            currentStep?.invoke()
            delay(REPEAT_MILLIS)
        }
    }
    Box(
        modifier
            .heightIn(min = LeastHeight)
            .clickable(interactions, LocalIndication.current, enabled = onStep != null, role = Role.Button) {
                // 押し続けた後に指を離した時は、もう 1 つ余計に進めない。
                if (!hasRepeated) onStep?.invoke()
            }
            .semantics { contentDescription = description },
        Alignment.Center,
    ) {
        Text(symbol, color = if (onStep != null) Color.White else DisabledText, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun LabeledBox(label: String, modifier: Modifier, padding: Int = 12, content: @Composable () -> Unit) {
    Column(modifier, Arrangement.spacedBy(4.dp)) {
        Text(label, color = QuietText, maxLines = 1, style = MaterialTheme.typography.labelMedium)
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = LeastHeight)
                .border(1.dp, QuietLine, ItemShape)
                .clip(ItemShape)
                .padding(horizontal = padding.dp),
            Alignment.CenterStart,
        ) { content() }
    }
}

/**
 * 数の付いた言葉。
 *
 * plurals は端末の言語の決まりで選ぶので、英語で見せる中国語などの端末で「1 links」になる。
 */
@Composable
fun counted(count: Int, @StringRes one: Int, @StringRes other: Int) =
    stringResource(if (count == 1) one else other, count)
