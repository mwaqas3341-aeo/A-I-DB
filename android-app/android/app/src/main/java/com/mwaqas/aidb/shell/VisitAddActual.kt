package com.mwaqas.aidb.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** First step of Enter Actual Visits: On Leave and Other Duty (without a school). */
@Composable
fun AddActualButton(save: suspend (Int, Boolean, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf("") }
    var leave by remember { mutableStateOf(true) }
    var comment by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    OutlinedButton(onClick = { day = ""; comment = ""; message = ""; open = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Enter Actual Visits: Leave / Other Duty")
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text("Enter Actual Visits") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = leave, onClick = { leave = true }, label = { Text("On Leave") })
                    FilterChip(selected = !leave, onClick = { leave = false }, label = { Text("Other Duty") })
                }
                OutlinedTextField(value = day, onValueChange = { day = it.filter(Char::isDigit).take(2) },
                    label = { Text("Day of month") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(value = comment, onValueChange = { comment = it.take(500) },
                    label = { Text(if (leave) "Details / comment (optional)" else "What was the duty? (required)") })
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("Cancel") } },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val d = day.toIntOrNull()
                when {
                    d == null -> message = "Select a date."
                    !leave && comment.isBlank() -> message = "Write a comment describing the other duty."
                    else -> scope.launch {
                        busy = true
                        try {
                            save(d, leave, comment.trim())
                            open = false
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            message = e.message ?: "Save failed."
                        }
                        busy = false
                    }
                }
            }) { Text(if (busy) "Saving…" else "Save") }
        }
    )
}
