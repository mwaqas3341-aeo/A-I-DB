package com.mwaqas.aidb.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import kotlinx.coroutines.launch

/** First editing step for public schools: address and coordinates only. Sends only changed, non-blank values. */
@Composable
fun EditLocationButton(fields: List<Pair<String, String>>, save: suspend (Map<String, String>) -> Unit) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val old = listOf("Physical Address", "Latitude", "Longitude").map { l -> fields.firstOrNull { it.first == l }?.second ?: "" }
    val cols = listOf("physical_address", "latitude", "longitude")
    val labels = listOf("Physical Address of School", "Latitude", "Longitude")
    var now by remember { mutableStateOf(old) }

    OutlinedButton(onClick = { now = old; message = ""; open = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Edit address / location")
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text("Edit School") },
        text = {
            Column {
                labels.forEachIndexed { i, label ->
                    OutlinedTextField(value = now[i], label = { Text(label) },
                        onValueChange = { v -> now = now.toMutableList().also { it[i] = v } })
                }
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("Cancel") } },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val changes = LinkedHashMap<String, String>()
                for (i in cols.indices) {
                    val v = now[i].trim()
                    if (v.isNotEmpty() && v != old[i]) changes[cols[i]] = v
                }
                val lat = changes["latitude"]
                val lng = changes["longitude"]
                when {
                    changes.isEmpty() -> message = "Nothing changed."
                    lat != null && lat.toDoubleOrNull()?.let { it in -90.0..90.0 } != true -> message = "Latitude must be a number."
                    lng != null && lng.toDoubleOrNull()?.let { it in -180.0..180.0 } != true -> message = "Longitude must be a number."
                    else -> scope.launch {
                        busy = true
                        try {
                            save(changes)
                            open = false
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            message = e.message ?: "Save failed."
                        }
                        busy = false
                    }
                }
            }) { Text(if (busy) "Saving…" else "Save Record") }
        }
    )
}
