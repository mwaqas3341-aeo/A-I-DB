package com.mwaqas.aidb.shell

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.OpenableColumns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.FundAccount
import com.mwaqas.aidb.shell.data.FundApi
import com.mwaqas.aidb.shell.data.FundArchive
import com.mwaqas.aidb.shell.data.FundImportDetail
import com.mwaqas.aidb.shell.data.FundImportParser
import com.mwaqas.aidb.shell.data.FundImportSummary
import com.mwaqas.aidb.shell.data.FundMonthRow
import com.mwaqas.aidb.shell.data.FundReceipts
import com.mwaqas.aidb.shell.data.FundSchool
import com.mwaqas.aidb.shell.data.FundTxn
import com.mwaqas.aidb.shell.data.FundYear
import com.mwaqas.aidb.shell.data.SchoolsExport
import com.mwaqas.aidb.shell.data.XlsxSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

private val FBLUE = Color(0xFF0369A1)
private val FTEAL = Color(0xFF0D9488)
private val FRED = Color(0xFFDC2626)
private val FGREEN = Color(0xFF16A34A)

/** What an edit dialog is changing. */
private class FundEdit(val title: String, val initial: String, val onSave: (Double) -> Unit)

/**
 * FUND Record Management — same flow as the web portal's js/fund.js: hub (NSB, FTF, Annual Archives), then per fund
 * the "My … Excel" downloads, Financial Year + school search, account details, summary, ledger tables with edits,
 * recent transactions, and the archives list. After every save the user's workbook and the Drive archive are
 * re-synced in the background, exactly like the web.
 */
