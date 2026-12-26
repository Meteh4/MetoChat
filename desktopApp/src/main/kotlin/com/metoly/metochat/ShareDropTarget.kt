package com.metoly.metochat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.FrameWindowScope
import com.metoly.metochat.core.model.media.LocalFile
import kotlinx.serialization.json.Json
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import javax.swing.SwingUtilities
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Desktop accepts OS files or dragged text/links anywhere in the window. */
@Composable
internal fun FrameWindowScope.rememberShareDropTarget(): Boolean {
    var hovering by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(window) {
        val previous = window.contentPane.dropTarget
        val target = DropTarget(window.contentPane, DnDConstants.ACTION_COPY, object : DropTargetAdapter() {
            override fun dragEnter(event: java.awt.dnd.DropTargetDragEvent) {
                val acceptable = event.isDataFlavorSupported(DataFlavor.javaFileListFlavor) ||
                    event.isDataFlavorSupported(DataFlavor.stringFlavor)
                if (acceptable) SwingUtilities.invokeLater { hovering = true } else event.rejectDrag()
            }

            override fun dragExit(event: java.awt.dnd.DropTargetEvent) {
                SwingUtilities.invokeLater { hovering = false }
            }

            override fun drop(event: DropTargetDropEvent) {
                SwingUtilities.invokeLater { hovering = false }
                val transferable = event.transferable
                if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) &&
                    !transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                    event.rejectDrop()
                    return
                }
                event.acceptDrop(DnDConstants.ACTION_COPY)
                val files = runCatching {
                    if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)
                            .orEmpty().filterIsInstance<File>()
                    } else emptyList()
                }.getOrDefault(emptyList())
                val draggedText = runCatching {
                    if (transferable.isDataFlavorSupported(DataFlavor.stringFlavor))
                        transferable.getTransferData(DataFlavor.stringFlavor) as? String ?: "" else ""
                }.getOrDefault("")
                // AWT must release the transferable now; actual copying completes asynchronously.
                val text = draggedText.takeUnless { candidate -> files.any { candidate.contains(it.absolutePath) } }.orEmpty()
                event.dropComplete(true)
                scope.launch {
                    val staged = withContext(Dispatchers.IO) {
                        files.take(10).filter { it.isFile && it.length() in 1L..(50L * 1024 * 1024) }.mapNotNull { source ->
                            runCatching {
                                val dir = File(System.getProperty("java.io.tmpdir"), "metochat-incoming/${UUID.randomUUID()}")
                                dir.mkdirs()
                                val copy = File(dir, source.name)
                                try {
                                    source.inputStream().use { input ->
                                        copy.outputStream().use { output ->
                                            val buffer = ByteArray(8192)
                                            var size = 0L
                                            while (true) {
                                                val read = input.read(buffer)
                                                if (read < 0) break
                                                size += read
                                                if (size > 50L * 1024 * 1024) error("File exceeds sharing limit")
                                                output.write(buffer, 0, read)
                                            }
                                        }
                                    }
                                    LocalFile(copy.absolutePath, source.name, copy.length(), Files.probeContentType(copy.toPath()))
                                } catch (error: Exception) {
                                    copy.delete()
                                    dir.delete()
                                    throw error
                                }
                            }.getOrNull()
                        }
                    }
                    val rejected = (files.size - staged.size).coerceAtLeast(0)
                    if (text.isNotBlank() || staged.isNotEmpty() || rejected > 0) {
                        val id = UUID.randomUUID().toString()
                        val receiptDir = File(System.getProperty("java.io.tmpdir"), "metochat-incoming").apply { mkdirs() }
                        val receipt = File(receiptDir, "pending-$id.json")
                        val payload = IncomingShare(text, staged.map(::IncomingFile), rejected, id)
                        withContext(Dispatchers.IO) {
                            val temporary = File(receiptDir, "pending-$id.tmp")
                            try {
                                temporary.writeText(Json.encodeToString(payload))
                                try {
                                    Files.move(temporary.toPath(), receipt.toPath(), StandardCopyOption.ATOMIC_MOVE)
                                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                                    Files.move(temporary.toPath(), receipt.toPath(), StandardCopyOption.REPLACE_EXISTING)
                                }
                            } finally { temporary.delete() }
                        }
                        submitIncomingShare(text, staged, rejected, id)
                    }
                }
            }
        }, true)
        onDispose { window.contentPane.dropTarget = previous; target.isActive = false }
    }
    return hovering
}
