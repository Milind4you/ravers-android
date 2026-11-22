package com.ravers.app.features.checkout

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

/**
 * Asks for the mobile number Cashfree needs (the server answers PHONE_REQUIRED without one).
 * [onSubmit] gets the normalised 10 digits.
 */
@Composable
fun PhonePrompt(onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val phone = normalizePhone(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mobile number") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("10-digit mobile number") },
                isError = text.isNotBlank() && phone == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            )
        },
        confirmButton = {
            TextButton(onClick = { phone?.let(onSubmit) }, enabled = phone != null) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
