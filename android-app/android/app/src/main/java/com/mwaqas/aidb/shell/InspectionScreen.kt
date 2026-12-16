package com.mwaqas.aidb.shell

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.IaData
import com.mwaqas.aidb.shell.data.IaRow
import com.mwaqas.aidb.shell.data.InspectionApi

/** Inspection Allowance, read only: rate, profile, prepared months (collective) and bill history. */
@Composable
fun InspectionScreen(user: UserProfile, vm: InspectionViewModel, openWeb: (String?) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val exp by vm.export.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val sel by vm.selected.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    LaunchedEffect(user.id) { vm.start(user) }

    val data = ui.data
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (ui.loading) "Loading…" else "My bill",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.refresh() }) { Text("Refresh") }
            TextButton(onClick = { openWeb("inspection-allowance") }) { Text("Make bill on web") }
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
            if (data != null) {
                IaContent(data, vm, exp.running && !busy, sel)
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
        if (data != null) {
            val everything = data.prepared + data.history
            val total = sel.fold(0.0) { acc, k -> acc + (everything.firstOrNull { it.year.toString() + "-" + it.month == k }?.due ?: 0.0) }
            val activity = ctx.findActivity()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sel.size.toString() + " of 4 months ticked", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(InspectionApi.money(total), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Button(
                    onClick = { if (activity != null) vm.downloadBill(activity) },
                    enabled = sel.isNotEmpty() && !data.profileIncomplete && !busy && activity != null,
                ) { Text(if (busy) "Making PDF…" else "Download bill PDF") }
            }
        }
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

@Composable
private fun IaContent(d: IaData, vm: InspectionViewModel, exporting: Boolean, sel: Set<String>) {
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            IaCard {
                Text("Inspection allowance rate", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(InspectionApi.money(d.rate), fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (d.mode == "collective") "Collective: your Tehsil Representative prepares the months for ${d.tehsil} / ${d.wing}."
                    else "Individual: you submit your own deductions (${d.tehsil} / ${d.wing}).",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            IaCard {
                Text("Your details", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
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
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Your profile is missing the DDEO code or BPS scale. Bills cannot be made until it is completed (open My Profile on the web).",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        if (d.mode == "collective") {
            item { Text("Prepared months (${d.prepared.size})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
            if (d.prepared.isEmpty()) {
                item { Text("Nothing prepared yet. Ask your Tehsil Representative to prepare a month's budget.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
            } else {
                items(d.prepared) { r -> IaMonthCard(r, sel.contains(r.year.toString() + "-" + r.month)) { vm.toggle(r) } }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Bill history (${d.history.size})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.exportHistory() }, enabled = !exporting && d.history.isNotEmpty()) {
                    Text(if (exporting) "Exporting…" else "Export Excel")
                }
            }
        }
        if (d.history.isEmpty()) {
            item { Text("No records yet.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
        } else {
            items(d.history) { r -> IaMonthCard(r, sel.contains(r.year.toString() + "-" + r.month)) { vm.toggle(r) } }
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun IaCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
private fun IaMonthCard(r: IaRow, checked: Boolean, onToggle: () -> Unit) {
    IaCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(InspectionApi.money(r.due), fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.secondary)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "Deduction " + InspectionApi.money(r.deduction) + " · Downloaded " + InspectionApi.downloadedLabel(r.downloadedAt),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun openSavedIa(ctx: Context, uri: String, mime: String) {
    try {
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(Uri.parse(uri), mime)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (e: Exception) {
        // no spreadsheet app installed: the file is still in Downloads
    }
}
