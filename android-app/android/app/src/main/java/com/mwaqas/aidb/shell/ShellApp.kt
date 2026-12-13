@file:OptIn(ExperimentalMaterial3Api::class)

package com.mwaqas.aidb.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch

private const val HOME = "home"
private const val MODULES = "modules"
private const val MORE = "more"
private const val MODULE = "module/{id}"

private fun titleFor(route: String?, arg: String?): String = when {
    route == HOME -> "AEO Portal"
    route == MODULES -> "Modules"
    route == MORE -> "More"
    route == MODULE -> ModuleCatalog.byId(arg)?.title ?: "Module"
    else -> "AEO Portal"
}

private fun NavHostController.goTop(route: String) {
    navigate(route) {
        popUpTo(HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun ShellApp(versionName: String, onOpenWeb: (String?) -> Unit, onClose: () -> Unit) {
    val nav = rememberNavController()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val arg = entry?.arguments?.getString("id")
    val atTop = route == HOME || route == MODULES || route == MORE

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                DrawerHeader()
                ModuleCatalog.all.forEach { m ->
                    NavigationDrawerItem(
                        label = { Text(m.title) },
                        icon = { Icon(m.icon, contentDescription = null) },
                        selected = route == MODULE && arg == m.id,
                        onClick = {
                            scope.launch { drawer.close() }
                            nav.navigate("module/${m.id}") { launchSingleTop = true }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
                Divider(modifier = Modifier.padding(vertical = 8.dp))
                NavigationDrawerItem(
                    label = { Text("Open the full web portal") },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    selected = false,
                    onClick = { scope.launch { drawer.close() }; onOpenWeb(null) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(titleFor(route, arg), fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        if (atTop) {
                            IconButton(onClick = { scope.launch { drawer.open() } }) {
                                Icon(Icons.Filled.Menu, contentDescription = "Menu")
                            }
                        } else {
                            IconButton(onClick = { nav.popBackStack() }) {
                                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White,
                    ),
                )
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(
                        selected = route == HOME,
                        onClick = { nav.goTop(HOME) },
                        icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                        label = { Text("Home") },
                    )
                    NavigationBarItem(
                        selected = route == MODULES || route == MODULE,
                        onClick = { nav.goTop(MODULES) },
                        icon = { Icon(Icons.Filled.List, contentDescription = null) },
                        label = { Text("Modules") },
                    )
                    NavigationBarItem(
                        selected = route == MORE,
                        onClick = { nav.goTop(MORE) },
                        icon = { Icon(Icons.Filled.MoreVert, contentDescription = null) },
                        label = { Text("More") },
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            NavHost(nav, startDestination = HOME, modifier = Modifier.padding(padding)) {
                composable(HOME) {
                    HomeScreen(onModule = { nav.navigate("module/${it.id}") { launchSingleTop = true } })
                }
                composable(MODULES) {
                    ModuleList(onModule = { nav.navigate("module/${it.id}") { launchSingleTop = true } })
                }
                composable(MORE) {
                    MoreScreen(versionName, onOpenWeb = { onOpenWeb(null) }, onClose = onClose)
                }
                composable(MODULE) { backEntry ->
                    val m = ModuleCatalog.byId(backEntry.arguments?.getString("id"))
                    ModuleScreen(m, onOpenWeb)
                }
            }
        }
    }
}

@Composable
private fun DrawerHeader() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 20.dp, vertical = 28.dp),
    ) {
        Box(
            modifier = Modifier.size(52.dp).background(MaterialTheme.colorScheme.secondary, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("A", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(12.dp))
        Text("AEO Portal", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("School Education Department", color = Color(0xFFC9D2E6), fontSize = 13.sp)
    }
}

@Composable
private fun StatusChip(status: ModuleStatus) {
    val bg = if (status == ModuleStatus.NATIVE) Color(0xFFD9F2E6) else Color(0xFFFFE6D3)
    val fg = if (status == ModuleStatus.NATIVE) Color(0xFF1B6B47) else Color(0xFF7A2E00)
    Box(modifier = Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(status.label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ModuleCard(m: ModuleItem, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(m.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(m.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(m.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            Spacer(Modifier.width(8.dp))
            StatusChip(m.status)
        }
    }
}

@Composable
private fun HomeScreen(onModule: (ModuleItem) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Native preview", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(
                        "This is the new native app shell. Sign-in and the native modules arrive in the next phases. Until then, every module opens the web portal you already use.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
        items(ModuleCatalog.all.filter { it.id != "home" }) { m -> ModuleCard(m) { onModule(m) } }
    }
}

@Composable
private fun ModuleList(onModule: (ModuleItem) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(ModuleCatalog.all.filter { it.id != "home" }) { m -> ModuleCard(m) { onModule(m) } }
    }
}

@Composable
private fun ModuleScreen(m: ModuleItem?, onOpenWeb: (String?) -> Unit) {
    if (m == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Module not found") }
        return
    }
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        ModuleCard(m) { }
        Spacer(Modifier.height(20.dp))
        Text("Conversion status", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            if (m.status == ModuleStatus.NATIVE) "This module is fully native."
            else "This module still runs from the web portal inside the app. A native version is planned for Phase 4, and it will be marked Native here once it has been tested.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (m.adminOnly) {
            Spacer(Modifier.height(8.dp))
            Text("Visible to administrators only once sign-in is connected.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = { onOpenWeb(m.route) },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
        ) { Text("Open in the web portal") }
    }
}

@Composable
private fun Swatch(color: Color, name: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(44.dp).background(color, CircleShape))
        Spacer(Modifier.height(4.dp))
        Text(name, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MoreScreen(versionName: String, onOpenWeb: () -> Unit, onClose: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        Text("About this build", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        Text("Version $versionName (native shell preview)", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        Text("Theme", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Swatch(AidbColors.Navy, "Navy")
            Swatch(AidbColors.Orange, "Orange")
            Swatch(AidbColors.Green, "Green")
            Swatch(AidbColors.Page, "Page")
        }
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onOpenWeb,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
        ) { Text("Open the full web portal") }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Close preview") }
    }
}
