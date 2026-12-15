package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.Backend
import com.mwaqas.aidb.shell.auth.Http
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.auth.parseContentRangeTotal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Read-only Dashboard data, loaded as the signed-in user (database row-level security applies). */
object DashboardApi {

    private const val PAGE = 1000

    internal fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    private fun JSONObject.s(name: String): String? = if (!has(name) || isNull(name)) null else optString(name)

    private fun failure(code: Int): Exception = Exception("HTTP $code")

    // ── school counts ──────────────────────────────────────────────────────────

    /** Primary-posting filters for people without extra scope (same as the web portal's fast path). */
    internal fun postingFilters(u: UserProfile, withWing: Boolean): List<String> {
        if (u.isAdmin) return emptyList()
        val out = ArrayList<String>()
        val d = (u.district ?: "").trim()
        val w = (u.wing ?: "").trim()
        val t = (u.tehsil ?: "").trim()
        val m = (u.markaz ?: "").trim()
        if (d.isNotEmpty()) out.add("district=eq." + enc(d))
        if (withWing && w.isNotEmpty()) out.add("wing=eq." + enc(w))
        if (t.isNotEmpty()) out.add("tehsil=eq." + enc(t))
        if (m.isNotEmpty()) out.add("markaz_name=eq." + enc(m))
        return out
    }

    private suspend fun count(table: String, filters: List<String>, token: String): Long {
        val q = (listOf("select=*") + filters).joinToString("&")
        val r = AuthApi.get("$table?$q", token, mapOf("Prefer" to "count=exact", "Range-Unit" to "items", "Range" to "0-0"))
        if (r.code !in 200..299) throw failure(r.code)
        return parseContentRangeTotal(r.headers["content-range"]) ?: throw Exception("no count returned")
    }

