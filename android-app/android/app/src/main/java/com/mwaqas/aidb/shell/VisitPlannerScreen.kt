@file:OptIn(ExperimentalMaterial3Api::class)

package com.mwaqas.aidb.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.VisitApi
import com.mwaqas.aidb.shell.data.VisitEntry
import com.mwaqas.aidb.shell.data.VisitMonth

/** Visit Planner, read only: saved months, planned and actual entries by day, and an Excel export. */
@Composable
fun VisitPlannerScreen(user: UserProfile, vm: VisitsViewModel, openWeb: (String?) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    val exp by vm.export.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var showDetail by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(user.id) { vm.start(user) }

    if (showDetail && detail.month != null) {
        BackHandler { showDetail = false }
        MonthDetail(detail, exp, ctx, vm, user.id) { showDetail = false }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (ui.loading) "Loading…" else "${ui.months.size} saved months",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.refresh() }) { Text("Refresh") }
            TextButton(onClick = { openWeb("visit-planner") }) { Text("Plan on web") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                ui.loading && ui.months.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.secondary)
                ui.error != null && ui.months.isEmpty() -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ui.error ?: "", color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.refresh() }) { Text("Try again") }
                }
                ui.months.isEmpty() -> Text(
                    "No visit plans yet. Create one with “Plan on web”.",
                    Modifier.align(Alignment.Center).padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(ui.months) { m -> MonthCard(m) { vm.openMonth(m); showDetail = true } }
                }
            }
        }
    }
}

@Composable
private fun MonthCard(m: VisitMonth, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(m.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Spacer(Modifier.height(2.dp))
            val planned = if (m.plannedId != null) "Planned: " + VisitApi.statusLabel(m.plannedStatus) else "Planned: none"
            val actual = if (m.actualId != null) "Actual: " + VisitApi.statusLabel(m.actualStatus) else "Actual: none"
            Text("$planned · $actual", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
            if (m.markaz.isNotEmpty()) Text(m.markaz, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MonthDetail(d: VisitDetailUi, exp: ExportUi, ctx: Context, vm: VisitsViewModel, userId: String, onBack: () -> Unit) {
    val month = d.month
    val entries = d.entries
    val groups = remember(entries) { entries.groupBy { it.date }.toList() }
    val schoolVisits = entries.count { it.type == "school" }
    val uniqueSchools = entries.filter { it.type == "school" && it.emis.isNotEmpty() }.map { it.emis }.toSet().size

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back to months") }
        }
        Text(month?.title ?: "", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !d.showActual, onClick = { vm.showActual(false) }, enabled = d.hasPlanned, label = { Text("Planned") })
            FilterChip(selected = d.showActual, onClick = { vm.showActual(true) }, enabled = d.hasActual, label = { Text("Actual") })
        }
        if (!d.loading && !d.showActual && d.month?.plannedId != null) EditPlanButton(vm::planRows, vm::addPlanVisit, vm::removePlanVisit)
        if (!d.loading) AddActualButton { day, type, comment, emis, visit -> vm.addActual(userId, day, type, comment, emis, visit) }
        if (!d.loading && d.showActual && d.hasActual) RemoveActualButton(vm::actualRows, vm::removeActual)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (d.loading) "Loading…" else "$schoolVisits school visits · $uniqueSchools schools",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.exportMonth() }, enabled = !exp.running && !d.loading && entries.isNotEmpty()) {
                Text(if (exp.running) "Exporting…" else "Export Excel")
            }
        }
        val expText = exp.error ?: exp.message
        if (expText != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    expText,
                    fontSize = 13.sp,
                    color = if (exp.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                val sf = exp.saved
                val sfUri = sf?.uri
                if (sf != null && sfUri != null) TextButton(onClick = { openSavedFile(ctx, sfUri, sf.mime) }) { Text("Open") }
                TextButton(onClick = { vm.dismissExport() }) { Text("OK") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                d.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.secondary)
                d.error != null -> Text(d.error ?: "", Modifier.align(Alignment.Center).padding(24.dp), color = MaterialTheme.colorScheme.error)
                entries.isEmpty() -> Text("Nothing recorded for this month yet.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(groups) { g -> DayCard(g.first, g.second, !d.showActual) }
                }
            }
        }
    }
}

@Composable
private fun DayCard(date: String, list: List<VisitEntry>, showSlot: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(VisitApi.dayHeader(date), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            for (e in list) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Top) {
                    if (showSlot) {
                        Text(
                            VisitApi.slotLabel(e.slot), fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.width(64.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        if (e.type == "school") {
                            Text(e.school.ifBlank { "(school)" }, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val line = listOf(e.emis, e.markaz, VisitApi.visitTypeLabel(e.visitType)).filter { it.isNotBlank() }.joinToString(" · ")
                            if (line.isNotEmpty()) Text(line, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(VisitApi.typeLabel(e.type), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                        if (e.comment.isNotBlank()) Text(e.comment, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun openSavedFile(ctx: Context, uri: String, mime: String) {
    try {
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(Uri.parse(uri), mime)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (e: Exception) {
        // no spreadsheet app installed: the file is still in Downloads
    }
}
