package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.auth.parseContentRangeTotal
import org.json.JSONArray
import org.json.JSONObject

/** The school lists of the School General Data module (same groups as the Dashboard counts). */
enum class SchoolKind(
    val label: String,
    val table: String,
    /** The column that identifies a school in this table. */
    val idCol: String,
    val hasWing: Boolean,
    /** Fixed filters that define the group (status, category). */
    val groupFilters: List<String>,
) {
    SED("SED", "public_schools", "emis", true, listOf("status=eq.Active")),
    OUTSOURCED("Outsourced", "public_schools", "emis", true, listOf("status=eq.Out%20Sourced")),
    PEF("PEF", "pef_schools", "emis_code", true, listOf("status=eq.Active")),
    PIEMA("PIEMA", "piema_schools", "emis_code", true, listOf("status=eq.Active")),
    PRIVATE("Private", "private_schools", "unique_id", false, listOf("status=eq.Active", "school_category=neq.Academy")),
    ACADEMY("Academies", "private_schools", "unique_id", false, listOf("status=eq.Active", "school_category=eq.Academy")),
    ;

    /** Columns fetched for list rows (kept small so 38,000 schools stay light). */
    val listColumns: String
        get() = if (hasWing) "$idCol,school_name,district,wing,tehsil,markaz_name,level,status"
        else "$idCol,school_name,district,tehsil,markaz_name,level,status,school_category"

    /** Same filter shape the Scope rules use. */
    val scopeIdKey: String get() = idCol
}

/** One list row. [raw] holds the listed columns for local (extra-scope) filtering. */
data class SchoolRow(
    val id: String,
    val name: String,
    val district: String,
    val tehsil: String,
    val markaz: String,
    val level: String,
    val status: String,
    val raw: Row,
)

data class SchoolPage(val rows: List<SchoolRow>, val total: Long)

/** One labelled value on the detail screen. */
data class DetailField(val label: String, val value: String)

/** Read-only school data, loaded as the signed-in user (database row-level security applies). */
object SchoolsApi {

    const val PAGE_SIZE = 40
    private const val FETCH_PAGE = 1000

    private fun JSONObject.s(name: String): String? = if (!has(name) || isNull(name)) null else optString(name)

    private fun toRow(kind: SchoolKind, o: JSONObject): SchoolRow {
        val cols = kind.listColumns.split(',')
        val raw = HashMap<String, String?>()
        for (c in cols) raw[c] = o.s(c)
        // the web portal and Scope rules read the id of PEF/PIEMA rows as "emis_code"
        return SchoolRow(
            id = raw[kind.idCol].orEmpty(),
            name = raw["school_name"].orEmpty(),
            district = raw["district"].orEmpty(),
            tehsil = raw["tehsil"].orEmpty(),
            markaz = raw["markaz_name"].orEmpty(),
            level = raw["level"].orEmpty(),
            status = raw["status"].orEmpty(),
            raw = raw,
        )
    }

    private fun failure(code: Int): Exception = Exception("HTTP $code")

    /** Characters that would break a PostgREST or(...) expression are removed from the search text. */
    internal fun cleanSearch(q: String): String =
        q.trim().filter { it != ',' && it != '(' && it != ')' && it != '*' && it != '%' && it != '\\' && it != '"' }

    /** A page of schools, with the database doing the filtering, searching and counting. */
    suspend fun page(kind: SchoolKind, u: UserProfile, token: String, search: String, offset: Int): SchoolPage {
        val filters = ArrayList<String>()
        filters.addAll(kind.groupFilters)
        filters.addAll(DashboardApi.postingFilters(u, kind.hasWing))
        val q = cleanSearch(search)
        if (q.isNotEmpty()) {
            val pat = DashboardApi.enc("*$q*")
            filters.add("or=(school_name.ilike.$pat,${kind.idCol}.ilike.$pat,markaz_name.ilike.$pat)")
        }
        val path = "${kind.table}?select=${kind.listColumns}&" + filters.joinToString("&") +
            "&order=school_name.asc,${kind.idCol}.asc"
        val r = AuthApi.get(
            path, token,
            mapOf("Prefer" to "count=exact", "Range-Unit" to "items", "Range" to "$offset-${offset + PAGE_SIZE - 1}"),
        )
        if (r.code !in 200..299) throw failure(r.code)
        val arr = JSONArray(r.body)
        val rows = (0 until arr.length()).map { toRow(kind, arr.getJSONObject(it)) }
        return SchoolPage(rows, parseContentRangeTotal(r.headers["content-range"]) ?: (offset + rows.size).toLong())
    }

