package com.mwaqas.aidb.shell

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mwaqas.aidb.shell.data.AeoTarget
import com.mwaqas.aidb.shell.data.IaData
import com.mwaqas.aidb.shell.data.PerfEngine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

private val PTEAL = Color(0xFF0D9488)
private val GRAY_HEAD = Color(0xFFE2E8F0)
private val LINE = Color(0xFFCBD5E1)

data class PerfRow(
    val sr: Int, val ind: String, val tgt: String, val kind: String, val targetPct: Int, val fixedAch: String,
    val stored: String, val checked: Boolean, val credited: Boolean, val entitlement: Long, val rmk: String,
)

data class PerfDeduction(val billDeduction: Long, val required: Int, val current: Int, val mismatch: Boolean, val insufficient: Boolean, val unit: Long)

data class PerfMonth(val month: Int, val name: String, val status: String, val total: Long, val rows: List<PerfRow>, val deduction: PerfDeduction?)

data class PerfSnap(
    val noMonths: Boolean, val available: List<Int>, val atMax: Boolean, val maxMonths: Int, val locked: List<Int>,
    val selected: List<PerfMonth>, val grand: Long, val canDownload: Boolean,
) {
    companion object {
        fun parse(text: String): PerfSnap {
            val o = JSONObject(text)
            fun ints(a: JSONArray): List<Int> {
                val out = ArrayList<Int>()
                for (i in 0 until a.length()) out.add(a.getInt(i))
                return out
            }
            val months = ArrayList<PerfMonth>()
            val sel = o.getJSONArray("selected")
            for (i in 0 until sel.length()) {
                val m = sel.getJSONObject(i)
                val rows = ArrayList<PerfRow>()
                val ra = m.getJSONArray("rows")
                for (k in 0 until ra.length()) {
                    val r = ra.getJSONObject(k)
                    rows.add(
                        PerfRow(
                            r.getInt("sr"), r.getString("ind"), r.getString("tgt"), r.getString("kind"), r.optInt("targetPct", 0), r.optString("fixedAch", ""),
                            r.optString("stored", ""), r.optBoolean("checked", false), r.optBoolean("credited", false), r.optLong("entitlement", 0L), r.optString("rmk", ""),
                        ),
                    )
                }
                val dd = m.optJSONObject("deduction")
                val ded = if (dd == null) null else PerfDeduction(dd.optLong("billDeduction", 0L), dd.optInt("required", 0), dd.optInt("current", 0), dd.optBoolean("mismatch", false), dd.optBoolean("insufficient", false), dd.optLong("unit", 1000L))
                months.add(PerfMonth(m.getInt("month"), m.getString("name"), m.optString("status", ""), m.optLong("total", 0L), rows, ded))
            }
            return PerfSnap(
                o.optBoolean("noMonths", false), ints(o.getJSONArray("available")), o.optBoolean("atMax", false), o.optInt("maxMonths", 4),
                ints(o.getJSONArray("locked")), months, o.optLong("grand", 0L), o.optBoolean("canDownload", false),
            )
        }
    }
}

/** Bulk "Download All Performances" step info shown above the certificate form (same wording as the web banner). */
class PerfQueueInfo(val step: Int, val total: Int, val label: String, val onSkip: () -> Unit, val onCancel: () -> Unit, val onSaved: () -> Unit)

private fun pkr(n: Long): String = "PKR " + String.format(Locale.US, "%,d", n)

/**
 * Performance Certificate tab — same sections and labels as the web portal. The screen is native; every rule
 * and amount (deduction minimum, entitlements, totals) and the PDF itself come from the portal's own code (js/performance.js).
 */
