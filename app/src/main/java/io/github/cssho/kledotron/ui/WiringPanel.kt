package io.github.cssho.kledotron.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Availability
import io.github.cssho.kledotron.source.Source
import java.util.Locale
import kotlin.math.roundToInt

/** つなぐ操作の間だけ、つまみの所に重ねて出す面。 */
@Composable
fun WiringPanel(wiring: Wiring, holder: PatchHolder, source: Source, modifier: Modifier = Modifier) {
    val section = wiring.section
    Column(
        modifier
            .clip(PanelShape)
            .background(Panel)
            .border(1.dp, QuietLine, PanelShape)
            // 面の上のタッチを、後ろのつまみや絵に通さない。
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(start = 16.dp, top = 4.dp, end = 8.dp, bottom = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val name = source.displayName
            Column(Modifier.weight(1f)) {
                Text(
                    if (section == null) name else stringResource(R.string.wire_title, name, stringResource(section.label)),
                    color = source.origin.color,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val effect = effectOf(wiring, holder, source)
                if (effect != null) Text(effect, color = QuietText, style = MaterialTheme.typography.bodySmall)
            }
            if (section != null) SymbolAction(Symbols.Unplug, R.string.disconnect, wiring::disconnect, Modifier.padding(end = 8.dp))
            SymbolAction(Symbols.Close, R.string.show_close, wiring::close)
        }
        Column(Modifier.padding(end = 8.dp)) {
            if (section == null) SourceLinks(wiring, holder, source) else Effects(wiring, holder, source, section)
        }
    }
}

private val PanelShape = RoundedCornerShape(16.dp)

/** ソースだけを選んでいる時。つなぎ方と、今のつなぎ先を見せる。 */
@Composable
private fun SourceLinks(wiring: Wiring, holder: PatchHolder, source: Source) {
    val target = wiring.target
    val hint = when {
        target != null -> stringResource(R.string.wire_release, stringResource(target.label))
        source.availability != Availability.ACTIVE -> stringResource(R.string.connect_unavailable)
        else -> stringResource(R.string.wire_hint)
    }
    Text(hint, color = if (target != null) Color.White else QuietText, style = MaterialTheme.typography.bodySmall)
    val links = holder.connections.entries.filter { it.key.sourceId == source.id }
    if (links.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((route, amount) in links) {
            val section = route.destination.section
            FrameButton({
                wiring.open(section)
                wiring.pick(route.destination)
            }) {
                Text(
                    stringResource(R.string.wire_link, stringResource(section.label), stringResource(route.destination.label), percent(amount)),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/** 何を、どれだけ、どちら向きに変えるか。 */
@Composable
private fun Effects(wiring: Wiring, holder: PatchHolder, source: Source, section: Section) {
    val (effects, others) = Destination.entries.filter { it.section == section }.partition { it.movesEffect }
    if (effects.isEmpty()) {
        Destinations(others, wiring, holder, source)
    } else {
        // 数が多いので、分けて並べる。
        Caption(R.string.wire_song)
        Destinations(others, wiring, holder, source)
        Caption(R.string.timbre_effects)
        Destinations(effects, wiring, holder, source)
    }
    val chosen = wiring.destination ?: return
    val amount = holder.connections[Route(source.id, chosen)] ?: return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CenteredSlider(amount, stringResource(R.string.amount), UserColor, wiring::setAmount, holder::saveLastState, Modifier.weight(1f))
        Text(percent(amount), color = UserColor, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Caption(@StringRes text: Int) =
    Text(stringResource(text), Modifier.padding(top = 4.dp), QuietText, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Destinations(destinations: List<Destination>, wiring: Wiring, holder: PatchHolder, source: Source) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (destination in destinations) {
            val isConnected = Route(source.id, destination) in holder.connections
            val isChosen = destination == wiring.destination
            FrameButton(
                { wiring.pick(destination) },
                Modifier.semantics { selected = isChosen },
                container = if (isChosen) SelectedFill else Color.Transparent,
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                // つながっているものは、選んでいなくても分かるように、線と同じ色にする。
                val color = if (isConnected) source.origin.color else QuietText
                Text(stringResource(destination.label), color = color, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** 選んでいる送り先が、ソースの値につれてどう変わるか。 */
@Composable
private fun effectOf(wiring: Wiring, holder: PatchHolder, source: Source): String? {
    val chosen = wiring.destination ?: return null
    val amount = holder.connections[Route(source.id, chosen)] ?: return null
    val effect = if (amount > 0f) R.string.effect_up else if (amount < 0f) R.string.effect_down else R.string.effect_none
    return stringResource(effect, source.displayName, stringResource(chosen.label))
}

private fun percent(amount: Float) = String.format(Locale.ROOT, "%+d%%", (amount * 100).roundToInt())
