package com.ravers.app.core.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillNode
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAutofill
import androidx.compose.ui.platform.LocalAutofillTree

/** What a field holds, so the phone's autofill service can offer the saved value for it. */
enum class RvAutofill { Email, Name, Phone, Address, City, PostalCode }

@OptIn(ExperimentalComposeUiApi::class)
private fun RvAutofill.type(): AutofillType = when (this) {
    RvAutofill.Email -> AutofillType.EmailAddress
    RvAutofill.Name -> AutofillType.PersonFullName
    RvAutofill.Phone -> AutofillType.PhoneNumberNational
    RvAutofill.Address -> AutofillType.AddressStreet
    RvAutofill.City -> AutofillType.AddressLocality
    RvAutofill.PostalCode -> AutofillType.PostalCode
}

/** Offers the saved [kind] while the field has focus; [onFill] gets the value the person picked. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.rvAutofill(kind: RvAutofill?, onFill: (String) -> Unit): Modifier {
    if (kind == null) return this
    val fill by rememberUpdatedState(onFill)
    val node = remember(kind) { AutofillNode(autofillTypes = listOf(kind.type()), onFill = { fill(it) }) }
    val autofill = LocalAutofill.current
    val tree = LocalAutofillTree.current
    DisposableEffect(tree, node) {
        tree += node
        onDispose { tree.children.remove(node.id) }
    }
    return this
        .onGloballyPositioned { node.boundingBox = it.boundsInWindow() }
        .onFocusChanged { state ->
            // The request needs the field's bounds, which are only known after the first layout.
            if (node.boundingBox == null) return@onFocusChanged
            if (state.isFocused) autofill?.requestAutofillForNode(node) else autofill?.cancelAutofillForNode(node)
        }
}
