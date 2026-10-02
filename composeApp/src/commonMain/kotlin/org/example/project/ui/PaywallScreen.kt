package org.example.project.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinproject.composeapp.generated.resources.Res
import kotlinproject.composeapp.generated.resources.app_logo
import org.example.project.auth.AppUser
import org.example.project.ui.components.BounceSurface
import org.example.project.ui.theme.AppShapes
import org.example.project.util.UrlOpener
import org.example.project.viewmodel.PaywallEffect
import org.example.project.viewmodel.PaywallEvent
import org.example.project.viewmodel.PaywallViewModel
import org.example.project.viewmodel.createPaywallViewModel
import org.jetbrains.compose.resources.painterResource

/**
 * Shown instead of the app for a signed-in account that hasn't paid for cloud sync
 * ([AppUser.Account.isEntitled] false) — see `SETUP.md` "Paid cloud sync". A one-time payment on
 * PayMongo (GCash, Maya, cards); the screen polls for the webhook flipping the account entitled
 * while it's open, so coming back from checkout unlocks the app without a manual refresh.
 */
@Composable
fun PaywallScreen(
    user: AppUser.Account,
    modifier: Modifier = Modifier,
    viewModel: PaywallViewModel = createPaywallViewModel(),
) {
    val state by viewModel.uiState.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is PaywallEffect.OpenCheckout -> UrlOpener.open(effect.url)
            }
        }
    }

    state.error?.let { error ->
        LaunchedEffect(error) { viewModel.onEvent(PaywallEvent.ErrorShown) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(AppShapes.pill)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(Res.drawable.app_logo),
                    contentDescription = null,
                    modifier = Modifier.size(34.dp),
                )
            }
            Text(
                text = "One-time unlock for cloud sync",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "${user.email ?: "This account"} is signed in but hasn't paid for cloud sync yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.card)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BenefitLine("Your transactions, lists and budgets sync across every device")
                BenefitLine("Backed up — a lost or reset phone never loses your data")
                BenefitLine("Pay once. No subscription, no recurring charge")
            }

            if (state.priceLabel.isNotBlank()) {
                Text(
                    text = "${state.priceLabel} one-time",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            PrimaryButton(
                label = if (state.isWaitingForPayment) "Waiting for payment…" else "Pay with GCash, Maya or card",
                enabled = !state.isStartingCheckout,
                loading = state.isStartingCheckout,
                onClick = { viewModel.onEvent(PaywallEvent.PayClicked) },
            )

            AnimatedVisibility(visible = state.isWaitingForPayment, enter = fadeIn(), exit = fadeOut()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Finished paying? This unlocks automatically — no need to reopen the app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    BounceSurface(
                        onClick = { viewModel.onEvent(PaywallEvent.PayClicked) },
                        shape = AppShapes.pill,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Text(
                            text = "Open checkout again",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "Sign out",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(AppShapes.pill)
                    .clickable { viewModel.onEvent(PaywallEvent.SignOutClicked) }
                    .padding(horizontal = 8.dp, vertical = 14.dp),
            )
        }
    }
}

@Composable
private fun BenefitLine(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(6.dp)
                .clip(AppShapes.pill)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun PrimaryButton(label: String, enabled: Boolean, loading: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    BounceSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        enabled = enabled,
        shape = AppShapes.field,
        color = if (enabled) primary else primary.copy(alpha = 0.4f),
        contentPadding = PaddingValues(0.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimary)
        }
    }
}
