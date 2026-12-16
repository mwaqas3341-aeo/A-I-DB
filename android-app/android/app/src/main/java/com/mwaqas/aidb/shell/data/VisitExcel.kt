package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.UserProfile
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Everything the official-looking sheet needs. [actual] chooses the 8-column "Actual Visits" layout. */
class VisitExcelInput(
    val actual: Boolean,
    val year: Int,
    val month: Int,
    val startDate: String,
    val gender: String,
    val markaz: String,
    val district: String,
    val entries: List<VisitEntry>,
    val holidays: Map<String, HolDay>,
    val holSummary: List<HolSummary>,
    val privateReason: String,
)

/**
 * The Visit Planner Excel, laid out like the web portal's file (VisitPlannerExcel): three merged blue heading
 * lines, the column headings, one row per day (or per pair of schools for actual visits), shaded holiday rows,
 * a holiday list, the private-school reason and the AEO signature block.
 */
object VisitExcel {

    private const val BLUE = "FF435E91"
    private const val INK = "FF1A1B1F"
    private val DAYS = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

    private val body = XStyle()
    private val cellSt = body.copy(border = true, wrap = true, v = "top")
    private val dateSt = cellSt.copy(date = true)
    private val headSt = XStyle(font = "Montserrat", size = 11, bold = true, color = "FFFFFFFF", fill = BLUE, h = "center", wrap = true)
    private val headBorderSt = headSt.copy(border = true)

    private fun holFill(t: String): String = when (t) {
        "gazetted" -> "FFFBE3E1"
        "vacation_summer" -> "FFE0F0FB"
        "vacation_winter" -> "FFEAE6F7"
        else -> "FFFFF1D6"
    }

    private fun holInk(t: String): String = when (t) {
        "gazetted" -> "FF9B1C1C"
        "vacation_summer" -> "FF14577F"
        "vacation_winter" -> "FF4A3A8A"
        else -> "FF7A5200"
    }

    private fun holType(t: String): String = when (t) {
        "gazetted" -> "Gazetted"
        "vacation_summer" -> "Summer vacation"
        "vacation_winter" -> "Winter vacation"
        else -> "Local"
    }

    private fun holLabel(type: String, text: String): String =
        if (type.startsWith("vacation_")) holType(type).uppercase(Locale.US) + " — " + text
        else holType(type).uppercase(Locale.US) + " HOLIDAY — " + text

    // ---- dates ---------------------------------------------------------------------------------

    private fun utcCal(iso: String): Calendar {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        c.clear()
        c.set(iso.substring(0, 4).toInt(), iso.substring(5, 7).toInt() - 1, iso.substring(8, 10).toInt())
        return c
    }

    /** Excel stores a date as the number of days since 30 Dec 1899. */
    private fun serial(iso: String): Long = utcCal(iso).timeInMillis / 86400000L + 25569L

    private fun dayName(iso: String): String = DAYS[utcCal(iso).get(Calendar.DAY_OF_WEEK) - 1]

    private fun titleCase(s: String): String {
        val sb = StringBuilder()
        var start = true
        for (ch in s.lowercase(Locale.US)) {
            if (start && ch.isLetterOrDigit()) sb.append(ch.uppercaseChar()) else sb.append(ch)
            start = !(ch.isLetterOrDigit() || ch == '_')
        }
        return sb.toString()
    }

    // ---- header details (same rules as the web's makeHeader) --------------------------------------

    private fun markazShort(name: String): String =
        name.replace(Regex("\\s*-?\\s*(MALE|FEMALE)\\s*$", RegexOption.IGNORE_CASE), "").trim()

    class Header(val gender: String, val markaz: String, val district: String)

