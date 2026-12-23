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
import com.mwaqas.aidb.shell.data.SchoolsExport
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
    val prefs = remember { ctx.getSharedPreferences("private_report", Context.MODE_PRIVATE) }
    val key = "draft_" + user.id
    fun defaults() = mapOf(
        "type" to "new", "date" to today(), "name" to user.name,
        "desig" to (user.designation ?: "Assistant Education Officer"),
        "markaz" to (user.markaz ?: ""), "tehsil" to (user.tehsil ?: ""), "district" to (user.district ?: ""),
        "office" to listOfNotNull(user.tehsil, user.district).filter { it.isNotBlank() }.joinToString(", "),
        "rec" to "yes", "fd" to (user.district ?: ""), "ft" to (user.tehsil ?: ""), "fm" to (user.markaz ?: ""),
    )
    var form by remember {
        val saved = prefs.getString(key, null)
        mutableStateOf(if (saved == null) defaults() else JSONObject(saved).let { o -> o.keys().asSequence().associateWith { o.getString(it) } })
    }
    var schools by remember { mutableStateOf(listOf<JSONObject>()) }
    var message by remember { mutableStateOf("") }
    fun v(k: String) = (form[k] ?: "").trim()
    fun put(vararg p: Pair<String, String>) {
        form = form + p
        if (form["safe"] == "no") form = form + ("rec" to "no")
        prefs.edit().putString(key, JSONObject(form).toString()).apply()
    }
    val isNew = v("type") != "renewal"
    val cond = v("cond") == "1"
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
        val count = v("visits").toIntOrNull() ?: 1
        val visitText = (0 until count).filter { v("vd$it").isNotEmpty() || v("vr$it").isNotEmpty() }.withIndex().joinToString("") { (n, it) ->
            "<p>" + (if (n == 0) "The undersigned visited the school" else "A follow-up visit was made to the school") +
                (if (v("vd$it").isEmpty()) "" else " on " + v("vd$it")) + (if (n == 0) "" else " to check the recommended work") + "." +
                (if (v("vr$it").isEmpty()) "" else " Remarks: " + esc(v("vr$it"))) + "</p>"
        }
        val pending = (1..4).map { v("w$it") }.filter { it.isNotEmpty() }
        val pendingHtml = (if (pending.isEmpty()) "" else "<p><b>Pending works:</b></p><ul>" + pending.joinToString("") { "<li><b>${esc(it)}</b></li>" } + "</ul>") +
            (if (v("pct").isEmpty()) "" else "<p>Completion of the building: ${esc(v("pct"))}%.</p>")
        val findings = esc(v("notes"))
        val action = when (v("rec")) {
            "no" -> "In view of the above, the case for $what is not recommended."
            "visit" -> "It is requested that a detailed physical inspection be carried out by the Deputy District Education Officer (Convener, Registration Committee) before a decision on the case."
            else -> "In view of the above, the case for $what is recommended."
        }
        val safe = when (v("safe")) {
            "yes" -> "On visual observation by the undersigned, the overall condition of the building appears safe." + (if (v("s8") == "1") " Technical and structural safety certificates issued by the concerned department / firm are attached in the file." else " Technical and structural safety is to be certified by the concerned department / firm.")
            "no" -> "On visual observation by the undersigned, the overall condition of the building does not appear safe. A technical assessment by the competent authority is required."
            else -> "[overall look of the building]"
        }
        val vent = when (v("vent")) {
            "yes" -> "The rooms are properly ventilated."
            "no" -> "The rooms are not properly ventilated."
            else -> "[ventilation of rooms]"
        }
        val useName = when (v("use")) {
            "Other" -> ph("useOther", "other purpose")
            "Academy" -> "an academy"
            else -> "a tuition centre"
        }
        val use = when (v("use")) {
            "no" -> "The building is not being used for any other purpose."
            "" -> "[use of building for other purpose]"
            else -> "The building is also being used for $useName ${ph("when", "during / after school time")}."
        }
        return """<!DOCTYPE html><html><head><meta charset="utf-8"><title>Private school report</title><style>
@page{size:A4;margin:16mm}body{font:11pt 'Times New Roman',serif;color:#000}.c{text-align:center}.r{text-align:right}
table{border-collapse:collapse;width:100%}th,td{border:1px solid #000;padding:2px 5px;text-align:left;font-size:10pt}tr{page-break-inside:avoid}
</style></head><body><p class="c"><b>OFFICE OF THE ASSISTANT EDUCATION OFFICER</b><br>
Markaz ${ph("markaz", "Markaz")}, Tehsil ${ph("tehsil", "Tehsil")}, District ${ph("district", "District")}</p>
<p>No. ${ph("ref", "Ref No.")} &nbsp;&nbsp;&nbsp;&nbsp; Dated: ${ph("date", "Date")}</p>
<p>To<br>The Deputy District Education Officer<br>(Convener, Registration Committee)<br>${ph("office", "Tehsil / District Office")}</p>
<p><b>Subject: $caseName of ${ph("school", "School Name")}, ${ph("address", "Address")}</b></p>
<p>The case for $what of ${ph("school", "School Name")}, ${ph("address", "Address")}, is submitted herewith. The position of the attached documents is as under:</p>
<table border="1" cellspacing="0" cellpadding="3" width="100%"><tr><th>Sr.</th><th>Document</th><th>Attached / Not Attached</th><th>Remarks</th></tr>$rows</table>
<p style="margin-top:12px"><b>Building detail:</b></p>
<ul>
<li><b>Roof type:</b> <b>${if (v("roof") == "Other") ph("roofOther", "building details") else ph("roof", "roof type")}</b></li>
<li><b>Overall look of the building:</b> $safe</li>
<li><b>Ventilation of rooms:</b> $vent</li>
<li><b>Use for other purpose:</b> $use</li>
</ul>
$pendingHtml
$visitText
${if (findings.isEmpty()) "" else "<p>$findings</p>"}
<p>$action</p>
<p class="r" style="margin-top:60px">${ph("name", "Name")}<br>${ph("desig", "Designation")}<br>
Markaz ${ph("markaz", "Markaz")}, Tehsil ${ph("tehsil", "Tehsil")}</p></body></html>"""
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

    LaunchedEffect(user.id) {
        try {
            val all = mutableListOf<JSONObject>()
            var from = 0
            while (true) {
                val res = AuthApi.get("private_schools?select=school_name,physical_address,markaz_name,tehsil,district&order=school_name&limit=1000&offset=$from", repo.accessToken())
                if (res.code !in 200..299) throw Exception("HTTP ${res.code}")
                val a = JSONArray(res.body)
                for (i in 0 until a.length()) all.add(a.getJSONObject(i))
                if (a.length() < 1000) break
                from += 1000
            }
            schools = all
        } catch (e: Exception) {
            message = "School list not loaded, type the name. ${e.message}"
        }
    }

    fun col(s: JSONObject, n: String) = if (s.isNull(n)) "" else s.optString(n)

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
        Text("Find the school (filters the name suggestions)", style = MaterialTheme.typography.titleMedium)
        var list = schools
        listOf(Triple("fd", "district", "Filter: District"), Triple("ft", "tehsil", "Filter: Tehsil"), Triple("fm", "markaz_name", "Filter: Markaz")).forEach { (k, column, label) ->
            val options = list.map { col(it, column) }.filter { it.isNotEmpty() }.distinct().sorted()
            val selected = options.firstOrNull { it.equals(v(k), ignoreCase = true) }
            var open by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("$label: ${selected ?: "All"}") }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    (listOf("") + options).forEach { o ->
                        DropdownMenuItem(text = { Text(o.ifEmpty { "All" }) }, onClick = { put(k to o); open = false })
                    }
                }
            }
            if (selected != null) list = list.filter { col(it, column) == selected }
        }
        Field("school", "School name (choose or type)")
        val typed = v("school")
        if (typed.length >= 2 && list.none { col(it, "school_name") == typed }) {
            list.filter { col(it, "school_name").contains(typed, ignoreCase = true) }.take(8).forEach { s ->
                TextButton(onClick = { put("school" to col(s, "school_name"), "address" to col(s, "physical_address")) }) {
                    Text("${col(s, "school_name")} (${col(s, "markaz_name")})")
                }
            }
        }
        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
        Field("address", "Address"); Field("ref", "Diary / Ref No.")
        DateField("date", "Report date")
        Field("office", "Deputy DEO office (tehsil / district)"); Field("markaz", "Markaz"); Field("tehsil", "Tehsil"); Field("district", "District")
        Field("name", "Your name"); Field("desig", "Designation")
        Choice("roof", "Building detail (roof type)", listOf("RCC", "Slab roof", "T-Iron / Girders", "Other").map { it to it })
        if (v("roof") == "Other") Field("roofOther", "Building details (for Other)")
        val yesNo = listOf("yes" to "Yes", "no" to "No")
        Choice("safe", "Does the building look safe overall?", yesNo)
        Choice("vent", "Are the rooms properly ventilated?", yesNo)
        Choice("use", "Is the building used for any other purpose?", listOf("no" to "No", "Academy" to "Academy", "Tuition centre" to "Tuition centre", "Other" to "Other"))
        if (v("use").isNotEmpty() && v("use") != "no") {
            if (v("use") == "Other") Field("useOther", "Other purpose (for Other)")
            Choice("when", "When is it used?", listOf("during school time" to "During school time", "after school time" to "After school time", "during and after school time" to "Both"))
        }
        Text("Visit (add a follow-up only if work was recommended and needed another visit)", style = MaterialTheme.typography.titleMedium)
        val count = v("visits").toIntOrNull() ?: 1
        for (i in 0 until count) {
            DateField("vd$i", "Visit date")
            Field("vr$i", "Remarks of visit")
            TextButton(onClick = {
                val moved = (i until count - 1).flatMap { listOf("vd$it" to v("vd${it + 1}"), "vr$it" to v("vr${it + 1}")) }
                put(*(moved + listOf("vd${count - 1}" to "", "vr${count - 1}" to "", "visits" to "${count - 1}")).toTypedArray())
            }) { Text("Remove") }
        }
        OutlinedButton(onClick = { put("visits" to "${count + 1}") }) { Text("Add follow-up visit") }
        Text("Pending works (leave empty if none)", style = MaterialTheme.typography.titleMedium)
        for (n in 1..4) Field("w$n", "Pending work $n")
        Field("pct", "Completion % (optional)")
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
        Choice("rec", "Recommendation (can be edited in Word)", if (v("safe") == "no") RECS.filter { it.first == "no" } else RECS)
        if (v("safe") == "no") Text("Locked because the building does not look safe overall.", color = MaterialTheme.colorScheme.error)
        Button(onClick = { download() }, modifier = Modifier.fillMaxWidth()) { Text("Download report (Word)") }
        OutlinedButton(onClick = { print() }, modifier = Modifier.fillMaxWidth()) { Text("Print / Save PDF") }
        TextButton(onClick = {
            AlertDialog.Builder(ctx).setMessage("Clear this report form?")
                .setPositiveButton("OK") { _, _ -> prefs.edit().remove(key).apply(); form = defaults(); }
                .setNegativeButton("Cancel", null).show()
        }) { Text("Clear form") }
    }
}

private fun today(): String {
    val c = Calendar.getInstance()
    return "%02d-%02d-%04d".format(c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR))
}
