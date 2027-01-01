package com.example.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.model.DocumentAttachmentEntity
import java.io.File

/** A file attached to a document, in the full-screen viewer, with a button to remove it. */
@Composable
fun DocumentAttachmentViewerDialog(
    attachment: DocumentAttachmentEntity,
    file: File,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) = HubFileViewerDialog(attachment.displayName, file, onDismiss = onDismiss, footer = {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val kb = (attachment.sizeBytes / 1024L).coerceAtLeast(1L)
        Text("Stored offline in private vault · $kb KB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        TextButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Remove")
        }
    }
})
