package com.littlebit.chat.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.littlebit.chat.data.ChatExport
import com.littlebit.chat.data.ChatSession
import com.littlebit.chat.ui.theme.LocalHapticsEnabled
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/**
 * An image staged in the composer.
 *
 * [name] is the pending relative path under `filesDir/attachments/`; it is
 * moved into the chat folder only when the turn is accepted. [preview] is a
 * small downscaled bitmap for the composer chip, never the full attachment.
 */
data class PendingImage(val name: String, val preview: android.graphics.Bitmap)

data class Attachment(val name: String, val text: String, val truncated: Boolean) {
    val prompt get() = "Attached file: $name\n\n$text" + if (truncated) "\n[File truncated at 12 KiB]" else ""
}

fun readAttachment(context: Context, uri: Uri): Attachment {
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: error("Could not read the file name.")
    require(name.substringAfterLast('.').lowercase() in setOf("txt","md","json","csv","kt","py","cpp","log")) {
        "Choose a .txt, .md, .json, .csv, .kt, .py, .cpp or .log file."
    }
    val limit = 12 * 1024
    val bytes = ByteArray(limit + 1)
    var count = 0
    requireNotNull(resolver.openInputStream(uri)).use { stream ->
        while (count < bytes.size) {
            val n = stream.read(bytes, count, bytes.size - count)
            if (n <= 0) break
            count += n
        }
    }
    val chars = CharBuffer.allocate(limit)
    val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
    decoder.decode(ByteBuffer.wrap(bytes, 0, minOf(limit, count)), chars, count <= limit).throwIfError()
    chars.flip()
    return Attachment(name, chars.toString(), count > limit)
}

private fun java.nio.charset.CoderResult.throwIfError() { if (isError) throwException() }

@Composable
fun hapticAction(): () -> Unit {
    val feedback = LocalHapticFeedback.current
    val enabled = LocalHapticsEnabled.current
    return { if (enabled) feedback.performHapticFeedback(HapticFeedbackType.LongPress) }
}

private fun shareMarkdown(context: Context, vm: ChatViewModel, session: ChatSession) {
    val dir = File(context.cacheDir, "exports/${session.id}").apply { mkdirs() }
    val title = session.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").take(64).ifBlank { "Chat" }
    val file = File(dir, "$title.md")
    file.writeText(ChatExport.markdown(session.title, vm.fullMessages(session.id)))
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
    val intent = Intent(Intent.ACTION_SEND).setType("text/markdown")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri(file.name, uri)
    context.startActivity(Intent.createChooser(intent, "Export chat"))
}

