package com.ravers.app.features.checkout

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import com.ravers.app.features.profile.emailSupport
import com.ravers.app.features.profile.NO_EMAIL_APP
import com.ravers.app.features.profile.REFUND_HELP
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvAutofill
import com.ravers.app.app.LocalProfile
import com.ravers.app.core.model.place
import com.ravers.app.services.MAX_TICKET_QUANTITY
import androidx.compose.ui.platform.LocalContext
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.features.wallet.confirmDeviceCredential
import com.ravers.app.features.wallet.findFragmentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalPayments
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.party.isSelectable
import com.ravers.app.features.party.isSoldOut
import com.ravers.app.features.wallet.LoadTokensPromptCard
import com.ravers.app.features.wallet.LoadTokensSheet
import com.ravers.app.features.wallet.WalletFreshness
import com.ravers.app.features.wallet.rememberEventKicks
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import java.util.UUID

/**
 * Single-step pass booking (tier + payment preference) followed by a confirmation.
 * The header says what the screen is rather than pretending to be step 2 of 2.
 */
@Composable
fun TicketCheckoutFlowView(
    event: Event,
    tiers: List<Pass>,
    initialTierId: String? = null,
    onFinish: () -> Unit,
    onCompleted: () -> Unit,
) {
    var ticket by remember { mutableStateOf<Ticket?>(null) }
    val reduced = LocalReducedMotion.current
    val slide = RvMotion.tween<IntOffset>(RvMotion.SLOW)
    val fade = RvMotion.tween<Float>(RvMotion.BASE)
    AnimatedContent(
        targetState = ticket,
        transitionSpec = {
            val transform = if (reduced) {
                fadeIn(fade) togetherWith fadeOut(fade)
            } else {
                slideInHorizontally(slide) { it / 3 } + fadeIn(fade) togetherWith slideOutHorizontally(slide) { -it / 6 } + fadeOut(fade)
            }
            transform.using(SizeTransform(clip = false))
        },
        contentKey = { it != null },
        modifier = Modifier.fillMaxSize().background(Rv.Background),
        label = "ticketStep",
    ) { saved ->
        if (saved != null) BookingSavedView(saved, onCompleted) else BookingForm(event, tiers, initialTierId, onFinish) { ticket = it }
    }
}

