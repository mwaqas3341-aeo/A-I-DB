@file:OptIn(ExperimentalMaterial3Api::class)

package com.mwaqas.aidb.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import com.mwaqas.aidb.shell.data.SavedFile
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.SchoolKind
import com.mwaqas.aidb.shell.data.SchoolRow

private fun fmt(n: Long): String = String.format("%,d", n)

/** School General Data, read only: six lists with search, and a detail page per school. */
@Composable
fun SchoolsScreen(user: UserProfile, vm: SchoolsViewModel, openWeb: (String?) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    val exp by vm.export.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var showDetail by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(user.id) { vm.start(user) }

    if (showDetail) {
        BackHandler { showDetail = false }
        DetailPage(detail.title, detail.loading, detail.error, detail.fields.map { it.label to it.value },
            if (vm.canEditLocation() && detail.fields.isNotEmpty()) vm::saveLocation else null) { showDetail = false }
        return
    }

    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, ui.rows.size) { if (nearEnd && ui.rows.isNotEmpty()) vm.loadMore() }

    Column(Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(SchoolKind.values().toList()) { k ->
                FilterChip(selected = ui.kind == k, onClick = { vm.selectKind(k) }, label = { Text(k.label) })
            }
        }
        OutlinedTextField(
            value = ui.search,
            onValueChange = { vm.onSearch(it) },
            singleLine = true,
            label = { Text("Search name, EMIS / ID or markaz") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (ui.loading) "Loading…" else "${fmt(ui.total)} schools",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { vm.exportList() },
                enabled = !exp.running && !ui.loading && ui.rows.isNotEmpty(),
            ) { Text(if (exp.running) "Exporting…" else "Export Excel") }
            TextButton(onClick = { vm.refresh() }) { Text("Refresh") }
            TextButton(onClick = { openWeb("school-data") }) { Text("Edit on web") }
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
                if (sf != null && sfUri != null) TextButton(onClick = { openSaved(ctx, sfUri, sf.mime) }) { Text("Open") }
                TextButton(onClick = { vm.dismissExport() }) { Text("OK") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.secondary)
                ui.error != null && ui.rows.isEmpty() -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ui.error ?: "", color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.refresh() }) { Text("Try again") }
                }
                ui.rows.isEmpty() -> Text("No schools found.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(ui.rows) { r -> SchoolCard(r) { vm.openDetail(r); showDetail = true } }
                    if (ui.loadingMore) item {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }
}

private fun openSaved(ctx: Context, uri: String, mime: String) {
    try {
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(Uri.parse(uri), mime)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (e: Exception) {
        // no spreadsheet app installed: the file is still in Downloads
    }
}

@Composable
private fun SchoolCard(r: SchoolRow, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(r.name.ifBlank { "(no name)" }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Spacer(Modifier.height(2.dp))
            Text("${r.id}${if (r.level.isNotBlank()) " · ${r.level}" else ""}", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
            val where = listOf(r.markaz, r.tehsil, r.district).filter { it.isNotBlank() }.joinToString(" · ")
            if (where.isNotEmpty()) Text(where, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DetailPage(title: String, loading: Boolean, error: String?, fields: List<Pair<String, String>>,
    save: (suspend (Map<String, String>) -> Unit)?, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back to list") }
        }
        Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 16.dp))
        if (save != null && !loading) EditLocationButton(fields, save)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.secondary)
                error != null -> Text(error, Modifier.align(Alignment.Center).padding(24.dp), color = MaterialTheme.colorScheme.error)
                fields.isEmpty() -> Text("No details found.", Modifier.align(Alignment.Center))
                else -> LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    items(fields) { (label, value) ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(1.dp))
                            Text(value, fontSize = 15.sp)
                        }
                        Divider()
                    }
                }
            }
        }
    }
}
