package com.ravers.app.features.checkout

import com.ravers.app.core.components.RvAutofill
import androidx.compose.ui.platform.LocalContext
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.features.wallet.confirmDeviceCredential
import com.ravers.app.features.wallet.findFragmentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalPayments
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvIconTile
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.ShippingAddress
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.model.sameUuid
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

/** LocalPrefs key for the last shipping address used in a successful order. */
private const val LAST_ADDRESS_KEY = "last_address"

/** An Indian PIN code as six digits (spaces are fine), or null. The first digit is never 0. */
internal fun normalizePincode(input: String): String? =
    input.filterNot { it.isWhitespace() }.takeIf { Regex("[1-9][0-9]{5}").matches(it) }

private enum class CheckoutStep { Address, Payment, Confirmed }

@Composable
fun CheckoutFlowView(product: Product, size: String?, quantity: Int, onClose: () -> Unit, onOrderCompleted: () -> Unit) {
    CheckoutFlowView(
        items = listOf(VaultItem(VaultItem.key(product.id, size), product, size, quantity)),
        fromVault = false,
        onClose = onClose,
        onOrderCompleted = onOrderCompleted,
    )
}

/**
 * Address → Payment → Confirmed, as one full-screen flow. Steps slide forward and
 * back (crossfade under reduced motion). The address form is prefilled with the
 * last address that placed an order on this device.
 */
@Composable
fun CheckoutFlowView(items: List<VaultItem>, fromVault: Boolean, onClose: () -> Unit, onOrderCompleted: () -> Unit) {
    val prefs = LocalSession.current.localPrefs
    val lastAddress = remember { prefs.json(LAST_ADDRESS_KEY, ShippingAddress.serializer()) }
    var name by rememberSaveable { mutableStateOf(lastAddress?.name.orEmpty()) }
    var phone by rememberSaveable { mutableStateOf(lastAddress?.phone.orEmpty()) }
    var line by rememberSaveable { mutableStateOf(lastAddress?.line.orEmpty()) }
    var city by rememberSaveable { mutableStateOf(lastAddress?.city.orEmpty()) }
    var pincode by rememberSaveable { mutableStateOf(lastAddress?.pincode.orEmpty()) }
    var goToPayment by rememberSaveable { mutableStateOf(false) }
    var placedOrder by remember { mutableStateOf<Order?>(null) }
    val address = ShippingAddress(
        name.trim(), normalizePhone(phone) ?: phone.trim(), line.trim(), city.trim(), normalizePincode(pincode) ?: pincode.trim(),
    )

    val step = when {
        placedOrder != null -> CheckoutStep.Confirmed
        goToPayment -> CheckoutStep.Payment
        else -> CheckoutStep.Address
    }
    val reduced = LocalReducedMotion.current
    val slide = RvMotion.tween<IntOffset>(RvMotion.SLOW)
    val fade = RvMotion.tween<Float>(RvMotion.BASE)
    AnimatedContent(
        targetState = step,
        transitionSpec = {
            val forward = targetState.ordinal > initialState.ordinal
            val transform: ContentTransform = when {
                reduced -> fadeIn(fade) togetherWith fadeOut(fade)
                forward -> slideInHorizontally(slide) { it / 3 } + fadeIn(fade) togetherWith slideOutHorizontally(slide) { -it / 6 } + fadeOut(fade)
                else -> slideInHorizontally(slide) { -it / 6 } + fadeIn(fade) togetherWith slideOutHorizontally(slide) { it / 3 } + fadeOut(fade)
            }
            transform.using(SizeTransform(clip = false))
        },
        modifier = Modifier.fillMaxSize().background(Rv.Background),
        label = "checkoutStep",
    ) { current ->
        when (current) {
            CheckoutStep.Confirmed -> placedOrder?.let { order ->
                OrderConfirmedView(order) {
                    onOrderCompleted()
                    onClose()
                }
            }
            CheckoutStep.Payment -> PaymentView(
                items, fromVault, address, onClose,
                onBack = { goToPayment = false },
            ) { order ->
                prefs.putJson(LAST_ADDRESS_KEY, ShippingAddress.serializer(), address)
                placedOrder = order
            }
            CheckoutStep.Address -> AddressView(
                items = items,
                name = name, phone = phone, line = line, city = city, pincode = pincode,
                onName = { name = it }, onPhone = { phone = it }, onLine = { line = it },
                onCity = { city = it }, onPincode = { pincode = it },
                onClose = onClose,
                onContinue = { goToPayment = true },
            )
        }
    }
}

