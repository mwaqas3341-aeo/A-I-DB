package com.mwaqas.aidb.shell.auth

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AuthViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AuthRepository.get(app)

    val state: StateFlow<AuthState> = repo.state

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _checks = MutableStateFlow<List<CheckRow>?>(null)
    val checks: StateFlow<List<CheckRow>?> = _checks.asStateFlow()

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing.asStateFlow()

    init {
        viewModelScope.launch { repo.restore() }
    }

    fun signIn(cnic: String, password: String) {
        if (cnic.isBlank() || password.isEmpty()) {
            _error.value = "Enter your CNIC and password."
            return
        }
        viewModelScope.launch {
            _busy.value = true
            _error.value = null
            try {
                repo.signIn(cnic, password)
            } catch (e: AuthException) {
                _error.value = e.kind.userMessage()
            } catch (e: Exception) {
                _error.value = AuthError.SERVER.userMessage()
            } finally {
                _busy.value = false
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun signOut() {
        viewModelScope.launch {
            repo.signOut()
            _checks.value = null
        }
    }

    fun runSelfTest() {
        if (_testing.value) return
        viewModelScope.launch {
            _testing.value = true
            _checks.value = null
            try {
                _checks.value = repo.selfTest()
            } catch (e: Exception) {
                _checks.value = listOf(CheckRow("Self-test", false, "The test could not finish."))
            } finally {
                _testing.value = false
            }
        }
    }
}
