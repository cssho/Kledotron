package io.github.cssho.kledotron.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

private const val NEW_CONNECTION_AMOUNT = 0.5f
private val DisconnectedColor = Color(0xFF3A3A3A)
private val ItemShape = RoundedCornerShape(10.dp)

/** ソースをタップし、次に送り先をタップするとつながる画面。 */
@Composable
fun ConnectScreen(
    sources: SourceRegistry,
    holder: PatchHolder,
    frame: LongState,
    isWide: Boolean,
    modifier: Modifier = Modifier,
) {
    var sourceId by rememberSaveable { mutableStateOf(sources.all.first().id) }
    var destination by rememberSaveable { mutableStateOf<Destination?>(null) }
    var section by rememberSaveable { mutableStateOf(Section.PAD) }
    val source = sources.all.first { it.id == sourceId }

    val sourceList = @Composable { listModifier: Modifier ->
        SourceList(sources, holder, frame, sourceId, listModifier) {
            sourceId = it.id
            destination = null
        }
    }
    val destinationList = @Composable { listModifier: Modifier ->
        Column(listModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.connect_from, source.displayName),
                color = source.origin.color,
                style = MaterialTheme.typography.titleMedium,
            )
            SectionTabs(source, holder, section) { section = it }
            DestinationList(source, section, holder, destination, Modifier.weight(1f)) { destination = it }
        }
    }
    if (isWide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            sourceList(Modifier.weight(3f))
            destinationList(Modifier.weight(2f))
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            sourceList(Modifier.weight(2f))
            destinationList(Modifier.weight(3f))
        }
    }
}

@Composable
private fun SourceList(
    sources: SourceRegistry,
    holder: PatchHolder,
    frame: LongState,
    selectedId: String,
    modifier: Modifier,
    onSelect: (Source) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 150.dp),
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(sources.all) { source ->
            val isSelected = source.id == selectedId
            SourceMeterContent(
                source,
                frame,
                permissionText = R.string.source_needs_permission,
                connectionCount = holder.patch.countFrom(source.id),
                modifier = Modifier
                    .clip(ItemShape)
                    .border(1.dp, if (isSelected) source.origin.color else Color.Transparent, ItemShape)
                    .selectable(isSelected, role = Role.RadioButton) { onSelect(source) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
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
    modifier: Modifier,
    onSelect: (Destination) -> Unit,
) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val isActive = source.availability == Availability.ACTIVE
        Text(
            stringResource(if (isActive) R.string.connect_hint else R.string.connect_unavailable),
            color = Color.Gray,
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
) {
    val isConnected = amount != null
    Column(
        Modifier
            .fillMaxWidth()
            .clip(ItemShape)
            .border(BorderStroke(1.dp, if (isConnected) color else DisconnectedColor), ItemShape)
            .selectable(isConnected, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(destination.label), color = if (isConnected) Color.White else Color.Gray)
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
                TextButton(onClick = onDisconnect) { Text(stringResource(R.string.disconnect), color = Color.White) }
            }
        }
    }
}

@Composable
private fun SectionTabs(source: Source, holder: PatchHolder, selected: Section, onSelect: (Section) -> Unit) {
    SecondaryTabRow(
        selected.ordinal,
        containerColor = Color.Black,
        contentColor = Color.White,
        indicator = {
            TabRowDefaults.SecondaryIndicator(
                Modifier.tabIndicatorOffset(selected.ordinal),
                color = source.origin.color,
            )
        },
    ) {
        for (section in Section.entries) {
            val name = stringResource(section.label)
            val count = holder.patch.countFrom(source.id, section)
            Tab(selected = section == selected, onClick = { onSelect(section) }) {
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
