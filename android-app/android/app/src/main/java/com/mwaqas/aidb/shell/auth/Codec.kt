package com.mwaqas.aidb.shell.auth

import org.json.JSONArray
import org.json.JSONObject

/** Turns sessions and profiles into text for encrypted storage and back. */
object Codec {

    // org.json returns the text "null" for JSON nulls; treat them as missing instead
    private fun JSONObject.str(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name)

    fun encodeSession(s: Session): String =
        JSONObject().put("a", s.accessToken).put("r", s.refreshToken).put("e", s.expiresAtSec).toString()

    fun decodeSession(text: String): Session {
        val o = JSONObject(text)
        return Session(o.getString("a"), o.getString("r"), o.getLong("e"))
    }

    fun profileFromRow(row: JSONObject, tr: List<TrScope>): UserProfile = UserProfile(
        id = row.getString("id"),
        name = row.str("name") ?: "",
        cnic = row.str("cnic") ?: "",
        role = row.str("role") ?: "",
        markaz = row.str("markaz_name"),
        district = row.str("district"),
        wing = row.str("wing"),
        tehsil = row.str("tehsil"),
        designation = row.str("designation"),
        cellNo = row.str("cell_no"),
        email = row.str("email"),
        personalNo = row.str("personal_no"),
        isAeo = if (!row.has("is_aeo") || row.isNull("is_aeo")) true else row.optBoolean("is_aeo", true),
        scopeType = row.str("scope_type"),
        scopeValue = row.str("scope_value"),
        accessType = row.str("access_type"),
        trScopes = tr,
        raw = row.toString(),
    )

    fun encodeProfile(u: UserProfile): String {
        val tr = JSONArray()
        for (t in u.trScopes) tr.put(JSONObject().put("tehsil", t.tehsil).put("wing", t.wing))
        return JSONObject().put("row", u.raw).put("tr", tr).toString()
    }

    fun decodeProfile(text: String): UserProfile {
        val o = JSONObject(text)
        val arr = o.optJSONArray("tr") ?: JSONArray()
        val tr = ArrayList<TrScope>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i)
            tr.add(TrScope(t.getString("tehsil"), t.getString("wing")))
        }
        return profileFromRow(JSONObject(o.getString("row")), tr)
    }
}
