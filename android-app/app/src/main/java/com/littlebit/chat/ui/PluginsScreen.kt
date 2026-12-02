package com.littlebit.chat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.plugins.PluginRegistry

private fun pluginIcon(id: String): ImageVector = when (id) {
    "web-search" -> Icons.Default.Search
    "calculator" -> Icons.Default.Build
    "file-reader" -> Icons.Default.Description
    else -> Icons.Default.Notifications
}

/**
 * Plugins & Tools screen: offline calculator/clock toggles and Standard-edition
 * opt-in web search configuration.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val buzz = hapticAction()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Plugins & Tools", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "web-status") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (com.littlebit.chat.BuildConfig.WEB_SEARCH) {
                            Text("Web search", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Enable Search in the composer to send that turn’s query to this provider. LittleBit uses up to three results with usable excerpts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (name in listOf("DuckDuckGo", "SearXNG")) {
                                    FilterChip(
                                        selected = vm.settings.searchProvider == name,
                                        onClick = { buzz(); vm.settings.searchProvider = name },
                                        label = { Text(name, maxLines = 1, softWrap = false) },
                                    )
                                }
                            }
                            if (vm.settings.searchProvider == "SearXNG") {
                                OutlinedTextField(
                                    value = vm.settings.searxUrl,
                                    onValueChange = { vm.settings.searxUrl = it },
                                    singleLine = true,
                                    label = { Text("HTTPS instance URL") },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Offline · Zero Network",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                BadgeChip("Air-gapped", MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                "All local tools run strictly on-device. No INTERNET or ACCESS_NETWORK_STATE permissions are declared.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            items(PluginRegistry.plugins, key = { it.id }) { plugin ->
                Card(
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(16.dp),
                    ) {
                        Icon(
                            pluginIcon(plugin.id),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp),
                        ) {
                            Text(plugin.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                // UI-05: a "Coming Soon" chip read like a broken switch.
                                // The honest status lives on the description line.
                                if (plugin.isEnabled) plugin.description else
                                    "${plugin.description} · Not yet available in local offline mode",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (plugin.isEnabled) {
                            val calc = plugin.id == "calculator"
                            Switch(
                                checked = if (calc) vm.settings.calculator else vm.settings.clock,
                                onCheckedChange = {
                                    buzz()
                                    if (calc) vm.settings.calculator = it else vm.settings.clock = it
                                    vm.invalidateDraft()
                                },
                            )
                        } else {
                            // Proper disabled styling: no toggle to tap, nothing implies
                            // the feature is one tap away.
                            Switch(checked = false, onCheckedChange = null, enabled = false)
                        }
                    }
                }
            }
            item(key = "plugins-footer") { Spacer(Modifier.height(16.dp)) }
        }
    }
}
