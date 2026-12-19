package com.mwaqas.aidb.shell.data

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/** Rows read from the file, mapped to the database field names, plus the problems found in the header. */
class FundImportParsed(val rows: List<Map<String, String>>, val issues: List<String>)

/**
 * Reads the Excel / CSV file and maps its columns exactly like the web portal's bulk import (js/fund.js):
 * header names are matched ignoring case, brackets and punctuation; blank rows are skipped; blank cells stay blank.
 * No Android classes are used here, so it can be tested on a computer.
 */
object FundImportParser {
    private val NSB_FIELDS = listOf(
        "emiscode" to "emis_code", "financialyear" to "financial_year", "q1" to "q1", "q2" to "q2", "q3" to "q3", "q4" to "q4",
        "anyotherincome" to "other_income", "profitotherearnings" to "profit", "openingbalance" to "opening_balance",
    )
    private val FTF_FIELDS = listOf(
        "emiscode" to "emis_code", "financialyear" to "financial_year", "month" to "month", "income" to "income",
        "expense" to "expense", "openingbalance" to "opening_balance",
    )

    val NSB_PREVIEW_COLUMNS = listOf("emis_code", "financial_year", "q1", "q2", "q3", "q4", "other_income", "profit", "opening_balance")
    val FTF_PREVIEW_COLUMNS = listOf("emis_code", "financial_year", "month", "income", "expense", "opening_balance")

    private val PARENS = Regex("\\([^)]*\\)")
    private val NON_ALNUM = Regex("[^a-z0-9]")

    fun normHeader(h: String): String = h.replace(PARENS, "").lowercase().replace(NON_ALNUM, "")

    /** Reads the whole file (Excel .xlsx or .csv) into rows of text cells. */
    fun readTable(bytes: ByteArray): List<List<String>> {
        if (bytes.size >= 4 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() && bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()) {
            throw Exception("This is an old .xls file, which the app cannot read. Open it in Excel, save it as .xlsx (or .csv) and choose it again.")
        }
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) return XlsxReader.firstSheet(bytes)
        return parseCsv(String(bytes, Charsets.UTF_8))
    }

    fun parse(nsb: Boolean, table: List<List<String>>): FundImportParsed {
        val header = table.firstOrNull() ?: return FundImportParsed(emptyList(), emptyList())
        val data = table.drop(1).filter { r -> r.any { it.trim().isNotEmpty() } }
        if (data.isEmpty()) return FundImportParsed(emptyList(), emptyList())

        val lookup = HashMap<String, Int>()
        for ((i, h) in header.withIndex()) {
            val k = normHeader(h)
            if (k.isNotEmpty()) lookup[k] = i
        }
        val issues = ArrayList<String>()
        if (!lookup.containsKey("emiscode")) issues.add("Missing \"EMIS Code\" column.")
        if (!lookup.containsKey("financialyear")) issues.add("Missing \"Financial Year\" column.")
        if (!nsb && !lookup.containsKey("month")) issues.add("Missing \"Month\" column.")

        val fields = if (nsb) NSB_FIELDS else FTF_FIELDS
        val rows = ArrayList<Map<String, String>>()
        for (r in data) {
            val row = LinkedHashMap<String, String>()
            for ((key, field) in fields) {
                val idx = lookup[key]
                row[field] = if (idx != null && idx < r.size) r[idx].trim() else ""
            }
            rows.add(row)
        }
        return FundImportParsed(rows, issues)
    }

    fun parseCsv(textIn: String): List<List<String>> {
        val text = if (textIn.startsWith("\uFEFF")) textIn.substring(1) else textIn
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else inQuotes = false
                } else cell.append(ch)
            } else when (ch) {
                '"' -> inQuotes = true
                ',' -> { row.add(cell.toString()); cell.setLength(0) }
                '\r' -> { }
                '\n' -> { row.add(cell.toString()); cell.setLength(0); out.add(row); row = ArrayList() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); out.add(row) }
        return out
    }
}

