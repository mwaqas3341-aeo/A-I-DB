package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import org.json.JSONArray
import org.json.JSONObject

/** An AEO on the tehsil roster (Prepare Budget). */
data class BpAeo(val id: String, val personalNo: String, val name: String, val wing: String, val markaz: String, val designation: String, val ddeoCode: String)

/** A month already prepared for a tehsil/wing/year. */
data class BpPrep(val month: Int, val preparedBy: String, val preparedAt: String, val sendError: String)

class BpStatus(
    val prepared: Map<Int, BpPrep>,
    val deductions: Map<String, Map<Int, Double>>,
    val counts: Map<String, Int>,
)

/** Result of saving one month: the bill the database returned (entries and recipients) and the preparation id. */
class BpSaved(val entries: List<BpEntry>, val recipientEmails: List<String>, val prepId: String)

data class BpEntry(val userId: String, val personalNo: String, val name: String, val due: Double)

/** Prepare Budget (Tehsil Representatives and admins): same database calls as the web portal's budget-preparation. */
object BudgetApi {

    private fun JSONObject.str(name: String): String = if (!has(name) || isNull(name)) "" else optString(name).trim()

    private suspend fun rows(path: String, token: String): JSONArray {
        val r = AuthApi.get(path, token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        return JSONArray(r.body)
    }

    suspend fun roster(userId: String, tehsil: String, wing: String, token: String): List<BpAeo> {
        val auth = AuthApi.rpc("is_tehsil_rep", JSONObject().put("p_user_id", userId).put("p_tehsil", tehsil).put("p_wing", wing).toString(), token)
        if (auth.code !in 200..299 || auth.body.trim() != "true") throw Exception("Not authorized for this tehsil/wing.")
        val arr = rows(
            "app_users?select=id,personal_no,name,wing,tehsil,markaz_name,designation,ddeo_code&tehsil=eq.${DashboardApi.enc(tehsil)}" +
                "&wing=eq.${DashboardApi.enc(wing)}&is_aeo=eq.true&order=name.asc",
            token,
        )
        val out = ArrayList<BpAeo>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(BpAeo(o.str("id"), o.str("personal_no"), o.str("name"), o.str("wing"), o.str("markaz_name"), o.str("designation"), o.str("ddeo_code")))
        }
        return out
    }

    suspend fun status(tehsil: String, wing: String, year: Int, userIds: List<String>, token: String): BpStatus {
        val preps = rows(
            "budget_preparations?select=month,prepared_by_name,prepared_at,send_error&tehsil=eq.${DashboardApi.enc(tehsil)}&wing=eq.${DashboardApi.enc(wing)}&year=eq.$year",
            token,
        )
        val prepared = LinkedHashMap<Int, BpPrep>()
        for (i in 0 until preps.length()) {
            val o = preps.getJSONObject(i)
            prepared[o.optInt("month")] = BpPrep(o.optInt("month"), o.str("prepared_by_name"), o.str("prepared_at"), o.str("send_error"))
        }
        val deductions = HashMap<String, HashMap<Int, Double>>()
        val counts = HashMap<String, Int>()
        if (userIds.isNotEmpty()) {
            val inList = userIds.joinToString(",") { DashboardApi.enc(it) }
            val ded = rows("inspection_allowance_deductions?select=user_id,month,deduction,due&year=eq.$year&user_id=in.($inList)&limit=5000", token)
            for (i in 0 until ded.length()) {
                val o = ded.getJSONObject(i)
                val uid = o.str("user_id")
                val d = o.optDouble("deduction", 0.0)
                var m = deductions[uid]
                if (m == null) {
                    m = HashMap<Int, Double>()
                    deductions[uid] = m
                }
                m[o.optInt("month")] = d
                if (d > 0.0) counts[uid] = (counts[uid] ?: 0) + 1
            }
        }
        return BpStatus(prepared, deductions, counts)
    }

    /** Saves one month's deductions (database function prepare_tehsil_budget) and returns the bill for the letter. */
    suspend fun prepare(tehsil: String, wing: String, year: Int, month: Int, entries: List<Pair<String, Double>>, token: String): BpSaved {
        val arr = JSONArray()
        for (e in entries) arr.put(JSONObject().put("user_id", e.first).put("deduction", e.second))
        val body = JSONObject().put("p_tehsil", tehsil).put("p_wing", wing).put("p_year", year).put("p_month", month).put("p_entries", arr).toString()
        val r = AuthApi.rpc("prepare_tehsil_budget", body, token)
        if (r.code !in 200..299) {
            val msg = try { JSONObject(r.body).optString("message", "") } catch (e: Exception) { "" }
            throw Exception(if (msg.isNotBlank()) msg else "Unknown error")
        }
        val bill = JSONObject(r.body)
        val ents = ArrayList<BpEntry>()
        val ea = bill.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until ea.length()) {
            val o = ea.getJSONObject(i)
            ents.add(BpEntry(o.str("user_id"), o.str("personal_no"), o.str("name"), o.optDouble("due", 0.0)))
        }
        val emails = ArrayList<String>()
        val ra = bill.optJSONArray("recipients") ?: JSONArray()
        for (i in 0 until ra.length()) {
            val e = ra.getJSONObject(i).str("email")
            if (e.isNotEmpty()) emails.add(e)
        }
        val prep = rows(
            "budget_preparations?select=id&tehsil=eq.${DashboardApi.enc(tehsil)}&wing=eq.${DashboardApi.enc(wing)}&year=eq.$year&month=eq.$month&limit=1",
            token,
        )
        val prepId = if (prep.length() > 0) prep.getJSONObject(0).str("id") else ""
        return BpSaved(ents, emails, prepId)
    }

    /** Emails the PDF to the recipients through the same server function as the web portal. Returns an error text, or "" when sent. */
    suspend fun sendPdf(saved: BpSaved, tehsil: String, period: String, preparedByName: String, pdfBase64: String, token: String): String {
        val body = JSONObject()
            .put("prepId", saved.prepId).put("tehsil", tehsil).put("period", period)
            .put("preparedByName", preparedByName).put("pdfBase64", pdfBase64)
            .put("recipientEmails", JSONArray(saved.recipientEmails)).toString()
        val r = AuthApi.postFunction("send-budget-pdf", body, token)
        return try {
            val o = JSONObject(r.body)
            if (o.optBoolean("success", false)) "" else o.optString("message", "Unknown error").ifBlank { "Unknown error" }
        } catch (e: Exception) {
            "Unknown error"
        }
    }
}
