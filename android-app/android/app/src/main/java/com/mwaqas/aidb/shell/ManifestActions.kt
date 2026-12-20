package com.mwaqas.aidb.shell

import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.Backend
import com.mwaqas.aidb.shell.auth.Http
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.ActionTemplate
import com.mwaqas.aidb.shell.data.HrApi
import com.mwaqas.aidb.shell.data.HrResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ─────────────────────────────────────────────────────────────────────────────────────────────
//  Actions manifest (app-update/actions.json): lets a new option added on the web appear in the app
//  without a new build. kind "web" = shown as "Open on web"; kind "form" = described there and run here;
//  kind "native" = coded in the app (NativeActions.IDS). See android-app/ACTIONS_MANIFEST.md.
// ─────────────────────────────────────────────────────────────────────────────────────────────

class ActionField(
    val key: String, val label: String, val type: String, val required: Boolean,
    val placeholder: String, val hint: String, val default: String, val options: List<String>,
)

class ActionConfirm(val title: String, val text: String, val yes: String)
class ActionCall(val type: String, val name: String, val payload: JSONObject, val emptyAsNull: Boolean)

class ManifestAction(
    val id: String, val label: String, val placement: String, val sheets: List<String>, val kind: String, val enabled: Boolean, val danger: Boolean,
    val roles: List<String>, val webRoute: String?, val title: String, val fields: List<ActionField>, val confirm: ActionConfirm?,
    val call: ActionCall?, val success: String,
)

class ManifestModule(val webRoute: String, val actions: List<ManifestAction>)

object ActionManifestParser {
    private fun strings(a: JSONArray?): List<String> {
        val out = ArrayList<String>()
        if (a != null) for (i in 0 until a.length()) out.add(a.optString(i))
        return out
    }

    private fun parseAction(o: JSONObject): ManifestAction? {
        val id = o.optString("id")
        val label = o.optString("label")
        val kind = o.optString("kind")
        val placement = o.optString("placement")
        if (id.isEmpty() || label.isEmpty()) return null
        if (kind != "native" && kind != "web" && kind != "form") return null
        if (placement != "toolbar" && placement != "row") return null
        var title = label
        var fields: List<ActionField> = emptyList()
        var confirm: ActionConfirm? = null
        var call: ActionCall? = null
        var success = ""
        val f = o.optJSONObject("form")
        if (f != null) {
            title = f.optString("title", label)
            val fa = f.optJSONArray("fields")
            val list = ArrayList<ActionField>()
            if (fa != null) {
                for (i in 0 until fa.length()) {
                    val x = fa.getJSONObject(i)
                    list.add(
                        ActionField(
                            x.optString("key"), x.optString("label"), x.optString("type", "text"), x.optBoolean("required", false),
                            x.optString("placeholder"), x.optString("hint"), x.optString("default"), strings(x.optJSONArray("options")),
                        ),
                    )
                }
            }
            fields = list
            val c = f.optJSONObject("confirm")
            if (c != null) confirm = ActionConfirm(c.optString("title", label), c.optString("text"), c.optString("yes", "Continue"))
            val k = f.optJSONObject("call")
            if (k != null) call = ActionCall(k.optString("type"), k.optString("name"), k.optJSONObject("payload") ?: JSONObject(), k.optBoolean("emptyAsNull", false))
            success = f.optString("success")
        }
        return ManifestAction(
            id, label, placement, strings(o.optJSONArray("sheets")), kind, o.optBoolean("enabled", true), o.optBoolean("danger", false),
            strings(o.optJSONArray("roles")), if (o.has("webRoute")) o.optString("webRoute") else null, title, fields, confirm, call, success,
        )
    }