    /**
     * For users with extra areas or schools the web portal's rules cannot be written as simple
     * database filters, so every row of the group is fetched (compact columns) and narrowed here.
     */
    suspend fun allScoped(kind: SchoolKind, u: UserProfile, token: String): List<SchoolRow> {
        val out = ArrayList<SchoolRow>()
        var from = 0
        while (true) {
            val path = "${kind.table}?select=${kind.listColumns}&" + kind.groupFilters.joinToString("&") + "&order=school_name.asc,${kind.idCol}.asc"
            val r = AuthApi.get(path, token, mapOf("Range-Unit" to "items", "Range" to "$from-${from + FETCH_PAGE - 1}"))
            if (r.code !in 200..299) throw failure(r.code)
            val arr = JSONArray(r.body)
            for (i in 0 until arr.length()) out.add(toRow(kind, arr.getJSONObject(i)))
            if (arr.length() < FETCH_PAGE) break
            from += FETCH_PAGE
        }
        val f = Scope.schoolFilter(u, kind.scopeIdKey) ?: return out
        return out.filter { f(it.raw) }
    }

    /** Local search used with [allScoped]. */
    fun matches(row: SchoolRow, search: String): Boolean {
        val q = search.trim().lowercase()
        if (q.isEmpty()) return true
        return row.name.lowercase().contains(q) || row.id.lowercase().contains(q) || row.markaz.lowercase().contains(q)
    }

    // ── detail ────────────────────────────────────────────────────────────────

    /** Columns that hold picture/file references or internal ids: never shown as text. */
    internal fun hidden(col: String): Boolean =
        col.endsWith("_pics") || col.endsWith("_drive_id") || col.endsWith("_url") ||
            col in setOf("id", "created_at", "updated_at", "changes_made_by", "changes_made_at")

    private val labelFixes = mapOf(
        "emis" to "EMIS", "emis_code" to "EMIS code", "uc_no" to "UC no.", "uc_name" to "UC name",
        "na_no" to "NA", "pp_no" to "PP", "iban_no" to "IBAN no.", "ftf" to "FTF", "ecce" to "ECCE",
        "cnic" to "CNIC", "cctv" to "CCTV", "ki" to "KI", "sqft" to "sq ft", "ft" to "ft",
        "markaz_name" to "Markaz", "id" to "ID", "pec" to "PEC",
    )

    internal fun prettyLabel(col: String): String =
        labelFixes[col] ?: col.split('_').joinToString(" ") { w ->
            labelFixes[w] ?: (w.replaceFirstChar { it.uppercase() })
        }

    /** Updates one public school, then re-reads it to confirm the row really changed. */
    suspend fun updateLocation(kind: SchoolKind, id: String, changes: Map<String, String>, token: String) {
        val body = org.json.JSONObject()
        for ((k, v) in changes) body.put(k, if ((k == "physical_address" || k == "uc_name")) v else v.toDouble())
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
        iso.timeZone = java.util.TimeZone.getTimeZone("UTC")
        body.put("updated_at", iso.format(java.util.Date()))
        val where = "${kind.idCol}=eq.${DashboardApi.enc(id)}"
        val r = AuthApi.patch("${kind.table}?$where", body.toString(), token)
        if (r.code !in 200..299) throw failure(r.code)
        val check = AuthApi.get("${kind.table}?select=*&$where&limit=1", token)
        val row = JSONArray(check.body).optJSONObject(0)
        val saved = row != null && changes.all { (k, v) ->
            if ((k == "physical_address" || k == "uc_name")) row.optString(k).trim() == v
            else Math.abs(row.optDouble(k) - v.toDouble()) < 0.0001
        }
        if (!saved) throw Exception("Not saved. You may not have permission for this school.")
    }

    /** Fetches the whole row of one school and returns its non-empty fields in column order. */
    suspend fun detail(kind: SchoolKind, id: String, token: String): List<DetailField> {
        val r = AuthApi.get("${kind.table}?select=*&${kind.idCol}=eq.${DashboardApi.enc(id)}&limit=1", token)
        if (r.code !in 200..299) throw failure(r.code)
        val arr = JSONArray(r.body)
        if (arr.length() == 0) return emptyList()
        val o = arr.getJSONObject(0)
        val out = ArrayList<DetailField>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (hidden(k)) continue
            val v = o.s(k)?.trim() ?: continue
            if (v.isEmpty() || v == "null" || v == "[]") continue
            out.add(DetailField(prettyLabel(k), v))
        }
        return out
    }
}
