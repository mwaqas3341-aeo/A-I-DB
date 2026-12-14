package com.mwaqas.aidb.shell

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.DashCard
import com.mwaqas.aidb.shell.data.LinkItem
import com.mwaqas.aidb.shell.data.NewsItem
import com.mwaqas.aidb.shell.data.SchoolSummary
import com.mwaqas.aidb.shell.data.isOpenableUrl

private fun iconFor(name: String): ImageVector = when (name) {
    "people-fill" -> Icons.Filled.Person
    "file-earmark-text-fill" -> Icons.Filled.List
    "newspaper" -> Icons.Filled.Info
    else -> Icons.Filled.Star
}

private fun colorFor(name: String): Color = when (name) {
    "ok" -> AidbColors.Green
    "bad" -> Color(0xFFD64545)
    "warn" -> Color(0xFFF59E0B)
    "purple" -> Color(0xFF7C5CC4)
    "teal" -> Color(0xFF0E9AA7)
    "brand" -> AidbColors.Navy
    else -> AidbColors.Orange
}

private fun fmt(n: Long): String = String.format("%,d", n)

@Composable
fun DashboardScreen(
    user: UserProfile,
    modules: List<ModuleItem>,
    ui: DashboardUi,
    onRefresh: () -> Unit,
    onModule: (ModuleItem) -> Unit,
    openWeb: (String?) -> Unit,
) {
    val context = LocalContext.current
    val openUrl: (String) -> Unit = { url ->
        if (isOpenableUrl(url)) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())))
            } catch (e: Exception) {
                // no app can open this address
            }
        }
    }

    val summary = ui.summary
    val summaryError = ui.summaryError
    val cardsError = ui.cardsError
    val linksError = ui.linksError

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Welcome, ${user.name}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        val line = listOfNotNull(user.designation, user.markaz, user.tehsil).filter { it.isNotBlank() }.joinToString(" · ")
                        if (line.isNotEmpty()) Text(line, color = Color(0xFFC9D2E6), fontSize = 13.sp)
                    }
                    TextButton(onClick = onRefresh, enabled = !ui.loading) {
                        Text(if (ui.loading) "Loading…" else "Refresh", color = Color.White)
                    }
                }
            }
        }

        // ── school counts ──
        item { SectionTitle("Schools in your jurisdiction") }
        item {
            when {
                summary != null -> SummaryBlock(summary)
                ui.loading -> LoadingRow()
                else -> ErrorRow(summaryError ?: "Could not load school counts.", onRefresh)
            }
        }

        // ── quick access cards (admin-configured) ──
        if (ui.cards.isNotEmpty()) {
            item { SectionTitle("Quick access") }
            items(ui.cards) { c -> QuickCard(c) { if (c.actionType == "url") openUrl(c.actionValue) else openWeb(null) } }
        } else if (cardsError != null && !ui.loading) {
            item { ErrorRow(cardsError, onRefresh) }
        }

        // ── portal modules ──
        item { SectionTitle("Portal modules") }
        items(modules) { m -> ModuleCard(m) { onModule(m) } }

        // ── links and apps ──
        val links = ui.links
        if (links != null) {
            if (links.important.isNotEmpty()) {
                item { SectionTitle("Important links") }
                item { LinkList(links.important, openUrl) }
            }
            if (links.official.isNotEmpty()) {
                item { SectionTitle("Official apps") }
                item { LinkList(links.official, openUrl) }
            }
            if (links.team.isNotEmpty()) {
                item { SectionTitle("Apps by team AEOs") }
                item { LinkList(links.team, openUrl) }
            }
        } else if (linksError != null && !ui.loading) {
            item { ErrorRow(linksError, onRefresh) }
        }

        // ── news ──
        item { SectionTitle("Important news") }
        items(ui.news) { n -> NewsRow(n) }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun LoadingRow() {
    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun ErrorRow(message: String, onRetry: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF1F0)),
    ) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, color = Color(0xFFB42318), fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text("Retry") }
        }
    }
}

@Composable
private fun SummaryBlock(s: SchoolSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Total schools", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Text(fmt(s.total), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("SED (Govt)", s.sed, Modifier.weight(1f))
            StatTile("Out Sourced", s.outsourced, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("PEF", s.pef, Modifier.weight(1f))
            StatTile("PIEMA", s.piema, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Private", s.privateSchools, Modifier.weight(1f))
            StatTile("Academies", s.academies, Modifier.weight(1f))
        }
        Text(
            "Inactive private schools: ${fmt(s.privateInactive)}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun StatTile(label: String, value: Long, modifier: Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(fmt(value), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}

@Composable
private fun QuickCard(c: DashCard, onClick: () -> Unit) {
    val color = colorFor(c.color)
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(44.dp).background(color.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(iconFor(c.icon), contentDescription = null, tint = color) }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(c.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                if (c.description.isNotBlank()) Text(c.description, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            Spacer(Modifier.width(8.dp))
            Text("Open", color = color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}

@Composable
private fun LinkList(entries: List<LinkItem>, openUrl: (String) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column {
            entries.forEachIndexed { i, l ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { openUrl(l.url) }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(l.name, modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Text("Open", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
                if (i < entries.size - 1) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)))
                }
            }
        }
    }
}

@Composable
private fun NewsRow(n: NewsItem) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(n.text, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .background(if (n.isNew) Color(0xFFFFE6D3) else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 2.dp),
            ) {
                Text(
                    if (n.isNew) "NEW" else "Note",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (n.isNew) Color(0xFF7A2E00) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
