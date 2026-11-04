package com.ravers.app.features.checkout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.services.PaymentMethodService
import com.ravers.app.services.PaymentMethodServicing
import java.time.LocalDate
import java.util.UUID

sealed class PaymentPreferenceException(message: String) : Exception(message) {
    class InvalidUPI : PaymentPreferenceException("Enter a valid UPI ID, such as name@bank.")
    class InvalidCard : PaymentPreferenceException("Enter the name, card network, last four digits and expiry year (YYYY).")
    class ExpiredCard : PaymentPreferenceException("This card has expired. Update its expiry or choose another preference.")
    class Busy : PaymentPreferenceException("Payment preferences are updating. Please try again in a moment.")
    class NotAuthenticated : PaymentPreferenceException("Sign in again to manage payment preferences.")
    class Unavailable : PaymentPreferenceException("Couldn't update your payment preferences. Please try again.")
}

/** Editable form state for a payment preference (PaymentMethodDraft in Swift). */
data class PaymentMethodDraft(
    val id: String = UUID.randomUUID().toString().uppercase(),
    val kind: PaymentMethod.Kind = PaymentMethod.Kind.UPI,
    val upiID: String = "",
    val cardholderName: String = "",
    val cardBrand: String = "Visa",
    val cardLastFour: String = "",
    val expiryMonth: String = "",
    val expiryYear: String = "",
) {
    fun value(today: LocalDate = LocalDate.now()): PaymentMethod {
        if (kind == PaymentMethod.Kind.UPI) {
            val clean = upiID.trim().lowercase()
            if (!Regex("^[a-z0-9._-]{1,256}@[a-z][a-z0-9.-]{1,63}$").matches(clean)) {
                throw PaymentPreferenceException.InvalidUPI()
            }
            return PaymentMethod(id = id, kind = PaymentMethod.Kind.UPI, upiID = clean)
        }
        val name = cardholderName.trim()
        val month = expiryMonth.trim().toIntOrNull()
        val year = expiryYear.trim().toIntOrNull()
        if (name.isEmpty() || name.length > 100 || cardBrand !in BRANDS ||
            cardLastFour.length != 4 || !cardLastFour.all { it in '0'..'9' } ||
            month == null || month !in 1..12 || year == null || year !in 2026..2100
        ) throw PaymentPreferenceException.InvalidCard()
        if (year * 12 + month < today.year * 12 + today.monthValue) throw PaymentPreferenceException.ExpiredCard()
        return PaymentMethod(
            id = id, kind = PaymentMethod.Kind.CARD, cardholderName = name, cardBrand = cardBrand,
            cardLastFour = cardLastFour, expiryMonth = month, expiryYear = year,
        )
    }

    companion object {
        val BRANDS = listOf("Visa", "Mastercard", "RuPay", "Amex", "Other")

        fun from(method: PaymentMethod?): PaymentMethodDraft {
            method ?: return PaymentMethodDraft()
            return PaymentMethodDraft(
                id = method.id,
                kind = method.kind,
                upiID = method.upiID ?: "",
                cardholderName = method.cardholderName ?: "",
                cardBrand = method.cardBrand ?: "Visa",
                cardLastFour = method.cardLastFour ?: "",
                expiryMonth = method.expiryMonth?.toString() ?: "",
                expiryYear = method.expiryYear?.toString() ?: "",
            )
        }
    }
}

class PaymentMethodStore(
    userID: String? = null,
    private val service: PaymentMethodServicing = PaymentMethodService(userID),
) {
    var methods by mutableStateOf<List<PaymentMethod>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var isSaving by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    val isBusy: Boolean get() = isLoading || isSaving

    suspend fun load() {
        if (isBusy) return
        isLoading = true
        try {
            methods = service.fetch()
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = "Couldn't load payment preferences. Please retry."
        } finally {
            isLoading = false
        }
    }

    suspend fun save(draft: PaymentMethodDraft): PaymentMethod {
        if (isBusy) throw PaymentPreferenceException.Busy()
        val method = draft.value()
        isSaving = true
        try {
            val saved = service.save(method)
            methods = listOf(saved) + methods.filterNot { it.id.equals(saved.id, ignoreCase = true) }
            errorMessage = null
            return saved
        } catch (e: Exception) {
            errorMessage = "Couldn't save this payment preference. Please retry."
            throw PaymentPreferenceException.Unavailable()
        } finally {
            isSaving = false
        }
    }

    suspend fun resolve(selectedID: String?, draft: PaymentMethodDraft): PaymentMethod {
        if (selectedID != null) {
            val saved = methods.firstOrNull { it.id.equals(selectedID, ignoreCase = true) }
                ?: throw PaymentPreferenceException.Unavailable()
            // Expired saved cards need editing before they can be selected again.
            PaymentMethodDraft.from(saved).value()
            return saved
        }
        return save(draft)
    }

    suspend fun delete(method: PaymentMethod) {
        if (isBusy) return
        isSaving = true
        try {
            service.delete(method.id)
            methods = methods.filterNot { it.id == method.id }
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = "Couldn't remove this payment preference. Please retry."
        } finally {
            isSaving = false
        }
    }
}
