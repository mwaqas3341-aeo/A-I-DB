package com.mwaqas.aidb.shell.data

/** A sanctioned seat (a row of sne_subject_sanctioned). */
class HrSeat(
    val emis: String, val schoolName: String, val district: String, val wing: String, val tehsil: String, val markaz: String,
    val category: String, val designation: String, val grade: String, val subjectLabel: String,
    val sanctioned: Int, val abolished: Int, val filled: Int, val remarks: String,
)

/** An active Temporary Duty record. */
class HrTd(val personalNo: String, val originalEmis: String, val tempEmis: String, val tempName: String, val orderNumber: String)

/** The few staff fields the extras need. */
class HrStaffLite(val personalNo: String, val name: String, val designation: String, val bps: String, val subject: String, val emis: String)

/** Name and place of a school (public or private) touched by a Temporary Duty. */
class HrSchoolMeta(val schoolName: String, val markaz: String, val tehsil: String, val wing: String)

/** [vacantRows] and [remarksPatch] (personal no to remark) exactly as the web's getStaffStatementExtras returns them. */
class HrExtrasResult(val vacantRows: List<Map<String, String>>, val remarksPatch: Map<String, String>)

/**
 * Direct port of the web portal's `getStaffStatementExtras` (js/api.js): one vacant-seat row per vacant unit of every
 * sanctioned seat in scope, and the Temporary Duty remarks. Rows are keyed by the display headers of the Staff sheet.
 * No Android classes here, so it is tested against the web's own code.
 */
object HrExtras {
    private const val EMIS = "SCHOOL EMIS CODE"
    private const val SCHOOL = "SCHOOL NAME"
    private const val MARKAZ = "MARKAZ NAME"
    private const val DISTRICT = "District"
    private const val WING = "Wing"
    private const val TEHSIL = "Tehsil"
    private const val DESIGNATION = "DESIGNATION"
    private const val BPS = "BPS"
    private const val SUBJECT = "SUBJECT"
    const val REMARKS = "REMARKS"
    const val PERSONAL_NO = "PERSONAL NO."

    private fun norm(v: String?): String = (v ?: "").trim().lowercase()

    private val LEADING_INT = Regex("^\\s*[+-]?\\d+")

    /** JavaScript's parseInt(v, 10): the leading whole number, or null (NaN). */
    fun jsParseInt(v: String?): Long? {
        val m = LEADING_INT.find(v ?: "") ?: return null
        return m.value.trim().removePrefix("+").toLongOrNull()
    }

    private fun normBps(v: String?): String {
        val n = jsParseInt(v)
        return if (n == null) norm(v) else n.toString()
    }

    private fun seatKey(emis: String?, designation: String?, bps: String?, subject: String?): String =
        norm(emis) + "|" + norm(designation) + "|" + normBps(bps) + "|" + norm(subject)

    private fun seatMatchKey(s: HrSeat): String =
        seatKey(s.emis, s.designation, s.grade, if (norm(s.category) == "teaching") s.subjectLabel else "")

