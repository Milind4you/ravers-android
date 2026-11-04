package com.ravers.app.features.checkout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalPayments
import com.ravers.app.app.LocalVault
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.ShippingAddress
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun CheckoutFlowView(product: Product, size: String?, quantity: Int, onClose: () -> Unit, onOrderCompleted: () -> Unit) {
    CheckoutFlowView(
        items = listOf(VaultItem(VaultItem.key(product.id, size), product, size, quantity)),
        fromVault = false,
        onClose = onClose,
        onOrderCompleted = onOrderCompleted,
    )
}

/** Address → Payment → Confirmed, as one full-screen flow with its own back stack. */
@Composable
fun CheckoutFlowView(items: List<VaultItem>, fromVault: Boolean, onClose: () -> Unit, onOrderCompleted: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var line by rememberSaveable { mutableStateOf("") }
    var city by rememberSaveable { mutableStateOf("") }
    var pincode by rememberSaveable { mutableStateOf("") }
    var goToPayment by rememberSaveable { mutableStateOf(false) }
    var placedOrder by remember { mutableStateOf<Order?>(null) }
    val address = ShippingAddress(name, phone, line, city, pincode)

    when {
        placedOrder != null -> OrderConfirmedView(placedOrder!!) {
            onOrderCompleted()
            onClose()
        }
        goToPayment -> PaymentView(items, fromVault, address, onClose, onBack = { goToPayment = false }) { placedOrder = it }
        else -> {
            BackHandler(onBack = onClose)
            val isValid = name.isNotBlank() && phone.count { it.isDigit() } >= 10 && line.isNotBlank() &&
                city.isNotBlank() && pincode.count { it.isDigit() } >= 5
            CheckoutScaffold(
                bottom = { CheckoutBottomButton("CONTINUE TO PAYMENT", isValid) { goToPayment = true } },
            ) {
                CheckoutHeader("DELIVERY ADDRESS", 1, onClose)
                items.forEach { CheckoutSummaryStrip(it.product, it.size, it.quantity) }
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    CheckoutField("Full name", name, "Rehan Malhotra") { name = it }
                    CheckoutField("Phone", phone, "98765 43210", keyboard = KeyboardType.Phone) { phone = it }
                    CheckoutField("Address", line, "Flat / house, street, area") { line = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CheckoutField("City", city, "Bengaluru", Modifier.weight(1f)) { city = it }
                        CheckoutField("Pincode", pincode, "560102", Modifier.weight(1f), KeyboardType.Number) { pincode = it }
                    }
                }
            }
        }
    }
}

@Composable
fun CheckoutScaffold(bottom: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) { content() }
        }
        bottom()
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
    var selectedMethodID by rememberSaveable { mutableStateOf<String?>(null) }
    var paymentDraft by androidx.compose.runtime.remember { mutableStateOf(PaymentMethodDraft()) }
    val requestID = rememberSaveable { UUID.randomUUID().toString().uppercase() }
    var isPlacingOrder by rememberSaveable { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val total = items.sumOf { it.total }
    BackHandler { if (!isPlacingOrder) onBack() }

    val enabled = items.isNotEmpty() && !isPlacingOrder && !vault.isBusy && !payments.isBusy &&
        paymentIsValid(payments.methods, selectedMethodID, paymentDraft)
    CheckoutScaffold(
        bottom = {
            CheckoutBottomButton(if (isPlacingOrder) "SAVING ORDER…" else "PLACE ORDER · " + Fmt.rupees(total), enabled) {
                if (isPlacingOrder) return@CheckoutBottomButton
                isPlacingOrder = true
                scope.launch {
                    try {
                        val method = payments.resolve(selectedMethodID, paymentDraft)
                        selectedMethodID = method.id
                        onPlaced(vault.placeOrder(requestID, items, address, method.kind.raw, fromVault, method.id))
                    } catch (e: Exception) {
                        errorMessage = e.message
                    } finally {
                        isPlacingOrder = false
                    }
                }
            }
        },
    ) {
        CheckoutHeader("PAYMENT", 2) { if (!isPlacingOrder) onClose() }
        items.forEach { CheckoutSummaryStrip(it.product, it.size, it.quantity) }
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(RvIcons.of("location.fill"), null, tint = Rv.Red, modifier = Modifier.size(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(address.name, style = RvFont.system(14, FontWeight.Bold), color = Rv.Text)
                Text(address.oneLine, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted, maxLines = 1)
            }
        }
        CheckoutPaymentChoice(selectedMethodID, { selectedMethodID = it }, paymentDraft) { paymentDraft = it }
        Text(
            "Your order will be saved with payment pending. No payment is collected on this screen.",
            style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted,
        )
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TOTAL", style = RvFont.system(14, FontWeight.ExtraBold), color = Color.White)
            Spacer(Modifier.weight(1f))
            Text(Fmt.rupees(total), style = RvFont.system(18, FontWeight.ExtraBold), color = Color.White)
        }
    }
    RvAlert("Couldn't place order", errorMessage) { errorMessage = null }
}

@Composable
private fun OrderConfirmedView(order: Order, onFinish: () -> Unit) {
    BackHandler(onBack = onFinish)
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxSize().statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Spacer(Modifier.weight(1f))
            Icon(RvIcons.of("checkmark.circle.fill"), null, tint = Rv.Red, modifier = Modifier.size(80.dp))
            Text("ORDER PLACED", style = RvFont.system(26, FontWeight.ExtraBold).copy(letterSpacing = 1.5.sp), color = Rv.Text)
            Text(
                "Your order has been saved. Payment is pending. View your items and delivery details under Vault → Orders.",
                style = RvFont.system(14, FontWeight.Medium), color = Rv.TextMuted, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 40.dp),
            )
            SelectionContainer {
                Text(
                    "Order reference: ${order.id}",
                    style = RvFont.system(11, FontWeight.Medium, mono = true), color = Rv.TextMuted,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            Column(Modifier.padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ORDER TOTAL " + Fmt.rupees(order.total), style = RvFont.system(13, FontWeight.ExtraBold, mono = true), color = Rv.Text)
                Text(order.paymentLabel, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted)
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.padding(horizontal = 24.dp).padding(bottom = 20.dp).fillMaxWidth().height(54.dp)
                    .clip(RoundedCornerShape(16.dp)).background(Rv.Red).plainClick(onClick = onFinish),
                contentAlignment = Alignment.Center,
            ) { Text("DONE", style = RvFont.system(15, FontWeight.Bold).copy(letterSpacing = 1.sp), color = Color.White) }
        }
    }
}
