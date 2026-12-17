package com.littlebit.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.littlebit.chat.pocket.POCKET_MAX_WORKER_BUDGET
import com.littlebit.chat.pocket.POCKET_MAX_WORKER_THREADS
import com.littlebit.chat.pocket.POCKET_MIN_WORKER_BUDGET
import com.littlebit.chat.pocket.POCKET_MIN_WORKER_THREADS
import com.littlebit.chat.pocket.PocketBudgetVerdict
import com.littlebit.chat.pocket.PocketModelFile
import com.littlebit.chat.pocket.PocketPhase
import com.littlebit.chat.pocket.PocketRole
import com.littlebit.chat.pocket.PocketSnapshot
import com.littlebit.chat.pocket.PocketWorker
import com.littlebit.chat.pocket.pocketBytes
import com.littlebit.chat.ui.v4.V4Button
import com.littlebit.chat.ui.v4.V4ButtonVariant
import com.littlebit.chat.ui.v4.V4Chip
import com.littlebit.chat.ui.v4.V4Divider
import com.littlebit.chat.ui.v4.V4SettingGroup
import com.littlebit.chat.ui.v4.V4SettingRow
import com.littlebit.chat.ui.v4.V4SliderRow
import com.littlebit.chat.ui.v4.V4Toggle

private const val GIB = 1024f * 1024f * 1024f

