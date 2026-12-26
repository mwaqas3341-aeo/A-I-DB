package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** One saved month: its planned (tentative) plan and/or its actual-visits record. */
data class VisitMonth(
    val year: Int,
    val month: Int,
    val plannedId: String?,
    val plannedStatus: String?,
    val actualId: String?,
    val actualStatus: String?,
    val plannedMarkaz: String = "",
    val actualMarkaz: String = "",
    val startDate: String = "",
    val privateReason: String = "",
    val finalized: Boolean = false,
    val jurDistrict: String = "",
) {
    val key: String get() = "$year-$month"
    val title: String get() = VisitApi.MONTHS[(month - 1).coerceIn(0, 11)] + " " + year
    val markaz: String get() = if (plannedMarkaz.isNotEmpty()) plannedMarkaz else actualMarkaz
}

/** A holiday or vacation day, as the Excel sheet needs it. */
data class HolDay(val type: String, val name: String, val vac: Boolean, val first: Boolean, val from: String, val to: String)

/** One line of the holiday summary list under the table. */
data class HolSummary(val date: String, val type: String, val name: String)

class HolidayBundle(val days: Map<String, HolDay>, val summary: List<HolSummary>)

/** One line of a plan: a school visit, office work, leave or other duty, in a slot of a day. */
data class VisitEntry(
    val date: String,
    val slot: Int,
    val type: String,
    val emis: String,
    val school: String,
    val markaz: String,
    val tehsil: String,
    val wing: String,
    val sequence: String,
    val comment: String,
    val schoolType: String,
    val visitType: String,
)

/** Visit Planner, read only. Rows are always the signed-in user's own (administrators could otherwise see everyone's). */
object VisitApi {

    val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    private fun JSONObject.str(name: String): String = if (!has(name) || isNull(name)) "" else optString(name).trim()

