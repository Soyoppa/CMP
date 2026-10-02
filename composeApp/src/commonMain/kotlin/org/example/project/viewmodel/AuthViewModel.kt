package org.example.project.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.example.project.AppContainer
import org.example.project.auth.SessionRepository
import org.example.project.config.ConfigManager
import org.example.project.util.toUserMessage

enum class AuthMode { SIGN_IN, SIGN_UP }

data class AuthUiState(
    /** Mobile can be used without an account; the web can't. */
    val deviceModeAvailable: Boolean = false,
    /** Mobile welcome step: the choice screen before the email form. Always false on the web. */
    val showChoice: Boolean = deviceModeAvailable,
    /** This phone holds data that signing in will move into the account. */
    val hasDeviceData: Boolean = false,
    val email: String = "",
    val password: String = "",
    val mode: AuthMode = AuthMode.SIGN_IN,
    val isSubmitting: Boolean = false,
    val error: String? = null,
) {
    val canSubmit: Boolean get() = email.isNotBlank() && password.length >= 6 && !isSubmitting
}

sealed interface AuthEvent {
    data object UseWithoutAccountClicked : AuthEvent
    /** From the welcome choice (or an in-app "Sign in" / "Create account" button). */
    data class FormRequested(val mode: AuthMode) : AuthEvent
    data object BackToChoiceClicked : AuthEvent
    data class EmailChanged(val email: String) : AuthEvent
    data class PasswordChanged(val password: String) : AuthEvent
    data object ModeToggled : AuthEvent
    data object SubmitClicked : AuthEvent
}

/** One-off: open the web app in the system browser instead of showing the sign-up form in-app. */
sealed interface AuthEffect {
    data class OpenSignUpOnWeb(val url: String) : AuthEffect
}

/**
 * Drives the welcome screen and the email sign-in / sign-up form (also shown as a sheet when
 * someone using the app without an account adds one). On success [SessionRepository] starts a new
 * session and the App gate swaps screens — so there are no navigation effects here.
 *
 * Cloud sync is a paid, web-only checkout (see `SETUP.md` "Paid cloud sync"): on every platform
 * except the web, "create an account" never opens the native sign-up form — it sends people to
 * the web app instead ([AuthEffect.OpenSignUpOnWeb]), so there is no payment flow embedded in the
 * native apps. "Sign in" is unaffected: an account paid for on the web works everywhere.
 *
 * @param startWithForm skip the welcome choice and open the form in [initialMode].
 */
class AuthViewModel(
    private val repository: SessionRepository = AppContainer.sessionRepository,
    startWithForm: Boolean = false,
    initialMode: AuthMode = AuthMode.SIGN_IN,
) : ViewModel() {

    // A caller that asks to open straight on the sign-up form (e.g. AccountSheet) gets sign-in
    // instead on a platform that redirects sign-up to the web — redirectToWebSignUp() below fires
    // the moment init runs, so nobody ever sees a flash of the (unreachable) native sign-up form.
    private val redirectsSignUp = repository.deviceModeAvailable && initialMode == AuthMode.SIGN_UP

    private val _uiState = MutableStateFlow(
        AuthUiState(
            deviceModeAvailable = repository.deviceModeAvailable,
            showChoice = repository.deviceModeAvailable && !startWithForm,
            mode = if (redirectsSignUp) AuthMode.SIGN_IN else initialMode,
        )
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<AuthEffect>()
    val effects: SharedFlow<AuthEffect> = _effects.asSharedFlow()

    init {
        viewModelScope.launch {
            val hasData = repository.hasDeviceData()
            _uiState.update { it.copy(hasDeviceData = hasData) }
        }
        if (redirectsSignUp) redirectToWebSignUp()
    }

    fun onEvent(event: AuthEvent) {
        when (event) {
            AuthEvent.UseWithoutAccountClicked -> runAuth("Couldn't start.") { repository.useWithoutAccount() }
            is AuthEvent.FormRequested ->
                if (event.mode == AuthMode.SIGN_UP && redirectToWebSignUp()) Unit
                else _uiState.update { it.copy(showChoice = false, mode = event.mode, error = null) }
            AuthEvent.BackToChoiceClicked ->
                _uiState.update { it.copy(showChoice = it.deviceModeAvailable, password = "", error = null) }
            // RFC 5321 max email length; a generous password cap bounds input size.
            is AuthEvent.EmailChanged -> _uiState.update { it.copy(email = event.email.take(254), error = null) }
            is AuthEvent.PasswordChanged -> _uiState.update { it.copy(password = event.password.take(128), error = null) }
            AuthEvent.ModeToggled ->
                if (_uiState.value.mode == AuthMode.SIGN_IN && redirectToWebSignUp()) Unit
                else _uiState.update {
                    it.copy(mode = if (it.mode == AuthMode.SIGN_IN) AuthMode.SIGN_UP else AuthMode.SIGN_IN, error = null)
                }
            AuthEvent.SubmitClicked -> submit()
        }
    }

    /** True (and an effect emitted) when this platform redirects sign-up to the web instead of showing a form. */
    private fun redirectToWebSignUp(): Boolean {
        if (!_uiState.value.deviceModeAvailable) return false // already on the web
        val webAppUrl = ConfigManager.getConfig().webAppUrl.takeIf { it.isNotBlank() } ?: return false
        viewModelScope.launch { _effects.emit(AuthEffect.OpenSignUpOnWeb("$webAppUrl/?mode=signup")) }
        return true
    }

    private fun submit() {
        val current = _uiState.value
        if (!current.canSubmit) return
        runAuth("Authentication failed.") {
            when (current.mode) {
                AuthMode.SIGN_IN -> repository.signIn(current.email, current.password)
                AuthMode.SIGN_UP -> repository.signUp(current.email, current.password)
            }
        }
    }

    private fun runAuth(fallbackError: String, action: suspend () -> Result<Unit>) {
        if (_uiState.value.isSubmitting) return
        _uiState.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            action()
                // Never keep a typed password around once it has been used.
                .onSuccess { _uiState.update { it.copy(isSubmitting = false, password = "") } }
                .onFailure { e -> _uiState.update { it.copy(isSubmitting = false, error = e.toUserMessage(fallbackError)) } }
        }
    }
}
