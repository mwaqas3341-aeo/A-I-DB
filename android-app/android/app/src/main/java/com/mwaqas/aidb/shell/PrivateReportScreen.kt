package com.mwaqas.aidb.shell

import android.app.AlertDialog
import android.app.Application
import android.app.DatePickerDialog
import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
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
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.DashboardApi
import com.mwaqas.aidb.shell.data.SchoolsExport
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

// Native copy of the web module js/private-reg-report.js. Keep labels, rules and the document identical.
private val ITEMS = listOf(
    "Application to CEO (Education) for Approval" to 'B',
    "Fitness Certificate by AEO (Concerned Markaz)" to 'B',
    "School Information Performa (Principal & Tehsil Committee)" to 'B',
    "Copy of Principal / Owner CNIC" to 'B',
    "Challan of Fee" to 'B',
    "Staff Statement with Qualification" to 'B',
    "Map of School Building" to 'B',
    "Ownership / Rent Deed" to 'B',
    "Building Fitness Certificate (Concerned Authority)" to 'B',
    "Hygienic Certificate (Concerned Authority)" to 'B',
    "Previous E-License (In Case of Extension)" to 'R',
    "Affidavit (For New School)" to 'N',
    "10% Students Free Education Performa" to 'B',
    "Agreement Letter (PEEF Deed / Organization / Branch)" to 'C',
    "Registration Book (For New School)" to 'N',
)
private val RECS = listOf("yes" to "Recommended", "no" to "Not recommended", "visit" to "Request inspection by Deputy DEO")

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