@Composable
private fun BookingForm(event: Event, tiers: List<Pass>, initialTierId: String?, onFinish: () -> Unit, onBooked: (Ticket) -> Unit) {
    val vault = LocalVault.current
    val payments = LocalPayments.current
    val scope = rememberCoroutineScope()
    // Writes run in the session scope so a rotation or leaving the screen can't cancel them mid-request.
    val writeScope = LocalSession.current.scope
    val haptics = rememberHaptics()
    var selectedTierID by rememberSaveable { mutableStateOf(initialTierId?.takeIf { id -> tiers.any { it.id == id && it.isSelectable } } ?: tiers.firstOrNull { it.isSelectable }?.id ?: "") }
    var selectedMethodID by rememberSaveable { mutableStateOf<String?>(null) }
    var paymentDraft by remember { mutableStateOf(PaymentMethodDraft()) }
    var quantity by rememberSaveable { mutableStateOf(1) }
    // In-memory only, so a restored screen never stays locked on "SAVING BOOKING…".
    var isBooking by remember { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var gateway by remember { mutableStateOf<TestPaymentPhase?>(null) }
    val selectedTier = tiers.firstOrNull { it.id == selectedTierID && it.isSelectable }
    val maxQuantity = maxTicketQuantity(selectedTier)
    val qty = quantity.coerceIn(1, maxQuantity)
    val price = (selectedTier?.price ?: 0) * qty
    val gst = passGst(price)
    val total = price + gst
    // Survives process death so a retry reuses the same request (the server dedupes on it). A new pass or
    // quantity is a new request: the server then updates the unpaid booking to it.
    val requestID = rememberSaveable(selectedTierID, qty) { UUID.randomUUID().toString().uppercase() }
    val tokenOption = rememberTokenOption(total)
    var tokensSelected by rememberSaveable { mutableStateOf(false) }
    val payingWithTokens = tokensSelected && tokenOption?.enabled == true
    val wallet = LocalSession.current.wallet
    val activity = LocalContext.current.findFragmentActivity()
    val session = LocalSession.current
    val gatewayMode = session.gatewayConfig.mode
    // Card / UPI through Cashfree: whether the server asked for a mobile number.
    var askPhone by remember { mutableStateOf(false) }
    // The payment partner needs a mobile number, so it is asked for here, filled in from the profile.
    val profilePhone = LocalProfile.current.profile?.phone?.let(::normalizePhone).orEmpty()
    var phoneText by rememberSaveable { mutableStateOf(profilePhone) }
    LaunchedEffect(profilePhone) { if (phoneText.isBlank()) phoneText = profilePhone }
    var phoneMissing by rememberSaveable { mutableStateOf(false) }
    val phoneFocus = remember { FocusRequester() }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var helpError by rememberSaveable { mutableStateOf<String?>(null) }
    // Separate from isBooking: Close / Back stay usable while Cashfree's checkout is open.
    var gatewayStep by remember { mutableStateOf(GatewayStep.Idle) }
    val busy = isBooking || gatewayStep != GatewayStep.Idle
    val canLeave = !isBooking && canLeaveCheckout(gatewayStep)

    // Rave Tokens: confirm with the screen lock, save the booking as today, then spend. A decline
    // leaves the booking pending (a retry reuses the same request) and shows the message.
    fun payWithTokens() {
        val tier = selectedTier ?: return
        if (isBooking || event.date <= Clock.System.now()) return
        isBooking = true
        errorMessage = null
        writeScope.launch {
            try {
                val auth = activity?.confirmDeviceCredential("Pay with Rave Tokens", "Confirm it's you to pay ${RaveTokens.label(total.toLong())}")
                    ?: CredentialResult.Error("This phone can't confirm it's you right now.")
                if (auth != CredentialResult.Confirmed) {
                    credentialMessage(auth)?.let { haptics.reject(); errorMessage = it }
                    return@launch
                }
                val booked = try {
                    vault.bookTicket(requestID, event, tier, qty)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    haptics.reject()
                    errorMessage = tokenSaveError(e, "We couldn't save your booking. Please try again.")
                    return@launch
                }
                priceChange(booked, total)?.let { haptics.reject(); errorMessage = it; return@launch }
                val failure = tokenSpendError(wallet.payTicketWithTokens(booked.id))
                if (failure != null) {
                    haptics.reject()
                    errorMessage = failure
                } else {
                    haptics.confirm()
                    // The booking was saved before the charge; show it as the server now holds it.
                    val paid = booked.copy(paymentMethod = "tokens", paymentStatus = "paid", status = "Confirmed")
                    vault.ticketPaid(paid)
                    onBooked(paid)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptics.reject()
                errorMessage = plainError(e, "We couldn't save your booking. Please try again.")
            } finally {
                isBooking = false
            }
        }
    }

    // Simulated payment: approve after a short "processing" beat, saving the booking meanwhile.
    fun pay() {
        val tier = selectedTier ?: return
        if (isBooking || event.date <= Clock.System.now()) return
        isBooking = true
        errorMessage = null
        gateway = TestPaymentPhase.Processing
        writeScope.launch {
            try {
                delay(TEST_PAYMENT_PROCESSING_MS)
                // If payment preferences aren't available on this backend yet, still save the booking.
                val method = runCatching { payments.resolve(selectedMethodID, paymentDraft) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                method?.let { selectedMethodID = it.id }
                val booked = vault.bookTicket(requestID, event, tier, qty)
                gateway = TestPaymentPhase.Approved
                haptics.confirm()
                delay(TEST_PAYMENT_APPROVED_MS)
                onBooked(booked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gateway = null
                haptics.reject()
                errorMessage = plainError(e, "We couldn't save your booking. Please try again.")
            } finally {
                isBooking = false
            }
        }
    }
    // Cashfree: save the booking (as the simulated flow does), then pay route -> SDK -> server confirm. Runs
    // in the screen's scope so the SDK never outlives this screen; a lost result is confirmed on resume.
    fun payWithGateway(phone: String? = null) {
        val tier = selectedTier ?: return
        if (busy || event.date <= Clock.System.now()) return
        val act = activity ?: run { errorMessage = "Open the app again and retry."; return }
        gatewayStep = GatewayStep.Saving
        errorMessage = null
        scope.launch {
            try {
                // Cashfree picks the method: no legacy preference is resolved or saved. The server's
                // user/event key makes a retry return the same booking.
                val booked = vault.bookTicket(requestID, event, tier, qty)
                priceChange(booked, total)?.let { haptics.reject(); errorMessage = it; return@launch }
                val r = session.payWithGateway(act, phone, onStep = { gatewayStep = it }) { p ->
                    session.gatewayPayments.payTicket(booked.id, p)
                }
                gatewayStep = GatewayStep.Idle
                when (r) {
                    is GatewayPayResult.Paid -> {
                        haptics.confirm()
                        val paid = booked.copy(paymentStatus = "paid", status = "Confirmed")
                        vault.ticketPaid(paid)
                        onBooked(paid)
                        session.scope.launch { vault.load() }
                    }
                    GatewayPayResult.Processing -> errorMessage = PAYMENT_PROCESSING
                    is GatewayPayResult.Failed -> {
                        haptics.reject()
                        errorMessage = r.message
                    }
                    GatewayPayResult.PhoneRequired -> askPhone = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptics.reject()
                errorMessage = plainError(e, "We couldn't save your booking. Please try again.")
            } finally {
                gatewayStep = GatewayStep.Idle
            }
        }
    }

    // Card / UPI: the dummy gateway keeps the simulated sheet; Cashfree pays for real.
    fun proceed() {
        if (busy) return
        if (payingWithTokens) return payWithTokens()
        scope.launch {
            when (payActionFor(session.gatewayConfig.current())) {
                PayAction.Simulated -> gateway = TestPaymentPhase.Review
                PayAction.Gateway -> {
                    val phone = normalizePhone(phoneText)
                    when {
                        phone != null -> payWithGateway(phone)
                        // The field isn't on screen yet (the payment mode only just loaded): the prompt asks instead.
                        usesLegacyPreferences(gatewayMode) -> payWithGateway()
                        else -> {
                            phoneMissing = true
                            haptics.reject()
                            runCatching { phoneFocus.requestFocus() }
                        }
                    }
                }
                PayAction.Unreachable -> errorMessage = PAYMENTS_UNREACHABLE
            }
        }
    }
    val hasEnded = event.date <= Clock.System.now()

    BackHandler { if (canLeave) onFinish() }
    val legacyPreferences = usesLegacyPreferences(gatewayMode)
    val enabled = !vault.isBusy && (!legacyPreferences || !payments.isBusy) && selectedTier != null && !hasEnded &&
        (payingWithTokens || cardPayReady(gatewayMode, payments.methods, selectedMethodID, paymentDraft))
    Box(Modifier.fillMaxSize()) {
    CheckoutScaffold(
        header = { CheckoutHeader("Checkout", "Pass payment", { if (canLeave) onFinish() }, closeEnabled = canLeave) },
        bottom = {
            // Failures stay inline next to the pay button, announced politely.
            errorMessage?.let { RvInlineError(it, warning = it == PAYMENT_PROCESSING) }
            if (gst > 0) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    AmountLine(if (qty == 1) "Pass before GST" else "$qty passes before GST", price)
                    AmountLine("GST ($PASS_GST_PERCENT%)", gst)
                }
            }
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Total · ${if (qty == 1) "1 entry" else "$qty entries"}",
                    style = RvType.label,
                    color = Rv.TextMuted,
                    modifier = Modifier.weight(1f),
                )
                Price(total, style = RvType.title.copy(fontFeatureSettings = "tnum"))
            }
            TextAction("Refunds and help", onClick = { showHelp = true }, color = Rv.TextMuted)
            // Why the pay button is off, in the order a raver would fix it. Null while loading.
            val disabledReason = when {
                enabled || busy -> null
                hasEnded -> "This party has started, so passes can't be booked"
                tiers.none { it.isSelectable } -> "Every pass is sold out"
                selectedTier == null -> "Choose a pass first"
                vault.isBusy || (legacyPreferences && payments.isBusy) -> null
                !payingWithTokens -> "Finish your payment details above first"
                else -> null
            }
            RvButton(
                if (payingWithTokens) "Pay ${RaveTokens.number(total.toLong())} tokens" else "Pay ${Fmt.rupees(total)}",
                onClick = ::proceed,
                enabled = enabled,
                loading = busy,
                leadingSymbol = "lock",
                disabledReason = disabledReason,
                loadingTitle = "Paying…",
            )
            if (gatewayStep == GatewayStep.Confirming) Text(CONFIRMING_PAYMENT, style = RvType.label, color = Rv.TextMuted)
        },
    ) {
        RvCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text(
                    event.name,
                    style = RvType.displayM,
                    color = Rv.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    Fmt.partyDate(event.date),
                    style = RvType.label.copy(fontFeatureSettings = "tnum"),
                    color = Rv.TextMuted,
                )
                Text(event.place(), style = RvType.label, color = Rv.TextMuted)
            }
        }
        CheckoutSection("Choose a pass", spacing = RvSpace.s) {
            tiers.forEach { tier ->
                ChoiceRow(selected = tier.id == selectedTierID && tier.isSelectable, enabled = !busy && tier.isSelectable, onClick = { selectedTierID = tier.id }) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(tier.name, style = RvType.bodyStrong, color = Rv.Text)
                        tier.detail?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = RvType.label, color = Rv.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    // Price over availability, so "40 left" never wraps onto the description.
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Price(withPassGst(tier.price))
                        val availability = if (tier.isSoldOut) "Sold out" else tier.remaining?.let { "$it\u00A0left" }
                        availability?.let {
                            Text(
                                it,
                                style = RvType.caption.copy(fontFeatureSettings = "tnum"),
                                color = if (tier.isSoldOut) Rv.TextMuted else Rv.TextDim,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        selectedTier?.let { tier ->
            CheckoutSection("How many", spacing = RvSpace.s) {
                RvCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                            Text("${tier.name} passes", style = RvType.bodyStrong, color = Rv.Text)
                            Text(
                                if (maxQuantity < MAX_TICKET_QUANTITY) "Only $maxQuantity left, so up to $maxQuantity in one booking. One QR admits everyone."
                                else "Up to $MAX_TICKET_QUANTITY in one booking. One QR admits everyone.",
                                style = RvType.caption,
                                color = Rv.TextDim,
                            )
                        }
                        QuantityStepper(
                            qty, tier.name, enabled = !busy, max = maxQuantity,
                            onDecrement = { quantity = (qty - 1).coerceAtLeast(1) },
                            onIncrement = { quantity = (qty + 1).coerceAtMost(maxQuantity) },
                        )
                    }
                }
            }
        }
        CheckoutPaymentChoice(
            selectedMethodID, { selectedMethodID = it; tokensSelected = false }, paymentDraft, { paymentDraft = it },
            tokens = tokenOption, tokensSelected = payingWithTokens, onSelectTokens = { tokensSelected = true },
            gatewayCheckout = !legacyPreferences,
        )
        if (!payingWithTokens && !legacyPreferences) RvTextField(
            value = phoneText,
            onValueChange = { phoneText = it; phoneMissing = false },
            modifier = Modifier.focusRequester(phoneFocus),
            label = "Mobile number",
            placeholder = "98765 43210",
            helper = "For payments. Saved to your profile.",
            error = if (phoneMissing) "Enter a 10-digit mobile number" else null,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
            autofill = RvAutofill.Phone,
        )
        if (!payingWithTokens && showsTestModeCopy(gatewayMode)) Text(
            "Test mode: payments are simulated until a payment gateway is connected. No money is charged.",
            style = RvType.caption,
            color = Rv.TextDim,
        )
    }
    gateway?.let { phase ->
        TestPaymentGateway(total, phase, onPay = ::pay, onCancel = { if (!isBooking) gateway = null })
    }
    }
    if (showHelp) {
        val context = LocalContext.current
        RvConfirmDialog(
            title = "Refunds and help",
            message = REFUND_HELP,
            confirmTitle = "Email support",
            destructive = false,
            dismissTitle = "Close",
            onConfirm = {
                showHelp = false
                if (!emailSupport(context, "Help with a pass: ${event.name}")) helpError = NO_EMAIL_APP
            },
            onDismiss = { showHelp = false },
        )
    }
    RvAlert("No email app", helpError) { helpError = null }
    if (askPhone) PhonePrompt(onSubmit = { askPhone = false; payWithGateway(it) }, onDismiss = { askPhone = false })
}

