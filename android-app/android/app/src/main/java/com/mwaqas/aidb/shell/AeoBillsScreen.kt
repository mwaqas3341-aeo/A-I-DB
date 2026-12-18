package com.mwaqas.aidb.shell

import android.app.Activity
import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.AeoBillApi
import com.mwaqas.aidb.shell.data.AeoRow
import com.mwaqas.aidb.shell.data.AeoScope
import com.mwaqas.aidb.shell.data.AeoTarget
import com.mwaqas.aidb.shell.data.BillRenderer
import com.mwaqas.aidb.shell.data.IaData
import com.mwaqas.aidb.shell.data.IaRow
import com.mwaqas.aidb.shell.data.InspectionApi
import com.mwaqas.aidb.shell.data.SchoolsExport
import com.mwaqas.aidb.shell.data.VisitApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val ATEAL = Color(0xFF0D9488)
private val AMONTHS = VisitApi.MONTHS

private class QStep(val target: AeoTarget, val pairs: List<Pair<Int, Int>>, val label: String)

/**
 * AEO Bills & Performance logic, same rules as the web portal (inspection-allowance.js, aeoBill*): list the AEOs of a
 * tehsil/wing whose budget is prepared, make a bill for one AEO (single or cumulative months), bulk bills for chosen
 * people and months, and prepare a performance certificate for one AEO or step through several (bulk run).
 */