    private fun plainVacantRow(s: HrSeat, remarkOverride: String?): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        m[EMIS] = s.emis
        m[SCHOOL] = s.schoolName
        m[MARKAZ] = s.markaz
        m[DISTRICT] = s.district
        m[WING] = s.wing
        m[TEHSIL] = s.tehsil
        m[DESIGNATION] = "VACANT"
        m[BPS] = s.grade
        m[SUBJECT] = s.subjectLabel
        val own = if (!remarkOverride.isNullOrEmpty()) remarkOverride else s.remarks.trim()
        m[REMARKS] = if (own.isNotEmpty()) own else "Vacant Seat — No Staff Currently Posted"
        return m
    }

    private fun vacantUnits(s: HrSeat): Int = maxOf(0, (s.sanctioned - s.abolished) - s.filled)

    fun build(
        emisList: List<String>,
        seats: List<HrSeat>,
        tds: List<HrTd>,
        staffByPno: Map<String, HrStaffLite>,
        destStaff: List<HrStaffLite>,
        metaByEmis: Map<String, HrSchoolMeta>,
    ): HrExtrasResult {
        val emisSet = emisList.filter { it.isNotEmpty() }.toSet()
        if (emisSet.isEmpty()) return HrExtrasResult(emptyList(), emptyMap())

        // No Temporary Duty touching this scope: the plain vacant-seat list.
        if (tds.isEmpty()) {
            val rows = ArrayList<Map<String, String>>()
            for (s in seats) repeat(vacantUnits(s)) { rows.add(plainVacantRow(s, null)) }
            return HrExtrasResult(rows, emptyMap())
        }

        val remarks = LinkedHashMap<String, MutableList<String>>()
        fun addRemark(pno: String, text: String) { remarks.getOrPut(pno) { ArrayList() }.add(text) }

        val knownSeatKeys = HashSet<String>()
        for (s in seats) knownSeatKeys.add(seatMatchKey(s))
        fun resolveMatchKey(emis: String?, designation: String?, bps: String?, subject: String?): String {
            val withSubj = seatKey(emis, designation, bps, subject)
            if (withSubj in knownSeatKeys) return withSubj
            val blank = seatKey(emis, designation, bps, "")
            return if (blank in knownSeatKeys) blank else withSubj
        }

        val regularBySeat = HashMap<String, MutableList<HrStaffLite>>()
        for (st in destStaff) {
            val k1 = seatKey(st.emis, st.designation, st.bps, st.subject)
            val k2 = seatKey(st.emis, st.designation, st.bps, "")
            regularBySeat.getOrPut(k1) { ArrayList() }.add(st)
            if (k2 != k1) regularBySeat.getOrPut(k2) { ArrayList() }.add(st)
        }

        val vacantSeatTdRemarks = LinkedHashMap<String, MutableList<String>>()
        val empty = HrSchoolMeta("", "", "", "")

        for (t in tds) {
            val staffRow = staffByPno[t.personalNo] ?: continue
            val destMeta = metaByEmis[t.tempEmis] ?: empty
            val originMeta = metaByEmis[t.originalEmis] ?: empty
            val destSchoolName = if (t.tempName.isNotEmpty()) t.tempName else destMeta.schoolName

            if (t.originalEmis in emisSet) {
                addRemark(t.personalNo, "On Temporary Duty at " + t.tempEmis + " - " + destSchoolName + ", " + destMeta.markaz + ", " + destMeta.tehsil + ", " + destMeta.wing)
            }

            if (t.tempEmis in emisSet) {
                val key = resolveMatchKey(t.tempEmis, staffRow.designation, staffRow.bps, staffRow.subject)
                val regulars = (regularBySeat[key] ?: emptyList<HrStaffLite>()).filter { it.personalNo != t.personalNo }
                val originSchoolName = if (originMeta.schoolName.isNotEmpty()) originMeta.schoolName else t.originalEmis
                val bpsLabel = if (staffRow.bps.isNotEmpty()) "BPS-" + staffRow.bps.padStart(2, '0') else ""
                val parts = ArrayList<String>()
                parts.add("Temporary Duty: " + (if (staffRow.name.isNotEmpty()) staffRow.name else "Employee"))
                parts.add("Personal No: " + t.personalNo)
                if (staffRow.designation.isNotEmpty()) parts.add("Designation: " + staffRow.designation)
                if (bpsLabel.isNotEmpty()) parts.add(bpsLabel)
                parts.add("From EMIS: " + t.originalEmis + " (" + originSchoolName + ")")
                if (originMeta.markaz.isNotEmpty() || originMeta.tehsil.isNotEmpty()) {
                    parts.add(listOf(originMeta.markaz, originMeta.tehsil).filter { it.isNotEmpty() }.joinToString(", "))
                }
                if (t.orderNumber.isNotEmpty()) parts.add("Order No: " + t.orderNumber)
                val tdText = parts.filter { it.isNotEmpty() }.joinToString(" | ")

                if (regulars.isNotEmpty()) {
                    for (r in regulars) addRemark(r.personalNo, tdText)
                } else {
                    vacantSeatTdRemarks.getOrPut(key) { ArrayList() }.add(tdText)
                }
            }
        }

        val vacantRows = ArrayList<Map<String, String>>()
        for (s in seats) {
            val vacant = vacantUnits(s)
            val key = seatMatchKey(s)
            val tdTexts = ArrayList<String>(vacantSeatTdRemarks[key] ?: emptyList<String>())
            for (i in 0 until vacant) {
                val override = if (tdTexts.isNotEmpty()) tdTexts.removeAt(0) else null
                vacantRows.add(plainVacantRow(s, override))
            }
            if (tdTexts.isNotEmpty() && vacantRows.isNotEmpty()) {
                val last = LinkedHashMap(vacantRows[vacantRows.size - 1])
                val joined = (listOf(last[REMARKS] ?: "") + tdTexts).filter { it.isNotEmpty() }.joinToString(" | ")
                last[REMARKS] = joined
                vacantRows[vacantRows.size - 1] = last
            }
            vacantSeatTdRemarks.remove(key)
        }

        // Temporary Duty remarks that matched no sanctioned seat: shown as a clearly marked informational row.
        val touchedEmis = LinkedHashSet<String>()
        for (t in tds) {
            if (t.originalEmis.isNotEmpty()) touchedEmis.add(t.originalEmis)
            if (t.tempEmis.isNotEmpty()) touchedEmis.add(t.tempEmis)
        }
        for ((key, texts) in vacantSeatTdRemarks) {
            val emisNorm = key.split("|")[0]
            val original = touchedEmis.firstOrNull { norm(it) == emisNorm } ?: emisNorm
            val meta = metaByEmis[original] ?: empty
            val m = LinkedHashMap<String, String>()
            m[EMIS] = original
            m[SCHOOL] = meta.schoolName
            m[MARKAZ] = meta.markaz
            m[TEHSIL] = meta.tehsil
            m[WING] = meta.wing
            m[DESIGNATION] = "TEMPORARY DUTY (NO SANCTIONED SEAT RECORD FOUND)"
            m[REMARKS] = texts.joinToString(" | ") + " — please verify sanctioned seat data for this post."
            vacantRows.add(m)
        }

        val patch = LinkedHashMap<String, String>()
        for ((pno, texts) in remarks) patch[pno] = texts.joinToString("; ")
        return HrExtrasResult(vacantRows, patch)
    }
}

