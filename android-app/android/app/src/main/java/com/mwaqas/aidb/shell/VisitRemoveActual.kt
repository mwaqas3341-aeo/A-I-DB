package com.mwaqas.aidb.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Remove one actual-visit entry, with a confirmation, as on the web. Rows are (id, label). */
@Composable
fun RemoveActualButton(load: suspend () -> List<Pair<String, String>>, remove: suspend (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = ""
            try {
                block()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = e.message ?: "Failed."
            }
            busy = false
        }
    }

    OutlinedButton(onClick = { picked = null; rows = emptyList(); run { rows = load() } }, modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("Remove an actual entry")
    }
    val list = rows ?: return
    val one = picked
    AlertDialog(
        onDismissRequest = { if (!busy) rows = null },
        title = { Text(if (one == null) "Actual entries" else "Remove this entry?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (one != null) Text(one.second)
                else list.forEach { row ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(row.second, Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = { picked = row }) { Text("Remove") }
                    }
                }
                if (busy) Text("Please wait…")
                else if (one == null && list.isEmpty() && message.isEmpty()) Text("No entries.")
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { if (one != null) picked = null else rows = null }) { Text(if (one != null) "Back" else "Close") } },
        confirmButton = {
            if (one != null) TextButton(enabled = !busy, onClick = { run { remove(one.first); picked = null; rows = null } }) { Text("Remove") }
        }
    )
}
