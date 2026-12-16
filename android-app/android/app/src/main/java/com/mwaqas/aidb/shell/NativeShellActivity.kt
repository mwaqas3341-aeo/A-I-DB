package com.mwaqas.aidb.shell

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.mwaqas.aidb.MainActivity
import com.mwaqas.aidb.shell.auth.AuthViewModel

/**
 * Phase 2 native shell (Kotlin + Jetpack Compose). It is a preview: the normal app still opens the
 * web portal. Modules that are not native yet hand over to [MainActivity] (the web portal) with a
 * route, which the portal opens after the user is signed in.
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

    private fun openWeb(route: String?, cnic: String?) {
        val intent = Intent(this, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (route != null) intent.putExtra("route", route)
        if (cnic != null) intent.putExtra("cnic", cnic)   // only pre-fills the web sign-in box; no password is passed
        startActivity(intent)
        finish()
    }
}
