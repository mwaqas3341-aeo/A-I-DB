package com.mwaqas.aidb.shell

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.mwaqas.aidb.shell.auth.AuthViewModel

/**
 * The app: native Kotlin + Jetpack Compose. It is the launcher screen. Anything that is not coded natively
 * yet is opened in Chrome on the web portal (see [ExternalLinks.openPortal]).
 */
class NativeShellActivity : ComponentActivity() {

    private val authVm: AuthViewModel by viewModels()
    private val dashVm: DashboardViewModel by viewModels()
    private val schoolsVm: SchoolsViewModel by viewModels()
    private val visitsVm: VisitsViewModel by viewModels()
    private val inspectionVm: InspectionViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AidbTheme {
                ShellRoot(
                    vm = authVm,
                    dash = dashVm,
                    schools = schoolsVm,
                    visits = visitsVm,
                    inspection = inspectionVm,
                    versionName = readVersionName(),
                    onOpenWeb = { route, cnic -> openWeb(route, cnic) },
                    onClose = { finish() },
                )
            }
        }
    }

    private fun readVersionName(): String =
        try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }

    /** Every "open on web" (menu entry, manifest option, full portal) opens the web portal in Chrome; this app stays where it is. */
    private fun openWeb(route: String?, @Suppress("UNUSED_PARAMETER") cnic: String?) {
        ExternalLinks.openPortal(this, route)
    }
}
