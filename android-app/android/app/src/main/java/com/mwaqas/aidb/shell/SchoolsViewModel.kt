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
import com.mwaqas.aidb.shell.data.DetailField
import com.mwaqas.aidb.shell.data.Scope
import com.mwaqas.aidb.shell.data.SchoolKind
import com.mwaqas.aidb.shell.data.SchoolRow
import com.mwaqas.aidb.shell.data.SchoolsApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mwaqas.aidb.shell.data.SavedFile
import com.mwaqas.aidb.shell.data.SchoolsExport
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SchoolsUi(
    val kind: SchoolKind = SchoolKind.SED,
    val search: String = "",
    val rows: List<SchoolRow> = emptyList(),
    val total: Long = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
) {
    val canLoadMore: Boolean get() = rows.size < total
}

data class ExportUi(
    val running: Boolean = false,
    val saved: SavedFile? = null,
    val message: String? = null,
    val error: String? = null,
)

data class SchoolDetailUi(
    val title: String = "",
    val loading: Boolean = false,
    val fields: List<DetailField> = emptyList(),
    val error: String? = null,
)

/**
 * School lists, read only. Users with only a primary posting get server-side paging and search.
 * Users with extra areas or schools get the whole (compact) list once, narrowed here with the
 * portal's own scope rules, then searched locally.
 */
class SchoolsViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AuthRepository.get(app)
    private val _ui = MutableStateFlow(SchoolsUi())
    val ui: StateFlow<SchoolsUi> = _ui.asStateFlow()
    private val _detail = MutableStateFlow(SchoolDetailUi())
    val detail: StateFlow<SchoolDetailUi> = _detail.asStateFlow()

    private val _export = MutableStateFlow(ExportUi())
    val export: StateFlow<ExportUi> = _export.asStateFlow()

    private var user: UserProfile? = null
    private var job: Job? = null
    private var scopedAll: List<SchoolRow>? = null   // cache for extra-scope users, per kind
    private var scopedKind: SchoolKind? = null

    fun start(u: UserProfile) {
        if (user?.id == u.id && _ui.value.rows.isNotEmpty()) return
        user = u
        scopedAll = null
        scopedKind = null
        reload(_ui.value.kind, _ui.value.search)
    }

    fun selectKind(k: SchoolKind) {
        if (k == _ui.value.kind) return
        scopedAll = null
        scopedKind = null
        reload(k, "")
    }

    private var searchJob: Job? = null
    fun onSearch(text: String) {
        _ui.value = _ui.value.copy(search = text)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(350)
            reload(_ui.value.kind, text)
        }
    }

    fun refresh() {
        scopedAll = null
        scopedKind = null
        reload(_ui.value.kind, _ui.value.search)
    }

    private fun reload(kind: SchoolKind, search: String) {
        val u = user ?: return
        job?.cancel()
        _ui.value = SchoolsUi(kind = kind, search = search, loading = true)
        job = viewModelScope.launch {
            try {
                val token = repo.accessToken()
                if (Scope.hasExtraScope(u)) {
                    if (scopedAll == null || scopedKind != kind) {
                        scopedAll = SchoolsApi.allScoped(kind, u, token)
                        scopedKind = kind
                    }
                    val all = scopedAll!!.filter { SchoolsApi.matches(it, search) }
                    _ui.value = SchoolsUi(kind = kind, search = search, rows = all.take(SchoolsApi.PAGE_SIZE), total = all.size.toLong())
                    localAll = all
                } else {
                    val p = SchoolsApi.page(kind, u, token, search, 0)
                    _ui.value = SchoolsUi(kind = kind, search = search, rows = p.rows, total = p.total)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.value = SchoolsUi(kind = kind, search = search, error = friendly(e))
            }
        }
    }

    private var localAll: List<SchoolRow> = emptyList()

    fun loadMore() {
        val u = user ?: return
        val cur = _ui.value
        if (cur.loading || cur.loadingMore || !cur.canLoadMore) return
        _ui.value = cur.copy(loadingMore = true)
        job = viewModelScope.launch {
            try {
                if (Scope.hasExtraScope(u)) {
                    val next = localAll.drop(cur.rows.size).take(SchoolsApi.PAGE_SIZE)
                    _ui.value = _ui.value.copy(rows = cur.rows + next, loadingMore = false)
                } else {
                    val p = SchoolsApi.page(cur.kind, u, repo.accessToken(), cur.search, cur.rows.size)
                    _ui.value = _ui.value.copy(rows = cur.rows + p.rows, total = p.total, loadingMore = false)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.value = _ui.value.copy(loadingMore = false, error = friendly(e))
            }
        }
    }

    /** Exports the whole current list (same group, scope and search as shown) to an Excel file in Downloads. */
    fun exportList() {
        val u = user ?: return
        if (_export.value.running) return
        val kind = _ui.value.kind
        val search = _ui.value.search
        _export.value = ExportUi(running = true)
        viewModelScope.launch {
            try {
                val token = repo.accessToken()
                val res = withContext(Dispatchers.Default) { SchoolsExport.buildXlsx(kind, u, token, search) }
                if (res.rowCount == 0) {
                    _export.value = ExportUi(message = "No schools to export.")
                    return@launch
                }
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val name = kind.label + "_Schools_" + stamp + ".xlsx"
                val ctx = getApplication<Application>()
                val saved = withContext(Dispatchers.IO) { SchoolsExport.saveToDownloads(ctx, name, SchoolsExport.XLSX_MIME, res.bytes) }
                _export.value = ExportUi(saved = saved, message = String.format("%,d schools saved to Downloads as %s", res.rowCount, saved.name))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val msg = if (e is NetworkException || e is AuthException) friendly(e) else "Could not create the Excel file. Try again."
                _export.value = ExportUi(error = msg)
            }
        }
    }

    fun dismissExport() {
        _export.value = ExportUi()
    }

    private var openRow: SchoolRow? = null

    /** Location editing is offered for public (SED and Outsourced) schools only. */
    fun canEditLocation() = _ui.value.kind == SchoolKind.SED || _ui.value.kind == SchoolKind.OUTSOURCED

    suspend fun saveLocation(changes: Map<String, String>) {
        val row = openRow ?: return
        SchoolsApi.updateLocation(_ui.value.kind, row.id, changes, repo.accessToken())
        openDetail(row)
    }

    fun openDetail(row: SchoolRow) {
        openRow = row
        _detail.value = SchoolDetailUi(title = row.name.ifBlank { row.id }, loading = true)
        viewModelScope.launch {
            try {
                val f = SchoolsApi.detail(_ui.value.kind, row.id, repo.accessToken())
                _detail.value = _detail.value.copy(loading = false, fields = f)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _detail.value = _detail.value.copy(loading = false, error = friendly(e))
            }
        }
    }

    private fun friendly(e: Throwable): String = when {
        e is NetworkException -> "No internet connection."
        e is AuthException -> if (e.kind == AuthError.NETWORK) "You are offline. Connect to the internet to load schools." else e.kind.userMessage()
        else -> "Could not load schools. Try again."
    }
}
