package com.mwaqas.aidb.shell.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.UserProfile
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A file saved to the phone's Downloads folder. [uri] is null on old Android versions (no Open button then). */
data class SavedFile(val name: String, val uri: String?, val mime: String)

class ExportResult(val bytes: ByteArray, val rowCount: Int)

/**
 * Excel (.xlsx) export of a school list, built without any extra library: an .xlsx file is a zip of
 * small XML files. Rows are fetched 1,000 at a time and written straight into the zip, so even a
 * very large list does not need much memory.
 */
object SchoolsExport {

    const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    private const val FETCH_PAGE = 1000
    private const val MAX_ROWS = 100000

    private const val NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

    private fun esc(s: String): String {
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

    private fun cell(sb: StringBuilder, value: String, style: Int) {
        val v = if (value.length > 32000) value.substring(0, 32000) else value
        sb.append("<c t=\"inlineStr\"")
        if (style != 0) sb.append(" s=\"").append(style).append("\"")
        sb.append("><is><t xml:space=\"preserve\">").append(esc(v)).append("</t></is></c>")
    }

    private fun putText(zip: ZipOutputStream, w: OutputStreamWriter, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        w.write(text)
        w.flush()
        zip.closeEntry()
    }

    private fun jsonText(o: org.json.JSONObject, key: String): String {
        if (!o.has(key) || o.isNull(key)) return ""
        val v = o.optString(key).trim()
        return if (v == "null" || v == "[]") "" else v
    }

    /** The fixed parts of every workbook we write (types, relations, sheet name, bold-header style). */
    internal fun writeStaticParts(zip: ZipOutputStream, w: OutputStreamWriter, sheetName: String) {
        putText(zip, w, "[Content_Types].xml",
            XML_HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
                "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
                "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
                "</Types>")
        putText(zip, w, "_rels/.rels",
            XML_HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"$NS_R/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
        putText(zip, w, "xl/workbook.xml",
            XML_HEAD + "<workbook xmlns=\"$NS\" xmlns:r=\"$NS_R\"><sheets><sheet name=\"$sheetName\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>")
        putText(zip, w, "xl/_rels/workbook.xml.rels",
            XML_HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"$NS_R/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"$NS_R/styles\" Target=\"styles.xml\"/></Relationships>")
        putText(zip, w, "xl/styles.xml",
            XML_HEAD + "<styleSheet xmlns=\"$NS\">" +
                "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
                "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
                "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
                "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
                "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
                "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs></styleSheet>")
    }

    /** Builds the workbook for the given list (same filters and search as the screen), all pages. */
    suspend fun buildXlsx(kind: SchoolKind, u: UserProfile, token: String, search: String): ExportResult {
        val extra = Scope.hasExtraScope(u)
        val filters = ArrayList<String>()
        filters.addAll(kind.groupFilters)
        val q = SchoolsApi.cleanSearch(search)
        var localFilter: ((Row) -> Boolean)? = null
        if (extra) {
            localFilter = Scope.schoolFilter(u, kind.scopeIdKey)
        } else {
            filters.addAll(DashboardApi.postingFilters(u, kind.hasWing))
            if (q.isNotEmpty()) {
                val pat = DashboardApi.enc("*$q*")
                filters.add("or=(school_name.ilike.$pat,${kind.idCol}.ilike.$pat,markaz_name.ilike.$pat)")
            }
        }
        val base = "${kind.table}?select=*&" + filters.joinToString("&") + "&order=school_name.asc,${kind.idCol}.asc"
        val qLower = q.lowercase()

        val bos = ByteArrayOutputStream()
        val zip = ZipOutputStream(bos)
        val w = OutputStreamWriter(zip, Charsets.UTF_8)

        writeStaticParts(zip, w, "Schools")

        zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        w.write(XML_HEAD + "<worksheet xmlns=\"$NS\"><sheetViews><sheetView workbookViewId=\"0\">" +
            "<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><sheetData>")

        var allKeys: List<String> = emptyList()
        var shown: List<String> = emptyList()
        var headerDone = false
        var from = 0
        var count = 0
        while (count < MAX_ROWS) {
            val r = AuthApi.get(base, token, mapOf("Range-Unit" to "items", "Range" to "$from-${from + FETCH_PAGE - 1}"))
            if (r.code !in 200..299) throw Exception("HTTP ${r.code}")
            val arr = JSONArray(r.body)
            val sb = StringBuilder()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (!headerDone) {
                    val keys = ArrayList<String>()
                    val it = o.keys()
                    while (it.hasNext()) keys.add(it.next())
                    allKeys = keys
                    shown = keys.filter { !SchoolsApi.hidden(it) }
                    sb.append("<row>")
                    for (k in shown) cell(sb, SchoolsApi.prettyLabel(k), 1)
                    sb.append("</row>")
                    headerDone = true
                }
                val lf = localFilter
                if (extra) {
                    val m = HashMap<String, String?>()
                    for (k in allKeys) m[k] = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
                    if (lf != null && !lf(m)) continue
                    if (qLower.isNotEmpty()) {
                        val hay = (jsonText(o, "school_name") + "\u0001" + jsonText(o, kind.idCol) + "\u0001" + jsonText(o, "markaz_name")).lowercase()
                        if (!hay.contains(qLower)) continue
                    }
                }
                sb.append("<row>")
                for (k in shown) cell(sb, jsonText(o, k), 0)
                sb.append("</row>")
                count++
            }
            w.write(sb.toString())
            if (arr.length() < FETCH_PAGE) break
            from += FETCH_PAGE
        }
        w.write("</sheetData></worksheet>")
        w.flush()
        zip.closeEntry()
        zip.finish()
        zip.close()
        return ExportResult(bos.toByteArray(), count)
    }

    /** A small table (header row + rows of text) as an .xlsx file. Used by the Visit Planner export. */
    fun buildSimple(sheetName: String, headers: List<String>, rows: List<List<String>>): ByteArray {
        val bos = ByteArrayOutputStream()
        val zip = ZipOutputStream(bos)
        val w = OutputStreamWriter(zip, Charsets.UTF_8)
        writeStaticParts(zip, w, sheetName)
        zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        val sb = StringBuilder()
        sb.append(XML_HEAD).append("<worksheet xmlns=\"$NS\"><sheetViews><sheetView workbookViewId=\"0\">")
        sb.append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><sheetData>")
        sb.append("<row>")
        for (h in headers) cell(sb, h, 1)
        sb.append("</row>")
        for (r in rows) {
            sb.append("<row>")
            for (v in r) cell(sb, v, 0)
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        w.write(sb.toString())
        w.flush()
        zip.closeEntry()
        zip.finish()
        zip.close()
        return bos.toByteArray()
    }

    /** Saves the bytes into the phone's Downloads folder. */
    fun saveToDownloads(ctx: Context, fileName: String, mime: String, data: ByteArray): SavedFile {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val values = ContentValues()
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            values.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Could not create the file")
            val os = resolver.openOutputStream(uri) ?: throw Exception("Could not write the file")
            try {
                os.write(data)
            } finally {
                os.close()
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return SavedFile(fileName, uri.toString(), mime)
        }
        // Android 9 and older: a plain file in the Downloads folder
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.exists() && !dir.mkdirs()) throw Exception("No Downloads folder")
        var f = File(dir, fileName)
        var n = 1
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        while (f.exists()) {
            f = File(dir, "$stem ($n)$ext")
            n++
        }
        val fos = FileOutputStream(f)
        try {
            fos.write(data)
        } finally {
            fos.close()
        }
        return SavedFile(f.name, null, mime)
    }
}
