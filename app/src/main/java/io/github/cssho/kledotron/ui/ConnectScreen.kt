package io.github.cssho.kledotron.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.cssho.kledotron.R
import io.github.cssho.kledotron.patch.Destination
import io.github.cssho.kledotron.patch.PatchHolder
import io.github.cssho.kledotron.patch.Route
import io.github.cssho.kledotron.patch.Section
import io.github.cssho.kledotron.source.Availability
import io.github.cssho.kledotron.source.Source
import io.github.cssho.kledotron.source.SourceRegistry
import java.util.Locale

/** 画面の左右の余白。 */
private val LeftMargin = 16.dp

private const val NEW_CONNECTION_AMOUNT = 0.5f

/** ソースをタップし、次に送り先をタップするとつながる画面。 */
@Composable
fun ConnectScreen(
    sources: SourceRegistry,
    holder: PatchHolder,
    isPlaying: Boolean,
    frame: LongState,
    animationFrame: LongState,
    isWide: Boolean,
    modifier: Modifier = Modifier,
) {
    var sourceId by rememberSaveable { mutableStateOf(sources.all.first().id) }
    var destination by rememberSaveable { mutableStateOf<Destination?>(null) }
    var section by rememberSaveable { mutableStateOf(Section.PAD) }
    // 音を外した後に、消えた項目を選んだままにしない。
    if (section !in holder.sections) section = Section.PAD
    // 選んだ後に使わなくしたソースは、選び直しにする。
    val source = sources.all.first { it.id == sourceId }.takeIf { it.isUsed } ?: sources.all.first()
    val anchors = remember { Anchors() }

    val sourceList = @Composable { listModifier: Modifier ->
        SourceList(sources, holder, frame, source.id, anchors, listModifier) {
            sourceId = it.id
            destination = null
        }
    }
    val destinationList = @Composable { listModifier: Modifier ->
        Column(listModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.connect_from, source.displayName),
                Modifier.anchor(anchors, Part.Title),
                color = source.origin.color,
                style = MaterialTheme.typography.titleMedium,
            )
            SectionTabs(source, holder, section, anchors) { section = it }
            DestinationList(source, section, holder, destination, anchors, Modifier.weight(1f)) { destination = it }
        }
    }
    Box(modifier.intoLeftMargin().anchor(anchors, Part.Surface)) {
        ConnectLines(anchors, source, section, holder, isPlaying, frame, animationFrame, Modifier.matchParentSize())
        if (isWide) {
            Row(Modifier.padding(start = LeftMargin), Arrangement.spacedBy(16.dp)) {
                sourceList(Modifier.weight(3f))
                destinationList(Modifier.weight(2f))
            }
        } else {
            Column(Modifier.padding(start = LeftMargin), Arrangement.spacedBy(12.dp)) {
                sourceList(Modifier.weight(2f))
                destinationList(Modifier.weight(3f))
            }
        }
    }
}

/** 画面の左の余白まで広げる。送り先へのラインを、項目の左端より外に通すため。 */
private fun Modifier.intoLeftMargin() = layout { measurable, constraints ->
    val margin = LeftMargin.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + margin, maxWidth = constraints.maxWidth + margin))
    layout(placeable.width - margin, placeable.height) { placeable.place(-margin, 0) }
}

@Composable
private fun SourceList(
    sources: SourceRegistry,
    holder: PatchHolder,
    frame: LongState,
    selectedId: String,
    anchors: Anchors,
    modifier: Modifier,
    onSelect: (Source) -> Unit,
) {
    // 段の高さをそろえ、ラインが隣の文字に重ならないようにする。
    val itemHeight = 52.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 150.dp),
        modifier = modifier.anchor(anchors, Part.SourceArea),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // すき間に、選んだソースからのラインを通す。
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        items(sources.macros + sources.shown) { source ->
            val isSelected = source.id == selectedId
            SourceRow(
                source,
                frame,
                connectionCount = holder.patch.countFrom(source.id),
                modifier = Modifier
                    .heightIn(min = itemHeight)
                    .anchor(anchors, Part.Cell(source.id))
                    .clip(ItemShape)
                    .border(1.dp, if (isSelected) source.origin.color else Color.Transparent, ItemShape)
                    .selectable(isSelected, role = Role.RadioButton) { onSelect(source) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun DestinationList(
    source: Source,
    section: Section,
    holder: PatchHolder,
    selected: Destination?,
    anchors: Anchors,
    modifier: Modifier,
    onSelect: (Destination) -> Unit,
) {
    Column(modifier.anchor(anchors, Part.DestinationArea).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val isActive = source.availability == Availability.ACTIVE
        Text(
            stringResource(if (isActive) R.string.connect_hint else R.string.connect_unavailable),
            color = QuietText,
            style = MaterialTheme.typography.bodySmall,
        )
        for (destination in Destination.entries.filter { it.section == section }) {
            val route = Route(source.id, destination)
            val amount = holder.patch.connections[route]
            DestinationItem(
                destination = destination,
                amount = amount,
                isOpen = destination == selected && amount != null,
                color = source.origin.color,
                onClick = {
                    if (amount == null) {
                        holder.connect(route, NEW_CONNECTION_AMOUNT)
                        holder.saveLastState()
                    }
                    onSelect(destination)
                },
                onChange = { holder.connect(route, it) },
                onChangeFinished = holder::saveLastState,
                onDisconnect = { holder.disconnect(route) },
                modifier = Modifier.anchor(anchors, Part.Item(destination)),
            )
        }
    }
}

/** @param amount つながっていなければ null。 */
@Composable
private fun DestinationItem(
    destination: Destination,
    amount: Float?,
    isOpen: Boolean,
    color: Color,
    onClick: () -> Unit,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier,
) {
    val isConnected = amount != null
    Column(
        modifier
            .fillMaxWidth()
            .clip(ItemShape)
            .border(BorderStroke(1.dp, if (isConnected) color else QuietLine), ItemShape)
            .selectable(isConnected, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(destination.label), color = if (isConnected) Color.White else QuietText)
            if (amount != null) Text(formatAmount(amount), color = color)
        }
        if (isOpen && amount != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CenteredSlider(
                    amount,
                    stringResource(R.string.amount),
                    color,
                    onChange,
                    onChangeFinished,
                    Modifier.weight(1f),
                )
                TextAction(onDisconnect) { Text(stringResource(R.string.disconnect)) }
            }
        }
    }
}

@Composable
private fun SectionTabs(
    source: Source,
    holder: PatchHolder,
    selected: Section,
    anchors: Anchors,
    onSelect: (Section) -> Unit,
) {
    val sections = holder.sections
    val index = sections.indexOf(selected).coerceAtLeast(0)
    SecondaryTabRow(
        index,
        Modifier.anchor(anchors, Part.TabRow),
        containerColor = Color.Transparent,
        contentColor = Color.White,
        indicator = {
            TabRowDefaults.SecondaryIndicator(
                Modifier.tabIndicatorOffset(index),
                color = source.origin.color,
            )
        },
    ) {
        for (section in sections) {
            val name = stringResource(section.label)
            val count = holder.patch.countFrom(source.id, section)
            Tab(
                selected = section == selected,
                onClick = { onSelect(section) },
                modifier = Modifier.anchor(anchors, Part.SectionTab(section)),
            ) {
                Text(
                    if (count > 0) stringResource(R.string.section_with_count, name, count) else name,
                    Modifier.padding(vertical = 12.dp),
                    color = if (count > 0) source.origin.color else Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun formatAmount(amount: Float): String = String.format(Locale.ROOT, "%+.2f", amount)
