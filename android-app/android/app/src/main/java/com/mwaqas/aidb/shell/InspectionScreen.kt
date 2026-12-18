package com.mwaqas.aidb.shell

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.IaData
import com.mwaqas.aidb.shell.data.IaRow
import com.mwaqas.aidb.shell.data.InspectionApi
import com.mwaqas.aidb.shell.data.VisitApi

private val TEAL = Color(0xFF0D9488)
private val AMBER_BG = Color(0xFFFEF3C7)
private val AMBER_LINE = Color(0xFFF59E0B)
private val AMBER_INK = Color(0xFF92400E)

/**
 * Inspection Allowance — same page as the web portal: "Inspection Allowance Bill Preparation" with the tabs
 * My Bill / Performance Certificate / Prepare Budget / AEO Bills & Performance (the last two for admins and
 * Tehsil Representatives), and the My Bill tab with the same sections, labels and buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InspectionScreen(user: UserProfile, vm: InspectionViewModel, openWeb: (String?) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val exp by vm.export.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableStateOf("myBill") }
    LaunchedEffect(user.id) { vm.start(user) }
    val preselect by vm.perfPreselect.collectAsStateWithLifecycle()
    // after a bill is made the web portal opens the Performance Certificate tab with the same months
    LaunchedEffect(preselect) { if (preselect != null) tab = "performance" }

    val showTr = user.isAdmin || user.trScopes.isNotEmpty()
    val data = ui.data

    Column(Modifier.fillMaxSize()) {
        Text(
            "Inspection Allowance Bill Preparation",
            fontWeight = FontWeight.Bold, fontSize = 17.sp, color = TEAL,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = tab == "myBill", onClick = { tab = "myBill" }, label = { Text("My Bill") })
            FilterChip(selected = tab == "performance", onClick = { tab = "performance" }, label = { Text("Performance Certificate") })
            if (showTr) {
                FilterChip(selected = tab == "budgetprep", onClick = { tab = "budgetprep" }, label = { Text("Prepare Budget") })
                FilterChip(selected = tab == "aeobill", onClick = { tab = "aeobill" }, label = { Text("AEO Bills & Performance") })
            }
        }
        val expText = exp.error ?: exp.message
        if (expText != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    expText, fontSize = 13.sp,
                    color = if (exp.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                val sf = exp.saved
                val sfUri = sf?.uri
                if (sf != null && sfUri != null) TextButton(onClick = { openSavedIa(ctx, sfUri, sf.mime) }) { Text("Open") }
                TextButton(onClick = { vm.dismissExport() }) { Text("OK") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == "performance" && data != null) {
                PerformanceTab(data, vm, ctx.findActivity())
            } else if (tab == "aeobill" && data != null) {
                AeoBillsTab(user, data, vm, ctx.findActivity())
            } else if (tab == "budgetprep" && data != null) {
                BudgetPrepTab(user, data.rate, vm, ctx.findActivity(), openWeb)
            } else if (tab != "myBill") {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when (tab) {
                            "performance" -> "Performance Certificate"
                            "budgetprep" -> "Prepare Budget"
                            else -> "AEO Bills & Performance"
                        },
                        fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "This tab is not in the native app yet. It works on the web portal in the meantime.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { openWeb("inspection-allowance") }) { Text("Open on web") }
                }
            } else if (data != null) {
                MyBill(data, vm, busy, ctx.findActivity())
            } else if (ui.loading) {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.secondary)
            } else {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ui.error ?: "Nothing to show.", color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.refresh() }) { Text("Try again") }
                }
            }
        }
    }
}

@Composable
private fun MyBill(d: IaData, vm: InspectionViewModel, busy: Boolean, activity: Activity?) {
    val collSel by vm.collSel.collectAsStateWithLifecycle()
    val collCount by vm.collCount.collectAsStateWithLifecycle()
    val ind by vm.ind.collectAsStateWithLifecycle()
    val indCount by vm.indCount.collectAsStateWithLifecycle()

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ── Your Details (auto-filled) ──
        item {
            Panel {
                Text("Your Details (auto-filled)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Spacer(Modifier.height(8.dp))
                val pairs = d.profile
                var i = 0
                while (i < pairs.size) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Column(Modifier.weight(1f)) { Field(pairs[i].first, pairs[i].second) }
                        if (i + 1 < pairs.size) Column(Modifier.weight(1f)) { Field(pairs[i + 1].first, pairs[i + 1].second) }
                        else Spacer(Modifier.weight(1f))
                    }
                    i += 2
                }
                if (d.profileIncomplete) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.fillMaxWidth().background(AMBER_BG, RoundedCornerShape(8.dp)).padding(10.dp),
                    ) {
                        Text(
                            "Some required details (DDEO Code / BPS Scale) are missing from your profile. Ask an admin to complete them in User Management before generating a bill.",
                            fontSize = 12.sp, color = AMBER_INK,
                        )
                    }
                }
            }
        }
        // ── Prepare Your Bill ──
        item {
            Panel {
                Text("Prepare Your Bill", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                Text("Rate is " + InspectionApi.money(d.rate) + " per month.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                if (d.mode == "collective") Collective(d, vm, busy, activity, collSel, collCount)
                else Individual(d, vm, busy, activity, ind, indCount)
            }
        }
        // ── Bill History ──
        item {
            Panel {
                Text("Bill History", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Read-only — your last 18 months of Inspection Allowance records. This is for reference only; use the card above to prepare a bill.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                if (d.history.isEmpty()) {
                    Text("No records yet.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    HistoryRow("Month", "Deduction", "Due", "Downloaded", true)
                    for (r in d.history) {
                        HistoryRow(
                            r.title, InspectionApi.money(r.deduction), InspectionApi.money(r.due),
                            InspectionApi.downloadedLabel(r.downloadedAt), false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Collective(d: IaData, vm: InspectionViewModel, busy: Boolean, activity: Activity?, sel: List<IaRow>, count: Int) {
    if (d.prepared.isEmpty()) {
        Text(
            "Nothing prepared yet for " + d.tehsil + " / " + d.wing + " — ask your Tehsil Representative to prepare a month's budget.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text(
        d.prepared.size.toString() + " prepared month(s) available for " + d.tehsil + " / " + d.wing +
            ". Pick any — including already-downloaded ones — to (re)download below.",
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    val maxAvailable = minOf(4, d.prepared.size)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Number of Months", fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(end = 10.dp))
        Picker((1..maxAvailable).map { it.toString() }, (count - 1).coerceIn(0, maxAvailable - 1), Modifier.width(90.dp)) { vm.setCollCount(it + 1) }
    }
    val years = d.prepared.map { it.year }.distinct().sorted()
    for (i in sel.indices) {
        val e = sel[i]
        val monthsForYear = d.prepared.filter { it.year == e.year }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.width(96.dp)) {
                Label("Year")
                Picker(years.map { it.toString() }, years.indexOf(e.year).coerceAtLeast(0), Modifier.fillMaxWidth()) { vm.setCollYear(i, years[it]) }
            }
            Column(Modifier.weight(1f)) {
                Label("Month")
                Picker(monthsForYear.map { it.title.substringBefore(" ") }, monthsForYear.indexOfFirst { it.month == e.month }.coerceAtLeast(0), Modifier.fillMaxWidth()) {
                    vm.setCollMonth(i, monthsForYear[it].month)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Label("Deduction (set by TR)")
        OutlinedTextField(
            value = "PKR " + String.format(java.util.Locale.US, "%,.0f", e.deduction), onValueChange = {}, enabled = false,
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        if (e.downloadedAt.isNotEmpty()) {
            Text(
                "Already downloaded on " + InspectionApi.downloadedLabel(e.downloadedAt) + " — downloading again is fine.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
    val total = sel.fold(0.0) { acc, r -> acc + r.due }
    Spacer(Modifier.height(14.dp))
    NetTotalRow(total)
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = { if (activity != null) vm.downloadCollective(activity) },
        enabled = sel.isNotEmpty() && !d.profileIncomplete && !busy && activity != null,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (busy) "Generating…" else "Download Bill (PDF)") }
}

@Composable
private fun Individual(d: IaData, vm: InspectionViewModel, busy: Boolean, activity: Activity?, ind: List<IndEntry>, count: Int) {
    val yNow = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val years = listOf(yNow - 1, yNow, yNow + 1)
    val monthNames = VisitApi.MONTHS
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Number of Months", fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(end = 10.dp))
        Picker(listOf("1", "2", "3", "4"), (count - 1).coerceIn(0, 3), Modifier.width(90.dp)) { vm.setIndCount(it + 1) }
    }
    for (i in ind.indices) {
        val e = ind[i]
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.width(96.dp)) {
                Label("Year")
                Picker(years.map { it.toString() }, years.indexOf(e.year).coerceAtLeast(0), Modifier.fillMaxWidth()) { vm.setIndYear(i, years[it]) }
            }
            Column(Modifier.weight(1f)) {
                Label("Month")
                Picker(monthNames, (e.month - 1).coerceIn(0, 11), Modifier.fillMaxWidth()) { vm.setIndMonth(i, it + 1) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Label("Deduction by DDEO (if any)")
        OutlinedTextField(
            value = e.deduction, onValueChange = { vm.setIndDeduction(i, it) }, singleLine = true,
            placeholder = { Text("0 = full amount") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val total = ind.fold(0.0) { acc, e -> acc + maxOf(0.0, d.rate - (e.deduction.trim().toDoubleOrNull() ?: 0.0)) }
    Spacer(Modifier.height(14.dp))
    NetTotalRow(total)
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = { if (activity != null) vm.generateIndividual(activity) },
        enabled = !d.profileIncomplete && !busy && activity != null,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (busy) "Generating…" else "Generate & Download Bill") }
}

@Composable
private fun NetTotalRow(total: Double) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Net Total: ", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(InspectionApi.money(total), fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TEAL)
    }
}

@Composable
private fun Label(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 2.dp))
}

/** A dropdown that looks like the web's <select>: shows the chosen option and opens a list. */
@Composable
private fun Picker(options: List<String>, selectedIndex: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.fillMaxWidth().height(40.dp),
        ) {
            Text(if (selectedIndex in options.indices) options[selectedIndex] else "", fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("▾", fontSize = 12.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (k in options.indices) {
                DropdownMenuItem(text = { Text(options[k]) }, onClick = { open = false; onPick(k) })
            }
        }
    }
}

@Composable
private fun HistoryRow(a: String, b: String, c: String, e: String, header: Boolean) {
    val w = if (header) FontWeight.Bold else FontWeight.Normal
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(a, fontSize = 12.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.SemiBold, modifier = Modifier.weight(1.3f))
        Text(b, fontSize = 12.sp, fontWeight = w, modifier = Modifier.weight(1.1f))
        Text(c, fontSize = 12.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.Bold, color = if (header) MaterialTheme.colorScheme.onSurface else TEAL, modifier = Modifier.weight(1.1f))
        Text(e, fontSize = 12.sp, fontWeight = w, color = if (header) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Field(label: String, value: String) {
    Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun openSavedIa(ctx: Context, uri: String, mime: String) {
    try {
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(Uri.parse(uri), mime)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (e: Exception) {
        // no PDF viewer installed: the file is still in Downloads
    }
}