private class FundController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val repo: AuthRepository,
    private val user: UserProfile,
    private val toast: (String?, String?) -> Unit,
) {
    val isAdmin = user.isAdmin
    val canEdit: Boolean get() = isAdmin || (user.accessType ?: "").equals("editor", ignoreCase = true)

    var view by mutableStateOf("hub")                  // hub | nsb | ftf | archives
    var years by mutableStateOf<List<FundYear>>(emptyList())
    var fy by mutableStateOf<FundYear?>(null)
    var emis by mutableStateOf("")
    var schoolName by mutableStateOf("")
    var search by mutableStateOf("")
    var schools by mutableStateOf<List<FundSchool>>(emptyList())
    var schoolsMeta by mutableStateOf("")
    var schoolsLoading by mutableStateOf(false)
    var accountInfo by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var account by mutableStateOf<FundAccount?>(null)
    var noAccount by mutableStateOf(false)
    var carryAmount by mutableStateOf(0.0)
    var openingInput by mutableStateOf("0")
    var months by mutableStateOf<List<FundMonthRow>>(emptyList())
    var receipts by mutableStateOf(FundReceipts(emptyMap(), 0.0, 0.0))
    var txns by mutableStateOf<List<FundTxn>>(emptyList())
    var loading by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var edit by mutableStateOf<FundEdit?>(null)
    var deleteId by mutableStateOf<String?>(null)
    var driveLabel by mutableStateOf("")
    var driveConnected by mutableStateOf(false)
    // archives
    var arcType by mutableStateOf("NSB")
    var arcYears by mutableStateOf<List<FundYear>>(emptyList())
    var arcBy by mutableStateOf<Map<String, FundArchive>>(emptyMap())
    var arcLoading by mutableStateOf(false)
    private var searchJob: Job? = null
    private val syncJobs = HashMap<String, Job>()

    val fundType: String get() = if (view == "nsb") "NSB" else "FTF"
    val fyLabel: String get() = fy?.label ?: ""

    fun open(v: String) {
        view = v
        if (v == "nsb" || v == "ftf") {
            loadYears()
            if (isAdmin && v == "nsb") refreshDrive()
        } else if (v == "archives") {
            loadArchives()
        }
    }

    fun back() {
        view = if (view == "hub") "hub" else "hub"
    }

    private suspend fun token() = repo.accessToken()

    private fun fail(e: Exception) {
        toast(null, e.message ?: "Something went wrong.")
    }

    fun loadYears() {
        scope.launch {
            try {
                val t = token()
                FundApi.ensureYears(t)
                val list = FundApi.years(t)
                years = list
                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                if (fy == null) fy = list.firstOrNull { it.start <= today && today <= it.end } ?: list.firstOrNull()
                if (isAdmin && schoolSearchTooShort()) { schools = emptyList(); schoolsMeta = "" } else runSearch(0)
                if (emis.isNotEmpty()) loadAccount()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e)
            }
        }
    }

    fun pickYear(y: FundYear) {
        fy = y
        if (emis.isNotEmpty()) loadAccount()
    }

    private fun schoolSearchTooShort(): Boolean = search.trim().length < 2

    fun onSearch(text: String) {
        search = text
        runSearch(250)
    }

    private fun runSearch(delayMs: Long) {
        searchJob?.cancel()
        if (isAdmin && schoolSearchTooShort()) {
            schools = emptyList()
            schoolsMeta = ""
            return
        }
        schoolsLoading = true
        searchJob = scope.launch {
            try {
                delay(delayMs)
                val r = FundApi.schools(search.trim(), token())
                schools = r
                schoolsMeta = if (r.isEmpty()) "" else r.size.toString() + " school" + (if (r.size == 1) "" else "s") + " — select one to open its " + (if (view == "nsb") "NSB" else "FTF") + " record"
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                schools = emptyList()
            }
            schoolsLoading = false
        }
    }

    fun selectSchool(s: FundSchool) {
        emis = s.emis
        schoolName = s.name
        loadAccount()
    }

    fun loadAccount() {
        val y = fy ?: return
        if (emis.isEmpty()) return
        loading = true
        scope.launch {
            try {
                val t = token()
                val nsb = view == "nsb"
                accountInfo = try { FundApi.accountInfo(nsb, emis, t) } catch (e: Exception) { emptyList() }
                val acc = FundApi.account(emis, fundType, y.id, t)
                if (acc == null) {
                    account = null
                    noAccount = true
                    carryAmount = FundApi.carryForward(emis, fundType, y.id, t)
                    openingInput = String.format(java.util.Locale.US, "%.0f", carryAmount)
                } else {
                    noAccount = false
                    account = acc
                    months = FundApi.monthlySummary(acc.id, t)
                    if (nsb) receipts = FundApi.receipts(emis, y.id, t)
                    txns = FundApi.transactions(acc.id, t)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e)
            }
            loading = false
        }
    }

    // ---- background syncs (fire and forget, like the web) ----
    private fun afterSave(fundType: String) {
        val y = fy ?: return
        scope.launch { try { FundApi.syncWorkbook(fundType, token()) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e } }
        val key = fundType + ":" + y.id
        syncJobs[key]?.cancel()
        syncJobs[key] = scope.launch {
            try {
                delay(2500)
                val msg = FundApi.generateArchive(fundType, y.id, token())
                if (msg.isNotEmpty()) toast(null, "Saved, but the $fundType Google Drive archive did not update ($msg). It will retry automatically.")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }

    // ---- writes ----
    fun startLedger() {
        val y = fy ?: return
        val opening = openingInput.trim().toDoubleOrNull()
        if (opening == null || opening < 0) { toast(null, "Enter a valid, non-negative opening balance."); return }
        busy = true
        scope.launch {
            try {
                FundApi.createAccount(emis, fundType, y.id, opening, user.id, token())
                toast("Ledger started with opening balance " + FundApi.money(opening) + ".", null)
                afterSave(fundType)
                loadAccount()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e)
            }
            busy = false
        }
    }

    fun askOpening(current: Double) {
        if (!canEdit) return
        edit = FundEdit("Correct the Opening Balance for " + schoolName + " (FY " + fyLabel + "):", fmtNum(current)) { amount ->
            save("Opening balance updated.") { acc -> FundApi.updateOpening(acc.id, amount, token()) }
        }
    }

    fun askMonthly(isIncome: Boolean, month: Int, current: Double) {
        val label = FundApi.monthLabel(month, fyLabel)
        edit = FundEdit((if (isIncome) "Total income for " else "Total expenses for ") + label + ":", if (current == 0.0) "" else fmtNum(current)) { amount ->
            val y = fy
            if (y != null) save("Saved.") { acc ->
                val msg = FundApi.setMonthlyTotal(isIncome, fundType, acc.id, emis, y.id, y.label, month, amount, user.id, token())
                if (msg.isNotEmpty()) throw Exception(msg)
            }
        }
    }

    fun askReceipt(quarter: Int?, incomeType: String, current: Double) {
        val label = if (incomeType == "quarterly") "Quarter $quarter" else if (incomeType == "other") "Any Other Income" else "Profit / Other Earnings"
        edit = FundEdit(label + " amount for FY " + fyLabel + ":", fmtNum(current)) { amount ->
            val y = fy
            if (y != null) save("Saved.") { acc -> FundApi.setReceipt(acc.id, emis, y.id, incomeType, quarter, amount, user.id, token()) }
        }
    }

    fun deleteTxn(id: String) {
        deleteId = null
        save("Transaction deleted.") { _ -> FundApi.deleteTransaction(id, token()) }
    }

    private fun save(okMessage: String, block: suspend (FundAccount) -> Unit) {
        val acc = account ?: run { toast(null, "Select a financial year and school first."); return }
        busy = true
        scope.launch {
            try {
                block(acc)
                toast(okMessage, null)
                afterSave(fundType)
                loadAccount()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e)
            }
            busy = false
        }
    }

    // ---- downloads ----
    private suspend fun saveBytes(name: String, bytes: ByteArray) {
        withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(app, name, SchoolsExport.XLSX_MIME, bytes) }
    }

    /** "This Year" (financialYear given) or "Full Workbook (All Years)" (empty), same as fundDownloadMyWorkbook(). */
    fun downloadMyWorkbook(fund: String, financialYear: String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val t = token()
                toast(if (financialYear.isEmpty()) "Syncing your workbook…" else "Preparing FY $financialYear file…", null)
                if (financialYear.isEmpty()) { try { FundApi.syncWorkbook(fund, t) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e } }
                val r = FundApi.downloadWorkbook(fund, financialYear, t)
                if (r.code !in 200..299) {
                    val m = try { org.json.JSONObject(String(r.bytes)).optString("message", "") } catch (e: Exception) { "" }
                    toast(null, m.ifBlank { "Could not download the file." })
                } else {
                    val name = if (financialYear.isNotEmpty()) "$fund FY $financialYear.xlsx" else "$fund.xlsx"
                    saveBytes(name, r.bytes)
                    toast("Download started. ($name saved to Downloads)", null)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(null, "Download failed — check your connection and try again.")
            }
            busy = false
        }
    }

    fun downloadTemplate(nsb: Boolean) {
        val headers = if (nsb) listOf("EMIS Code", "Financial Year (e.g. 2025-26)", "Q1", "Q2", "Q3", "Q4", "Any Other Income", "Profit / Other Earnings", "Opening Balance (optional)")
        else listOf("EMIS Code", "Financial Year (e.g. 2025-26)", "Month (1-12, calendar month)", "Income", "Expense", "Opening Balance (optional)")
        val sheet = XlsxSheet(if (nsb) "NSB Import" else "FTF Import")
        sheet.colWidths(headers.map { maxOf(14, minOf(30, it.length + 4)).toDouble() })
        for ((i, h) in headers.withIndex()) sheet.set(1, i + 1, h, com.mwaqas.aidb.shell.data.XStyle())
        scope.launch {
            try {
                saveBytes(if (nsb) "NSB_Fund_Import_Template.xlsx" else "FTF_Fund_Import_Template.xlsx", sheet.toBytes())
                toast("Template saved to Downloads.", null)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e)
            }
        }
    }

    fun refreshDrive() {
        scope.launch {
            try {
                val r = com.mwaqas.aidb.shell.auth.AuthApi.get("fund_google_connection?select=google_email&id=eq.1&limit=1", token())
                val a = if (r.code in 200..299) org.json.JSONArray(r.body) else org.json.JSONArray()
                val email = if (a.length() > 0) a.getJSONObject(0).optString("google_email", "") else ""
                driveConnected = email.isNotEmpty()
                driveLabel = if (email.isNotEmpty()) "Connected: $email" else "Not connected"
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }

    // ---- bulk Excel import (admin) ----
    var importOpen by mutableStateOf(false)
    var importNsb by mutableStateOf(true)
    var importFile by mutableStateOf("")
    var importRows by mutableStateOf<List<Map<String, String>>>(emptyList())
    var importIssues by mutableStateOf<List<String>>(emptyList())
    var importRunning by mutableStateOf(false)
    var importProgress by mutableStateOf("")
    var importSummary by mutableStateOf<FundImportSummary?>(null)

    fun openImport(nsb: Boolean) {
        importNsb = nsb
        importFile = ""
        importRows = emptyList()
        importIssues = emptyList()
        importProgress = ""
        importSummary = null
        importOpen = true
    }

    fun closeImport() {
        if (!importRunning) importOpen = false
    }

    fun onImportFile(uri: Uri) {
        if (importRunning) return
        scope.launch {
            try {
                val got = withContext(Dispatchers.IO) {
                    var n = "file"
                    val cur = app.contentResolver.query(uri, null, null, null, null)
                    if (cur != null) {
                        cur.use {
                            if (it.moveToFirst()) {
                                val ix = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (ix >= 0) n = it.getString(ix) ?: n
                            }
                        }
                    }
                    val b = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("Could not open the file.")
                    Pair(n, b)
                }
                val parsed = FundImportParser.parse(importNsb, FundImportParser.readTable(got.second))
                if (parsed.rows.isEmpty()) {
                    toast(null, "That file has no data rows.")
                } else {
                    importFile = got.first
                    importRows = parsed.rows
                    importIssues = parsed.issues
                    importSummary = null
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(null, "Could not read that file: " + (e.message ?: "unknown error"))
            }
        }
    }

    /** "Import Now": sends the rows in chunks of 250, then shows the summary and refreshes the archives. */
    fun runImport() {
        val rows = importRows
        if (rows.isEmpty() || importRunning) return
        importRunning = true
        val type = if (importNsb) "NSB" else "FTF"
        scope.launch {
            var imported = 0
            var skipped = 0
            var failed = 0
            val details = ArrayList<FundImportDetail>()
            val yearLabels = LinkedHashSet<String>()
            try {
                var i = 0
                while (i < rows.size) {
                    val end = minOf(i + 250, rows.size)
                    val chunk = rows.subList(i, end)
                    importProgress = "Importing… " + i + " / " + rows.size
                    val res = FundApi.bulkImport(type, chunk, token())
                    if (res.error.isNotEmpty()) {
                        failed += chunk.size
                        for ((k, r) in chunk.withIndex()) details.add(FundImportDetail(i + k + 1, r["emis_code"] ?: "", "failed", res.error))
                    } else {
                        imported += res.imported
                        skipped += res.skipped
                        failed += res.failed
                        for (d in res.details) {
                            val g = d.copy(row = i + d.row)
                            details.add(g)
                            if (g.status == "imported") {
                                val label = rows.getOrNull(g.row - 1)?.get("financial_year") ?: ""
                                if (label.isNotEmpty()) yearLabels.add(label)
                            }
                        }
                    }
                    i = end
                }
                importSummary = FundImportSummary(rows.size, imported, skipped, failed, details.filter { it.status != "imported" })
                val text = "Import finished — $imported imported/updated, $skipped skipped, $failed failed."
                if (failed == 0) toast(text, null) else toast(null, text)
                if (imported > 0) {
                    try {
                        val t = token()
                        FundApi.syncWorkbook(type, t)
                        for (id in FundApi.yearIds(yearLabels.toList(), t)) {
                            scope.launch {
                                try { FundApi.generateArchive(type, id, token()) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e }
                            }
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                    }
                }
                if (emis.isNotEmpty() && (view == "nsb" || view == "ftf")) loadAccount()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e)
            }
            importProgress = ""
            importRunning = false
        }
    }

    // ---- archives ----
    fun pickArchiveType(t: String) {
        arcType = t
        loadArchives()
    }

    fun loadArchives() {
        arcLoading = true
        scope.launch {
            try {
                val r = FundApi.archives(arcType, token())
                arcYears = r.first
                arcBy = r.second
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                fail(e)
            }
            arcLoading = false
        }
    }

    fun downloadArchive(a: FundArchive) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                toast("Preparing download…", null)
                val r = FundApi.downloadArchive(a.id, token())
                if (r.code !in 200..299) {
                    val m = try { org.json.JSONObject(String(r.bytes)).optString("message", "") } catch (e: Exception) { "" }
                    toast(null, m.ifBlank { "Could not download the archive." })
                } else {
                    val disp = r.headers["content-disposition"] ?: ""
                    val m = Regex("filename=\"([^\"]+)\"").find(disp)
                    val name = if (m != null) m.groupValues[1] else arcType + "_archive.xlsx"
                    saveBytes(name, r.bytes)
                    toast("Archive saved to Downloads ($name).", null)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(null, e.message ?: "Download failed.")
            }
            busy = false
        }
    }

    fun fmtNum(v: Double): String = if (v == Math.floor(v)) String.format(java.util.Locale.US, "%.0f", v) else v.toString()
}