@Composable
fun HistoryMenu(vm: ChatViewModel, session: ChatSession) {
    var open by remember(session.id) { mutableStateOf(false) }
    var action by remember(session.id) { mutableStateOf("") }
    var name by remember(session.id, open) { mutableStateOf(session.title) }
    val context = LocalContext.current
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = "Conversation actions")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (item in listOf(if (session.pinned) "Unpin" else "Pin", "Rename", "Export Markdown", "Delete")) {
                DropdownMenuItem(text = { Text(item) }, enabled = !vm.busy, onClick = {
                    open = false
                    when (item) {
                        "Pin", "Unpin" -> vm.pin(session.id)
                        "Export Markdown" -> runCatching { shareMarkdown(context, vm, session) }.onFailure {
                            android.widget.Toast.makeText(context, it.message, android.widget.Toast.LENGTH_LONG).show()
                        }
                        else -> action = item
                    }
                })
            }
        }
    }
    if (action.isNotEmpty()) AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(28.dp)),
        onDismissRequest = { action = "" },
        title = { Text(if (action == "Rename") "Rename chat" else "Delete this chat?") },
        text = { if (action == "Rename") OutlinedTextField(name, { name = it }, singleLine = true) else Text(session.title) },
        confirmButton = {
            TonalPillButton(
                text = action,
                primary = action == "Rename",
                destructive = action == "Delete",
                onClick = {
                    if (action == "Rename") vm.rename(session.id, name) else vm.deleteChat(session.id)
                    action = ""
                },
            )
        },
        dismissButton = { TonalPillButton(text = "Cancel", onClick = { action = "" }) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActions(
    vm: ChatViewModel,
    index: Int,
    initialEdit: Boolean = false,
    close: () -> Unit,
) {
    val message = vm.currentMessages.getOrNull(index) ?: return
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val haptic = hapticAction()
    var editMode by remember(index, initialEdit) { mutableStateOf(if (initialEdit) "inline" else null) }
    var content by remember(message.id, message.activeVariant) { mutableStateOf(message.visibleContent) }
    val modelReady = vm.isLoaded || (vm.cloudMode && vm.cloudSupported)
    if (editMode != null) {
        val resend = editMode == "resend"
        val canConfirm = content.isNotBlank() && !vm.busy && (!resend || modelReady)
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            modifier = Modifier.border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(28.dp),
            ),
            onDismissRequest = close,
            title = { Text(if (resend) "Edit & resend" else "Edit message") },
            text = { OutlinedTextField(content, { content = it }, maxLines = 8) },
            confirmButton = {
                TonalPillButton(
                    text = if (resend) "Resend" else "Save",
                    primary = true,
                    enabled = canConfirm,
                    onClick = {
                        val accepted = if (resend) vm.resend(index, content) else vm.editMessage(index, content)
                        if (accepted) close()
                    },
                )
            },
            dismissButton = { TonalPillButton(text = "Cancel", onClick = close) },
        )
        return
    }
    ModalBottomSheet(
        onDismissRequest = close,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Message actions",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
            SheetActionRow(
                icon = Icons.Default.ContentCopy,
                title = "Copy full message",
                subtitle = "Copy visible reply text",
                onClick = { haptic(); clipboard.setText(AnnotatedString(message.visibleContent)); close() },
            )
            SheetActionRow(
                icon = Icons.Default.Add,
                title = "Fork chat from here",
                subtitle = "Branch a new conversation at this turn",
                enabled = !vm.busy,
                onClick = { close(); vm.fork(index) },
            )
            SheetActionRow(
                icon = Icons.Default.Edit,
                title = "Edit message",
                subtitle = "Update message text in place",
                enabled = !vm.busy,
                onClick = { editMode = "inline" },
            )
            if (message.role == "user") {
                SheetActionRow(
                    icon = Icons.Default.Refresh,
                    title = "Edit & resend",
                    subtitle = "Edit prompt and generate a new reply",
                    enabled = modelReady && !vm.busy,
                    onClick = { editMode = "resend" },
                )
            } else {
                if (index == vm.currentMessages.lastIndex) {
                    SheetActionRow(
                        icon = Icons.Default.Refresh,
                        title = "Regenerate",
                        subtitle = "Create another swipe variant",
                        enabled = modelReady && !vm.busy,
                        onClick = { close(); vm.regenerate(index) },
                    )
                    if (message.cutOff) {
                        SheetActionRow(
                            icon = Icons.Default.PlayArrow,
                            title = "Continue",
                            subtitle = "Resume generating from cut-off point",
                            enabled = vm.isLoaded && !vm.busy,
                            onClick = { close(); vm.continueReply(index) },
                        )
                    }
                }
                SheetActionRow(
                    icon = Icons.Default.Share,
                    title = "Share reply",
                    subtitle = "Send text to another app",
                    onClick = {
                        context.startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, message.visibleContent),
                                "Share reply",
                            ),
                        )
                        close()
                    },
                )
            }
            SheetActionRow(
                icon = Icons.Default.Delete,
                title = "Delete message",
                subtitle = "Remove this message from the thread",
                enabled = !vm.busy,
                onClick = { close(); vm.removeMessage(index) },
            )
        }
    }
}