/** One quiet line above the total: what it is, and how much. */
@Composable
private fun AmountLine(label: String, amount: Int) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
        Text(Fmt.rupees(amount), style = RvType.label.copy(fontFeatureSettings = "tnum"), color = Rv.TextMuted)
    }
}

@Composable
private fun BookingSavedView(saved: Ticket, onCompleted: () -> Unit) {
    var showLoadKicks by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = onCompleted)
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = CheckoutMaxWidth)
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(56.dp).clip(RvRadius.pill).background(Rv.Surface).border(1.5.dp, Rv.Success, RvRadius.pill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(RvIcons.of("rv.done"), null, tint = Rv.Success, modifier = Modifier.size(24.dp))
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
                modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(if (saved.isPaid) "Booking confirmed" else "Test checkout finished", style = RvType.label, color = Rv.Success)
                Text(if (saved.isPaid) "You\u2019re on the List" else "No Pass Issued", style = RvType.displayL, color = Rv.Text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                Text(
                    when {
                        saved.paidWithTokens -> "Paid with Rave Tokens. Your pass is saved in Vault → Passes."
                        saved.paymentStatus == "paid" -> "Payment received. Your pass is saved in Vault → Passes."
                        else -> "This was a test payment. A pass and its QR are made only after a real payment."
                    },
                    style = RvType.label,
                    color = Rv.TextMuted,
                    textAlign = TextAlign.Center,
                )
            }
            RvCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Booking", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
                        SelectionContainer { Text(saved.id.takeLast(8).uppercase(), style = RvType.code, color = Rv.Text) }
                    }
                    RvDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Pass", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
                        Text(saved.tier.name, style = RvType.bodyStrong, color = Rv.Text)
                    }
                    saved.paymentMethod?.let { method ->
                        RvDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (method == "tokens" || saved.paymentStatus == "paid") "Payment" else "Preference",
                                style = RvType.label,
                                color = Rv.TextMuted,
                                modifier = Modifier.weight(1f),
                            )
                            Text(when (method) { "card" -> "Card"; "tokens" -> "Rave Tokens"; else -> "UPI" }, style = RvType.bodyStrong, color = Rv.Text)
                        }
                    }
                }
            }
            // Wallet (Rave Tokens): only for an open wallet event with the flag on; null otherwise.
            WalletFreshness()
            val kicks = rememberEventKicks(saved.event.id)
            if (kicks != null) {
                LoadTokensPromptCard(onLoad = { showLoadKicks = true }, message = "Load Rave Tokens now and skip the bar queue.")
            }
            Spacer(Modifier.weight(1f))
            RvButton("View my pass", onCompleted)
        }
    }
    if (rememberEventKicks(saved.event.id) != null) {
        LoadTokensSheet(isPresented = showLoadKicks, onDismiss = { showLoadKicks = false })
    }
}

/** The most passes of [tier] one booking may hold: [MAX_TICKET_QUANTITY], or fewer when fewer are left. */
fun maxTicketQuantity(tier: Pass?): Int =
    (tier?.remaining ?: MAX_TICKET_QUANTITY).coerceIn(1, MAX_TICKET_QUANTITY)
