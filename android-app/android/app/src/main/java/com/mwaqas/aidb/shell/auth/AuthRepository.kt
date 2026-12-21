package com.mwaqas.aidb.shell.auth

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sign-in, session restore, token refresh and sign-out for the native app.
 * It uses the same Supabase login as the web portal (CNIC -> login email -> password), keeps the
 * session encrypted on the phone, and refreshes the access token shortly before it expires.
 */
class AuthRepository private constructor(context: Context) {

    companion object {
        @Volatile private var instance: AuthRepository? = null

        fun get(context: Context): AuthRepository =
            instance ?: synchronized(this) {
                instance ?: AuthRepository(context.applicationContext).also { instance = it }
            }

        private const val K_SESSION = "session"
        private const val K_PROFILE = "profile"
        private const val REFRESH_MARGIN_SEC = 120L
    }

    private val store = SecureStore(context)
    private val lock = Mutex()
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private var session: Session? = null
    private var profile: UserProfile? = null
    private var restored = false

    /** Called once when the app opens: brings back a saved session, like the web portal does. */
    suspend fun restore() {
        if (restored) return
        restored = true
        val s = store.get(K_SESSION)
        val p = store.get(K_PROFILE)
        if (s == null || p == null) {
            _state.value = AuthState.SignedOut()
            return
        }
        val user: UserProfile
        try {
            session = Codec.decodeSession(s)
            user = Codec.decodeProfile(p)
            profile = user
        } catch (e: Exception) {
            signOutLocal(null)
            return
        }
        try {
            ensureFresh(false)
            _state.value = AuthState.SignedIn(user, offline = false)
            refreshProfileQuietly()
        } catch (e: AuthException) {
            if (e.kind == AuthError.SESSION_EXPIRED) {
                signOutLocal(AuthError.SESSION_EXPIRED.userMessage())
            } else {
                // offline or a server hiccup: trust the saved profile rather than lock someone out
                _state.value = AuthState.SignedIn(user, offline = e.kind == AuthError.NETWORK)
            }
        }
    }

    suspend fun signIn(cnicInput: String, password: String) {
        val cnic = cnicInput.trim()
        try {
            val email = AuthApi.loginEmail(cnic) ?: throw AuthException(AuthError.CNIC_NOT_FOUND, "cnic not found")
            val (sess, userId) = AuthApi.signIn(email, password)
            val row = AuthApi.fetchProfile(userId, sess.accessToken) ?: throw AuthException(AuthError.PROFILE, "no profile")
            val isAdmin = row.optString("role", "").equals("admin", ignoreCase = true)
            val tr = AuthApi.fetchTrScopes(userId, isAdmin, sess.accessToken)
            val user = Codec.profileFromRow(row, tr)
            lock.withLock {
                session = sess
                profile = user
                store.put(K_SESSION, Codec.encodeSession(sess))
                store.put(K_PROFILE, Codec.encodeProfile(user))
            }
            _state.value = AuthState.SignedIn(user, offline = false)
        } catch (e: NetworkException) {
            throw AuthException(AuthError.NETWORK, "offline")
        }
    }

    suspend fun signOut() {
        val token = session?.accessToken
        if (token != null) AuthApi.logout(token)
        signOutLocal(null)
    }

    private fun signOutLocal(message: String?) {
        session = null
        profile = null
        store.clear()
        _state.value = AuthState.SignedOut(message)
    }

    /** Refreshes the access token when it is close to expiring (or when [force] is set). */
    private suspend fun ensureFresh(force: Boolean) {
        lock.withLock {
            val s = session ?: throw AuthException(AuthError.SESSION_EXPIRED, "no session")
            if (!force && s.secondsLeft() > REFRESH_MARGIN_SEC) return
            val fresh = try {
                AuthApi.refresh(s.refreshToken)
            } catch (e: NetworkException) {
                throw AuthException(AuthError.NETWORK, "offline")
            }
            session = fresh
            store.put(K_SESSION, Codec.encodeSession(fresh))
        }
    }

    /** A valid access token for a backend call. Signs the user out if the session can no longer be renewed. */
    suspend fun accessToken(): String {
        try {
            ensureFresh(false)
        } catch (e: AuthException) {
            if (e.kind == AuthError.SESSION_EXPIRED) signOutLocal(AuthError.SESSION_EXPIRED.userMessage())
            throw e
        }
        return session?.accessToken ?: throw AuthException(AuthError.SESSION_EXPIRED, "no session")
    }

    /** Re-reads the signed-in user's profile (after the user edits it) so every screen shows the new values. */
    suspend fun refreshProfile() = refreshProfileQuietly()

    private suspend fun refreshProfileQuietly() {
        try {
            val u = profile ?: return
            val token = accessToken()
            val row = AuthApi.fetchProfile(u.id, token) ?: return
            val isAdmin = row.optString("role", "").equals("admin", ignoreCase = true)
            val tr = AuthApi.fetchTrScopes(u.id, isAdmin, token)
            val fresh = Codec.profileFromRow(row, tr)
            profile = fresh
            store.put(K_PROFILE, Codec.encodeProfile(fresh))
            _state.value = AuthState.SignedIn(fresh, offline = false)
        } catch (e: Exception) {
            // keep the saved profile
        }
    }

    /** Connection self-test shown in the app: proves sign-in, refresh, profile and row-level security work. */
    suspend fun selfTest(): List<CheckRow> {
        val rows = ArrayList<CheckRow>()
        val user = profile
        if (user == null || session == null) return listOf(CheckRow("Session", false, "Not signed in"))
        rows.add(CheckRow("Saved session (encrypted)", true, "Signed in as " + user.name))

        try {
            ensureFresh(true)
            rows.add(CheckRow("Token refresh", true, "New token valid for about " + ((session?.secondsLeft() ?: 0) / 60) + " min"))
        } catch (e: AuthException) {
            rows.add(CheckRow("Token refresh", false, e.kind.userMessage()))
            return rows
        }

        val token = try {
            accessToken()
        } catch (e: AuthException) {
            rows.add(CheckRow("Access token", false, e.kind.userMessage()))
            return rows
        }

        val row = try { AuthApi.fetchProfile(user.id, token) } catch (e: Exception) { null }
        rows.add(
            CheckRow(
                "Profile (app_users)", row != null,
                if (row != null) "Role " + user.role + (if (user.markaz != null) ", " + user.markaz else "") else "Could not read your profile",
            ),
        )
        rows.add(
            CheckRow(
                "Role rules", true,
                "Admin: " + user.isAdmin + ", AEO user: " + user.isAeo + ", tehsil scopes: " + user.trScopes.size,
            ),
        )

        val tables = listOf(
            "public_schools" to "emis", "private_schools" to "unique_id", "app_users" to "id",
            "kpi_cards" to "*", "links_apps" to "*", "visit_planners" to "*",
        )
        for ((table, col) in tables) {
            val r = AuthApi.visibleCount(table, col, token)
            rows.add(
                CheckRow(
                    "Can read " + table, r.isSuccess,
                    if (r.isSuccess) r.getOrNull().toString() + " rows visible to you" else "Blocked or unavailable (" + (r.exceptionOrNull()?.message ?: "error") + ")",
                ),
            )
        }
        return rows
    }
}