/** Row order and CSV output exactly as the web's Staff views and `_hrDownloadCsv` do. */
object HrExport {
    /** Markaz A to Z, then EMIS ascending, then BPS highest first (web: _hrRowSortComparator). */
    val ROW_ORDER: Comparator<Map<String, String>> = Comparator { a, b ->
        val c1 = (a["MARKAZ NAME"] ?: "").lowercase().compareTo((b["MARKAZ NAME"] ?: "").lowercase())
        if (c1 != 0) return@Comparator c1
        val ea = HrExtras.jsParseInt(a["SCHOOL EMIS CODE"]) ?: 0L
        val eb = HrExtras.jsParseInt(b["SCHOOL EMIS CODE"]) ?: 0L
        if (ea != eb) return@Comparator ea.compareTo(eb)
        val ba = HrExtras.jsParseInt(a["BPS"]) ?: 0L
        val bb = HrExtras.jsParseInt(b["BPS"]) ?: 0L
        bb.compareTo(ba)
    }

    private fun esc(v: String): String =
        if (v.contains(',') || v.contains('"') || v.contains('\n')) "\"" + v.replace("\"", "\"\"") + "\"" else v

    /** Header line plus one line per row, joined with CRLF, no trailing newline. */
    fun csv(rows: List<Map<String, String>>, cols: List<String>): String {
        val lines = ArrayList<String>()
        lines.add(cols.joinToString(",") { esc(it) })
        for (r in rows) lines.add(cols.joinToString(",") { esc(r[it] ?: "") })
        return lines.joinToString("\r\n")
    }
}