    fun parse(json: String): Map<String, ManifestModule> {
        val root = JSONObject(json)
        if (root.optInt("schemaVersion", 0) != 1) return emptyMap()
        val mods = root.optJSONArray("modules") ?: return emptyMap()
        val out = LinkedHashMap<String, ManifestModule>()
        for (i in 0 until mods.length()) {
            val m = mods.getJSONObject(i)
            val id = m.optString("id")
            if (id.isEmpty()) continue
            val acts = ArrayList<ManifestAction>()
            val aa = m.optJSONArray("actions")
            if (aa != null) {
                for (j in 0 until aa.length()) {
                    val a = try { parseAction(aa.getJSONObject(j)) } catch (e: Exception) { null }
                    if (a != null) acts.add(a)
                }
            }
            out[id] = ManifestModule(m.optString("webRoute", id), acts)
        }
        return out
    }
}

object ActionManifestStore {
    private const val PREFS = "actions_manifest"

    fun cached(ctx: Context): Map<String, ManifestModule> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("json", null) ?: return emptyMap()
        return try { ActionManifestParser.parse(raw) } catch (e: Exception) { emptyMap() }
    }

    /** Reads the latest manifest from the website (small public file, no sign-in) and keeps the last good copy for offline use. */
    suspend fun refresh(ctx: Context): Map<String, ManifestModule>? = withContext(Dispatchers.IO) {
        try {
            val r = Http.request("GET", Backend.SITE + "app-update/actions.json?t=" + System.currentTimeMillis(), mapOf("Accept" to "application/json"), null, 10000)
            if (r.code !in 200..299) return@withContext null
            val parsed = ActionManifestParser.parse(r.body)
            if (parsed.isEmpty()) return@withContext null
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("json", r.body).apply()
            parsed
        } catch (e: Exception) {
            null
        }
    }
}

/** The manifest actions this app cannot do natively, for one place on screen and this user. */
fun pendingActions(manifest: Map<String, ManifestModule>, moduleId: String, placement: String, sheetKey: String?, user: UserProfile): List<ManifestAction> {
    val mod = manifest[moduleId] ?: return emptyList()
    return mod.actions.filter { a ->
        a.enabled && a.placement == placement && a.id !in NativeActions.IDS &&
            (if (sheetKey == null) a.sheets.isEmpty() else (a.sheets.isEmpty() || sheetKey in a.sheets)) &&
            (a.roles.isEmpty() || "all" in a.roles || ("admin" in a.roles && user.isAdmin) || ("aeo" in a.roles && user.isAeo))
    }
}

@Composable
fun rememberActionManifest(): State<Map<String, ManifestModule>> {
    val ctx = LocalContext.current.applicationContext
    val state = remember { mutableStateOf(ActionManifestStore.cached(ctx)) }
    LaunchedEffect(Unit) {
        val fresh = ActionManifestStore.refresh(ctx)
        if (fresh != null) state.value = fresh
    }
    return state
}

private object ManifestRunner {
    private fun utcFormat(p: String): String {
        val f = java.text.SimpleDateFormat(p, java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return f.format(java.util.Date())
    }

    private fun render(v: Any?, lookup: (String) -> String?, fields: List<ActionField>, emptyAsNull: Boolean): Any? {
        return when (v) {
            is String -> {
                val single = ActionTemplate.single(v)
                val text = ActionTemplate.render(v, lookup)
                val field = if (single != null && single.startsWith("field.")) fields.firstOrNull { it.key == single.substring(6) } else null
                if (field != null && field.type == "number" && text.trim().toDoubleOrNull() != null) {
                    val d = text.trim().toDouble()
                    if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong() else d
                } else if (text.isEmpty() && emptyAsNull) {
                    JSONObject.NULL
                } else {
                    text
                }
            }
            is JSONObject -> {
                val o = JSONObject()
                val keys = v.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    o.put(k, render(v.get(k), lookup, fields, emptyAsNull))
                }
                o
            }
            is JSONArray -> {
                val a = JSONArray()
                for (i in 0 until v.length()) a.put(render(v.get(i), lookup, fields, emptyAsNull))
                a
            }
            else -> v
        }
    }

