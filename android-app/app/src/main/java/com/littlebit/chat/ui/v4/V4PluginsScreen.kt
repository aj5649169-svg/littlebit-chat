package com.littlebit.chat.ui.v4

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.BuildConfig
import com.littlebit.chat.plugins.PluginRegistry
import com.littlebit.chat.ui.ChatViewModel
import com.littlebit.chat.ui.hapticAction
import com.littlebit.chat.ui.theme.LocalV4Palette
import com.littlebit.chat.ui.theme.V4Type

private fun pluginIcon(id: String): ImageVector = when (id) {
    "web-search" -> LbIcons.Search
    "calculator" -> LbIcons.Bolt
    "file-reader" -> LbIcons.Inspector
    else -> LbIcons.Diagnostics
}

/**
 * Plugins and tools on the v4 system.
 *
 * The offline build has no network permission, so it states that plainly and
 * offers no switch that could imply otherwise. Toggles still write the same
 * SettingsStore keys and invalidate the draft exactly as the v3 screen did.
 */
@Composable
fun V4PluginsScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val palette = LocalV4Palette.current
    val buzz = hapticAction()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        V4ScreenHeader(title = "Plugins & Tools", subtitle = "offline utilities", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            V4SectionRule("Network")
            if (BuildConfig.WEB_SEARCH) {
                Text("Web search", style = V4Type.titleSm, color = palette.onSurface)
                Text(
                    "Enable Search in the composer to send that turn's query to this provider. LittleBit uses up to three results with usable excerpts.",
                    style = V4Type.bodySm,
                    color = palette.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 4.dp)) {
                    for (name in listOf("DuckDuckGo", "SearXNG")) {
                        V4Chip(name, vm.settings.searchProvider == name, {
                            buzz()
                            vm.settings.searchProvider = name
                        })
                    }
                }
                if (vm.settings.searchProvider == "SearXNG") {
                    V4Field(
                        value = vm.settings.searxUrl,
                        onValueChange = { vm.settings.searxUrl = it },
                        label = "HTTPS instance URL",
                        mono = true,
                        singleLine = true,
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Offline · zero network", style = V4Type.titleSm, color = palette.onSurface)
                        Text(
                            "All local tools run on-device. No INTERNET or ACCESS_NETWORK_STATE permission is declared.",
                            style = V4Type.bodySm,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    V4Badge("AIR-GAPPED", tone = V4Tone.PRIMARY)
                }
            }

            V4SectionRule("Tools")
            for (plugin in PluginRegistry.plugins) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Icon(
                        pluginIcon(plugin.id),
                        contentDescription = null,
                        tint = palette.primary,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(plugin.name, style = V4Type.titleSm, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (plugin.isEnabled) {
                                plugin.description
                            } else {
                                "${plugin.description} · not yet available in local offline mode"
                            },
                            style = V4Type.bodySm,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    if (plugin.isEnabled) {
                        val calculator = plugin.id == "calculator"
                        V4Toggle(
                            checked = if (calculator) vm.settings.calculator else vm.settings.clock,
                            semanticsLabel = "${plugin.name} tool",
                            onCheckedChange = { enabled ->
                                buzz()
                                if (calculator) vm.settings.calculator = enabled else vm.settings.clock = enabled
                                vm.invalidateDraft()
                            },
                        )
                    } else {
                        V4Badge("DISABLED", tone = V4Tone.NEUTRAL)
                    }
                }
                V4Divider()
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
