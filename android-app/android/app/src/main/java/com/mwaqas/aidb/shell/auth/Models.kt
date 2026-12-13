package com.mwaqas.aidb.shell.auth

/** Tokens for the signed-in user. Never logged. */
data class Session(val accessToken: String, val refreshToken: String, val expiresAtSec: Long) {
    fun secondsLeft(nowSec: Long = System.currentTimeMillis() / 1000): Long = expiresAtSec - nowSec
}

data class TrScope(val tehsil: String, val wing: String)

/**
 * The signed-in user, built from the app_users row exactly like the web portal's login does
 * (same fields, same role rules). [raw] keeps the whole row so later modules lose nothing.
 */
data class UserProfile(
    val id: String,
    val name: String,
    val cnic: String,
    val role: String,
    val markaz: String?,
    val district: String?,
    val wing: String?,
    val tehsil: String?,
    val designation: String?,
    val cellNo: String?,
    val email: String?,
    val personalNo: String?,
    val isAeo: Boolean,
    val scopeType: String?,
    val scopeValue: String?,
    val accessType: String?,
    val trScopes: List<TrScope>,
    val raw: String,
) {
    /** Same rule as the web portal: role "admin" (any letter case). */
    val isAdmin: Boolean get() = role.equals("admin", ignoreCase = true)

    /** Same rule as the web portal: Dy DEO / DEO / CEO style users see School Management only. */
    val isNonAeo: Boolean get() = !isAdmin && !isAeo
}

sealed interface AuthState {
    data object Loading : AuthState
    data class SignedOut(val message: String? = null) : AuthState
    data class SignedIn(val user: UserProfile, val offline: Boolean = false) : AuthState
}

enum class AuthError { CNIC_NOT_FOUND, INVALID_CREDENTIALS, NETWORK, SESSION_EXPIRED, PROFILE, SERVER }

class AuthException(val kind: AuthError, message: String) : Exception(message)

/** One line of the connection self-test. */
data class CheckRow(val name: String, val ok: Boolean, val detail: String)

/** User-facing wording for each error (kept in one place, plan section 12). */
fun AuthError.userMessage(): String = when (this) {
    AuthError.CNIC_NOT_FOUND -> "CNIC not found. Please check and try again."
    AuthError.INVALID_CREDENTIALS -> "Invalid CNIC or password."
    AuthError.NETWORK -> "No internet connection. Please check your network and try again."
    AuthError.SESSION_EXPIRED -> "Your session expired. Please sign in again."
    AuthError.PROFILE -> "Signed in, but your profile could not be loaded. Please try again."
    AuthError.SERVER -> "The server had a problem. Please try again in a moment."
}

// Reads the total from a PostgREST Content-Range header such as 0-0/1234 (or star/0 when nothing matches).
fun parseContentRangeTotal(header: String?): Long? {
    if (header == null) return null
    val slash = header.lastIndexOf('/')
    if (slash < 0) return null
    return header.substring(slash + 1).trim().toLongOrNull()
}
