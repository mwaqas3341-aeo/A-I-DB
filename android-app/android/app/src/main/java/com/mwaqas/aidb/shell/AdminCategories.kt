package com.mwaqas.aidb.shell

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.AuthRepository
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class Category(val id: String, val name: String, val active: Boolean)

/** Admin only: add a private school category, or switch one on or off. No rename: schools refer to the name. */
@Composable
fun ManageCategoriesButton() {
    val app = LocalContext.current.applicationContext as Application
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<Category>?>(null) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun work(block: suspend (String) -> Unit) {
        scope.launch {
            busy = true
            message = ""
            try {
                block(AuthRepository.get(app).accessToken())
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = e.message ?: "Failed."
            }
            busy = false
        }
    }

    suspend fun load(token: String) {
        val r = AuthApi.get("private_school_categories?select=*&order=display_order.asc,name.asc&limit=500", token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        val a = JSONArray(r.body)
        rows = (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Category(o.optString("id"), o.optString("name"), o.optBoolean("active", true))
        }
    }

    TextButton(onClick = { rows = emptyList(); name = ""; work { load(it) } }, modifier = Modifier.padding(horizontal = 12.dp)) {
        Text("Manage School Categories")
    }
    val list = rows ?: return

    AlertDialog(
        onDismissRequest = { if (!busy) rows = null },
        title = { Text("Private School Categories") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
                TextButton(enabled = !busy && name.isNotBlank(), onClick = {
                    val n = name.trim()
                    work { token ->
                        load(token)
                        if (rows?.any { it.name.equals(n, ignoreCase = true) } == true) throw Exception("“$n” already exists.")
                        val body = JSONObject().put("name", n)
                        val r = AuthApi.post("private_school_categories", body.toString(), token)
                        if (r.code !in 200..299) throw Exception("Not saved (HTTP ${r.code}).")
                        name = ""
                        load(token)
                    }
                }) { Text("+ Add") }
                list.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.name, Modifier.weight(1f))
                        Switch(checked = c.active, enabled = !busy, onCheckedChange = { on ->
                            work { token ->
                                val r = AuthApi.patch("private_school_categories?id=eq.${c.id}", JSONObject().put("active", on).toString(), token)
                                if (r.code !in 200..299) throw Exception("Not saved (HTTP ${r.code}).")
                                load(token)
                                if (rows?.firstOrNull { it.id == c.id }?.active != on) throw Exception("Could not confirm the save.")
                            }
                        })
                    }
                }
                if (busy) Text("Please wait…")
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { rows = null }) { Text("Close") } }
    )
}
