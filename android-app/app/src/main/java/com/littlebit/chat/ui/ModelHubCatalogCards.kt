package com.littlebit.chat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.ImageCatalogEntry
import com.littlebit.chat.data.VisionCatalogEntry
import com.littlebit.chat.data.catalogueFileSize
import com.littlebit.chat.ui.theme.CrispShapes

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T : Any> CatalogFilter(
    title: String,
    entries: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T?) -> Unit,
) {
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("All") })
            for (entry in entries) {
                FilterChip(
                    selected = selected == entry,
                    onClick = { onSelect(entry) },
                    label = { Text(label(entry), maxLines = 1, softWrap = false) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VisionCatalogCard(entry: VisionCatalogEntry, openLink: (String) -> Unit) {
    CatalogResourceCard(
        title = entry.name,
        publisher = entry.publisher,
        description = "Image understanding · Qwen2.5-VL support in llama.cpp",
        ramNote = entry.ramNote,
    ) {
        Text("${entry.quant} GGUF · ${catalogueFileSize(entry.model.fileBytes)}", style = MaterialTheme.typography.bodySmall)
        Text("${entry.projector.name} · ${catalogueFileSize(entry.projector.fileBytes)}", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TonalPillButton(text = "Download GGUF", onClick = { openLink(entry.model.url) })
            TonalPillButton(text = "Download mmproj", onClick = { openLink(entry.projector.url) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImageCatalogCard(entry: ImageCatalogEntry, openLink: (String) -> Unit) {
    var showFiles by rememberSaveable(entry.id) { mutableStateOf(false) }
    CatalogResourceCard(
        title = entry.name,
        publisher = entry.publisher,
        description = "${entry.capabilities} · ${catalogueFileSize(entry.fileBytes)} total download",
        ramNote = entry.ramNote,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TonalPillButton(
                text = if (showFiles) "Hide bundle files" else "Bundle files (${entry.files.size})",
                onClick = { showFiles = !showFiles },
            )
            TonalPillButton(text = "Publisher files", onClick = { openLink(entry.url) })
        }
        if (showFiles) {
            for (file in entry.files) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "Download bundle file") { openLink(file.url) }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        file.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(catalogueFileSize(file.fileBytes), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun CatalogResourceCard(
    title: String,
    publisher: String,
    description: String,
    ramNote: String,
    actions: @Composable () -> Unit,
) {
    Card(
        shape = CrispShapes.card,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(publisher, style = MaterialTheme.typography.labelMedium)
            Text(description, style = MaterialTheme.typography.bodySmall)
            Text(ramNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions()
        }
    }
}
