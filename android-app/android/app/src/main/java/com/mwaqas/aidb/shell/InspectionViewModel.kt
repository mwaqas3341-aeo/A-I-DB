package com.mwaqas.aidb.shell

import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.AuthError
import com.mwaqas.aidb.shell.auth.AuthException
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.NetworkException
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.auth.userMessage
import com.mwaqas.aidb.shell.data.BillRenderer
import com.mwaqas.aidb.shell.data.IaData
import com.mwaqas.aidb.shell.data.IaRow
import com.mwaqas.aidb.shell.data.InspectionApi
import com.mwaqas.aidb.shell.data.SchoolsExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Months of a just-made bill that the Performance Certificate tab opens with (and locks), like the web portal. */
data class PerfPreselect(val year: Int, val months: List<Int>, val otherLabel: String)

data class InspectionUi(
    val loading: Boolean = false,
    val data: IaData? = null,
    val error: String? = null,
)

/** One row of the individual-mode form: Year, Month and the user's own deduction (typed text). */
data class IndEntry(val year: Int, val month: Int, val deduction: String)

/**
 * Inspection Allowance "My Bill" tab, same behaviour as the web portal's iaState logic:
 * collective months picked from what the Tehsil Representative prepared, or individual months with
 * the user's own deduction; the bill PDF is made by the web portal's own bill code.
 */
class InspectionViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AuthRepository.get(app)
    private val _ui = MutableStateFlow(InspectionUi())
    val ui: StateFlow<InspectionUi> = _ui.asStateFlow()
    private val _export = MutableStateFlow(ExportUi())
    val export: StateFlow<ExportUi> = _export.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _collCount = MutableStateFlow(1)
    val collCount: StateFlow<Int> = _collCount.asStateFlow()
    private val _collSel = MutableStateFlow<List<IaRow>>(emptyList())
    val collSel: StateFlow<List<IaRow>> = _collSel.asStateFlow()
    private val _indCount = MutableStateFlow(1)
    val indCount: StateFlow<Int> = _indCount.asStateFlow()
    private val _ind = MutableStateFlow<List<IndEntry>>(emptyList())
    val ind: StateFlow<List<IndEntry>> = _ind.asStateFlow()

    private val _perfPre = MutableStateFlow<PerfPreselect?>(null)
    val perfPreselect: StateFlow<PerfPreselect?> = _perfPre.asStateFlow()

    private var user: UserProfile? = null

    private fun keyOf(r: IaRow): String = r.year.toString() + "-" + r.month

    fun start(u: UserProfile) {
        if (user?.id == u.id && _ui.value.data != null) return
        user = u
        refresh()
    }

    fun refresh() {
        val u = user ?: return
        _ui.value = _ui.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val d = InspectionApi.load(u.id, repo.accessToken())
                _ui.value = InspectionUi(loading = false, data = d)
                seedCollective(d)
                if (_ind.value.isEmpty()) setIndCount(_indCount.value)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.value = _ui.value.copy(loading = false, error = friendly(e))
            }
        }
    }

    // ---- collective mode (same rules as iaRenderCollectiveWizard / iaOnCollectiveCountChange) ----

    private fun seedCollective(d: IaData) {
        if (d.prepared.isEmpty()) {
            _collSel.value = emptyList()
            _collCount.value = 1
            return
        }
        val never = d.prepared.filter { it.downloadedAt.isEmpty() }
        val seed = if (never.isNotEmpty()) never[never.size - 1] else d.prepared[d.prepared.size - 1]
        _collSel.value = listOf(seed)
        _collCount.value = 1
    }

    fun setCollCount(n: Int) {
        val d = _ui.value.data ?: return
        val maxAvailable = minOf(4, d.prepared.size)
        if (maxAvailable == 0) return
        val count = minOf(maxOf(n, 1), maxAvailable)
        val prev = _collSel.value
        val used = HashSet<String>()
        val next = ArrayList<IaRow>()
        for (i in 0 until count) {
            var entry: IaRow? = null
            if (i < prev.size) {
                val pk = keyOf(prev[i])
                entry = d.prepared.firstOrNull { keyOf(it) == pk }
            }
            if (entry == null || used.contains(keyOf(entry))) {
                entry = d.prepared.firstOrNull { !used.contains(keyOf(it)) }
            }
            if (entry != null) {
                used.add(keyOf(entry))
                next.add(entry)
            }
        }
        _collCount.value = count
        _collSel.value = next
    }

    fun setCollYear(i: Int, year: Int) {
        val d = _ui.value.data ?: return
        val first = d.prepared.firstOrNull { it.year == year } ?: return
        val list = _collSel.value.toMutableList()
        if (i < list.size) list[i] = first
        _collSel.value = list
    }

    fun setCollMonth(i: Int, month: Int) {
        val d = _ui.value.data ?: return
        val list = _collSel.value.toMutableList()
        if (i >= list.size) return
        val cur = list[i]
        val match = d.prepared.firstOrNull { it.year == cur.year && it.month == month } ?: return
        list[i] = match
        _collSel.value = list
    }

    // ---- individual mode (same rules as iaRenderWizardRows / iaWizardUpdate) ----

    fun setIndCount(n: Int) {
        val count = minOf(maxOf(n, 1), 4)
        val cal = Calendar.getInstance()
        val prev = _ind.value
        val next = ArrayList<IndEntry>()
        for (i in 0 until count) {
            next.add(if (i < prev.size) prev[i] else IndEntry(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, ""))
        }
        _indCount.value = count
        _ind.value = next
    }

    fun setIndYear(i: Int, year: Int) = updateInd(i) { it.copy(year = year) }

    fun setIndMonth(i: Int, month: Int) = updateInd(i) { it.copy(month = month) }

    fun setIndDeduction(i: Int, text: String) = updateInd(i) { it.copy(deduction = text) }

    private fun updateInd(i: Int, f: (IndEntry) -> IndEntry) {
        val list = _ind.value.toMutableList()
        if (i < list.size) list[i] = f(list[i])
        _ind.value = list
    }

    // ---- bill download ----

    fun toast(message: String?, error: String?) {
        _export.value = ExportUi(message = message, error = error)
    }

    /** "Download Bill (PDF)" in collective mode. */
    fun downloadCollective(activity: Activity) {
        val d = _ui.value.data ?: return
        if (_busy.value) return
        val selected = _collSel.value
        if (selected.isEmpty()) {
            toast(null, "Pick at least one month to download.")
            return
        }
        val keys = selected.map { keyOf(it) }
        if (keys.toSet().size != keys.size) {
            toast(null, "You picked the same month/year twice — choose different months.")
            return
        }
        runBill(activity, d, selected, true, "Bill downloaded.")
    }

    /** "Generate & Download Bill" in individual mode: saves the months first, then makes the bill. */
    fun generateIndividual(activity: Activity) {
        val d = _ui.value.data ?: return
        if (_busy.value) return
        if (d.profileIncomplete) {
            toast(null, "Complete your profile (DDEO Code / BPS Scale) before generating a bill.")
            return
        }
        val entries = _ind.value
        val keys = entries.map { it.year.toString() + "-" + it.month }
        if (keys.toSet().size != keys.size) {
            toast(null, "You picked the same month/year twice — choose different months.")
            return
        }
        _busy.value = true
        _export.value = ExportUi(running = true)
        viewModelScope.launch {
            try {
                val arr = JSONArray()
                for (e in entries) {
                    val ded = e.deduction.trim().toDoubleOrNull() ?: 0.0
                    arr.put(JSONObject().put("year", e.year).put("month", e.month).put("deduction", ded))
                }
                val token = repo.accessToken()
                val saved = InspectionApi.submitIndividual(arr.toString(), token)
                val rate = if (saved.first > 0.0) saved.first else d.rate
                val claims = saved.second.map { it.copy(rate = rate) }
                finishBill(activity, d, claims, false, "Bill generated and downloaded.")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val m = e.message ?: ""
                _export.value = ExportUi(error = "Error generating bill: " + (if (m.isNotBlank()) m else "try again"))
            } finally {
                _busy.value = false
            }
        }
    }

    private fun runBill(activity: Activity, d: IaData, rows: List<IaRow>, markDownloaded: Boolean, okMessage: String) {
        _busy.value = true
        _export.value = ExportUi(running = true)
        viewModelScope.launch {
            try {
                finishBill(activity, d, rows, markDownloaded, okMessage)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val m = e.message ?: ""
                _export.value = ExportUi(error = "Error generating bill: " + (if (m.isNotBlank()) m else "try again"))
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun finishBill(activity: Activity, d: IaData, rows: List<IaRow>, markDownloaded: Boolean, okMessage: String) {
        val claims = JSONArray()
        for (r in rows) {
            val rate = if (r.rate > 0.0) r.rate else d.rate
            claims.put(JSONObject().put("month", r.month).put("year", r.year).put("allowance_rate", rate).put("deduction", r.deduction).put("due", r.due))
        }
        val res = BillRenderer.render(activity, d.profileJson, claims.toString())
        val ctx = getApplication<Application>()
        val saved = withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(ctx, res.filename, "application/pdf", res.bytes) }
        if (markDownloaded) {
            val ids = rows.filter { it.id > 0L }.map { it.id }
            if (ids.isNotEmpty()) {
                try {
                    AuthApi.rpc("mark_inspection_allowance_downloaded", JSONObject().put("p_ids", JSONArray(ids)).toString(), repo.accessToken())
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
        }
        _export.value = ExportUi(saved = saved, message = okMessage + " (" + saved.name + ")")
        setPreselect(rows)
        refresh()
    }

    fun consumePreselect() {
        _perfPre.value = null
    }

    private fun setPreselect(rows: List<IaRow>) {
        if (rows.isEmpty()) return
        val counts = LinkedHashMap<Int, Int>()
        for (r in rows) counts[r.year] = (counts[r.year] ?: 0) + 1
        var primary = rows[0].year
        for ((y, c) in counts) if (c > (counts[primary] ?: 0)) primary = y
        val months = rows.filter { it.year == primary }.map { it.month }
        val others = rows.filter { it.year != primary }.joinToString(", ") { com.mwaqas.aidb.shell.data.VisitApi.MONTHS[it.month - 1] + " " + it.year }
        _perfPre.value = PerfPreselect(primary, months, others)
    }

    /** The 12 months of [year] for the certificate page (prepared flag, deduction, due). */
    suspend fun perfMonthsJson(year: Int): String {
        val d = _ui.value.data ?: throw Exception("Your bill details are not loaded yet.")
        val u = user ?: throw Exception("Not signed in.")
        return InspectionApi.perfMonthsJson(u.id, d.tehsil, d.wing, year, d.rate, repo.accessToken())
    }

    /** Same as [perfMonthsJson] for another AEO (a Tehsil Representative or admin preparing on their behalf). */
    suspend fun perfMonthsJsonFor(userId: String, tehsil: String, wing: String, year: Int): String {
        val d = _ui.value.data ?: throw Exception("Your bill details are not loaded yet.")
        return InspectionApi.perfMonthsJson(userId, tehsil, wing, year, d.rate, repo.accessToken())
    }

    /** Saves a finished Performance Certificate PDF to Downloads. */
    fun saveCertificate(name: String, bytes: ByteArray) {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val saved = withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(ctx, name, "application/pdf", bytes) }
                _export.value = ExportUi(saved = saved, message = "Certificate downloaded. (" + saved.name + ")")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _export.value = ExportUi(error = "Error generating certificate: could not save the file.")
            }
        }
    }

    fun dismissExport() {
        _export.value = ExportUi()
    }

    private fun friendly(e: Throwable): String = when {
        e is NetworkException -> "No internet connection."
        e is AuthException -> if (e.kind == AuthError.NETWORK) "You are offline. Connect to the internet to load your bills." else e.kind.userMessage()
        else -> "Could not load your inspection allowance. Try again."
    }
}
