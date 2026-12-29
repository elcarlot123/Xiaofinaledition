package com.multiai.feature.chat.attachments

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ChatAttachmentControls(enabled: Boolean, clearSignal: Int, onAttachmentsChanged: (List<ChatAttachment>) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val attachments = remember { mutableStateListOf<ChatAttachment>() }
    val showMenu = remember { mutableStateOf(false) }
    LaunchedEffect(clearSignal) { attachments.clear() }

    fun addUri(uri: android.net.Uri) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val item = ChatAttachmentReader.fromUri(context, uri)
                withContext(Dispatchers.Main) {
                    if (attachments.size >= 4) onError("Maksimal 4 lampiran.")
                    else { attachments.add(item); onAttachmentsChanged(attachments.toList()) }
                }
            } catch (error: Throwable) {
                withContext(Dispatchers.Main) { onError(error.message ?: "Lampiran gagal dibaca.") }
            }
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> uris.forEach(::addUri) }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::addUri) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) try {
            if (attachments.size >= 4) onError("Maksimal 4 lampiran.")
            else { attachments.add(ChatAttachmentReader.fromCameraBitmap(bitmap)); onAttachmentsChanged(attachments.toList()) }
        } catch (error: Throwable) { onError(error.message ?: "Foto gagal diproses.") }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (attachments.isNotEmpty()) LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(attachments, key = { it.id }) { item ->
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.size(width = 160.dp, height = 64.dp)) {
                        if (item.previewUri != null) AsyncImage(model = item.previewUri, contentDescription = item.name, modifier = Modifier.size(48.dp))
                        else Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(28.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                            Text(item.mimeType, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        IconButton(onClick = { attachments.remove(item); onAttachmentsChanged(attachments.toList()) }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Hapus lampiran")
                        }
                    }
                }
            }
        }
        IconButton(
            onClick = { showMenu.value = true },
            enabled = enabled,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Tambah lampiran")
        }
    }

    if (showMenu.value) AlertDialog(
        onDismissRequest = { showMenu.value = false },
        title = { Text("Tambah lampiran") },
        text = { Text("Pilih foto, kamera, atau dokumen.") },
        confirmButton = { Column {
            TextButton(onClick = { showMenu.value = false; gallery.launch("image/*") }) { Text("Galeri") }
            TextButton(onClick = { showMenu.value = false; camera.launch(null) }) { Text("Kamera") }
            TextButton(onClick = { showMenu.value = false; document.launch(arrayOf("text/plain", "text/csv", "application/json", "text/markdown", "application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "image/*")) }) { Text("Dokumen") }
        } },
        dismissButton = { TextButton(onClick = { showMenu.value = false }) { Text("Batal") } },
    )
}
