package com.ravers.app.features.checkout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ravers.app.app.LocalPayments
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import kotlinx.coroutines.launch

@Composable
fun CheckoutHeader(title: String, step: Int, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(Rv.Surface).border(1.dp, Rv.Border, CircleShape).plainClick(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Icon(RvIcons.of("xmark"), "Close", tint = Rv.Text, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.weight(1f))
        Text(title, style = RvFont.system(16, FontWeight.ExtraBold).copy(letterSpacing = 1.sp), color = Rv.Text)
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Text("$step/2", style = RvFont.system(13, FontWeight.ExtraBold, mono = true), color = Rv.TextMuted)
        }
    }
}

@Composable
fun CheckoutBottomButton(title: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().background(Color(0xFF111114).copy(alpha = 0.96f)).navigationBarsPadding()) {
        Box(
            Modifier
                .padding(horizontal = 20.dp)
                .padding(top = 10.dp, bottom = 8.dp)
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (enabled) Rv.Red else Rv.Red.copy(alpha = 0.4f))
                .plainClick(enabled, onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(title, style = RvFont.system(15, FontWeight.Bold).copy(letterSpacing = 0.8.sp), color = Color.White)
        }
    }
}

@Composable
fun CheckoutSummaryStrip(product: Product, size: String?, quantity: Int) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RvImage(
            product.imageName,
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.verticalGradient(listOf(Rv.RedDeep.copy(alpha = 0.4f), Color.Black)))
                .padding(4.dp)
                .size(width = 56.dp, height = 66.dp),
            contentScale = ContentScale.Fit,
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(product.name, style = RvFont.system(14, FontWeight.Bold), color = Rv.Text, maxLines = 1)
            Text(
                listOfNotNull(size?.let { "Size $it" }, "Qty $quantity").joinToString(" · "),
                style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted,
            )
            Text(com.ravers.app.core.util.Fmt.rupees(product.price), style = RvFont.system(13, FontWeight.Bold), color = Color.White)
        }
    }
}

/** Labelled input used by checkout and payment forms. */
@Composable
fun CheckoutField(
    title: String,
    text: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    height: Int = 48,
    onChange: (String) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title.uppercase(), style = RvFont.system(11, FontWeight.SemiBold, mono = true).copy(letterSpacing = 1.sp), color = Rv.TextMuted)
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier.fillMaxWidth().height(height.dp).clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (text.isEmpty()) Text(placeholder, style = RvFont.system(15, FontWeight.Medium), color = Rv.TextMuted.copy(alpha = 0.6f))
            BasicTextField(
                value = text,
                onValueChange = onChange,
                singleLine = true,
                textStyle = RvFont.system(15, FontWeight.Medium).copy(color = Rv.Text),
                cursorBrush = SolidColor(Rv.Red),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = keyboard == KeyboardType.Text),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** iOS segmented control. */
@Composable
fun SegmentedPicker(options: List<String>, selected: Int, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).padding(2.dp).alpha(if (enabled) 1f else 0.5f)) {
        options.forEachIndexed { i, label ->
            Box(
                Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (i == selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .plainClick(enabled) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) { Text(label, style = RvFont.system(13, FontWeight.SemiBold), color = Rv.Text) }
        }
    }
}

/** A menu-style Picker row: label on the left, current value + dropdown on the right. */
@Composable
fun <T> MenuPicker(label: String, value: T, options: List<T>, display: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = RvFont.system(15), color = Rv.TextMuted)
        Spacer(Modifier.weight(1f))
        Box {
            Row(Modifier.plainClick { open = true }, verticalAlignment = Alignment.CenterVertically) {
                Text(display(value), style = RvFont.system(15, FontWeight.Medium), color = Rv.Red)
                Icon(RvIcons.of("chevron.down"), null, tint = Rv.Red, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(display(option)) }, onClick = {
                        onSelect(option)
                        open = false
                    })
                }
            }
        }
    }
}

@Composable
fun PaymentMethodFields(draft: PaymentMethodDraft, editing: Boolean = false, onChange: (PaymentMethodDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val kinds = PaymentMethod.Kind.entries
        SegmentedPicker(kinds.map { it.title }, kinds.indexOf(draft.kind), enabled = !editing) {
            onChange(draft.copy(kind = kinds[it]))
        }
        if (draft.kind == PaymentMethod.Kind.UPI) {
            CheckoutField("UPI ID", draft.upiID, "name@bank", keyboard = KeyboardType.Email, height = 50) {
                onChange(draft.copy(upiID = it))
            }
            Text("Enter your UPI ID. Never enter a UPI PIN.", style = RvFont.system(13), color = Rv.TextMuted)
        } else {
            CheckoutField("Name on card", draft.cardholderName, "Name", height = 50) { onChange(draft.copy(cardholderName = it)) }
            MenuPicker("Card network", draft.cardBrand, PaymentMethodDraft.BRANDS, { it }) { onChange(draft.copy(cardBrand = it)) }
            CheckoutField("Last four digits", draft.cardLastFour, "1234", keyboard = KeyboardType.Number, height = 50) {
                onChange(draft.copy(cardLastFour = it))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CheckoutField("Expiry month", draft.expiryMonth, "MM", Modifier.weight(1f), KeyboardType.Number, 50) {
                    onChange(draft.copy(expiryMonth = it))
                }
                CheckoutField("Expiry year", draft.expiryYear, "YYYY", Modifier.weight(1f), KeyboardType.Number, 50) {
                    onChange(draft.copy(expiryYear = it))
                }
            }
            Text(
                "This saves a card preference only. Full card details will be entered securely when payments are available.",
                style = RvFont.system(13), color = Rv.TextMuted,
            )
        }
    }
}

