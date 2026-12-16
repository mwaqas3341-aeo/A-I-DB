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
import com.mwaqas.aidb.shell.data.IaData
import com.mwaqas.aidb.shell.data.InspectionApi
import com.mwaqas.aidb.shell.data.SchoolsExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class InspectionUi(
    val loading: Boolean = false,
    val data: IaData? = null,
    val error: String? = null,
)

/** Inspection Allowance, read only: profile, rate, prepared months and bill history. */
class InspectionViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AuthRepository.get(app)
    private val _ui = MutableStateFlow(InspectionUi())
    val ui: StateFlow<InspectionUi> = _ui.asStateFlow()
    private val _export = MutableStateFlow(ExportUi())
    val export: StateFlow<ExportUi> = _export.asStateFlow()

    private var user: UserProfile? = null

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
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.value = _ui.value.copy(loading = false, error = friendly(e))
            }
        }
    }

    /** Saves the bill history as an Excel file in Downloads. */
    fun exportHistory() {
        val d = _ui.value.data ?: return
        if (_export.value.running || d.history.isEmpty()) return
        _export.value = ExportUi(running = true)
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.Default) {
                    SchoolsExport.buildSimple("Bill history", InspectionApi.exportHeaders(), InspectionApi.exportRows(d.history))
                }
                val ctx = getApplication<Application>()
                val name = "Inspection_Allowance_History_" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".xlsx"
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
        e is AuthException -> if (e.kind == AuthError.NETWORK) "You are offline. Connect to the internet to load your bills." else e.kind.userMessage()
        else -> "Could not load your inspection allowance. Try again."
    }
}
