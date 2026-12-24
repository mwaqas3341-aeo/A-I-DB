package com.mwaqas.aidb.shell

import android.app.Application
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.mwaqas.aidb.shell.data.HrApi
import com.mwaqas.aidb.shell.data.HrExport
import com.mwaqas.aidb.shell.data.HrExtras
import com.mwaqas.aidb.shell.data.HrSchool
import com.mwaqas.aidb.shell.data.HrSheet
import com.mwaqas.aidb.shell.data.HrPlaceName
import com.mwaqas.aidb.shell.data.HrResult
import com.mwaqas.aidb.shell.data.HrSchoolHit
import com.mwaqas.aidb.shell.data.HrStaff
import com.mwaqas.aidb.shell.data.HrTableData
import com.mwaqas.aidb.shell.data.PlainXlsx
import com.mwaqas.aidb.shell.data.SneFilters
import com.mwaqas.aidb.shell.data.SneReport
import com.mwaqas.aidb.shell.data.SchoolsExport
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.Calendar

/** A yes/no question shown before a change is made. */
private class HrConfirm(val title: String, val text: String, val yes: String, val run: () -> Unit)

private val HBLUE = Color(0xFF2563EB)
private val HAMBER = Color(0xFFD97706)
private val HRED = Color(0xFFDC2626)
private val HGREEN = Color(0xFF059669)

/**
 * Staff Statement (HR), read-only first: the web's sheets, filters (District / Wing / Tehsil / Markaz / EMIS / keyword),
 * summary cards, record list and View Details. Staff tables are read through the hr-gateway edge function like the web.
 */
