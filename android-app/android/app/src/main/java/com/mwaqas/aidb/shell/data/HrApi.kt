package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.UserProfile
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** One HR sheet (a left-menu entry of the web's Staff Statement). [status] is the staff status it lists, or "table" for the lists built from other tables. */
class HrSheet(val key: String, val title: String, val subtitle: String, val status: String)

/** One school of the user's area (the web's hrSchoolCache entry: d, w, t, m, s, e). */
class HrSchool(val d: String, val w: String, val t: String, val m: String, val s: String, val e: String)

/** One staff record. [v] holds the database columns as text; [blob] is the lower-case text the keyword search looks in. */
class HrStaff(val v: Map<String, String>, val blob: String) {
    fun f(col: String): String = v[col] ?: ""
}

/** Outcome of a write: [ok] and the message to show (the database function's own message when it gives one). */
class HrResult(val ok: Boolean, val message: String)

/** A school found while choosing where to post someone. */
/** A school looked up by EMIS (name and place). */
class HrPlaceName(val schoolName: String, val district: String, val wing: String, val tehsil: String, val markaz: String)

class HrSchoolHit(val emis: String, val name: String, val tehsil: String, val district: String)

/** One sanctioned seat offered by "Adjusted Against" in the staff form (web: getSeatsForPosting). */
class HrFormSeat(val id: String, val label: String, val vacant: Int, val sanctioned: Int, val filled: Int)

class SneFilters(val district: String, val wing: String, val tehsil: String, val markaz: String, val emis: String)
class SneData(val teaching: SneCategory, val nonTeaching: SneCategory)

/** Which of the four filter dropdowns are fixed for this user (web: jurisdiction-lock.js). */
class HrLock(val district: Boolean, val wing: Boolean, val tehsil: Boolean, val markaz: Boolean)

/**
 * Staff Statement (HR). The staff tables live in a separate database project, so every read goes through the
 * `hr-gateway` edge function exactly like the web portal's js/api.js does.
 */
object HrApi {

    val SHEETS: List<HrSheet> = listOf(
        HrSheet("Staff", "Active Staff", "Browse and manage all active teaching staff records", "active"),
        HrSheet("Retirement", "Retirements", "Staff who have retired from service", "retired"),
        HrSheet("Resignation", "Resignations", "Staff who have resigned from service", "resigned"),
        HrSheet("Deceased", "Death Cases", "Deceased staff records", "deceased"),
        HrSheet("Termination", "Terminations", "Staff whose service was terminated", "terminated"),
        HrSheet("ContractEnded", "Contract Ended Employees", "Contract staff whose contract has ended — renew to reassign and reactivate", "contract_ended"),
        HrSheet("Deleted_Archive", "Deleted Archive", "Soft-deleted records stored for audit", "deleted"),
        HrSheet("AwaitingPosting", "Awaiting Posting", "Employees with no permanent school posting", "table"),
        HrSheet("TemporaryDuty", "Temporary Duty", "Employees currently on Temporary Duty at another school", "table"),
        HrSheet("Transfer_History", "Transfer History", "All transfer records and movement history", "table"),
        HrSheet("Promotions_History", "Promotions History", "All promotion events and scale changes", "table"),
        HrSheet("TD_History", "Temporary Duty History", "Every Temporary Duty created, completed, or cancelled", "table"),
        HrSheet("AwaitingPosting_History", "Awaiting Posting Issues", "Permanent assignments made from Awaiting Posting — reversible if made in error", "table"),
    )

    /** Database column to the display header, in the web's order (STAFF_COL_MAP in js/api.js). */
    val COLUMNS: List<Pair<String, String>> = listOf(
        "school_emis_code" to "SCHOOL EMIS CODE",
        "school_name" to "SCHOOL NAME",
        "markaz_name" to "MARKAZ NAME",
        "district" to "District",
        "wing" to "Wing",
        "tehsil" to "Tehsil",
        "personal_no" to "PERSONAL NO.",
        "name_of_teacher" to "NAME OF TEACHER",
        "parent_name" to "PARENT NAME",
        "date_of_birth" to "DATE OF BIRTH",
        "gender" to "GENDER",
        "cnic" to "CNIC",
        "address_as_per_cnic" to "ADDRESS AS PER CNIC",
        "designation" to "DESIGNATION",
        "working_as_head" to "WORKING AS HEAD",
        "bps" to "BPS",
        "pps" to "PPS",
        "nature_of_job" to "NATURE OF JOB",
        "date_of_permanentization" to "date of regularization",
        "date_of_entry_govt_service" to "DATE OF ENTRY IN GOVT- SERVICE",
        "first_place_of_posting" to "FIRST PLACE OF POSTING",
        "date_of_posting_present_school" to "DATE OF POSTING IN PRESENT SCHOOL",
        "date_of_joining_present_scale" to "DATE OF JOINING IN PRESENT SCALE",
        "subject" to "SUBJECT",
        "academic_qualification" to "ACADEMIC QUALIFICATION",
        "professional_qualification" to "PROFESSIONAL QUALIFICATION",
        "cell_no" to "CELL NO",
        "whatsapp_no" to "WHATSAPP NO.",
        "email_id" to "EMAIL ID",
        "bank_name_branch_code" to "BANK NAME & BRANCH CODE WHERE SALARY IS CREDIT",
        "salary_account_iban_no" to "SALARY ACCOUNT IBAN NO.",
        "date_of_retirement" to "DATE OF RETIREMENT",
        "contract_end_date" to "CONTRACT END DATE",
        "contract_end_order_no" to "CONTRACT END ORDER NO",
        "contract_end_remarks" to "CONTRACT END REMARKS",
        "contract_renewal_order_no" to "CONTRACT RENEWAL ORDER NO",
        "contract_start_date" to "CONTRACT START DATE",
        "contract_tenure_months" to "CONTRACT TENURE MONTHS",
        "contract_expected_end_date" to "CONTRACT EXPECTED END DATE",
        "status" to "Status",
        "changes_made_by" to "Changes Made by",
        "changes_made_at" to "Time",
    )

    private fun JSONObject.text(name: String): String = if (!has(name) || isNull(name)) "" else opt(name).toString().trim()

    private fun errorOf(body: String, fallback: String): String = try {
        val o = JSONObject(body)
        o.optString("error", "").ifBlank { o.optString("message", "").ifBlank { fallback } }
    } catch (e: Exception) {
        fallback
    }

    /** One read through hr-gateway. Returns the `data` array of the reply. */
    private suspend fun gatewaySelect(table: String, columns: String, filters: JSONObject, orders: JSONArray?, token: String): JSONArray {
        val body = JSONObject().put("table", table).put("operation", "select").put("columns", columns).put("filters", filters)
        if (orders != null) body.put("orders", orders)
        val r = AuthApi.postFunction("hr-gateway", body.toString(), token)
        if (r.code !in 200..299) throw Exception(errorOf(r.body, "Gateway error (" + r.code + ")"))
        val data = JSONObject(r.body).opt("data")
        return if (data is JSONArray) data else JSONArray()
    }

    /** For the import check: which Personal Nos, CNICs and EMIS codes already exist. */
    suspend fun importLookup(pnos: List<String>, cnics: List<String>, emis: List<String>, token: String): Triple<Set<String>, Set<String>, Set<String>> {
        suspend fun found(col: String, values: List<String>): Set<String> {
            val out = HashSet<String>()
            for (chunk in values.chunked(200)) {
                val f = JSONObject().put(col, JSONObject().put("in", JSONArray(chunk)))
                val a = gatewaySelect("staff", col, f, null, token)
                for (i in 0 until a.length()) out.add(a.getJSONObject(i).text(col).trim())
            }
            return out
        }
        return Triple(found("personal_no", pnos), found("cnic", cnics), schoolPlaces(emis, token).keys)
    }

    /** The staff of one status sheet, narrowed to the user's area exactly like the web (_buildUserSchoolFilter on school_emis_code). */
    suspend fun staff(sheet: HrSheet, u: UserProfile, token: String): List<HrStaff> {
        val orders = JSONArray().put(JSONObject().put("col", "name_of_teacher").put("ascending", true))
        val a = gatewaySelect("staff", "*", JSONObject().put("status", sheet.status), orders, token)
        val filter = Scope.schoolFilter(u, "school_emis_code")
        val out = ArrayList<HrStaff>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val m = LinkedHashMap<String, String>()
            for ((col, _) in COLUMNS) m[col] = o.text(col)
            if (filter != null && !filter(m)) continue
            val blob = COLUMNS.joinToString(" ") { m[it.first] ?: "" }.lowercase()
            out.add(HrStaff(m, blob))
        }
        return out
    }

    /** Awaiting Posting and Temporary Duty totals for the two cards (web: getHrSummaryCounts). */
    suspend fun counts(token: String): Pair<Int, Int> {
        val awaiting = gatewaySelect(
            "staff_awaiting_posting", "id,previous_district,previous_wing,previous_tehsil,previous_markaz",
            JSONObject().put("status", JSONObject().put("in", JSONArray().put("awaiting").put("on_temporary_duty"))), null, token,
        )
        val td = gatewaySelect("staff_temporary_duty", "id", JSONObject().put("status", "active"), null, token)
        return Pair(awaiting.length(), td.length())
    }

    /** The user's schools for the District / Wing / Tehsil / Markaz dropdowns and the "no head" card (web: getSchoolHierarchyForUser). */
    suspend fun schools(u: UserProfile, token: String): List<HrSchool> {
        val filter = Scope.schoolFilter(u, "emis")
        val out = ArrayList<HrSchool>()
        var cursor: String? = null
        while (true) {
            var path = "schools?select=district,wing,tehsil,markaz,school_name,emis&order=emis.asc&limit=1000"
            if (cursor != null) path += "&emis=gt." + DashboardApi.enc(cursor)
            val r = AuthApi.get(path, token)
            if (r.code !in 200..299) throw Exception(errorOf(r.body, "Could not load the school list (" + r.code + ")"))
            val a = JSONArray(r.body)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val row = mapOf<String, String?>(
                    "district" to o.text("district"), "wing" to o.text("wing"), "tehsil" to o.text("tehsil"),
                    "markaz_name" to o.text("markaz"), "emis" to o.text("emis"),
                )
                if (filter != null && !filter(row)) continue
                out.add(HrSchool(o.text("district"), o.text("wing"), o.text("tehsil"), o.text("markaz"), o.text("school_name"), o.text("emis")))
            }
            if (a.length() < 1000) break
            cursor = a.getJSONObject(a.length() - 1).text("emis")
        }
        return out
    }

    /** Which dropdowns are fixed for this user (web: getJurisdictionLockLevel + applyJurisdictionLock). */
    fun lockFor(u: UserProfile): HrLock {
        if (u.isAdmin) return HrLock(false, false, false, false)
        if (!u.isAeo) {
            val d = (u.designation ?: "").lowercase().filter { it in 'a'..'z' }
            if (d == "dydeo") return HrLock(true, true, true, false)
            if (d == "deo") return HrLock(true, true, false, false)
            if (d == "ceo") return HrLock(true, false, false, false)
        }
        val type = (u.scopeType ?: "").trim()
        val tags = (u.scopeValue ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tags.isNotEmpty()) {
            when (type) {
                "District" -> return HrLock(false, false, false, false)
                "Wing" -> return HrLock(true, tags.size <= 1, false, false)
                "Tehsil" -> return HrLock(true, true, tags.size <= 1, false)
                "Markaz" -> return HrLock(true, true, true, false)
            }
        }
        return HrLock(true, true, true, true)
    }

    /** The row as the web holds it: display header to value, in the Staff sheet's column order. */
    fun exportRow(r: HrStaff): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for ((col, header) in COLUMNS) m[header] = r.f(col)
        return m
    }

    private val PLAIN_DECIMAL = Regex("^-?\\d+\\.0+$")

    private fun JSONObject.numText(name: String): String {
        val t = text(name)
        return if (PLAIN_DECIMAL.matches(t)) t.substringBefore('.') else t
    }

    private fun lite(o: JSONObject, emisCol: String): HrStaffLite =
        HrStaffLite(o.text("personal_no"), o.text("name_of_teacher"), o.text("designation"), o.text("bps"), o.text("subject"), o.text(emisCol))

    /**
     * Vacant-seat rows and Temporary Duty remarks for the Staff Statement download (web: getStaffStatementExtras).
     * All reads go through hr-gateway except the school names, which come from the public / private school tables.
     */
    suspend fun staffExtras(emisListIn: List<String>, token: String): HrExtrasResult {
        val emisList = emisListIn.filter { it.isNotEmpty() }.distinct()
        if (emisList.isEmpty()) return HrExtrasResult(emptyList(), emptyMap())
        val emisSet = emisList.toSet()

        val sa = gatewaySelect(
            "sne_subject_sanctioned",
            "emis, school_name, district, wing, tehsil, markaz_name, category, designation, grade, subject_label, sanctioned_count, abolished_count, filled_count, remarks",
            JSONObject().put("emis", JSONObject().put("in", JSONArray(emisList))), null, token,
        )
        val seats = ArrayList<HrSeat>()
        for (i in 0 until sa.length()) {
            val o = sa.getJSONObject(i)
            seats.add(
                HrSeat(
                    o.text("emis"), o.text("school_name"), o.text("district"), o.text("wing"), o.text("tehsil"), o.text("markaz_name"),
                    o.text("category"), o.text("designation"), o.numText("grade"), o.text("subject_label"),
                    o.optInt("sanctioned_count", 0), o.optInt("abolished_count", 0), o.optInt("filled_count", 0), o.text("remarks"),
                ),
            )
        }

        val ta = gatewaySelect(
            "staff_temporary_duty", "personal_no, original_school_emis, temporary_school_emis, temporary_school_name, order_number",
            JSONObject().put("status", "active"), null, token,
        )
        val tds = ArrayList<HrTd>()
        for (i in 0 until ta.length()) {
            val o = ta.getJSONObject(i)
            val td = HrTd(o.text("personal_no"), o.text("original_school_emis"), o.text("temporary_school_emis"), o.text("temporary_school_name"), o.text("order_number"))
            if (td.originalEmis in emisSet || td.tempEmis in emisSet) tds.add(td)
        }
        if (tds.isEmpty()) return HrExtras.build(emisList, seats, tds, emptyMap(), emptyList(), emptyMap())

        val pnos = tds.map { it.personalNo }.filter { it.isNotEmpty() }.distinct()
        val ra = gatewaySelect("staff", "*", JSONObject().put("personal_no", JSONObject().put("in", JSONArray(pnos))), null, token)
        val byPno = LinkedHashMap<String, HrStaffLite>()
        for (i in 0 until ra.length()) {
            val l = lite(ra.getJSONObject(i), "school_emis_code")
            byPno[l.personalNo] = l
        }
        val da = gatewaySelect(
            "staff", "personal_no, name_of_teacher, designation, bps, subject, school_emis_code, district, wing, tehsil, markaz_name",
            JSONObject().put("school_emis_code", JSONObject().put("in", JSONArray(emisList))).put("status", "active"), null, token,
        )
        val dest = ArrayList<HrStaffLite>()
        for (i in 0 until da.length()) dest.add(lite(da.getJSONObject(i), "school_emis_code"))

        val touched = LinkedHashSet<String>()
        for (t in tds) {
            if (t.originalEmis.isNotEmpty()) touched.add(t.originalEmis)
            if (t.tempEmis.isNotEmpty()) touched.add(t.tempEmis)
        }
        val meta = LinkedHashMap<String, HrSchoolMeta>()
        for (chunk in touched.toList().chunked(100)) {
            val inList = chunk.joinToString(",") { DashboardApi.enc(it) }
            try {
                val r = AuthApi.get("public_schools?select=emis,school_name,markaz_name,tehsil,wing&emis=in.($inList)", token)
                if (r.code in 200..299) {
                    val a = JSONArray(r.body)
                    for (i in 0 until a.length()) {
                        val o = a.getJSONObject(i)
                        meta[o.text("emis")] = HrSchoolMeta(o.text("school_name"), o.text("markaz_name"), o.text("tehsil"), o.text("wing"))
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
        for (chunk in touched.toList().chunked(100)) {
            val inList = chunk.joinToString(",") { DashboardApi.enc(it) }
            try {
                val r = AuthApi.get("private_schools?select=emis,school_name,markaz_name,tehsil&emis=in.($inList)", token)
                if (r.code in 200..299) {
                    val a = JSONArray(r.body)
                    for (i in 0 until a.length()) {
                        val o = a.getJSONObject(i)
                        meta[o.text("emis")] = HrSchoolMeta(o.text("school_name"), o.text("markaz_name"), o.text("tehsil"), "")
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
        return HrExtras.build(emisList, seats, tds, byPno, dest, meta)
    }

    private fun JSONObject.num(name: String): Long? {
        if (!has(name) || isNull(name)) return null
        val v = opt(name)
        return when (v) {
            is Number -> v.toLong()
            is String -> v.trim().toDoubleOrNull()?.toLong()
            else -> null
        }
    }

    /**
     * Data for "Download SNE" (web: getSneSummary): the sanctioned-seat rows for the current filters and the user's area,
     * pivoted per school, with each school's level from public_schools.
     */
    suspend fun sneSummary(u: UserProfile, f: SneFilters, token: String, order: Comparator<String>): SneData {
        val filters = JSONObject()
        if (f.district.isNotEmpty()) filters.put("district", f.district)
        else if (!u.isAdmin && !u.district.isNullOrEmpty()) filters.put("district", u.district)
        if (f.wing.isNotEmpty()) filters.put("wing", f.wing)
        if (f.tehsil.isNotEmpty()) filters.put("tehsil", f.tehsil)
        if (f.markaz.isNotEmpty()) filters.put("markaz_name", f.markaz)
        if (f.emis.isNotEmpty()) filters.put("emis", f.emis)

        val a = gatewaySelect("sne_subject_sanctioned", "*", filters, null, token)
        val scope = Scope.schoolFilter(u, "emis")
        val raws = ArrayList<SneRaw>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (scope != null) {
                val row = mapOf<String, String?>(
                    "district" to o.text("district"), "wing" to o.text("wing"), "tehsil" to o.text("tehsil"),
                    "markaz_name" to o.text("markaz_name"), "emis" to o.text("emis"),
                )
                if (!scope(row)) continue
            }
            val g = o.opt("grade")
            raws.add(
                SneRaw(
                    o.text("emis"), o.text("school_name"), o.text("markaz_name"), o.text("district"), o.text("wing"), o.text("tehsil"),
                    o.text("category"), o.text("subject_code"), o.text("subject_label"), if (g is Number) g.toInt() else null,
                    o.num("sanctioned_count") ?: 0, o.num("abolished_count") ?: 0, o.num("effective_sanctioned_count"),
                    o.num("filled_count") ?: 0, o.num("vacant_count"),
                ),
            )
        }
        val teaching = SneReport.buildCategory(raws.filter { it.category == "teaching" }, true, order)
        val nonTeaching = SneReport.buildCategory(raws.filter { it.category == "non_teaching" }, false, order)

        val all = (teaching.rows + nonTeaching.rows).map { it.emis }.distinct()
        val level = HashMap<String, String>()
        for (chunk in all.chunked(150)) {
            val inList = chunk.joinToString(",") { DashboardApi.enc(it) }
            try {
                val r = AuthApi.get("public_schools?select=emis,level&emis=in.($inList)", token)
                if (r.code in 200..299) {
                    val la = JSONArray(r.body)
                    for (i in 0 until la.length()) {
                        val o = la.getJSONObject(i)
                        level[o.text("emis")] = o.text("level")
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
        for (r in teaching.rows + nonTeaching.rows) r.level = level[r.emis] ?: ""
        return SneData(teaching, nonTeaching)
    }

    // ---- Awaiting Posting, Temporary Duty and the history lists (everything that is not a plain staff status) ----

    /** Text of a JSON value like JavaScript's `value || ''`: null, false, 0 and empty become blank. */
    private fun jsStr(v: Any?): String {
        if (v == null || v == JSONObject.NULL) return ""
        if (v is Boolean) return if (v) "true" else ""
        if (v is Number) {
            val d = v.toDouble()
            if (d == 0.0) return ""
            return if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else v.toString()
        }
        return v.toString()
    }

    private val EVENT_STAFF_COLUMNS = "personal_no, cnic, designation, bps, school_emis_code, school_name, markaz_name, district, wing, tehsil"

    private suspend fun loadEvents(types: List<String>, token: String): List<HrEvent> {
        val a = gatewaySelect("staff_events", "*", JSONObject().put("event_type", JSONObject().put("in", JSONArray(types))), null, token)
        val out = ArrayList<HrEvent>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val det = LinkedHashMap<String, String>()
            val d = o.optJSONObject("details")
            if (d != null) {
                val keys = d.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    det[k] = jsStr(d.opt(k))
                }
            }
            out.add(HrEvent(o.text("id"), o.text("personal_no"), o.text("employee_name"), o.text("event_type"), o.text("notification_no"), o.text("effective_date"), o.text("created_by"), o.text("created_at"), det))
        }
        return out
    }

    private suspend fun loadEventStaff(events: List<HrEvent>, token: String): Map<String, HrEventStaff> {
        val pnos = events.map { it.personalNo }.filter { it.isNotEmpty() }.distinct()
        val out = HashMap<String, HrEventStaff>()
        for (chunk in pnos.chunked(400)) {
            val a = gatewaySelect("staff", EVENT_STAFF_COLUMNS, JSONObject().put("personal_no", JSONObject().put("in", JSONArray(chunk))), null, token)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out[o.text("personal_no")] = HrEventStaff(o.text("cnic"), o.text("designation"), o.text("school_emis_code"), o.text("district"), o.text("wing"), o.text("tehsil"), o.text("markaz_name"))
            }
        }
        return out
    }

    private fun eventScope(u: UserProfile): ((HrEventStaff) -> Boolean)? {
        val f = Scope.schoolFilter(u, "school_emis_code") ?: return null
        return fun(s: HrEventStaff): Boolean = f(
            mapOf<String, String?>("district" to s.district, "wing" to s.wing, "tehsil" to s.tehsil, "markaz_name" to s.markaz, "school_emis_code" to s.emis),
        )
    }

    private suspend fun schoolPlaces(emisList: List<String>, token: String): Map<String, HrPlace> {
        val out = LinkedHashMap<String, HrPlace>()
        for (chunk in emisList.chunked(100)) {
            val inList = chunk.joinToString(",") { DashboardApi.enc(it) }
            try {
                val r = AuthApi.get("public_schools?select=emis,district,wing,tehsil,markaz_name&emis=in.($inList)", token)
                if (r.code in 200..299) {
                    val a = JSONArray(r.body)
                    for (i in 0 until a.length()) {
                        val o = a.getJSONObject(i)
                        out[o.text("emis")] = HrPlace(o.text("district"), o.text("wing"), o.text("tehsil"), o.text("markaz_name"))
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
        for (chunk in emisList.chunked(100)) {
            val inList = chunk.joinToString(",") { DashboardApi.enc(it) }
            try {
                val r = AuthApi.get("private_schools?select=emis,district,tehsil,markaz_name&emis=in.($inList)", token)
                if (r.code in 200..299) {
                    val a = JSONArray(r.body)
                    for (i in 0 until a.length()) {
                        val o = a.getJSONObject(i)
                        val emis = o.text("emis")
                        if (!out.containsKey(emis)) out[emis] = HrPlace(o.text("district"), "", o.text("tehsil"), o.text("markaz_name"))
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
        return out
    }

    /** The rows and headers of one of the table-style lists (web: loadSheetForClient for these sheets). */
    suspend fun table(sheet: HrSheet, u: UserProfile, token: String): HrTableData {
        val embed = "*, staff(name_of_teacher, cnic, designation, bps)"
        when (sheet.key) {
            "AwaitingPosting" -> {
                val orders = JSONArray().put(JSONObject().put("col", "entry_date").put("ascending", false))
                val filters = JSONObject().put("status", JSONObject().put("in", JSONArray().put("awaiting").put("on_temporary_duty")))
                val a = gatewaySelect("staff_awaiting_posting", embed, filters, orders, token)
                val rows = ArrayList<HrApRow>()
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val st = o.optJSONObject("staff")
                    rows.add(
                        HrApRow(
                            o.text("id"), o.text("personal_no"), o.text("status"), o.text("reason"), o.text("remarks"), o.text("entry_date"),
                            o.text("previous_school_name"), o.text("previous_tehsil"), o.text("previous_markaz"), o.text("previous_district"), o.text("previous_wing"),
                            st?.text("name_of_teacher") ?: "", st?.text("cnic") ?: "", st?.text("designation") ?: "", st?.text("bps") ?: "",
                            previousEmis = o.text("previous_school_emis"),
                        ),
                    )
                }
                return HrSheets.awaitingSheet(rows)
            }
            "TemporaryDuty" -> {
                val orders = JSONArray().put(JSONObject().put("col", "start_date").put("ascending", false))
                val a = gatewaySelect("staff_temporary_duty", embed, JSONObject().put("status", "active"), orders, token)
                val rows = ArrayList<HrTdRow>()
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val st = o.optJSONObject("staff")
                    rows.add(
                        HrTdRow(
                            o.text("id"), o.text("personal_no"), o.text("original_school_name"), o.text("temporary_school_name"), o.text("start_date"), o.text("end_date"),
                            o.text("order_number"), st?.text("name_of_teacher") ?: "", st?.text("cnic") ?: "", st?.text("designation") ?: "",
                        ),
                    )
                }
                return HrSheets.temporaryDutySheet(rows)
            }
            "Transfer_History", "Promotions_History" -> {
                val promotion = sheet.key == "Promotions_History"
                val events = loadEvents(if (promotion) listOf("promotion") else listOf("transfer", "mutual_transfer"), token)
                return HrSheets.transferOrPromotion(events, loadEventStaff(events, token), promotion, eventScope(u))
            }
            "TD_History" -> {
                val events = loadEvents(listOf("td_created", "td_completed", "td_cancelled"), token)
                return HrSheets.tdHistory(events, loadEventStaff(events, token), eventScope(u))
            }
            "AwaitingPosting_History" -> {
                val events = loadEvents(listOf("awaiting_posting_assigned", "awaiting_posting_reverted"), token)
                val emis = LinkedHashSet<String>()
                for (e in events) {
                    val a1 = e.details["assigned_school_emis"] ?: ""
                    val a2 = e.details["previous_school_emis"] ?: ""
                    if (a1.isNotEmpty()) emis.add(a1)
                    if (a2.isNotEmpty()) emis.add(a2)
                }
                return HrSheets.awaitingHistory(events, loadEventStaff(events, token), schoolPlaces(emis.toList(), token), eventScope(u))
            }
        }
        throw Exception("This list is not available.")
    }

    // ---- writes (each one is a database function behind hr-gateway, exactly like the web portal's calls) ----

    suspend fun gatewayRpc(rpc: String, payload: JSONObject, token: String): HrResult {
        val body = JSONObject().put("rpc", rpc).put("payload", payload)
        val r = AuthApi.postFunction("hr-gateway", body.toString(), token)
        if (r.code !in 200..299) return HrResult(false, errorOf(r.body, "Gateway error (" + r.code + ")"))
        val data = try { JSONObject(r.body).opt("data") } catch (e: Exception) { null }
        if (data is JSONObject) {
            val ok = data.optBoolean("success", false)
            val msg = data.optString("message", "").ifEmpty { data.optString("error", "") }
            return HrResult(ok, msg)
        }
        return HrResult(false, "Unexpected reply from the server.")
    }

    private fun nullable(v: String?): Any = if (v.isNullOrEmpty()) JSONObject.NULL else v

    /** Assign an Awaiting Posting employee permanently to a school (the database checks vacancy and grade rules). */
    suspend fun assignAwaiting(awaitingId: String, targetEmis: String, orderNumber: String, orderDate: String, token: String): HrResult =
        gatewayRpc(
            "assign_awaiting_staff_to_school",
            JSONObject().put("p_awaiting_id", awaitingId).put("p_target_emis", targetEmis).put("p_order_number", nullable(orderNumber)).put("p_order_date", nullable(orderDate)),
            token,
        )

    /** Create a Temporary Duty (from Awaiting Posting, or from an active staff record when [awaitingId] is empty). */
    suspend fun createTemporaryDuty(
        personalNo: String, tempEmis: String, startDate: String, endDate: String, orderNumber: String, orderDate: String, awaitingId: String, token: String,
        remarks: String = "",
    ): HrResult = gatewayRpc(
        "create_temporary_duty",
        JSONObject().put("p_personal_no", personalNo).put("p_temp_emis", tempEmis).put("p_start_date", startDate).put("p_end_date", nullable(endDate))
            .put("p_reason", JSONObject.NULL).put("p_remarks", nullable(remarks)).put("p_order_number", nullable(orderNumber))
            .put("p_order_date", nullable(orderDate)).put("p_awaiting_id", nullable(awaitingId)),
        token,
    )

    suspend fun completeTemporaryDuty(tdId: String, token: String): HrResult = gatewayRpc("complete_temporary_duty", JSONObject().put("p_td_id", tdId), token)

    suspend fun cancelTemporaryDuty(tdId: String, token: String): HrResult = gatewayRpc("cancel_temporary_duty", JSONObject().put("p_td_id", tdId), token)

    /** Undo an assignment made from Awaiting Posting (the person goes back to Awaiting Posting; recorded in history). */
    suspend fun revertAwaitingAssignment(eventId: String, token: String): HrResult =
        gatewayRpc("revert_awaiting_posting_assignment", JSONObject().put("p_event_id", eventId), token)

    /** Schools matching an EMIS (7+ digits, prefix) or name (2+ letters), public and private, up to 10 each (web: searchSchoolsForAssignment). */
    suspend fun searchSchools(keyword: String, token: String): List<HrSchoolHit> {
        val kw = keyword.trim()
        val isEmis = kw.isNotEmpty() && kw.all { it in '0'..'9' }
        if (isEmis && kw.length < 7) return emptyList()
        if (!isEmis && kw.length < 2) return emptyList()
        val out = ArrayList<HrSchoolHit>()
        val filter = if (isEmis) "emis=like." + DashboardApi.enc(kw) + "*" else "school_name=ilike.*" + DashboardApi.enc(kw) + "*"
        for (table in listOf("public_schools", "private_schools")) {
            val r = AuthApi.get(table + "?select=emis,school_name,district,tehsil&" + filter + "&limit=10", token)
            if (r.code !in 200..299) continue
            val a = JSONArray(r.body)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(HrSchoolHit(o.text("emis"), o.text("school_name"), o.text("tehsil"), o.text("district")))
            }
        }
        return out
    }

    // ---- staff actions on Active Staff: Transfer, Retirement / Resignation / Termination / Death, End Contract ----

    /** The designations offered on the Promotion form (the live web form's list). */
    val PROMOTION_DESIGNATIONS: List<String> = listOf("PST", "ESE", "EST", "PET", "SESE", "SST", "SSE", "Headmaster", "Headmistress")

    private val MONTH_NAMES = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** The web's _fromDateInput: 2026-05-12 becomes 12-May-2026 (the form the HR tables store dates in). */
    fun fromDateInput(str: String): String {
        if (str.isEmpty()) return ""
        val p = str.split("-")
        if (p.size != 3) return str
        val m = p[1].toIntOrNull() ?: return str
        if (m < 1 || m > 12) return str
        return p[2] + "-" + MONTH_NAMES[m - 1] + "-" + p[0]
    }

    private fun nowIso(): String {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return f.format(java.util.Date())
    }

    /** Reply of an hr-gateway function call as (data, error text). */
    private suspend fun gatewayRpcRaw(rpc: String, payload: JSONObject, token: String): Pair<Any?, String?> {
        val body = JSONObject().put("rpc", rpc).put("payload", payload)
        val r = AuthApi.postFunction("hr-gateway", body.toString(), token)
        if (r.code !in 200..299) return Pair(null, errorOf(r.body, "Gateway error (" + r.code + ")"))
        val data = try { JSONObject(r.body).opt("data") } catch (e: Exception) { null }
        return Pair(data, null)
    }

    private suspend fun gatewayInsert(table: String, row: JSONObject, token: String): String? {
        val body = JSONObject().put("table", table).put("operation", "insert").put("payload", row)
        val r = AuthApi.postFunction("hr-gateway", body.toString(), token)
        return if (r.code in 200..299) null else errorOf(r.body, "Gateway error (" + r.code + ")")
    }

    /** Empty text becomes null, like the web's _sanitizeEmpty. */
    private fun sanitized(o: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = o.get(k)
            if (v is String && v.isEmpty()) out.put(k, JSONObject.NULL) else out.put(k, v)
        }
        return out
    }

    private suspend fun privilegedUpdate(pno: String, updates: JSONObject, token: String): HrResult {
        val (data, err) = gatewayRpcRaw("staff_privileged_update", JSONObject().put("p_personal_no", pno).put("p_updates", sanitized(updates)), token)
        if (err != null) return HrResult(false, err)
        val n = when (data) {
            is Number -> data.toInt()
            is Boolean -> if (data) 1 else 0
            else -> 0
        }
        if (n == 0) return HrResult(false, "No staff record found for personal number \"" + pno + "\", or you're not authorized to modify it.")
        return HrResult(true, "")
    }

    private suspend fun staffOne(pno: String, columns: String, token: String): JSONObject? {
        val a = gatewaySelect("staff", columns, JSONObject().put("personal_no", pno), null, token)
        return if (a.length() > 0) a.getJSONObject(0) else null
    }

    /** The school of this EMIS from the schools table (any area), or null (web: the lookup in executeTransfer). */
    suspend fun schoolByEmis(emis: String, token: String): HrPlaceName? {
        val r = AuthApi.get("schools?select=district,wing,tehsil,markaz,school_name&emis=eq." + DashboardApi.enc(emis) + "&limit=1", token)
        if (r.code !in 200..299) return null
        val a = JSONArray(r.body)
        if (a.length() == 0) return null
        val o = a.getJSONObject(0)
        return HrPlaceName(o.text("school_name"), o.text("district"), o.text("wing"), o.text("tehsil"), o.text("markaz"))
    }

    /** Move an active employee to another school (web: executeTransfer). [joiningDate] is stored as typed (YYYY-MM-DD), like the live web form. */
    suspend fun transfer(pno: String, targetEmis: String, notificationNo: String, joiningDate: String, userName: String, token: String): HrResult {
        val s = staffOne(pno, "name_of_teacher, school_emis_code, markaz_name, tehsil, district, wing, bps", token)
            ?: return HrResult(false, "No staff record found for personal number \"" + pno + "\".")
        val dest = schoolByEmis(targetEmis, token) ?: return HrResult(false, "EMIS \"" + targetEmis + "\" was not found in the schools list.")
        val grade = HrExtras.jsParseInt(s.text("bps"))
        if (grade != null) {
            val (vac, vacErr) = gatewayRpcRaw("check_grade_vacancy", JSONObject().put("p_emis", targetEmis).put("p_grade", grade), token)
            if (vacErr == null && vac is Boolean && !vac) return HrResult(false, "Vacant seat not available for BPS-" + grade + " at EMIS " + targetEmis + ".")
        }
        val joined = joiningDate
        val updates = JSONObject()
            .put("school_emis_code", targetEmis).put("school_name", dest.schoolName).put("markaz_name", dest.markaz)
            .put("tehsil", dest.tehsil).put("district", dest.district).put("wing", dest.wing)
            .put("date_of_posting_present_school", joined).put("status", "active")
            .put("changes_made_by", userName).put("changes_made_at", nowIso())
        val r = privilegedUpdate(pno, updates, token)
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", s.text("name_of_teacher")).put("event_type", "transfer")
                    .put("notification_no", notificationNo).put("effective_date", joined)
                    .put(
                        "details",
                        JSONObject().put("from_emis", s.text("school_emis_code")).put("to_emis", targetEmis).put("from_markaz", s.text("markaz_name"))
                            .put("to_markaz", dest.markaz).put("to_school", dest.schoolName),
                    )
                    .put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Transfer completed successfully.")
    }

    /** Transfer In, step 1: find the employee by Personal No. in any area (web: lookupStaffForTransferIn). Null when there is no such record. */
    suspend fun transferInLookup(pno: String, token: String): HrStaff? {
        val (data, err) = gatewayRpcRaw("staff_by_personal_no_privileged", JSONObject().put("p_personal_nos", JSONArray().put(pno)), token)
        if (err != null) throw Exception(err)
        if (data is JSONArray && data.length() > 0) {
            val o = data.getJSONObject(0)
            val m = LinkedHashMap<String, String>()
            for (k in listOf("personal_no", "name_of_teacher", "designation", "bps", "status", "school_emis_code", "school_name", "markaz_name", "tehsil", "district", "wing")) {
                m[k] = o.text(k)
            }
            return HrStaff(m, "")
        }
        return null
    }

    /**
     * Transfer In, step 2 (web: executeTransferIn): the employee may be posted anywhere, the new school must be in the user's own area.
     * The gateway looks the school up and checks the area; the database function checks the vacant seat and writes the history event.
     */
    suspend fun transferIn(pno: String, targetEmis: String, notificationNo: String, joiningDate: String, userName: String, token: String): HrResult {
        val payload = JSONObject().put("p_personal_no", pno).put("p_target_emis", targetEmis)
            .put("p_notification_no", notificationNo).put("p_joining_date", joiningDate).put("p_caller_name", userName)
        return gatewayRpc("staff_transfer_in_privileged", payload, token)
    }

    // ---- Add Staff / Edit Record (web: addStaffRow, updateStaffRow and the form's lookups) ----

    /** Active designation names, optionally of one category (teaching / non_teaching), A to Z (web: getStaffDesignations). */
    suspend fun designationNames(category: String, token: String): List<String> {
        val f = JSONObject().put("active", true)
        if (category.isNotEmpty()) f.put("category", category)
        val a = gatewaySelect("staff_designations", "*", f, JSONArray().put(JSONObject().put("col", "name").put("ascending", true)), token)
        val out = ArrayList<String>()
        for (i in 0 until a.length()) out.add(a.getJSONObject(i).text("name"))
        return out
    }

    /** Designation name -> category for every designation (web: getDesignationCategoryMap). */
    suspend fun designationCategoryMap(token: String): Map<String, String> {
        val a = gatewaySelect("staff_designations", "name, category", JSONObject(), null, token)
        val m = LinkedHashMap<String, String>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            m[o.text("name")] = o.text("category").ifEmpty { "teaching" }
        }
        return m
    }

    /** The sanctioned seats of a school for one designation group, with their counts (web: getSeatsForPosting). */
    suspend fun seatsForPosting(emis: String, group: String, token: String): List<HrFormSeat> {
        val (data, err) = gatewayRpcRaw("seats_for_posting", JSONObject().put("p_emis", emis).put("p_designation_group", group), token)
        if (err != null) throw Exception(err)
        val out = ArrayList<HrFormSeat>()
        if (data is JSONArray) {
            for (i in 0 until data.length()) {
                val o = data.getJSONObject(i)
                val vacant = o.optInt("vacant_count", 0)
                val sanctioned = o.optInt("sanctioned_count", 0)
                val filled = o.optInt("filled_count", 0)
                var label = o.text("subject_label").ifEmpty { o.text("designation") } + " — Grade " + o.text("grade") +
                    (if (o.optBoolean("is_head_post", false)) " (Head)" else "") +
                    " — Sanctioned: " + sanctioned + ", Filled: " + filled + ", Vacant: " + vacant
                if (vacant <= 0) label += "  ⚠ FULL"
                out.add(HrFormSeat(o.text("id"), label, vacant, sanctioned, filled))
            }
        }
        return out
    }

    /** The two columns the lists do not carry: Designation Group and the seat the person is adjusted against. */
    suspend fun staffFormExtras(pno: String, token: String): Pair<String, String> {
        val s = staffOne(pno, "designation_group, posted_against_seat_id", token)
        return Pair(s?.text("designation_group") ?: "", s?.text("posted_against_seat_id") ?: "")
    }

    /** True when another staff record you can see already has this value (web: checkPersonalNoDuplicate / checkCnicDuplicate / checkIbanDuplicate). */
    suspend fun staffHasValue(column: String, value: String, excludePno: String, token: String): Boolean {
        val a = gatewaySelect("staff", "personal_no", JSONObject().put(column, value), null, token)
        for (i in 0 until a.length()) {
            if (a.getJSONObject(i).text("personal_no") != excludePno) return true
        }
        return false
    }

    /** A date typed or stored in any of the usual formats, as YYYY-MM-DD ("" when it cannot be read) (web: toDateInputVal). */
    fun toDateInput(text: String): String {
        val s = text.trim()
        if (s.isEmpty()) return ""
        val iso = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(s)
        if (iso != null) return iso.groupValues[1] + "-" + iso.groupValues[2] + "-" + iso.groupValues[3]
        val mon = Regex("^(\\d{1,2})-([A-Za-z]{3})-(\\d{4})$").find(s)
        if (mon != null) {
            val idx = MONTH_NAMES.indexOfFirst { it.equals(mon.groupValues[2], ignoreCase = true) }
            if (idx < 0) return ""
            return mon.groupValues[3] + "-" + (idx + 1).toString().padStart(2, '0') + "-" + mon.groupValues[1].padStart(2, '0')
        }
        val num = Regex("^(\\d{1,2})[-/](\\d{1,2})[-/](\\d{4})$").find(s)
        if (num != null) {
            var day = num.groupValues[1].toInt()
            var mo = num.groupValues[2].toInt()
            if (day > 31) return ""
            if (mo > 12 && day <= 12) { val t = day; day = mo; mo = t }
            if (mo > 12) return ""
            return num.groupValues[3] + "-" + mo.toString().padStart(2, '0') + "-" + day.toString().padStart(2, '0')
        }
        return ""
    }

    /** Add Staff: school details always come from the EMIS itself, never from the form (web: addStaffRow). */
    suspend fun addStaff(data: Map<String, String>, userName: String, token: String): HrResult {
        val row = JSONObject()
        for ((k, v) in data) row.put(k, v)
        row.put("status", "active").put("changes_made_by", userName).put("changes_made_at", nowIso())
        val emis = data["school_emis_code"] ?: ""
        if (emis.isNotEmpty()) {
            val sc = schoolByEmis(emis, token)
            if (sc != null) {
                row.put("school_name", sc.schoolName).put("markaz_name", sc.markaz).put("district", sc.district).put("wing", sc.wing).put("tehsil", sc.tehsil)
            }
        }
        val err = gatewayInsert("staff", sanitized(row), token)
        if (err != null) return HrResult(false, err)
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", data["personal_no"] ?: "").put("employee_name", data["name_of_teacher"] ?: "").put("event_type", "create").put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Staff record added successfully.")
    }

    /** Edit Record: never changes the status or the Personal No.; school details re-derived from the EMIS (web: updateStaffRow). */
    suspend fun updateStaff(pno: String, data: Map<String, String>, userName: String, token: String): HrResult {
        val row = JSONObject()
        for ((k, v) in data) row.put(k, v)
        row.remove("personal_no")
        row.remove("status")
        row.put("changes_made_by", userName).put("changes_made_at", nowIso())
        val emis = data["school_emis_code"] ?: ""
        if (emis.isNotEmpty()) {
            val sc = schoolByEmis(emis, token)
            if (sc != null) {
                row.put("school_name", sc.schoolName).put("markaz_name", sc.markaz).put("district", sc.district).put("wing", sc.wing).put("tehsil", sc.tehsil)
            }
        }
        val r = privilegedUpdate(pno, row, token)
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", data["name_of_teacher"] ?: "").put("event_type", "update")
                    .put("details", JSONObject().put("updated_fields", JSONArray(data.keys.toList()))).put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Record updated successfully.")
    }

    // ---- Delete, Renew Contract, Revert / Undo (web: deleteStaffRow, renewStaffContract, revertToActiveStaff) ----

    private suspend fun gatewayDelete(table: String, idColumn: String, idValue: String, token: String): String? {
        val body = JSONObject().put("table", table).put("operation", "delete").put("id_column", idColumn).put("id_value", idValue)
        val r = AuthApi.postFunction("hr-gateway", body.toString(), token)
        return if (r.code in 200..299) null else errorOf(r.body, "Gateway error (" + r.code + ")")
    }

    private suspend fun eventById(id: String, token: String): JSONObject? {
        val a = gatewaySelect("staff_events", "*", JSONObject().put("id", id), null, token)
        return if (a.length() > 0) a.getJSONObject(0) else null
    }

    /** The web's _checkRevertWindow: an Admin can revert any time, everyone else only within 24 hours. Null means allowed. */
    fun revertWindowError(isAdmin: Boolean, actionTimestamp: String): String? {
        if (isAdmin) return null
        val t = HrSheets.jsTime(actionTimestamp)
        val hours = if (t == 0L) Double.POSITIVE_INFINITY else (System.currentTimeMillis() - t) / 3600000.0
        if (hours > 24) {
            return "This action can no longer be reverted — it was made more than 24 hours ago. Please contact an admin, who can revert it at any time."
        }
        return null
    }

    /** Admin only on the web: archives the record (status deleted) and logs a delete event. */
    suspend fun deleteStaff(pno: String, userName: String, token: String): HrResult {
        val s = staffOne(pno, "name_of_teacher", token)
        val r = privilegedUpdate(pno, JSONObject().put("status", "deleted").put("changes_made_by", userName).put("changes_made_at", nowIso()), token)
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", s?.text("name_of_teacher") ?: "").put("event_type", "delete")
                    .put("details", JSONObject().put("reason", "")).put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Record archived successfully.")
    }

    /** Contract Ended -> Active again at the chosen school, with the renewal order number and the new end date (typed YYYY-MM-DD). */
    suspend fun renewContract(pno: String, targetEmis: String, orderNumber: String, newEndDate: String, userName: String, token: String): HrResult {
        if (pno.isEmpty()) return HrResult(false, "Missing employee personal number.")
        if (targetEmis.isEmpty()) return HrResult(false, "Target school EMIS is required.")
        if (orderNumber.isEmpty()) return HrResult(false, "Contract Renewal Order Number is required.")
        if (newEndDate.isEmpty()) return HrResult(false, "New Contract End Date is required.")
        val s = staffOne(pno, "name_of_teacher, status", token) ?: return HrResult(false, "No staff record found for personal number \"" + pno + "\".")
        if (s.text("status") != "contract_ended") return HrResult(false, "This employee is not in Contract Ended status (status: " + s.text("status") + ").")
        val school = schoolByEmis(targetEmis, token) ?: return HrResult(false, "School with EMIS \"" + targetEmis + "\" was not found.")
        val endDate = fromDateInput(newEndDate)
        val updates = JSONObject()
            .put("status", "active").put("school_emis_code", targetEmis).put("school_name", school.schoolName).put("district", school.district)
            .put("wing", school.wing).put("tehsil", school.tehsil).put("markaz_name", school.markaz)
            .put("contract_end_date", endDate).put("contract_renewal_order_no", orderNumber)
            .put("contract_end_order_no", JSONObject.NULL).put("contract_end_remarks", JSONObject.NULL)
            .put("changes_made_by", userName).put("changes_made_at", nowIso())
        val r = privilegedUpdate(pno, updates, token)
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", s.text("name_of_teacher")).put("event_type", "contract_renewed")
                    .put("notification_no", orderNumber).put("effective_date", endDate)
                    .put("details", JSONObject().put("renewed_to_emis", targetEmis).put("renewed_to_school", school.schoolName))
                    .put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Contract renewed. Employee moved back to Active Staff.")
    }

    /** Retirement / Resignation / Deceased / Termination / Deleted Archive -> back to Active Staff. */
    suspend fun revertToActive(pno: String, isAdmin: Boolean, userName: String, token: String): HrResult {
        val s = staffOne(pno, "name_of_teacher, status, changes_made_at", token) ?: return HrResult(false, "No staff record found for personal number \"" + pno + "\".")
        val win = revertWindowError(isAdmin, s.text("changes_made_at"))
        if (win != null) return HrResult(false, win)
        val r = privilegedUpdate(pno, JSONObject().put("status", "active").put("changes_made_by", userName).put("changes_made_at", nowIso()), token)
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", s.text("name_of_teacher")).put("event_type", "revert")
                    .put("details", JSONObject().put("reverted_from_status", s.text("status"))).put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Reverted to active successfully.")
    }

    /** Undo a Promotion: put the old designation and BPS back and remove the promotion event. */
    suspend fun revertPromotion(eventId: String, pno: String, isAdmin: Boolean, userName: String, token: String): HrResult {
        if (eventId.isEmpty()) return HrResult(false, "Could not identify which promotion to undo (missing event id).")
        val ev = eventById(eventId, token) ?: return HrResult(false, "That promotion record could not be found — it may have already been reverted.")
        val win = revertWindowError(isAdmin, ev.text("created_at"))
        if (win != null) return HrResult(false, win)
        val d = ev.optJSONObject("details") ?: JSONObject()
        val r = privilegedUpdate(
            pno,
            JSONObject().put("designation", d.text("old_designation")).put("bps", d.text("old_bps")).put("changes_made_by", userName).put("changes_made_at", nowIso()),
            token,
        )
        if (!r.ok) return r
        gatewayDelete("staff_events", "id", eventId, token)
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", ev.text("employee_name")).put("event_type", "revert")
                    .put("details", JSONObject().put("reverted_event_type", "promotion").put("restored_designation", d.text("old_designation")).put("restored_bps", d.text("old_bps")))
                    .put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Promotion undone successfully.")
    }

    /** Undo a Transfer or a Mutual Transfer: send the employee (and the swap partner) back to the recorded original school(s). */
    suspend fun revertTransfer(eventId: String, pno: String, isAdmin: Boolean, userName: String, token: String): HrResult {
        if (eventId.isEmpty()) return HrResult(false, "Could not identify which transfer to undo (missing event id).")
        val ev = eventById(eventId, token) ?: return HrResult(false, "That transfer record could not be found — it may have already been reverted.")
        val win = revertWindowError(isAdmin, ev.text("created_at"))
        if (win != null) return HrResult(false, win)
        val d = ev.optJSONObject("details") ?: JSONObject()
        val fromEmis = d.text("from_emis")
        if (fromEmis.isEmpty()) return HrResult(false, "This transfer has no recorded original school to revert to.")
        val fromSchool = schoolByEmis(fromEmis, token)
            ?: return HrResult(false, "The original school (EMIS " + fromEmis + ") could not be found — it may have been removed from the schools list.")
        val eventType = ev.text("event_type")
        fun placeUpdate(emis: String, p: HrPlaceName) = JSONObject()
            .put("school_emis_code", emis).put("school_name", p.schoolName).put("markaz_name", p.markaz)
            .put("tehsil", p.tehsil).put("district", p.district).put("wing", p.wing)
            .put("changes_made_by", userName).put("changes_made_at", nowIso())
        if (eventType == "mutual_transfer") {
            val partnerPno = d.text("swapped_with_personal_no")
            if (partnerPno.isEmpty()) return HrResult(false, "This mutual transfer has no recorded swap partner to revert.")
            val toEmis = d.text("to_emis")
            val toSchool = schoolByEmis(toEmis, token)
                ?: return HrResult(false, "The swap partner's original school (EMIS " + toEmis + ") could not be found.")
            val (_, mtErr) = gatewayRpcRaw(
                "staff_mutual_transfer_privileged",
                JSONObject().put("p_personal_no_a", pno).put("p_personal_no_b", partnerPno)
                    .put("p_updates_a", sanitized(placeUpdate(fromEmis, fromSchool))).put("p_updates_b", sanitized(placeUpdate(toEmis, toSchool))),
                token,
            )
            if (mtErr != null) return HrResult(false, "Could not undo mutual transfer: " + mtErr)
            // The partner's matching event goes too, so their side disappears from Transfer History as well.
            val partnerEvents = gatewaySelect("staff_events", "*", JSONObject().put("personal_no", partnerPno).put("event_type", "mutual_transfer"), null, token)
            for (i in 0 until partnerEvents.length()) {
                val pe = partnerEvents.getJSONObject(i)
                val pd = pe.optJSONObject("details")
                if (pd != null && pd.text("swapped_with_personal_no") == pno) gatewayDelete("staff_events", "id", pe.text("id"), token)
            }
        } else {
            val r = privilegedUpdate(pno, placeUpdate(fromEmis, fromSchool), token)
            if (!r.ok) return r
        }
        gatewayDelete("staff_events", "id", eventId, token)
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", ev.text("employee_name")).put("event_type", "revert")
                    .put("details", JSONObject().put("reverted_event_type", eventType).put("restored_to_emis", fromEmis)).put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Transfer undone successfully.")
    }

    /** Retirement, Resignation, Termination or Death: moves the record out of Active Staff (web: executeStaffAction). */
    suspend fun separation(pno: String, actionType: String, effectiveDate: String, notificationNo: String, userName: String, token: String): HrResult {
        val newStatus = when (actionType) {
            "retirement", "retire" -> "retired"
            "resignation", "resign" -> "resigned"
            "termination", "terminate" -> "terminated"
            "death", "deceased" -> "deceased"
            else -> actionType
        }
        val s = staffOne(pno, "name_of_teacher", token) ?: return HrResult(false, "No staff record found for personal number \"" + pno + "\".")
        val r = privilegedUpdate(pno, JSONObject().put("status", newStatus).put("changes_made_by", userName).put("changes_made_at", nowIso()), token)
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", s.text("name_of_teacher")).put("event_type", newStatus)
                    .put("notification_no", notificationNo).put("effective_date", if (effectiveDate.isEmpty()) "" else fromDateInput(effectiveDate))
                    .put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Action completed.")
    }

    /** End a Contract employee's contract (web: endStaffContract). */
    suspend fun endContract(pno: String, endDate: String, orderNumber: String, remarks: String, userName: String, token: String): HrResult {
        val s = staffOne(pno, "name_of_teacher, nature_of_job, status", token) ?: return HrResult(false, "No staff record found for personal number \"" + pno + "\".")
        if (s.text("nature_of_job") != "Contract") return HrResult(false, "Only Contract employees can be moved to Contract Ended.")
        if (s.text("status") != "active") return HrResult(false, "This employee is not currently active (status: " + s.text("status") + ").")
        if (endDate.isEmpty()) return HrResult(false, "Contract End Date is required.")
        val endText = fromDateInput(endDate)
        val r = privilegedUpdate(
            pno,
            JSONObject().put("status", "contract_ended").put("contract_end_date", endText).put("contract_end_order_no", orderNumber).put("contract_end_remarks", remarks)
                .put("changes_made_by", userName).put("changes_made_at", nowIso()),
            token,
        )
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", s.text("name_of_teacher")).put("event_type", "contract_ended")
                    .put("notification_no", orderNumber).put("effective_date", endText).put("details", JSONObject().put("remarks", remarks))
                    .put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Contract ended. Employee moved to Contract Ended list.")
    }

    /** Promotion with a new designation, BPS and school (web: executePromotion). Dates are stored as typed (YYYY-MM-DD). */
    suspend fun promotion(
        pno: String, newDesignation: String, newBps: String, targetEmis: String, newPostingDate: String, newScaleDate: String,
        notificationNo: String, userName: String, token: String,
    ): HrResult {
        val s = staffOne(pno, "name_of_teacher, designation, bps, school_emis_code", token)
            ?: return HrResult(false, "No staff record found for personal number \"" + pno + "\".")
        val updates = JSONObject()
        val dest = if (targetEmis.isNotEmpty()) schoolByEmis(targetEmis, token) else null
        val grade = HrExtras.jsParseInt(newBps)
        val checkEmis = if (targetEmis.isNotEmpty()) targetEmis else s.text("school_emis_code")
        if (grade != null && checkEmis.isNotEmpty()) {
            val (vac, vacErr) = gatewayRpcRaw("check_grade_vacancy", JSONObject().put("p_emis", checkEmis).put("p_grade", grade), token)
            if (vacErr == null && vac is Boolean && !vac) return HrResult(false, "Vacant seat not available for BPS-" + grade + " at EMIS " + checkEmis + ".")
        }
        updates.put("designation", newDesignation).put("bps", newBps)
        // blank posting date = keep the current value (the form says so)
        if (newPostingDate.isNotEmpty()) updates.put("date_of_posting_present_school", newPostingDate)
        updates.put("date_of_joining_present_scale", newScaleDate)
        if (dest != null) {
            updates.put("school_emis_code", targetEmis).put("school_name", dest.schoolName).put("markaz_name", dest.markaz)
                .put("tehsil", dest.tehsil).put("district", dest.district).put("wing", dest.wing)
        }
        updates.put("changes_made_by", userName).put("changes_made_at", nowIso())
        val r = privilegedUpdate(pno, updates, token)
        if (!r.ok) return r
        try {
            gatewayInsert(
                "staff_events",
                JSONObject().put("personal_no", pno).put("employee_name", s.text("name_of_teacher")).put("event_type", "promotion")
                    .put("notification_no", notificationNo).put("effective_date", newScaleDate)
                    .put(
                        "details",
                        JSONObject().put("old_designation", s.text("designation")).put("new_designation", newDesignation)
                            .put("old_bps", s.text("bps")).put("new_bps", newBps),
                    )
                    .put("created_by", userName),
                token,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Promotion recorded successfully.")
    }

    // ---- Mutual Transfer ----

    class MutualCandidate(val personalNo: String, val name: String, val designation: String, val bps: String, val emis: String, val schoolName: String, val markaz: String)
    class MutualSearch(val candidates: List<MutualCandidate>, val usedPrivileged: Boolean)

    private fun candidateOf(o: JSONObject) = MutualCandidate(
        o.text("personal_no"), o.text("name_of_teacher"), o.text("designation"), o.text("bps"), o.text("school_emis_code"), o.text("school_name"), o.text("markaz_name"),
    )

    /** Active employees of the other school with the same BPS (works across areas through a database function). */
    suspend fun mutualCandidates(emis: String, bps: String, excludePno: String, token: String): MutualSearch {
        val payload = JSONObject().put("p_emis", emis).put("p_bps", bps).put("p_exclude_personal_no", if (excludePno.isEmpty()) JSONObject.NULL else excludePno)
        val (data, err) = gatewayRpcRaw("staff_by_emis_bps_privileged", payload, token)
        val rows = ArrayList<JSONObject>()
        if (err == null && data is JSONArray) {
            for (i in 0 until data.length()) rows.add(data.getJSONObject(i))
        } else {
            val a = gatewaySelect(
                "staff",
                "personal_no, name_of_teacher, designation, working_as_head, bps, pps, school_emis_code, school_name, markaz_name, tehsil, district, wing, date_of_posting_present_school",
                JSONObject().put("school_emis_code", emis).put("status", "active"), null, token,
            )
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (o.text("bps").trim() == bps) rows.add(o)
            }
        }
        val list = rows.map { candidateOf(it) }.filter { excludePno.isEmpty() || it.personalNo != excludePno }
        return MutualSearch(list, err == null)
    }

    /** Swap two same-BPS employees' schools in one database step, then record both events (web: executeMutualTransfer). */
    suspend fun mutualTransfer(pnoA: String, pnoB: String, notificationNo: String, dateA: String, dateB: String, userName: String, token: String): HrResult {
        if (pnoA.isEmpty() || pnoB.isEmpty()) return HrResult(false, "Both employees are required for a mutual transfer.")
        if (pnoA == pnoB) return HrResult(false, "Cannot mutually transfer an employee with themself.")
        val cols = "personal_no, name_of_teacher, school_emis_code, school_name, markaz_name, tehsil, district, wing, bps, status"
        val (rpcData, rpcErr) = gatewayRpcRaw("staff_by_personal_no_privileged", JSONObject().put("p_personal_nos", JSONArray().put(pnoA).put(pnoB)), token)
        val rows = ArrayList<JSONObject>()
        if (rpcErr == null && rpcData is JSONArray) {
            for (i in 0 until rpcData.length()) rows.add(rpcData.getJSONObject(i))
        } else {
            val a = gatewaySelect("staff", cols, JSONObject().put("personal_no", JSONObject().put("in", JSONArray().put(pnoA).put(pnoB))), null, token)
            for (i in 0 until a.length()) rows.add(a.getJSONObject(i))
        }
        val a = rows.firstOrNull { it.text("personal_no") == pnoA }
        val b = rows.firstOrNull { it.text("personal_no") == pnoB }
        val hint = " (Cross-jurisdiction lookup RPC isn't installed yet — ask an admin to run sql/mutual_transfer_personal_no_lookup.sql, otherwise employees outside your own jurisdiction won't be found here.)"
        if (a == null) return HrResult(false, "No staff record found for personal number \"" + pnoA + "\"." + (if (rpcErr != null) hint else ""))
        if (b == null) return HrResult(false, "No staff record found for personal number \"" + pnoB + "\"." + (if (rpcErr != null) hint else ""))
        if (a.text("status") != "active" || b.text("status") != "active") return HrResult(false, "Both employees must be active to process a mutual transfer.")
        if (a.text("bps").trim() != b.text("bps").trim()) {
            return HrResult(
                false,
                "BPS mismatch: " + a.text("name_of_teacher").ifEmpty { pnoA } + " is BPS-" + a.text("bps") + ", " + b.text("name_of_teacher").ifEmpty { pnoB } +
                    " is BPS-" + b.text("bps") + ". Mutual transfer requires the same BPS.",
            )
        }
        val aEmis = a.text("school_emis_code").trim()
        val bEmis = b.text("school_emis_code").trim()
        if (aEmis.isEmpty() || bEmis.isEmpty()) {
            val who = if (aEmis.isEmpty()) a.text("name_of_teacher").ifEmpty { pnoA } else b.text("name_of_teacher").ifEmpty { pnoB }
            return HrResult(false, "Cannot process: " + who + "'s staff record has no School EMIS Code on file. Fix that record first, then retry the mutual transfer.")
        }
        if (aEmis == bEmis) return HrResult(false, "Both employees are already posted at the same school.")

        val now = nowIso()
        fun upd(from: JSONObject, date: String) = JSONObject()
            .put("school_emis_code", from.text("school_emis_code")).put("school_name", from.text("school_name")).put("markaz_name", from.text("markaz_name"))
            .put("tehsil", from.text("tehsil")).put("district", from.text("district")).put("wing", from.text("wing"))
            .put("date_of_posting_present_school", date).put("status", "active").put("changes_made_by", userName).put("changes_made_at", now)
        val (_, mtErr) = gatewayRpcRaw(
            "staff_mutual_transfer_privileged",
            JSONObject().put("p_personal_no_a", pnoA).put("p_personal_no_b", pnoB).put("p_updates_a", sanitized(upd(b, dateA))).put("p_updates_b", sanitized(upd(a, dateB))),
            token,
        )
        if (mtErr != null) return HrResult(false, "Mutual transfer could not be completed: " + mtErr)

        fun ev(me: JSONObject, other: JSONObject, mePno: String, otherPno: String, date: String) = JSONObject()
            .put("personal_no", mePno).put("employee_name", me.text("name_of_teacher")).put("event_type", "mutual_transfer")
            .put("notification_no", notificationNo).put("effective_date", date)
            .put(
                "details",
                JSONObject().put("from_emis", me.text("school_emis_code")).put("to_emis", other.text("school_emis_code")).put("from_markaz", me.text("markaz_name"))
                    .put("to_markaz", other.text("markaz_name")).put("to_school", other.text("school_name"))
                    .put("swapped_with_personal_no", otherPno).put("swapped_with_name", other.text("name_of_teacher")),
            )
            .put("created_by", userName)
        try {
            val body = JSONObject().put("table", "staff_events").put("operation", "insertMany")
                .put("payload", JSONArray().put(ev(a, b, pnoA, pnoB, dateA)).put(ev(b, a, pnoB, pnoA, dateB)))
            AuthApi.postFunction("hr-gateway", body.toString(), token)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        return HrResult(true, "Mutual transfer completed: " + a.text("name_of_teacher").ifEmpty { pnoA } + " ↔ " + b.text("name_of_teacher").ifEmpty { pnoB } + ".")
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val DMY = Regex("^(\\d{1,2})-([A-Za-z]{3})-(\\d{4})$")
    private val YMD = Regex("^(\\d{4})-(\\d{2})-(\\d{2})")

    /** Date text as the web reads it (DD-Mon-YYYY or YYYY-MM-DD) as a day number, or null. */
    fun parseDate(textIn: String?): Calendar? {
        val s = (textIn ?: "").trim()
        if (s.isEmpty()) return null
        val dmy = DMY.find(s)
        if (dmy != null) {
            val mo = MONTHS.indexOf(dmy.groupValues[2].lowercase())
            if (mo < 0) return null
            return day(dmy.groupValues[3].toInt(), mo, dmy.groupValues[1].toInt())
        }
        val ymd = YMD.find(s)
        if (ymd != null) return day(ymd.groupValues[1].toInt(), ymd.groupValues[2].toInt() - 1, ymd.groupValues[3].toInt())
        return null
    }

    private fun day(y: Int, m: Int, d: Int): Calendar {
        val c = Calendar.getInstance(Locale.US)
        c.clear()
        c.set(y, m, d, 0, 0, 0)
        return c
    }

    /** Staff whose retirement date falls between now and one year from now, soonest first (web: Retiring within 1 Year). */
    fun retiringWithinYear(rows: List<HrStaff>): List<Pair<HrStaff, Calendar>> {
        val now = Calendar.getInstance(Locale.US)
        val limit = Calendar.getInstance(Locale.US)
        limit.add(Calendar.YEAR, 1)
        val out = ArrayList<Pair<HrStaff, Calendar>>()
        for (r in rows) {
            val d = parseDate(r.f("date_of_retirement")) ?: continue
            if (!d.before(now) && !d.after(limit)) out.add(Pair(r, d))
        }
        out.sortBy { it.second.timeInMillis }
        return out
    }

    /** The web's row order for every Staff view: Markaz (A to Z), then EMIS, then BPS highest first. */
    val ROW_ORDER: Comparator<HrStaff> = Comparator { a, b ->
        val c1 = a.f("markaz_name").lowercase().compareTo(b.f("markaz_name").lowercase())
        if (c1 != 0) return@Comparator c1
        val ea = a.f("school_emis_code").toIntOrNull() ?: 0
        val eb = b.f("school_emis_code").toIntOrNull() ?: 0
        if (ea != eb) return@Comparator ea.compareTo(eb)
        val ba = a.f("bps").toIntOrNull() ?: 0
        val bb = b.f("bps").toIntOrNull() ?: 0
        bb.compareTo(ba)
    }
}
