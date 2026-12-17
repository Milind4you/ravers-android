package com.ravers.app.features.checkout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvIconTile
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

// Checkout previews (direction 2b). Black, 360dp wide.

private const val BLACK = 0xFF000000

private val previewItems = listOf(
    VaultItem("a", Product("a", "BASSLINE TECH HOODIE", "HOODIES", 3499, 4000, true, "hoody"), "L", 1),
    VaultItem("b", Product("b", "Signal Cap", "HEADWEAR", 1999, null, true, "cap"), null, 2),
)

/**
 * Payment step: one outlined summary card, the "Ship to" section with its Edit action, the payment
 * choice rows (radius 24, outlined; the picked row Surface 1 with a bone ring, never red), and the
 * bar's total over the Pay pill, the screen's one red action.
 */
@Preview(name = "Checkout payment", widthDp = 360, heightDp = 1000, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCheckoutPayment() {
    Column(
        Modifier
            .fillMaxSize()
            .background(Rv.Background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
    ) {
        CheckoutSummaryCard(previewItems)
        CheckoutSection("Ship to", action = "Edit", onAction = {}) {
            RvCard(Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                    RvIconTile(RvIcons.of("rv.venue"))
                    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text("Asha Rao", style = RvType.bodyStrong, color = Rv.Text)
                        Text("12 Lavelle Road, Bengaluru 560001", style = RvType.label, color = Rv.TextMuted, maxLines = 2)
                        Text("98765 43210", style = RvType.monoS, color = Rv.TextDim)
                    }
                }
            }
        }
        CheckoutPaymentChoice(
            selectedID = null, onSelect = {}, draft = PaymentMethodDraft(), onDraftChange = {},
            tokens = TokenOption(balance = 1200, total = 5498), gatewayCheckout = true,
        )
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Total", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
                Price(7497, style = RvType.title.copy(fontFeatureSettings = "tnum"))
            }
            RvButton("Pay ₹7,497", {}, leadingSymbol = "lock")
        }
    }
}

/** Pass booking controls: tier rows, the quantity pill inside an outlined card, and the UPI / card segmented control. */
@Preview(name = "Ticket checkout controls", widthDp = 360, heightDp = 760, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewTicketControls() {
    Column(
        Modifier.fillMaxSize().background(Rv.Background).padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
    ) {
        CheckoutSection("Choose a pass", spacing = RvSpace.s) {
            ChoiceRow(selected = true, enabled = true, onClick = {}) {
                Text("Front Pit", style = RvType.bodyStrong, color = Rv.Text, modifier = Modifier.weight(1f))
                Price(1299)
            }
            ChoiceRow(selected = false, enabled = false, onClick = {}) {
                Text("VIP Deck", style = RvType.bodyStrong, color = Rv.Text, modifier = Modifier.weight(1f))
                Text("Sold out", style = RvType.caption, color = Rv.TextMuted)
            }
        }
        CheckoutSection("How many", spacing = RvSpace.s) {
            RvCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    Text("Front Pit passes", style = RvType.bodyStrong, color = Rv.Text, modifier = Modifier.weight(1f))
                    QuantityStepper(2, "Front Pit", enabled = true, max = 6, onDecrement = {}, onIncrement = {})
                }
            }
        }
        SegmentedPicker(listOf("UPI", "Card"), 0, role = Role.RadioButton) {}
    }
}

/** The simulated gateway sheet once approved: Title case display line, no forced capitals. */
@Preview(name = "Test payment approved", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewTestPaymentApproved() {
    TestPaymentGateway(amount = 3499, phase = TestPaymentPhase.Approved, onPay = {}, onCancel = {})
}
