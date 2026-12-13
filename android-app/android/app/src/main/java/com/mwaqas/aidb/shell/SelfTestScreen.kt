package com.mwaqas.aidb.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mwaqas.aidb.shell.auth.CheckRow

/** Shows that sign-in, token refresh, role rules and row-level security work for the signed-in user. */
@Composable
fun SelfTestScreen(checks: List<CheckRow>?, testing: Boolean, onRun: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Connection self-test", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(
            "Checks that your account, secure session, token refresh and database permissions work in this app. Nothing is changed; it only reads.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        Button(
            onClick = onRun,
            enabled = !testing,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
        ) {
            if (testing) CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
            else Text(if (checks == null) "Run self-test" else "Run again")
        }
        if (checks != null) {
            val passed = checks.count { it.ok }
            Text(
                "$passed of ${checks.size} checks passed",
                fontWeight = FontWeight.SemiBold,
                color = if (passed == checks.size) Color(0xFF1B6B47) else Color(0xFFB42318),
            )
            checks.forEach { row ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = androidx.compose.ui.Alignment.Top) {
                        Text(
                            if (row.ok) "PASS" else "FAIL",
                            color = if (row.ok) Color(0xFF1B6B47) else Color(0xFFB42318),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.width(44.dp),
                        )
                        Column {
                            Text(row.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(row.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Tip: take a screenshot of this screen if you need to report a problem.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
