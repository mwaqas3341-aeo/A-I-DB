package com.mwaqas.aidb.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Add or remove school visits on an existing tentative plan. Rows are (id, label). The database checks each visit. */
@Composable
fun EditPlanButton(load: suspend () -> List<Pair<String, String>>, add: suspend (Int, Int, String) -> Unit, remove: suspend (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) }
    var day by remember { mutableStateOf("") }
    var slot by remember { mutableStateOf(1) }
    var emis by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun work(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = ""
            try {
                block()
                rows = load()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = e.message ?: "Failed."
            }
            busy = false
        }
    }

    OutlinedButton(onClick = { rows = emptyList(); picked = null; day = ""; emis = ""; work { } }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Edit Tentative Plan")
    }
    val list = rows ?: return
    val one = picked

    AlertDialog(
        onDismissRequest = { if (!busy) rows = null },
        title = { Text(if (one == null) "Edit Tentative Plan" else "Remove this visit?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (one != null) Text(one.second)
                else {
                    OutlinedTextField(value = day, onValueChange = { day = it.filter(Char::isDigit).take(2) },
                        label = { Text("Day of month") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = slot == 1, onClick = { slot = 1 }, label = { Text("Morning") })
                        FilterChip(selected = slot == 2, onClick = { slot = 2 }, label = { Text("Mid-Day") })
                    }
                    OutlinedTextField(value = emis, onValueChange = { emis = it.filter(Char::isDigit) },
                        label = { Text("EMIS code") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    TextButton(enabled = !busy && day.isNotEmpty() && emis.isNotEmpty(), onClick = {
                        work { add(day.toInt(), slot, emis); emis = "" }
                    }) { Text("+ Add visit") }
                }
                if (busy) Text("Please wait…")
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
                if (one == null) list.forEach { row ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(row.second, Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = { picked = row }) { Text("Remove") }
                    }
                }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { if (one != null) picked = null else rows = null }) { Text(if (one != null) "Back" else "Close") } },
        confirmButton = {
            if (one != null) TextButton(enabled = !busy, onClick = { work { remove(one.first); picked = null } }) { Text("Remove") }
        }
    )
}
