package com.mwaqas.aidb.shell.data

/** One row of staff_events. [details] holds the event's detail fields as text (blank / zero / false already turned into ""). */
class HrEvent(
    val id: String, val personalNo: String, val employeeName: String, val eventType: String, val notificationNo: String,
    val effectiveDate: String, val createdBy: String, val createdAt: String, val details: Map<String, String>,
)

/** The employee's current record, used to show CNIC / designation and to keep the row inside the user's area. */
class HrEventStaff(
    val cnic: String, val designation: String, val emis: String, val district: String, val wing: String, val tehsil: String, val markaz: String,
)

class HrPlace(val district: String, val wing: String, val tehsil: String, val markaz: String)

/** A staff_awaiting_posting row with its embedded staff record. */
class HrApRow(
    val id: String, val personalNo: String, val status: String, val reason: String, val remarks: String, val entryDate: String,
    val previousSchoolName: String, val previousTehsil: String, val previousMarkaz: String, val previousDistrict: String, val previousWing: String,
    val name: String, val cnic: String, val designation: String, val bps: String,
    val previousEmis: String = "",
)

/** A staff_temporary_duty row with its embedded staff record. */
class HrTdRow(
    val id: String, val personalNo: String, val originalSchoolName: String, val temporarySchoolName: String, val startDate: String, val endDate: String,
    val orderNumber: String, val name: String, val cnic: String, val designation: String,
)

/** A generic HR table: display [headers], and one map per row holding every header plus the hidden filter keys. */
class HrTableData(val headers: List<String>, val rows: List<Map<String, String>>)

/**
 * The lists of the Staff Statement that are not plain staff statuses (Awaiting Posting, Temporary Duty and the history
 * lists). Direct port of the matching functions in js/api.js; checked against them in a test. No Android classes used.
 */
object HrSheets {
    private val REASONS = mapOf(
        "outsourced_school" to "Outsourced School", "school_closed" to "School Closed", "removed" to "Removed",
        "transfer_completed" to "Transfer Completed", "manual_revert" to "Reverted (Awaiting Posting Issues)", "manual" to "Manual",
    )

