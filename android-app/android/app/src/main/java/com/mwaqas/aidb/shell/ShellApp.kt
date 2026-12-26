@file:OptIn(ExperimentalMaterial3Api::class)

package com.mwaqas.aidb.shell

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DrawerValue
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mwaqas.aidb.shell.auth.AuthState
import com.mwaqas.aidb.shell.auth.AuthViewModel
import com.mwaqas.aidb.shell.auth.UserProfile
import kotlinx.coroutines.launch

private const val HOME = "home"
private const val MODULES = "modules"
private const val MORE = "more"
private const val MODULE = "module/{id}"
private const val SELFTEST = "selftest"

private fun titleFor(route: String?, arg: String?): String = when (route) {
    HOME -> "AEO Portal"
    MODULES -> "Modules"
    MORE -> "More"
    SELFTEST -> "Self-test"
    MODULE -> ModuleCatalog.byId(arg)?.title ?: "Module"
    else -> "AEO Portal"
}

private fun NavHostController.goTop(route: String) {
    navigate(route) {
        popUpTo(HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Decides between loading, sign-in and the signed-in app. [onOpenWeb] gets (route, cnic to prefill). */
@Composable
fun ShellRoot(vm: AuthViewModel, dash: DashboardViewModel, schools: SchoolsViewModel, visits: VisitsViewModel, inspection: InspectionViewModel, versionName: String, onOpenWeb: (String?, String?) -> Unit, onClose: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()

    when (val s = state) {
        AuthState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
        }
        is AuthState.SignedOut -> LoginScreen(
            busy = busy,
            error = error,
            notice = s.message,
            onSignIn = { cnic, pass -> vm.signIn(cnic, pass) },
            onTyping = { vm.clearError() },
            onOpenWeb = { onOpenWeb(null, null) },
        )
        is AuthState.SignedIn -> ShellApp(vm, dash, schools, visits, inspection, s.user, s.offline, versionName, onOpenWeb, onClose)
    }
}

@Composable
fun ShellApp(
    vm: AuthViewModel,
    dash: DashboardViewModel,
    schools: SchoolsViewModel,
    visits: VisitsViewModel,
    inspection: InspectionViewModel,
    user: UserProfile,
    offline: Boolean,
    versionName: String,
    onOpenWeb: (String?, String?) -> Unit,
    onClose: () -> Unit,
) {
    val nav = rememberNavController()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val arg = entry?.arguments?.getString("id")
    val atTop = route == HOME || route == MODULES || route == MORE
    val modules = ModuleCatalog.visibleFor(user)
    val openWeb: (String?) -> Unit = { r -> onOpenWeb(r, user.cnic) }
    val dashUi by dash.ui.collectAsStateWithLifecycle()
    val drawerCtx = LocalContext.current
    LaunchedEffect(user.id) { dash.load(user) }

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
              Column(Modifier.verticalScroll(rememberScrollState())) {
                DrawerHeader(user)
                modules.forEach { m ->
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
                val drawerLinks = dashUi.links
                if (drawerLinks != null) {
                    DrawerLinkSection("Important Links", drawerLinks.important) { scope.launch { drawer.close() }; ExternalLinks.open(drawerCtx, it) }
                    DrawerLinkSection("Official Apps", drawerLinks.official) { scope.launch { drawer.close() }; ExternalLinks.open(drawerCtx, it) }
                    DrawerLinkSection("Apps by Our Team AEOs", drawerLinks.team) { scope.launch { drawer.close() }; ExternalLinks.open(drawerCtx, it) }
                    Divider(modifier = Modifier.padding(vertical = 8.dp))
                }
                if (user.isAdmin) {
                    ManageLinksButton { dash.load(user) }
                    ManageLinksButton(tools = true) { dash.load(user) }
                    ManageCardsButton { dash.load(user) }
                    ManageCategoriesButton()
                }
                NavigationDrawerItem(
                    label = { Text("Open the full web portal") },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    selected = false,
                    onClick = { scope.launch { drawer.close() }; openWeb(null) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text("Sign out") },
                    icon = { Icon(Icons.Filled.ExitToApp, contentDescription = null) },
                    selected = false,
                    onClick = { scope.launch { drawer.close() }; vm.signOut() },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
              }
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
                        selected = route == MORE || route == SELFTEST,
                        onClick = { nav.goTop(MORE) },
                        icon = { Icon(Icons.Filled.MoreVert, contentDescription = null) },
                        label = { Text("More") },
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Column(modifier = Modifier.padding(padding)) {
                if (offline) {
                    Box(Modifier.fillMaxWidth().background(Color(0xFFF59E0B)).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text("Offline: showing your saved account", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1F1300))
                    }
                }
                NavHost(nav, startDestination = HOME, modifier = Modifier.weight(1f)) {
                    composable(HOME) {
                        DashboardScreen(
                            user = user,
                            modules = modules.filter { it.id != "home" },
                            ui = dashUi,
                            onRefresh = { dash.load(user, force = true) },
                            onModule = { nav.navigate("module/${it.id}") { launchSingleTop = true } },
                            openWeb = openWeb,
                        )
                    }
                    composable(MODULES) {
                        ModuleList(modules.filter { it.id != "home" }, onModule = { nav.navigate("module/${it.id}") { launchSingleTop = true } })
                    }
                    composable(MORE) {
                        MoreScreen(
                            user, versionName,
                            onSelfTest = { nav.navigate(SELFTEST) { launchSingleTop = true } },
                            onOpenWeb = { openWeb(null) },
                            onSignOut = { vm.signOut() },
                            onClose = onClose,
                        )
                    }
                    composable(SELFTEST) {
                        val checks by vm.checks.collectAsStateWithLifecycle()
                        val testing by vm.testing.collectAsStateWithLifecycle()
                        SelfTestScreen(checks, testing, onRun = { vm.runSelfTest() })
                    }
                    composable(MODULE) { backEntry ->
                        val m = modules.firstOrNull { it.id == backEntry.arguments?.getString("id") }
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) {
                                if (m?.id == "school-data") SchoolsScreen(user, schools, openWeb)
                                else if (m?.id == "visit-planner") VisitPlannerScreen(user, visits, openWeb)
                                else if (m?.id == "inspection") InspectionScreen(user, inspection, openWeb)
                                else if (m?.id == "private-reg-report") PrivateReportScreen(user)
                                else if (m?.id == "fund") FundScreen(user, inspection, openWeb)
                                else if (m?.id == "hr") HrScreen(user, openWeb)
                                else if (m?.id == "profile") ProfileScreen(user)
                                else ModuleScreen(m, openWeb)
                            }
                            if (m != null) ModuleActionsStrip(m.id, user, openWeb)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerHeader(user: UserProfile) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 20.dp, vertical = 28.dp),
    ) {
        Box(
            modifier = Modifier.size(52.dp).background(MaterialTheme.colorScheme.secondary, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text(user.name.take(2).uppercase(), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(12.dp))
        Text(user.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        val line = listOfNotNull(user.designation, user.markaz).filter { it.isNotBlank() }.joinToString(" · ")
        if (line.isNotEmpty()) Text(line, color = Color(0xFFC9D2E6), fontSize = 13.sp)
    }
}

@Composable
private fun StatusChip(status: ModuleStatus) {
    val done = status != ModuleStatus.WEB
    val bg = if (done) Color(0xFFD9F2E6) else Color(0xFFFFE6D3)
    val fg = if (done) Color(0xFF1B6B47) else Color(0xFF7A2E00)
    Box(modifier = Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(status.label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun ModuleCard(m: ModuleItem, onClick: () -> Unit) {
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
private fun ModuleList(modules: List<ModuleItem>, onModule: (ModuleItem) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(modules) { m -> ModuleCard(m) { onModule(m) } }
    }
}

@Composable
private fun ModuleScreen(m: ModuleItem?, openWeb: (String?) -> Unit) {
    if (m == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("This module is not available for your account.") }
        return
    }
    // Modules not converted yet open straight in the web portal (no extra tap needed).
    if (m.status == ModuleStatus.WEB) {
        LaunchedEffect(m.id) { openWeb(m.route) }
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
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = { openWeb(m.route) },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
        ) { Text("Open in the web portal") }
    }
}

@Composable
private fun MoreScreen(
    user: UserProfile,
    versionName: String,
    onSelfTest: () -> Unit,
    onOpenWeb: () -> Unit,
    onSignOut: () -> Unit,
    onClose: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Account", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        Text(user.name, fontWeight = FontWeight.SemiBold)
        Text(
            listOfNotNull(user.role.ifBlank { null }, user.designation, user.markaz, user.tehsil, user.district).joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
        )
        Text("CNIC ${user.cnic}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onSelfTest,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) { Text("Run connection self-test") }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onOpenWeb,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
        ) { Text("Open the full web portal") }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Sign out") }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Close preview") }
        Spacer(Modifier.height(24.dp))
        Text("Version $versionName (native shell preview)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

/** A collapsed-by-default drawer section ("Important Links", "Official Apps", ...) whose entries open in the default browser. */
@Composable
private fun DrawerLinkSection(title: String, entries: List<com.mwaqas.aidb.shell.data.LinkItem>, onOpen: (String) -> Unit) {
    if (entries.isEmpty()) return
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 28.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Text(if (open) "▴" else "▾", fontSize = 14.sp)
    }
    if (open) {
        entries.forEach { l ->
            Text(
                l.name,
                modifier = Modifier.fillMaxWidth().clickable { onOpen(l.url) }.padding(start = 44.dp, end = 28.dp, top = 9.dp, bottom = 9.dp),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}