    fun header(entries: List<VisitEntry>, actual: Boolean, typedLabel: String, u: UserProfile, jurDistrict: String): Header {
        // planned plans count each school once; actual visits count every visit (as on the web)
        val names = ArrayList<String>()
        val seen = HashSet<String>()
        for (e in entries) {
            if (e.type != "school" || e.markaz.isBlank()) continue
            if (!actual && !seen.add(e.emis)) continue
            names.add(e.markaz)
        }
        val counts = LinkedHashMap<String, Int>()
        for (n in names) counts[n] = (counts[n] ?: 0) + 1
        val top = counts.keys.sortedByDescending { counts[it] ?: 0 }
        val markaz = if (typedLabel.isNotBlank()) typedLabel
        else if (top.isEmpty()) "—"
        else top.map { markazShort(it) }.distinct().take(3).joinToString(" / ")
        val femRe = Regex("FEMALE", RegexOption.IGNORE_CASE)
        val maleRe = Regex("\\bMALE\\b", RegexOption.IGNORE_CASE)
        val fem = names.count { femRe.containsMatchIn(it) }
        val mal = names.count { maleRe.containsMatchIn(it) && !femRe.containsMatchIn(it) }
        val wing = u.wing ?: ""
        val gender = if (fem > mal) "F" else if (mal > fem) "M" else if (wing.startsWith("W", ignoreCase = true)) "F" else "M"
        val district = if (jurDistrict.isNotBlank()) jurDistrict else if (!u.district.isNullOrBlank()) (u.district ?: "LAYYAH") else "LAYYAH"
        return Header(gender, markaz, district)
    }

    fun fileName(i: VisitExcelInput): String {
        val mk = i.markaz.replace(Regex("[^A-Za-z0-9]+"), "")
        val mon = VisitApi.MONTHS[i.month - 1].uppercase(Locale.US)
        return (if (i.actual) "ACTUAL_VISITS_MARKAZ_" else "VISIT_PLAN_MARKAZ_") + mk + "_-_" + mon + "_" + i.year + ".xlsx"
    }

    // ---- rows ----------------------------------------------------------------------------------

    private class Slot(val office: Boolean, val emis: String, val name: String)
    private class Item(val emis: String, val name: String, val cat: String)

    private abstract class XRow(val date: String)
    private class HolRow(date: String, val type: String, val text: String) : XRow(date)
    private class SpecialRow(date: String, val text: String) : XRow(date)
    private class PairRow(date: String, val a: Item, val b: Item?, val idx: Int, val span: Int) : XRow(date)
    private class SlotRow(date: String, val s1: Slot?, val s2: Slot?) : XRow(date)

    private fun isSpecial(e: VisitEntry?): Boolean = e != null && (e.type == "leave" || e.type == "other_duty")

    private fun slotOf(e: VisitEntry?): Slot? =
        if (e == null) null else if (e.type == "office") Slot(true, "", "") else Slot(false, e.emis, e.school)

    private fun plannedRows(i: VisitExcelInput): List<XRow> {
        val byDate = LinkedHashMap<String, HashMap<Int, VisitEntry>>()
        for (e in i.entries) {
            var m = byDate[e.date]
            if (m == null) {
                m = HashMap<Int, VisitEntry>()
                byDate[e.date] = m
            }
            m[e.slot] = e
        }
        val out = ArrayList<XRow>()
        for ((date, sl) in byDate) {
            if (i.holidays.containsKey(date)) continue
            val e1 = sl[1]
            val e2 = sl[2]
            if (e1 == null && e2 == null) continue
            if (e1 != null && isSpecial(e1)) {
                val t = if (e1.type == "leave") "ON LEAVE" else "OTHER DUTY" + (if (e1.comment.isNotEmpty()) ": " + e1.comment else "")
                out.add(SpecialRow(date, t))
            } else {
                out.add(SlotRow(date, slotOf(e1), slotOf(e2)))
            }
        }
        addHolidayRows(out, i)
        return out.sortedBy { it.date }
    }

    private fun addHolidayRows(out: MutableList<XRow>, i: VisitExcelInput) {
        for ((date, h) in i.holidays) {
            if (h.vac && !h.first) continue
            out.add(HolRow(date, h.type, VisitApi.holText(h)))
        }
    }