@Composable
private fun AddressView(
    items: List<VaultItem>,
    name: String, phone: String, line: String, city: String, pincode: String,
    onName: (String) -> Unit, onPhone: (String) -> Unit, onLine: (String) -> Unit,
    onCity: (String) -> Unit, onPincode: (String) -> Unit,
    onClose: () -> Unit,
    onContinue: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val haptics = rememberHaptics()
    // Errors only appear after the raver tries to continue, never while typing the first time.
    var attempted by rememberSaveable { mutableStateOf(false) }
    val nameError = "Enter the recipient's name".takeIf { name.isBlank() }
    val phoneError = "Enter a 10-digit phone number".takeIf { normalizePhone(phone) == null }
    val lineError = "Enter a street address".takeIf { line.isBlank() }
    val cityError = "Enter a city".takeIf { city.isBlank() }
    val pinError = "Enter a 6-digit pincode".takeIf { normalizePincode(pincode) == null }
    val isValid = listOf(nameError, phoneError, lineError, cityError, pinError).all { it == null }

    CheckoutScaffold(
        header = { CheckoutHeader("Checkout", "Step 1 of 2 · Delivery address", onClose, step = 1, stepCount = 2) },
        bottom = {
            RvButton(
                "Continue to payment",
                onClick = {
                    if (isValid) {
                        onContinue()
                    } else {
                        attempted = true
                        haptics.reject()
                    }
                },
                leadingSymbol = null,
            )
        },
    ) {
        CheckoutSummaryCard(items)
        CheckoutSection("Ship to", spacing = RvSpace.l) {
            CheckoutField("Full name", name, "Your name", error = nameError.takeIf { attempted }, autofill = RvAutofill.Name, onChange = onName)
            CheckoutField(
                "Phone", phone, "98765 43210", keyboard = KeyboardType.Phone, error = phoneError.takeIf { attempted },
                helper = "For the delivery partner only", autofill = RvAutofill.Phone, onChange = onPhone,
            )
            CheckoutField("Address", line, "Flat or house, street, area", error = lineError.takeIf { attempted }, autofill = RvAutofill.Address, onChange = onLine)
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                CheckoutField("City", city, "City", Modifier.weight(1f), error = cityError.takeIf { attempted }, autofill = RvAutofill.City, onChange = onCity)
                CheckoutField("Pincode", pincode, "560102", Modifier.weight(1f), KeyboardType.Number, error = pinError.takeIf { attempted }, autofill = RvAutofill.PostalCode, onChange = onPincode)
            }
        }
    }
}