private fun PaymentMethodDraft.isValid() = runCatching { value() }.isSuccess

fun paymentIsValid(methods: List<PaymentMethod>, selectedID: String?, draft: PaymentMethodDraft): Boolean {
    if (selectedID != null) {
        val method = methods.firstOrNull { it.id == selectedID } ?: return false
        return PaymentMethodDraft.from(method).isValid()
    }
    return draft.isValid()
}

@Composable
fun CheckoutPaymentChoice(
    selectedID: String?,
    onSelect: (String?) -> Unit,
    draft: PaymentMethodDraft,
    onDraftChange: (PaymentMethodDraft) -> Unit,
) {
    val store = LocalPayments.current
    val scope = rememberCoroutineScope()
    var editingMethod by remember { mutableStateOf<PaymentMethod?>(null) }
    LaunchedEffect(Unit) { store.load() }
    val enabled = !store.isBusy

    Column(Modifier.alpha(if (enabled) 1f else 0.6f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("PAYMENT PREFERENCE", style = RvFont.system(13, FontWeight.Bold, mono = true), color = Rv.Text)
        store.methods.forEach { method ->
            val selected = selectedID == method.id
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Rv.Surface).plainClick(enabled) { onSelect(method.id) }.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RvIcons.of(if (method.kind == PaymentMethod.Kind.UPI) "indianrupeesign.circle" else "creditcard"), null, tint = Rv.Red)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(method.label, style = RvFont.system(15, FontWeight.Bold), color = Rv.Text)
                    Text(method.detail, style = RvFont.system(12), color = Rv.TextMuted)
                }
                Icon(
                    if (selected) RvIcons.of("checkmark.circle.fill") else RvIcons.of("circle"),
                    null, tint = if (selected) Rv.Red else Rv.TextMuted,
                )
            }
            Row(Modifier.fillMaxWidth()) {
                if (!PaymentMethodDraft.from(method).isValid()) {
                    Text("Update this preference before checkout.", style = RvFont.system(12), color = Rv.Red)
                }
                Spacer(Modifier.weight(1f))
                Text("Edit", style = RvFont.system(12, FontWeight.Bold), color = Rv.Red, modifier = Modifier.plainClick(enabled) { editingMethod = method })
            }
        }
        if (store.methods.isNotEmpty()) {
            Text(
                if (selectedID == null) "Entering a new preference" else "Use a new UPI ID or card preference",
                style = RvFont.system(15, FontWeight.Bold), color = Rv.Red,
                modifier = Modifier.plainClick(enabled) { onSelect(null) },
            )
        }
        if (selectedID == null) {
            PaymentMethodFields(draft, onChange = onDraftChange)
            Text(
                "Saved to your account for your next checkout. You can edit or remove it in Accounts & Settings.",
                style = RvFont.system(13), color = Rv.TextMuted,
            )
        }
        if (store.isLoading) CircularProgressIndicator(color = Rv.Red, modifier = Modifier.size(24.dp))
        store.errorMessage?.let {
            Text(it, style = RvFont.system(13), color = Rv.TextMuted)
            Text("Retry saved preferences", color = Rv.Red, modifier = Modifier.plainClick { scope.launch { store.load() } })
        }
    }

    editingMethod?.let { method ->
        PaymentPreferenceEditor(method, onDismiss = { editingMethod = null })
    }
}

/** Sheet for adding or editing a saved payment preference. */
@Composable
fun PaymentPreferenceEditor(method: PaymentMethod?, onDismiss: () -> Unit) {
    val store = LocalPayments.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(PaymentMethodDraft.from(method)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxWidth().background(Rv.Background).navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Cancel", color = Rv.Red, modifier = Modifier.plainClick(!isSaving, onDismiss))
                Spacer(Modifier.weight(1f))
                Text(if (method == null) "Add preference" else "Edit preference", style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.size(48.dp, 1.dp))
            }
            PaymentMethodFields(draft, editing = method != null) { draft = it }
            errorMessage?.let { Text(it, style = RvFont.system(13), color = Rv.Red) }
            val canSave = !isSaving && !store.isBusy && draft.isValid()
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Rv.Red).alpha(if (canSave) 1f else 0.5f)
                    .plainClick(canSave) {
                        scope.launch {
                            isSaving = true
                            try {
                                store.save(draft)
                                onDismiss()
                            } catch (e: Exception) {
                                errorMessage = e.message
                            } finally {
                                isSaving = false
                            }
                        }
                    }
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(if (isSaving) "SAVING…" else "SAVE PREFERENCE", style = RvFont.system(17, FontWeight.SemiBold), color = Color.White) }
        }
    }
}
