package com.mwaqas.aidb.shell

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mwaqas.aidb.shell.auth.AuthError
import com.mwaqas.aidb.shell.auth.AuthException
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.NetworkException
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.auth.userMessage
import com.mwaqas.aidb.shell.data.SchoolsExport
import com.mwaqas.aidb.shell.data.VisitApi
import com.mwaqas.aidb.shell.data.VisitEntry
import com.mwaqas.aidb.shell.data.VisitMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class VisitsUi(
    val loading: Boolean = false,
    val months: List<VisitMonth> = emptyList(),
    val error: String? = null,
)

data class VisitDetailUi(
    val month: VisitMonth? = null,
    val showActual: Boolean = false,
    val loading: Boolean = false,
    val planned: List<VisitEntry> = emptyList(),
    val actual: List<VisitEntry> = emptyList(),
    val error: String? = null,
) {
    val entries: List<VisitEntry> get() = if (showActual) actual else planned
    val hasPlanned: Boolean get() = month?.plannedId != null
    val hasActual: Boolean get() = month?.actualId != null
}

/** Visit Planner, read only: the user's saved months, and the planned / actual entries of one month. */
class VisitsViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AuthRepository.get(app)
    private val _ui = MutableStateFlow(VisitsUi())
    val ui: StateFlow<VisitsUi> = _ui.asStateFlow()
    private val _detail = MutableStateFlow(VisitDetailUi())
    val detail: StateFlow<VisitDetailUi> = _detail.asStateFlow()
    private val _export = MutableStateFlow(ExportUi())
    val export: StateFlow<ExportUi> = _export.asStateFlow()

    private var user: UserProfile? = null

    fun start(u: UserProfile) {
        if (user?.id == u.id && _ui.value.months.isNotEmpty()) return
        user = u
        refresh()
    }

    fun refresh() {
        val u = user ?: return
        _ui.value = _ui.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val list = VisitApi.months(u.id, repo.accessToken())
                _ui.value = VisitsUi(loading = false, months = list)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.value = _ui.value.copy(loading = false, error = friendly(e))
            }
        }
    }

    fun openMonth(m: VisitMonth) {
        _export.value = ExportUi()
        _detail.value = VisitDetailUi(month = m, showActual = m.plannedId == null && m.actualId != null, loading = true)
        viewModelScope.launch {
            try {
                val token = repo.accessToken()
                val pid = m.plannedId
                val aid = m.actualId
                val planned = if (pid != null) VisitApi.plannedEntries(pid, token) else emptyList()
                val actual = if (aid != null) VisitApi.actualEntries(aid, token) else emptyList()
                _detail.value = _detail.value.copy(loading = false, planned = planned, actual = actual)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _detail.value = _detail.value.copy(loading = false, error = friendly(e))
            }
        }
    }

    fun showActual(actual: Boolean) {
        _detail.value = _detail.value.copy(showActual = actual)
        _export.value = ExportUi()
    }

    /** Saves the shown plan (planned or actual) as an Excel file in Downloads. */
    fun exportMonth() {
        val d = _detail.value
        val m = d.month ?: return
        if (_export.value.running || d.entries.isEmpty()) return
        val actual = d.showActual
        val entries = d.entries
        _export.value = ExportUi(running = true)
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.Default) {
                    SchoolsExport.buildSimple(
                        if (actual) "Actual visits" else "Visit plan",
                        VisitApi.exportHeaders(actual),
                        VisitApi.exportRows(entries, actual),
                    )
                }
                val ctx = getApplication<Application>()
                val name = "Visit_" + (if (actual) "Actual_" else "Plan_") + m.year + "-" + String.format(Locale.US, "%02d", m.month) + ".xlsx"
                val saved = withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(ctx, name, SchoolsExport.XLSX_MIME, bytes) }
                _export.value = ExportUi(saved = saved, message = "Saved to Downloads as " + saved.name)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _export.value = ExportUi(error = "Could not create the Excel file. Try again.")
            }
        }
    }

    fun dismissExport() {
        _export.value = ExportUi()
    }

    private fun friendly(e: Throwable): String = when {
        e is NetworkException -> "No internet connection."
        e is AuthException -> if (e.kind == AuthError.NETWORK) "You are offline. Connect to the internet to load visit plans." else e.kind.userMessage()
        else -> "Could not load visit plans. Try again."
    }
}
