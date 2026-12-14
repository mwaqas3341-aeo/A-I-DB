package com.mwaqas.aidb.shell.data

/** The school counts shown on the Dashboard (same breakdown as the web portal). */
data class SchoolSummary(
    val sed: Long,
    val outsourced: Long,
    val pef: Long,
    val piema: Long,
    val privateSchools: Long,
    val academies: Long,
    val privateInactive: Long,
) {
    val total: Long get() = sed + outsourced + pef + piema + privateSchools + academies
}

/** An admin-configured quick-access card (table kpi_cards, module "dashboard"). */
data class DashCard(
    val title: String,
    val description: String,
    val icon: String,
    val color: String,
    val actionType: String,
    val actionValue: String,
    val order: Int,
)

data class LinkItem(val name: String, val url: String)

data class LinkGroups(val important: List<LinkItem>, val official: List<LinkItem>, val team: List<LinkItem>)

data class NewsItem(val text: String, val isNew: Boolean)

/** Only http(s) addresses are ever opened from the app. */
fun isOpenableUrl(url: String): Boolean {
    val u = url.trim().lowercase()
    return u.startsWith("https://") || u.startsWith("http://")
}

/** Same four notes the web portal shows, used until the optional "news" list in config.json is set. */
val DefaultNews: List<NewsItem> = listOf(
    NewsItem("Please update all schools Public & Private data under your jurisdiction.", true),
    NewsItem("Automated process of marking an employee retired on attaining age of 60 years. If your employee is missing check the Retirements menu for verification.", true),
    NewsItem("Please update your data whole staff & verify head teachers working under your jurisdiction.", false),
    NewsItem("Contact support via WhatsApp for any data sync issues.", false),
)