private class AeoController(
    private val app: Application,
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val repo: AuthRepository,
    private val user: UserProfile,
    private val rate: Double,
    private val toast: (String?, String?) -> Unit,
) {
    var scopes by mutableStateOf<List<AeoScope>>(emptyList())
    var scopesState by mutableStateOf("loading")      // loading | ready | error | none
    var scopesMessage by mutableStateOf("")
    var current by mutableStateOf<AeoScope?>(null)
    var aeos by mutableStateOf<List<AeoRow>>(emptyList())
    var listLoading by mutableStateOf(false)
    var listMessage by mutableStateOf("Select a tehsil/wing to see eligible AEOs.")
    var prepared by mutableStateOf<List<Pair<Int, Int>>>(emptyList())
    var search by mutableStateOf("")
    var busy by mutableStateOf(false)
    var busyLabel by mutableStateOf("")

    // single AEO bill dialog
    var billOpen by mutableStateOf(false)
    var billAeo by mutableStateOf<AeoRow?>(null)
    var billTarget by mutableStateOf<AeoTarget?>(null)
    var billMonths by mutableStateOf<List<IaRow>>(emptyList())
    var billLoading by mutableStateOf(false)
    var billError by mutableStateOf<String?>(null)
    val billChecked = mutableStateListOf<String>()

    // bulk picker
    var bulkMode by mutableStateOf<String?>(null)
    var bulkTargets by mutableStateOf<List<AeoRow>>(emptyList())
    val bulkPersons = mutableStateListOf<String>()
    var bulkYear by mutableStateOf(0)
    val bulkMonths = mutableStateListOf<Int>()
    var bulkCumulative by mutableStateOf(true)

    // performance (single AEO or bulk step)
    var perfTarget by mutableStateOf<AeoTarget?>(null)
    var perfPre by mutableStateOf<PerfPreselect?>(null)
    var queueActive by mutableStateOf(false)
    var queueIndex by mutableStateOf(0)
    private var queueSteps: List<QStep> = emptyList()
    private var queueDownloaded = 0
    private val queueSkipped = ArrayList<String>()
    val queueTotal: Int get() = queueSteps.size
    val queueLabel: String get() = if (queueIndex < queueSteps.size) queueSteps[queueIndex].label else ""

    fun key(r: IaRow): String = r.year.toString() + "-" + r.month

    fun start() {
        scope.launch {
            try {
                val list = AeoBillApi.scopes(user.id, user.isAdmin, repo.accessToken())
                scopes = list
                if (list.isEmpty()) {
                    scopesState = "none"
                    scopesMessage = "No Budget Preparation has been completed for any tehsil/wing you're authorized for yet."
                } else {
                    scopesState = "ready"
                    if (list.size == 1) selectScope(list[0])
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                scopesState = "error"
                scopesMessage = "Could not load"
            }
        }
    }

    fun selectScope(s: AeoScope) {
        current = s
        prepared = emptyList()
        aeos = emptyList()
        listLoading = true
        scope.launch {
            try {
                val token = repo.accessToken()
                val r = AeoBillApi.eligibleAeos(user.id, s, token)
                aeos = r.first
                prepared = try { AeoBillApi.preparedMonths(user.id, s, token) } catch (e: Exception) { emptyList() }
                listMessage = if (r.first.isEmpty()) (if (r.second.isNotEmpty()) r.second else "No AEOs found for this tehsil/wing.") else ""
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                listMessage = e.message ?: "Could not load AEOs."
            }
            listLoading = false
        }
    }

    fun filtered(): List<AeoRow> {
        val kw = search.trim().lowercase()
        return aeos.filter { kw.isEmpty() || it.name.lowercase().contains(kw) || it.personalNo.lowercase().contains(kw) }
    }

    // ---- one AEO's bill ----

    fun openBill(a: AeoRow) {
        billOpen = true
        billAeo = a
        billTarget = null
        billMonths = emptyList()
        billError = null
        billLoading = true
        billChecked.clear()
        scope.launch {
            try {
                val token = repo.accessToken()
                val t = AeoBillApi.target(user.id, a, token)
                billTarget = t
                billMonths = AeoBillApi.pendingMonths(t, rate, token)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                billError = e.message ?: "Could not load profile."
            }
            billLoading = false
        }
    }

    fun closeBill() {
        billOpen = false
        billAeo = null
        billTarget = null
        billMonths = emptyList()
        billChecked.clear()
    }

    fun toggleBillMonth(r: IaRow) {
        val k = key(r)
        if (billChecked.contains(k)) billChecked.remove(k)
        else if (billChecked.size >= 4) toast(null, "You can pick at most 4 months for a Cumulative bill.")
        else billChecked.add(k)
    }

    fun billTotal(): Double = billMonths.filter { billChecked.contains(key(it)) }.fold(0.0) { a, r -> a + r.due }

    private suspend fun makeBill(t: AeoTarget, rows: List<IaRow>, token: String) {
        val claims = JSONArray()
        for (r in rows) {
            claims.put(JSONObject().put("month", r.month).put("year", r.year).put("allowance_rate", if (r.rate > 0.0) r.rate else rate).put("deduction", r.deduction).put("due", r.due))
        }
        val res = BillRenderer.render(activity, t.profileJson, claims.toString())
        withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(app, res.filename, "application/pdf", res.bytes) }
        AeoBillApi.markDownloadedAs(rows.filter { it.id > 0L }.map { it.id }, t.id, token)
    }

    fun downloadBill(rows: List<IaRow>, close: Boolean) {
        val t = billTarget ?: return
        if (busy || rows.isEmpty()) return
        busy = true
        busyLabel = "Generating…"
        scope.launch {
            try {
                makeBill(t, rows, repo.accessToken())
                toast("Bill downloaded.", null)
                if (close) closeBill()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(null, "Error generating bill: " + (e.message ?: "try again"))
            } finally {
                busy = false
                busyLabel = ""
            }
        }
    }

    // ---- bulk picker ----

    fun openBulk(mode: String) {
        val targets = filtered()
        if (targets.isEmpty()) {
            toast(null, if (mode == "bills") "No AEOs to download bills for." else "No AEOs to prepare performances for.")
            return
        }
        bulkMode = mode
        bulkTargets = targets
        bulkPersons.clear()
        bulkPersons.addAll(targets.map { it.id })
        bulkMonths.clear()
        bulkCumulative = true
        val years = prepared.map { it.first }.distinct().sortedDescending()
        bulkYear = years.firstOrNull() ?: 0
    }

    fun closeBulk() {
        bulkMode = null
    }

    fun bulkYears(): List<Int> = prepared.map { it.first }.distinct().sortedDescending()

    fun bulkMonthsForYear(): List<Int> = prepared.filter { it.first == bulkYear }.map { it.second }.sorted()

    fun bulkConfirm() {
        if (bulkPersons.isEmpty()) { toast(null, "Pick at least one person."); return }
        if (bulkMonths.isEmpty()) { toast(null, "Pick at least one month."); return }
        val mode = bulkMode ?: return
        val targets = bulkTargets.filter { bulkPersons.contains(it.id) }
        val year = bulkYear
        val months = bulkMonths.toList()
        val cumulative = bulkCumulative
        closeBulk()
        if (mode == "bills") runBulkBills(targets, year, months) else runBulkPerformance(targets, year, months, cumulative)
    }

    private fun runBulkBills(targets: List<AeoRow>, year: Int, months: List<Int>) {
        busy = true
        scope.launch {
            var files = 0
            var skipped = 0
            var failed = 0
            try {
                val token = repo.accessToken()
                for ((i, a) in targets.withIndex()) {
                    busyLabel = "Bills " + (i + 1) + "/" + targets.size + "…"
                    try {
                        val t = AeoBillApi.target(user.id, a, token)
                        val all = AeoBillApi.pendingMonths(t, rate, token)
                        val pick = all.filter { it.year == year && months.contains(it.month) }
                        if (pick.isEmpty()) { skipped++; continue }
                        var c = 0
                        while (c < pick.size) {
                            val chunk = pick.subList(c, minOf(c + 4, pick.size))
                            makeBill(t, chunk, token)
                            files++
                            delay(700)
                            c += 4
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        failed++
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failed++
            } finally {
                busy = false
                busyLabel = ""
                val parts = ArrayList<String>()
                parts.add(if (files > 0) "$files bill PDF(s) downloaded." else "Nothing to download for the selected person(s)/month(s).")
                if (skipped > 0) parts.add("$skipped AEO(s) had nothing pending for those months.")
                if (failed > 0) parts.add("$failed AEO(s) failed.")
                val text = parts.joinToString(" ")
                if (failed == 0) toast(text, null) else toast(null, text)
            }
        }
    }

    // ---- performance certificate: one AEO ----

    fun openPerformance(a: AeoRow) {
        if (busy) return
        busy = true
        busyLabel = "Loading…"
        scope.launch {
            try {
                perfTarget = AeoBillApi.target(user.id, a, repo.accessToken())
                perfPre = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(null, e.message ?: "Could not load this AEO's profile.")
            } finally {
                busy = false
                busyLabel = ""
            }
        }
    }

    fun closePerformance() {
        perfTarget = null
        perfPre = null
    }

    // ---- performance certificates: bulk run (one step at a time) ----

    private fun runBulkPerformance(targets: List<AeoRow>, year: Int, months: List<Int>, cumulative: Boolean) {
        busy = true
        busyLabel = "Preparing…"
        scope.launch {
            val steps = ArrayList<QStep>()
            val skipped = ArrayList<String>()
            try {
                val token = repo.accessToken()
                for (a in targets) {
                    try {
                        val t = AeoBillApi.target(user.id, a, token)
                        val all = AeoBillApi.pendingMonths(t, rate, token)
                        val match = all.filter { it.year == year && months.contains(it.month) }
                        val name = a.name.ifEmpty { a.personalNo.ifEmpty { a.id } }
                        if (match.isEmpty()) { skipped.add(name); continue }
                        if (cumulative) steps.add(QStep(t, match.map { Pair(it.year, it.month) }, name))
                        else for (m in match) steps.add(QStep(t, listOf(Pair(m.year, m.month)), name + " — " + AMONTHS[m.month - 1] + " " + m.year))
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        skipped.add(a.name.ifEmpty { a.personalNo.ifEmpty { a.id } })
                    }
                }
            } finally {
                busy = false
                busyLabel = ""
            }
            if (steps.isEmpty()) {
                toast(null, "No AEO had a prepared month among your selection." + (if (skipped.isNotEmpty()) " Skipped: " + skipped.joinToString(", ") + "." else ""))
                return@launch
            }
            queueSteps = steps
            queueSkipped.clear()
            queueSkipped.addAll(skipped)
            queueDownloaded = 0
            queueIndex = 0
            queueActive = true
            loadStep()
        }
    }

    private fun loadStep() {
        if (queueIndex >= queueSteps.size) { finishQueue(); return }
        val s = queueSteps[queueIndex]
        perfPre = PerfPreselect(s.pairs[0].first, s.pairs.map { it.second }, "")
        perfTarget = s.target
    }

    fun queueSaved() {
        queueDownloaded++
        queueIndex++
        loadStep()
    }

    fun queueSkip() {
        if (!queueActive) return
        queueSkipped.add(queueLabel.ifEmpty { "AEO" })
        queueIndex++
        loadStep()
    }

    fun queueCancel() {
        queueActive = false
        perfTarget = null
        perfPre = null
        toast("Bulk run cancelled. $queueDownloaded certificate(s) already downloaded were kept.", null)
    }

    private fun finishQueue() {
        queueActive = false
        perfTarget = null
        perfPre = null
        val parts = ArrayList<String>()
        parts.add(if (queueDownloaded > 0) "$queueDownloaded certificate(s) downloaded." else "Nothing downloaded.")
        if (queueSkipped.isNotEmpty()) parts.add("Skipped: " + queueSkipped.joinToString(", ") + ".")
        val text = "Bulk run complete — " + parts.joinToString(" ")
        if (queueDownloaded > 0) toast(text, null) else toast(null, text)
    }
}

/** AEO Bills & Performance tab — same sections, labels and buttons as the web portal's "AEO Bills & Performance" tab. */
@Composable
fun AeoBillsTab(user: UserProfile, d: IaData, vm: InspectionViewModel, activity: Activity?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as Application
    val ctl = remember(activity) {
        if (activity == null) null
        else AeoController(app, activity, scope, AuthRepository.get(app), user, d.rate) { m, e -> vm.toast(m, e) }
    }
    LaunchedEffect(ctl) { ctl?.start() }
    if (ctl == null) {
        Text("Open this screen from the app.", modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }

    val target = ctl.perfTarget
    if (target != null) {
        BackHandler(enabled = !ctl.queueActive) { ctl.closePerformance() }
        Column(Modifier.fillMaxSize()) {
            if (!ctl.queueActive) TextButton(onClick = { ctl.closePerformance() }) { Text("‹ Back to AEO list") }
            key(ctl.queueIndex, target.id) {
                val queue = if (ctl.queueActive) PerfQueueInfo(ctl.queueIndex + 1, ctl.queueTotal, ctl.queueLabel, { ctl.queueSkip() }, { ctl.queueCancel() }, { ctl.queueSaved() }) else null
                PerformanceTab(d, vm, activity, target, ctl.perfPre, queue)
            }
        }
        return
    }

    val shown = ctl.filtered()
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Box(Modifier.fillMaxWidth().background(Color(0xFFEFF6FF), RoundedCornerShape(10.dp)).padding(12.dp)) {
                Text(
                    "AEO Bills & Performance — generate/download an Inspection Allowance Bill, or prepare a Performance Certificate, on behalf of any AEO whose Budget Preparation has already been completed. Uses the exact same figures, calculations, KPI form, and PDF format as the AEO's own screens.",
                    fontSize = 12.sp, color = Color(0xFF1E40AF),
                )
            }
        }
        item {
            APanel {
                ALabel("Tehsil / Wing")
                when (ctl.scopesState) {
                    "loading" -> Text("Loading…", fontSize = 13.sp)
                    "error" -> Text(ctl.scopesMessage, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    "none" -> Text("No tehsil/wing available", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {
                        val labels = listOf("Select tehsil / wing…") + ctl.scopes.map { it.label }
                        val idx = ctl.current?.let { c -> ctl.scopes.indexOfFirst { it.tehsil == c.tehsil && it.wing == c.wing } + 1 } ?: 0
                        ADrop(labels, idx, Modifier.fillMaxWidth()) { if (it > 0) ctl.selectScope(ctl.scopes[it - 1]) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ctl.search, onValueChange = { ctl.search = it }, singleLine = true,
                    label = { Text("Search AEO (name or personal no.)") }, placeholder = { Text("Start typing…") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { ctl.openBulk("bills") }, enabled = !ctl.busy, modifier = Modifier.weight(1f)) {
                        Text(if (ctl.busy && ctl.busyLabel.startsWith("Bills")) ctl.busyLabel else "Download All Bills", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { ctl.openBulk("performance") }, enabled = !ctl.busy, modifier = Modifier.weight(1f)) {
                        Text("Download All Performances", fontSize = 12.sp)
                    }
                }
            }
        }
        if (ctl.listLoading) {
            item {
                Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.secondary)
                    Text("  Loading AEOs…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else if (ctl.listMessage.isNotEmpty() && ctl.aeos.isEmpty()) {
            item { Text(ctl.listMessage, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        } else if (shown.isEmpty()) {
            item { Text("No AEOs match \"" + ctl.search.trim().lowercase() + "\".", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        } else {
            items(shown, key = { it.id }) { a ->
                APanel {
                    Text(a.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Personal No.: " + a.personalNo, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Designation: " + a.designation, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Markaz: " + a.markaz, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { ctl.openBill(a) }, enabled = !ctl.busy) { Text("Download Bill", fontSize = 12.sp) }
                        OutlinedButton(onClick = { ctl.openPerformance(a) }, enabled = !ctl.busy) { Text("Download Performance", fontSize = 12.sp) }
                    }
                }
            }
        }
    }
    if (ctl.billOpen) BillDialog(ctl)
    if (ctl.bulkMode != null) BulkDialog(ctl)
}

@Composable
private fun BillDialog(ctl: AeoController) {
    val a = ctl.billAeo
    Dialog(onDismissRequest = { if (!ctl.busy) ctl.closeBill() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text("Download Bill", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                if (a != null) {
                    Text(a.name.ifEmpty { a.personalNo }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                    Text(a.designation + " · P.No " + a.personalNo + " · " + a.markaz, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Pick up to 4 months for a Cumulative bill, or download a single month Individually.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (ctl.billLoading) {
                        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.secondary)
                            Text("  Loading…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else if (ctl.billError != null) {
                        Text(ctl.billError ?: "", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    } else if (ctl.billMonths.isEmpty()) {
                        Text("No prepared months found for this AEO's tehsil/wing.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Center))
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Spacer(Modifier.width(44.dp))
                                    Text("Month", fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.3f))
                                    Text("Deduction", fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text("Due", fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                }
                            }
                            items(ctl.billMonths) { r ->
                                APanel {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = ctl.billChecked.contains(ctl.key(r)), onCheckedChange = { ctl.toggleBillMonth(r) })
                                        Text(AMONTHS[r.month - 1] + " " + r.year, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1.3f))
                                        Text(InspectionApi.money(r.deduction), fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        Text(InspectionApi.money(r.due), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ATEAL, modifier = Modifier.weight(1f))
                                    }
                                    TextButton(onClick = { ctl.downloadBill(listOf(r), false) }, enabled = !ctl.busy) { Text("Download Individually", fontSize = 12.sp) }
                                }
                            }
                        }
                    }
                }
                if (ctl.billChecked.isNotEmpty()) {
                    Text("Selected total: " + InspectionApi.money(ctl.billTotal()), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = ATEAL, modifier = Modifier.padding(vertical = 6.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { ctl.closeBill() }, enabled = !ctl.busy) { Text("Cancel") }
                    Button(
                        onClick = { ctl.downloadBill(ctl.billMonths.filter { ctl.billChecked.contains(ctl.key(it)) }, true) },
                        enabled = ctl.billChecked.isNotEmpty() && !ctl.busy, modifier = Modifier.weight(1f),
                    ) { Text(if (ctl.busy) "Generating…" else "Download Cumulative Bill") }
                }
            }
        }
    }
}

@Composable
private fun BulkDialog(ctl: AeoController) {
    val mode = ctl.bulkMode ?: return
    val years = ctl.bulkYears()
    Dialog(onDismissRequest = { ctl.closeBulk() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text(if (mode == "bills") "Bulk Download — Bills" else "Bulk Download — Performance Certificates", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(
                        if (years.isEmpty()) ctl.bulkTargets.size.toString() + " AEO(s) in the current list. No Budget Preparation has been completed for this tehsil/wing yet — nothing to pick."
                        else ctl.bulkTargets.size.toString() + " AEO(s) in the current list. Pick who and which month(s) to include — only these will be processed. Only months with a prepared budget are listed.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp),
                    )
                    if (mode == "performance") {
                        ALabel("Select Performance/Bill Type")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = ctl.bulkCumulative, onClick = { ctl.bulkCumulative = true })
                            Text("Cumulative — one certificate per AEO covering all selected months", fontSize = 12.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = !ctl.bulkCumulative, onClick = { ctl.bulkCumulative = false })
                            Text("Separate — one certificate per AEO per month", fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ALabel("Person(s)")
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { ctl.bulkPersons.clear(); ctl.bulkPersons.addAll(ctl.bulkTargets.map { it.id }) }) { Text("Select all", fontSize = 12.sp) }
                        Text("·")
                        TextButton(onClick = { ctl.bulkPersons.clear() }) { Text("Clear", fontSize = 12.sp) }
                    }
                    for (a in ctl.bulkTargets) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = ctl.bulkPersons.contains(a.id),
                                onCheckedChange = { if (it) ctl.bulkPersons.add(a.id) else ctl.bulkPersons.remove(a.id) },
                            )
                            Text((a.name.ifEmpty { "Unnamed" }) + " (P.No " + a.personalNo.ifEmpty { "—" } + ")", fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ALabel("Year")
                    if (years.isNotEmpty()) {
                        ADrop(years.map { it.toString() }, years.indexOf(ctl.bulkYear).coerceAtLeast(0), Modifier.width(120.dp)) {
                            ctl.bulkYear = years[it]
                            ctl.bulkMonths.clear()
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ALabel("Month(s)")
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { ctl.bulkMonths.clear(); ctl.bulkMonths.addAll(ctl.bulkMonthsForYear()) }) { Text("Select all", fontSize = 12.sp) }
                        Text("·")
                        TextButton(onClick = { ctl.bulkMonths.clear() }) { Text("Clear", fontSize = 12.sp) }
                    }
                    val monthsForYear = ctl.bulkMonthsForYear()
                    if (monthsForYear.isEmpty()) Text("No prepared months available.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (m in monthsForYear) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = ctl.bulkMonths.contains(m), onCheckedChange = { if (it) ctl.bulkMonths.add(m) else ctl.bulkMonths.remove(m) })
                            Text(AMONTHS[m - 1], fontSize = 12.sp)
                        }
                    }
                    Text(
                        "Files download separately (not zipped) so they're easy to open on any phone.", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(onClick = { ctl.closeBulk() }) { Text("Cancel") }
                    Button(onClick = { ctl.bulkConfirm() }, modifier = Modifier.weight(1f)) { Text("Continue") }
                }
            }
        }
    }
}

@Composable
private fun ALabel(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 2.dp))
}

@Composable
private fun ADrop(options: List<String>, selectedIndex: Int, modifier: Modifier, onPick: (Int) -> Unit) {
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
private fun APanel(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}