    private fun itemOf(e: VisitEntry): Item {
        if (e.type == "other_duty") {
            return Item(e.emis, if (e.school.isNotEmpty()) e.school else "Other Duty", "Other Duty" + (if (e.comment.isNotEmpty()) " — " + e.comment else ""))
        }
        val parts = listOf(VisitApi.kindLabel(e.schoolType), VisitApi.visitTypeLabel(e.visitType), e.comment).filter { it.isNotEmpty() }
        return Item(e.emis, e.school, parts.joinToString(" — "))
    }

    private fun block(items: List<Item>, from: Int): Item? {
        if (items.isEmpty()) return null
        val emis = StringBuilder()
        val name = StringBuilder()
        val cat = StringBuilder()
        for (k in items.indices) {
            val x = items[k]
            val n = from + k
            if (k > 0) {
                emis.append("\n")
                name.append("\n")
                cat.append("\n")
            }
            emis.append(n).append(") ").append(if (x.emis.isEmpty()) "—" else x.emis)
            name.append(n).append(") ").append(if (x.name.isEmpty()) "—" else x.name)
            cat.append(n).append(") ").append(if (x.cat.isEmpty()) "—" else x.cat)
        }
        return Item(emis.toString(), name.toString(), cat.toString())
    }

    private fun actualRows(i: VisitExcelInput): List<XRow> {
        val by = LinkedHashMap<String, ArrayList<VisitEntry>>()
        for (e in i.entries) {
            var l = by[e.date]
            if (l == null) {
                l = ArrayList<VisitEntry>()
                by[e.date] = l
            }
            l.add(e)
        }
        val out = ArrayList<XRow>()
        for ((date, list) in by) {
            for (e in list) {
                if (e.type == "leave") out.add(SpecialRow(date, "ON LEAVE" + (if (e.comment.isNotEmpty()) " — " + e.comment else "")))
            }
            val items = list.filter { it.type != "leave" }.map { itemOf(it) }
            if (items.size <= 2) {
                if (items.isNotEmpty()) out.add(PairRow(date, items[0], if (items.size > 1) items[1] else null, 0, 1))
                continue
            }
            val rows = (items.size + 3) / 4
            val base = items.size / rows
            val extra = items.size % rows
            var at = 0
            for (r in 0 until rows) {
                val n = base + (if (r < extra) 1 else 0)
                val chunk = items.subList(at, at + n)
                at += n
                val half = (chunk.size + 1) / 2
                val first = block(chunk.subList(0, half), 1)
                val second = block(chunk.subList(half, chunk.size), half + 1)
                if (first != null) out.add(PairRow(date, first, second, r, rows))
            }
        }
        addHolidayRows(out, i)
        return out.sortedBy { it.date }
    }

    // ---- the sheet -----------------------------------------------------------------------------

    private fun lines(text: String, width: Int): Int {
        var n = 0
        for (part in text.split("\n")) {
            val k = (part.length + width - 1) / width
            n += if (k == 0) 1 else k
        }
        return n
    }

