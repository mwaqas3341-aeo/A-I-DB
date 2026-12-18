package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import org.json.JSONArray
import org.json.JSONObject

data class AeoScope(val tehsil: String, val wing: String) {
    val label: String get() = "$tehsil — $wing"
}

data class AeoRow(val id: String, val personalNo: String, val name: String, val designation: String, val markaz: String)

/** An AEO the caller prepares a bill or certificate for: the profile the bill/certificate code needs, plus identifiers. */
class AeoTarget(val id: String, val name: String, val personalNo: String, val tehsil: String, val wing: String, val profileJson: String)

/** AEO Bills & Performance (Tehsil Representatives and admins): same database calls as the web portal's "Download for AEO" actions. */
object AeoBillApi {

    private fun JSONObject.str(name: String): String = if (!has(name) || isNull(name)) "" else optString(name).trim()

    private suspend fun rows(path: String, token: String): JSONArray {
        val r = AuthApi.get(path, token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        return JSONArray(r.body)
    }

    private suspend fun isRep(userId: String, tehsil: String, wing: String, token: String): Boolean {
        val r = AuthApi.rpc("is_tehsil_rep", JSONObject().put("p_user_id", userId).put("p_tehsil", tehsil).put("p_wing", wing).toString(), token)
        return r.code in 200..299 && r.body.trim() == "true"
    }

    /** Tehsil/wing pairs the caller may use: every prepared pair for admins, assigned pairs for Tehsil Representatives. */
    suspend fun scopes(userId: String, isAdmin: Boolean, token: String): List<AeoScope> {
        val arr = if (isAdmin) rows("budget_preparations?select=tehsil,wing&limit=5000", token)
        else rows("tehsil_representatives?select=tehsil,wing&user_id=eq.${DashboardApi.enc(userId)}", token)
        val seen = HashSet<String>()
        val out = ArrayList<AeoScope>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val s = AeoScope(o.str("tehsil"), o.str("wing"))
            if (seen.add(s.tehsil + "||" + s.wing)) out.add(s)
        }
        return out.sortedBy { it.tehsil + it.wing }
    }

    /** AEOs of a tehsil/wing, or an empty list (with a reason) when no budget has been prepared yet. */
    suspend fun eligibleAeos(userId: String, scope: AeoScope, token: String): Pair<List<AeoRow>, String> {
        if (!isRep(userId, scope.tehsil, scope.wing, token)) throw Exception("Not authorized for this tehsil/wing.")
        val any = rows("budget_preparations?select=year&tehsil=eq.${DashboardApi.enc(scope.tehsil)}&wing=eq.${DashboardApi.enc(scope.wing)}&limit=1", token)
        if (any.length() == 0) return Pair(emptyList(), "No Budget Preparation completed yet for this tehsil/wing.")
        val arr = rows(
            "app_users?select=id,personal_no,name,designation,markaz_name&tehsil=eq.${DashboardApi.enc(scope.tehsil)}&wing=eq.${DashboardApi.enc(scope.wing)}&is_aeo=eq.true&order=name.asc",
            token,
        )
        val out = ArrayList<AeoRow>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(AeoRow(o.str("id"), o.str("personal_no"), o.str("name"), o.str("designation"), o.str("markaz_name")))
        }
        return Pair(out, "")
    }

    /** Distinct (year, month) pairs with a prepared budget for the scope. */
    suspend fun preparedMonths(userId: String, scope: AeoScope, token: String): List<Pair<Int, Int>> {
        if (!isRep(userId, scope.tehsil, scope.wing, token)) throw Exception("Not authorized for this tehsil/wing.")
        val arr = rows(
            "budget_preparations?select=year,month&tehsil=eq.${DashboardApi.enc(scope.tehsil)}&wing=eq.${DashboardApi.enc(scope.wing)}&order=year.asc,month.asc&limit=1000",
            token,
        )
        val seen = LinkedHashSet<Pair<Int, Int>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            seen.add(Pair(o.optInt("year"), o.optInt("month")))
        }
        return seen.toList()
    }

    /** Profile of an AEO for the bill/certificate code (same fields as the web's getAeoProfileForBill). */
    suspend fun target(callerId: String, aeo: AeoRow, token: String): AeoTarget {
        val arr = rows(
            "app_users?select=id,personal_no,name,cnic,cell_no,email,designation,district,wing,tehsil,markaz_name,markaz_name_ur,designation_ur,page_no,ddeo_code,bps_scale,dy_office_detail&id=eq.${DashboardApi.enc(aeo.id)}",
            token,
        )
        if (arr.length() == 0) throw Exception("AEO not found.")
        val o = arr.getJSONObject(0)
        if (!isRep(callerId, o.str("tehsil"), o.str("wing"), token)) throw Exception("Not authorized for this AEO.")
        return AeoTarget(aeo.id, o.str("name"), o.str("personal_no"), o.str("tehsil"), o.str("wing"), o.toString())
    }

    /** The AEO's prepared months with their deduction and due (same as the web's getAeoPendingCollectiveBill). */
    suspend fun pendingMonths(t: AeoTarget, rate: Double, token: String): List<IaRow> {
        val preps = rows(
            "budget_preparations?select=year,month&tehsil=eq.${DashboardApi.enc(t.tehsil)}&wing=eq.${DashboardApi.enc(t.wing)}&order=year.asc,month.asc&limit=18",
            token,
        )
        if (preps.length() == 0) return emptyList()
        val years = LinkedHashSet<Int>()
        for (i in 0 until preps.length()) years.add(preps.getJSONObject(i).optInt("year"))
        val deds = rows(
            "inspection_allowance_deductions?select=id,year,month,allowance_rate,deduction,due,downloaded_at&user_id=eq.${DashboardApi.enc(t.id)}&year=in.(${years.joinToString(",")})",
            token,
        )
        val byKey = HashMap<String, JSONObject>()
        for (i in 0 until deds.length()) {
            val d = deds.getJSONObject(i)
            byKey[d.optInt("year").toString() + "-" + d.optInt("month")] = d
        }
        val out = ArrayList<IaRow>()
        for (i in 0 until preps.length()) {
            val p = preps.getJSONObject(i)
            val y = p.optInt("year")
            val m = p.optInt("month")
            val d = byKey["$y-$m"]
            if (d != null) {
                out.add(
                    IaRow(
                        d.optLong("id", 0L), y, m, d.optDouble("allowance_rate", rate).let { if (it > 0.0) it else rate },
                        d.optDouble("deduction", 0.0), d.optDouble("due", 0.0), d.str("downloaded_at"), true,
                    ),
                )
            } else {
                out.add(IaRow(0L, y, m, rate, 0.0, rate, "", false))
            }
        }
        return out
    }

    /** Marks bills as downloaded on the AEO's behalf (database function mark_inspection_allowance_downloaded_as). */
    suspend fun markDownloadedAs(ids: List<Long>, targetId: String, token: String) {
        if (ids.isEmpty()) return
        val body = JSONObject().put("p_ids", JSONArray(ids)).put("p_target_user_id", targetId).toString()
        AuthApi.rpc("mark_inspection_allowance_downloaded_as", body, token)
    }
}
