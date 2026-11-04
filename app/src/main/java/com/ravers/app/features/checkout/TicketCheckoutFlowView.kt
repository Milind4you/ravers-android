package com.ravers.app.features.checkout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalPayments
import com.ravers.app.app.LocalVault
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import java.util.UUID

@Composable
fun TicketCheckoutFlowView(event: Event, tiers: List<Pass>, onFinish: () -> Unit, onCompleted: () -> Unit) {
    val vault = LocalVault.current
    val payments = LocalPayments.current
    val scope = rememberCoroutineScope()
    var selectedTierID by rememberSaveable { mutableStateOf(tiers.firstOrNull()?.id ?: "") }
    var selectedMethodID by rememberSaveable { mutableStateOf<String?>(null) }
    var paymentDraft by remember { mutableStateOf(PaymentMethodDraft()) }
    val requestID = rememberSaveable { UUID.randomUUID().toString().uppercase() }
    var isBooking by rememberSaveable { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var ticket by remember { mutableStateOf<Ticket?>(null) }
    val selectedTier = tiers.firstOrNull { it.id == selectedTierID }
    val price = Fmt.rupees(selectedTier?.price ?: 0)

    ticket?.let { saved ->
        BackHandler(onBack = onCompleted)
        Column(
            Modifier.fillMaxSize().background(Rv.Background),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.weight(1f).statusBarsPadding().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterVertically),
            ) {
                Icon(RvIcons.of("ticket.fill"), null, tint = Rv.Red, modifier = Modifier.size(64.dp))
                Text("BOOKING SAVED", style = RvFont.system(28, FontWeight.Bold), color = Rv.Text)
                Text(
                    "Payment is pending. Your booking and chosen payment preference are saved in your account.",
                    textAlign = TextAlign.Center, color = Rv.TextMuted,
                )
                SelectionContainer {
                    Text("Booking reference: ${saved.id}", style = RvFont.system(12, mono = true, weight = FontWeight.Normal), color = Rv.TextMuted)
                }
                saved.paymentMethod?.let { method ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of(if (method == "card") "creditcard" else "indianrupeesign.circle"), null, tint = Rv.Text)
                        Text(if (method == "card") "Card preference saved" else "UPI preference saved", style = RvFont.system(15), color = Rv.Text)
                    }
                }
            }
            CheckoutBottomButton("VIEW MY PASS", true, onCompleted)
        }
        return
    }

    BackHandler { if (!isBooking) onFinish() }
    val enabled = !isBooking && !vault.isBusy && !payments.isBusy && selectedTier != null &&
        paymentIsValid(payments.methods, selectedMethodID, paymentDraft) && event.date > Clock.System.now()
    CheckoutScaffold(
        bottom = {
            CheckoutBottomButton(if (isBooking) "SAVING BOOKING…" else "BOOK PASS · $price", enabled) {
                val tier = selectedTier ?: return@CheckoutBottomButton
                if (isBooking || event.date <= Clock.System.now()) return@CheckoutBottomButton
                isBooking = true
                errorMessage = null
                scope.launch {
                    try {
                        val method = payments.resolve(selectedMethodID, paymentDraft)
                        selectedMethodID = method.id
                        ticket = vault.bookTicket(requestID, event, tier, method.id)
                    } catch (e: Exception) {
                        errorMessage = e.message
                    } finally {
                        isBooking = false
                    }
                }
            }
        },
    ) {
        CheckoutHeader("TICKET PAYMENT", 2) { if (!isBooking) onFinish() }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(RvIcons.of("ticket.fill"), null, tint = Rv.Red, modifier = Modifier.size(36.dp))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(event.name, style = RvFont.system(20, FontWeight.Bold), color = Rv.Text)
                Text(event.venue, style = RvFont.system(15), color = Rv.TextMuted)
                Text(Fmt.dateTime(event.date), style = RvFont.system(13), color = Rv.TextMuted)
            }
        }
        MenuPicker("Ticket tier", selectedTier, tiers, { it?.let { t -> "${t.name} · ₹${"%,d".format(t.price)}" } ?: "" }) {
            selectedTierID = it?.id ?: ""
        }
        Text("1 entry", style = RvFont.system(13), color = Rv.TextMuted)
        CheckoutPaymentChoice(selectedMethodID, { selectedMethodID = it }, paymentDraft) { paymentDraft = it }
        Text(
            "Your booking will be saved with payment pending. No payment is collected on this screen. " +
                "Your event group opens after payment confirmation.",
            style = RvFont.system(13), color = Rv.TextMuted,
        )
        Row(Modifier.fillMaxWidth()) {
            Text("TOTAL", style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
            Spacer(Modifier.weight(1f))
            Text(price, style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
        }
        errorMessage?.let { Text(it, style = RvFont.system(13), color = Rv.Red) }
    }
}
