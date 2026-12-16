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

    fun downloadedLabel(iso: String): String = if (iso.length >= 10) VisitApi.fmtDate(iso.substring(0, 10)) else "—"

    private fun toRow(o: JSONObject, saved: Boolean): IaRow =
        IaRow(o.optLong("id", 0L), o.optInt("year"), o.optInt("month"), o.optDouble("allowance_rate", 0.0), o.optDouble("deduction", 0.0), o.optDouble("due", 0.0), o.str("downloaded_at"), saved)

    suspend fun load(userId: String, token: String): IaData {
        val uid = DashboardApi.enc(userId)
        val me = rows(
            "app_users?select=personal_no,name,designation,cnic,markaz_name,tehsil,wing,district,page_no,ddeo_code,bps_scale,dy_office_detail&id=eq.$uid",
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

    // ---- Excel export of the bill history ----------------------------------------------------

    fun exportHeaders(): List<String> = listOf("Month", "Year", "Allowance rate", "Deduction", "Due", "Downloaded")

    fun exportRows(history: List<IaRow>): List<List<String>> = history.map {
        listOf(VisitApi.MONTHS[(it.month - 1).coerceIn(0, 11)], it.year.toString(), String.format(Locale.US, "%.0f", it.rate), String.format(Locale.US, "%.0f", it.deduction), String.format(Locale.US, "%.0f", it.due), downloadedLabel(it.downloadedAt).replace("—", ""))
    }
}
