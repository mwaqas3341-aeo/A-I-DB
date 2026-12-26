package com.mwaqas.aidb.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Enter Actual Visits: school visit by EMIS, On Leave, Other Duty. The database checks jurisdiction and duplicates. */
@Composable
fun AddActualButton(save: suspend (Int, String, String, String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("school") }
    var emis by remember { mutableStateOf("") }
    var visit by remember { mutableStateOf("") }
    var comment by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    OutlinedButton(onClick = { day = ""; emis = ""; visit = ""; comment = ""; message = ""; open = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Enter Actual Visits")
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text("Enter Actual Visits") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                listOf("school" to "School visit", "leave" to "On Leave", "other_duty" to "Other Duty").forEach { (k, v) ->
                    FilterChip(selected = type == k, onClick = { type = k }, label = { Text(v) })
                }
                OutlinedTextField(value = day, onValueChange = { day = it.filter(Char::isDigit).take(2) },
                    label = { Text("Day of month") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (type == "other_duty") {
                    OutlinedTextField(value = emis, onValueChange = { emis = it.filter(Char::isDigit) },
                        label = { Text("EMIS code (optional)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (type == "school") {
                    OutlinedTextField(value = emis, onValueChange = { emis = it.filter(Char::isDigit) },
                        label = { Text("EMIS code of the school") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    listOf("monitoring_assessment" to "Online Monitoring / Assessment", "follow_up" to "Follow Up").forEach { (k, v) ->
                        FilterChip(selected = visit == k, onClick = { visit = k }, label = { Text(v) })
                    }
                }
                OutlinedTextField(value = comment, onValueChange = { comment = it.take(500) },
                    label = { Text(if (type == "other_duty") "What was the duty? (required)" else "Details / comment (optional)") })
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("Cancel") } },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val d = day.toIntOrNull()
                when {
                    d == null -> message = "Select a date."
                    type == "other_duty" && comment.isBlank() -> message = "Write a comment describing the other duty."
                    type == "school" && emis.isEmpty() -> message = "Enter the EMIS code."
                    type == "school" && visit.isEmpty() -> message = "Select the visit type."
                    else -> scope.launch {
                        busy = true
                        try {
                            save(d, type, comment.trim(), if (type == "leave") "" else emis, if (type == "school") visit else "")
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