    fun build(i: VisitExcelInput): ByteArray {
        val mon = VisitApi.MONTHS[i.month - 1]
        val ws = XlsxSheet(if (i.actual) "Actual Visits " + mon.take(3) + " " + i.year else "Visit Plan " + mon.take(3) + " " + i.year)
        val lc = if (i.actual) 9 else 7
        val last = XlsxSheet.colName(lc)
        ws.colWidths(
            if (i.actual) listOf(2.57, 14.0, 10.0, 11.0, 28.0, 26.0, 11.0, 28.0, 26.0)
            else listOf(2.57, 23.86, 11.5, 11.5, 29.57, 19.43, 26.86),
        )
        ws.landscape = i.actual

        // three merged blue heading lines
        val wef = if (!i.actual && i.startDate.length >= 10)
            " (W.E.F. " + i.startDate.substring(8, 10) + " " + VisitApi.MONTHS[i.startDate.substring(5, 7).toInt() - 1].uppercase(Locale.US) + " " + i.startDate.substring(0, 4) + ")"
        else ""
        val monUp = mon.uppercase(Locale.US)
        val heads = listOf(
            "OFFICE OF THE ASSISTANT EDUCATION OFFICER (" + i.gender + ")",
            "MARKAZ " + i.markaz.uppercase(Locale.US) + ", DISTRICT " + i.district.uppercase(Locale.US),
            if (i.actual) "ACTUAL SCHOOL VISITS FOR $monUp ${i.year}" else "TENTATIVE SCHOOL VISIT PLAN FOR $monUp ${i.year}$wef",
        )
        for (k in heads.indices) {
            val r = k + 1
            ws.merge(r, 2, r, lc)
            for (c in 2..lc) ws.set(r, c, null, headSt)
            ws.set(r, 2, heads[k], headSt)
            ws.height(r, 15.75)
        }

        // column headings
        val cols = if (i.actual)
            listOf("Visit Date", "Day", "Emis Code", "Name of School", "Visit Details", "Emis Code", "Name of School", "Visit Details")
        else listOf("Visit Date", "Day", "Emis Code", "Morning Visit (School 1)", "Emis Code", "Mid-Day Visit (School 2)")
        for (k in cols.indices) ws.set(5, k + 2, cols[k], headBorderSt)
        ws.height(5, 31.5)

        var r = 6
        var pStart = 6
        val rows = if (i.actual) actualRows(i) else plannedRows(i)
        for (row in rows) {
            val date = row.date
            if (row is HolRow) {
                val ink = body.copy(bold = true, color = holInk(row.type), fill = holFill(row.type), border = true, wrap = true, v = "top")
                ws.set(r, 2, serial(date), ink.copy(date = true))
                ws.set(r, 3, dayName(date), ink)
                ws.merge(r, 4, r, lc)
                for (c in 4..lc) ws.set(r, c, null, ink)
                val label = holLabel(row.type, row.text)
                ws.set(r, 4, label, ink.copy(h = "center"))
                ws.height(r, if (label.length > 60) 25.5 else 12.75)
                r++
            } else if (row is SpecialRow) {
                ws.set(r, 2, serial(date), dateSt)
                ws.set(r, 3, dayName(date), cellSt)
                ws.merge(r, 4, r, lc)
                for (c in 4..lc) ws.set(r, c, null, cellSt)
                ws.set(r, 4, row.text, cellSt.copy(bold = true, h = "center"))
                ws.height(r, if (row.text.length > 70) 38.0 else if (row.text.length > 35) 25.5 else 12.75)
                r++
            } else if (row is PairRow) {
                val a = row.a
                val b = row.b
                val first = row.idx == 0
                ws.set(r, 2, if (first) serial(date) else null, dateSt)
                ws.set(r, 3, if (first) dayName(date) else null, cellSt)
                ws.set(r, 4, if (a.emis.isEmpty()) null else a.emis, cellSt)
                ws.set(r, 5, if (a.name.isEmpty()) null else a.name, cellSt)
                ws.set(r, 6, if (a.cat.isEmpty()) null else a.cat, cellSt)
                if (b != null) {
                    ws.set(r, 7, if (b.emis.isEmpty()) null else b.emis, cellSt)
                    ws.set(r, 8, if (b.name.isEmpty()) null else b.name, cellSt)
                    ws.set(r, 9, if (b.cat.isEmpty()) null else b.cat, cellSt)
                } else {
                    for (c in 7..9) ws.set(r, c, null, cellSt)
                    ws.merge(r, 6, r, 9)   // a single school: its visit details span the rest of the row
                }
                val n = maxOf(
                    lines(a.emis, 10), lines(a.name, 28), lines(a.cat, if (b != null) 26 else 95),
                    if (b != null) lines(b.emis, 10) else 1, if (b != null) lines(b.name, 28) else 1, if (b != null) lines(b.cat, 26) else 1,
                )
                ws.height(r, maxOf(12.75, 12.75 * n))
                if (row.idx == 0) pStart = r
                if (row.span > 1 && row.idx == row.span - 1) {
                    ws.merge(pStart, 2, r, 2)
                    ws.merge(pStart, 3, r, 3)
                }
                r++
            } else if (row is SlotRow) {
                val s1 = row.s1
                val s2 = row.s2
                ws.set(r, 2, serial(date), dateSt)
                ws.set(r, 3, dayName(date), cellSt)
                val e1 = if (s1 != null && !s1.office) s1.emis else ""
                val n1 = if (s1 == null) "" else if (s1.office) "Office Work" else s1.name
                val e2 = if (s2 != null && !s2.office) s2.emis else ""
                val n2 = if (s2 == null) "" else if (s2.office) "Office Work" else s2.name
                ws.set(r, 4, if (e1.isEmpty()) null else e1, cellSt)
                ws.set(r, 5, if (n1.isEmpty()) null else n1, cellSt)
                ws.set(r, 6, if (e2.isEmpty()) null else e2, cellSt)
                ws.set(r, 7, if (n2.isEmpty()) null else n2, cellSt)
                ws.height(r, if (n1.length > 30 || n2.length > 30) 25.5 else 12.75)
                r++
            }
        }

        // holiday list under the table
        if (i.holSummary.isNotEmpty()) {
            r++
            ws.merge(r, 2, r, lc)
            for (c in 2..lc) ws.set(r, c, null, headBorderSt.copy(wrap = false))
            ws.set(r, 2, "HOLIDAYS & VACATIONS — $monUp ${i.year}", headBorderSt.copy(wrap = false))
            r++
            val sub = body.copy(bold = true, border = true, h = "center", fill = "FFE6EBF5")
            val labels = listOf("Date", "Day", "Type", "Holiday / vacation")
            for (k in labels.indices) ws.set(r, k + 2, labels[k], sub)
            ws.merge(r, 5, r, lc)
            for (c in 6..lc) ws.set(r, c, null, body.copy(border = true))
            r++
            for (h in i.holSummary.sortedBy { it.date }) {
                val ink = body.copy(bold = true, color = holInk(h.type), fill = holFill(h.type), border = true, wrap = true, v = "top", h = "center")
                ws.set(r, 2, serial(h.date), ink.copy(date = true))
                ws.set(r, 3, dayName(h.date), ink)
                ws.set(r, 4, holType(h.type), ink)
                ws.merge(r, 5, r, lc)
                for (c in 5..lc) ws.set(r, c, null, body.copy(fill = holFill(h.type), border = true, wrap = true, v = "top", h = "left"))
                ws.set(r, 5, h.name, body.copy(fill = holFill(h.type), border = true, wrap = true, v = "top", h = "left"))
                ws.height(r, if (h.name.length > 40) 25.5 else 12.75)
                r++
            }
        }

        if (i.privateReason.isNotBlank()) {
            r++
            val text = "Reason for visiting private schools: " + i.privateReason
            ws.merge(r, 2, r, lc)
            ws.set(r, 2, text, body.copy(italic = true, wrap = true, v = "top"))
            ws.height(r, maxOf(12.75, 12.75 * ((text.length + 104) / 105)))
            r++
        }

        // signature block
        val sig = r + 7
        val sigSt = XStyle(bold = true, h = "center", wrap = true)
        ws.merge(sig, 5, sig, lc)
        ws.set(sig, 5, "ASSISTANT EDUCATION OFFICER (" + i.gender + ")", sigSt)
        ws.height(sig, 12.75)
        ws.merge(sig + 1, 5, sig + 1, lc)
        ws.set(sig + 1, 5, "Markaz " + i.markaz + ", District " + titleCase(i.district), sigSt)
        ws.height(sig + 1, 12.75)
        ws.printArea = "\$B\$1:\$" + last + "\$" + (sig + 1)
        return ws.toBytes()
    }
}