/** FUND Record Management screen. */
@Composable
fun FundScreen(user: UserProfile, vm: InspectionViewModel, openWeb: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as Application
    var note by remember { mutableStateOf<Pair<String?, String?>>(Pair(null, null)) }
    val c = remember { FundController(app, scope, AuthRepository.get(app), user) { m, e -> note = Pair(m, e) } }
    BackHandler(enabled = c.view != "hub") { c.back() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> if (uri != null) c.onImportFile(uri) }

    Column(Modifier.fillMaxSize()) {
        val noteText = note.second ?: note.first
        if (noteText != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(noteText, fontSize = 13.sp, color = if (note.second != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                TextButton(onClick = { note = Pair(null, null) }) { Text("OK") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (c.view) {
                "hub" -> FundHub(c)
                "archives" -> ArchivesView(c, ctx)
                else -> FundView(c, openWeb)
            }
        }
    }

    val ed = c.edit
    if (ed != null) {
        var text by remember(ed) { mutableStateOf(ed.initial) }
        AlertDialog(
            onDismissRequest = { c.edit = null },
            title = { Text(ed.title, fontSize = 15.sp) },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.filter { ch -> ch.isDigit() || ch == '.' } }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = text.trim().toDoubleOrNull()
                    if (v == null || v < 0) note = Pair(null, "Enter a valid, non-negative amount.")
                    else { c.edit = null; ed.onSave(v) }
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { c.edit = null }) { Text("Cancel") } },
        )
    }
    if (c.importOpen) ImportDialog(c) { picker.launch(arrayOf("*/*")) }
    val del = c.deleteId
    if (del != null) {
        AlertDialog(
            onDismissRequest = { c.deleteId = null },
            text = { Text("Delete this transaction? This cannot be undone.") },
            confirmButton = { TextButton(onClick = { c.deleteTxn(del) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { c.deleteId = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun FundHub(c: FundController) {
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("FUND Record Management", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = FBLUE) }
        item { HubCard("NSB", "Quarterly income, monthly expenses & official file uploads", FBLUE) { c.open("nsb") } }
        item { HubCard("FTF", "Monthly income & expense ledger per school", FTEAL) { c.open("ftf") } }
        item { HubCard("Annual Archives", "Consolidated NSB & FTF workbooks — kept automatically in sync with Google Drive after every save", Color(0xFF7C3AED)) { c.open("archives") } }
    }
}

@Composable
private fun HubCard(title: String, desc: String, color: Color, onClick: () -> Unit) {
    FPanel(Modifier.clickable { onClick() }) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = color)
        Text(desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        Text("Open ›", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun FundView(c: FundController, openWeb: (String?) -> Unit) {
    val nsb = c.view == "nsb"
    val fundName = if (nsb) "NSB" else "FTF"
    var wbYear by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(c.years) { if (wbYear.isEmpty() && c.years.isNotEmpty()) wbYear = c.years[0].label }

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onClick = { c.back() }) { Text("‹ Back to FUND Menu") }
            Text(if (nsb) "NSB Fund" else "FTF Fund", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = if (nsb) FBLUE else FTEAL)
        }
        item {
            FPanel {
                Text("My $fundName Excel — all schools in my jurisdiction", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("Kept in sync automatically once a day; Download always fetches your latest saved values.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                FDrop(c.years.map { it.label }, c.years.indexOfFirst { it.label == wbYear }.coerceAtLeast(0), Modifier.width(150.dp)) { wbYear = c.years[it].label }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.downloadMyWorkbook(fundName, wbYear) }, enabled = !c.busy && wbYear.isNotEmpty()) { Text("This Year", fontSize = 12.sp) }
                    Button(onClick = { c.downloadMyWorkbook(fundName, "") }, enabled = !c.busy) { Text("Full Workbook (All Years)", fontSize = 12.sp) }
                }
            }
        }
        item {
            FPanel {
                FLabel("Financial Year")
                FDrop(c.years.map { it.label }.ifEmpty { listOf("No financial years yet") }, c.years.indexOfFirst { it.id == c.fy?.id }.coerceAtLeast(0), Modifier.fillMaxWidth()) { if (c.years.isNotEmpty()) c.pickYear(c.years[it]) }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = c.search, onValueChange = { c.onSearch(it) }, singleLine = true,
                    label = { Text("School (name or EMIS)") }, placeholder = { Text("Start typing a school name or EMIS…") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            if (c.isAdmin && c.search.trim().length < 2) Text("Type at least 2 characters to search schools.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            else if (c.schoolsLoading) Text("Loading…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            else if (c.schools.isEmpty()) Text("No matching school in your jurisdiction.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            else Text(c.schoolsMeta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
        }
        if (!c.schoolsLoading) {
            for (s in c.schools) {
                item(key = "s" + s.emis) {
                    val sel = c.emis == s.emis
                    Column(
                        Modifier.fillMaxWidth().background(if (sel) Color(0xFFE0F2FE) else MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                            .border(if (sel) 2.dp else 1.dp, if (sel) FBLUE else Color(0xFFCBD5E1), RoundedCornerShape(10.dp)).clickable { c.selectSchool(s) }.padding(12.dp),
                    ) {
                        Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("EMIS " + s.emis + " · " + s.tehsil + ", " + s.district, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (c.isAdmin) {
            item {
                FPanel {
                    if (nsb) {
                        Text("FUND Google Drive Connection", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Used to store the automatically-generated yearly archive workbooks and every user's jurisdiction workbook.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (c.driveLabel.isEmpty()) "…" else c.driveLabel, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = if (c.driveConnected) FGREEN else FRED, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { openWeb("fund-nsb") }) { Text(if (c.driveConnected) "Reconnect" else "Connect Google Drive", fontSize = 12.sp) }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(if (nsb) "Bulk NSB Excel Import (Admin only)" else "Bulk FTF Excel Import (Admin only)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        if (nsb) "Download the template, fill in Q1–Q4 / Other Income / Profit for as many schools and years as needed, then upload."
                        else "Download the template, fill in monthly Income / Expense totals for as many schools and years as needed, then upload.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { c.downloadTemplate(nsb) }) { Text(if (nsb) "Download NSB Template" else "Download FTF Template", fontSize = 12.sp) }
                        Button(onClick = { c.openImport(nsb) }) { Text(if (nsb) "Upload NSB Excel" else "Upload FTF Excel", fontSize = 12.sp) }
                    }
                }
            }
        }
        if (c.emis.isNotEmpty()) {
            if (c.loading) {
                item { Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp) } }
            } else if (c.noAccount) {
                item { NoAccountPanel(c, fundName) }
            } else if (c.account != null) {
                accountItems(c, nsb)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.accountItems(c: FundController, nsb: Boolean) {
    val acc = c.account ?: return
    val ms = c.months.associateBy { it.month }
    val rc = c.receipts
    val totalExpenses = c.months.fold(0.0) { a, r -> a + r.expenses }
    val totalIncome = if (nsb) (1..4).fold(0.0) { a, q -> a + (rc.quarters[q] ?: 0.0) } + rc.other + rc.profit else c.months.fold(0.0) { a, r -> a + r.income }
    val closing = if (nsb) acc.opening + totalIncome - totalExpenses else (ms[6]?.closing ?: acc.opening)

    if (c.accountInfo.isNotEmpty()) {
        item {
            FPanel {
                Text((if (nsb) "NSB" else "FTF") + " Account Details", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                for ((label, value) in c.accountInfo) {
                    Text(label.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (value.isEmpty()) "Not on file" else value, fontSize = 13.sp, fontWeight = if (value.isEmpty()) FontWeight.Normal else FontWeight.Bold, color = if (value.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
        }
    }
    item {
        FPanel {
            Row {
                Column(Modifier.weight(1f)) { SmallLabel("EMIS Code"); Text(c.emis, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                Column(Modifier.weight(2f)) { SmallLabel("School Name"); Text(c.schoolName, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                Column(Modifier.weight(1f)) { SmallLabel("Financial Year"); Text(c.fyLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(10.dp))
            SummaryRow("Opening Balance", FundApi.money(acc.opening), Color(0xFF64748B), if (c.canEdit) { { c.askOpening(acc.opening) } } else null)
            SummaryRow("Total Income", FundApi.money(totalIncome), FGREEN, null)
            SummaryRow("Total Expenses", FundApi.money(totalExpenses), FRED, null)
            SummaryRow(if (nsb) "Closing Balance" else "Total Remaining", FundApi.money(closing), FBLUE, null)
        }
    }
    if (nsb) {
        item {
            FPanel {
                Text("Quarterly Income Summary", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                LedgerRow("Balance as on 1 July", FundApi.money(acc.opening), if (c.canEdit) { { c.askOpening(acc.opening) } } else null)
                for (q in 1..4) LedgerRow("Quarter $q", FundApi.money(rc.quarters[q] ?: 0.0), if (c.canEdit) { { c.askReceipt(q, "quarterly", rc.quarters[q] ?: 0.0) } } else null)
                LedgerRow("Any Other Income", FundApi.money(rc.other), if (c.canEdit) { { c.askReceipt(null, "other", rc.other) } } else null)
                LedgerRow("Profit / Other Earnings", FundApi.money(rc.profit), if (c.canEdit) { { c.askReceipt(null, "profit", rc.profit) } } else null)
                LedgerRow("Total Income", FundApi.money(totalIncome), null, bold = true)
                LedgerRow("Total Expenses", FundApi.money(totalExpenses), null, color = FRED)
                LedgerRow("Closing Balance", FundApi.money(closing), null, bold = true)
                if (!c.canEdit) Text("Quarterly figures are managed by Admin or an authorized Editor for your jurisdiction.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        }
        item {
            FPanel {
                Text("Monthly Expenses", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("Entered as one total per month — click the pencil next to a month's figure to set or update it.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
                for (m in FundApi.FISCAL_MONTHS) {
                    val r = ms[m]
                    LedgerRow(FundApi.monthLabel(m, c.fyLabel), if (r != null) FundApi.money(r.expenses) else "Rs 0", { c.askMonthly(false, m, r?.expenses ?: 0.0) }, color = FRED)
                }
            }
        }
    } else {
        item {
            FPanel {
                Text("Monthly Ledger (July → June)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("Expenses are entered as one total per month — click the pencil next to a month's expense figure below to set or update it.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    Row { Hd("Month", 120); Hd("Opening", 90); Hd("Income", 120); Hd("Expenses", 120); Hd("Closing", 90) }
                    for (m in FundApi.FISCAL_MONTHS) {
                        val r = ms[m]
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cell(FundApi.monthLabel(m, c.fyLabel), 120, bold = true)
                            Cell(if (r != null) FundApi.money(r.opening) else "—", 90)
                            Row(Modifier.width(120.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (r != null) FundApi.money(r.income) else "Rs 0", fontSize = 12.sp, color = FGREEN)
                                TextButton(onClick = { c.askMonthly(true, m, r?.income ?: 0.0) }, contentPadding = PaddingValues(4.dp)) { Text("✎", fontSize = 12.sp) }
                            }
                            Row(Modifier.width(120.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (r != null) FundApi.money(r.expenses) else "Rs 0", fontSize = 12.sp, color = FRED)
                                TextButton(onClick = { c.askMonthly(false, m, r?.expenses ?: 0.0) }, contentPadding = PaddingValues(4.dp)) { Text("✎", fontSize = 12.sp) }
                            }
                            Cell(if (r != null) FundApi.money(r.closing) else "—", 90, bold = true)
                        }
                    }
                }
            }
        }
    }
    item {
        FPanel {
            Text("Recent Transactions", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            if (c.txns.isEmpty()) Text("No transactions yet.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Column(Modifier.horizontalScroll(rememberScrollState())) {
                Row { Hd("Date", 90); Hd("Type", 70); Hd("Category", 150); Hd("Description", 140); Hd("Ref#", 90); Hd("Amount", 100); if (c.isAdmin) Hd("", 60) }
                for (t in c.txns) {
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cell(t.date, 90)
                        Text(t.type, fontSize = 12.sp, color = if (t.type == "income") FGREEN else FRED, modifier = Modifier.width(70.dp))
                        Cell(t.incomeCategory.ifEmpty { if (t.type == "expense") "Total Monthly Expense" else "" }, 150)
                        Cell(t.description, 140)
                        Cell(t.ref, 90)
                        Cell(FundApi.money(t.amount), 100, bold = true)
                        if (c.isAdmin) TextButton(onClick = { c.deleteId = t.id }, contentPadding = PaddingValues(4.dp), modifier = Modifier.width(60.dp)) { Text("Delete", fontSize = 11.sp, color = FRED) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoAccountPanel(c: FundController, fundName: String) {
    FPanel {
        Text("No $fundName account yet for ${c.schoolName} in FY ${c.fyLabel}.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Text(
            if (c.carryAmount != 0.0) "Carried forward from the previous year's closing balance: " + FundApi.money(c.carryAmount) + ". Adjust below if it needs correcting."
            else "No earlier year is on record for this school — enter the correct balance as on 1 July " + c.fyLabel.split("-")[0] + " below (leave at 0 only if it's genuinely zero).",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (c.canEdit) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = c.openingInput, onValueChange = { c.openingInput = it.filter { ch -> ch.isDigit() || ch == '.' } }, singleLine = true,
                label = { Text("Opening Balance (as on 1 July)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { c.startLedger() }, enabled = !c.busy, modifier = Modifier.fillMaxWidth()) { Text("Start Ledger for FY " + c.fyLabel) }
    }
}

@Composable
private fun ArchivesView(c: FundController, ctx: Context) {
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onClick = { c.back() }) { Text("‹ Back to FUND Menu") }
            Text("Annual Archives", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Color(0xFF7C3AED))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (c.arcType == "NSB") Button(onClick = { c.pickArchiveType("NSB") }) { Text("NSB") } else OutlinedButton(onClick = { c.pickArchiveType("NSB") }) { Text("NSB") }
                if (c.arcType == "FTF") Button(onClick = { c.pickArchiveType("FTF") }) { Text("FTF") } else OutlinedButton(onClick = { c.pickArchiveType("FTF") }) { Text("FTF") }
            }
        }
        if (c.arcLoading) item { Text("Loading…", fontSize = 13.sp) }
        else if (c.arcYears.isEmpty()) item { Text("No financial years set up yet.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else {
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            for (y in c.arcYears) {
                item(key = "a" + y.id) {
                    val a = c.arcBy[y.id]
                    val active = y.end >= today
                    val status = a?.status?.ifEmpty { null } ?: (if (active) "not synced yet" else "pending")
                    FPanel {
                        Text(y.label + (if (active) " (active)" else ""), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Status: " + status.replaceFirstChar { it.uppercase() } + (if (a != null && a.status == "failed" && a.error.isNotEmpty()) " (${a.error})" else ""), fontSize = 12.sp, color = if (status == "completed") FGREEN else if (status == "failed") FRED else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Schools: " + (a?.schools?.ifEmpty { null } ?: "—"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Last Synced: " + (a?.generatedAt?.ifEmpty { null } ?: "—"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (a != null && a.status == "completed") {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                                Button(onClick = { c.downloadArchive(a) }, enabled = !c.busy) { Text("Download as Excel", fontSize = 12.sp) }
                                if (a.driveUrl.isNotEmpty()) OutlinedButton(onClick = {
                                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.driveUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                                }) { Text("View in Google Drive", fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, color: Color, onEdit: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(34.dp).background(color))
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            SmallLabel(label)
            Text(value, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
        }
        if (onEdit != null) TextButton(onClick = onEdit) { Text("✎ Edit", fontSize = 12.sp) }
    }
}

@Composable
private fun LedgerRow(label: String, value: String, onEdit: (() -> Unit)?, bold: Boolean = false, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold, color = color)
        if (onEdit != null) TextButton(onClick = onEdit, contentPadding = PaddingValues(6.dp)) { Text("✎", fontSize = 13.sp) } else Spacer(Modifier.width(36.dp))
    }
}

@Composable
private fun SmallLabel(text: String) {
    Text(text.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Hd(text: String, w: Int) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(w.dp))
}

@Composable
private fun Cell(text: String, w: Int, bold: Boolean = false) {
    Text(text, fontSize = 12.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.width(w.dp))
}

@Composable
private fun FLabel(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 2.dp))
}

@Composable
private fun FDrop(options: List<String>, selectedIndex: Int, modifier: Modifier, onPick: (Int) -> Unit) {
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
private fun FPanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
private fun ImportDialog(c: FundController, onPick: () -> Unit) {
    val nsb = c.importNsb
    val cols = if (nsb) FundImportParser.NSB_PREVIEW_COLUMNS else FundImportParser.FTF_PREVIEW_COLUMNS
    val summary = c.importSummary
    Dialog(onDismissRequest = { c.closeImport() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(FBLUE).padding(14.dp)) {
                    Text("Bulk " + (if (nsb) "NSB" else "FTF") + " Excel Import", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text(
                            if (nsb) "Download the template, fill in EMIS Code + Financial Year for each school, and any of Q1–Q4 / Other Income / Profit / Opening Balance you want to set. Leave a cell blank to leave that figure untouched — it will never be overwritten with 0."
                            else "Download the template, fill in EMIS Code + Financial Year + Month (1–12) for each school-month, and Income / Expense / Opening Balance you want to set. Leave a cell blank to leave that figure untouched — it will never be overwritten with 0.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { c.downloadTemplate(nsb) }) { Text("Download Excel Template", fontSize = 12.sp) }
                            Button(onClick = onPick, enabled = !c.importRunning) { Text(if (c.importFile.isEmpty()) "Choose file" else "Change file", fontSize = 12.sp) }
                        }
                    }
                    if (c.importFile.isNotEmpty() && summary == null) {
                        item {
                            FPanel {
                                val n = c.importRows.size
                                Text(n.toString() + " row" + (if (n == 1) "" else "s") + " loaded from \"" + c.importFile + "\".", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                if (c.importIssues.isNotEmpty()) {
                                    Text(c.importIssues.joinToString(" ") + " — fix the file and re-upload before importing.", fontSize = 12.sp, color = FRED, modifier = Modifier.padding(top = 4.dp))
                                }
                                Spacer(Modifier.height(8.dp))
                                Column(Modifier.horizontalScroll(rememberScrollState())) {
                                    Row { for (k in cols) Hd(k, 110) }
                                    for (r in c.importRows.take(10)) {
                                        Row(Modifier.padding(vertical = 2.dp)) { for (k in cols) Cell(r[k] ?: "", 110) }
                                    }
                                }
                                if (n > 10) Text("…and " + (n - 10) + " more row(s)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                    if (c.importRunning) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                                Text("  " + c.importProgress, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (summary != null) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SummaryCard("Total Rows", summary.total, Color(0xFF64748B), Modifier.weight(1f))
                                SummaryCard("Imported / Updated", summary.imported, FGREEN, Modifier.weight(1f))
                                SummaryCard("Skipped", summary.skipped, Color(0xFFD97706), Modifier.weight(1f))
                                SummaryCard("Failed", summary.failed, FRED, Modifier.weight(1f))
                            }
                        }
                        if (summary.notable.isEmpty()) {
                            item { Text("Every row imported cleanly — nothing skipped or failed.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        } else {
                            item { Text("Row · EMIS · Status · Reason", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            for (d in summary.notable) {
                                item {
                                    Column(Modifier.fillMaxWidth()) {
                                        Row {
                                            Text(d.row.toString() + " · " + (if (d.emis.isEmpty()) "—" else d.emis) + " · ", fontSize = 12.sp)
                                            Text(d.status.replaceFirstChar { it.uppercase() }, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (d.status == "skipped") Color(0xFFD97706) else FRED)
                                        }
                                        if (d.reason.isNotEmpty()) Text(d.reason, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { c.closeImport() }, enabled = !c.importRunning, modifier = Modifier.weight(1f)) { Text("Close") }
                    if (c.importRows.isNotEmpty() && c.importIssues.isEmpty() && summary == null) {
                        Button(onClick = { c.runImport() }, enabled = !c.importRunning, modifier = Modifier.weight(1f)) { Text("Import Now") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(label: String, value: Int, color: Color, modifier: Modifier) {
    Column(modifier.border(1.dp, Color(0xFFCBD5E1), RoundedCornerShape(8.dp)).padding(8.dp)) {
        SmallLabel(label)
        Text(value.toString(), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = color)
    }
}
