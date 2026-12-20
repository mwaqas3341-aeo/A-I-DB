package com.mwaqas.aidb.shell.data

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One row of sne_subject_sanctioned (a school's seats for one subject / designation and grade). */
class SneRaw(
    val emis: String, val schoolName: String, val markaz: String, val district: String, val wing: String, val tehsil: String,
    val category: String, val subjectCode: String, val subjectLabel: String, val grade: Int?,
    val sanctioned: Long, val abolished: Long, val effective: Long?, val filled: Long, val vacant: Long?,
)

class SneCount(var sanctioned: Long = 0, var abolished: Long = 0, var effective: Long = 0, var filled: Long = 0, var vacant: Long = 0) {
    fun add(o: SneCount) {
        sanctioned += o.sanctioned; abolished += o.abolished; effective += o.effective; filled += o.filled; vacant += o.vacant
    }
}

class SneColumn(val code: String, val label: String, val grade: Int)

class SneSchool(
    val emis: String, val schoolName: String, val markaz: String,
    val subjects: MutableMap<String, SneCount>, val grade16: SneCount, val grade15: SneCount, val grade14: SneCount,
) {
    var grandTotal: SneCount = SneCount()
    var level: String = ""
}

class SneCategory(val subjectColumns: List<SneColumn>, val rows: List<SneSchool>)

/** One worksheet of plain values: text, numbers, merged ranges and column widths (like SheetJS's aoa_to_sheet). */
class PlainSheet(val name: String, val rows: List<List<Any?>>, val merges: List<String>, val widths: List<Double>)

/**
 * Staff Statement's "Download SNE": a direct port of the web's getSneSummary pivot (js/api.js) and of _appendSneSheet
 * (js/hr_view.js). No Android classes are used, so it is tested against the web's own code.
 */
object SneReport {
    private const val G14_MERGED_KEY = "__G14_PST_ESE__"

    fun buildCategory(catRows: List<SneRaw>, isTeaching: Boolean, labelOrder: Comparator<String>): SneCategory {
        fun columnKeyFor(r: SneRaw): String = if (isTeaching && r.grade == 14) G14_MERGED_KEY else r.subjectCode

        val subjectMap = LinkedHashMap<String, SneColumn>()
        for (r in catRows) {
            val key = columnKeyFor(r)
            if (!subjectMap.containsKey(key)) {
                subjectMap[key] = if (key == G14_MERGED_KEY) SneColumn(G14_MERGED_KEY, "PST/ESE", 14)
                else SneColumn(r.subjectCode, if (r.subjectLabel.isNotEmpty()) r.subjectLabel else r.subjectCode, r.grade ?: 0)
            }
        }
        val subjectColumns = subjectMap.values.sortedWith { a, b ->
            val g = b.grade - a.grade
            if (g != 0) g else labelOrder.compare(a.label, b.label)
        }

        val bySchool = LinkedHashMap<String, SneSchool>()
        for (r in catRows) {
            val school = bySchool.getOrPut(r.emis) { SneSchool(r.emis, r.schoolName, r.markaz, LinkedHashMap(), SneCount(), SneCount(), SneCount()) }
            val s = r.sanctioned
            val ab = r.abolished
            val ef = r.effective ?: (s - ab)
            val f = r.filled
            val v = r.vacant ?: (ef - f)
            val colKey = columnKeyFor(r)
            val existing = school.subjects[colKey]
            if (existing != null) {
                existing.sanctioned += s; existing.abolished += ab; existing.effective += ef; existing.filled += f; existing.vacant += v
            } else {
                school.subjects[colKey] = SneCount(s, ab, ef, f, v)
            }
            val g = when (r.grade) {
                16 -> school.grade16
                15 -> school.grade15
                14 -> school.grade14
                else -> null
            }
            if (g != null) {
                g.sanctioned += s; g.abolished += ab; g.effective += ef; g.filled += f; g.vacant += v
            }
        }

        val rows = ArrayList<SneSchool>()
        for (row in bySchool.values) {
            val gt = SneCount()
            for (col in subjectColumns) {
                val v = row.subjects[col.code]
                if (v != null) gt.add(v)
            }
            row.grandTotal = gt
            rows.add(row)
        }
        return SneCategory(subjectColumns, rows)
    }

    /** The web's _appendSneSheet: title row, group row, sub-label row, one row per school, merges and column widths. */
    fun sheet(sheetName: String, data: SneCategory, titleText: String, includeGradeWiseBlocks: Boolean, order: Comparator<String>): PlainSheet {
        val subjectColumns = data.subjectColumns
        val sorted = data.rows.sortedWith { a, b ->
            val m = order.compare(a.markaz, b.markaz)
            if (m != 0) m else order.compare(a.emis, b.emis)
        }

        val fixedCols = 5
        val subjCount = subjectColumns.size
        val subLabels = listOf("Sanctioned", "Filled", "Vacant")
        val gradeBlockCols = if (includeGradeWiseBlocks) 12 else 0
        val totalCols = fixedCols + subjCount * 3 + 3 + gradeBlockCols

        val titleRow = ArrayList<Any?>()
        for (i in 0 until totalCols) titleRow.add("")
        titleRow[0] = titleText

        val groupRow = ArrayList<Any?>(listOf("", "", "", "", ""))
        for (col in subjectColumns) { groupRow.add(col.label); groupRow.add(""); groupRow.add("") }
        groupRow.add("Grand Total"); groupRow.add(""); groupRow.add("")
        if (includeGradeWiseBlocks) {
            for (label in subLabels) {
                groupRow.add("Grade Wise Total $label"); groupRow.add(""); groupRow.add(""); groupRow.add("")
            }
        }

        val subRow = ArrayList<Any?>(listOf("Sr No.", "Markaz Name", "EMIS Code", "Name of School", "School Level"))
        for (col in subjectColumns) subRow.addAll(subLabels)
        subRow.addAll(subLabels)
        if (includeGradeWiseBlocks) {
            for (i in 0 until 3) { subRow.add("16"); subRow.add("15"); subRow.add("14"); subRow.add("G.Total") }
        }

        val aoa = ArrayList<List<Any?>>()
        aoa.add(titleRow); aoa.add(groupRow); aoa.add(subRow)

        for ((i, r) in sorted.withIndex()) {
            val row = ArrayList<Any?>()
            row.add((i + 1).toLong()); row.add(r.markaz); row.add(r.emis); row.add(r.schoolName); row.add(r.level)
            for (col in subjectColumns) {
                val v = r.subjects[col.code] ?: SneCount()
                row.add(v.effective); row.add(v.filled); row.add(v.vacant)
            }
            val gt = r.grandTotal
            row.add(gt.effective); row.add(gt.filled); row.add(gt.vacant)
            if (includeGradeWiseBlocks) {
                val picks = listOf<(SneCount) -> Long>({ it.effective }, { it.filled }, { it.vacant })
                for (pick in picks) {
                    val a = pick(r.grade16)
                    val b = pick(r.grade15)
                    val c = pick(r.grade14)
                    row.add(a); row.add(b); row.add(c); row.add(a + b + c)
                }
            }
            aoa.add(row)
        }
        if (sorted.isEmpty()) aoa.add(listOf("No data for this scope. Enter seat data via HR → Teaching / Non-Teaching Sanctioned & Abolished Seats."))

        // merges as A1 ranges (rows and columns are 1-based here)
        val merges = ArrayList<String>()
        fun rng(r1: Int, c1: Int, r2: Int, c2: Int) = XlsxSheet.colName(c1 + 1) + (r1 + 1) + ":" + XlsxSheet.colName(c2 + 1) + (r2 + 1)
        merges.add(rng(0, 0, 0, totalCols - 1))
        for (c in 0 until fixedCols) merges.add(rng(1, c, 2, c))
        var col = fixedCols
        for (s in subjectColumns) { merges.add(rng(1, col, 1, col + 2)); col += 3 }
        merges.add(rng(1, col, 1, col + 2)); col += 3
        if (includeGradeWiseBlocks) {
            for (i in 0 until 3) { merges.add(rng(1, col, 1, col + 3)); col += 4 }
        }

        // SheetJS writes each width as the character count plus 0.83203125
        val pad = 0.83203125
        val widths = ArrayList<Double>(listOf(6.0 + pad, 22.0 + pad, 10.0 + pad, 30.0 + pad, 12.0 + pad))
        for (i in 0 until subjCount * 3 + 3) widths.add(9.0 + pad)
        for (i in 0 until gradeBlockCols) widths.add(7.0 + pad)
        return PlainSheet(sheetName, aoa, merges, widths)
    }
}

/** A plain multi-sheet .xlsx (text and numbers, merges, column widths) written with no extra library. */
object PlainXlsx {
    private fun esc(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when {
                ch == '&' -> sb.append("&amp;")
                ch == '<' -> sb.append("&lt;")
                ch == '>' -> sb.append("&gt;")
                ch == '"' -> sb.append("&quot;")
                ch < ' ' && ch != '\t' && ch != '\n' && ch != '\r' -> { }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun sheetXml(s: PlainSheet): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        if (s.widths.isNotEmpty()) {
            sb.append("<cols>")
            for ((i, w) in s.widths.withIndex()) sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"").append(w).append("\" customWidth=\"1\"/>")
            sb.append("</cols>")
        }
        sb.append("<sheetData>")
        for ((ri, row) in s.rows.withIndex()) {
            var any = false
            val cells = StringBuilder()
            for ((ci, v) in row.withIndex()) {
                val ref = XlsxSheet.colName(ci + 1) + (ri + 1)
                when (v) {
                    null -> { }
                    is String -> if (v.isNotEmpty()) {
                        any = true
                        cells.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(esc(v)).append("</t></is></c>")
                    }
                    is Number -> {
                        any = true
                        cells.append("<c r=\"").append(ref).append("\"><v>").append(v.toString()).append("</v></c>")
                    }
                    else -> { }
                }
            }
            if (any) sb.append("<row r=\"").append(ri + 1).append("\">").append(cells).append("</row>")
        }
        sb.append("</sheetData>")
        if (s.merges.isNotEmpty()) {
            sb.append("<mergeCells count=\"").append(s.merges.size).append("\">")
            for (m in s.merges) sb.append("<mergeCell ref=\"").append(m).append("\"/>")
            sb.append("</mergeCells>")
        }
        sb.append("</worksheet>")
        return sb.toString()
    }

    fun write(sheets: List<PlainSheet>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            fun put(name: String, text: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            val ct = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
            ct.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>")
            ct.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
            ct.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
            for (i in sheets.indices) ct.append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
            ct.append("</Types>")
            put("[Content_Types].xml", ct.toString())
            put("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")

            val wb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>")
            for ((i, s) in sheets.withIndex()) wb.append("<sheet name=\"").append(esc(s.name)).append("\" sheetId=\"").append(i + 1).append("\" r:id=\"rId").append(i + 1).append("\"/>")
            wb.append("</sheets></workbook>")
            put("xl/workbook.xml", wb.toString())

            val rels = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
            for (i in sheets.indices) rels.append("<Relationship Id=\"rId").append(i + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(i + 1).append(".xml\"/>")
            rels.append("<Relationship Id=\"rId").append(sheets.size + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
            rels.append("</Relationships>")
            put("xl/_rels/workbook.xml.rels", rels.toString())

            put(
                "xl/styles.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
                    "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
                    "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
                    "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
                    "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
                    "<cellXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/></cellXfs></styleSheet>",
            )
            for ((i, s) in sheets.withIndex()) put("xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(s))
        }
        return bos.toByteArray()
    }
}
