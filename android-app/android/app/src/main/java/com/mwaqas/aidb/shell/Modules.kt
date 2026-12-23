package com.mwaqas.aidb.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.ui.graphics.vector.ImageVector
import com.mwaqas.aidb.shell.auth.UserProfile

/** How far a module has got in the native conversion (the feature matrix from plan section 3). */
enum class ModuleStatus(val label: String) {
    WEB("Web version"),       // still runs from the web portal inside the app
    NATIVE("Native"),         // fully converted and tested
    READ_ONLY("Native (view)"), // lists and details are native; editing still opens the web portal
}

/** [route] is the key the web portal understands (navigateTo(route)). */
data class ModuleItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val route: String,
    val icon: ImageVector,
    val status: ModuleStatus = ModuleStatus.WEB,
    val adminOnly: Boolean = false,
)

object ModuleCatalog {
    val all: List<ModuleItem> = listOf(
        ModuleItem("home", "Dashboard", "Markaz overview, links and notices", "home", Icons.Filled.Home),
        ModuleItem("school-data", "School General Data", "Public, outsourced, PEF, PIEMA and private schools", "school-data", Icons.Filled.List, ModuleStatus.READ_ONLY),
        ModuleItem("hr", "Staff Statement", "Teaching and non-teaching staff records", "hr", Icons.Filled.Person, ModuleStatus.READ_ONLY),
        ModuleItem("inspection", "Inspection Allowance", "Bills, performance certificates and budgets", "inspection-allowance", Icons.Filled.CheckCircle, ModuleStatus.READ_ONLY),
        ModuleItem("visit-planner", "Visit Planner", "Monthly school visit plans and actual visits", "visit-planner", Icons.Filled.DateRange, ModuleStatus.READ_ONLY),
        ModuleItem("private-reg-report", "Private School Reports", "New registration and renewal reports", "private-reg-report", Icons.Filled.Edit, ModuleStatus.NATIVE),
        ModuleItem("fund", "FUND Records", "NSB and FTF financial records", "fund", Icons.Filled.ShoppingCart, ModuleStatus.NATIVE),
        ModuleItem("tools", "Portal Tools", "Utilities and data helpers", "tools", Icons.Filled.Build),
        ModuleItem("profile", "My Profile", "Edit your details and CNIC login", "profile", Icons.Filled.AccountCircle, ModuleStatus.NATIVE),
        ModuleItem("admin", "Admin Panel", "Users, cards, links and settings", "admin", Icons.Filled.Settings, adminOnly = true),
    )

    fun byId(id: String?): ModuleItem? = all.firstOrNull { it.id == id }

    // Dy DEO / DEO / CEO style users see School Management only (as in the web portal);
    // the Admin Panel is for administrators. The database still enforces access on its own.
    private val nonAeoModules = setOf("home", "school-data", "profile")

    fun visibleFor(u: UserProfile): List<ModuleItem> = all.filter { m ->
        when {
            m.adminOnly && !u.isAdmin -> false
            u.isNonAeo -> m.id in nonAeoModules
            else -> true
        }
    }
}