    suspend fun run(action: ManifestAction, values: Map<String, String>, row: Map<String, String>, userName: String, token: String): HrResult {
        val call = action.call ?: return HrResult(false, "This option has no database call.")
        val lookup: (String) -> String? = { k ->
            when {
                k.startsWith("field.") -> values[k.substring(6)]
                k.startsWith("row.") -> row[k.substring(4)]
                k == "user.name" -> userName
                k == "today" -> utcFormat("yyyy-MM-dd")
                k == "now" -> utcFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
                else -> null
            }
        }
        val payload = render(call.payload, lookup, action.fields, call.emptyAsNull) as JSONObject
        val res: HrResult = when (call.type) {
            "hr-gateway-rpc" -> HrApi.gatewayRpc(call.name, payload, token)
            "supabase-rpc" -> {
                val r = AuthApi.rpc(call.name, payload.toString(), token)
                if (r.code !in 200..299) {
                    val msg = try { JSONObject(r.body).optString("message", "") } catch (e: Exception) { "" }
                    HrResult(false, msg.ifEmpty { "Request failed (" + r.code + ")." })
                } else {
                    try {
                        val o = JSONObject(r.body)
                        if (o.has("success")) HrResult(o.optBoolean("success", false), o.optString("message", "").ifEmpty { o.optString("error", "") }) else HrResult(true, "")
                    } catch (e: Exception) {
                        HrResult(true, "")
                    }
                }
            }
            else -> HrResult(false, "This option needs a newer version of the app.")
        }
        if (res.ok && action.success.isNotEmpty()) return HrResult(true, ActionTemplate.render(action.success, lookup))
        return res
    }
}

