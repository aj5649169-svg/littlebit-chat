package com.littlebit.chat.ui

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.core.net.toUri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.RamBudgetEstimator
import com.littlebit.chat.ui.theme.LocalReduceMotion
import com.littlebit.chat.ui.theme.ObsidianAmber
import java.io.File

/** Single-line tonal pill button with guaranteed 48 dp touch target and no mid-word wrapping. */
@Composable
fun TonalPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    destructive: Boolean = false,
    icon: ImageVector? = null,
) {
    val container = when {
        primary -> MaterialTheme.colorScheme.primary
        destructive -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when {
        primary -> MaterialTheme.colorScheme.onPrimary
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        primary -> Color.Transparent
        destructive -> MaterialTheme.colorScheme.error.copy(alpha = 0.28f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        border = if (borderColor == Color.Transparent) null else BorderStroke(1.dp, borderColor),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = container.copy(alpha = 0.45f),
            disabledContentColor = content.copy(alpha = 0.45f),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Quiet outlined pill button with 48 dp touch target and single-line truncation safety. */
@Composable
fun QuietOutlinePill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Text(
            text = text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Small coloured status chip used for model badges (Recommended / warnings / permissions). */
@Composable
fun BadgeChip(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.22f)),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

/** Top-bar pill showing the loaded model; opens Quick Model Switcher when tapped. */
@Composable
fun ModelSelectorPill(
    modelName: String?,
    loaded: Boolean,
    status: String,
    onClick: () -> Unit,
    isPrefilling: Boolean = false,
) {
    val reduceMotion = LocalReduceMotion.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val sweepFraction = if (isPrefilling && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "prefill-pill-sweep")
        val value by transition.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1250, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "sweep",
        )
        value
    } else {
        -1f
    }

    val border = if (isPrefilling) {
        BorderStroke(1.dp, primaryColor.copy(alpha = 0.65f))
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    Surface(
        onClick = onClick,
        border = border,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .drawWithContent {
                drawContent()
                if (isPrefilling && !reduceMotion && sweepFraction >= -0.35f) {
                    val w = size.width
                    val h = size.height
                    val x = w * sweepFraction
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                primaryColor.copy(alpha = 0.16f),
                                Color.Transparent,
                            ),
                            start = Offset(x - w * 0.25f, 0f),
                            end = Offset(x + w * 0.25f, h),
                        ),
                    )
                }
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        color = if (loaded) {
                            primaryColor
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                        shape = CircleShape,
                    ),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    text = modelName?.let(::modelTitle) ?: "Select model",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = status,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = primaryColor,
                )
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = "Switch model",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * In-chat quick model switcher sheet: switches among staged private-copy GGUFs
 * and zero-copy SAF linked files without leaving the active conversation.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickModelSwitcherSheet(
    vm: ChatViewModel,
    onOpenModelHub: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.refreshLocalModels() }

    val memInfo = remember(context, vm.modelName) {
        ActivityManager.MemoryInfo().also {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
    }
    val totalRam = memInfo.totalMem
    val freeRam = freeMemory()
    val loadedBytes = vm.modelInfo?.sizeBytes ?: 0L
    val backendLabel = if (vm.settings.vulkanOffload) "Vulkan" else "CPU"
    val switching = vm.busy || vm.loadProgress >= 0f

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Switch Model", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (totalRam > 0L) {
                            "${RamBudgetEstimator.gb(freeRam)} free of ${RamBudgetEstimator.gb(totalRam)}"
                        } else {
                            "Staged on-device models"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (vm.isLoaded) {
                    TonalPillButton(
                        text = "Unload RAM",
                        destructive = true,
                        enabled = !switching,
                        onClick = {
                            vm.unloadModel()
                            onDismiss()
                        },
                    )
                }
            }

            if (vm.isLoaded && vm.modelName != null) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "Active in RAM",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            vm.modelName?.let(::modelTitle).orEmpty(),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            vm.modelInfo?.let { info ->
                                BadgeChip(info.fileType, MaterialTheme.colorScheme.onSurfaceVariant)
                                BadgeChip("%.2f GB".format(info.sizeBytes / 1e9), MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            BadgeChip(vm.activeBackendLabel, MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            val locals = vm.localModels
            val linked = vm.linkedModels
            if (locals.isEmpty() && linked.isEmpty()) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("No staged models yet", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Open Model Hub to load a .gguf from your device or pick a recommended model.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items = locals, key = { "local-${it.absolutePath}" }) { file ->
                        val active = vm.isLoaded && vm.activeModelPath == file.absolutePath
                        val budget = if (totalRam > 0L) {
                            RamBudgetEstimator.estimate(
                                modelFileBytes = file.length(),
                                nCtx = vm.settings.contextSize,
                                useVulkan = vm.settings.vulkanOffload,
                                totalRamBytes = totalRam,
                                availRamBytes = freeRam,
                                currentlyLoadedModelBytes = loadedBytes,
                            )
                        } else {
                            null
                        }
                        QuickSwitcherRow(
                            title = modelTitle(file.name),
                            quant = modelQuantLabel(file.name),
                            sizeText = "%.2f GB".format(file.length() / 1e9),
                            fitRisk = budget?.risk,
                            backend = backendLabel,
                            sourceLabel = "Private copy",
                            active = active,
                            enabled = !switching && !active,
                            onSwitch = {
                                onDismiss()
                                vm.loadLocalModel(file)
                            },
                        )
                    }
                    items(items = linked, key = { "saf-${it.first}" }) { (uri, name) ->
                        val active = vm.isLoaded && vm.activeModelPath == uri
                        QuickSwitcherRow(
                            title = modelTitle(name),
                            quant = modelQuantLabel(name),
                            sizeText = "Direct SAF · 0 B copied",
                            fitRisk = null,
                            backend = backendLabel,
                            sourceLabel = null,
                            active = active,
                            enabled = !switching && !active,
                            onSwitch = {
                                onDismiss()
                                vm.loadModelFromUri(uri.toUri())
                            },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TonalPillButton(
                    text = "Open Model Hub",
                    primary = true,
                    icon = Icons.Default.FolderOpen,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onDismiss()
                        onOpenModelHub()
                    },
                )
                TonalPillButton(text = "Done", onClick = onDismiss)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickSwitcherRow(
    title: String,
    quant: String?,
    sizeText: String,
    fitRisk: RamBudgetEstimator.Risk?,
    backend: String,
    sourceLabel: String?,
    active: Boolean,
    enabled: Boolean,
    onSwitch: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quant?.let { BadgeChip(it, MaterialTheme.colorScheme.onSurfaceVariant) }
                    BadgeChip(sizeText, MaterialTheme.colorScheme.onSurfaceVariant)
                    fitRisk?.let { risk ->
                        val (label, color) = when (risk) {
                            RamBudgetEstimator.Risk.SAFE -> "Great fit" to ObsidianAmber.success
                            RamBudgetEstimator.Risk.TIGHT -> "Tight RAM" to MaterialTheme.colorScheme.primary
                            RamBudgetEstimator.Risk.DANGER -> "High risk" to MaterialTheme.colorScheme.error
                        }
                        BadgeChip(label, color)
                    }
                    BadgeChip(backend, MaterialTheme.colorScheme.primary)
                    sourceLabel?.let { BadgeChip(it, MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            TonalPillButton(
                text = if (active) "Active" else "Switch",
                primary = !active,
                enabled = enabled,
                onClick = onSwitch,
            )
        }
    }
}

/** Segmented Fast / Think toggle used in the chat input bar. */
@Composable
fun FastThinkPill(
    fastMode: Boolean,
    onFast: () -> Unit,
    onThink: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(Modifier.padding(3.dp)) {
            PillOption("Fast", fastMode, onFast)
            PillOption("Think", !fastMode, onThink)
        }
    }
}

@Composable
private fun PillOption(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(11.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            Color.Transparent
        },
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

private val quantSuffixRegex = Regex("(?i)[-_](I?Q[0-9][A-Z0-9_]*|TQ[12]_0|MXFP4|NVFP4|F16|BF16|F32)$")

internal fun modelQuantLabel(filename: String): String? {
    val stem = filename.removeSuffix(".gguf")
    return quantSuffixRegex.find(stem)?.groupValues?.getOrNull(1)?.uppercase()
}

internal fun modelTitle(filename: String): String {
    val stem = filename.removeSuffix(".gguf")
    val publisher = stem.substringBefore('_')
    val core = if ('_' in stem && stem.substringAfter('_').startsWith(publisher, true))
        stem.substringAfter('_') else stem
    val quant = quantSuffixRegex.find(core)
    val family = core.substring(0, quant?.range?.first ?: core.length).replace(Regex("[-_]"), " ")
    return family
}
