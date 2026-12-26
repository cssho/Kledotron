package io.github.cssho.kledotron.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.source.MacroSource

/** パッチごとに名前と効き方が変わる、3 つのつまみ。 */
@Composable
fun MacroKnobs(macros: List<MacroSource>, holder: PatchHolder, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        macros.forEachIndexed { index, macro ->
            Column(Modifier.weight(1f)) {
                Text(
                    macro.displayName,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CenteredSlider(
                    value = macro.position * 2f - 1f,
                    label = macro.displayName,
                    color = UserColor,
                    onChange = {
                        macro.moveTo((it + 1f) / 2f)
                        holder.setMacroPosition(index, macro.position)
                    },
                    onChangeFinished = holder::saveLastState,
                )
            }
        }
    }
}
