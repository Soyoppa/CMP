package org.example.project.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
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
import org.example.project.repository.BillingRepository
import org.example.project.util.FormatUtils
import org.example.project.util.toUserMessage

data class PaywallUiState(
    /** "P499", from `BILLING_PRICE_PHP`; blank if that key was never set (dev builds). */
    val priceLabel: String = "",
    val isStartingCheckout: Boolean = false,
    /** True right after returning from checkout, while [PaywallViewModel] polls for the webhook. */
    val isWaitingForPayment: Boolean = false,
    val error: String? = null,
)

sealed interface PaywallEvent {
    data object PayClicked : PaywallEvent
    data object SignOutClicked : PaywallEvent
    data object ErrorShown : PaywallEvent
}

/** One-off: open the PayMongo checkout page. */
sealed interface PaywallEffect {
    data class OpenCheckout(val url: String) : PaywallEffect
}

/**
 * Backs the paywall screen an unpaid account sees instead of the app (see `SETUP.md`
 * "Paid cloud sync"). Starts a PayMongo checkout, then polls [SessionRepository.refreshBilling]
 * while the screen is open — there's no push channel from the webhook back to a specific open
 * app, so this is how "I just paid" turns into "you're in" without the person reopening the app.
 */
class PaywallViewModel(
    private val billing: BillingRepository = AppContainer.billingRepository,
    private val sessionRepository: SessionRepository = AppContainer.sessionRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        PaywallUiState(priceLabel = ConfigManager.getConfig().billingPricePhp.toDoubleOrNull()?.let { FormatUtils.money(it) }.orEmpty())
    )
    val uiState: StateFlow<PaywallUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<PaywallEffect>()
    val effects: SharedFlow<PaywallEffect> = _effects.asSharedFlow()

    fun onEvent(event: PaywallEvent) {
        when (event) {
            PaywallEvent.PayClicked -> startCheckout()
            PaywallEvent.SignOutClicked -> viewModelScope.launch { sessionRepository.signOut() }
            PaywallEvent.ErrorShown -> _uiState.update { it.copy(error = null) }
        }
    }

    private fun startCheckout() {
        if (_uiState.value.isStartingCheckout) return
        _uiState.update { it.copy(isStartingCheckout = true, error = null) }
        viewModelScope.launch {
            billing.startCheckout()
                .onSuccess { url ->
                    _uiState.update { it.copy(isStartingCheckout = false, isWaitingForPayment = true) }
                    _effects.emit(PaywallEffect.OpenCheckout(url))
                    pollForPayment()
                }
                .onFailure { e ->
                    _uiState.update { it.copy(isStartingCheckout = false, error = e.toUserMessage("Couldn't start checkout.")) }
                }
        }
    }

    /** Re-checks billing status every few seconds — stops once paid (the screen is replaced) or the VM is cleared. */
    private fun pollForPayment() {
        viewModelScope.launch {
            while (true) {
                delay(POLL_INTERVAL_MS)
                sessionRepository.refreshBilling()
            }
        }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 4_000L
    }
}
