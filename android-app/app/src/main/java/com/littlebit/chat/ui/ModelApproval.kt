package com.littlebit.chat.ui

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.net.toUri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.littlebit.chat.data.GgufHeader
import com.littlebit.chat.data.ModelValidation
import com.littlebit.chat.util.catchingCancellation
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

@Composable
fun freeMemory(): Long {
    val context = LocalContext.current
    var available by remember { mutableLongStateOf(0L) }
    LaunchedEffect(context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        while (true) {
            available = ActivityManager.MemoryInfo().also(am::getMemoryInfo).availMem
            kotlinx.coroutines.delay(4000.milliseconds)
        }
    }
    return available
}

@Composable
fun FitLabel(label: String) {
    Text(label, style = MaterialTheme.typography.labelMedium,
        color = when (label) {
            "High OOM risk", "May OOM" -> MaterialTheme.colorScheme.error
            "Fits well", "Great fit" -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        })
}

@Composable
private fun Summary(h: GgufHeader, ctx: Int) {
    Text("${h.arch} · ${h.quant} · ${h.layers} layers · ${h.context} context")
    FitLabel(h.fit(ctx, freeMemory()))
}

/**
 * Reads at most [limit] bytes from a file or a SAF document.
 *
 * Only a prefix is read: GGUF metadata lives at the head of the file, and a
 * multi-gigabyte model must never be pulled into memory to check it.
 */
private fun readPrefix(context: Context, source: String, limit: Int): ByteArray? = runCatching {
    val stream = if (source.startsWith("content://")) {
        context.contentResolver.openInputStream(source.toUri())
    } else {
        FileInputStream(File(source))
    }
    stream?.use { input ->
        val buffer = ByteArray(limit)
        var read = 0
        while (read < limit) {
            val count = input.read(buffer, read, limit - read)
            if (count <= 0) break
            read += count
        }
        if (read == 0) null else buffer.copyOf(read)
    }
}.getOrNull()

@Composable
fun HeaderSummary(vm: ChatViewModel, source: String) {
    val context = LocalContext.current
    var header by remember(source) { mutableStateOf<GgufHeader?>(null) }
    // T44: structural GGUF check before the model is loaded. A truncated or
    // non-GGUF file used to surface only as a native load failure.
    var headerIssue by remember(source) { mutableStateOf<String?>(null) }
    LaunchedEffect(source) {
        headerIssue = catchingCancellation {
            withContext(Dispatchers.IO) {
                val bytes = readPrefix(context, source, ModelValidation.PREFIX_BYTES)
                if (bytes == null) {
                    null
                } else {
                    // T44: the real file length distinguishes a prefix window
                    // that ended early (-7, inconclusive) from a file that is
                    // genuinely truncated (-2, broken download).
                    val size = if (source.startsWith("content://")) {
                        context.contentResolver.openFileDescriptor(source.toUri(), "r")
                            ?.use { it.statSize } ?: -1L
                    } else {
                        File(source).length()
                    }
                    // A provider that cannot report a length is inconclusive
                    // unless the whole file fit in the prefix.
                    val fileSize = when {
                        size > 0L -> size
                        bytes.size < ModelValidation.PREFIX_BYTES -> bytes.size.toLong()
                        else -> -1L
                    }
                    if (fileSize <= 0L) {
                        null
                    } else {
                        val verdict = ModelValidation.inspect(
                            bytes,
                            fileSize,
                            ModelValidation.ROLE_TEXT,
                        )
                        if (verdict.ok) null else verdict.message
                    }
                }
            }
        }.getOrNull()
    }
    LaunchedEffect(source) {
        header = catchingCancellation {
            withContext(Dispatchers.IO) {
                if (source.startsWith("content://")) {
                    context.contentResolver.openFileDescriptor(source.toUri(), "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).use { fis -> GgufHeader.read(fis.channel) }
                    }
                } else {
                    vm.inspectFile(File(source))
                }
            }
        }.getOrNull()
    }
    header?.let { Summary(it, vm.settings.contextSize) }
    headerIssue?.let { issue ->
        Text(issue, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun ModelApproval(vm: ChatViewModel) {
    val item = vm.approval ?: return
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::pickModel) }
    AlertDialog(onDismissRequest = vm::declineModel, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(if (item.copy) "Make a private copy?" else "Load directly") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.name)
            Text(if (item.bytes >= 0) "%.3f GB (%,d bytes)".format(item.bytes / 1e9, item.bytes) else "Size unavailable from this provider")
            if (item.copy) Text("This provider cannot offer a seekable file. Copying uses additional device storage.")
            else Text("Direct · 0 B copied")
            item.header?.let { Summary(it, vm.settings.contextSize) }
        } },
        confirmButton = {
            TonalPillButton(
                text = if (item.copy) "Copy and load" else "Load",
                primary = true,
                onClick = vm::approveModel,
            )
        },
        dismissButton = {
            TonalPillButton(
                text = "Pick another",
                onClick = { vm.declineModel(); picker.launch(arrayOf("*/*")) },
            )
        })
}
