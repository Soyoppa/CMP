package org.example.project.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.example.project.AppContainer
import org.example.project.SessionGraph
import org.example.project.auth.AppUser
import org.example.project.auth.SessionRepository
import org.example.project.data.sheets.SheetsGatewayClient
import org.example.project.model.BudgetCycle
import org.example.project.util.toUserMessage

enum class DiagnosticKind { IDLE, SUCCESS, WARNING, ERROR }

data class DiagnosticResult(val kind: DiagnosticKind, val message: String) {
    companion object {
        val Idle = DiagnosticResult(DiagnosticKind.IDLE, "Not tested yet")
    }
}

data class SettingsUiState(
    /** Null when using the app without an account (data on this phone only). */
    val email: String? = null,
    val hasAccount: Boolean = false,
    /** How often the user budgets — the Settings toggle. */
    val budgetCycle: BudgetCycle = BudgetCycle.CUT_OFF,
    val isSwitchingCycle: Boolean = false,
    val expenseCategoryCount: Int = 0,
    val incomeCategoryCount: Int = 0,
    val paymentModeCount: Int = 0,
    /** Developer-only: this account's transactions are mirrored into the household sheet. */
    val sheetsGranted: Boolean = false,
    val isSyncingSheet: Boolean = false,
    val syncResult: DiagnosticResult = DiagnosticResult.Idle,
    /** Waiting for the user to confirm wiping the phone's data. */
    val confirmErase: Boolean = false,
    val isErasing: Boolean = false,
    val error: String? = null,
)

sealed interface SettingsEvent {
    data class BudgetCycleSelected(val cycle: BudgetCycle) : SettingsEvent
    data object SignOutClicked : SettingsEvent
    data object EraseClicked : SettingsEvent
    data object EraseConfirmed : SettingsEvent
    data object EraseDismissed : SettingsEvent
    data object SyncSheetClicked : SettingsEvent
    data object ErrorShown : SettingsEvent
}

/**
 * Settings: the session (account or this-phone-only), counts for the list editors, the
 * developer-only household-sheet sync trigger, and wiping the phone's data.
 */
class SettingsViewModel(
    private val sessionRepository: SessionRepository = AppContainer.sessionRepository,
    private val session: SessionGraph = AppContainer.session(),
    private val sheetsGateway: SheetsGatewayClient = AppContainer.sheetsGatewayClient,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        when (val user = session.user) {
            AppUser.Device -> SettingsUiState()
            is AppUser.Account -> SettingsUiState(
                email = user.email,
                hasAccount = true,
                sheetsGranted = user.sheets.granted,
            )
        }
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { session.config.ensureLoaded() }
        viewModelScope.launch {
            session.config.state.collect { configState ->
                val config = configState.config
                _uiState.update {
                    it.copy(
                        budgetCycle = config.cycle,
                        expenseCategoryCount = config.expenseCategories.size,
                        incomeCategoryCount = config.incomeCategories.size,
                        paymentModeCount = config.paymentModes.size,
                    )
                }
            }
        }
    }

    fun onEvent(event: SettingsEvent) {
        when (event) {
            is SettingsEvent.BudgetCycleSelected -> selectCycle(event.cycle)
            SettingsEvent.SignOutClicked -> viewModelScope.launch { sessionRepository.signOut() }
            SettingsEvent.EraseClicked -> _uiState.update { it.copy(confirmErase = true) }
            SettingsEvent.EraseDismissed -> _uiState.update { it.copy(confirmErase = false) }
            SettingsEvent.EraseConfirmed -> erase()
            SettingsEvent.SyncSheetClicked -> syncSheet()
            SettingsEvent.ErrorShown -> _uiState.update { it.copy(error = null) }
        }
    }

    private fun selectCycle(cycle: BudgetCycle) {
        if (_uiState.value.isSwitchingCycle || cycle == _uiState.value.budgetCycle) return
        // Optimistic: the toggle moves at once, and the config flow confirms it (or puts it back).
        _uiState.update { it.copy(budgetCycle = cycle, isSwitchingCycle = true) }
        viewModelScope.launch {
            val result = session.config.setCycle(cycle)
            _uiState.update { state ->
                if (result.isSuccess) state.copy(isSwitchingCycle = false)
                else state.copy(
                    isSwitchingCycle = false,
                    budgetCycle = session.config.config.cycle,
                    error = result.exceptionOrNull()?.toUserMessage("Couldn't change how you budget."),
                )
            }
        }
    }

    private fun erase() {
        if (_uiState.value.isErasing) return
        _uiState.update { it.copy(isErasing = true) }
        viewModelScope.launch {
            // Success ends the session, which disposes this screen; only failures come back here.
            sessionRepository.eraseDeviceData().onFailure { e ->
                _uiState.update {
                    it.copy(isErasing = false, confirmErase = false, error = e.toUserMessage("Couldn't erase the data on this phone."))
                }
            }
        }
    }

    /**
     * Pulls every granted account's Firestore ledger into the household sheet right now, instead
     * of waiting for the gateway's own 6-hourly trigger.
     */
    private fun syncSheet() {
        if (_uiState.value.isSyncingSheet || !_uiState.value.sheetsGranted) return
        _uiState.update { it.copy(isSyncingSheet = true) }
        viewModelScope.launch {
            val result = try {
                val sync = sheetsGateway.forceSync()
                DiagnosticResult(DiagnosticKind.SUCCESS, "Synced ${sync.rowsSynced} rows.")
            } catch (e: Exception) {
                DiagnosticResult(DiagnosticKind.ERROR, e.toUserMessage("Sync failed. Check your connection and try again."))
            }
            _uiState.update { it.copy(isSyncingSheet = false, syncResult = result) }
        }
    }
}
