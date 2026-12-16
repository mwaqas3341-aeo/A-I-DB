package com.mwaqas.aidb.shell.data

import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.util.TreeMap
import java.util.TreeSet
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Look of one cell. Colours are ARGB hex like "FF435E91". [date] shows a number as "dd mmm yyyy". */
data class XStyle(
    val font: String = "Roboto",
    val size: Int = 10,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val color: String = "FF1A1B1F",
    val fill: String? = null,
    val border: Boolean = false,
    val h: String? = null,
    val v: String? = null,
    val wrap: Boolean = false,
    val date: Boolean = false,
)

private fun xesc(s: String): String {
    val sb = StringBuilder(s.length + 8)
    for (ch in s) {
        if (ch == '&') sb.append("&amp;")
        else if (ch == '<') sb.append("&lt;")
        else if (ch == '>') sb.append("&gt;")
        else if (ch == '"') sb.append("&quot;")
        else if (ch < ' ' && ch != '\t' && ch != '\n' && ch != '\r') { /* drop control characters */ }
        else sb.append(ch)
    }
    return sb.toString()
}

/**
 * One styled worksheet written as a real .xlsx (zip of XML) with no extra library: column widths,
 * row heights, merged cells, fills, borders, fonts, date format, A4 page set-up and a print area.
 */
class XlsxSheet(private val sheetName: String) {

    private class XCell(val value: Any?, val style: XStyle)

    private val rows = TreeMap<Int, TreeMap<Int, XCell>>()
    private val merges = ArrayList<String>()
    private val widths = ArrayList<Double>()
    private val heights = HashMap<Int, Double>()
    var landscape: Boolean = false
    var printArea: String? = null

    companion object {
        fun colName(c: Int): String {
            var n = c
            val sb = StringBuilder()
            while (n > 0) {
                val rem = (n - 1) % 26
                sb.insert(0, 'A' + rem)
                n = (n - 1) / 26
            }
            return sb.toString()
        }
    }

    fun colWidths(list: List<Double>) {
        widths.clear()
        widths.addAll(list)
    }

    fun height(row: Int, h: Double) {
        heights[row] = h
    }

    /** [value]: a String (text), a Long/Int/Double (number or date serial) or null (empty styled cell). */
    fun set(row: Int, col: Int, value: Any?, style: XStyle) {
        var r = rows[row]
        if (r == null) {
            r = TreeMap<Int, XCell>()
            rows[row] = r
        }
        r[col] = XCell(value, style)
    }

    fun merge(r1: Int, c1: Int, r2: Int, c2: Int) {
        merges.add(colName(c1) + r1 + ":" + colName(c2) + r2)
    }