    private suspend fun rows(path: String, token: String): JSONArray {
        val r = AuthApi.get(path, token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        return JSONArray(r.body)
    }

    /** All the user's saved months, newest first, with the planned and actual record of each month side by side. */
    suspend fun months(userId: String, token: String): List<VisitMonth> {
        val uid = DashboardApi.enc(userId)
        val planned = rows(
            "visit_planners?select=id,year,month,status,markaz_label,start_date,private_visit_reason,finalized_at,jur_district" +
                "&user_id=eq.$uid&order=year.desc,month.desc",
            token,
        )
        val actual = rows("visit_actual_plans?select=id,year,month,status,markaz_label&user_id=eq.$uid&order=year.desc,month.desc", token)
        val map = LinkedHashMap<String, VisitMonth>()
        for (i in 0 until planned.length()) {
            val o = planned.getJSONObject(i)
            val y = o.optInt("year")
            val m = o.optInt("month")
            map["$y-$m"] = VisitMonth(
                year = y, month = m,
                plannedId = o.str("id"), plannedStatus = o.str("status"), actualId = null, actualStatus = null,
                plannedMarkaz = o.str("markaz_label"), startDate = o.str("start_date"),
                privateReason = o.str("private_visit_reason"), finalized = o.str("finalized_at").isNotEmpty(),
                jurDistrict = o.str("jur_district"),
            )
        }
        for (i in 0 until actual.length()) {
            val o = actual.getJSONObject(i)
            val y = o.optInt("year")
            val m = o.optInt("month")
            val old = map["$y-$m"]
            if (old == null) {
                map["$y-$m"] = VisitMonth(year = y, month = m, plannedId = null, plannedStatus = null, actualId = o.str("id"), actualStatus = o.str("status"), actualMarkaz = o.str("markaz_label"))
            } else {
                map["$y-$m"] = old.copy(actualId = o.str("id"), actualStatus = o.str("status"), actualMarkaz = o.str("markaz_label"))
            }
        }
        return map.values.sortedWith(compareByDescending<VisitMonth> { it.year }.thenByDescending { it.month })
    }

    private fun toEntries(arr: JSONArray): List<VisitEntry> {
        val out = ArrayList<VisitEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                VisitEntry(
                    date = o.str("visit_date"),
                    slot = o.optInt("slot", 1),
                    type = o.str("entry_type"),
                    emis = o.str("emis_code"),
                    school = o.str("school_name"),
                    markaz = o.str("markaz"),
                    tehsil = o.str("tehsil"),
                    wing = o.str("wing"),
                    sequence = o.str("visit_sequence"),
                    comment = o.str("comment"),
                    schoolType = o.str("school_type"),
                    visitType = o.str("visit_type"),
                ),
            )
        }
        return out
    }

    suspend fun plannedEntries(planId: String, token: String): List<VisitEntry> =
        toEntries(
            rows(
                "visit_planner_entries?select=visit_date,slot,entry_type,emis_code,school_name,markaz,tehsil,wing,visit_sequence,comment" +
                    "&planner_id=eq.${DashboardApi.enc(planId)}&order=visit_date.asc,slot.asc&limit=1000",
                token,
            ),
        )

    suspend fun actualEntries(planId: String, token: String): List<VisitEntry> =
        toEntries(
            rows(
                "visit_actual_entries?select=visit_date,slot,entry_type,emis_code,school_name,markaz,tehsil,wing,comment,school_type,visit_type" +
                    "&plan_id=eq.${DashboardApi.enc(planId)}&order=visit_date.asc,created_at.asc&limit=1000",
                token,
            ),
        )

    // ---- display helpers -------------------------------------------------------------------

    fun slotLabel(slot: Int): String = if (slot == 2) "Mid-Day" else "Morning"

    fun typeLabel(t: String): String = when (t) {
        "school" -> "School visit"
        "office" -> "Office work"
        "leave" -> "On leave"
        "other_duty" -> "Other duty"
        else -> t.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    fun visitTypeLabel(t: String): String = when (t) {
        "monitoring_assessment" -> "Online Monitoring / Assessment Visit"
        "follow_up" -> "Follow Up Visit"
        "" -> ""
        else -> t.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    fun kindLabel(t: String): String = when (t) {
        "public" -> "Public"
        "outsourced" -> "Outsourced"
        "piema" -> "PIEMA"
        "pef" -> "PEF"
        "private" -> "Private"
        else -> ""
    }

    fun statusLabel(s: String?): String = if (s.isNullOrBlank()) "" else s.replaceFirstChar { it.uppercase() }

    private fun parse(date: String): java.util.Date? =
        try { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date) } catch (e: Exception) { null }

    /** "Mon, 14 Dec" for the day headers. */
    fun dayHeader(date: String): String {
        val d = parse(date) ?: return date
        return SimpleDateFormat("EEE, d MMM", Locale.US).format(d)
    }

    fun dayName(date: String): String {
        val d = parse(date) ?: return ""
        return SimpleDateFormat("EEEE", Locale.US).format(d)
    }

    // ---- holidays and vacations (for the Excel sheet) ----------------------------------------

    /** "05 Jun 2026" */
    fun fmtDate(iso: String): String {
        val d = parse(iso) ?: return iso
        return SimpleDateFormat("dd MMM yyyy", Locale.US).format(d)
    }

    fun holText(h: HolDay): String =
        if (h.vac) {
            if (Regex("^(summer|winter) vacation$", RegexOption.IGNORE_CASE).matches(h.name)) fmtDate(h.from) + " – " + fmtDate(h.to)
            else h.name + " (" + fmtDate(h.from) + " – " + fmtDate(h.to) + ")"
        } else h.name

    private fun pad2(n: Int): String = String.format(Locale.US, "%02d", n)

    private fun daysInMonth(year: Int, month: Int): Int {
        val c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        c.clear()
        c.set(year, month - 1, 1)
        return c.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
    }

    private fun addVacation(days: MutableMap<String, HolDay>, year: Int, month: Int, type: String, name: String, from: String, to: String) {
        val first = "$year-" + pad2(month) + "-01"
        val last = "$year-" + pad2(month) + "-" + pad2(daysInMonth(year, month))
        val a = if (from > first) from else first
        val b = if (to < last) to else last
        if (a > b) return
        val da = a.substring(8, 10).toInt()
        val db = b.substring(8, 10).toInt()
        for (d in da..db) {
            val iso = "$year-" + pad2(month) + "-" + pad2(d)
            days[iso] = HolDay("vacation_$type", name, true, iso == a, from, to)
        }
    }

    private fun summaryOf(days: Map<String, HolDay>): List<HolSummary> {
        val out = ArrayList<HolSummary>()
        for ((d, h) in days) {
            if (h.vac && !h.first) continue
            out.add(HolSummary(if (h.vac) h.from else d, h.type, holText(h)))
        }
        return out.sortedBy { it.date }
    }

    /** Holidays and vacations of a planned (tentative) month, as the planner stores them. */
    suspend fun plannedHolidays(userId: String, plannerId: String, year: Int, month: Int, token: String): HolidayBundle {
        val days = LinkedHashMap<String, HolDay>()
        val hl = rows("visit_planner_holidays?select=holiday_date,holiday_type,name&planner_id=eq.${DashboardApi.enc(plannerId)}&order=holiday_date.asc", token)
        for (i in 0 until hl.length()) {
            val o = hl.getJSONObject(i)
            days[o.str("holiday_date")] = HolDay(o.str("holiday_type"), o.str("name"), false, false, "", "")
        }
        val ms = "$year-" + pad2(month) + "-01"
        val me = "$year-" + pad2(month) + "-" + pad2(daysInMonth(year, month))
        val vs = rows(
            "visit_vacations?select=vacation_type,start_date,end_date,name&user_id=eq.${DashboardApi.enc(userId)}" +
                "&start_date=lte.$me&end_date=gte.$ms&order=start_date.asc",
            token,
        )
        for (i in 0 until vs.length()) {
            val o = vs.getJSONObject(i)
            addVacation(days, year, month, o.str("vacation_type"), o.str("name"), o.str("start_date"), o.str("end_date"))
        }
        return HolidayBundle(days, summaryOf(days))
    }

    /** Holidays and vacations that apply to an actual-visits month (same database functions as the web portal). */
    suspend fun actualPlanId(userId: String, year: Int, month: Int, token: String): String? {
        val r = AuthApi.get("visit_actual_plans?select=id&user_id=eq.${DashboardApi.enc(userId)}&year=eq.$year&month=eq.$month&limit=1", token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        return JSONArray(r.body).optJSONObject(0)?.optString("id")
    }

    suspend fun createActualPlan(userId: String, year: Int, month: Int, token: String): String {
        val body = JSONObject().put("user_id", userId).put("year", year).put("month", month)
        val r = AuthApi.post("visit_actual_plans", body.toString(), token)
        if (r.code !in 200..299) throw Exception("Could not create the month (HTTP ${r.code}).")
        return actualPlanId(userId, year, month, token) ?: throw Exception("Could not create the month.")
    }

    suspend fun addActualEntry(planId: String, userId: String, date: String, type: String, comment: String, emis: String, visitType: String, token: String) {
        val body = JSONObject().put("plan_id", planId).put("user_id", userId).put("visit_date", date)
            .put("entry_type", type).put("comment", if (comment.isEmpty()) JSONObject.NULL else comment)
        if (emis.isNotEmpty()) body.put("emis_code", emis)
        if (visitType.isNotEmpty()) body.put("visit_type", visitType)
        val r = AuthApi.post("visit_actual_entries", body.toString(), token)
        if (r.code !in 200..299) throw Exception(runCatching { JSONObject(r.body).getString("message") }.getOrDefault("Not saved (HTTP ${r.code})."))
    }

    suspend fun actualRows(planId: String, token: String): List<Pair<String, String>> {
        val r = AuthApi.get("visit_actual_entries?select=id,visit_date,entry_type,school_name,emis_code,comment&plan_id=eq.${DashboardApi.enc(planId)}&order=visit_date.asc,created_at.asc&limit=1000", token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        val a = JSONArray(r.body)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            fun t(k: String) = if (o.isNull(k)) "" else o.optString(k)
            val what = when (t("entry_type")) {
                "leave" -> "On Leave"
                "other_duty" -> "Other Duty"
                else -> t("school_name").ifEmpty { t("emis_code") }
            }
            t("id") to listOf(t("visit_date"), what, t("comment")).filter { it.isNotEmpty() }.joinToString(" — ")
        }
    }

    suspend fun removeActualEntry(entryId: String, token: String) {
        val where = "visit_actual_entries?id=eq.${DashboardApi.enc(entryId)}"
        val r = AuthApi.delete(where, token)
        if (r.code !in 200..299) throw Exception("Not removed (HTTP ${r.code}).")
        val check = AuthApi.get("$where&select=id", token)
        if (check.code !in 200..299 || JSONArray(check.body).length() > 0) throw Exception("Could not confirm the removal.")
    }

    private suspend fun requireOpenPlan(planId: String, token: String) {
        val r = AuthApi.get("visit_planners?select=status&id=eq.${DashboardApi.enc(planId)}", token)
        val status = if (r.code in 200..299) JSONArray(r.body).optJSONObject(0)?.optString("status") else null
        if (status == null) throw Exception("Could not read the plan.")
        if (status == "finalized") throw Exception("This plan is finalized. Re-open it on the web to change visits.")
    }

    private suspend fun markEdited(planId: String, token: String) {
        AuthApi.patch("visit_planners?id=eq.${DashboardApi.enc(planId)}", JSONObject().put("status", "edited").toString(), token)
    }

    suspend fun planRows(planId: String, token: String): List<Pair<String, String>> {
        val r = AuthApi.get("visit_planner_entries?select=id,visit_date,slot,entry_type,school_name,emis_code&planner_id=eq.${DashboardApi.enc(planId)}&order=visit_date.asc,slot.asc&limit=1000", token)
        if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
        val a = JSONArray(r.body)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val what = if (o.optString("entry_type") == "office") "Office work" else o.optString("school_name")
            o.optString("id") to "${o.optString("visit_date")} ${if (o.optInt("slot") == 1) "Morning" else "Mid-Day"} — $what"
        }
    }

    suspend fun addPlanVisit(planId: String, date: String, slot: Int, emis: String, token: String) {
        requireOpenPlan(planId, token)
        val pool = AuthApi.post("rpc/visit_planner_pool", JSONObject().put("p_emis", emis).toString(), token)
        val school = if (pool.code in 200..299) JSONArray(pool.body).optJSONObject(0) else null
        if (school == null) throw Exception("EMIS $emis was not found in your permitted schools.")
        val body = JSONObject().put("planner_id", planId).put("visit_date", date).put("slot", slot)
            .put("entry_type", "school").put("emis_code", emis)
        for ((col, from) in listOf("school_name" to "school_name", "markaz" to "markaz_name", "tehsil" to "tehsil", "wing" to "wing")) {
            body.put(col, if (school.isNull(from)) JSONObject.NULL else school.optString(from))
        }
        val r = AuthApi.post("visit_planner_entries", body.toString(), token)
        if (r.code !in 200..299) {
            val why = runCatching { JSONObject(r.body).getString("message") }.getOrDefault("Not saved (HTTP ${r.code}).")
            throw Exception(if (why.contains("duplicate")) "That slot is taken, or the school is already on that date." else why)
        }
        markEdited(planId, token)
    }

    suspend fun removePlanVisit(planId: String, entryId: String, token: String) {
        requireOpenPlan(planId, token)
        val where = "visit_planner_entries?id=eq.${DashboardApi.enc(entryId)}"
        val r = AuthApi.delete(where, token)
        val check = AuthApi.get("$where&select=id", token)
        if (r.code !in 200..299 || check.code !in 200..299 || JSONArray(check.body).length() > 0) throw Exception("Not removed.")
        markEdited(planId, token)
    }

    suspend fun actualHolidays(year: Int, month: Int, token: String): HolidayBundle {
        val days = LinkedHashMap<String, HolDay>()
        val body = JSONObject().put("p_year", year).put("p_month", month).toString()
        val r1 = AuthApi.rpc("visit_effective_holidays", body, token)
        if (r1.code in 200..299) {
            val hl = JSONArray(r1.body)
            for (i in 0 until hl.length()) {
                val o = hl.getJSONObject(i)
                days[o.str("holiday_date")] = HolDay(o.str("holiday_type"), o.str("name"), false, false, "", "")
            }
        }
        val r2 = AuthApi.rpc("visit_effective_vacations", body, token)
        if (r2.code in 200..299) {
            val vs = JSONArray(r2.body)
            for (i in 0 until vs.length()) {
                val o = vs.getJSONObject(i)
                addVacation(days, year, month, o.str("vacation_type"), o.str("name"), o.str("start_date"), o.str("end_date"))
            }
        }
        return HolidayBundle(days, summaryOf(days))
    }
}