/**
 * Settings → Pocket Station.
 *
 * Lives in `src/main` but is only ever shown when [ChatViewModel.pocketSupported]
 * is true; the Offline edition has no Pocket Station client, no SDK manifest
 * and therefore no entry point to this page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PocketStationSettings(vm: ChatViewModel) {
    val pocket = vm.pocket
    // Model Hub may have imported a GGUF since the SDK was created.
    LaunchedEffect(Unit) { vm.refreshPocketModels() }
    SettingPanel("Pocket Station") {
        V4SettingRow(
            title = "Enable Pocket Station",
            detail = if (pocket.enabled) {
                "On. Sockets exist only while the worker runs or a model is loaded."
            } else {
                "Off by default. Disabled, it opens no socket, starts no worker thread and loads no native code."
            },
            control = {
                V4Toggle(
                    checked = pocket.enabled,
                    onCheckedChange = vm::setPocketEnabled,
                    enabled = !pocket.busy,
                    semanticsLabel = "Enable Pocket Station",
                )
            },
        )
        Text(
            pocket.status,
            style = MaterialTheme.typography.titleSmall,
            color = if (pocket.lastError != null && pocket.phase == PocketPhase.FAILED) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            V4Chip(
                text = "Main Phone",
                selected = pocket.role == PocketRole.MAIN,
                onClick = { vm.setPocketRole(PocketRole.MAIN) },
                enabled = !pocket.busy,
            )
            V4Chip(
                text = "Worker Phone",
                selected = pocket.role == PocketRole.WORKER,
                onClick = { vm.setPocketRole(PocketRole.WORKER) },
                enabled = !pocket.busy,
            )
        }
        Text(
            if (pocket.role == PocketRole.MAIN) {
                "Main Phone keeps the chat, pairs workers on local Wi-Fi, streams weights to them and shows the reply."
            } else {
                "Worker Phone holds the layers this phone's memory budget allows and answers the paired Main Phone only."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        pocket.notice?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    if (pocket.enabled) {
        if (pocket.role == PocketRole.WORKER) {
            WorkerPanel(vm, pocket)
        } else {
            MainPanel(vm, pocket)
        }

        SettingPanel("Worker memory & CPU") {
            Text(
                "The budget is an explicit per-worker model memory allowance. Pocket Station never infers it from installed RAM; a plan that does not fit is refused before any weight moves, and the worker will not start while the budget is larger than the free memory the SDK reports.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            var budget by remember(pocket.workerBudgetBytes) {
                mutableFloatStateOf(pocket.workerBudgetBytes.toFloat() / GIB)
            }
            V4SliderRow(
                label = "Worker model budget",
                value = budget,
                display = pocketBytes((budget * GIB).toLong()),
                valueRange = (POCKET_MIN_WORKER_BUDGET / GIB.toDouble()).toFloat()..
                    (POCKET_MAX_WORKER_BUDGET / GIB.toDouble()).toFloat(),
                steps = 29,
                detail = "Coarse, operator-declared capacity. " +
                    "${pocketBytes(POCKET_MIN_WORKER_BUDGET)}–${pocketBytes(POCKET_MAX_WORKER_BUDGET)}.",
                onValueChange = { budget = it },
                onValueChangeFinished = { vm.setPocketWorkerBudget((budget * GIB).toLong()) },
            )
            var threads by remember(pocket.workerThreads) {
                mutableFloatStateOf(pocket.workerThreads.toFloat())
            }
            V4SliderRow(
                label = "Worker CPU threads",
                value = threads,
                display = "${threads.toInt()}",
                valueRange = POCKET_MIN_WORKER_THREADS.toFloat()..POCKET_MAX_WORKER_THREADS.toFloat(),
                steps = 6,
                onValueChange = { threads = it },
                onValueChangeFinished = { vm.setPocketWorkerThreads(threads.toInt()) },
            )
            Text(
                "Changes apply the next time the worker starts or a model loads.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            V4Divider()
            // Real numbers from the SDK's 250 ms diagnostics poll. They are
            // rendered by PocketMemoryReport.describe(), which stamps an age on
            // anything older than 5 s, so a stale reading can never read as live.
            Text(
                "Worker cache: ${pocket.memory.cache}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Free memory the SDK reports: ${pocket.memory.free}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Active worker generation: ${pocket.memory.active}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                pocket.memory.verdictLine,
                style = MaterialTheme.typography.bodySmall,
                color = if (pocket.memory.verdict == PocketBudgetVerdict.EXCEEDS) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun WorkerPanel(vm: ChatViewModel, pocket: PocketSnapshot) {
    SettingPanel("Serve this phone") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            V4Button(
                text = if (pocket.workerServing) "Stop worker" else "Start worker",
                onClick = { if (pocket.workerServing) vm.stopPocketWorker() else vm.startPocketWorker() },
                enabled = !pocket.busy,
                variant = if (pocket.workerServing) V4ButtonVariant.OUTLINE else V4ButtonVariant.PRIMARY,
                compact = true,
            )
            V4Button(
                text = "Allow pairing",
                onClick = vm::allowPocketPairing,
                enabled = pocket.workerServing && !pocket.pairingWindowOpen,
                variant = V4ButtonVariant.OUTLINE,
                compact = true,
            )
        }
        pocket.workerEndpoint?.let { endpoint ->
            Text(
                "Listening on $endpoint — authenticated and encrypted; the raw llama.cpp RPC port never leaves loopback.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (pocket.pairingWindowOpen) {
            Text(
                "Pairing is open for two minutes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val code = pocket.pairingCode
        if (code != null) {
            PairingCodeCard(
                code = code,
                explanation = "Read this code aloud. It must match the code shown on the Main Phone before either side confirms.",
                onAccept = { vm.confirmPocketWorkerPairing(true) },
                onReject = { vm.confirmPocketWorkerPairing(false) },
            )
        }
        if (pocket.connectedWorkers > 0) {
            Text(
                "Main Phone sessions connected: ${pocket.connectedWorkers}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun MainPanel(vm: ChatViewModel, pocket: PocketSnapshot) {
    SettingPanel("Workers on this Wi-Fi") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            V4Button(
                text = if (pocket.busy) "Scanning…" else "Scan for workers",
                onClick = vm::discoverPocketWorkers,
                enabled = !pocket.busy,
                compact = true,
            )
        }
        if (pocket.discovered.isEmpty()) {
            Text(
                "No workers listed yet. Start the worker on the other phone, allow pairing, then scan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        pocket.discovered.forEachIndexed { index, worker ->
            if (index > 0) V4Divider()
            WorkerRow(
                worker = worker,
                paired = pocket.paired.any { it.id == worker.id },
                onPair = { vm.pairPocketWorker(worker.id) },
            )
        }
        val code = pocket.pairingCode
        if (code != null) {
            PairingCodeCard(
                code = code,
                explanation = "Compare this with the Worker Phone. Confirm only when both screens show the same code — that proves no one is in the middle.",
                onAccept = { vm.confirmPocketPairing(true) },
                onReject = { vm.confirmPocketPairing(false) },
            )
        }
        if (pocket.paired.isNotEmpty()) {
            Text(
                "Paired workers",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            pocket.paired.forEach { worker ->
                WorkerRow(worker = worker, paired = true, onPair = null, onForget = { vm.forgetPocketWorker(worker.id) })
            }
        }
    }

    SettingPanel("Distributed model") {
        if (pocket.models.isEmpty()) {
            Text(
                "No app-stored GGUF yet. Import one in Model Hub first — Pocket Station distributes an imported model, it never downloads weights.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            V4Button(text = "Refresh list", onClick = vm::refreshPocketModels, compact = true)
        } else {
            pocket.models.take(MAX_MODEL_ROWS).forEachIndexed { index, model ->
                if (index > 0) V4Divider()
                ModelRow(
                    model = model,
                    selected = model.path == pocket.selectedModelPath,
                    onSelect = { vm.selectPocketModel(model.path) },
                    enabled = !pocket.busy,
                )
            }
            if (pocket.models.size > MAX_MODEL_ROWS) {
                Text(
                    "${pocket.models.size - MAX_MODEL_ROWS} more model(s) are available in Model Hub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            var context by remember(pocket.contextSize) { mutableFloatStateOf(pocket.contextSize.toFloat()) }
            V4SliderRow(
                label = "Context",
                value = context,
                display = "${context.toInt()} tokens",
                valueRange = 512f..8192f,
                steps = 14,
                enabled = !pocket.modelLoaded,
                onValueChange = { context = it },
                onValueChangeFinished = { vm.setPocketContextSize(context.toInt()) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V4Button(
                    text = if (pocket.modelLoaded) "Reload model" else "Load distributed model",
                    onClick = vm::loadPocketModel,
                    enabled = !pocket.busy && pocket.paired.isNotEmpty() && pocket.selectedModelPath != null,
                    compact = true,
                )
                if (pocket.modelLoaded) {
                    V4Button(
                        text = "Unload",
                        onClick = vm::unloadPocketModel,
                        enabled = !pocket.busy,
                        variant = V4ButtonVariant.ERROR,
                        compact = true,
                    )
                }
            }
        }
        pocket.modelName?.let { name ->
            Text(
                "$name · ${pocketBytes(pocket.modelBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (pocket.placement.isNotEmpty()) {
            Text(
                "Effective placement (read back from the loader, not the plan):",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            pocket.placement.forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        pocket.workerLatencyMs?.let { latency ->
            Text(
                "Last worker probe: ${latency} ms round trip on the encrypted relay.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (pocket.chatReady) {
            Text(
                "Chat now streams from the paired workers. Stop in the chat cancels the native request.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun WorkerRow(
    worker: PocketWorker,
    paired: Boolean,
    onPair: (() -> Unit)?,
    onForget: (() -> Unit)? = null,
) {
    V4SettingRow(
        title = worker.name.ifBlank { worker.id.take(8) },
        detail = "${worker.host}:${worker.port}" + if (paired) " · paired" else "",
        control = {
            when {
                paired && onForget != null -> V4Button(
                    text = "Remove",
                    onClick = onForget,
                    variant = V4ButtonVariant.OUTLINE,
                    compact = true,
                )
                !paired && onPair != null -> V4Button(
                    text = "Pair",
                    onClick = onPair,
                    compact = true,
                )
                else -> Text(
                    "Paired",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
    )
}

@Composable
private fun ModelRow(
    model: PocketModelFile,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    V4SettingRow(
        title = model.name,
        detail = pocketBytes(model.bytes),
        onClick = if (enabled) onSelect else null,
        control = {
            Text(
                if (selected) "Selected" else "Select",
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
private fun PairingCodeCard(
    code: String,
    explanation: String,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    V4SettingGroup(title = "Secure pairing") {
        Text(
            code.chunked(3).joinToString(" "),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        Text(
            explanation,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            V4Button(text = "Codes match", onClick = onAccept, compact = true)
            V4Button(
                text = "Reject",
                onClick = onReject,
                variant = V4ButtonVariant.ERROR,
                compact = true,
            )
        }
    }
}

private const val MAX_MODEL_ROWS = 6
