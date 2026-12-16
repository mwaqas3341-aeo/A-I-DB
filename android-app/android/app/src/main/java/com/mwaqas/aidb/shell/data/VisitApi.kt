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
    val markaz: String,
) {
    val key: String get() = "$year-$month"
    val title: String get() = VisitApi.MONTHS[(month - 1).coerceIn(0, 11)] + " " + year
}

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
        val planned = rows("visit_planners?select=id,year,month,status,markaz_label&user_id=eq.$uid&order=year.desc,month.desc", token)
        val actual = rows("visit_actual_plans?select=id,year,month,status,markaz_label&user_id=eq.$uid&order=year.desc,month.desc", token)
        val map = LinkedHashMap<String, VisitMonth>()
        for (i in 0 until planned.length()) {
            val o = planned.getJSONObject(i)
            val y = o.optInt("year")
            val m = o.optInt("month")
            map["$y-$m"] = VisitMonth(y, m, o.str("id"), o.str("status"), null, null, o.str("markaz_label"))
        }
        for (i in 0 until actual.length()) {
            val o = actual.getJSONObject(i)
            val y = o.optInt("year")
            val m = o.optInt("month")
            val old = map["$y-$m"]
            if (old == null) {
                map["$y-$m"] = VisitMonth(y, m, null, null, o.str("id"), o.str("status"), o.str("markaz_label"))
            } else {
                map["$y-$m"] = old.copy(actualId = o.str("id"), actualStatus = o.str("status"), markaz = if (old.markaz.isNotEmpty()) old.markaz else o.str("markaz_label"))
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
                    "&plan_id=eq.${DashboardApi.enc(planId)}&order=visit_date.asc,slot.asc,created_at.asc&limit=1000",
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
        "monitoring_assessment" -> "Monitoring & assessment"
        "follow_up" -> "Follow-up"
        "" -> ""
        else -> t.replace('_', ' ').replaceFirstChar { it.uppercase() }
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

    // ---- Excel export ----------------------------------------------------------------------

    fun exportHeaders(actual: Boolean): List<String> =
        if (actual) listOf("Date", "Day", "Slot", "Entry", "EMIS code", "School", "School category", "Visit type", "Markaz", "Tehsil", "Wing", "Comment")
        else listOf("Date", "Day", "Slot", "Entry", "EMIS code", "School", "Markaz", "Tehsil", "Wing", "Visit no.")

    fun exportRows(entries: List<VisitEntry>, actual: Boolean): List<List<String>> =
        entries.map { e ->
            if (actual) {
                listOf(e.date, dayName(e.date), slotLabel(e.slot), typeLabel(e.type), e.emis, e.school, e.schoolType.uppercase(Locale.US), visitTypeLabel(e.visitType), e.markaz, e.tehsil, e.wing, e.comment)
            } else {
                listOf(e.date, dayName(e.date), slotLabel(e.slot), typeLabel(e.type), e.emis, e.school, e.markaz, e.tehsil, e.wing, e.sequence)
            }
        }
}
