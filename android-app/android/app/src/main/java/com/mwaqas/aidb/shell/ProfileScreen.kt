package com.mwaqas.aidb.shell

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.data.ProfileApi
import kotlinx.coroutines.launch

/** My Profile: edit your own Personal No., name, CNIC (login ID), email and designation; jurisdiction is read-only (as on the web). */
@Composable
fun ProfileScreen(user: UserProfile) {
    val app = LocalContext.current.applicationContext as Application
    val scope = rememberCoroutineScope()
    val repo = remember { AuthRepository.get(app) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var personalNo by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var cnic by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var designation by remember { mutableStateOf("") }
    var district by remember { mutableStateOf(user.district ?: "") }
    var wing by remember { mutableStateOf(user.wing ?: "") }
    var tehsil by remember { mutableStateOf(user.tehsil ?: "") }
    var markaz by remember { mutableStateOf(user.markaz ?: "") }
    var message by remember { mutableStateOf("") }
    var messageIsError by remember { mutableStateOf(false) }

    LaunchedEffect(user.id) {
        try {
            val p = ProfileApi.load(user.id, repo.accessToken())
            if (p == null) {
                message = "Could not load your profile."
                messageIsError = true
            } else {
                personalNo = p.personalNo; name = p.name; cnic = p.cnic; email = p.email; designation = p.designation
                district = p.district; wing = p.wing; tehsil = p.tehsil; markaz = p.markaz
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            message = "Failed to load your profile: " + (e.message ?: "Unknown error")
            messageIsError = true
        }
        loading = false
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("My Profile", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        Text("Editable Details", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        if (loading) {
            Row { CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp); Text("  Loading…", fontSize = 13.sp) }
        }
        OutlinedTextField(value = personalNo, onValueChange = { personalNo = it }, label = { Text("Personal No.") }, placeholder = { Text("e.g. 12345") }, singleLine = true, enabled = !loading, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name") }, singleLine = true, enabled = !loading, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            value = cnic, onValueChange = { cnic = it.filter { c -> c in '0'..'9' }.take(13) }, label = { Text("CNIC — Login ID") },
            placeholder = { Text("13 digits, no dashes") }, singleLine = true, enabled = !loading,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = email, onValueChange = { email = it }, label = { Text("Email") }, placeholder = { Text("user@example.com") }, singleLine = true, enabled = !loading,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(value = designation, onValueChange = { designation = it }, label = { Text("Designation") }, placeholder = { Text("e.g. AEO, DEO") }, singleLine = true, enabled = !loading, modifier = Modifier.fillMaxWidth())

        Spacer(Modifier.height(4.dp))
        Text("Primary Jurisdiction (read-only — contact an admin to change)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(value = district, onValueChange = {}, label = { Text("District") }, readOnly = true, enabled = false, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = wing, onValueChange = {}, label = { Text("Wing") }, readOnly = true, enabled = false, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = tehsil, onValueChange = {}, label = { Text("Tehsil") }, readOnly = true, enabled = false, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = markaz, onValueChange = {}, label = { Text("Markaz Name") }, readOnly = true, enabled = false, modifier = Modifier.fillMaxWidth())

        if (message.isNotEmpty()) {
            Text(message, fontSize = 13.sp, color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
        Button(
            onClick = {
                if (saving) return@Button
                saving = true
                message = ""
                scope.launch {
                    try {
                        val res = ProfileApi.save(user.id, personalNo, name, cnic, email, designation, repo.accessToken())
                        message = res.message.ifEmpty { if (res.ok) "Profile updated successfully." else "Failed to save profile." }
                        messageIsError = !res.ok
                        if (res.ok) repo.refreshProfile()
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        message = "Failed to save profile: " + (e.message ?: "Unknown error")
                        messageIsError = true
                    }
                    saving = false
                }
            },
            enabled = !loading && !saving,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (saving) "Saving…" else "Save Changes") }
    }
}
