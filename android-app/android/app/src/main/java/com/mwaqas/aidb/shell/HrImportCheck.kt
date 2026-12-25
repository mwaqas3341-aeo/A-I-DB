package com.mwaqas.aidb.shell

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.mwaqas.aidb.shell.data.FundImportParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

typealias ImportLookup = suspend (List<String>, List<String>, List<String>) -> Triple<Set<String>, Set<String>, Set<String>>

/** Read-only check of a filled template with the web's matching rules. Saves nothing. */
@Composable
fun ImportCheckButton(lookup: ImportLookup) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            busy = true
            report = try {
                val table = withContext(Dispatchers.IO) {
                    val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    FundImportParser.readTable(bytes)
                }
                check(table, lookup)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                "Could not check that file: ${e.message}"
            }
            busy = false
        }
    }
    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) {
        Text(if (busy) "Checking…" else "Check Import File (no saving)", fontSize = 12.sp)
    }
    report?.let {
        AlertDialog(
            onDismissRequest = { report = null },
            confirmButton = { TextButton(onClick = { report = null }) { Text("Close") } },
            title = { Text("Import check") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(it) } }
        )
    }
}

private suspend fun check(table: List<List<String>>, lookup: ImportLookup): String {
    if (table.size < 2) return "That file has no data rows."
    val heads = table[0].map { FundImportParser.normHeader(it) }
    fun col(h: String) = heads.indexOf(FundImportParser.normHeader(h))
    val e = col("SCHOOL EMIS CODE")
    val n = col("NAME OF TEACHER")
    val p = col("PERSONAL NO.")
    val c = col("CNIC")
    if (e < 0 || n < 0 || (p < 0 && c < 0))
        return "Keep the template's headers: SCHOOL EMIS CODE, NAME OF TEACHER, and PERSONAL NO. or CNIC."

    class Line(val row: Int, val emis: String, val name: String, val pno: String, val cnic: String)
    fun List<String>.at(i: Int) = getOrNull(i)?.trim() ?: ""
    fun String.digits() = filter { it in '0'..'9' }
    val lines = table.drop(1).mapIndexedNotNull { i, r ->
        if (r.all { it.isBlank() }) null
        else Line(i + 2, r.at(e).digits(), r.at(n), r.at(p).digits(), r.at(c).digits())
    }
    val (pnos, cnics, schools) = lookup(
        lines.map { it.pno }.filter { it.isNotEmpty() }.distinct(),
        lines.map { it.cnic }.filter { it.isNotEmpty() }.distinct(),
        lines.map { it.emis }.filter { it.isNotEmpty() }.distinct()
    )
    var added = 0
    var existing = 0
    val problems = ArrayList<String>()
    for (l in lines) {
        when {
            l.emis.isEmpty() || l.name.isEmpty() || (l.pno.isEmpty() && l.cnic.isEmpty()) ->
                problems.add("Row ${l.row}: missing EMIS, name, or Personal No./CNIC")
            l.emis !in schools -> problems.add("Row ${l.row}: EMIS ${l.emis} not found")
            l.pno in pnos || l.cnic in cnics -> existing++
            else -> added++
        }
    }
    return "Rows: ${lines.size}\nNew employees: $added\nExisting (only blank fields would be filled): $existing\n" +
        "Problems: ${problems.size}\n\n" + problems.take(30).joinToString("\n") +
        "\n\nNothing was saved. Dates and other fields are not checked yet."
}
