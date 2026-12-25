package com.mwaqas.aidb.shell

import android.widget.Toast
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.mwaqas.aidb.shell.data.SchoolsExport

/** Same headers, order, sheet and file name as the web's downloadHrImportTemplate. */
private val IMPORT_HEADERS = listOf(
    "SCHOOL EMIS CODE", "SCHOOL NAME", "PERSONAL NO.", "NAME OF TEACHER", "PARENT NAME", "DATE OF BIRTH",
    "GENDER", "CNIC", "ADDRESS AS PER CNIC", "DESIGNATION", "WORKING AS HEAD", "BPS", "PPS", "NATURE OF JOB",
    "date of regularization", "DATE OF ENTRY IN GOVT- SERVICE", "FIRST PLACE OF POSTING",
    "DATE OF POSTING IN PRESENT SCHOOL", "DATE OF JOINING IN PRESENT SCALE", "SUBJECT",
    "ACADEMIC QUALIFICATION", "PROFESSIONAL QUALIFICATION", "CELL NO", "WHATSAPP NO.", "EMAIL ID",
    "BANK NAME & BRANCH CODE WHERE SALARY IS CREDIT", "SALARY ACCOUNT IBAN NO.", "CONTRACT END DATE",
    "CONTRACT END ORDER NO", "CONTRACT END REMARKS", "CONTRACT RENEWAL ORDER NO", "CONTRACT START DATE",
    "CONTRACT TENURE MONTHS", "CONTRACT EXPECTED END DATE"
)

@Composable
fun ImportTemplateButton() {
    val ctx = LocalContext.current
    Button(onClick = {
        val msg = try {
            val name = "HR_Staff_Import_Template.xlsx"
            SchoolsExport.saveToDownloads(ctx, name, SchoolsExport.XLSX_MIME,
                SchoolsExport.buildSimple("Staff Import", IMPORT_HEADERS, emptyList()))
            "$name saved to Downloads."
        } catch (e: Exception) {
            "Download failed: ${e.message}"
        }
        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
    }) { Text("Download Excel Template", fontSize = 12.sp) }
}