    /** Every row of a table (a page at a time), keeping only the listed columns. */
    private suspend fun fetchAll(table: String, columns: String, token: String): List<Row> {
        val cols = columns.split(',')
        val out = ArrayList<Row>()
        var from = 0
        while (true) {
            val r = AuthApi.get(
                "$table?select=$columns", token,
                mapOf("Range-Unit" to "items", "Range" to "$from-${from + PAGE - 1}"),
            )
            if (r.code !in 200..299) throw failure(r.code)
            val arr = JSONArray(r.body)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val row = HashMap<String, String?>()
                for (c in cols) row[c] = o.s(c)
                out.add(row)
            }
            if (arr.length() < PAGE) break
            from += PAGE
        }
        return out
    }

    suspend fun summary(u: UserProfile, token: String): SchoolSummary = coroutineScope {
        if (!Scope.hasExtraScope(u)) {
            val pub = postingFilters(u, true)
            val priv = postingFilters(u, false)
            val active = "status=eq.Active"
            val sed = async { count("public_schools", listOf(active) + pub, token) }
            val outs = async { count("public_schools", listOf("status=eq." + enc("Out Sourced")) + pub, token) }
            val pef = async { count("pef_schools", listOf(active) + pub, token) }
            val piema = async { count("piema_schools", listOf(active) + pub, token) }
            val privS = async { count("private_schools", listOf(active, "school_category=neq.Academy") + priv, token) }
            val acad = async { count("private_schools", listOf(active, "school_category=eq.Academy") + priv, token) }
            val inact = async { count("private_schools", listOf("status=eq.Inactive") + priv, token) }
            SchoolSummary(sed.await(), outs.await(), pef.await(), piema.await(), privS.await(), acad.await(), inact.await())
        } else {
            // extra areas or schools cannot be written as simple filters: fetch the rows and filter here
            val pubRows = async { fetchAll("public_schools", "emis,district,wing,tehsil,markaz_name,status", token) }
            val pefRows = async { fetchAll("pef_schools", "emis_code,district,wing,tehsil,markaz_name,status", token) }
            val piemaRows = async { fetchAll("piema_schools", "emis_code,district,wing,tehsil,markaz_name,status", token) }
            val privRows = async { fetchAll("private_schools", "unique_id,district,tehsil,markaz_name,status,school_category", token) }
            val fPub = Scope.schoolFilter(u, "emis")!!
            val fAlt = Scope.schoolFilter(u, "emis_code")!!
            val fPriv = Scope.schoolFilter(u, "unique_id")!!
            val pub = pubRows.await().filter(fPub)
            val pefV = pefRows.await().filter(fAlt)
            val piemaV = piemaRows.await().filter(fAlt)
            val privV = privRows.await().filter(fPriv)
            SchoolSummary(
                sed = pub.count { it["status"] == "Active" }.toLong(),
                outsourced = pub.count { it["status"] == "Out Sourced" }.toLong(),
                pef = pefV.count { it["status"] == "Active" }.toLong(),
                piema = piemaV.count { it["status"] == "Active" }.toLong(),
                privateSchools = privV.count { it["status"] == "Active" && it["school_category"] != "Academy" }.toLong(),
                academies = privV.count { it["status"] == "Active" && it["school_category"] == "Academy" }.toLong(),
                privateInactive = privV.count { it["status"] == "Inactive" }.toLong(),
            )
        }
    }

    // ── quick-access cards ─────────────────────────────────────────────────────

    suspend fun cards(u: UserProfile, token: String): List<DashCard> {
        // Dy DEO / DEO / CEO style users do not get the quick-access section (as in the web portal)
        if (u.isNonAeo) return emptyList()
        val r = AuthApi.get("kpi_cards?select=*&active=eq.true&order=display_order.asc", token)
        if (r.code !in 200..299) throw failure(r.code)
        val arr = JSONArray(r.body)
        val out = ArrayList<DashCard>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val module = (o.s("module") ?: "").ifBlank { "dashboard" }
            if (module != "dashboard") continue
            val visible = Scope.isItemVisible(
                u, o.s("jurisdiction_scope_type"), o.s("scope_district"), o.s("scope_wing"),
                o.s("scope_tehsil"), o.s("scope_markaz"), o.s("jurisdiction_scope_value"),
            )
            if (!visible) continue
            out.add(
                DashCard(
                    title = o.s("card_title") ?: "",
                    description = o.s("card_description") ?: "",
                    icon = o.s("card_icon") ?: "",
                    color = o.s("card_color") ?: "",
                    actionType = (o.s("action_type") ?: "module").ifBlank { "module" },
                    actionValue = o.s("action_value") ?: "",
                    order = o.s("display_order")?.toIntOrNull() ?: 99,
                ),
            )
        }
        return out.sortedBy { it.order }
    }

    // ── important links and apps ───────────────────────────────────────────────

    suspend fun links(u: UserProfile, token: String): LinkGroups {
        val r = AuthApi.get("links_apps?select=*", token)
        if (r.code !in 200..299) throw failure(r.code)
        val arr = JSONArray(r.body)
        val important = ArrayList<LinkItem>()
        val official = ArrayList<LinkItem>()
        val team = ArrayList<LinkItem>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val visible = Scope.isItemVisible(
                u, o.s("visibility_scope_type"), o.s("scope_district"), o.s("scope_wing"),
                o.s("scope_tehsil"), o.s("scope_markaz"),
            )
            if (!visible) continue
            val linkName = o.s("link_name") ?: ""
            val linkUrl = o.s("link_url") ?: ""
            val appName = o.s("app_name") ?: ""
            val appUrl = o.s("app_url") ?: ""
            val linkCat = o.s("link_category") ?: ""
            val appCat = o.s("app_category") ?: ""
            if ((linkCat == "Important Link" || linkName.isNotEmpty()) && linkName.isNotEmpty() && linkUrl.isNotEmpty()) {
                important.add(LinkItem(linkName, linkUrl))
            }
            if ((appCat == "Official/Departmental" || (appCat.isEmpty() && appName.isNotEmpty())) && appName.isNotEmpty() && appUrl.isNotEmpty()) {
                official.add(LinkItem(appName, appUrl))
            }
            if (appCat == "By Team AEOs" && appName.isNotEmpty() && appUrl.isNotEmpty()) {
                team.add(LinkItem(appName, appUrl))
            }
        }
        return LinkGroups(important, official, team)
    }

    // ── news (editable in app-update/config.json, no rebuild) ──────────────────

    suspend fun news(): List<NewsItem> = withContext(Dispatchers.IO) {
        try {
            val r = Http.request("GET", Backend.SITE + "app-update/config.json?t=" + System.currentTimeMillis(), mapOf("Accept" to "application/json"), null, 10000)
            if (r.code !in 200..299) return@withContext DefaultNews
            val arr = JSONObject(r.body).optJSONArray("news") ?: return@withContext DefaultNews
            val out = ArrayList<NewsItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val text = o.s("text") ?: continue
                if (text.isNotBlank()) out.add(NewsItem(text, o.optBoolean("isNew", false)))
            }
            if (out.isEmpty()) DefaultNews else out
        } catch (e: Exception) {
            DefaultNews
        }
    }
}
