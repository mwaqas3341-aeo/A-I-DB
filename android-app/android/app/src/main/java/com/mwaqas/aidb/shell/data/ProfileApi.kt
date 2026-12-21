package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import org.json.JSONArray
import org.json.JSONObject

/** The editable and read-only parts of the signed-in user's account row (app_users). */
class ProfileData(
    val personalNo: String, val name: String, val cnic: String, val email: String, val designation: String,
    val district: String, val wing: String, val tehsil: String, val markaz: String,
)

/** My Profile: the same load and save steps as the web portal's getMyProfile / updateMyProfile (js/api.js). */
object ProfileApi {
    private val CNIC_RX = Regex("^\\d{13}$")
    private val EMAIL_RX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    private fun JSONObject.t(name: String): String = if (!has(name) || isNull(name)) "" else opt(name).toString()

    suspend fun load(userId: String, token: String): ProfileData? {
        val r = AuthApi.get("app_users?id=eq." + DashboardApi.enc(userId) + "&select=*", token)
        if (r.code !in 200..299) return null
        val a = JSONArray(r.body)
        if (a.length() == 0) return null
        val o = a.getJSONObject(0)
        return ProfileData(
            o.t("personal_no"), o.t("name"), o.t("cnic"), o.t("email"), o.t("designation"),
            o.t("district"), o.t("wing"), o.t("tehsil"), o.t("markaz_name"),
        )
    }

    private fun messageOf(body: String, fallback: String): String = try {
        val o = JSONObject(body)
        o.optString("message", "").ifEmpty { o.optString("error", "").ifEmpty { fallback } }
    } catch (e: Exception) {
        fallback
    }

    /** Validates like the web, changes the login CNIC through the admin function when it changed, then saves the row. */
    suspend fun save(userId: String, personalNoIn: String, nameIn: String, cnicIn: String, emailIn: String, designationIn: String, token: String): HrResult {
        val personalNo = personalNoIn.trim()
        val name = nameIn.trim()
        val cnic = cnicIn.trim()
        val email = emailIn.trim()
        val designation = designationIn.trim()
        if (personalNo.isEmpty()) return HrResult(false, "Personal No. is required.")
        if (name.isEmpty()) return HrResult(false, "Name is required.")
        if (!CNIC_RX.matches(cnic)) return HrResult(false, "CNIC must be exactly 13 digits.")
        if (email.isNotEmpty() && !EMAIL_RX.matches(email)) return HrResult(false, "Please enter a valid email address.")

        val cur = AuthApi.get("app_users?id=eq." + DashboardApi.enc(userId) + "&select=cnic", token)
        if (cur.code !in 200..299) return HrResult(false, messageOf(cur.body, "Could not read your account."))
        val ca = JSONArray(cur.body)
        if (ca.length() == 0) return HrResult(false, "Could not read your account.")
        val existingCnic = ca.getJSONObject(0).t("cnic")

        // CNIC is also the login ID, so changing it must keep the sign-in account in step (privileged function, like the web)
        if (cnic != existingCnic) {
            val body = JSONObject().put("action", "updateCnic").put("payload", JSONObject().put("userId", userId).put("newCnic", cnic))
            val r = AuthApi.postFunction("hyper-action", body.toString(), token)
            val ok = r.code in 200..299 && try { JSONObject(r.body).optBoolean("success", true) } catch (e: Exception) { false }
            if (!ok) return HrResult(false, "Could not update CNIC: " + messageOf(r.body, "Unknown error"))
        }

        val upd = JSONObject()
            .put("personal_no", personalNo).put("name", name).put("cnic", cnic)
            .put("email", if (email.isEmpty()) JSONObject.NULL else email)
            .put("designation", if (designation.isEmpty()) JSONObject.NULL else designation)
        val p = AuthApi.patch("app_users?id=eq." + DashboardApi.enc(userId), upd.toString(), token)
        if (p.code !in 200..299) return HrResult(false, messageOf(p.body, "Failed to save profile."))

        // a blocked update returns success with no row changed, so read the row back like the web's checked update does
        val after = load(userId, token)
        if (after == null || after.name != name || after.personalNo != personalNo || after.cnic != cnic) {
            return HrResult(false, "Update blocked: no row was updated in \"app_users\".")
        }
        return HrResult(
            true,
            if (cnic != existingCnic) "Profile updated. Your CNIC changed — use the new CNIC next time you log in." else "Profile updated successfully.",
        )
    }
}
