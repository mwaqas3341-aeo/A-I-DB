package com.mwaqas.aidb.shell

import android.app.Activity
import android.app.Application
import android.util.Base64
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.TrScope
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.BpAeo
import com.mwaqas.aidb.shell.data.BpPrep
import com.mwaqas.aidb.shell.data.BpSaved
import com.mwaqas.aidb.shell.data.BudgetApi
import com.mwaqas.aidb.shell.data.DashboardApi
import com.mwaqas.aidb.shell.data.PerfEngine
import com.mwaqas.aidb.shell.data.SchoolsExport
import com.mwaqas.aidb.shell.data.VisitApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

private val BTEAL = Color(0xFF0D9488)
private val BLINE = Color(0xFFCBD5E1)
private val MONTHS = VisitApi.MONTHS

private class FairAsk(val userId: String, val month: Int, val prev: Double, val count: Int)

/**
 * Prepare Budget logic, same rules as js/budget-preparation.js: roster and existing deductions, up to 4 months,
 * fairness nudge, preview, then save each month, build the letter PDF(s) with the web portal's own letter code,
 * save them to Downloads and email them through the same server function.
 */
private class BudgetController(
    private val app: Application,
    activity: Activity,
    private val scope: CoroutineScope,
    private val repo: AuthRepository,
    private val userId: String,
    private val userName: String,
    private val scopes: List<TrScope>,
    private val rate: Double,
    private val toast: (String?, String?) -> Unit,
) {
    val engine = PerfEngine(activity)
    val tehsils: List<String> = scopes.map { it.tehsil }.distinct()
    var tehsil by mutableStateOf(tehsils.firstOrNull() ?: "")
    var wing by mutableStateOf("")
    var year by mutableStateOf(Calendar.getInstance().get(Calendar.YEAR))
    var recipient by mutableStateOf("DEO")
    var pdfMode by mutableStateOf("cumulative")
    var months by mutableStateOf(listOf(Calendar.getInstance().get(Calendar.MONTH) + 1))
    var roster by mutableStateOf<List<BpAeo>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var prepared by mutableStateOf<Map<Int, BpPrep>>(emptyMap())
    var counts by mutableStateOf<Map<String, Int>>(emptyMap())
    var googleLabel by mutableStateOf("Google Connection")
    var googleConnected by mutableStateOf(false)
    val edit = mutableStateMapOf<String, Double>()
    var busy by mutableStateOf(false)
    var busyLabel by mutableStateOf("")
    var previewOpen by mutableStateOf(false)
    var previewMonth by mutableStateOf(0)
    var previewHtml by mutableStateOf("")
    var fairAsk by mutableStateOf<FairAsk?>(null)
    private var deductions: Map<String, Map<Int, Double>> = emptyMap()

    fun wings(): List<String> = scopes.filter { it.tehsil == tehsil }.map { it.wing }.distinct().sorted()

    fun start() {
        engine.start()
        val w = wings()
        if (wing.isEmpty() || !w.contains(wing)) wing = w.firstOrNull() ?: ""
        refreshGoogle()
        if (tehsils.isNotEmpty()) loadRoster()
    }

    fun stop() = engine.stop()

    fun pickTehsil(t: String) {
        tehsil = t
        wing = wings().firstOrNull() ?: ""
        loadRoster()
    }

    fun pickWing(w: String) {
        wing = w
        loadRoster()
    }

    fun pickYearValue(y: Int) {
        year = y
        loadRoster()
    }

    fun refreshGoogle() {
        scope.launch {
            try {
                val r = AuthApi.get("dispatch_user_google?select=connected,google_email&user_id=eq.${DashboardApi.enc(userId)}&limit=1", repo.accessToken())
                val arr = if (r.code in 200..299) JSONArray(r.body) else JSONArray()
                val o = if (arr.length() > 0) arr.getJSONObject(0) else null
                if (o != null && o.optBoolean("connected", false)) {
                    googleConnected = true
                    googleLabel = "Connected (" + o.optString("google_email", "") + ")"
                } else {
                    googleConnected = false
                    googleLabel = "Connect Google Account"
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }

    fun loadRoster() {
        if (tehsil.isEmpty() || wing.isEmpty()) {
            roster = emptyList()
            return
        }
        edit.clear()
        loading = true
        error = null
        scope.launch {
            try {
                val token = repo.accessToken()
                val r = BudgetApi.roster(userId, tehsil, wing, token)
                val st = BudgetApi.status(tehsil, wing, year, r.map { it.id }, token)
                deductions = st.deductions
                counts = st.counts
                prepared = st.prepared
                roster = r.sortedBy { st.counts[it.id] ?: 0 }   // fewest deductions first, like the web
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = e.message ?: "Failed to load roster."
                roster = emptyList()
            }
            loading = false
        }
    }

    fun toggleMonth(m: Int) {
        val cur = months
        if (cur.contains(m)) {
            months = cur - m
        } else if (cur.size >= 4) {
            toast(null, "Maximum 4 months at once.")
        } else {
            months = (cur + m).sorted()
        }
    }

    fun deductionFor(uid: String, m: Int): Double = edit["$uid|$m"] ?: deductions[uid]?.get(m) ?: 0.0

    fun setDeduction(uid: String, m: Int, v: Double) {
        edit["$uid|$m"] = v
    }

    fun rowTotal(uid: String): Double = months.fold(0.0) { acc, m -> acc + (rate - deductionFor(uid, m)) }

    fun tier(count: Int): String {
        val all = roster.map { counts[it.id] ?: 0 }
        val mn = all.minOrNull() ?: 0
        val mx = all.maxOrNull() ?: 0
        if (mx <= mn) return "green"
        if (count == mx) return "red"
        if (count == mn) return "green"
        return "orange"
    }

    /** Called when a deduction box loses focus: asks before giving another deduction to someone who already has more than others. */
    fun checkFairness(uid: String, m: Int, prev: Double) {
        val now = deductionFor(uid, m)
        if (now > 0.0 && prev <= 0.0) {
            val thisCount = counts[uid] ?: 0
            val others = roster.filter { it.id != uid }.map { counts[it.id] ?: 0 }
            val minOther = others.minOrNull() ?: thisCount
            if (thisCount > minOther) fairAsk = FairAsk(uid, m, prev, thisCount)
        }
    }

    fun answerFair(ok: Boolean) {
        val a = fairAsk ?: return
        if (!ok) edit[a.userId + "|" + a.month] = a.prev
        fairAsk = null
    }

    private fun entriesJson(list: List<Triple<String, String, Pair<String, Double>>>): String {
        val arr = JSONArray()
        for (e in list) arr.put(JSONObject().put("user_id", e.first).put("personal_no", e.second).put("name", e.third.first).put("due", e.third.second))
        return arr.toString()
    }

    private fun monthEntries(m: Int): List<Triple<String, String, Pair<String, Double>>> =
        roster.map { Triple(it.id, it.personalNo, Pair(it.name, rate - deductionFor(it.id, m))) }

    private fun cumulativeEntries(): List<Triple<String, String, Pair<String, Double>>> {
        val totals = LinkedHashMap<String, Triple<String, String, Pair<String, Double>>>()
        for (m in months) {
            for (e in monthEntries(m)) {
                val old = totals[e.first]
                totals[e.first] = if (old == null) e else Triple(e.first, e.second, Pair(e.third.first, old.third.second + e.third.second))
            }
        }
        return totals.values.toList()
    }

    private suspend fun setupEngine() {
        val arr = JSONArray()
        for (u in roster) {
            arr.put(
                JSONObject().put("id", u.id).put("personal_no", u.personalNo).put("name", u.name).put("wing", u.wing)
                    .put("tehsil", tehsil).put("markaz_name", u.markaz).put("designation", u.designation).put("ddeo_code", u.ddeoCode),
            )
        }
        engine.call(
            "bpNative.setup(" + JSONObject.quote(arr.toString()) + "," + rate + "," + JSONObject.quote(tehsil) + "," +
                JSONObject.quote(wing) + "," + year + "," + JSONObject.quote(recipient) + ")",
        )
    }

    private suspend fun letterHtml(periodMonths: List<String>, entries: String): String =
        engine.call("bpNative.html(" + JSONObject.quote(JSONArray(periodMonths).toString()) + "," + JSONObject.quote(entries) + ")")

    fun openPreview() {
        if (roster.isEmpty()) { toast(null, "No AEOs loaded."); return }
        if (months.isEmpty()) { toast(null, "Select at least one month."); return }
        previewOpen = true
        previewHtml = ""
        scope.launch {
            try {
                setupEngine()
                if (pdfMode == "cumulative") {
                    previewHtml = letterHtml(months.map { MONTHS[it - 1] }, entriesJson(cumulativeEntries()))
                } else {
                    showPreviewMonth(months[0])
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                previewOpen = false
                toast(null, "Error preparing budget: " + (e.message ?: "try again"))
            }
        }
    }

    fun showPreviewMonth(m: Int) {
        previewMonth = m
        scope.launch {
            try {
                previewHtml = letterHtml(listOf(MONTHS[m - 1]), entriesJson(monthEntries(m)))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }

    fun closePreview() {
        if (!busy) previewOpen = false
    }

    private fun money(v: Double): String = String.format(Locale.US, "%,.0f", v)

    /** "Confirm & Prepare Budget": saves each month, builds the PDF(s), saves them to Downloads and emails them. */
    fun confirm() {
        if (busy) return
        busy = true
        val log = ArrayList<String>()
        var failed = false
        scope.launch {
            try {
                val token = repo.accessToken()
                val saved = LinkedHashMap<Int, BpSaved>()
                for (m in months) {
                    busyLabel = "Saving " + MONTHS[m - 1] + "…"
                    val entries = roster.map { Pair(it.id, deductionFor(it.id, m)) }
                    try {
                        saved[m] = BudgetApi.prepare(tehsil, wing, year, m, entries, token)
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        toast(null, "Failed to save " + MONTHS[m - 1] + ": " + (e.message ?: "Unknown error"))
                        busy = false
                        busyLabel = ""
                        return@launch
                    }
                }
                setupEngine()
                if (pdfMode == "cumulative") {
                    busyLabel = "Building combined PDF…"
                    val totals = LinkedHashMap<String, Triple<String, String, Pair<String, Double>>>()
                    for (s in saved.values) {
                        for (e in s.entries) {
                            val old = totals[e.userId]
                            totals[e.userId] = if (old == null) Triple(e.userId, e.personalNo, Pair(e.name, e.due))
                            else Triple(e.userId, e.personalNo, Pair(e.name, old.third.second + e.due))
                        }
                    }
                    val period = months.map { MONTHS[it - 1] }
                    val file = "Budget_" + tehsil + "_" + year + "_Cumulative.pdf"
                    val res = engine.generate(
                        "bpNative.pdf(" + JSONObject.quote(JSONArray(period).toString()) + "," + JSONObject.quote(entriesJson(totals.values.toList())) + "," + JSONObject.quote(file) + ")",
                    )
                    withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(app, res.filename, "application/pdf", res.bytes) }
                    log.add(sendAndDescribe(saved.values.last(), period.joinToString(", ") + " " + year, res.bytes, token))
                } else {
                    for (m in months) {
                        val s = saved[m] ?: continue
                        busyLabel = "Building " + MONTHS[m - 1] + " PDF…"
                        val label = MONTHS[m - 1] + " " + year
                        val file = "Budget_" + tehsil + "_" + label.replace(" ", "_") + ".pdf"
                        val entries = entriesJson(s.entries.map { Triple(it.userId, it.personalNo, Pair(it.name, it.due)) })
                        val res = engine.generate(
                            "bpNative.pdf(" + JSONObject.quote(JSONArray(listOf(MONTHS[m - 1])).toString()) + "," + JSONObject.quote(entries) + "," + JSONObject.quote(file) + ")",
                        )
                        withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(app, res.filename, "application/pdf", res.bytes) }
                        log.add(sendAndDescribe(s, label, res.bytes, token))
                        delay(400)
                    }
                }
                previewOpen = false
                edit.clear()
                loadRoster()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failed = true
                log.add("Error preparing budget: " + (e.message ?: "try again"))
            } finally {
                busy = false
                busyLabel = ""
                if (log.isNotEmpty()) {
                    val text = log.joinToString("\n")
                    if (failed || text.contains("failed")) toast(null, text) else toast(text, null)
                }
            }
        }
    }

    private suspend fun sendAndDescribe(saved: BpSaved, period: String, pdf: ByteArray, token: String): String {
        if (saved.recipientEmails.isEmpty()) return "Prepared and downloaded for $period, but no recipient emails found."
        val err = BudgetApi.sendPdf(saved, tehsil, period, userName, Base64.encodeToString(pdf, Base64.NO_WRAP), token)
        return if (err.isEmpty()) "$period: prepared, downloaded, and emailed to ${saved.recipientEmails.size} recipient(s)."
        else "$period: prepared and downloaded, but email failed: $err"
    }
}

private fun fmt(v: Double): String = if (v == Math.floor(v)) String.format(Locale.US, "%.0f", v) else v.toString()

/** Prepare Budget tab — same sections, labels and buttons as the web portal's Budget Preparation tab. */
@Composable
fun BudgetPrepTab(user: UserProfile, rate: Double, vm: InspectionViewModel, activity: Activity?, openWeb: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as Application
    val ctl = remember(activity) {
        if (activity == null) null
        else BudgetController(app, activity, scope, AuthRepository.get(app), user.id, user.name, user.trScopes, rate) { m, e -> vm.toast(m, e) }
    }
    DisposableEffect(ctl) {
        ctl?.start()
        onDispose { ctl?.stop() }
    }
    if (ctl == null) {
        Text("Open this screen from the app to prepare a budget.", modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val yNow = remember { Calendar.getInstance().get(Calendar.YEAR) }
    val years = listOf(yNow - 1, yNow, yNow + 1)
    val monthCols = ctl.months

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Box(Modifier.fillMaxWidth().background(Color(0xFFFFF7ED), RoundedCornerShape(10.dp)).border(1.dp, Color(0xFFFDBA74), RoundedCornerShape(10.dp)).padding(12.dp)) {
                Text(
                    "Budget Preparation — set each AEO's Inspection Allowance deduction for a tehsil, for up to 4 months at once. Preparing a month unlocks bill download and Performance Preparation for every AEO in that tehsil, for that month. Re-preparing a month later overwrites the previous amounts.",
                    fontSize = 12.sp, color = Color(0xFFC2410C),
                )
            }
        }
        item {
            BPanel {
                BLabel("Tehsil")
                if (ctl.tehsils.isEmpty()) Text("No tehsil assigned", fontSize = 13.sp)
                else BDrop(ctl.tehsils, ctl.tehsils.indexOf(ctl.tehsil).coerceAtLeast(0), Modifier.fillMaxWidth()) { ctl.pickTehsil(ctl.tehsils[it]) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        BLabel("Wing")
                        val w = ctl.wings()
                        BDrop(if (w.isEmpty()) listOf("—") else w, w.indexOf(ctl.wing).coerceAtLeast(0), Modifier.fillMaxWidth()) { if (w.isNotEmpty()) ctl.pickWing(w[it]) }
                    }
                    Column(Modifier.width(110.dp)) {
                        BLabel("Year")
                        BDrop(years.map { it.toString() }, years.indexOf(ctl.year).coerceAtLeast(0), Modifier.fillMaxWidth()) { ctl.pickYearValue(years[it]) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { if (ctl.googleConnected) ctl.refreshGoogle() else openWeb("inspection-allowance-budgetprep") }, modifier = Modifier.fillMaxWidth()) {
                    Text(ctl.googleLabel, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                BLabel("Letter Recipient")
                val rec = listOf("DEO" to "District Education Officer", "CEO" to "Chief Executive Officer (DEA)")
                BDrop(rec.map { it.second }, rec.indexOfFirst { it.first == ctl.recipient }.coerceAtLeast(0), Modifier.fillMaxWidth()) { ctl.recipient = rec[it].first }
            }
        }
        item {
            BPanel {
                BLabel("Months (choose up to 4)")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (mo in 1..12) {
                        val on = monthCols.contains(mo)
                        Box(
                            Modifier.background(if (on) BTEAL else Color.White, RoundedCornerShape(6.dp)).border(1.dp, if (on) BTEAL else BLINE, RoundedCornerShape(6.dp))
                                .clickable { ctl.toggleMonth(mo) }.padding(horizontal = 12.dp, vertical = 7.dp),
                        ) { Text(MONTHS[mo - 1].take(3), fontSize = 12.sp, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (mo in 1..12) {
                        val p = ctl.prepared[mo]
                        val sel = monthCols.contains(mo)
                        Box(
                            Modifier.background(if (p != null) Color(0xFFD1FAE5) else Color(0xFFF3F4F6), RoundedCornerShape(6.dp))
                                .border(if (sel) 2.dp else 1.dp, if (sel) BTEAL else BLINE, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 4.dp),
                        ) { Text((if (p != null) "✅ " else "⬜ ") + MONTHS[mo - 1].take(3), fontSize = 11.sp) }
                    }
                }
                for (mo in monthCols) {
                    val p = ctl.prepared[mo] ?: continue
                    Text(
                        MONTHS[mo - 1] + ": prepared by " + (if (p.preparedBy.isEmpty()) "—" else p.preparedBy) + (if (p.sendError.isNotEmpty()) " — email failed: " + p.sendError else ""),
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
        item {
            BPanel {
                if (ctl.loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.secondary)
                        Text("  Loading roster…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (ctl.error != null) {
                    Text(ctl.error ?: "", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                } else if (ctl.tehsil.isEmpty() || ctl.wing.isEmpty()) {
                    Text("Select a tehsil and wing to begin.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (ctl.roster.isEmpty()) {
                    Text("No AEOs found for this tehsil.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (monthCols.isEmpty()) {
                    Text("Select at least one month above.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Roster(ctl, monthCols)
                }
            }
        }
        item {
            BPanel {
                BLabel("PDF Output")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { ctl.pdfMode = "cumulative" }) {
                    RadioButton(selected = ctl.pdfMode == "cumulative", onClick = { ctl.pdfMode = "cumulative" })
                    Text("Cumulative (one PDF, totals across selected months)", fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { ctl.pdfMode = "separate" }) {
                    RadioButton(selected = ctl.pdfMode == "separate", onClick = { ctl.pdfMode = "separate" })
                    Text("Separate (one PDF per month)", fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { ctl.openPreview() }, enabled = !ctl.busy, modifier = Modifier.fillMaxWidth()) { Text("Preview Budget") }
            }
        }
    }

    if (ctl.fairAsk != null) {
        val a = ctl.fairAsk
        AlertDialog(
            onDismissRequest = { ctl.answerFair(false) },
            text = {
                Text(
                    "This employee has already been selected for deductions " + (a?.count ?: 0) + " time(s) this year, while other employees have fewer deductions. Are you sure you want to assign another deduction to this employee?",
                )
            },
            confirmButton = { TextButton(onClick = { ctl.answerFair(true) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { ctl.answerFair(false) }) { Text("Cancel") } },
        )
    }
    if (ctl.previewOpen) PreviewDialog(ctl)
}

@Composable
private fun Roster(ctl: BudgetController, monthCols: List<Int>) {
    val wName = 190
    val wMonth = 100
    val hints = mapOf(
        "red" to "⚠ More deductions than others — you should ignore this person for this month.",
        "orange" to "◐ A moderate number of deductions — prefer someone with fewer first, if possible.",
        "green" to "✓ Lowest deductions — a good candidate to mark for this month.",
    )
    val bg = mapOf("red" to Color(0xFFFEE2E2), "orange" to Color(0xFFFFEDD5), "green" to Color(0xFFDCFCE7))
    val edge = mapOf("red" to Color(0xFFEF4444), "orange" to Color(0xFFF97316), "green" to Color(0xFF22C55E))
    val ink = mapOf("red" to Color(0xFF991B1B), "orange" to Color(0xFF9A3412), "green" to Color(0xFF166534))
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            HeadCell("#", 34)
            HeadCell("Personal No.", 90)
            HeadCell("Name", wName)
            for (mo in monthCols) HeadCell(MONTHS[mo - 1].take(3) + " Deduction", wMonth, center = true)
            HeadCell("Total Due (selected months)", 130, right = true)
        }
        for ((i, u) in ctl.roster.withIndex()) {
            val count = ctl.counts[u.id] ?: 0
            val tier = ctl.tier(count)
            Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(edge[tier] ?: BLINE))
                BodyCell(30) { Text((i + 1).toString(), fontSize = 12.sp) }
                BodyCell(90) { Text(u.personalNo, fontSize = 12.sp) }
                BodyCell(wName) {
                    Column {
                        Text(u.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Box(Modifier.padding(top = 3.dp).background(bg[tier] ?: Color.White, RoundedCornerShape(99.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(count.toString() + " deduction" + (if (count != 1) "s" else "") + " this year", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ink[tier] ?: Color.Black)
                        }
                        Text(hints[tier] ?: "", fontSize = 9.sp, color = ink[tier] ?: Color.Black, modifier = Modifier.padding(top = 3.dp))
                    }
                }
                for (mo in monthCols) {
                    BodyCell(wMonth) { DeductionBox(ctl, u.id, mo) }
                }
                BodyCell(130) {
                    Text(
                        String.format(Locale.US, "%,.0f", ctl.rowTotal(u.id)), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BTEAL,
                        textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun DeductionBox(ctl: BudgetController, uid: String, mo: Int) {
    val current = ctl.deductionFor(uid, mo)
    var text by remember(uid, mo) { mutableStateOf(fmt(current)) }
    var focused by remember(uid, mo) { mutableStateOf(false) }
    var prev by remember(uid, mo) { mutableStateOf(current) }
    if (!focused && text != fmt(current)) text = fmt(current)
    BasicTextField(
        value = text,
        onValueChange = { v ->
            val digits = v.filter { it.isDigit() }.take(7)
            text = digits
            ctl.setDeduction(uid, mo, digits.toDoubleOrNull() ?: 0.0)
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = TextStyle(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center),
        modifier = Modifier.width(80.dp).onFocusChanged {
            if (it.isFocused && !focused) prev = ctl.deductionFor(uid, mo)
            if (!it.isFocused && focused) ctl.checkFairness(uid, mo, prev)
            focused = it.isFocused
        }.border(BorderStroke(1.dp, BLINE), RoundedCornerShape(6.dp)).padding(vertical = 8.dp, horizontal = 6.dp),
    )
}

@Composable
private fun HeadCell(text: String, w: Int, center: Boolean = false, right: Boolean = false) {
    Box(Modifier.width(w.dp).fillMaxHeight().background(Color(0xFFF1F5F9)).border(0.5.dp, BLINE).padding(6.dp)) {
        Text(
            text, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            textAlign = if (center) TextAlign.Center else if (right) TextAlign.End else TextAlign.Start, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun BodyCell(w: Int, content: @Composable () -> Unit) {
    Box(Modifier.width(w.dp).fillMaxHeight().border(0.5.dp, BLINE).padding(6.dp), contentAlignment = Alignment.CenterStart) { content() }
}

@Composable
private fun PreviewDialog(ctl: BudgetController) {
    Dialog(onDismissRequest = { ctl.closePreview() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFFE5E7EB)) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(BTEAL).padding(14.dp)) {
                    Text("Preview Budget", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                if (ctl.pdfMode != "cumulative") {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (m in ctl.months) {
                            val on = ctl.previewMonth == m
                            Box(
                                Modifier.background(if (on) BTEAL else Color.White, RoundedCornerShape(6.dp)).border(1.dp, if (on) BTEAL else BLINE, RoundedCornerShape(6.dp))
                                    .clickable { ctl.showPreviewMonth(m) }.padding(horizontal = 14.dp, vertical = 6.dp),
                            ) { Text(MONTHS[m - 1], fontSize = 12.sp, color = if (on) Color.White else Color.Black) }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
                    if (ctl.previewHtml.isEmpty()) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center), color = BTEAL)
                    } else {
                        val html = "<html><head><meta name='viewport' content='width=794'></head><body style='margin:0;background:#fff'>" + ctl.previewHtml + "</body></html>"
                        AndroidView(
                            factory = { c ->
                                WebView(c).apply {
                                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                                    settings.useWideViewPort = true
                                    settings.loadWithOverviewMode = true
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                }
                            },
                            update = { w ->
                                if (w.tag != html) {
                                    w.tag = html
                                    w.loadDataWithBaseURL("https://mwaqas3341-aeo.github.io/A-I-DB/", html, "text/html", "UTF-8", null)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().background(Color.White).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { ctl.closePreview() }, enabled = !ctl.busy) { Text("Cancel") }
                    Button(onClick = { ctl.confirm() }, enabled = !ctl.busy && ctl.previewHtml.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(if (ctl.busy) (if (ctl.busyLabel.isEmpty()) "Working…" else ctl.busyLabel) else "Confirm & Prepare Budget")
                    }
                }
            }
        }
    }
}

@Composable
private fun BLabel(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 2.dp))
}

@Composable
private fun BDrop(options: List<String>, selectedIndex: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.fillMaxWidth().height(40.dp),
        ) {
            Text(if (selectedIndex in options.indices) options[selectedIndex] else "", fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("▾", fontSize = 12.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (k in options.indices) {
                DropdownMenuItem(text = { Text(options[k]) }, onClick = { open = false; onPick(k) })
            }
        }
    }
}

@Composable
private fun BPanel(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}