/** Minimal .xlsx reader (first worksheet only): numbers become plain text, shared and inline strings are resolved. */
object XlsxReader {
    fun firstSheet(bytes: ByteArray): List<List<String>> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                val n = e.name
                if (!e.isDirectory && (n == "xl/workbook.xml" || n == "xl/_rels/workbook.xml.rels" || n == "xl/sharedStrings.xml" || n.startsWith("xl/worksheets/"))) {
                    files[n] = zin.readBytes()
                }
                e = zin.nextEntry
            }
        }

        var sheetPath: String? = null
        val wb = files["xl/workbook.xml"]
        val rels = files["xl/_rels/workbook.xml.rels"]
        if (wb != null && rels != null) {
            val wbh = WorkbookHandler()
            parseXml(wb, wbh)
            val rh = RelsHandler()
            parseXml(rels, rh)
            val target = wbh.firstRid?.let { rh.targets[it] }
            if (target != null) sheetPath = if (target.startsWith("/")) target.substring(1) else "xl/$target"
        }
        if (sheetPath == null || !files.containsKey(sheetPath)) {
            sheetPath = files.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.sorted().firstOrNull()
        }
        val sheet = files[sheetPath ?: ""] ?: throw Exception("No worksheet found in the file.")

        val shared = ArrayList<String>()
        val ss = files["xl/sharedStrings.xml"]
        if (ss != null) {
            val sh = SharedStringsHandler(shared)
            parseXml(ss, sh)
        }
        val handler = SheetHandler(shared)
        parseXml(sheet, handler)
        return handler.rows
    }

    private fun parseXml(bytes: ByteArray, h: DefaultHandler) {
        val f = SAXParserFactory.newInstance()
        f.isNamespaceAware = false
        f.newSAXParser().parse(ByteArrayInputStream(bytes), h)
    }

    private class WorkbookHandler : DefaultHandler() {
        var firstRid: String? = null
        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            if (qName == "sheet" && firstRid == null) firstRid = attributes?.getValue("r:id")
        }
    }

    private class RelsHandler : DefaultHandler() {
        val targets = HashMap<String, String>()
        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            if (qName == "Relationship") {
                val id = attributes?.getValue("Id")
                val t = attributes?.getValue("Target")
                if (id != null && t != null) targets[id] = t
            }
        }
    }

    private class SharedStringsHandler(private val out: ArrayList<String>) : DefaultHandler() {
        private val cur = StringBuilder()
        private var inT = false
        private var inPhonetic = false
        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            when (qName) {
                "si" -> cur.setLength(0)
                "t" -> inT = true
                "rPh" -> inPhonetic = true
            }
        }
        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (qName) {
                "t" -> inT = false
                "rPh" -> inPhonetic = false
                "si" -> out.add(cur.toString())
            }
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inT && !inPhonetic) cur.append(ch, start, length)
        }
    }

    private class SheetHandler(private val shared: List<String>) : DefaultHandler() {
        val rows = ArrayList<List<String>>()
        private var cur: ArrayList<String>? = null
        private val text = StringBuilder()
        private var type = ""
        private var col = 0
        private var inV = false
        private var inIs = false
        private var inT = false

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            when (qName) {
                "row" -> cur = ArrayList()
                "c" -> {
                    text.setLength(0)
                    type = attributes?.getValue("t") ?: ""
                    val ref = attributes?.getValue("r")
                    col = if (ref != null) colIndex(ref) else (cur?.size ?: 0)
                }
                "v" -> inV = true
                "is" -> inIs = true
                "t" -> if (inIs) inT = true
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (qName) {
                "v" -> inV = false
                "is" -> inIs = false
                "t" -> inT = false
                "c" -> {
                    val r = cur
                    if (r != null) {
                        while (r.size < col) r.add("")
                        val value = resolve()
                        if (r.size == col) r.add(value) else r[col] = value
                    }
                }
                "row" -> {
                    val r = cur
                    if (r != null) rows.add(r)
                    cur = null
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inV || inT) text.append(ch, start, length)
        }

        private fun resolve(): String {
            val raw = text.toString()
            return when (type) {
                "s" -> shared.getOrElse(raw.trim().toIntOrNull() ?: -1) { "" }
                "inlineStr", "str" -> raw
                "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                "e" -> ""
                else -> plainNumber(raw)
            }
        }

        private fun plainNumber(s: String): String {
            val t = s.trim()
            if (t.isEmpty()) return ""
            return try {
                val d = BigDecimal(t)
                if (d.signum() == 0) "0" else d.stripTrailingZeros().toPlainString()
            } catch (e: NumberFormatException) {
                t
            }
        }

        private fun colIndex(ref: String): Int {
            var n = 0
            for (ch in ref) {
                if (ch.isLetter()) n = n * 26 + (ch.uppercaseChar() - 'A' + 1) else break
            }
            return maxOf(0, n - 1)
        }
    }
}
