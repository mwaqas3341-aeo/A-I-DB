package com.mwaqas.aidb.shell

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.AuthRepository
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** kind is "link" or "app": which pair of columns holds the name and URL. */
private data class LinkRow(val id: String, val kind: String, val name: String, val url: String)

private val TYPES = listOf(
    "Important Link" to "Important Link",
    "Official/Departmental" to "Official App",
    "By Team AEOs" to "App by Our Team AEOs",
)

/** Admin only. New entries are visible to everyone; editing keeps the existing visibility and category. */
@Composable
fun ManageLinksButton(tools: Boolean = false, onChanged: () -> Unit) {
    val table = if (tools) "tools" else "links_apps"
    val title = if (tools) "Portal Tools" else "Links and Apps"
    val app = LocalContext.current.applicationContext as Application
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<LinkRow>?>(null) }
    var edit by remember { mutableStateOf<LinkRow?>(null) }     // id "" means a new entry
    var remove by remember { mutableStateOf<LinkRow?>(null) }
    var type by remember { mutableStateOf(TYPES[0].first) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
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
        val r = AuthApi.get("$table?select=*&limit=1000", token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        val a = JSONArray(r.body)
        rows = (0 until a.length()).flatMap { i ->
            val o = a.getJSONObject(i)
            fun t(k: String) = if (o.isNull(k)) "" else o.optString(k)
            (if (tools) listOf("tool") else listOf("link", "app")).filter { t("${it}_name").isNotEmpty() }
                .map { LinkRow(t("id"), it, t("${it}_name"), t("${it}_url")) }
        }
    }

    TextButton(onClick = { rows = emptyList(); edit = null; remove = null; work { load(it) } }, modifier = Modifier.padding(horizontal = 12.dp)) {
        Text("Manage $title")
    }
    val list = rows ?: return
    val editing = edit
    val removing = remove

    AlertDialog(
        onDismissRequest = { if (!busy) rows = null },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (removing != null) {
                    Text("Delete “${removing.name}”?")
                } else if (editing != null) {
                    if (editing.id.isEmpty()) {
                        if (!tools) TYPES.forEach { (k, v) -> FilterChip(selected = type == k, onClick = { type = k }, label = { Text(v) }) }
                        Text("Visible to everyone. For limited visibility, add it on the web.")
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL") })
                } else {
                    TextButton(onClick = { name = ""; url = ""; message = ""; edit = LinkRow("", "", "", "") }) { Text("+ Add") }
                    list.forEach { row ->
                        Text(row.name)
                        Row {
                            TextButton(onClick = { name = row.name; url = row.url; message = ""; edit = row }) { Text("Edit") }
                            TextButton(onClick = { remove = row }) { Text("Delete") }
                        }
                    }
                }
                if (busy) Text("Please wait…")
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { if (editing != null || removing != null) { edit = null; remove = null } else rows = null }) {
                Text(if (editing != null || removing != null) "Back" else "Close")
            }
        },
        confirmButton = {
            if (removing != null) TextButton(enabled = !busy, onClick = {
                work { token ->
                    val where = "$table?id=eq.${removing.id}"
                    val r = AuthApi.delete(where, token)
                    val check = AuthApi.get("$where&select=id", token)
                    if (r.code !in 200..299 || check.code !in 200..299 || JSONArray(check.body).length() > 0) throw Exception("Not deleted.")
                    remove = null
                    load(token)
                    onChanged()
                }
            }) { Text("Delete") }
            else if (editing != null) TextButton(enabled = !busy, onClick = {
                val n = name.trim()
                val u = url.trim()
                if (n.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) {
                    message = "Enter a name and a URL starting with http:// or https://"
                } else work { token ->
                    val link = if (editing.id.isEmpty()) type == "Important Link" else editing.kind == "link"
                    val prefix = if (tools) "tool" else if (link) "link" else "app"
                    val body = JSONObject().put("${prefix}_name", n).put("${prefix}_url", u)
                    val r = if (editing.id.isEmpty()) {
                        if (!tools) body.put(if (link) "link_category" else "app_category", type)
                        body.put("visibility_scope_type", "All")
                        AuthApi.post(table, body.toString(), token)
                    } else AuthApi.patch("$table?id=eq.${editing.id}", body.toString(), token)
                    if (r.code !in 200..299) throw Exception("Not saved (HTTP ${r.code}).")
                    load(token)
                    if (rows?.none { it.name == n && it.url == u } != false) throw Exception("Could not confirm the save.")
                    edit = null
                    onChanged()
                }
            }) { Text("Save") }
        }
    )
}