    private val DATE_RX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d+))?)?)?\\s*(Z|[+-]\\d{2}(?::?\\d{2})?)?$")

    private fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
        val y = if (m <= 2) y0 - 1 else y0
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era.toLong() * 146097 + doe - 719468
    }

    /** Milliseconds of an ISO date or date-time like JavaScript's `new Date(text)`; 0 when it cannot be read. */
    fun jsTime(text: String): Long {
        val m = DATE_RX.find(text.trim()) ?: return 0L
        val g = m.groupValues
        val days = daysFromCivil(g[1].toInt(), g[2].toInt(), g[3].toInt())
        var ms = days * 86400000L
        if (g[4].isNotEmpty()) ms += g[4].toLong() * 3600000L + g[5].toLong() * 60000L
        if (g[6].isNotEmpty()) ms += g[6].toLong() * 1000L
        if (g[7].isNotEmpty()) ms += (g[7] + "00").substring(0, 3).toLong()
        val tz = g[8]
        if (tz.isNotEmpty() && tz != "Z") {
            val sign = if (tz[0] == '-') -1 else 1
            val digits = tz.substring(1).replace(":", "")
            val hh = digits.substring(0, 2).toLong()
            val mm = if (digits.length >= 4) digits.substring(2, 4).toLong() else 0L
            ms -= sign * (hh * 3600000L + mm * 60000L)
        }
        return ms
    }

    private fun place(s: HrEventStaff?, p: HrPlace?): HrPlace = HrPlace(
        (p?.district ?: "").ifEmpty { s?.district ?: "" }, (p?.wing ?: "").ifEmpty { s?.wing ?: "" },
        (p?.tehsil ?: "").ifEmpty { s?.tehsil ?: "" }, (p?.markaz ?: "").ifEmpty { s?.markaz ?: "" },
    )

    private fun d(e: HrEvent, key: String): String = e.details[key] ?: ""

    /** Transfer History (transfer, mutual_transfer) and Promotions History (promotion). */
    fun transferOrPromotion(
        eventsIn: List<HrEvent>, staffByPno: Map<String, HrEventStaff>, promotion: Boolean, inScope: ((HrEventStaff) -> Boolean)?,
    ): HrTableData {
        val events = eventsIn.sortedByDescending { jsTime(e0(it)) }
        val rows = ArrayList<Map<String, String>>()
        for (e in events) {
            val known = staffByPno[e.personalNo]
            if (inScope != null && known != null && !inScope(known)) continue
            val s = known
            val m = LinkedHashMap<String, String>()
            m["Employee Personal No"] = e.personalNo
            m["Employee Name"] = e.employeeName
            m["Employee CNIC"] = s?.cnic ?: ""
            m["Event Type"] = when (e.eventType) {
                "mutual_transfer" -> "Mutual Transfer"
                "transfer" -> "Transfer"
                "promotion" -> "Promotion"
                else -> e.eventType
            }
            m["Notification No"] = e.notificationNo
            m["Effective Date"] = e.effectiveDate
            m["From EMIS"] = d(e, "from_emis")
            m["To EMIS"] = d(e, "to_emis")
            m["From Markaz"] = d(e, "from_markaz")
            m["To Markaz"] = d(e, "to_markaz")
            m["To School"] = d(e, "to_school")
            m["Swapped With"] = d(e, "swapped_with_name")
            m["Old Designation"] = d(e, "old_designation")
            m["New Designation"] = d(e, "new_designation")
            m["Old BPS"] = d(e, "old_bps")
            m["New BPS"] = d(e, "new_bps")
            m["Changes Made by"] = e.createdBy
            m["Time"] = e.createdAt
            m["PERSONAL NO."] = e.personalNo
            m["NAME OF TEACHER"] = e.employeeName
            m["_row"] = e.id
            m["District"] = s?.district ?: ""
            m["Wing"] = s?.wing ?: ""
            m["Tehsil"] = s?.tehsil ?: ""
            m["MARKAZ NAME"] = s?.markaz ?: ""
            rows.add(m)
        }
        val headers = if (promotion) {
            listOf(
                "Employee Personal No", "Employee Name", "Employee CNIC", "Notification No", "Effective Date",
                "Old Designation", "New Designation", "Old BPS", "New BPS", "Changes Made by", "Time",
            )
        } else {
            listOf(
                "Employee Personal No", "Employee Name", "Employee CNIC", "Event Type", "Notification No", "Effective Date",
                "From EMIS", "To EMIS", "From Markaz", "To Markaz", "To School", "Swapped With", "Changes Made by", "Time",
            )
        }
        return HrTableData(headers, rows)
    }

    // the web sorts transfer/promotion events by created_at, falling back to effective_date
    private fun e0(e: HrEvent): String = if (e.createdAt.isNotEmpty()) e.createdAt else e.effectiveDate

    /** Awaiting Posting Issues: every assignment made from Awaiting Posting and its reverts. */
    fun awaitingHistory(
        eventsIn: List<HrEvent>, staffByPno: Map<String, HrEventStaff>, schoolByEmis: Map<String, HrPlace>, inScope: ((HrEventStaff) -> Boolean)?,
    ): HrTableData {
        val events = eventsIn.sortedByDescending { jsTime(it.createdAt) }
        val revertedIds = events.filter { it.eventType == "awaiting_posting_reverted" }.map { d(it, "reverted_event_id") }.filter { it.isNotEmpty() }.toSet()
        val rows = ArrayList<Map<String, String>>()
        for (e in events) {
            val known = staffByPno[e.personalNo]
            if (inScope != null && known != null && !inScope(known)) continue
            val isAssigned = e.eventType == "awaiting_posting_assigned"
            val schoolEmis = if (isAssigned) d(e, "assigned_school_emis") else d(e, "previous_school_emis")
            val schoolName = if (isAssigned) d(e, "assigned_school_name") else d(e, "previous_school_name")
            val school = if (schoolEmis.isNotEmpty()) schoolByEmis[schoolEmis] else null
            val p = place(known, school)
            val alreadyReverted = isAssigned && e.id in revertedIds
            val m = LinkedHashMap<String, String>()
            m["Action Date & Time"] = e.createdAt
            m["Employee Name"] = e.employeeName
            m["Personal No"] = e.personalNo
            m["CNIC"] = known?.cnic ?: ""
            m["Designation"] = known?.designation ?: ""
            m["Previous Status"] = if (isAssigned) "Awaiting Posting" else "Assigned (now reverted)"
            m["Assigned School"] = schoolName
            m["EMIS Code"] = schoolEmis
            m["District"] = p.district
            m["Wing"] = p.wing
            m["Tehsil"] = p.tehsil
            m["Markaz"] = p.markaz
            m["MARKAZ NAME"] = p.markaz
            m["Assigned By"] = e.createdBy
            m["Assignment Source"] = if (isAssigned) "Awaiting Posting" else "Awaiting Posting Revert"
            m["Remarks"] = if (isAssigned) (if (alreadyReverted) "Reverted back to Awaiting Posting." else "")
            else "Reason: " + d(e, "reason").ifEmpty { "Manual Revert" }
            m["PERSONAL NO."] = e.personalNo
            m["NAME OF TEACHER"] = e.employeeName
            m["_row"] = e.id
            m["_canRevert"] = if (isAssigned && !alreadyReverted) "1" else ""
            rows.add(m)
        }
        val headers = listOf(
            "Action Date & Time", "Employee Name", "Personal No", "CNIC", "Designation", "Previous Status",
            "Assigned School", "EMIS Code", "District", "Wing", "Tehsil", "Markaz",
            "Assigned By", "Assignment Source", "Remarks",
        )
        return HrTableData(headers, rows)
    }

    /** Temporary Duty History: every created / completed / cancelled event. */
    fun tdHistory(eventsIn: List<HrEvent>, staffByPno: Map<String, HrEventStaff>, inScope: ((HrEventStaff) -> Boolean)?): HrTableData {
        val events = eventsIn.sortedByDescending { jsTime(it.createdAt) }
        val rows = ArrayList<Map<String, String>>()
        for (e in events) {
            val known = staffByPno[e.personalNo]
            if (inScope != null && known != null && !inScope(known)) continue
            val m = LinkedHashMap<String, String>()
            m["Action Date & Time"] = e.createdAt
            m["Employee Name"] = e.employeeName
            m["Personal No"] = e.personalNo
            m["CNIC"] = known?.cnic ?: ""
            m["Event"] = when (e.eventType) {
                "td_created" -> "Temporary Duty Created"
                "td_completed" -> "Temporary Duty Completed"
                else -> "Temporary Duty Cancelled"
            }
            m["Temporary School"] = d(e, "temporary_school_name")
            m["EMIS Code"] = d(e, "temporary_school_emis")
            m["Order Number"] = d(e, "order_number")
            m["Start Date"] = d(e, "start_date")
            m["Till Date"] = d(e, "end_date").ifEmpty { "—" }
            m["District"] = known?.district ?: ""
            m["Wing"] = known?.wing ?: ""
            m["Tehsil"] = known?.tehsil ?: ""
            m["Markaz"] = known?.markaz ?: ""
            m["MARKAZ NAME"] = known?.markaz ?: ""
            m["PERSONAL NO."] = e.personalNo
            m["NAME OF TEACHER"] = e.employeeName
            rows.add(m)
        }
        val headers = listOf(
            "Action Date & Time", "Employee Name", "Personal No", "CNIC", "Event",
            "Temporary School", "EMIS Code", "Order Number", "Start Date", "Till Date", "District", "Wing", "Tehsil", "Markaz",
        )
        return HrTableData(headers, rows)
    }

    /** Awaiting Posting list (rows arrive newest entry first, as the database returns them). */
    fun awaitingSheet(rowsIn: List<HrApRow>): HrTableData {
        val rows = ArrayList<Map<String, String>>()
        for (r in rowsIn) {
            val m = LinkedHashMap<String, String>()
            m["Employee Name"] = r.name
            m["Personal No"] = r.personalNo
            m["CNIC"] = r.cnic
            m["Designation"] = r.designation
            m["BPS"] = r.bps
            m["Status"] = if (r.status == "on_temporary_duty") "On Temporary Duty" else "Awaiting Posting"
            m["Previous EMIS"] = r.previousEmis
            m["Previous School"] = r.previousSchoolName
            m["Previous Tehsil"] = r.previousTehsil
            m["Previous Markaz"] = r.previousMarkaz
            m["Previous District"] = r.previousDistrict
            m["Entry Date"] = r.entryDate
            m["Reason"] = REASONS[r.reason] ?: r.reason
            m["Remarks"] = r.remarks
            m["PERSONAL NO."] = r.personalNo
            m["NAME OF TEACHER"] = r.name
            m["_row"] = r.id
            m["District"] = r.previousDistrict
            m["Wing"] = r.previousWing
            m["Tehsil"] = r.previousTehsil
            m["MARKAZ NAME"] = r.previousMarkaz
            m["SCHOOL EMIS CODE"] = r.previousEmis
            rows.add(m)
        }
        val headers = listOf(
            "Employee Name", "Personal No", "CNIC", "Designation", "BPS", "Status",
            "Previous EMIS", "Previous School", "Previous Tehsil", "Previous Markaz", "Previous District", "Entry Date", "Reason", "Remarks",
        )
        return HrTableData(headers, rows)
    }

    /** Temporary Duty list (active). */
    fun temporaryDutySheet(rowsIn: List<HrTdRow>): HrTableData {
        val rows = ArrayList<Map<String, String>>()
        for (r in rowsIn) {
            val m = LinkedHashMap<String, String>()
            m["Employee Name"] = r.name
            m["Personal No"] = r.personalNo
            m["CNIC"] = r.cnic
            m["Designation"] = r.designation
            m["Original School"] = r.originalSchoolName
            m["Temporary School"] = r.temporarySchoolName
            m["Start Date"] = r.startDate
            m["Till Date"] = r.endDate.ifEmpty { "—" }
            m["Order Number"] = r.orderNumber
            m["PERSONAL NO."] = r.personalNo
            m["NAME OF TEACHER"] = r.name
            m["_row"] = r.id
            rows.add(m)
        }
        val headers = listOf(
            "Employee Name", "Personal No", "CNIC", "Designation",
            "Original School", "Temporary School", "Start Date", "Till Date", "Order Number",
        )
        return HrTableData(headers, rows)
    }
}
