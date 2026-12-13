package com.mwaqas.aidb.shell

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.mwaqas.aidb.MainActivity

/**
 * Phase 2 native shell (Kotlin + Jetpack Compose). It is a preview: the normal app still opens the
 * web portal. Modules that are not native yet hand over to [MainActivity] (the web portal) with a
 * route, which the portal opens after the user is signed in.
 */
class NativeShellActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AidbTheme {
                ShellApp(
                    versionName = readVersionName(),
                    onOpenWeb = { route -> openWeb(route) },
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

    private fun openWeb(route: String?) {
        val intent = Intent(this, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (route != null) intent.putExtra("route", route)
        startActivity(intent)
        finish()
    }
}