@Composable
private fun PaymentView(
    items: List<VaultItem>,
    fromVault: Boolean,
    address: ShippingAddress,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onPlaced: (Order) -> Unit,
) {
    val vault = LocalVault.current
    val payments = LocalPayments.current
    val scope = rememberCoroutineScope()
    // Writes run in the session scope so a rotation or leaving the screen can't cancel them mid-request.
    val writeScope = LocalSession.current.scope
    val haptics = rememberHaptics()
    var selectedMethodID by rememberSaveable { mutableStateOf<String?>(null) }
    var paymentDraft by remember { mutableStateOf(PaymentMethodDraft()) }
    // Survives process death so a retry reuses the same request (the server dedupes on it).
    val requestID = rememberSaveable { UUID.randomUUID().toString().uppercase() }
    // In-memory only: after process death the request is gone, so the button and back must not stay locked.
    var isPlacingOrder by remember { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var gateway by remember { mutableStateOf<TestPaymentPhase?>(null) }
    var errorTitle by rememberSaveable { mutableStateOf("Couldn't place order") }
    val session = LocalSession.current
    val gatewayMode = session.gatewayConfig.mode
    // Card / UPI through Cashfree: the order saved for this checkout (the server then takes it out of the
    // Vault, so its id is kept, across recreation too, for retries) and whether the server asked for a
    // mobile number.
    var savedOrderID by rememberSaveable { mutableStateOf<String?>(null) }
    val savedOrder = savedOrderID?.let { id -> vault.orders.firstOrNull { sameUuid(it.id, id) } }
    var askPhone by remember { mutableStateOf(false) }
    // Separate from isPlacingOrder: Close / Back stay usable while Cashfree's checkout is open.
    var gatewayStep by remember { mutableStateOf(GatewayStep.Idle) }
    val busy = isPlacingOrder || gatewayStep != GatewayStep.Idle
    val canLeave = !isPlacingOrder && canLeaveCheckout(gatewayStep)
    val shownItems = savedOrder?.items ?: items
    val total = shownItems.sumOf { it.total }
    val tokenOption = rememberTokenOption(total)
    var tokensSelected by rememberSaveable { mutableStateOf(false) }
    val payingWithTokens = tokensSelected && tokenOption?.enabled == true
    val wallet = LocalSession.current.wallet
    val activity = LocalContext.current.findFragmentActivity()
    BackHandler { if (canLeave) onBack() }

    // Rave Tokens: confirm with the screen lock, save the order as today, then spend. A decline
    // leaves the order pending (a retry reuses the same request) and shows the message.
    fun payWithTokens() {
        if (isPlacingOrder) return
        isPlacingOrder = true
        errorMessage = null
        errorTitle = "Couldn't place order"
        writeScope.launch {
            try {
                val auth = activity?.confirmDeviceCredential("Pay with Rave Tokens", "Confirm it's you to pay ${RaveTokens.label(total.toLong())}")
                    ?: CredentialResult.Error("This phone can't confirm it's you right now.")
                if (auth != CredentialResult.Confirmed) {
                    credentialMessage(auth)?.let { haptics.reject(); errorTitle = TOKEN_PAY_FAILED_TITLE; errorMessage = it }
                    return@launch
                }
                val order = try {
                    vault.placeOrder(requestID, items, address, paymentDraft.kind.raw, fromVault, null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    haptics.reject()
                    errorTitle = "Couldn't place order"
                    errorMessage = tokenSaveError(e, "We couldn't save your order. Please try again.")
                    return@launch
                }
                val result = wallet.payOrderWithTokens(order.id)
                val failure = tokenSpendError(result)
                if (failure != null) {
                    haptics.reject()
                    errorTitle = TOKEN_PAY_FAILED_TITLE
                    errorMessage = failure
                } else {
                    haptics.confirm()
                    // The order was saved before the charge; show it as the server now holds it.
                    onPlaced(order.copy(paymentMethod = "tokens", paymentStatus = "paid"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptics.reject()
                errorMessage = plainError(e, "We couldn't save your order. Please try again.")
            } finally {
                isPlacingOrder = false
            }
        }
    }

    // Simulated payment: approve after a short "processing" beat, saving the order meanwhile.
    fun pay() {
        if (isPlacingOrder) return
        isPlacingOrder = true
        errorMessage = null
        gateway = TestPaymentPhase.Processing
        writeScope.launch {
            try {
                delay(TEST_PAYMENT_PROCESSING_MS)
                // If payment preferences aren't available on this backend yet, still place the
                // order and record only the chosen kind (UPI / card).
                val method = runCatching { payments.resolve(selectedMethodID, paymentDraft) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                method?.let { selectedMethodID = it.id }
                val kind = method?.kind ?: paymentDraft.kind
                val order = vault.placeOrder(requestID, items, address, kind.raw, fromVault, method?.id)
                gateway = TestPaymentPhase.Approved
                haptics.confirm()
                delay(TEST_PAYMENT_APPROVED_MS)
                onPlaced(order)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gateway = null
                haptics.reject()
                errorTitle = "Couldn't place order"
                errorMessage = plainError(e, "We couldn't save your order. Please try again.")
            } finally {
                isPlacingOrder = false
            }
        }
    }

    // Cashfree: save the order (as the simulated flow does), then pay route -> SDK -> server confirm. Runs in
    // the screen's scope so the SDK never outlives this screen; a lost result is confirmed on resume.
    // Cashfree picks the method, so the legacy preference is never resolved or saved here.
    fun payWithGateway(phone: String? = null) {
        if (busy) return
        val act = activity ?: run { errorTitle = "Couldn't place order"; errorMessage = "Open the app again and retry."; return }
        gatewayStep = GatewayStep.Saving
        errorMessage = null
        scope.launch {
            try {
                val order = savedOrder ?: savedOrderID?.let { id ->
                    // Recreated screen: the order is saved; find it in the refreshed history.
                    vault.load()
                    vault.orders.firstOrNull { sameUuid(it.id, id) }
                } ?: vault.placeOrder(requestID, items, address, PaymentMethod.Kind.UPI.raw, fromVault, null)
                    .also { savedOrderID = it.id }
                val r = session.payWithGateway(act, phone, onStep = { gatewayStep = it }) { p ->
                    session.gatewayPayments.payOrder(order.id, p)
                }
                gatewayStep = GatewayStep.Idle
                when (r) {
                    is GatewayPayResult.Paid -> {
                        haptics.confirm()
                        onPlaced(order.copy(paymentStatus = "paid"))
                        session.scope.launch { vault.load() }
                    }
                    GatewayPayResult.Processing -> {
                        errorTitle = PAYMENT_PROCESSING_TITLE
                        errorMessage = PAYMENT_PROCESSING
                    }
                    is GatewayPayResult.Failed -> {
                        haptics.reject()
                        errorTitle = PAYMENT_FAILED_TITLE
                        errorMessage = r.message
                    }
                    GatewayPayResult.PhoneRequired -> askPhone = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptics.reject()
                errorTitle = "Couldn't place order"
                errorMessage = plainError(e, "We couldn't save your order. Please try again.")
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
                PayAction.Gateway -> payWithGateway()
                PayAction.Unreachable -> { errorTitle = "Couldn't place order"; errorMessage = PAYMENTS_UNREACHABLE }
            }
        }
    }

    val legacyPreferences = usesLegacyPreferences(gatewayMode)
    val enabled = shownItems.isNotEmpty() && !vault.isBusy && (!legacyPreferences || !payments.isBusy) &&
        (payingWithTokens || cardPayReady(gatewayMode, payments.methods, selectedMethodID, paymentDraft))
    Box(Modifier.fillMaxSize()) {
    CheckoutScaffold(
        header = {
            CheckoutHeader("Checkout", "Step 2 of 2 · Payment", { if (canLeave) onClose() }, step = 2, stepCount = 2, closeEnabled = canLeave)
        },
        bottom = {
            // Failures stay inline next to the pay button (announced politely), not in a dialog.
            errorMessage?.let { message ->
                RvInlineError(
                    if (errorTitle == TOKEN_PAY_FAILED_TITLE) "$errorTitle. $message" else message,
                    warning = errorTitle == PAYMENT_PROCESSING_TITLE,
                )
            }
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Total", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
                Price(total, style = RvType.title.copy(fontFeatureSettings = "tnum"))
            }
            val disabledReason = when {
                enabled || busy -> null
                shownItems.isEmpty() -> "Nothing to check out"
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
            if (!canLeave && gatewayStep == GatewayStep.Confirming) {
                Text(CONFIRMING_PAYMENT, style = RvType.label, color = Rv.TextMuted)
            }
        },
    ) {
        CheckoutSummaryCard(shownItems)
        CheckoutSection("Ship to", action = "Edit", onAction = { if (canLeave) onBack() }) {
            RvCard(Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                    RvIconTile(RvIcons.of("rv.venue"))
                    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(address.name, style = RvType.bodyStrong, color = Rv.Text)
                        Text(address.oneLine, style = RvType.label, color = Rv.TextMuted, maxLines = 2)
                        Text(address.phone, style = RvType.monoS, color = Rv.TextDim)
                    }
                }
            }
        }
        CheckoutPaymentChoice(
            selectedMethodID, { selectedMethodID = it; tokensSelected = false }, paymentDraft, { paymentDraft = it },
            tokens = tokenOption, tokensSelected = payingWithTokens, onSelectTokens = { tokensSelected = true },
            gatewayCheckout = !legacyPreferences,
        )
        if (!payingWithTokens && showsTestModeCopy(gatewayMode)) Text(
            "Test mode: payments are simulated until a payment gateway is connected. No money is charged.",
            style = RvType.caption,
            color = Rv.TextDim,
        )
    }
    gateway?.let { phase ->
        TestPaymentGateway(total, phase, onPay = ::pay, onCancel = { if (!isPlacingOrder) gateway = null })
    }
    }
    if (askPhone) PhonePrompt(onSubmit = { askPhone = false; payWithGateway(it) }, onDismiss = { askPhone = false })
}

@Composable
private fun OrderConfirmedView(order: Order, onFinish: () -> Unit) {
    BackHandler(onBack = onFinish)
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
                Text("Order Placed", style = RvType.displayL, color = Rv.Text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                Text(
                    when {
                        order.paidWithTokens -> "Paid with Rave Tokens. Track your items and delivery under Vault → Orders."
                        order.paymentStatus == "paid" -> "Payment received. Track your items and delivery under Vault → Orders."
                        else -> "Test payment approved. No money was charged. Track your items and delivery under Vault → Orders."
                    },
                    style = RvType.label,
                    color = Rv.TextMuted,
                    textAlign = TextAlign.Center,
                )
            }
            RvCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    ReceiptRow("Order") {
                        SelectionContainer { Text(order.id.takeLast(8).uppercase(), style = RvType.code, color = Rv.Text) }
                    }
                    RvDivider()
                    ReceiptRow("Payment") {
                        Text(
                            when {
                                order.paidWithTokens -> "Paid · ${RaveTokens.number(order.total.toLong())} tokens"
                                order.paymentStatus == "paid" -> "Paid"
                                else -> "Test · approved"
                            },
                            style = RvType.labelStrong.copy(fontFeatureSettings = "tnum"),
                            color = Rv.Success,
                        )
                    }
                    RvDivider()
                    ReceiptRow("Total") { Price(order.total) }
                }
            }
            Text(
                Fmt.dateTime(order.placedAt) + " · " + if (order.isPaid && !order.paidWithTokens) "Paid online" else order.paymentLabel,
                style = RvType.caption.copy(fontFeatureSettings = "tnum"),
                color = Rv.TextDim,
            )
            Spacer(Modifier.weight(1f))
            RvButton("View my orders", onFinish)
        }
    }
}

@Composable
private fun ReceiptRow(label: String, value: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
        value()
    }
}