@Composable
fun PrivateReportScreen(user: UserProfile) {
    val ctx = LocalContext.current
    val repo = remember { AuthRepository.get(ctx.applicationContext as Application) }
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("private_report", Context.MODE_PRIVATE) }
    val key = "draft_" + user.id
    fun defaults() = mapOf(
        "type" to "new", "date" to today(), "name" to user.name,
        "desig" to (user.designation ?: "Assistant Education Officer"),
        "markaz" to (user.markaz ?: ""), "tehsil" to (user.tehsil ?: ""), "district" to (user.district ?: ""),
        "office" to listOfNotNull(user.tehsil, user.district).filter { it.isNotBlank() }.joinToString(", "),
        "map" to "same", "rec" to "yes",
    )
    var form by remember {
        val saved = prefs.getString(key, null)
        mutableStateOf(if (saved == null) defaults() else JSONObject(saved).let { o -> o.keys().asSequence().associateWith { o.getString(it) } })
    }
    var hits by remember { mutableStateOf(listOf<JSONObject>()) }
    var message by remember { mutableStateOf("") }
    var find by remember { mutableStateOf("") }

    fun v(k: String) = (form[k] ?: "").trim()
    fun put(vararg p: Pair<String, String>) {
        form = form + p
        prefs.edit().putString(key, JSONObject(form).toString()).apply()
    }
    val isNew = v("type") != "renewal"
    val cond = v("cond") == "1"
    val uc = v("uc") == "1"
    fun applies(c: Char) = c == 'B' || (c == 'N' && isNew) || (c == 'R' && !isNew) || (c == 'C' && cond)

    fun document(): String {
        fun ph(k: String, label: String) = if (v(k).isEmpty()) "[$label]" else esc(v(k))
        val caseName = if (isNew) "New Registration" else "Renewal Registration"
        val what = caseName.lowercase()
        var rows = ITEMS.mapIndexed { i, item ->
            val on = applies(item.second)
            val status = if (!on) "N/A" else if (v("s$i") == "1") "Attached" else "Not Attached"
            "<tr><td>${i + 1}</td><td>${esc(item.first)}</td><td>$status</td><td>${if (on) esc(v("r$i")) else ""}</td></tr>"
        }.joinToString("")
        if (v("extra").isNotEmpty()) rows += "<tr><td>16</td><td>${esc(v("extra"))}</td><td colspan=\"2\">${esc(v("extraR"))}</td></tr>"
        val visits = listOfNotNull(
            v("v1").takeIf { it.isNotEmpty() }?.let { "initial safety visit on $it" },
            v("v2").takeIf { it.isNotEmpty() }?.let { "follow-up visit(s) on ${esc(it)}" },
            v("v3").takeIf { it.isNotEmpty() }?.let { "${if (isNew) "registration" else "renewal"} verification visit on $it" },
        ).joinToString(", ")
        val building = if (!uc) "" else "The building is under construction or has pending works" +
            (if (v("pct").isEmpty()) "" else " (${esc(v("pct"))}% complete)") +
            (if (v("works").isEmpty()) "" else ": ${esc(v("works"))}") + "."
        val findings = listOf(
            if (visits.isEmpty()) "" else "The undersigned conducted the $visits.",
            building,
            if (v("map") == "changed") "The building map has changed and a revised map is required." else "",
            esc(v("notes")),
        ).filter { it.isNotEmpty() }.joinToString(" ")
        val action = when (v("rec")) {
            "no" -> "In view of the above, the case for $what is not recommended."
            "visit" -> "It is requested that a detailed physical inspection be carried out by the Deputy District Education Officer (Convener, Registration Committee) before a decision on the case."
            else -> "In view of the above, the case for $what is recommended."
        }
        return """<!DOCTYPE html><html><head><meta charset="utf-8"><title>Private school report</title><style>
@page{size:A4;margin:16mm}body{font:11pt 'Times New Roman',serif;color:#000}.c{text-align:center}.r{text-align:right}
table{border-collapse:collapse;width:100%}th,td{border:1px solid #000;padding:2px 5px;text-align:left;font-size:10pt}tr{page-break-inside:avoid}
</style></head><body><p class="c"><b>OFFICE OF THE ASSISTANT EDUCATION OFFICER</b><br>
Markaz ${ph("markaz", "Markaz")}, Tehsil ${ph("tehsil", "Tehsil")}, District ${ph("district", "District")}<br>
School Education Department, Government of Punjab</p>
<p>No. ${ph("ref", "Ref No.")} &nbsp;&nbsp;&nbsp;&nbsp; Dated: ${ph("date", "Date")}</p>
<p>To<br>The Deputy District Education Officer<br>(Convener, Registration Committee)<br>${ph("office", "Tehsil / District Office")}</p>
<p><b>Subject: $caseName</b></p>
<p>The case for $what of ${ph("school", "School Name")}, ${ph("address", "Address")}, is submitted herewith. The position of the attached documents is as under:</p>
<table border="1" cellspacing="0" cellpadding="3" width="100%"><tr><th>Sr.</th><th>Document</th><th>Attached / Not Attached</th><th>Remarks</th></tr>$rows</table>
${if (findings.isEmpty()) "" else "<p>$findings</p>"}
<p>$action</p>
<p class="r" style="margin-top:60px">${ph("name", "Name")}<br>${ph("desig", "Designation")}<br>
Markaz ${ph("markaz", "Markaz")}, Tehsil ${ph("tehsil", "Tehsil")}<br>District ${ph("district", "District")}</p></body></html>"""
    }

    fun download() {
        try {
            val name = "Registration_Report_" + v("school").ifEmpty { "School" }.replace(Regex("[^A-Za-z0-9_]+"), "_") + ".doc"
            SchoolsExport.saveToDownloads(ctx, name, "application/msword", ("\uFEFF" + document()).toByteArray(Charsets.UTF_8))
            AlertDialog.Builder(ctx).setTitle("Report downloaded")
                .setMessage("Please check the Word document and edit it if needed, especially the recommendation, before submitting.")
                .setPositiveButton("OK", null).show()
        } catch (e: Exception) {
            message = "Download failed: ${e.message}"
        }
    }

    fun print() {
        val web = WebView(ctx)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
                pm.print("Private school report", view.createPrintDocumentAdapter("Private school report"), PrintAttributes.Builder().build())
            }
        }
        web.loadDataWithBaseURL(null, document(), "text/html", "utf-8", null)
    }

    fun search() {
        val q = find.trim()
        if (q.length < 2) { message = "Type at least 2 letters of the school name."; return }
        scope.launch {
            try {
                val like = DashboardApi.enc("*" + q.replace(Regex("[*%_]"), " ") + "*")
                val res = AuthApi.get("private_schools?select=school_name,physical_address,markaz_name,tehsil,district&school_name=ilike.$like&limit=20", repo.accessToken())
                if (res.code !in 200..299) throw Exception("HTTP ${res.code}")
                val a = JSONArray(res.body)
                hits = (0 until a.length()).map { a.getJSONObject(it) }
                message = if (hits.isEmpty()) "No match. Type the details below." else ""
            } catch (e: Exception) {
                message = "Search failed: ${e.message}"
            }
        }
    }

    @Composable
    fun Field(k: String, label: String) = OutlinedTextField(form[k] ?: "", { put(k to it) }, label = { Text(label) }, modifier = Modifier.fillMaxWidth())

    @Composable
    fun DateField(k: String, label: String) = OutlinedButton(onClick = {
        val c = Calendar.getInstance()
        DatePickerDialog(ctx, { _, y, m, d -> put(k to "%02d-%02d-%04d".format(d, m + 1, y)) },
            c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }, modifier = Modifier.fillMaxWidth()) { Text("$label: " + v(k).ifEmpty { "select" }) }

    @Composable
    fun Choice(k: String, label: String, options: List<Pair<String, String>>) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        options.forEach { (value, text) -> FilterChip(selected = v(k) == value, onClick = { put(k to value) }, label = { Text(text) }) }
    }

    @Composable
    fun Tick(k: String, label: String) = Row {
        Checkbox(checked = v(k) == "1", onCheckedChange = { put(k to if (it) "1" else "") })
        Text(label, Modifier.padding(top = 12.dp))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice("type", "Case type", listOf("new" to "New Registration", "renewal" to "Renewal Registration"))
        OutlinedTextField(find, { find = it }, label = { Text("Fill from Private Schools record") }, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = { search() }) { Text("Search") }
        hits.forEach { s ->
            fun g(n: String) = if (s.isNull(n)) "" else s.optString(n)
            TextButton(onClick = {
                put("school" to g("school_name"), "address" to g("physical_address"), "markaz" to g("markaz_name"), "tehsil" to g("tehsil"), "district" to g("district"))
                hits = emptyList()
            }) { Text("${g("school_name")} (${g("markaz_name")})") }
        }
        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
        Field("school", "School name"); Field("address", "Address"); Field("ref", "Diary / Ref No.")
        DateField("date", "Report date")
        Field("office", "Deputy DEO office (tehsil / district)"); Field("markaz", "Markaz"); Field("tehsil", "Tehsil"); Field("district", "District")
        Field("name", "Your name"); Field("desig", "Designation")
        DateField("v1", "Initial safety visit")
        Field("v2", "Follow-up visit(s): dates, comma separated")
        DateField("v3", "Registration / renewal visit")
        Choice("map", "Building map", listOf("same" to "Unchanged", "changed" to "Changed (revised map needed)"))
        Tick("uc", "Building is under construction or works are pending")
        if (uc) { Field("pct", "Completion %"); Field("works", "Pending works") }
        Field("notes", "Other findings (optional)")
        Tick("cond", "School is under PEEF, a trust, an organization or is a branch (item 14 applies)")
        Text("Checklist", style = MaterialTheme.typography.titleMedium)
        ITEMS.forEachIndexed { i, item ->
            HorizontalDivider()
            Text("${i + 1}. ${item.first}")
            if (applies(item.second)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = v("s$i") != "1", onClick = { put("s$i" to "") }, label = { Text("Not Attached") })
                    FilterChip(selected = v("s$i") == "1", onClick = { put("s$i" to "1") }, label = { Text("Attached") })
                }
                Field("r$i", "Remarks")
            } else Text("N/A")
        }
        Field("extra", "Other office-specific document (optional)"); Field("extraR", "Status / remarks")
        Choice("rec", "Recommendation (can be edited in Word)", RECS)
        Button(onClick = { download() }, modifier = Modifier.fillMaxWidth()) { Text("Download report (Word)") }
        OutlinedButton(onClick = { print() }, modifier = Modifier.fillMaxWidth()) { Text("Print / Save PDF") }
        TextButton(onClick = {
            AlertDialog.Builder(ctx).setMessage("Clear this report form?")
                .setPositiveButton("OK") { _, _ -> prefs.edit().remove(key).apply(); form = defaults(); hits = emptyList() }
                .setNegativeButton("Cancel", null).show()
        }) { Text("Clear form") }
    }
}

private fun today(): String {
    val c = Calendar.getInstance()
    return "%02d-%02d-%04d".format(c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR))
}
