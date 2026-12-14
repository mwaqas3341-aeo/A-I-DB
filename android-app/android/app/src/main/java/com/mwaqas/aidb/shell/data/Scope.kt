package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.UserProfile

/** One database row as plain text values (missing or null columns are null). */
typealias Row = Map<String, String?>

private data class Group(val district: String, val wing: String, val tehsil: String, val markaz: String)

/**
 * Who may see what. These are direct ports of the web portal's rules
 * (_buildUserSchoolFilter in api.js and _isScopedItemVisibleToCurrentUser in index.js), so the
 * native app shows exactly the same schools, cards and links as the website. The database's
 * row-level security remains the real protection; this only matches the portal's own narrowing.
 */
object Scope {

    private fun String?.t(): String = (this ?: "").trim()

    /** Extra scope (a second set of areas or schools) assigned on top of the user's own posting. */
    fun hasExtraScope(u: UserProfile): Boolean =
        !u.isAdmin && u.scopeType.t().isNotEmpty() && u.scopeValue.t().isNotEmpty()

    /**
     * The test a school row must pass for this user, or null meaning "show everything" (administrators).
     * [idKey] is "emis", "emis_code" or "unique_id", used only for the exact-schools scope.
     */
    fun schoolFilter(u: UserProfile, idKey: String): ((Row) -> Boolean)? {
        if (u.isAdmin) return null

        val primary = Group(u.district.t(), u.wing.t(), u.tehsil.t(), u.markaz.t())
        val scopeType = u.scopeType.t()
        val tags = u.scopeValue.t().split(',').map { it.trim() }.filter { it.isNotEmpty() }

        val groups = ArrayList<Group>()
        if (primary.district.isNotEmpty() || primary.wing.isNotEmpty() || primary.tehsil.isNotEmpty() || primary.markaz.isNotEmpty()) {
            groups.add(primary)
        }
        if (tags.isNotEmpty()) {
            when (scopeType) {
                "Markaz" -> tags.forEach { groups.add(Group(primary.district, primary.wing, primary.tehsil, it)) }
                "Tehsil" -> tags.forEach { pair ->
                    val parts = pair.split(':').map { it.trim() }
                    val tehsil = parts.getOrElse(0) { "" }
                    val wing = parts.getOrElse(1) { "" }
                    if (tehsil.isNotEmpty()) groups.add(Group("", wing, tehsil, ""))
                }
                "Wing" -> tags.forEach { pair ->
                    val parts = pair.split(':').map { it.trim() }
                    val district = parts.getOrElse(0) { "" }
                    val wing = parts.getOrElse(1) { "" }
                    if (district.isNotEmpty() || wing.isNotEmpty()) groups.add(Group(district, wing, "", ""))
                }
                "District" -> tags.forEach { groups.add(Group(it, "", "", "")) }
            }
        }
        val schoolIds: Set<String>? = if (scopeType == "Schools") tags.map { it.lowercase() }.toSet() else null

        return fun(row: Row): Boolean {
            val id = row[idKey]
            if (schoolIds != null && id != null && id.isNotEmpty() && schoolIds.contains(id.trim().lowercase())) return true
            return groups.any { g ->
                (g.district.isEmpty() || row["district"] == g.district) &&
                    // tables without a wing (private schools) treat the wing as "not applicable"
                    (g.wing.isEmpty() || row["wing"] == null || row["wing"] == g.wing) &&
                    (g.tehsil.isEmpty() || row["tehsil"] == g.tehsil) &&
                    (g.markaz.isEmpty() || row["markaz_name"] == g.markaz)
            }
        }
    }

    private fun userField(u: UserProfile, key: String): String = when (key) {
        "district" -> u.district.t()
        "wing" -> u.wing.t()
        "tehsil" -> u.tehsil.t()
        "markaz" -> u.markaz.t()
        else -> ""
    }

    /**
     * Whether a dashboard card or link marked for an area is shown to this user. "All" shows to
     * everyone, administrators see everything, and area-limited items must match the user's own area.
     */
    fun isItemVisible(
        u: UserProfile,
        scopeType: String?,
        district: String?,
        wing: String?,
        tehsil: String?,
        markaz: String?,
        legacyValue: String? = null,
    ): Boolean {
        val type = scopeType.t().ifEmpty { "All" }
        if (type == "All") return true
        if (u.isAdmin) return true

        val hierarchy = listOf("district" to district.t(), "wing" to wing.t(), "tehsil" to tehsil.t(), "markaz" to markaz.t())
            .filter { it.second.isNotEmpty() }
        if (hierarchy.isNotEmpty()) return hierarchy.all { (key, value) -> userField(u, key) == value }

        // older rows saved before the area hierarchy existed
        val value = legacyValue.t()
        if (value.isEmpty()) return true
        val field = when (type) {
            "District" -> "district"
            "Wing" -> "wing"
            "Tehsil" -> "tehsil"
            "Markaz" -> "markaz"
            else -> return true
        }
        return userField(u, field) == value
    }
}