@Composable
fun PerformanceTab(d: IaData, vm: InspectionViewModel, activity: Activity?, target: AeoTarget? = null, fixedPre: PerfPreselect? = null, queue: PerfQueueInfo? = null) {
    val scope = rememberCoroutineScope()
    val pre by vm.perfPreselect.collectAsStateWithLifecycle()
    val yNow = remember { Calendar.getInstance().get(Calendar.YEAR) }
    var year by rememberSaveable { mutableStateOf(fixedPre?.year ?: (if (target == null) vm.perfPreselect.value?.year else null) ?: yNow) }
    var snap by remember { mutableStateOf<PerfSnap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var building by remember { mutableStateOf(false) }
    var pickIdx by remember { mutableStateOf(0) }
    val mutex = remember { Mutex() }
    val engine = remember(activity) { if (activity != null) PerfEngine(activity) else null }

    DisposableEffect(engine) {
        engine?.start()
        onDispose { engine?.stop() }
    }

    LaunchedEffect(pre) {
        val p = pre
        if (p != null && target == null && fixedPre == null) year = p.year
    }

    LaunchedEffect(year, engine) {
        val e = engine
        if (e == null) {
            loading = false
            error = "Open this screen from the app to make a certificate."
            return@LaunchedEffect
        }
        loading = true
        error = null
        try {
            val preNow = fixedPre ?: (if (target == null) vm.perfPreselect.value else null)
            val preMonths: List<Int> = if (preNow != null && preNow.year == year) preNow.months else emptyList()
            val monthsJson = if (target != null) vm.perfMonthsJsonFor(target.id, target.tehsil, target.wing, year) else vm.perfMonthsJson(year)
            val js = "perfNative.init(" + JSONObject.quote(target?.profileJson ?: d.profileJson) + "," + d.rate + "," + year + "," +
                JSONObject.quote(monthsJson) + "," + JSONObject.quote(JSONArray(preMonths).toString()) + ")"
            mutex.withLock { snap = PerfSnap.parse(e.call(js)) }
            if (preNow != null && preNow.year == year && preMonths.isNotEmpty()) {
                note = if (preNow.otherLabel.isEmpty()) "Months from your bill are pre-selected below — fill in the KPIs and save."
                else "Months pre-selected for " + year + ". Your bill also included " + preNow.otherLabel + " — switch the Year above to prepare that certificate separately."
                if (fixedPre == null) vm.consumePreselect()
            }
        } catch (ex: Exception) {
            if (ex is kotlinx.coroutines.CancellationException) throw ex
            error = ex.message ?: "Could not load the certificate page."
        }
        loading = false
    }

    fun engineCall(js: String) {
        val e = engine ?: return
        scope.launch {
            mutex.withLock {
                try {
                    snap = PerfSnap.parse(e.call(js))
                } catch (ex: Exception) {
                    if (ex is kotlinx.coroutines.CancellationException) throw ex
                    error = ex.message
                }
            }
        }
    }

    fun download() {
        val e = engine ?: return
        if (building) return
        building = true
        scope.launch {
            try {
                val res = e.build()
                vm.saveCertificate(res.filename, res.bytes)
                if (queue != null) queue.onSaved()
            } catch (ex: Exception) {
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                vm.toast(null, "Error generating certificate: " + (ex.message ?: "try again"))
            } finally {
                building = false
            }
        }
    }

    val s = snap
    val years = remember(year) { (listOf(yNow - 2, yNow - 1, yNow, yNow + 1) + year).distinct().sorted() }

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Box(Modifier.fillMaxWidth().background(Color(0xFFF0FDFA), RoundedCornerShape(10.dp)).padding(12.dp)) {
                Text(
                    "AEO Monthly Performance Certificate — pick 1 to 4 prepared months. For each month choose the school status (Open/Closed) and fill in your indicator achievement — the rupee entitlement for each row, and the total, is calculated automatically from what you enter; you never type an amount directly.",
                    fontSize = 12.sp, color = Color(0xFF0F766E),
                )
            }
        }
        if (target != null) {
            item {
                Box(Modifier.fillMaxWidth().background(Color(0xFFFEF3C7), RoundedCornerShape(10.dp)).padding(12.dp)) {
                    Text(
                        "⚠ Preparing performance for: " + target.name.ifEmpty { "AEO" } + " (P.No " + target.personalNo.ifEmpty { "—" } + ") — NOT your own certificate.",
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF92400E),
                    )
                }
            }
        }
        if (queue != null) {
            item {
                Column(Modifier.fillMaxWidth().background(Color(0xFFEFF6FF), RoundedCornerShape(10.dp)).padding(12.dp)) {
                    Text(
                        "Bulk run: step " + queue.step + " of " + queue.total + " — " + queue.label + ". Fill in the KPIs above, then click Download to save this certificate and move to the next one.",
                        fontSize = 12.sp, color = Color(0xFF1E40AF),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedButton(onClick = { queue.onSkip() }) { Text("Skip") }
                        OutlinedButton(onClick = { queue.onCancel() }) { Text("Cancel bulk run") }
                    }
                }
            }
        }
        if (note != null) {
            item { Text(note ?: "", fontSize = 12.sp, color = Color(0xFF0F766E), modifier = Modifier.padding(horizontal = 4.dp)) }
        }
        item {
            PPanel {
                Text("Year", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PDrop(years.map { it.toString() }, years.indexOf(year).coerceAtLeast(0), Modifier.width(110.dp)) { year = years[it] }
                Spacer(Modifier.height(12.dp))
                Text("Months (choose 1–4 prepared months)", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.secondary)
                        Text("  Loading months…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (error != null) {
                    Text(error ?: "", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                } else if (s != null) {
                    if (s.noMonths) {
                        Text("No prepared months found for this year. Ask your Tehsil Representative to prepare a month first.", fontSize = 13.sp, color = Color(0xFF92400E))
                    } else if (s.locked.isNotEmpty()) {
                        Box(Modifier.fillMaxWidth().background(Color(0xFFF0FDFA), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF99F6E4), RoundedCornerShape(8.dp)).padding(8.dp)) {
                            Text("🔒 These months are required because your Inspection Allowance bill was generated for them.", fontSize = 12.sp, color = Color(0xFF0F766E))
                        }
                    } else if (s.atMax) {
                        Text("Maximum " + s.maxMonths + " months selected. Remove one below to add another.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (s.available.isEmpty()) {
                        Text("All prepared months for this year are selected.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val names = s.available.map { com.mwaqas.aidb.shell.data.VisitApi.MONTHS[it - 1] }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PDrop(names, pickIdx.coerceIn(0, names.size - 1), Modifier.width(150.dp)) { pickIdx = it }
                            Button(onClick = { engineCall("perfNative.addMonth(" + s.available[pickIdx.coerceIn(0, names.size - 1)] + ")"); pickIdx = 0 }) { Text("+ Add") }
                        }
                    }
                    if (s.selected.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (m in s.selected) {
                                val locked = s.locked.contains(m.month)
                                Row(
                                    Modifier.background(Color(0xFFF0FDFA), RoundedCornerShape(8.dp)).border(1.dp, PTEAL, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text((if (locked) "🔒 " else "") + m.name, fontSize = 13.sp, color = Color(0xFF0F766E))
                                    if (!locked) {
                                        Text("  ✕", fontSize = 13.sp, color = Color(0xFF0F766E), modifier = Modifier.clickable { engineCall("perfNative.removeMonth(" + m.month + ")") })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (s != null && !loading && error == null) {
            if (s.selected.isEmpty()) {
                item {
                    Text(
                        "Select at least 1 prepared month above to begin.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
            }
            for (m in s.selected) {
                item(key = "pm" + m.month) {
                    PPanel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            if (m.status.isNotEmpty()) StatusButtons(m.status) { engineCall("perfNative.setStatus(" + m.month + ",'" + it + "')") }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (m.status.isEmpty()) {
                            Column(
                                Modifier.fillMaxWidth().background(Color(0xFFF0FDFA), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF99F6E4), RoundedCornerShape(8.dp)).padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("⚠ REQUIRED — SELECT SCHOOL STATUS TO UNLOCK THIS MONTH", fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, color = Color(0xFF0F766E), textAlign = TextAlign.Center)
                                Spacer(Modifier.height(8.dp))
                                StatusButtons("") { engineCall("perfNative.setStatus(" + m.month + ",'" + it + "')") }
                                Text("⬅ Tap one", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = Color(0xFFF59E0B))
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "Indicator checklist is locked until you choose a School Status above.", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            val ded = m.deduction
                            if (ded != null && ded.billDeduction > 0L) {
                                if (ded.mismatch || ded.insufficient) {
                                    Box(Modifier.fillMaxWidth().background(Color(0xFFFEF2F2), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFFFECACA), RoundedCornerShape(8.dp)).padding(10.dp)) {
                                        Text(
                                            "⚠ This month has a Rs." + String.format(Locale.US, "%,d", ded.billDeduction) + " bill deduction on file that can't be fully represented by whole indicators (each indicator = Rs." +
                                                String.format(Locale.US, "%,d", ded.unit) + "). Resolve manually before downloading — currently only Rs." + String.format(Locale.US, "%,d", ded.required * ded.unit) + " is reflected.",
                                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB91C1C),
                                        )
                                    }
                                } else {
                                    Box(Modifier.fillMaxWidth().background(Color(0xFFF0FDFA), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF99F6E4), RoundedCornerShape(8.dp)).padding(10.dp)) {
                                        Text(
                                            "ℹ Bill deduction on file: Rs." + String.format(Locale.US, "%,d", ded.billDeduction) + " — " + ded.current + " of " + ded.required +
                                                " required Not-Achieved indicator(s) currently marked (any indicator except \"AEO Visits\" — your choice).",
                                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF0F766E),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                            PerfTable(m) { idx, value -> engineCall("perfNative.setAchieved(" + m.month + "," + idx + "," + JSONObject.quote(value) + ")") }
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Text("Month Total: ", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(pkr(m.total), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = PTEAL)
                            }
                        }
                    }
                }
            }
            item {
                PPanel {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Grand Total: ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(pkr(s.grand), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = PTEAL)
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { download() }, enabled = s.canDownload && !building, modifier = Modifier.fillMaxWidth()) {
                        Text(if (building) "Generating…" else if (queue != null) "Download & Next" else "Download Certificate (PDF)")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusButtons(current: String, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (opt in listOf("open" to "Open", "closed" to "Closed")) {
            val active = current == opt.first
            if (active) Button(onClick = { onPick(opt.first) }) { Text(opt.second) }
            else OutlinedButton(onClick = { onPick(opt.first) }) { Text(opt.second) }
        }
    }
}

@Composable
private fun PerfTable(m: PerfMonth, onAchieved: (Int, String) -> Unit) {
    val isOpen = m.status == "open"
    val widths = if (isOpen) listOf(36, 150, 150, 128, 100, 92, 72) else listOf(36, 150, 210, 128, 80)
    val heads = if (isOpen) listOf("Sr.", "Indicators", "Targets %age", "Target Achieved by AEO", "Entitlement", "Remarks", "Initials of DDO")
    else listOf("Sr.", "Indicators", "Targets", "Performance", "Remarks")
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            for (i in heads.indices) {
                Box(Modifier.width(widths[i].dp).fillMaxHeight().background(GRAY_HEAD).border(0.5.dp, LINE).padding(5.dp)) {
                    Text(heads[i], fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1E293B), textAlign = if (isOpen && i == 4) TextAlign.End else TextAlign.Start, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        for (r in m.rows) {
            Row(Modifier.height(IntrinsicSize.Min)) {
                TCell(widths[0]) { Text(r.sr.toString(), fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
                TCell(widths[1]) { Text(r.ind, fontSize = 11.sp) }
                TCell(widths[2]) { Text(r.tgt, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                TCell(widths[3]) { AchievedCell(m, r, onAchieved) }
                if (isOpen) {
                    TCell(widths[4]) {
                        Text(
                            pkr(if (r.credited) r.entitlement else 0L), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
                            color = if (r.credited) PTEAL else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    TCell(widths[5]) { Text(r.rmk, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    TCell(widths[6]) { }
                } else {
                    TCell(widths[4]) { }
                }
            }
        }
    }
}

@Composable
private fun TCell(w: Int, content: @Composable () -> Unit) {
    Box(Modifier.width(w.dp).fillMaxHeight().border(0.5.dp, LINE).padding(5.dp), contentAlignment = Alignment.CenterStart) { content() }
}

@Composable
private fun AchievedCell(m: PerfMonth, r: PerfRow, onAchieved: (Int, String) -> Unit) {
    val idx = r.sr - 1
    if (r.kind == "fixed") {
        Text(r.fixedAch, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else if (r.kind == "percent") {
        var text by remember(m.month, m.status, r.sr) { mutableStateOf(r.stored) }
        var focused by remember { mutableStateOf(false) }
        if (!focused && text != r.stored) text = r.stored
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = text,
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }.take(3)
                    val clamped = if (digits.isEmpty()) "" else minOf(100, digits.toInt()).toString()
                    text = clamped
                    onAchieved(idx, clamped)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = TextStyle(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.width(54.dp).onFocusChanged { focused = it.isFocused }.border(BorderStroke(1.dp, LINE), RoundedCornerShape(4.dp)).padding(6.dp),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) Text(r.targetPct.toString(), fontSize = 12.sp, color = Color(0xFF94A3B8))
                        inner()
                    }
                },
            )
            Text(" %", fontSize = 11.sp)
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = r.checked, onCheckedChange = { onAchieved(idx, if (it) "true" else "false") })
            Text("Achieved", fontSize = 11.sp)
        }
    }
}

@Composable
private fun PDrop(options: List<String>, selectedIndex: Int, modifier: Modifier, onPick: (Int) -> Unit) {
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
private fun PPanel(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}
