package com.ravers.app.features.checkout

import com.ravers.app.core.components.RvAutofill
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvDialog
import com.ravers.app.core.components.RvTextField

/**
 * Asks for the mobile number Cashfree needs (the server answers PHONE_REQUIRED without one).
 * [onSubmit] gets the normalised 10 digits. The shared dialog (filled, radius 24): Title, labelled
 * phone field with a helper and an error state, small pill Cancel (Ghost) / Continue (Primary, the
 * dialog's one red action) right-aligned.
 */
@Composable
fun PhonePrompt(onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val phone = normalizePhone(text)
    val dismiss = { text = ""; onDismiss() }
    val invalid = text.isNotBlank() && phone == null
    RvDialog(
        title = "Mobile number",
        message = "The payment partner needs a mobile number to take this payment.",
        onDismiss = dismiss,
        actions = {
            RvButton(
                "Cancel",
                onClick = dismiss,
                variant = RvButtonVariant.Ghost,
                size = RvButtonSize.Small,
                fillWidth = false,
            )
            RvButton(
                "Continue",
                onClick = { phone?.let(onSubmit) },
                enabled = phone != null,
                size = RvButtonSize.Small,
                fillWidth = false,
            )
        },
    ) {
        RvTextField(
            value = text,
            onValueChange = { text = it },
            label = "10-digit mobile number",
            placeholder = "98765 43210",
            helper = "For payments. Saved to your profile.",
            autofill = RvAutofill.Phone,
            error = if (invalid) "Enter a 10-digit mobile number" else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { phone?.let(onSubmit) }),
        )
    }
}
