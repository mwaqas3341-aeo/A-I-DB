package com.mwaqas.aidb.shell

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mwaqas.aidb.shell.auth.AuthError
import com.mwaqas.aidb.shell.auth.AuthException
import com.mwaqas.aidb.shell.auth.AuthRepository
import com.mwaqas.aidb.shell.auth.UserProfile
import com.mwaqas.aidb.shell.auth.userMessage
import com.mwaqas.aidb.shell.data.DashCard
import com.mwaqas.aidb.shell.data.DashboardApi
import com.mwaqas.aidb.shell.data.DefaultNews
import com.mwaqas.aidb.shell.data.LinkGroups
import com.mwaqas.aidb.shell.data.NewsItem
import com.mwaqas.aidb.shell.data.SchoolSummary
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the Dashboard shows. Each section loads on its own, so one failure never blanks the rest. */
data class DashboardUi(
    val loading: Boolean = true,
    val summary: SchoolSummary? = null,
    val summaryError: String? = null,
    val cards: List<DashCard> = emptyList(),
    val cardsError: String? = null,
    val links: LinkGroups? = null,
    val linksError: String? = null,
    val news: List<NewsItem> = DefaultNews,
)

class DashboardViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AuthRepository.get(app)
    private val _ui = MutableStateFlow(DashboardUi())
    val ui: StateFlow<DashboardUi> = _ui.asStateFlow()

    private var loadedFor: String? = null

    /** Loads once per signed-in user; [force] reloads (Refresh button). */
    fun load(user: UserProfile, force: Boolean = false) {
        if (!force && loadedFor == user.id) return
        loadedFor = user.id
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true)
            val token = try {
                repo.accessToken()
            } catch (e: AuthException) {
                val msg = if (e.kind == AuthError.NETWORK) "You are offline. Connect to the internet to load the Dashboard." else e.kind.userMessage()
                _ui.value = DashboardUi(loading = false, summaryError = msg, cardsError = msg, linksError = msg)
                return@launch
            }
            coroutineScope {
                val summary = async { runCatching { DashboardApi.summary(user, token) } }
                val cards = async { runCatching { DashboardApi.cards(user, token) } }
                val links = async { runCatching { DashboardApi.links(user, token) } }
                val news = async { DashboardApi.news() }
                val s = summary.await()
                val c = cards.await()
                val l = links.await()
                _ui.value = DashboardUi(
                    loading = false,
                    summary = s.getOrNull(),
                    summaryError = s.exceptionOrNull()?.let { friendly(it) },
                    cards = c.getOrDefault(emptyList()),
                    cardsError = c.exceptionOrNull()?.let { friendly(it) },
                    links = l.getOrNull(),
                    linksError = l.exceptionOrNull()?.let { friendly(it) },
                    news = news.await(),
                )
            }
        }
    }

    private fun friendly(e: Throwable): String =
        if (e is com.mwaqas.aidb.shell.auth.NetworkException) "No internet connection." else "Could not load this section. Try Refresh."
}
