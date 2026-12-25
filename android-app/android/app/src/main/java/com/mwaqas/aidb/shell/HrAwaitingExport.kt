package com.mwaqas.aidb.shell

import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mwaqas.aidb.shell.data.SchoolsExport

/** Column header (web's Excel) to row key. */
private val AP_COLS = listOf(
    "Employee Name" to "Employee Name", "Personal No." to "Personal No", "CNIC" to "CNIC",
    "Designation" to "Designation", "Grade" to "BPS", "Current Status" to "Status",
    "Previous EMIS" to "Previous EMIS", "Previous School" to "Previous School",
    "Previous Tehsil" to "Previous Tehsil", "Previous Markaz" to "Previous Markaz",
    "Previous District" to "Previous District", "Date Entered" to "Entry Date",
    "Reason" to "Reason", "Remarks" to "Remarks"
)

@Composable
fun ApExportButtons(rows: List<Map<String, String>>) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { apExcel(ctx, rows) }, enabled = rows.isNotEmpty()) { Text("↓ Excel") }
        Button(onClick = { apPrintList(ctx, rows) }, enabled = rows.isNotEmpty()) { Text("🖶 Print") }
    }
}

private fun apExcel(ctx: Context, rows: List<Map<String, String>>) {
    try {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        val name = "Posting_Awaiting_Staff_" + f.format(java.util.Date()) + ".xlsx"
        val bytes = SchoolsExport.buildSimple("Awaiting Posting", AP_COLS.map { it.first },
            rows.map { r -> AP_COLS.map { r[it.second] ?: "" } })
        SchoolsExport.saveToDownloads(ctx, name, SchoolsExport.XLSX_MIME, bytes)
        Toast.makeText(ctx, "$name saved to Downloads.", Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(ctx, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

private fun apPrintList(ctx: Context, rows: List<Map<String, String>>) {
    val html = StringBuilder("<html><head><meta charset=\"utf-8\"><style>@page{size:A4 landscape}body{font-family:Arial,sans-serif;padding:16px}table{width:100%;border-collapse:collapse;font-size:9px}th,td{border:1px solid #999;padding:4px;text-align:left}th{background:#f1f5f9}</style></head><body>")
    html.append("<h2>Posting Awaiting Staff — ").append(java.text.DateFormat.getDateInstance().format(java.util.Date())).append("</h2><table><thead><tr>")
    AP_COLS.forEach { html.append("<th>").append(it.first).append("</th>") }
    html.append("</tr></thead><tbody>")
    rows.forEach { r ->
        html.append("<tr>")
        AP_COLS.forEach { html.append("<td>").append(esc(r[it.second] ?: "")).append("</td>") }
        html.append("</tr>")
    }
    html.append("</tbody></table></body></html>")
    val web = WebView(ctx)
    web.webViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView, url: String) {
            val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
            pm.print("Posting Awaiting Staff", view.createPrintDocumentAdapter("Posting Awaiting Staff"),
                PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape()).build())
        }
    }
    web.loadDataWithBaseURL(null, html.toString(), "text/html", "utf-8", null)
}
