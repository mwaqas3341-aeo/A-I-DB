package com.mwaqas.aidb.shell.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The same calls the web portal's login makes, against the same Supabase project. */
object AuthApi {

    private fun headers(token: String?, extra: Map<String, String> = emptyMap()): Map<String, String> {
        val h = HashMap<String, String>()
        h["apikey"] = Backend.ANON_KEY
        h["Authorization"] = "Bearer " + (token ?: Backend.ANON_KEY)
        h["Content-Type"] = "application/json"
        h["Accept"] = "application/json"
        h.putAll(extra)
        return h
    }

    /** CNIC -> the login email (database function get_login_email, callable before sign-in). */
    suspend fun loginEmail(cnic: String): String? = withContext(Dispatchers.IO) {
        val r = Http.request(
            "POST", Backend.URL + "/rest/v1/rpc/get_login_email", headers(null),
            JSONObject().put("p_cnic", cnic).toString(),
        )
        if (r.code >= 500) throw AuthException(AuthError.SERVER, "HTTP " + r.code)
        if (r.code !in 200..299) return@withContext null
        val t = r.body.trim()
        if (t.isEmpty() || t == "null") null else t.trim('"')
    }

    private fun parseSession(body: String): Pair<Session, String> {
        val o = JSONObject(body)
        val now = System.currentTimeMillis() / 1000
        val expiresAt = if (o.has("expires_at")) o.getLong("expires_at") else now + o.optLong("expires_in", 3600)
        val userId = o.optJSONObject("user")?.optString("id") ?: ""
        return Pair(Session(o.getString("access_token"), o.getString("refresh_token"), expiresAt), userId)
    }

    suspend fun signIn(email: String, password: String): Pair<Session, String> = withContext(Dispatchers.IO) {
        val r = Http.request(
            "POST", Backend.URL + "/auth/v1/token?grant_type=password", headers(null),
            JSONObject().put("email", email).put("password", password).toString(),
        )
        when {
            r.code in 200..299 -> parseSession(r.body)
            r.code == 400 || r.code == 401 || r.code == 422 -> throw AuthException(AuthError.INVALID_CREDENTIALS, "invalid credentials")
            else -> throw AuthException(AuthError.SERVER, "HTTP " + r.code)
        }
    }

    suspend fun refresh(refreshToken: String): Session = withContext(Dispatchers.IO) {
        val r = Http.request(
            "POST", Backend.URL + "/auth/v1/token?grant_type=refresh_token", headers(null),
            JSONObject().put("refresh_token", refreshToken).toString(),
        )
        when {
            r.code in 200..299 -> parseSession(r.body).first
            r.code == 400 || r.code == 401 || r.code == 403 || r.code == 422 -> throw AuthException(AuthError.SESSION_EXPIRED, "refresh rejected")
            else -> throw AuthException(AuthError.SERVER, "HTTP " + r.code)
        }
    }

    /** Best effort; the local session is cleared either way. */
    suspend fun logout(accessToken: String) = withContext(Dispatchers.IO) {
        try {
            Http.request("POST", Backend.URL + "/auth/v1/logout", headers(accessToken), "{}", 8000)
        } catch (e: Exception) {
            // ignore: signing out locally is what matters
        }
    }

    /** GET a PostgREST path (e.g. "app_users?id=eq.123&select=*") as the signed-in user. */
    suspend fun get(path: String, accessToken: String, extra: Map<String, String> = emptyMap()): HttpResult =
        withContext(Dispatchers.IO) { Http.request("GET", Backend.URL + "/rest/v1/" + path, headers(accessToken, extra)) }

    /** POST a PostgREST row/rows (insert) as the signed-in user. */
    suspend fun post(path: String, jsonBody: String, accessToken: String): HttpResult =
        withContext(Dispatchers.IO) { Http.request("POST", Backend.URL + "/rest/v1/" + path, headers(accessToken, mapOf("Prefer" to "return=minimal")), jsonBody) }

    /** PATCH PostgREST rows (update) as the signed-in user. */
    suspend fun patch(path: String, jsonBody: String, accessToken: String): HttpResult =
        withContext(Dispatchers.IO) { HttpExtra.patch(Backend.URL + "/rest/v1/" + path, headers(accessToken, mapOf("Prefer" to "return=minimal")), jsonBody) }

    /** DELETE PostgREST rows as the signed-in user. */
    suspend fun delete(path: String, accessToken: String): HttpResult =
        withContext(Dispatchers.IO) { Http.request("DELETE", Backend.URL + "/rest/v1/" + path, headers(accessToken)) }

    /** GET a file from an edge function (e.g. an Excel workbook): bytes plus response headers. */
    suspend fun getFunctionBytes(pathAndQuery: String, accessToken: String): HttpBytes =
        withContext(Dispatchers.IO) { HttpExtra.getBytes(Backend.URL + "/functions/v1/" + pathAndQuery, mapOf("Authorization" to "Bearer " + accessToken, "apikey" to Backend.ANON_KEY)) }

    /** Calls an edge function (POST /functions/v1/name) as the signed-in user. */
    suspend fun postFunction(name: String, jsonBody: String, accessToken: String): HttpResult =
        withContext(Dispatchers.IO) { Http.request("POST", Backend.URL + "/functions/v1/" + name, headers(accessToken), jsonBody) }

    /** Calls a database function (POST /rpc/name) as the signed-in user. */
    suspend fun rpc(name: String, jsonBody: String, accessToken: String): HttpResult =
        withContext(Dispatchers.IO) { Http.request("POST", Backend.URL + "/rest/v1/rpc/" + name, headers(accessToken), jsonBody) }

    suspend fun fetchProfile(userId: String, accessToken: String): JSONObject? {
        val r = get("app_users?id=eq.$userId&select=*", accessToken)
        if (r.code !in 200..299) return null
        val arr = JSONArray(r.body)
        return if (arr.length() > 0) arr.getJSONObject(0) else null
    }

    /** Tehsil-representative scopes, same rule as the web portal (admins: every tehsil/wing pair). */
    suspend fun fetchTrScopes(userId: String, isAdmin: Boolean, accessToken: String): List<TrScope> {
        val path = if (isAdmin) "app_users?select=tehsil,wing&tehsil=not.is.null"
        else "tehsil_representatives?select=tehsil,wing&user_id=eq.$userId"
        val r = get(path, accessToken)
        if (r.code !in 200..299) return emptyList()
        val arr = JSONArray(r.body)
        val seen = LinkedHashSet<String>()
        val out = ArrayList<TrScope>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val t = o.optString("tehsil", "")
            val w = o.optString("wing", "")
            if (t.isEmpty() || w.isEmpty() || o.isNull("tehsil") || o.isNull("wing")) continue
            if (seen.add("$t|$w")) out.add(TrScope(t, w))
        }
        return out
    }

    /** How many rows of [table] the signed-in user is allowed to see (database row-level security applies). */
    suspend fun visibleCount(table: String, column: String, accessToken: String): Result<Long> {
        return try {
            val r = get(
                "$table?select=$column", accessToken,
                mapOf("Prefer" to "count=exact", "Range-Unit" to "items", "Range" to "0-0"),
            )
            if (r.code in 200..299) {
                val n = parseContentRangeTotal(r.headers["content-range"])
                if (n != null) Result.success(n) else Result.failure(Exception("no count returned"))
            } else {
                Result.failure(Exception("HTTP " + r.code))
            }
        } catch (e: NetworkException) {
            Result.failure(e)
        }
    }
}