    fun toBytes(): ByteArray {
        // ---- style tables, filled while the sheet is written ----
        val fonts = ArrayList<String>()
        fonts.add("<font><sz val=\"10\"/><name val=\"Roboto\"/></font>")
        val fills = ArrayList<String>()
        fills.add("<fill><patternFill patternType=\"none\"/></fill>")
        fills.add("<fill><patternFill patternType=\"gray125\"/></fill>")
        val xfs = ArrayList<String>()
        xfs.add("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>")
        val fontIdx = HashMap<String, Int>()
        val fillIdx = HashMap<String, Int>()
        val xfIdx = HashMap<XStyle, Int>()

        fun styleId(s: XStyle): Int {
            val known = xfIdx[s]
            if (known != null) return known
            val fontXml = "<font>" + (if (s.bold) "<b/>" else "") + (if (s.italic) "<i/>" else "") +
                "<sz val=\"" + s.size + "\"/><color rgb=\"" + s.color + "\"/><name val=\"" + xesc(s.font) + "\"/></font>"
            val knownFont = fontIdx[fontXml]
            val fontId: Int
            if (knownFont != null) {
                fontId = knownFont
            } else {
                fonts.add(fontXml)
                fontId = fonts.size - 1
                fontIdx[fontXml] = fontId
            }
            var fillId = 0
            val fillArgb = s.fill
            if (fillArgb != null) {
                val f = fillIdx[fillArgb]
                if (f != null) {
                    fillId = f
                } else {
                    fills.add("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"" + fillArgb + "\"/><bgColor indexed=\"64\"/></patternFill></fill>")
                    fillId = fills.size - 1
                    fillIdx[fillArgb] = fillId
                }
            }
            val borderId = if (s.border) 1 else 0
            val hAlign = s.h
            val vAlign = s.v
            var align = ""
            if (hAlign != null || vAlign != null || s.wrap) {
                align = "<alignment" + (if (hAlign != null) " horizontal=\"" + hAlign + "\"" else "") +
                    (if (vAlign != null) " vertical=\"" + vAlign + "\"" else "") +
                    (if (s.wrap) " wrapText=\"1\"" else "") + "/>"
            }
            val numFmt = if (s.date) 164 else 0
            xfs.add(
                "<xf numFmtId=\"" + numFmt + "\" fontId=\"" + fontId + "\" fillId=\"" + fillId + "\" borderId=\"" + borderId +
                    "\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\">" + align + "</xf>",
            )
            val id = xfs.size - 1
            xfIdx[s] = id
            return id
        }

        // ---- the sheet itself ----
        val sheet = StringBuilder()
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sheet.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        sheet.append("<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>")
        sheet.append("<sheetViews><sheetView showGridLines=\"1\" workbookViewId=\"0\"/></sheetViews>")
        sheet.append("<sheetFormatPr defaultRowHeight=\"12.75\"/>")
        if (widths.isNotEmpty()) {
            sheet.append("<cols>")
            for (i in widths.indices) {
                sheet.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                    .append("\" width=\"").append(widths[i]).append("\" customWidth=\"1\"/>")
            }
            sheet.append("</cols>")
        }
        sheet.append("<sheetData>")
        val rowNums = TreeSet<Int>()
        rowNums.addAll(rows.keys)
        rowNums.addAll(heights.keys)
        for (rn in rowNums) {
            sheet.append("<row r=\"").append(rn).append("\"")
            val ht = heights[rn]
            if (ht != null) sheet.append(" ht=\"").append(ht).append("\" customHeight=\"1\"")
            sheet.append(">")
            val cs = rows[rn]
            if (cs != null) {
                for ((c, cell) in cs) {
                    val ref = colName(c) + rn
                    val sid = styleId(cell.style)
                    val v = cell.value
                    if (v == null) {
                        sheet.append("<c r=\"").append(ref).append("\" s=\"").append(sid).append("\"/>")
                    } else if (v is String) {
                        sheet.append("<c r=\"").append(ref).append("\" s=\"").append(sid).append("\" t=\"inlineStr\">")
                            .append("<is><t xml:space=\"preserve\">").append(xesc(if (v.length > 32000) v.substring(0, 32000) else v)).append("</t></is></c>")
                    } else {
                        sheet.append("<c r=\"").append(ref).append("\" s=\"").append(sid).append("\"><v>").append(v.toString()).append("</v></c>")
                    }
                }
            }
            sheet.append("</row>")
        }
        sheet.append("</sheetData>")
        if (merges.isNotEmpty()) {
            sheet.append("<mergeCells count=\"").append(merges.size).append("\">")
            for (m in merges) sheet.append("<mergeCell ref=\"").append(m).append("\"/>")
            sheet.append("</mergeCells>")
        }
        sheet.append("<printOptions horizontalCentered=\"1\"/>")
        sheet.append("<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>")
        sheet.append("<pageSetup paperSize=\"9\" orientation=\"").append(if (landscape) "landscape" else "portrait")
            .append("\" fitToWidth=\"1\" fitToHeight=\"0\"/>")
        sheet.append("</worksheet>")

        // ---- styles (built after the sheet so every used style is known) ----
        val styles = StringBuilder()
        styles.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        styles.append("<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        styles.append("<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"dd mmm yyyy\"/></numFmts>")
        styles.append("<fonts count=\"").append(fonts.size).append("\">")
        for (f in fonts) styles.append(f)
        styles.append("</fonts><fills count=\"").append(fills.size).append("\">")
        for (f in fills) styles.append(f)
        styles.append("</fills><borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>")
        styles.append("<border><left style=\"thin\"><color auto=\"1\"/></left><right style=\"thin\"><color auto=\"1\"/></right>")
        styles.append("<top style=\"thin\"><color auto=\"1\"/></top><bottom style=\"thin\"><color auto=\"1\"/></bottom><diagonal/></border></borders>")
        styles.append("<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>")
        styles.append("<cellXfs count=\"").append(xfs.size).append("\">")
        for (x in xfs) styles.append(x)
        styles.append("</cellXfs></styleSheet>")

        // ---- package ----
        val head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        val nsR = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val pa = printArea
        val safeName = xesc(sheetName)
        val definedNames = if (pa != null) "<definedNames><definedName name=\"_xlnm.Print_Area\" localSheetId=\"0\">'" + safeName + "'!" + pa + "</definedName></definedNames>" else ""

        val bos = ByteArrayOutputStream()
        val zip = ZipOutputStream(bos)
        val w = OutputStreamWriter(zip, Charsets.UTF_8)
        fun put(name: String, text: String) {
            zip.putNextEntry(ZipEntry(name))
            w.write(text)
            w.flush()
            zip.closeEntry()
        }
        put(
            "[Content_Types].xml",
            head + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/></Types>",
        )
        put(
            "_rels/.rels",
            head + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"" + nsR + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
        )
        put(
            "xl/workbook.xml",
            head + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + nsR + "\">" +
                "<sheets><sheet name=\"" + safeName + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets>" + definedNames + "</workbook>",
        )
        put(
            "xl/_rels/workbook.xml.rels",
            head + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"" + nsR + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"" + nsR + "/styles\" Target=\"styles.xml\"/></Relationships>",
        )
        put("xl/styles.xml", styles.toString())
        put("xl/worksheets/sheet1.xml", sheet.toString())
        zip.finish()
        zip.close()
        return bos.toByteArray()
    }
}
