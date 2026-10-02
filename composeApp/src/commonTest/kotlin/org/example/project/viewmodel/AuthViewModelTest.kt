package org.example.project.viewmodel

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.example.project.auth.AuthProvider
import org.example.project.auth.AuthUser
import org.example.project.auth.Session
import org.example.project.auth.SessionRepository
import org.example.project.config.ConfigManager
import org.example.project.data.billing.BillingStore
import org.example.project.data.device.DeviceData
import org.example.project.data.device.InMemoryDeviceStore
import org.example.project.data.firestore.FirestoreRestClient
import org.example.project.data.settings.AccountDataEraser
import org.example.project.data.sheets.SheetsAccessStore
import org.example.project.util.UserFacingException

/**
 * Cloud sync is a paid, web-only checkout (see `SETUP.md` "Paid cloud sync"): on a platform with
 * device mode (i.e. not the web), creating an account must never open the native sign-up form.
 *
 * Plain (non-`runTest`) tests: everything here runs synchronously under the unconfined
 * [Dispatchers.Main] set in [setUp], so there's no `delay()` or other virtual time to simulate —
 * and crucially, collecting [AuthViewModel.effects] (a `SharedFlow`) needs its subscriber on that
 * *same* dispatcher instance as the emitter (`viewModelScope`); bridging it through a separate
 * `runTest` scheduler deadlocks instead (two independent test schedulers, neither driving the other).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    private object NoopAuth : AuthProvider {
        override suspend fun currentUser(): AuthUser? = null
        override suspend fun signIn(email: String, password: String) = throw UserFacingException("unused")
        override suspend fun signUp(email: String, password: String) = throw UserFacingException("unused")
        override suspend fun signOut() {}
        override suspend fun deleteCurrentUser() {}
        override suspend fun idToken(forceRefresh: Boolean): String? = null
    }

    private fun firestore() = FirestoreRestClient(
        projectId = { "p" },
        idToken = { "t" },
        http = HttpClient(MockEngine { respondError(HttpStatusCode.InternalServerError) }),
    )

    /** [device] non-null makes [SessionRepository.deviceModeAvailable] true, like every non-web target. */
    private fun sessionRepository(device: Boolean) = SessionRepository(
        auth = NoopAuth,
        device = if (device) DeviceData(InMemoryDeviceStore()) else null,
        uploader = null,
        sheetsAccess = SheetsAccessStore(firestore(), gatewayConfigured = { false }),
        billing = BillingStore(firestore()),
        eraser = AccountDataEraser(firestore()),
    )

    /** Collects onto the same (Main) dispatcher [AuthViewModel.effects] emits on — see class doc. */
    private fun collectEffects(vm: AuthViewModel): List<AuthEffect> {
        val collected = mutableListOf<AuthEffect>()
        CoroutineScope(Dispatchers.Main).launch { vm.effects.collect { collected.add(it) } }
        return collected
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        ConfigManager.setConfig(
            ConfigManager.ApiConfiguration(
                sheetSchema = "tracker_1",
                sheetsGatewayUrl = "",
                firebaseApiKey = "key",
                firebaseAuthDomain = "d",
                firebaseProjectId = "p",
                firebaseStorageBucket = "b",
                firebaseMessagingSenderId = "s",
                firebaseAppId = "a",
                geminiModel = "m",
                webAppUrl = "https://treasurer.example",
                billingPricePhp = "499",
            )
        )
    }

    @AfterTest
    fun tearDown() {
        ConfigManager.reset()
        Session.end()
        Dispatchers.resetMain()
    }

    @Test
    fun deviceModeSignUpRedirectsToTheWebInsteadOfShowingTheForm() {
        val vm = AuthViewModel(sessionRepository(device = true))
        val effects = collectEffects(vm)

        vm.onEvent(AuthEvent.FormRequested(AuthMode.SIGN_UP))

        assertEquals(listOf(AuthEffect.OpenSignUpOnWeb("https://treasurer.example/?mode=signup")), effects)
        // The form itself never opens — the welcome choice stays on screen behind the redirect.
        assertEquals(AuthMode.SIGN_IN, vm.uiState.value.mode)
        assertEquals(true, vm.uiState.value.showChoice)
    }

    @Test
    fun deviceModeModeToggleFromSignInAlsoRedirects() {
        val vm = AuthViewModel(sessionRepository(device = true), startWithForm = true)
        val effects = collectEffects(vm)

        vm.onEvent(AuthEvent.ModeToggled)

        assertEquals(listOf(AuthEffect.OpenSignUpOnWeb("https://treasurer.example/?mode=signup")), effects)
        assertEquals(AuthMode.SIGN_IN, vm.uiState.value.mode)
    }

    /**
     * No flash of a broken sign-up form: the redirect fires from `init{}`, before a test could
     * ever attach a collector to catch it — so this only checks the state outcome; the effect's
     * shape is already covered by [deviceModeSignUpRedirectsToTheWebInsteadOfShowingTheForm].
     */
    @Test
    fun openingDirectlyOnSignUpInDeviceModeStaysOnSignIn() {
        val vm = AuthViewModel(sessionRepository(device = true), startWithForm = true, initialMode = AuthMode.SIGN_UP)
        assertEquals(AuthMode.SIGN_IN, vm.uiState.value.mode)
    }

    @Test
    fun theWebShowsTheSignUpFormDirectly() {
        val vm = AuthViewModel(sessionRepository(device = false))
        val effects = collectEffects(vm)

        vm.onEvent(AuthEvent.FormRequested(AuthMode.SIGN_UP))

        assertEquals(AuthMode.SIGN_UP, vm.uiState.value.mode)
        assertEquals(false, vm.uiState.value.showChoice)
        assertEquals(emptyList(), effects)
    }

    /** Without WEB_APP_URL configured (e.g. a dev build), sign-up falls back to the native form. */
    @Test
    fun deviceModeFallsBackToTheFormWhenNoWebAppUrlIsConfigured() {
        ConfigManager.setConfig(ConfigManager.getConfig().copy(webAppUrl = ""))
        val vm = AuthViewModel(sessionRepository(device = true))

        vm.onEvent(AuthEvent.FormRequested(AuthMode.SIGN_UP))

        assertEquals(AuthMode.SIGN_UP, vm.uiState.value.mode)
        assertNull(vm.uiState.value.error)
    }
}