/** The "More options" strip under a module screen: toolbar options that exist on the web but are not coded in this app version. */
@Composable
fun ModuleActionsStrip(moduleId: String, user: UserProfile, openWeb: (String?) -> Unit) {
    val manifest by rememberActionManifest()
    val list = pendingActions(manifest, moduleId, "toolbar", null, user)
    if (list.isEmpty()) return
    val defaultRoute = manifest[moduleId]?.webRoute
    var open by rememberSaveable(moduleId) { mutableStateOf(false) }
    var form by remember { mutableStateOf<ManifestAction?>(null) }
    var note by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("More options on the web portal (" + list.size + ")", modifier = Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(if (open) "▴" else "▾", fontSize = 12.sp)
        }
        if (open) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                for (a in list) {
                    TextButton(onClick = {
                        if (a.kind == "form") form = a else openWeb(a.webRoute ?: defaultRoute)
                    }) {
                        Text(a.label + (if (a.kind == "form") "" else " ↗"), fontSize = 13.sp, color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                }
                if (note.isNotEmpty()) Text(note, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
    val f = form
    if (f != null) FormActionDialog(f, emptyMap(), user, { form = null }) { msg -> note = msg }
}

/** Buttons for manifest options that belong to one list or one record (placement row or toolbar, optionally per list). */
@Composable
fun ManifestActionButtons(
    moduleId: String, placement: String, sheetKey: String?, row: Map<String, String>, user: UserProfile,
    openWeb: (String?) -> Unit, onDone: (String) -> Unit,
) {
    val manifest by rememberActionManifest()
    val list = pendingActions(manifest, moduleId, placement, sheetKey, user)
    if (list.isEmpty()) return
    val defaultRoute = manifest[moduleId]?.webRoute
    var form by remember { mutableStateOf<ManifestAction?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (a in list) {
            val colors = if (a.danger) ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.outlinedButtonColors()
            OutlinedButton(
                onClick = { if (a.kind == "form") form = a else openWeb(a.webRoute ?: defaultRoute) },
                colors = colors, modifier = Modifier.fillMaxWidth(),
            ) {
                Text(a.label + (if (a.kind == "form") "" else " — open on web ↗"), fontSize = 12.sp)
            }
        }
    }
    val f = form
    if (f != null) FormActionDialog(f, row, user, { form = null }) { msg -> onDone(msg) }
}

/** Runs a "form" option: shows its fields, asks the confirmation, calls the database function it names. */
@Composable
fun FormActionDialog(action: ManifestAction, row: Map<String, String>, user: UserProfile, onClose: () -> Unit, onDone: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val scope = rememberCoroutineScope()
    val values = remember {
        val m = mutableStateMapOf<String, String>()
        for (f in action.fields) m[f.key] = ActionTemplate.render(f.default) { k -> if (k.startsWith("row.")) row[k.substring(4)] else if (k == "user.name") user.name else null }
        m
    }
    var error by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val dateRx = remember { Regex("^\\d{4}-\\d{2}-\\d{2}$") }

    fun lookup(k: String): String? = when {
        k.startsWith("field.") -> values[k.substring(6)]
        k.startsWith("row.") -> row[k.substring(4)]
        k == "user.name" -> user.name
        else -> null
    }

    fun check(): Boolean {
        for (f in action.fields) {
            val v = (values[f.key] ?: "").trim()
            if (f.required && v.isEmpty()) { error = f.label + " is required."; return false }
            if (v.isNotEmpty() && f.type == "date" && !dateRx.matches(v)) { error = f.label + " must be written as YYYY-MM-DD."; return false }
            if (v.isNotEmpty() && f.type == "number" && v.toDoubleOrNull() == null) { error = f.label + " must be a number."; return false }
            if (v.isNotEmpty() && f.type == "select" && v !in f.options) { error = "Choose " + f.label + "."; return false }
        }
        error = ""
        return true
    }

    fun execute() {
        running = true
        scope.launch {
            try {
                val token = AuthRepository.get(app).accessToken()
                val res = ManifestRunner.run(action, values.mapValues { it.value.trim() }, row, user.name, token)
                if (res.ok) {
                    onDone(res.message.ifEmpty { "Done." })
                    onClose()
                } else {
                    error = res.message.ifEmpty { "Failed." }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = e.message ?: "Something went wrong."
            }
            running = false
        }
    }

    Dialog(onDismissRequest = { if (!running) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(if (action.danger) Color(0xFFDC2626) else Color(0xFF2563EB)).padding(14.dp)) {
                    Text(action.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (f in action.fields) {
                        if (f.type == "select") {
                            var menu by remember { mutableStateOf(false) }
                            Column {
                                Text(f.label + (if (f.required) " *" else ""), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Box {
                                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                                        Text((values[f.key] ?: "").ifEmpty { f.placeholder.ifEmpty { "Select…" } }, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                        Text("▾", fontSize = 12.sp)
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        for (o in f.options) DropdownMenuItem(text = { Text(o) }, onClick = { menu = false; values[f.key] = o })
                                    }
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = values[f.key] ?: "",
                                onValueChange = { values[f.key] = it },
                                label = { Text(f.label + (if (f.required) " *" else "") + (if (f.type == "date") " (YYYY-MM-DD)" else "")) },
                                placeholder = { Text(f.placeholder) },
                                singleLine = f.type != "textarea",
                                keyboardOptions = KeyboardOptions(keyboardType = if (f.type == "number") KeyboardType.Number else KeyboardType.Text),
                                modifier = if (f.type == "textarea") Modifier.fillMaxWidth().height(110.dp) else Modifier.fillMaxWidth(),
                            )
                        }
                        if (f.hint.isNotEmpty()) Text(f.hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (error.isNotEmpty()) Text(error, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    if (running) CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onClose, enabled = !running, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(
                        onClick = { if (check()) { if (action.confirm != null) asking = true else execute() } },
                        enabled = !running, modifier = Modifier.weight(1f),
                    ) { Text(action.confirm?.yes ?: "Submit") }
                }
            }
        }
    }

    val cf = action.confirm
    if (asking && cf != null) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(ActionTemplate.render(cf.title) { lookup(it) }) },
            text = { Text(ActionTemplate.render(cf.text) { lookup(it) }) },
            confirmButton = { TextButton(onClick = { asking = false; execute() }) { Text(cf.yes) } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Back") } },
        )
    }
}
