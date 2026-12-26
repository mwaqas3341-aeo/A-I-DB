package com.mwaqas.aidb.shell

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.AuthRepository
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class Card1(val id: String, val title: String, val description: String, val order: String, val active: Boolean)

/** Admin only: edit a dashboard card's title, description, order and visibility. Other settings are untouched. */
@Composable
fun ManageCardsButton(onChanged: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val scope = rememberCoroutineScope()
    var cards by remember { mutableStateOf<List<Card1>?>(null) }
    var edit by remember { mutableStateOf<Card1?>(null) }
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
        val r = AuthApi.get("kpi_cards?select=*&order=display_order.asc&limit=500", token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        val a = JSONArray(r.body)
        cards = (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            fun t(k: String) = if (o.isNull(k)) "" else o.optString(k)
            Card1(t("id"), t("card_title"), t("card_description"), t("display_order"), o.optBoolean("active", true))
        }
    }

    TextButton(onClick = { cards = emptyList(); edit = null; work { load(it) } }, modifier = Modifier.padding(horizontal = 12.dp)) {
        Text("Manage Dashboard Cards")
    }
    val list = cards ?: return
    val card = edit

    AlertDialog(
        onDismissRequest = { if (!busy) cards = null },
        title = { Text("Dashboard Cards") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (card == null) {
                    list.forEach { c ->
                        TextButton(onClick = { message = ""; edit = c }) {
                            Text(c.order + ". " + c.title + if (c.active) "" else " (hidden)")
                        }
                    }
                } else {
                    OutlinedTextField(value = card.title, onValueChange = { edit = card.copy(title = it) }, label = { Text("Card Title") })
                    OutlinedTextField(value = card.description, onValueChange = { edit = card.copy(description = it) }, label = { Text("Card Description") })
                    OutlinedTextField(value = card.order, onValueChange = { edit = card.copy(order = it.filter(Char::isDigit).take(4)) },
                        label = { Text("Display Order") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = card.active, onCheckedChange = { edit = card.copy(active = it) })
                        Text("Active")
                    }
                }
                if (busy) Text("Please wait…")
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { if (card != null) edit = null else cards = null }) { Text(if (card != null) "Back" else "Close") }
        },
        confirmButton = {
            if (card != null) TextButton(enabled = !busy, onClick = {
                val order = card.order.toIntOrNull()
                if (card.title.isBlank() || order == null) message = "Enter a title and a display order."
                else work { token ->
                    val body = JSONObject().put("card_title", card.title.trim()).put("card_description", card.description.trim())
                        .put("display_order", order).put("active", card.active)
                    val r = AuthApi.patch("kpi_cards?id=eq.${card.id}", body.toString(), token)
                    if (r.code !in 200..299) throw Exception("Not saved (HTTP ${r.code}).")
                    load(token)
                    val now = cards?.firstOrNull { it.id == card.id }
                    if (now == null || now.title != card.title.trim() || now.active != card.active) throw Exception("Could not confirm the save.")
                    edit = null
                    onChanged()
                }
            }) { Text("Save") }
        }
    )
}
