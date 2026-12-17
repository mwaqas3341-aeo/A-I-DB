package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** One month of inspection allowance: the rate, the deduction and what is due. */
data class IaRow(
    val id: Long,
    val year: Int,
    val month: Int,
    val rate: Double,
    val deduction: Double,
    val due: Double,
    val downloadedAt: String,
    val saved: Boolean,
) {
    val title: String get() = VisitApi.MONTHS[(month - 1).coerceIn(0, 11)] + " " + year
}

class IaData(
    val profileJson: String,
    val profile: List<Pair<String, String>>,
    val profileIncomplete: Boolean,
    val rate: Double,
    val mode: String,
    val tehsil: String,
    val wing: String,
    val prepared: List<IaRow>,
    val history: List<IaRow>,
)

/** Inspection Allowance "My Bill" screen data, read only (same sources as the web portal). */
object InspectionApi {

    private fun JSONObject.str(name: String): String = if (!has(name) || isNull(name)) "" else optString(name).trim()

    private suspend fun rows(path: String, token: String): JSONArray {
        val r = AuthApi.get(path, token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        return JSONArray(r.body)
    }

    fun money(v: Double): String = "PKR " + String.format(Locale.US, "%,.0f", v)

    /** Like the web portal's toLocaleDateString(): the phone's own short date format, or a dash. */
    fun downloadedLabel(iso: String): String {
        if (iso.length < 10) return "—"
        return try {
            val d = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso.substring(0, 10))
            if (d == null) "—" else java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT, Locale.getDefault()).format(d)
        } catch (e: Exception) {
            "—"
        }
    }

    /** The 12 months of a year with "prepared" flag, deduction and due (same logic as getMyInspectionAllowanceMonths), as JSON for the certificate page. */
    suspend fun perfMonthsJson(userId: String, tehsil: String, wing: String, year: Int, rate: Double, token: String): String {
        val uid = DashboardApi.enc(userId)
        val prepared = HashSet<Int>()
        if (tehsil.isNotEmpty()) {
            val preps = rows("budget_preparations?select=month&tehsil=eq.${DashboardApi.enc(tehsil)}&wing=eq.${DashboardApi.enc(wing)}&year=eq.$year", token)
            for (i in 0 until preps.length()) prepared.add(preps.getJSONObject(i).optInt("month"))
        }
        val deds = rows("inspection_allowance_deductions?select=month,deduction,due&user_id=eq.$uid&year=eq.$year", token)
        val dedBy = HashMap<Int, JSONObject>()
        for (i in 0 until deds.length()) {
            val o = deds.getJSONObject(i)
            dedBy[o.optInt("month")] = o
        }
        val out = JSONArray()
        for (m in 1..12) {
            val d = dedBy[m]
            val isPrepared = prepared.contains(m) || d != null
            val o = JSONObject()
            o.put("month", m)
            o.put("prepared", isPrepared)
            o.put("deduction", if (isPrepared) (d?.optDouble("deduction", 0.0) ?: 0.0) else 0.0)
            o.put("due", if (isPrepared) (d?.optDouble("due", rate) ?: rate) else 0.0)
            out.put(o)
        }
        return out.toString()
    }

    /** Individual mode: saves the user's months and deductions (same database function as the web portal) and returns the saved months. */
    suspend fun submitIndividual(entriesJson: String, token: String): Pair<Double, List<IaRow>> {
        val r = AuthApi.rpc("submit_my_inspection_allowance", "{\"p_entries\":" + entriesJson + "}", token)
        if (r.code !in 200..299) {
            val msg = try { JSONObject(r.body).optString("message", "") } catch (e: Exception) { "" }
            throw Exception(if (msg.isNotBlank()) msg else "Could not save your bill.")
        }
        val o = JSONObject(r.body)
        val rate = o.optDouble("rate", 0.0)
        val arr = o.optJSONArray("entries") ?: JSONArray()
        val out = ArrayList<IaRow>()
        for (i in 0 until arr.length()) out.add(toRow(arr.getJSONObject(i), true))
        return Pair(rate, out)
    }

    private fun toRow(o: JSONObject, saved: Boolean): IaRow =
        IaRow(o.optLong("id", 0L), o.optInt("year"), o.optInt("month"), o.optDouble("allowance_rate", 0.0), o.optDouble("deduction", 0.0), o.optDouble("due", 0.0), o.str("downloaded_at"), saved)

    suspend fun load(userId: String, token: String): IaData {
        val uid = DashboardApi.enc(userId)
        val me = rows(
            "app_users?select=personal_no,name,designation,cnic,cell_no,email,markaz_name,markaz_name_ur,designation_ur,tehsil,wing,district,page_no,ddeo_code,bps_scale,dy_office_detail&id=eq.$uid",
            token,
        )
        val p = if (me.length() > 0) me.getJSONObject(0) else JSONObject()
        fun v(k: String): String = p.str(k).ifEmpty { "—" }
        val items = listOf(
            "Personal No." to v("personal_no"), "Name" to v("name"),
            "Designation" to v("designation"), "CNIC" to v("cnic"),
            "Markaz" to v("markaz_name"), "Tehsil" to v("tehsil"),
            "Wing" to v("wing"), "District" to v("district"),
            "Page No." to v("page_no"), "DDEO Code" to v("ddeo_code"),
            "BPS Scale" to v("bps_scale"), "Dy Office Detail" to v("dy_office_detail"),
        )
        val incomplete = p.str("ddeo_code").isEmpty() || p.str("bps_scale").isEmpty()

        val rateArr = rows("inspection_allowance_settings?select=allowance_rate&id=eq.1", token)
        val rate = if (rateArr.length() > 0 && rateArr.getJSONObject(0).optDouble("allowance_rate", 0.0) > 0.0) rateArr.getJSONObject(0).optDouble("allowance_rate", 0.0) else 25000.0

        val tehsil = p.str("tehsil")
        val wing = p.str("wing")
        var mode = "individual"
        if (tehsil.isNotEmpty() && wing.isNotEmpty()) {
            val cfg = rows("tehsil_budget_config?select=budget_type&tehsil=eq.${DashboardApi.enc(tehsil)}&wing=eq.${DashboardApi.enc(wing)}", token)
            if (cfg.length() > 0 && cfg.getJSONObject(0).str("budget_type") == "collective") mode = "collective"
        }

        val histArr = rows(
            "inspection_allowance_deductions?select=id,year,month,allowance_rate,deduction,due,downloaded_at&user_id=eq.$uid&order=year.desc,month.desc",
            token,
        )
        val history = ArrayList<IaRow>()
        for (i in 0 until histArr.length()) history.add(toRow(histArr.getJSONObject(i), true))

        val prepared = ArrayList<IaRow>()
        if (mode == "collective") {
            val preps = rows(
                "budget_preparations?select=year,month&tehsil=eq.${DashboardApi.enc(tehsil)}&wing=eq.${DashboardApi.enc(wing)}&order=year.asc,month.asc&limit=18",
                token,
            )
            for (i in 0 until preps.length()) {
                val o = preps.getJSONObject(i)
                val y = o.optInt("year")
                val m = o.optInt("month")
                val existing = history.firstOrNull { it.year == y && it.month == m }
                prepared.add(existing ?: IaRow(0L, y, m, rate, 0.0, rate, "", false))
            }
        }
        return IaData(p.toString(), items, incomplete, rate, mode, tehsil, wing, prepared, history)
    }
}