private class HrController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val repo: AuthRepository,
    private val user: UserProfile,
    private val toast: (String?, String?) -> Unit,
) {
    val lock = HrApi.lockFor(user)

    var sheet by mutableStateOf(HrApi.SHEETS[0])
    var schools by mutableStateOf<List<HrSchool>>(emptyList())
    var schoolsStatus by mutableStateOf("loading")      // loading | ready | error
    var schoolsError by mutableStateOf("")
    var fDistrict by mutableStateOf("")
    var fWing by mutableStateOf("")
    var fTehsil by mutableStateOf("")
    var fMarkaz by mutableStateOf("")
    var fEmis by mutableStateOf("")
    var fKeyword by mutableStateOf("")
    var pageSize by mutableStateOf(50)
    var page by mutableStateOf(1)
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var results by mutableStateOf<List<HrStaff>>(emptyList())
    var retiring by mutableStateOf<List<Pair<HrStaff, Calendar>>>(emptyList())
    var noHead by mutableStateOf<List<HrSchool>>(emptyList())
    var headCount by mutableStateOf(0)
    var awaitingCount by mutableStateOf<Int?>(null)
    var tdCount by mutableStateOf<Int?>(null)
    var detail by mutableStateOf<HrStaff?>(null)
    var tableRows by mutableStateOf<List<Map<String, String>>>(emptyList())
    var tableHeaders by mutableStateOf<List<String>>(emptyList())
    var tableDetail by mutableStateOf<Map<String, String>?>(null)
    var panel by mutableStateOf("")                      // "" | retiring | nohead

    private val cache = HashMap<String, List<HrStaff>>()
    private val tableCache = HashMap<String, HrTableData>()

    private suspend fun token() = repo.accessToken()

    private fun fail(e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        toast(null, e.message ?: "Something went wrong.")
    }

    // ---- dropdown options (each level narrows the next, like the web) ----
    fun districts(): List<String> = schools.map { it.d }.filter { it.isNotEmpty() }.distinct().sorted()
    fun wings(): List<String> = schools.filter { fDistrict.isEmpty() || it.d == fDistrict }.map { it.w }.filter { it.isNotEmpty() }.distinct().sorted()
    fun tehsils(): List<String> = schools.filter { (fDistrict.isEmpty() || it.d == fDistrict) && (fWing.isEmpty() || it.w == fWing) }
        .map { it.t }.filter { it.isNotEmpty() }.distinct().sorted()
    fun markazes(): List<String> = schools.filter { (fDistrict.isEmpty() || it.d == fDistrict) && (fWing.isEmpty() || it.w == fWing) && (fTehsil.isEmpty() || it.t == fTehsil) }
        .map { it.m }.filter { it.isNotEmpty() }.distinct().sorted()

    fun pickDistrict(v: String) { fDistrict = v; fWing = ""; fTehsil = ""; fMarkaz = "" }
    fun pickWing(v: String) { fWing = v; fTehsil = ""; fMarkaz = "" }
    fun pickTehsil(v: String) { fTehsil = v; fMarkaz = "" }

    /** Start the dropdowns at the user's own posting, like the web's convenience preselect. */
    private fun preselect() {
        fDistrict = ""; fWing = ""; fTehsil = ""; fMarkaz = ""
        if (user.isAdmin) return
        val d = (user.district ?: "").trim()
        if (d.isNotEmpty() && d in districts()) {
            fDistrict = d
            val w = (user.wing ?: "").trim()
            if (w.isNotEmpty() && w in wings()) {
                fWing = w
                val t = (user.tehsil ?: "").trim()
                if (t.isNotEmpty() && t in tehsils()) {
                    fTehsil = t
                    val m = (user.markaz ?: "").trim()
                    if (m.isNotEmpty() && m in markazes()) fMarkaz = m
                }
            }
        }
    }

    fun loadSchools() {
        schoolsStatus = "loading"
        scope.launch {
            try {
                schools = HrApi.schools(user, token())
                schoolsStatus = "ready"
                preselect()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                schoolsStatus = "error"
                schoolsError = "Could not load the school list — your connection may be too slow or unstable right now."
            }
        }
    }

    fun loadCounts() {
        scope.launch {
            try {
                val c = HrApi.counts(token())
                awaitingCount = c.first
                tdCount = c.second
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }

    fun pickSheet(s: HrSheet) {
        sheet = s
        clear()
    }

    fun openSheet(key: String) {
        val s = HrApi.SHEETS.firstOrNull { it.key == key } ?: return
        pickSheet(s)
        applyFilter()
    }

    fun clear() {
        fEmis = ""
        fKeyword = ""
        preselect()
        results = emptyList()
        tableRows = emptyList()
        loaded = false
        retiring = emptyList()
        noHead = emptyList()
        headCount = 0
        page = 1
    }

    /** "Apply Filter": loads the sheet once, then filters it on the phone. */
    fun applyFilter() {
        page = 1
        val sh = sheet
        if (sh.status.isEmpty() || loading) return
        if (sh.status == "table") {
            val ct = tableCache[sh.key]
            if (ct != null) {
                runTableFilter(ct)
                return
            }
            loading = true
            scope.launch {
                try {
                    val t = HrApi.table(sh, user, token())
                    tableCache[sh.key] = t
                    if (sheet.key == sh.key) runTableFilter(t)
                } catch (e: Exception) {
                    fail(e)
                }
                loading = false
            }
            return
        }
        val cached = cache[sh.key]
        if (cached != null) {
            runFilter(cached)
            loadCounts()
            return
        }
        loading = true
        scope.launch {
            try {
                val rows = HrApi.staff(sh, user, token())
                cache[sh.key] = rows
                if (sheet.key == sh.key) runFilter(rows)
                loadCounts()
            } catch (e: Exception) {
                fail(e)
            }
            loading = false
        }
    }

    private fun firstOf(r: Map<String, String>, vararg keys: String): String {
        for (k in keys) {
            val v = r[k] ?: ""
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    /** The web's client filter for the table-style lists: area, EMIS and keyword, then the standard row order. */
    private fun runTableFilter(t: HrTableData) {
        val dist = fDistrict.lowercase()
        val wing = fWing.lowercase()
        val teh = fTehsil.lowercase()
        val mar = fMarkaz.lowercase()
        val emis = fEmis.trim().lowercase()
        val key = fKeyword.trim().lowercase()
        val filtered = t.rows.filter { r ->
            (dist.isEmpty() || firstOf(r, "District", "To District", "From District").lowercase() == dist) &&
                (wing.isEmpty() || firstOf(r, "Wing", "To Wing", "From Wing").lowercase() == wing) &&
                (teh.isEmpty() || firstOf(r, "Tehsil", "To Tehsil", "From Tehsil").lowercase() == teh) &&
                (mar.isEmpty() || firstOf(r, "MARKAZ NAME", "To Markaz", "From Markaz").lowercase().contains(mar)) &&
                (emis.isEmpty() || firstOf(r, "SCHOOL EMIS CODE", "To EMIS", "From EMIS").lowercase().contains(emis)) &&
                (key.isEmpty() || t.headers.joinToString(" ") { h -> r[h] ?: "" }.lowercase().contains(key))
        }.sortedWith(HrExport.ROW_ORDER)
        tableHeaders = t.headers
        tableRows = filtered
        results = emptyList()
        loaded = true
    }

    fun isTable(): Boolean = sheet.status == "table"
    fun resultCount(): Int = if (isTable()) tableRows.size else results.size

    fun tablePageRows(): List<Map<String, String>> {
        val from = (page - 1) * pageSize
        if (from >= tableRows.size) return emptyList()
        return tableRows.subList(from, minOf(tableRows.size, from + pageSize))
    }

    private fun runFilter(rows: List<HrStaff>) {
        val dist = fDistrict.lowercase()
        val wing = fWing.lowercase()
        val teh = fTehsil.lowercase()
        val mar = fMarkaz.lowercase()
        val emis = fEmis.trim().lowercase()
        val key = fKeyword.trim().lowercase()
        val filtered = rows.filter { r ->
            (dist.isEmpty() || r.f("district").lowercase() == dist) &&
                (wing.isEmpty() || r.f("wing").lowercase() == wing) &&
                (teh.isEmpty() || r.f("tehsil").lowercase() == teh) &&
                (mar.isEmpty() || r.f("markaz_name").lowercase().contains(mar)) &&
                (emis.isEmpty() || r.f("school_emis_code").lowercase().contains(emis)) &&
                (key.isEmpty() || r.blob.contains(key))
        }.sortedWith(HrApi.ROW_ORDER)
        results = filtered
        loaded = true
        if (sheet.key == "Staff") {
            retiring = HrApi.retiringWithinYear(filtered)
            val heads = filtered.filter { it.f("working_as_head").lowercase() == "yes" }
            headCount = heads.size
            val withHead = heads.map { it.f("school_emis_code") }.filter { it.isNotEmpty() }.toSet()
            val pool = schools.filter { s ->
                (fDistrict.isEmpty() || s.d == fDistrict) && (fWing.isEmpty() || s.w == fWing) &&
                    (fTehsil.isEmpty() || s.t == fTehsil) && (fMarkaz.isEmpty() || s.m == fMarkaz)
            }
            noHead = pool.filter { it.e.isNotEmpty() && it.e !in withHead }
        }
    }

    fun totalPages(): Int = maxOf(1, (resultCount() + pageSize - 1) / pageSize)
    fun pageRows(): List<HrStaff> {
        val from = (page - 1) * pageSize
        if (from >= results.size) return emptyList()
        return results.subList(from, minOf(results.size, from + pageSize))
    }
    fun goPage(p: Int) {
        if (p in 1..totalPages()) page = p
    }
    fun changePageSize(n: Int) {
        pageSize = n
        page = 1
    }

    // ---- editing: Assign (Awaiting Posting), Temporary Duty complete / cancel, revert an assignment ----
    var confirm by mutableStateOf<HrConfirm?>(null)
    var acting by mutableStateOf(false)
    var assignRow by mutableStateOf<Map<String, String>?>(null)
    var aType by mutableStateOf("")
    var aQuery by mutableStateOf("")
    var aHits by mutableStateOf<List<HrSchoolHit>>(emptyList())
    var aSearching by mutableStateOf(false)
    var aEmis by mutableStateOf("")
    var aOrderNo by mutableStateOf("")
    var aOrderDate by mutableStateOf("")
    var aStart by mutableStateOf("")
    var aEnd by mutableStateOf("")
    private var searchJob: Job? = null

    private val dateRx = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun openAssign(row: Map<String, String>) {
        assignRow = row
        aType = ""
        aQuery = ""
        aHits = emptyList()
        aEmis = ""
        aOrderNo = ""
        aOrderDate = ""
        aStart = ""
        aEnd = ""
    }

    fun closeAssign() {
        searchJob?.cancel()
        assignRow = null
    }

    fun pickAssignType(t: String) {
        aType = t
    }

    /** Typing in the school box: EMIS search starts at 7 digits, name search at 2 letters (as the web). */
    fun onAssignQuery(q: String) {
        aQuery = q
        aEmis = ""
        searchJob?.cancel()
        val kw = q.trim()
        val isEmis = kw.isNotEmpty() && kw.all { it in '0'..'9' }
        if ((isEmis && kw.length < 7) || (!isEmis && kw.length < 2)) {
            aHits = emptyList()
            aSearching = false
            return
        }
        aSearching = true
        searchJob = scope.launch {
            delay(300)
            try {
                val hits = HrApi.searchSchools(kw, token())
                if (hits.size == 1) {
                    pickSchool(hits[0])
                } else {
                    aHits = hits
                    aSearching = false
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                aHits = emptyList()
                aSearching = false
            }
        }
    }

    fun pickSchool(h: HrSchoolHit) {
        aEmis = h.emis
        aQuery = h.name + " (EMIS " + h.emis + ")"
        aHits = emptyList()
        aSearching = false
    }

    private fun rowName(r: Map<String, String>): String = (r["Employee Name"] ?: "").ifEmpty { r["Personal No"] ?: "" }

    /** "Confirm" on the Assign form: checks the fields, asks the web's question, then calls the database function. */
    fun submitAssign() {
        val r = assignRow ?: return
        if (aEmis.isEmpty()) return
        if (aType.isEmpty()) { toast(null, "Please select an Order Type."); return }
        if (aOrderNo.trim().isEmpty()) { toast(null, "Order Number is required."); return }
        if (aOrderDate.trim().isEmpty()) { toast(null, "Order Date is required."); return }
        if (!dateRx.matches(aOrderDate.trim())) { toast(null, "Order Date must be written as YYYY-MM-DD."); return }
        val label = rowName(r)
        val awaitingId = r["_row"] ?: ""
        val pno = r["Personal No"] ?: ""
        val emis = aEmis
        val orderNo = aOrderNo.trim()
        val orderDate = aOrderDate.trim()
        if (aType == "temporary_duty") {
            if (aStart.trim().isEmpty()) { toast(null, "Start Date is required for Temporary Duty."); return }
            if (!dateRx.matches(aStart.trim()) || (aEnd.trim().isNotEmpty() && !dateRx.matches(aEnd.trim()))) { toast(null, "Dates must be written as YYYY-MM-DD."); return }
            val start = aStart.trim()
            val end = aEnd.trim()
            confirm = HrConfirm("Temporary Duty", "Assign Temporary Duty for " + label + " to this school?\n\nNo vacancy/transfer checks apply.", "Continue") {
                runWrite("Temporary Duty created.") { HrApi.createTemporaryDuty(pno, emis, start, end, orderNo, orderDate, awaitingId, token()) }
            }
        } else {
            confirm = HrConfirm("Assign Employee", "Permanently assign " + label + " to this school?\n\nNormal transfer rules (vacancy, grade match) still apply and will be checked.", "Continue") {
                runWrite("Employee assigned.") { HrApi.assignAwaiting(awaitingId, emis, orderNo, orderDate, token()) }
            }
        }
    }

    fun askCompleteTd(r: Map<String, String>) {
        val id = r["_row"] ?: return
        confirm = HrConfirm("Complete Temporary Duty", "Mark this Temporary Duty as completed? The employee will show as returned to their original school.", "Complete") {
            runWrite("Temporary Duty completed.") { HrApi.completeTemporaryDuty(id, token()) }
        }
    }

    fun askCancelTd(r: Map<String, String>) {
        val id = r["_row"] ?: return
        confirm = HrConfirm("Cancel Temporary Duty", "Cancel this Temporary Duty? This cannot be undone.", "Cancel it") {
            runWrite("Temporary Duty cancelled.") { HrApi.cancelTemporaryDuty(id, token()) }
        }
    }

    fun askRevertAwaiting(r: Map<String, String>) {
        val id = r["_row"] ?: return
        val name = (r["Employee Name"] ?: "").ifEmpty { (r["Personal No"] ?: "").ifEmpty { "this record" } }
        confirm = HrConfirm(
            "Revert to Awaiting Posting",
            "Are you sure?\n\nThis will permanently remove " + name + " from the assigned school (" + (r["Assigned School"] ?: "").ifEmpty { "—" } +
                ") and move them back into the Awaiting Posting list.\n\nThis action will be recorded in history.",
            "Revert",
        ) {
            runWrite("Reverted.") { HrApi.revertAwaitingAssignment(id, token()) }
        }
    }

    /** After a manifest "form" option changed something: refresh like any other change. */
    fun afterManifestWrite(message: String) {
        toast(message, null)
        tableCache.clear()
        cache.clear()
        detail = null
        tableDetail = null
        applyFilter()
        loadCounts()
    }

    /** Runs one database change, shows the web's message, then refreshes the lists and counts. */
    private fun runWrite(okDefault: String, errorPrefix: String = "Error: ", call: suspend () -> HrResult) {
        if (acting) return
        acting = true
        scope.launch {
            try {
                val res = call()
                if (res.ok) {
                    toast(res.message.ifEmpty { okDefault }, null)
                    tableCache.clear()
                    cache.clear()
                    assignRow = null
                    tableDetail = null
                    actRow = null
                    tiOpen = false
                    rcRow = null
                    tsfRow = null
                    detail = null
                    acting = false
                    applyFilter()
                    loadCounts()
                } else {
                    val failText = res.message.ifEmpty { "Failed." }
                    toast(null, if (failText.startsWith("Vacant seat not available")) failText else errorPrefix + failText)
                }
            } catch (e: Exception) {
                fail(e)
            }
            acting = false
        }
    }

    // ---- editing on Active Staff: Transfer, Retirement / Resignation / Termination / Death Case, End Contract ----
    var actRow by mutableStateOf<HrStaff?>(null)
    var actKind by mutableStateOf("")
    var xTarget by mutableStateOf("")
    var xTargetInfo by mutableStateOf<HrPlaceName?>(null)
    var xTargetErr by mutableStateOf("")
    var xNotif by mutableStateOf("")
    var xDate by mutableStateOf("")
    var xOrder by mutableStateOf("")
    var xRemarks by mutableStateOf("")
    var pDesig by mutableStateOf("")
    var pBps by mutableStateOf("")
    var xPost by mutableStateOf("")
    var xDateB by mutableStateOf("")
    var mCands by mutableStateOf<List<HrApi.MutualCandidate>>(emptyList())
    var mSel by mutableStateOf<HrApi.MutualCandidate?>(null)
    var mMsg by mutableStateOf("")
    var mBusy by mutableStateOf(false)
    var mWarn by mutableStateOf(false)

    fun openAction(row: HrStaff, kind: String) {
        actRow = row
        actKind = kind
        xTarget = ""
        xTargetInfo = null
        xTargetErr = ""
        xNotif = ""
        xDate = ""
        xOrder = ""
        xRemarks = ""
        xPost = ""
        xDateB = ""
        mCands = emptyList()
        mSel = null
        mMsg = ""
        mBusy = false
        mWarn = false
        pDesig = if (r0Designation(row)) row.f("designation") else ""
        pBps = row.f("bps")
    }

    private fun r0Designation(row: HrStaff): Boolean = row.f("designation") in HrApi.PROMOTION_DESIGNATIONS

    fun closeAction() {
        actRow = null
    }

    /** Typing the destination EMIS: at 8 digits the school is looked up and shown (web: hrVerifyTargetEmis). */
    fun onTargetEmis(v: String) {
        val d = v.filter { it in '0'..'9' }.take(8)
        xTarget = d
        xTargetInfo = null
        xTargetErr = ""
        mCands = emptyList()
        mSel = null
        mMsg = ""
        if (d.length != 8) return
        scope.launch {
            try {
                val info = HrApi.schoolByEmis(d, token())
                if (xTarget != d) return@launch
                if (info == null) xTargetErr = "⚠ EMIS not found in Schools data."
                else if (actKind == "mutual" && d == (actRow?.f("school_emis_code") ?: "")) xTargetErr = "⚠ That's this employee's current school — enter a different EMIS."
                else xTargetInfo = info
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                xTargetErr = "Could not check that EMIS right now."
            }
        }
    }

    fun findCandidates() {
        val r = actRow ?: return
        if (xTargetInfo == null || xTarget.length != 8 || mBusy) return
        mBusy = true
        mMsg = "Searching…"
        mSel = null
        val emis = xTarget
        scope.launch {
            try {
                val res = HrApi.mutualCandidates(emis, r.f("bps"), r.f("personal_no"), token())
                mCands = res.candidates
                mWarn = !res.usedPrivileged
                mMsg = if (res.candidates.isEmpty()) "No active BPS-" + r.f("bps") + " employees found at this EMIS." else ""
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                mMsg = "Search failed: " + (e.message ?: "Unknown error")
            }
            mBusy = false
        }
    }

    fun pickCandidate(c: HrApi.MutualCandidate) {
        mSel = c
    }

    fun submitAction() {
        val r = actRow ?: return
        val kind = actKind
        val pno = r.f("personal_no")
        val name = r.f("name_of_teacher")
        val who = user.name
        val notif = xNotif.trim()
        val date = xDate.trim()
        if (kind == "transfer") {
            val tInfo = xTargetInfo
            if (xTarget.length != 8) { toast(null, "Valid 8-digit EMIS code is required."); return }
            if (tInfo == null) { toast(null, "⚠ EMIS not found in Schools data."); return }
            if (notif.isEmpty()) { toast(null, "Notification No. is required."); return }
            if (date.isEmpty()) { toast(null, "Date of joining is required."); return }
            if (!dateRx.matches(date)) { toast(null, "Date must be written as YYYY-MM-DD."); return }
            val emis = xTarget
            confirm = HrConfirm(
                "Confirm Transfer",
                "Confirm transfer of \"" + name + "\"\n→ New EMIS: " + emis + " (" + tInfo.schoolName.ifEmpty { tInfo.markaz } + ")\n→ Notification: " + notif + "\n→ Joining Date (col Q): " + date,
                "Transfer",
            ) {
                runWrite("Transfer completed.") { HrApi.transfer(pno, emis, notif, date, who, token()) }
            }
        } else if (kind == "promotion") {
            val tInfo = xTargetInfo
            val bps = pBps.trim()
            val bpsN = bps.toDoubleOrNull()
            if (notif.isEmpty()) { toast(null, "Notification No. is required."); return }
            if (pDesig.isEmpty()) { toast(null, "New Designation is required."); return }
            if (bpsN == null || bpsN < 1 || bpsN > 22) { toast(null, "BPS must be 1–22."); return }
            if (xTarget.length != 8) { toast(null, "Valid 8-digit EMIS code is required."); return }
            if (tInfo == null) { toast(null, "⚠ EMIS not found in Schools data."); return }
            if (date.isEmpty()) { toast(null, "Date of Joining in Present Scale is required."); return }
            val post = xPost.trim()
            if (!dateRx.matches(date) || (post.isNotEmpty() && !dateRx.matches(post))) { toast(null, "Dates must be written as YYYY-MM-DD."); return }
            val emis = xTarget
            val desig = pDesig
            confirm = HrConfirm(
                "Confirm Promotion",
                "Confirm promotion of \"" + name + "\"?\n→ New Designation: " + desig + "\n→ New BPS: " + bps + "\n→ Target EMIS: " + emis + "\n→ Notification: " + notif +
                    "\n→ Scale Joining Date (col R): " + date + (if (post.isNotEmpty()) "\n→ Posting Date (col Q): " + post else ""),
                "Promote",
            ) {
                runWrite("Promotion recorded.") { HrApi.promotion(pno, desig, bps, emis, post, date, notif, who, token()) }
            }
        } else if (kind == "mutual") {
            val b = mSel
            if (b == null) { toast(null, "Please select an employee to swap with."); return }
            if (notif.isEmpty()) { toast(null, "Notification No. is required."); return }
            if (date.isEmpty()) { toast(null, "Date is required."); return }
            val dateB = xDateB.trim().ifEmpty { date }
            if (!dateRx.matches(date) || !dateRx.matches(dateB)) { toast(null, "Dates must be written as YYYY-MM-DD."); return }
            confirm = HrConfirm(
                "Confirm Mutual Transfer",
                "Confirm mutual transfer?\n\n" + name + " → " + b.schoolName + " (EMIS " + b.emis + ")\n" + b.name + " → " + r.f("school_name") + " (EMIS " + r.f("school_emis_code") + ")\n\nNotification: " + notif,
                "Swap",
            ) {
                runWrite("Mutual transfer completed.") { HrApi.mutualTransfer(pno, b.personalNo, notif, date, dateB, who, token()) }
            }
        } else if (kind == "endcontract") {
            if (date.isEmpty()) { toast(null, "Contract End Date is required."); return }
            if (!dateRx.matches(date)) { toast(null, "Contract End Date must be written as YYYY-MM-DD."); return }
            val order = xOrder.trim()
            val remarks = xRemarks.trim()
            confirm = HrConfirm("End Contract", "End contract for " + name + "?\nThey will be moved to Contract Ended Employees.", "End Contract") {
                runWrite("Contract ended.", "") { HrApi.endContract(pno, date, order, remarks, who, token()) }
            }
        } else {
            val requiresNotif = kind == "retirement" || kind == "death" || kind == "termination"
            if (requiresNotif && notif.isEmpty()) { toast(null, "Notification No. is required."); return }
            if (date.isNotEmpty() && !dateRx.matches(date)) { toast(null, "Effective Date must be written as YYYY-MM-DD."); return }
            confirm = HrConfirm("Confirm " + kind, "Confirm " + kind + " for " + name + "?\nRecord will be moved out of Active Staff.", "Confirm") {
                runWrite("Action completed.", "") { HrApi.separation(pno, kind, date, notif, who, token()) }
            }
        }
    }

    // ---- Temporary Duty from an Active Staff record (web: openTdAssignModal(row)) ----
    var tsfRow by mutableStateOf<HrStaff?>(null)
    var tsfQuery by mutableStateOf("")
    var tsfHits by mutableStateOf<List<HrSchoolHit>>(emptyList())
    var tsfSearching by mutableStateOf(false)
    var tsfEmis by mutableStateOf("")
    var tsfOrderNo by mutableStateOf("")
    var tsfOrderDate by mutableStateOf("")
    var tsfStart by mutableStateOf("")
    var tsfEnd by mutableStateOf("")
    var tsfRemarks by mutableStateOf("")
    private var tsfJob: Job? = null

    fun openTdFromStaff(r: HrStaff) {
        tsfRow = r
        tsfQuery = ""
        tsfHits = emptyList()
        tsfSearching = false
        tsfEmis = ""
        tsfOrderNo = ""
        tsfOrderDate = ""
        tsfStart = ""
        tsfEnd = ""
        tsfRemarks = ""
    }

    fun closeTdFromStaff() {
        tsfJob?.cancel()
        tsfRow = null
    }

    /** Typing in the school box: EMIS search starts at 7 digits, name search at 2 letters (as the web). */
    fun onTsfQuery(q: String) {
        tsfQuery = q
        tsfEmis = ""
        tsfJob?.cancel()
        val kw = q.trim()
        val isEmis = kw.isNotEmpty() && kw.all { it in '0'..'9' }
        if ((isEmis && kw.length < 7) || (!isEmis && kw.length < 2)) {
            tsfHits = emptyList()
            tsfSearching = false
            return
        }
        tsfSearching = true
        tsfJob = scope.launch {
            delay(300)
            try {
                val hits = HrApi.searchSchools(kw, token())
                if (hits.size == 1) {
                    pickTsfSchool(hits[0])
                } else {
                    tsfHits = hits
                    tsfSearching = false
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                tsfHits = emptyList()
                tsfSearching = false
            }
        }
    }

    fun pickTsfSchool(h: HrSchoolHit) {
        tsfEmis = h.emis
        tsfQuery = h.name + " (EMIS " + h.emis + ")"
        tsfHits = emptyList()
        tsfSearching = false
    }

    fun submitTdFromStaff() {
        val r = tsfRow ?: return
        val pno = r.f("personal_no")
        val emis = tsfEmis
        val start = tsfStart.trim()
        val end = tsfEnd.trim()
        val orderNo = tsfOrderNo.trim()
        val orderDate = tsfOrderDate.trim()
        val remarks = tsfRemarks.trim()
        if (pno.isEmpty()) { toast(null, "Employee Personal No. is required."); return }
        if (emis.isEmpty()) { toast(null, "Please select the temporary school."); return }
        if (start.isEmpty()) { toast(null, "Start Date is required."); return }
        if (!dateRx.matches(start) || (end.isNotEmpty() && !dateRx.matches(end)) || (orderDate.isNotEmpty() && !dateRx.matches(orderDate))) {
            toast(null, "Dates must be written as YYYY-MM-DD."); return
        }
        confirm = HrConfirm("Temporary Duty", "Assign Temporary Duty for Personal No. " + pno + "?\n\nNo vacancy/transfer checks apply.", "Continue") {
            runWrite("Temporary Duty created.") { HrApi.createTemporaryDuty(pno, emis, start, end, orderNo, orderDate, "", token(), remarks) }
        }
    }

    // ---- Delete, Revert / Undo, Renew Contract (web: confirmDeleteHrRow, revertHrRow, openRenewContractModal) ----
    private fun isAdminUser(): Boolean = user.role.trim().equals("admin", ignoreCase = true)

    fun askDeleteStaff(r: HrStaff) {
        val pno = r.f("personal_no")
        val who = user.name
        confirm = HrConfirm(
            "Delete",
            "Delete " + r.f("name_of_teacher").ifEmpty { "this record" } + "?\nWill be archived in Deleted_Archive.",
            "Delete",
        ) {
            runWrite("Archived.", "") { HrApi.deleteStaff(pno, who, token()) }
        }
    }

    /** Retirement / Resignation / Deceased / Termination / Deleted Archive: back to Active Staff. */
    fun askRevertStaff(r: HrStaff) {
        val pno = r.f("personal_no")
        val who = user.name
        val admin = isAdminUser()
        val name = r.f("name_of_teacher").ifEmpty { pno.ifEmpty { "this record" } }
        confirm = HrConfirm(
            "Revert",
            "Revert \"" + name + "\" back to Active Staff?\nRemoves record from " + sheet.key + ".",
            "Revert",
        ) {
            runWrite("Reverted.", "") { HrApi.revertToActive(pno, admin, who, token()) }
        }
    }

    /** Transfer History / Promotions History rows: undo the transfer or the promotion. */
    fun askRevertEvent(r: Map<String, String>) {
        val key = sheet.key
        val id = r["_row"] ?: return
        val pno = (r["PERSONAL NO."] ?: "").ifEmpty { r["Employee Personal No"] ?: "" }
        val name = (r["Employee Name"] ?: "").ifEmpty { pno.ifEmpty { "this record" } }
        val who = user.name
        val admin = isAdminUser()
        val isTransfer = key == "Transfer_History"
        val text = if (isTransfer) {
            "Undo transfer for \"" + name + "\"?\nThis will revert their school assignment back to:\nFrom EMIS: " + (r["From EMIS"] ?: "").ifEmpty { "?" } +
                " (" + (r["From Markaz"] ?: "").ifEmpty { "?" } + ")"
        } else {
            "Undo promotion for \"" + name + "\"?\nThis will overwrite their current Active Staff record with the pre-promotion snapshot."
        }
        confirm = HrConfirm(if (isTransfer) "Undo Transfer" else "Undo Promotion", text, "Undo") {
            runWrite("Reverted.", "") {
                if (isTransfer) HrApi.revertTransfer(id, pno, admin, who, token()) else HrApi.revertPromotion(id, pno, admin, who, token())
            }
        }
    }

    var rcRow by mutableStateOf<HrStaff?>(null)
    var rcReassign by mutableStateOf(false)
    var rcQuery by mutableStateOf("")
    var rcHits by mutableStateOf<List<HrSchoolHit>>(emptyList())
    var rcSearching by mutableStateOf(false)
    var rcEmis by mutableStateOf("")
    var rcOrder by mutableStateOf("")
    var rcDate by mutableStateOf("")
    private var rcJob: Job? = null

    fun openRenew(r: HrStaff) {
        rcRow = r
        rcQuery = ""
        rcHits = emptyList()
        rcSearching = false
        rcEmis = ""
        rcOrder = ""
        rcDate = ""
        // No original school on record: the school must be chosen by hand.
        rcReassign = r.f("school_emis_code").isEmpty()
    }

    fun closeRenew() {
        rcJob?.cancel()
        rcRow = null
    }

    fun toggleRcReassign() {
        rcJob?.cancel()
        rcReassign = !rcReassign
        rcQuery = ""
        rcHits = emptyList()
        rcSearching = false
        rcEmis = ""
    }

    /** Typing in the school box: EMIS search starts at 7 digits, name search at 2 letters (as the web). */
    fun onRcQuery(q: String) {
        rcQuery = q
        rcEmis = ""
        rcJob?.cancel()
        val kw = q.trim()
        val isEmis = kw.isNotEmpty() && kw.all { it in '0'..'9' }
        if ((isEmis && kw.length < 7) || (!isEmis && kw.length < 2)) {
            rcHits = emptyList()
            rcSearching = false
            return
        }
        rcSearching = true
        rcJob = scope.launch {
            delay(300)
            try {
                val hits = HrApi.searchSchools(kw, token())
                if (hits.size == 1) {
                    pickRcSchool(hits[0])
                } else {
                    rcHits = hits
                    rcSearching = false
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                rcHits = emptyList()
                rcSearching = false
            }
        }
    }

    fun pickRcSchool(h: HrSchoolHit) {
        rcEmis = h.emis
        rcQuery = h.name + " (EMIS " + h.emis + ")"
        rcHits = emptyList()
        rcSearching = false
    }

    fun submitRenew() {
        val r = rcRow ?: return
        val emis = if (rcReassign) rcEmis else r.f("school_emis_code")
        val order = rcOrder.trim()
        val date = rcDate.trim()
        if (emis.isEmpty()) { toast(null, "Select a school to renew at."); return }
        if (order.isEmpty()) { toast(null, "Renewal Order Number is required."); return }
        if (date.isEmpty()) { toast(null, "New Contract End Date is required."); return }
        if (!dateRx.matches(date)) { toast(null, "New Contract End Date must be written as YYYY-MM-DD."); return }
        val pno = r.f("personal_no")
        val who = user.name
        confirm = HrConfirm(
            "Renew Contract",
            "Renew contract for " + r.f("name_of_teacher") + " and reactivate at the selected school?",
            "Renew",
        ) {
            runWrite("Contract renewed.", "") { HrApi.renewContract(pno, emis, order, date, who, token()) }
        }
    }

    // ---- Transfer In: receive an employee posted anywhere into a school of your own area (web: openTransferInModal) ----
    var tiOpen by mutableStateOf(false)
    var tiPno by mutableStateOf("")
    var tiStaff by mutableStateOf<HrStaff?>(null)
    var tiMsg by mutableStateOf("")
    var tiBusy by mutableStateOf(false)

    fun openTransferIn() {
        tiOpen = true
        tiPno = ""
        tiStaff = null
        tiMsg = ""
        tiBusy = false
        xTarget = ""
        xTargetInfo = null
        xTargetErr = ""
        xNotif = ""
        xDate = ""
    }

    fun closeTransferIn() {
        tiOpen = false
    }

    fun findTransferInStaff() {
        val p = tiPno.trim()
        tiStaff = null
        xTarget = ""
        xTargetInfo = null
        xTargetErr = ""
        if (!dateRxEightDigits.matches(p)) { tiMsg = "Enter the 8-digit Personal No."; return }
        if (tiBusy) return
        tiBusy = true
        tiMsg = "Searching…"
        scope.launch {
            try {
                val s = HrApi.transferInLookup(p, token())
                if (s == null) {
                    tiMsg = "No staff record found for personal number " + p + "."
                } else {
                    tiStaff = s
                    tiMsg = ""
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                tiMsg = "Lookup failed: " + (e.message ?: "Unknown error")
            }
            tiBusy = false
        }
    }

    private val dateRxEightDigits = Regex("^\\d{8}$")

    /** Typing the new school's EMIS: at 8 digits the school is shown. The server refuses a school outside the user's own area. */
    fun onTransferInEmis(v: String) {
        val d = v.filter { it in '0'..'9' }.take(8)
        xTarget = d
        xTargetInfo = null
        xTargetErr = ""
        if (d.length != 8) return
        scope.launch {
            try {
                val info = HrApi.schoolByEmis(d, token())
                if (xTarget != d) return@launch
                if (info == null) xTargetErr = "⚠ EMIS not found in Schools data." else xTargetInfo = info
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                xTargetErr = "Could not check that EMIS right now."
            }
        }
    }

    fun submitTransferIn() {
        val s = tiStaff ?: return
        val tInfo = xTargetInfo
        val notif = xNotif.trim()
        val date = xDate.trim()
        if (s.f("status") != "active") { toast(null, "Only active employees can be transferred in (status: " + s.f("status") + ")."); return }
        if (xTarget.length != 8) { toast(null, "Valid 8-digit EMIS code is required."); return }
        if (tInfo == null) { toast(null, "⚠ EMIS not found in Schools data."); return }
        if (notif.isEmpty()) { toast(null, "Notification No. is required."); return }
        if (date.isEmpty()) { toast(null, "Date of joining is required."); return }
        if (!dateRx.matches(date)) { toast(null, "Date must be written as YYYY-MM-DD."); return }
        val emis = xTarget
        val pno = s.f("personal_no")
        val who = user.name
        val from = s.f("school_name").ifEmpty { s.f("school_emis_code") }
        confirm = HrConfirm(
            "Confirm Transfer In",
            "Confirm Transfer In of \"" + s.f("name_of_teacher") + "\"\n← From: " + from + "\n→ New EMIS: " + emis + " (" + tInfo.schoolName.ifEmpty { tInfo.markaz } + ")\n→ Notification: " + notif + "\n→ Joining Date: " + date,
            "Transfer In",
        ) {
            runWrite("Transfer In completed.") { HrApi.transferIn(pno, emis, notif, date, who, token()) }
        }
    }

    // ---- downloads: Staff Statement and Head Teachers List (the web saves these as Export_<date>.csv) ----
    var downloading by mutableStateOf(false)
    var pickerOpen by mutableStateOf(false)
    var pickerTitle by mutableStateOf("")
    var pickerKind by mutableStateOf("")
    var pickerColumns by mutableStateOf<List<String>>(emptyList())
    var pickerChecked by mutableStateOf<Set<String>>(emptySet())
    var pickerQuery by mutableStateOf("")

    private fun prefs() = app.getSharedPreferences("colpick", android.content.Context.MODE_PRIVATE)
    private fun storageKey(kind: String) = if (kind == "staff") "hr-staff-statement" else "hr-head-teachers"

    /** Column picker: every column starts ticked, except that the last choice for this list is remembered. */
    private fun openPicker(kind: String, title: String, columns: List<String>) {
        val cols = columns.distinct()
        val saved: Pair<Set<String>, Set<String>>? = try {
            val raw = prefs().getString(storageKey(kind) + ":v2", null)
            if (raw == null) {
                null
            } else {
                val o = org.json.JSONObject(raw)
                val pa = o.getJSONArray("picked")
                val ka = o.getJSONArray("known")
                val ps = HashSet<String>()
                for (i in 0 until pa.length()) ps.add(pa.getString(i))
                val ks = HashSet<String>()
                for (i in 0 until ka.length()) ks.add(ka.getString(i))
                Pair(ps, ks)
            }
        } catch (e: Exception) {
            null
        }
        pickerKind = kind
        pickerTitle = title
        pickerColumns = cols
        pickerChecked = cols.filter { c -> saved == null || c !in saved.second || c in saved.first }.toSet()
        pickerQuery = ""
        pickerOpen = true
    }

    fun startStaffDownload() {
        if (downloading) return
        if (results.isEmpty()) {
            toast(null, "No active staff records in the current filter.")
            return
        }
        openPicker("staff", "Staff Statement — select columns", HrApi.COLUMNS.map { it.second } + "REMARKS")
    }

    fun startHeadDownload() {
        if (downloading) return
        if (results.none { it.f("working_as_head").trim().lowercase() == "yes" }) {
            toast(null, "No Head Teachers (Working as Head = Yes) found in the current filter.")
            return
        }
        openPicker("head", "Head Teachers list — select columns", HrApi.COLUMNS.map { it.second })
    }

    fun togglePick(col: String) {
        pickerChecked = if (col in pickerChecked) pickerChecked - col else pickerChecked + col
    }

    fun pickVisible(on: Boolean) {
        val q = pickerQuery.trim().lowercase()
        val vis = pickerColumns.filter { q.isEmpty() || it.lowercase().contains(q) }
        pickerChecked = if (on) pickerChecked + vis else pickerChecked - vis.toSet()
    }

    fun cancelPicker() {
        pickerOpen = false
    }

    fun confirmPicker() {
        val cols = pickerColumns.filter { it in pickerChecked }
        if (cols.isEmpty()) {
            toast(null, "Select at least one column.")
            return
        }
        try {
            val o = org.json.JSONObject()
            o.put("picked", org.json.JSONArray(cols))
            o.put("known", org.json.JSONArray(pickerColumns))
            prefs().edit().putString(storageKey(pickerKind) + ":v2", o.toString()).apply()
        } catch (e: Exception) {
        }
        val kind = pickerKind
        pickerOpen = false
        if (kind == "staff") runStaffDownload(cols) else runHeadDownload(cols)
    }

    private fun utcDate(): String {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return f.format(java.util.Date())
    }

    private suspend fun saveCsv(rows: List<Map<String, String>>, cols: List<String>) {
        val text = HrExport.csv(rows, cols)
        val name = "Export_" + utcDate() + ".csv"
        withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(app, name, "text/csv", text.toByteArray(Charsets.UTF_8)) }
        toast("List downloaded (" + rows.size + " records, " + cols.size + " columns). " + name + " saved to Downloads.", null)
    }

    private fun runStaffDownload(cols: List<String>) {
        downloading = true
        val base = results.map { HrApi.exportRow(it) }
        scope.launch {
            try {
                toast("Preparing Staff Statement (including vacant seats and Temporary Duty)…", null)
                var rows: List<Map<String, String>> = base
                try {
                    val emisList = base.map { it["SCHOOL EMIS CODE"] ?: "" }.filter { it.isNotEmpty() }.distinct()
                    val x = HrApi.staffExtras(emisList, token())
                    var patched: List<Map<String, String>> = base
                    if (x.remarksPatch.isNotEmpty()) {
                        patched = base.map { r ->
                            val remark = x.remarksPatch[r[HrExtras.PERSONAL_NO] ?: ""]
                            if (!remark.isNullOrEmpty()) {
                                val m = LinkedHashMap(r)
                                m[HrExtras.REMARKS] = listOf(r[HrExtras.REMARKS] ?: "", remark).filter { it.isNotEmpty() }.joinToString(" | ")
                                m
                            } else {
                                r
                            }
                        }
                    }
                    rows = (patched + x.vacantRows).sortedWith(HrExport.ROW_ORDER)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // like the web: if the extras cannot load, still deliver the normal Staff Statement
                }
                saveCsv(rows, cols)
            } catch (e: Exception) {
                fail(e)
            }
            downloading = false
        }
    }

    private fun runHeadDownload(cols: List<String>) {
        downloading = true
        val rows = results.filter { it.f("working_as_head").trim().lowercase() == "yes" }.map { HrApi.exportRow(it) }
        scope.launch {
            try {
                saveCsv(rows, cols)
            } catch (e: Exception) {
                fail(e)
            }
            downloading = false
        }
    }

    // ---- Download SNE (Sanctioned / Filled / Vacant per school) ----
    var sneConfirm by mutableStateOf(false)

    fun startSne() {
        if (downloading) return
        sneConfirm = true
    }

    fun cancelSne() {
        sneConfirm = false
    }

    fun runSne() {
        sneConfirm = false
        if (downloading) return
        downloading = true
        val f = SneFilters(fDistrict, fWing, fTehsil, fMarkaz, fEmis)
        scope.launch {
            try {
                toast("Preparing SNE report…", null)
                val col = android.icu.text.Collator.getInstance(java.util.Locale.ENGLISH)
                val order = Comparator<String> { a, b -> col.compare(a, b) }
                val d = HrApi.sneSummary(user, f, token(), order)
                val total = d.teaching.rows.size + d.nonTeaching.rows.size
                if (total == 0) {
                    toast(null, "No SNE data available for the current filter.")
                } else {
                    val scopeTitle = listOf(f.tehsil, f.wing).filter { it.isNotEmpty() }.joinToString(" — ").ifEmpty { "All Scope" }
                    val dateStr = java.text.SimpleDateFormat("dd MMMM yyyy", java.util.Locale.UK).format(java.util.Date())
                    val sheets = listOf(
                        SneReport.sheet("Teaching", d.teaching, "Detail of Sanctioned Posts — Teaching Staff — " + scopeTitle + " — as of " + dateStr, true, order),
                        SneReport.sheet("Non Teaching", d.nonTeaching, "Detail of Sanctioned Posts — Non-Teaching Staff — " + scopeTitle + " — as of " + dateStr, false, order),
                    )
                    val bytes = PlainXlsx.write(sheets)
                    val name = "SNE_Summary_" + utcDate() + ".xlsx"
                    withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(app, name, SchoolsExport.XLSX_MIME, bytes) }
                    toast("SNE report downloaded (" + total + " school record" + (if (total != 1) "s" else "") + " across 2 sheets). " + name + " saved to Downloads.", null)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                toast(null, "SNE export failed: " + (e.message ?: "Unknown error"))
            }
            downloading = false
        }
    }

    init {
        loadSchools()
        loadCounts()
    }
}

@Composable
fun HrScreen(user: UserProfile, openWeb: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as Application
    var note by remember { mutableStateOf<Pair<String?, String?>>(Pair(null, null)) }
    val c = remember { HrController(app, scope, AuthRepository.get(app), user) { m, e -> note = Pair(m, e) } }

    Column(Modifier.fillMaxSize()) {
        val noteText = note.second ?: note.first
        if (noteText != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(noteText, fontSize = 13.sp, color = if (note.second != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                TextButton(onClick = { note = Pair(null, null) }) { Text("OK") }
            }
        }
        HrBody(c, user, openWeb)
    }

    val d = c.detail
    if (d != null) HrDetailDialog(c, d, user, openWeb) { c.detail = null }
    val td = c.tableDetail
    if (td != null) HrTableDetailDialog(c, c.tableHeaders, td, user, openWeb) { c.tableDetail = null }
    if (c.panel == "retiring") HrRetiringDialog(c) { c.panel = "" }
    if (c.panel == "nohead") HrNoHeadDialog(c) { c.panel = "" }
    if (c.pickerOpen) HrPickerDialog(c)
    if (c.assignRow != null) HrAssignDialog(c)
    if (c.actRow != null) HrActionDialog(c)
    if (c.tiOpen) HrTransferInDialog(c)
    if (c.rcRow != null) HrRenewDialog(c)
    if (c.tsfRow != null) HrTdFromStaffDialog(c)
    val cf = c.confirm
    if (cf != null) {
        AlertDialog(
            onDismissRequest = { c.confirm = null },
            title = { Text(cf.title) },
            text = { Text(cf.text) },
            confirmButton = { TextButton(onClick = { c.confirm = null; cf.run() }) { Text(cf.yes) } },
            dismissButton = { TextButton(onClick = { c.confirm = null }) { Text("Back") } },
        )
    }
    if (c.sneConfirm) {
        AlertDialog(
            onDismissRequest = { c.cancelSne() },
            title = { Text("Sanctioned Post Summary (SNE)") },
            text = {
                Text(
                    "The \"Sanctioned\" totals in this report come from official SIS data, not from live verification. Please double-check the figures against " +
                        "the current record before sharing this download with officers, and feel free to edit any cell in the exported file if you find a " +
                        "discrepancy.\n\nContinue and download the report?",
                )
            },
            confirmButton = { TextButton(onClick = { c.runSne() }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { c.cancelSne() }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HrBody(c: HrController, user: UserProfile, openWeb: (String?) -> Unit) {
    val sh = c.sheet
    val isStaff = sh.key == "Staff"
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            var menu by remember { mutableStateOf(false) }
            Column {
                Text(sh.title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text(sh.subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Box {
                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Lists: " + sh.title, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("▾", fontSize = 12.sp)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        for (s in HrApi.SHEETS) {
                            DropdownMenuItem(
                                text = { Text(s.title + (if (s.status.isEmpty()) " (web)" else "")) },
                                onClick = { menu = false; c.pickSheet(s) },
                            )
                        }
                    }
                }
            }
        }

        if (sh.status.isEmpty()) {
            item {
                HPanel {
                    Text("This list is not available in the app yet.", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Open it in the web portal for now.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
                    Button(onClick = { openWeb("hr") }) { Text("Open on web") }
                }
            }
            return@LazyColumn
        }

        if (isStaff) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HCard(if (c.loaded) c.results.size.toString() else "—", "Active Staff", "in filtered results", HBLUE, Modifier.weight(1f), null)
                        HCard(
                            if (c.loaded) c.retiring.size.toString() else "—", "Retiring within 1 Year",
                            if (c.retiring.isNotEmpty()) "View list (" + c.retiring.size + ")" else "None due within 1 year", HAMBER, Modifier.weight(1f),
                            if (c.retiring.isNotEmpty()) ({ c.panel = "retiring" }) else null,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HCard(if (c.loaded) c.noHead.size.toString() else "—", "Schools without a Head", "View schools", HRED, Modifier.weight(1f), if (c.loaded) ({ c.panel = "nohead" }) else null)
                        HCard(if (c.loaded) c.headCount.toString() else "—", "Head Teachers", "Click to download (filtered)", HGREEN, Modifier.weight(1f), if (c.loaded) ({ c.startHeadDownload() }) else null)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HCard(c.awaitingCount?.toString() ?: "—", "Awaiting Posting", "View list", HRED, Modifier.weight(1f)) { c.openSheet("AwaitingPosting") }
                        HCard(c.tdCount?.toString() ?: "—", "Temporary Adjustments", "View list", HBLUE, Modifier.weight(1f)) { c.openSheet("TemporaryDuty") }
                    }
                }
            }
        }

        item { HrFilters(c) }

        if (isStaff) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { c.startStaffDownload() }, enabled = c.loaded && !c.downloading) { Text("Staff Statement", fontSize = 12.sp) }
                        Button(onClick = { c.startSne() }, enabled = c.schoolsStatus == "ready" && !c.downloading) { Text("Download SNE", fontSize = 12.sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { c.startHeadDownload() }, enabled = c.loaded && !c.downloading) { Text("Head Teachers List", fontSize = 12.sp) }
                        Button(onClick = { c.openTransferIn() }, enabled = !c.acting) { Text("Transfer In", fontSize = 12.sp) }
                        if (c.downloading) CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }

        item {
            ManifestActionButtons("hr", "toolbar", sh.key, emptyMap(), user, openWeb) { msg -> c.afterManifestWrite(msg) }
        }

        if (c.loading) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                    Text("  Loading HR Data…", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        } else if (!c.loaded) {
            item { Text("Filters cleared. Click Apply Filter to load.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else if (c.resultCount() == 0) {
            item { Text("No matching records found.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            item {
                Text(
                    c.resultCount().toString() + " Records Found" + (if (c.totalPages() > 1) " · Page " + c.page + " / " + c.totalPages() else ""),
                    fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (c.isTable()) {
                for (r in c.tablePageRows()) {
                    item { HrTableRowCard(sh.key, r) { c.tableDetail = r } }
                }
            } else {
                for (r in c.pageRows()) {
                    item { HrRowCard(r) { c.detail = r } }
                }
            }
            if (c.totalPages() > 1) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { c.goPage(c.page - 1) }, enabled = c.page > 1) { Text("‹ Prev") }
                        Text("Page " + c.page + " of " + c.totalPages(), fontSize = 13.sp)
                        OutlinedButton(onClick = { c.goPage(c.page + 1) }, enabled = c.page < c.totalPages()) { Text("Next ›") }
                    }
                }
            }
        }
    }
}

@Composable
private fun HrFilters(c: HrController) {
    HPanel {
        if (c.schoolsStatus == "loading") {
            Text("Loading school list…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (c.schoolsStatus == "error") {
            Text(c.schoolsError, fontSize = 12.sp, color = HRED)
            TextButton(onClick = { c.loadSchools() }) { Text("Retry") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HDrop("District", "All Districts", c.districts(), c.fDistrict, !c.lock.district, Modifier.weight(1f)) { c.pickDistrict(it) }
            HDrop("Wing", "All Wings", c.wings(), c.fWing, !c.lock.wing, Modifier.weight(1f)) { c.pickWing(it) }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HDrop("Tehsil", "All Tehsils", c.tehsils(), c.fTehsil, !c.lock.tehsil, Modifier.weight(1f)) { c.pickTehsil(it) }
            HDrop("Markaz", "All Markazs", c.markazes(), c.fMarkaz, !c.lock.markaz, Modifier.weight(1f)) { c.fMarkaz = it }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = c.fEmis, onValueChange = { c.fEmis = it }, label = { Text("EMIS Code") }, placeholder = { Text("8-digit EMIS…") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = c.fKeyword, onValueChange = { c.fKeyword = it }, label = { Text("Keyword Search") }, placeholder = { Text("Name, P.No, subject…") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Show", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            for (n in listOf(10, 50, 100)) {
                if (c.pageSize == n) Button(onClick = { c.changePageSize(n) }) { Text(n.toString(), fontSize = 12.sp) }
                else OutlinedButton(onClick = { c.changePageSize(n) }) { Text(n.toString(), fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { c.applyFilter() }, enabled = !c.loading, modifier = Modifier.weight(1f)) { Text("Apply Filter") }
            OutlinedButton(onClick = { c.clear() }, modifier = Modifier.weight(1f)) { Text("Clear") }
        }
    }
}

@Composable
private fun HrRowCard(r: HrStaff, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(r.f("name_of_teacher").ifEmpty { "—" }, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            val line = listOf(
                if (r.f("personal_no").isNotEmpty()) "P.No " + r.f("personal_no") else "",
                r.f("designation"),
                if (r.f("bps").isNotEmpty()) "BPS " + r.f("bps") else "",
            ).filter { it.isNotEmpty() }.joinToString(" · ")
            if (line.isNotEmpty()) Text(line, fontSize = 12.sp)
            val school = listOf(r.f("school_name"), if (r.f("school_emis_code").isNotEmpty()) "(" + r.f("school_emis_code") + ")" else "").filter { it.isNotEmpty() }.joinToString(" ")
            if (school.isNotEmpty()) Text(school, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.f("markaz_name").isNotEmpty()) Text(r.f("markaz_name"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.f("working_as_head").lowercase() == "yes") Text("Working as Head", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = HGREEN)
        }
    }
}

@Composable
private fun HrDetailDialog(c: HrController, r: HrStaff, user: UserProfile, openWeb: (String?) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HBLUE).padding(14.dp)) {
                    Text(r.f("name_of_teacher").ifEmpty { "View Details" }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((col, header) in HrApi.COLUMNS) {
                        val v = r.f(col)
                        if (v.isEmpty()) continue
                        item {
                            Column {
                                Text(header.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(v, fontSize = 14.sp)
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c.sheet.key == "Staff") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { c.openAction(r, "transfer") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Transfer", fontSize = 12.sp) }
                            Button(onClick = { c.openAction(r, "mutual") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Mutual Transfer", fontSize = 12.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { c.openAction(r, "promotion") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Promotion", fontSize = 12.sp) }
                            Button(onClick = { c.openAction(r, "retirement") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Retirement", fontSize = 12.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { c.openAction(r, "resignation") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Resignation", fontSize = 12.sp) }
                            Button(onClick = { c.openAction(r, "termination") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Termination", fontSize = 12.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { c.openAction(r, "death") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Death Case", fontSize = 12.sp) }
                            if (r.f("nature_of_job").trim() == "Contract") {
                                Button(onClick = { c.openAction(r, "endcontract") }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("End Contract", fontSize = 12.sp) }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (c.sheet.key == "Staff") {
                        Button(onClick = { c.openTdFromStaff(r) }, enabled = !c.acting, modifier = Modifier.fillMaxWidth()) { Text("🕒 Temporary Duty") }
                    }
                    if (c.sheet.key == "Staff" && user.role.trim().equals("admin", ignoreCase = true)) {
                        OutlinedButton(onClick = { c.askDeleteStaff(r) }, enabled = !c.acting, modifier = Modifier.fillMaxWidth()) { Text("🗑 Delete", color = HRED) }
                    }
                    if (c.sheet.key == "ContractEnded") {
                        Button(onClick = { c.openRenew(r) }, enabled = !c.acting, modifier = Modifier.fillMaxWidth()) { Text("🔄 Renew Contract") }
                    }
                    if (c.sheet.key in HR_REVERT_STAFF_SHEETS) {
                        Button(onClick = { c.askRevertStaff(r) }, enabled = !c.acting, modifier = Modifier.fillMaxWidth()) { Text("↩ Revert to Active Staff") }
                    }
                    ManifestActionButtons("hr", "row", c.sheet.key, r.v, user, openWeb) { msg -> c.afterManifestWrite(msg) }
                    OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun HrRetiringDialog(c: HrController, onClose: () -> Unit) {
    val now = System.currentTimeMillis()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HAMBER).padding(14.dp)) {
                    Text("Retiring within 1 Year", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        if (c.retiring.isEmpty()) Text("No staff retiring within the next 12 months in the current filter.", fontSize = 13.sp)
                        else Text(c.retiring.size.toString() + " staff member(s) in current filter are retiring within the next 12 months. Red = within 90 days.", fontSize = 12.sp)
                    }
                    for ((r, date) in c.retiring) {
                        val days = Math.ceil((date.timeInMillis - now) / 86400000.0).toInt()
                        val urgent = days <= 90
                        item {
                            Column {
                                Text(r.f("name_of_teacher"), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("P.No " + r.f("personal_no") + " · " + r.f("designation"), fontSize = 12.sp)
                                Text("EMIS " + r.f("school_emis_code") + " · " + r.f("markaz_name"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    r.f("date_of_retirement") + " · " + days + " days", fontSize = 12.sp,
                                    fontWeight = if (urgent) FontWeight.Bold else FontWeight.Normal, color = if (urgent) HRED else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp)) {
                    OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun HrNoHeadDialog(c: HrController, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HRED).padding(14.dp)) {
                    Text("Schools without a Head", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        if (c.noHead.isEmpty()) Text("All schools in the current filter have an active Head Teacher assigned.", fontSize = 13.sp)
                        else Text(c.noHead.size.toString() + " school(s) in the current filter have no staff with Working as Head = Yes.", fontSize = 12.sp)
                    }
                    for (s in c.noHead) {
                        item {
                            Column {
                                Text("EMIS " + s.e + (if (s.s.isNotEmpty()) " · " + s.s else ""), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(listOf(s.d, s.w, s.t, s.m).filter { it.isNotEmpty() }.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp)) {
                    OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun HCard(value: String, label: String, sub: String, color: Color, modifier: Modifier, onClick: (() -> Unit)?) {
    val m = if (onClick != null) modifier.clickable { onClick() } else modifier
    Card(
        modifier = m,
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = color)
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(sub, fontSize = 11.sp, color = if (onClick != null) color else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HPanel(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
private fun HDrop(label: String, placeholder: String, values: List<String>, selected: String, enabled: Boolean, modifier: Modifier, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 2.dp))
        Box {
            OutlinedButton(
                onClick = { open = true },
                enabled = enabled,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier.fillMaxWidth().height(40.dp),
            ) {
                Text(if (selected.isEmpty()) placeholder else selected, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                Text("▾", fontSize = 12.sp)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text(placeholder) }, onClick = { open = false; onPick("") })
                for (v in values) {
                    DropdownMenuItem(text = { Text(v) }, onClick = { open = false; onPick(v) })
                }
            }
        }
    }
}

@Composable
private fun HrPickerDialog(c: HrController) {
    val q = c.pickerQuery.trim().lowercase()
    val visible = c.pickerColumns.filter { q.isEmpty() || it.lowercase().contains(q) }
    Dialog(onDismissRequest = { c.cancelPicker() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HBLUE).padding(14.dp)) {
                    Text(c.pickerTitle, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    OutlinedTextField(
                        value = c.pickerQuery, onValueChange = { c.pickerQuery = it }, placeholder = { Text("Search column name…") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { c.pickVisible(true) }) { Text("Select all") }
                        TextButton(onClick = { c.pickVisible(false) }) { Text("Clear") }
                        Spacer(Modifier.weight(1f))
                        Text(c.pickerChecked.size.toString() + " of " + c.pickerColumns.size + " selected", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp)) {
                    for (col in visible) {
                        item {
                            Row(Modifier.fillMaxWidth().clickable { c.togglePick(col) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = col in c.pickerChecked, onCheckedChange = { c.togglePick(col) })
                                Text(col, fontSize = 14.sp)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.cancelPicker() }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = { c.confirmPicker() }, modifier = Modifier.weight(1f)) { Text("Download") }
                }
            }
        }
    }
}

/** The lines shown on a card for each table-style list (header names as the web uses them). */
private fun tableLines(key: String, r: Map<String, String>): List<String> {
    fun j(vararg keys: String): String = keys.map { r[it] ?: "" }.filter { it.isNotEmpty() }.joinToString(" · ")
    return when (key) {
        "AwaitingPosting" -> listOf(j("Personal No", "Designation", "BPS"), j("Status", "Reason"), j("Previous School", "Entry Date"), j("Previous EMIS", "Previous Markaz", "Previous Tehsil"))
        "TemporaryDuty" -> listOf(j("Personal No", "Designation"), j("Original School"), "→ " + (r["Temporary School"] ?: ""), j("Start Date", "Till Date", "Order Number"))
        "Transfer_History" -> listOf(j("Event Type", "Effective Date", "Notification No"), j("From EMIS", "To EMIS"), j("To School"), j("Changes Made by", "Time"))
        "Promotions_History" -> listOf(j("Old Designation", "New Designation"), j("Old BPS", "New BPS", "Effective Date"), j("Notification No"), j("Changes Made by", "Time"))
        "TD_History" -> listOf(j("Event", "Action Date & Time"), j("Temporary School", "EMIS Code"), j("Order Number", "Start Date", "Till Date"), j("Personal No"))
        "AwaitingPosting_History" -> listOf(j("Previous Status", "Action Date & Time"), j("Assigned School", "EMIS Code"), j("Assigned By", "Assignment Source"), j("Remarks"))
        else -> emptyList()
    }.filter { it.isNotEmpty() }
}

@Composable
private fun HrTableRowCard(key: String, r: Map<String, String>, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            val title = (r["Employee Name"] ?: "").ifEmpty { (r["Employee Personal No"] ?: "").ifEmpty { "—" } }
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            for (line in tableLines(key, r)) Text(line, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HrTableDetailDialog(c: HrController, headers: List<String>, r: Map<String, String>, user: UserProfile, openWeb: (String?) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HBLUE).padding(14.dp)) {
                    Text((r["Employee Name"] ?: "").ifEmpty { "View Details" }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (h in headers) {
                        val v = r[h] ?: ""
                        if (v.isEmpty()) continue
                        item {
                            Column {
                                Text(h.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(v, fontSize = 14.sp)
                            }
                        }
                    }
                }
                val key = c.sheet.key
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (key == "AwaitingPosting") {
                        Button(onClick = { c.openAssign(r) }, enabled = !c.acting, modifier = Modifier.fillMaxWidth()) { Text("Assign") }
                    }
                    if (key == "TemporaryDuty") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { c.askCompleteTd(r) }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Complete") }
                            OutlinedButton(onClick = { c.askCancelTd(r) }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Cancel") }
                        }
                    }
                    if (key == "AwaitingPosting_History" && r["_canRevert"] == "1") {
                        Button(onClick = { c.askRevertAwaiting(r) }, enabled = !c.acting, modifier = Modifier.fillMaxWidth()) { Text("Revert to Awaiting Posting") }
                    }
                    if ((key == "Transfer_History" || key == "Promotions_History") && (r["_row"] ?: "").isNotEmpty()) {
                        Button(onClick = { c.askRevertEvent(r) }, enabled = !c.acting, modifier = Modifier.fillMaxWidth()) {
                            Text(if (key == "Transfer_History") "↩ Undo Transfer" else "↩ Undo Promotion")
                        }
                    }
                    ManifestActionButtons("hr", "row", c.sheet.key, r, user, openWeb) { msg -> c.afterManifestWrite(msg) }
                    OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun HrAssignDialog(c: HrController) {
    val r = c.assignRow ?: return
    Dialog(onDismissRequest = { c.closeAssign() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HBLUE).padding(14.dp)) {
                    Text("Assign Employee", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text((r["Employee Name"] ?: "").ifEmpty { r["Personal No"] ?: "" }, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        (r["Designation"] ?: "") + " · BPS-" + (r["BPS"] ?: "").ifEmpty { "—" } + " · Previously at " + (r["Previous School"] ?: "").ifEmpty { "—" },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Order Type *", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (c.aType == "temporary_duty") Button(onClick = { c.pickAssignType("temporary_duty") }) { Text("Temporary Duty", fontSize = 12.sp) }
                        else OutlinedButton(onClick = { c.pickAssignType("temporary_duty") }) { Text("Temporary Duty", fontSize = 12.sp) }
                        if (c.aType == "permanent_adjustment") Button(onClick = { c.pickAssignType("permanent_adjustment") }) { Text("Permanent Adjustment", fontSize = 12.sp) }
                        else OutlinedButton(onClick = { c.pickAssignType("permanent_adjustment") }) { Text("Permanent Adjustment", fontSize = 12.sp) }
                    }
                    Text(
                        if (c.aType == "permanent_adjustment") "Permanent Adjustment: normal transfer rules (vacant post, designation, grade) are checked automatically before this assignment is confirmed."
                        else if (c.aType == "temporary_duty") "Temporary Duty: no vacancy, SNE, or transfer eligibility checks apply. The employee stays visible at both schools and remains in Awaiting Posting, marked \"On Temporary Duty\"."
                        else "Select an order type above — Permanent Adjustment checks normal transfer rules (vacant post, designation, grade). Temporary Duty skips those checks.",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = c.aQuery, onValueChange = { c.onAssignQuery(it) }, label = { Text("Target EMIS Code / Search destination school") },
                        placeholder = { Text("Start typing a school name or EMIS…") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    if (c.aSearching) Text("Searching…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (h in c.aHits) {
                        Column(Modifier.fillMaxWidth().clickable { c.pickSchool(h) }.padding(vertical = 4.dp)) {
                            Text(h.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("EMIS " + h.emis + " · " + h.tehsil + ", " + h.district, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    OutlinedTextField(
                        value = c.aOrderNo, onValueChange = { c.aOrderNo = it }, label = { Text("Order Number *") },
                        placeholder = { Text("Order / notification number") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = c.aOrderDate, onValueChange = { c.aOrderDate = it }, label = { Text("Order Date * (YYYY-MM-DD)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    if (c.aType == "temporary_duty") {
                        OutlinedTextField(
                            value = c.aStart, onValueChange = { c.aStart = it }, label = { Text("Start Date * (YYYY-MM-DD)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = c.aEnd, onValueChange = { c.aEnd = it }, label = { Text("Till Date (optional, YYYY-MM-DD)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.closeAssign() }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = { c.submitAssign() }, enabled = c.aEmis.isNotEmpty() && !c.acting, modifier = Modifier.weight(1f)) { Text("Confirm") }
                }
            }
        }
    }
}

@Composable
private fun HrTdFromStaffDialog(c: HrController) {
    val r = c.tsfRow ?: return
    Dialog(onDismissRequest = { c.closeTdFromStaff() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HBLUE).padding(14.dp)) {
                    Text("Assign Temporary Duty", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(r.f("name_of_teacher").ifEmpty { r.f("personal_no") }, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        r.f("designation") + " · P.No " + r.f("personal_no") + " · Currently at EMIS " + r.f("school_emis_code").ifEmpty { "—" },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = c.tsfQuery, onValueChange = { c.onTsfQuery(it) }, label = { Text("Temporary School (search by name or EMIS) *") },
                        placeholder = { Text("Type school name or EMIS…") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    if (c.tsfSearching) Text("Searching…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (h in c.tsfHits) {
                        Column(Modifier.fillMaxWidth().clickable { c.pickTsfSchool(h) }.padding(vertical = 4.dp)) {
                            Text(h.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("EMIS " + h.emis + " | " + h.tehsil + ", " + h.district, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (c.tsfEmis.isNotEmpty()) Text("✓ Selected EMIS " + c.tsfEmis, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HGREEN)
                    OutlinedTextField(
                        value = c.tsfOrderNo, onValueChange = { c.tsfOrderNo = it }, label = { Text("Order Number (optional)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = c.tsfOrderDate, onValueChange = { c.tsfOrderDate = it }, label = { Text("Order Date (optional) (YYYY-MM-DD)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = c.tsfStart, onValueChange = { c.tsfStart = it }, label = { Text("Start Date * (YYYY-MM-DD)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = c.tsfEnd, onValueChange = { c.tsfEnd = it }, label = { Text("End Date (optional) (YYYY-MM-DD)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = c.tsfRemarks, onValueChange = { c.tsfRemarks = it }, label = { Text("Remarks (optional)") },
                        modifier = Modifier.fillMaxWidth().height(110.dp),
                    )
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.closeTdFromStaff() }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = { c.submitTdFromStaff() }, enabled = !c.acting, modifier = Modifier.weight(1f)) { Text("Assign Temporary Duty") }
                }
            }
        }
    }
}

private val HR_REVERT_STAFF_SHEETS = setOf("Retirement", "Resignation", "Deceased", "Termination", "Deleted_Archive")

@Composable
private fun HrRenewDialog(c: HrController) {
    val r = c.rcRow ?: return
    val emisReady = if (c.rcReassign) c.rcEmis.isNotEmpty() else r.f("school_emis_code").isNotEmpty()
    Dialog(onDismissRequest = { c.closeRenew() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HBLUE).padding(14.dp)) {
                    Text("🔄 Renew Contract", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HPanel {
                        Text("Staff", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Name: " + r.f("name_of_teacher") + " | P.No: " + r.f("personal_no"), fontSize = 13.sp)
                        Text("Designation: " + r.f("designation") + " | BPS: " + r.f("bps"), fontSize = 13.sp)
                        Text("Contract Ended: " + r.f("contract_end_date").ifEmpty { "—" }, fontSize = 13.sp)
                    }
                    if (!c.rcReassign) {
                        HPanel {
                            Text("Posting on Renewal", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("🏫 Restoring to original school: " + r.f("school_name").ifEmpty { "—" } + " (EMIS " + r.f("school_emis_code").ifEmpty { "—" } + ")", fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = { c.toggleRcReassign() }) { Text("Reassign to a different school instead", fontSize = 12.sp) }
                    } else {
                        OutlinedTextField(
                            value = c.rcQuery, onValueChange = { c.onRcQuery(it) }, label = { Text("New School (search by name or EMIS) *") },
                            placeholder = { Text("Type school name or EMIS…") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        if (c.rcSearching) Text("Searching…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for (h in c.rcHits) {
                            Column(Modifier.fillMaxWidth().clickable { c.pickRcSchool(h) }.padding(vertical = 4.dp)) {
                                Text(h.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("EMIS " + h.emis + " | " + h.tehsil + ", " + h.district, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (c.rcEmis.isNotEmpty()) Text("✓ Selected EMIS " + c.rcEmis, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HGREEN)
                        if (r.f("school_emis_code").isNotEmpty()) {
                            OutlinedButton(onClick = { c.toggleRcReassign() }) { Text("Cancel — restore to original school instead", fontSize = 12.sp) }
                        }
                    }
                    OutlinedTextField(
                        value = c.rcOrder, onValueChange = { c.rcOrder = it }, label = { Text("Contract Renewal Order Number *") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = c.rcDate, onValueChange = { c.rcDate = it }, label = { Text("New Contract End Date * (YYYY-MM-DD)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.closeRenew() }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = { c.submitRenew() }, enabled = !c.acting && emisReady, modifier = Modifier.weight(1f)) { Text("Confirm Renewal") }
                }
            }
        }
    }
}

@Composable
private fun HrTransferInDialog(c: HrController) {
    val s = c.tiStaff
    val isActive = s != null && s.f("status") == "active"
    Dialog(onDismissRequest = { c.closeTransferIn() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(HBLUE).padding(14.dp)) {
                    Text("Transfer In", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = c.tiPno, onValueChange = { c.tiPno = it.filter { ch -> ch in '0'..'9' }.take(8) }, label = { Text("Employee Personal No. *") },
                        placeholder = { Text("8-digit Personal No.") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { c.findTransferInStaff() }, enabled = !c.tiBusy) { Text("Find", fontSize = 12.sp) }
                    if (c.tiMsg.isNotEmpty()) Text(c.tiMsg, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "The employee can be posted anywhere. Only the new school must be in your jurisdiction.",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (s != null) {
                        HPanel {
                            Text("Current Assignment", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Employee: " + s.f("name_of_teacher") + " | P.No: " + s.f("personal_no"), fontSize = 13.sp)
                            Text("Designation: " + s.f("designation") + " | BPS: " + s.f("bps"), fontSize = 13.sp)
                            Text("EMIS: " + s.f("school_emis_code") + " | School: " + s.f("school_name"), fontSize = 13.sp)
                            Text("Markaz: " + s.f("markaz_name") + " | Tehsil: " + s.f("tehsil") + " | District: " + s.f("district"), fontSize = 13.sp)
                        }
                        if (!isActive) {
                            Text("Only active employees can be transferred in (status: " + s.f("status") + ").", fontSize = 12.sp, color = HRED)
                        } else {
                            OutlinedTextField(
                                value = c.xTarget, onValueChange = { c.onTransferInEmis(it) }, label = { Text("New School EMIS Code (in your jurisdiction) *") },
                                placeholder = { Text("8-digit EMIS code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (c.xTargetErr.isNotEmpty()) Text(c.xTargetErr, fontSize = 12.sp, color = HRED)
                            val info = c.xTargetInfo
                            if (info != null) {
                                HPanel {
                                    Text("✓ New School Found", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HGREEN)
                                    Text(info.schoolName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Tehsil: " + info.tehsil + " | Markaz: " + info.markaz, fontSize = 12.sp)
                                }
                            }
                            OutlinedTextField(
                                value = c.xNotif, onValueChange = { c.xNotif = it }, label = { Text("Notification No. *") },
                                placeholder = { Text("Transfer order / notification number") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = c.xDate, onValueChange = { c.xDate = it }, label = { Text("Date of Joining New School * (YYYY-MM-DD)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.closeTransferIn() }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = { c.submitTransferIn() }, enabled = !c.acting && isActive, modifier = Modifier.weight(1f)) { Text("Confirm Transfer In") }
                }
            }
        }
    }
}

@Composable
private fun HrActionDialog(c: HrController) {
    val r = c.actRow ?: return
    val kind = c.actKind
    val titles = mapOf(
        "transfer" to "Transfer", "promotion" to "Promotion", "mutual" to "Mutual Transfer", "retirement" to "Retirement", "resignation" to "Resignation", "termination" to "Termination",
        "death" to "Death Case", "endcontract" to "End Contract",
    )
    val requiresNotif = kind == "retirement" || kind == "death" || kind == "termination"
    Dialog(onDismissRequest = { c.closeAction() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(if (kind == "transfer" || kind == "promotion" || kind == "mutual") HBLUE else HRED).padding(14.dp)) {
                    Text(titles[kind] ?: kind, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HPanel {
                        Text(if (kind == "transfer") "Current Assignment" else if (kind == "promotion") "Current Record" else if (kind == "mutual") "Employee" else "Staff", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Teacher: " + r.f("name_of_teacher") + " | P.No: " + r.f("personal_no"), fontSize = 13.sp)
                        if (kind == "transfer") {
                            Text("EMIS: " + r.f("school_emis_code") + " | Markaz: " + r.f("markaz_name"), fontSize = 13.sp)
                        } else if (kind == "mutual") {
                            Text("EMIS: " + r.f("school_emis_code") + " | School: " + r.f("school_name"), fontSize = 13.sp)
                            Text("Markaz: " + r.f("markaz_name") + " | BPS: " + r.f("bps"), fontSize = 13.sp)
                        } else {
                            Text("Designation: " + r.f("designation") + " | BPS: " + r.f("bps"), fontSize = 13.sp)
                            if (kind == "endcontract") Text("School: " + r.f("school_name"), fontSize = 13.sp)
                        }
                    }
                    if (kind == "transfer") {
                        OutlinedTextField(
                            value = c.xTarget, onValueChange = { c.onTargetEmis(it) }, label = { Text("Target EMIS Code (New School) *") },
                            placeholder = { Text("8-digit EMIS") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (c.xTargetErr.isNotEmpty()) Text(c.xTargetErr, fontSize = 12.sp, color = HRED)
                        val info = c.xTargetInfo
                        if (info != null) {
                            HPanel {
                                Text("✓ New School Found", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HGREEN)
                                Text(info.schoolName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("District: " + info.district + " | Wing: " + info.wing, fontSize = 12.sp)
                                Text("Tehsil: " + info.tehsil + " | Markaz: " + info.markaz, fontSize = 12.sp)
                            }
                        }
                        OutlinedTextField(
                            value = c.xNotif, onValueChange = { c.xNotif = it }, label = { Text("Notification No. *") },
                            placeholder = { Text("Transfer order number") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = c.xDate, onValueChange = { c.xDate = it }, label = { Text("Date of Joining New School * (YYYY-MM-DD)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        Text("Replaces Date of Posting in Present School.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (kind == "promotion") {
                        OutlinedTextField(
                            value = c.xNotif, onValueChange = { c.xNotif = it }, label = { Text("Notification No. *") },
                            placeholder = { Text("Promotion order / notification number") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        HDrop("New Designation *", "Select…", HrApi.PROMOTION_DESIGNATIONS, c.pDesig, true, Modifier.fillMaxWidth()) { c.pDesig = it }
                        OutlinedTextField(
                            value = c.pBps, onValueChange = { c.pBps = it.filter { ch -> ch in '0'..'9' }.take(2) }, label = { Text("New BPS (Scale) * (1–22)") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = c.xTarget, onValueChange = { c.onTargetEmis(it) }, label = { Text("Target EMIS Code (New School after Promotion) *") },
                            placeholder = { Text("8-digit EMIS code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (c.xTargetErr.isNotEmpty()) Text(c.xTargetErr, fontSize = 12.sp, color = HRED)
                        val pInfo = c.xTargetInfo
                        if (pInfo != null) {
                            HPanel {
                                Text("✓ Target School Found", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HGREEN)
                                Text(pInfo.schoolName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("District: " + pInfo.district + " | Wing: " + pInfo.wing, fontSize = 12.sp)
                                Text("Tehsil: " + pInfo.tehsil + " | Markaz: " + pInfo.markaz, fontSize = 12.sp)
                            }
                        }
                        OutlinedTextField(
                            value = c.xPost, onValueChange = { c.xPost = it }, label = { Text("Date of Posting in Present School (col Q) (YYYY-MM-DD)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        Text("Leave blank to keep current value.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = c.xDate, onValueChange = { c.xDate = it }, label = { Text("Date of Joining in Present Scale (col R) * (YYYY-MM-DD)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (kind == "mutual") {
                        OutlinedTextField(
                            value = c.xTarget, onValueChange = { c.onTargetEmis(it) }, label = { Text("Target EMIS Code (School To Swap With) *") },
                            placeholder = { Text("8-digit EMIS code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (c.xTargetErr.isNotEmpty()) Text(c.xTargetErr, fontSize = 12.sp, color = HRED)
                        val mInfo = c.xTargetInfo
                        if (mInfo != null) {
                            HPanel {
                                Text("✓ School Found", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HGREEN)
                                Text(mInfo.schoolName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("District: " + mInfo.district + " | Wing: " + mInfo.wing, fontSize = 12.sp)
                                Text("Tehsil: " + mInfo.tehsil + " | Markaz: " + mInfo.markaz, fontSize = 12.sp)
                            }
                        }
                        Text("Mutual transfer can be within or outside your own jurisdiction.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { c.findCandidates() }, enabled = mInfo != null && !c.mBusy) { Text("Find BPS-" + r.f("bps") + " Employees", fontSize = 12.sp) }
                        if (c.mWarn) {
                            Text(
                                "⚠ Showing employees only within your own jurisdiction — the cross-jurisdiction search (staff_by_emis_bps_privileged) isn't installed yet, " +
                                    "so employees at this school outside your own district/wing/tehsil/markaz won't appear here. Ask an admin to run sql/mutual_transfer_setup.sql.",
                                fontSize = 11.sp, color = Color(0xFFB45309),
                            )
                        }
                        if (c.mMsg.isNotEmpty()) Text(c.mMsg, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (c.mCands.isNotEmpty()) Text("CHOOSE AN EMPLOYEE TO SWAP WITH", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for (cand in c.mCands) {
                            val picked = c.mSel?.personalNo == cand.personalNo
                            Column(
                                Modifier.fillMaxWidth().clickable { c.pickCandidate(cand) }
                                    .background(if (picked) Color(0xFFDBEAFE) else Color.Transparent, RoundedCornerShape(8.dp)).padding(8.dp),
                            ) {
                                Text(cand.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("P.No: " + cand.personalNo + " | " + cand.designation + " | BPS-" + cand.bps, fontSize = 12.sp)
                                Text(cand.schoolName + " — " + cand.markaz, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val picked = c.mSel
                        if (picked != null) {
                            HPanel {
                                Text(r.f("name_of_teacher") + " (" + r.f("school_emis_code") + ") ⇄ " + picked.schoolName + " (" + picked.emis + ")", fontSize = 12.sp)
                                Text(picked.name + " (" + picked.emis + ") ⇄ " + r.f("school_name") + " (" + r.f("school_emis_code") + ")", fontSize = 12.sp)
                            }
                            OutlinedTextField(
                                value = c.xNotif, onValueChange = { c.xNotif = it }, label = { Text("Notification No. *") },
                                placeholder = { Text("Mutual transfer order / notification number") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = c.xDate, onValueChange = { c.xDate = it; if (c.xDateB.isEmpty()) c.xDateB = it },
                                label = { Text("Date of Joining New School — " + r.f("name_of_teacher") + " * (YYYY-MM-DD)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = c.xDateB, onValueChange = { c.xDateB = it }, label = { Text("Date of Joining New School — " + picked.name + " * (YYYY-MM-DD)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            Text("Defaults to the same date as above — edit if they join on different days.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else if (kind == "endcontract") {
                        OutlinedTextField(
                            value = c.xDate, onValueChange = { c.xDate = it }, label = { Text("Contract End Date * (YYYY-MM-DD)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = c.xOrder, onValueChange = { c.xOrder = it }, label = { Text("Contract End Order Number (Optional)") },
                            placeholder = { Text("e.g. letter/order reference") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = c.xRemarks, onValueChange = { c.xRemarks = it }, label = { Text("Remarks (Optional)") },
                            modifier = Modifier.fillMaxWidth().height(110.dp),
                        )
                    } else {
                        OutlinedTextField(
                            value = c.xNotif, onValueChange = { c.xNotif = it },
                            label = { Text(if (requiresNotif) "Notification No. *" else "Notification No. (Optional)") },
                            placeholder = { Text(if (requiresNotif) "Required" else "e.g. letter/order reference") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = c.xDate, onValueChange = { c.xDate = it }, label = { Text("Effective Date (YYYY-MM-DD)" + (if (requiresNotif) " *" else "")) },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.closeAction() }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = { c.submitAction() }, enabled = !c.acting && (kind != "mutual" || c.mSel != null), modifier = Modifier.weight(1f)) {
                        Text(if (kind == "transfer") "Confirm Transfer" else if (kind == "promotion") "Confirm Promotion" else if (kind == "mutual") "Confirm Mutual Transfer" else if (kind == "endcontract") "Confirm End Contract" else "Submit " + (titles[kind] ?: kind))
                    }
                }
            }
        }
    }
}
