package com.ravers.app.services

import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.core.model.sameUuid
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.features.checkout.PaymentMethodDraft
import com.ravers.app.features.checkout.PaymentPreferenceException
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface PaymentMethodServicing {
    suspend fun fetch(): List<PaymentMethod>
    suspend fun save(method: PaymentMethod): PaymentMethod
    suspend fun delete(id: String)
}

class PaymentMethodService(private val expectedUserID: String? = null) : PaymentMethodServicing {

    private suspend fun client(): Pair<SupabaseClient, String> {
        val client = SupabaseProvider.client()
        val user = client.auth.currentSessionOrNull()?.user ?: client.auth.retrieveUserForCurrentSession()
        if (!SupabaseProvider.isVerifiedEmailUser(user) ||
            (expectedUserID != null && !sameUuid(expectedUserID, user.id))
        ) throw PaymentPreferenceException.NotAuthenticated()
        return client to user.id
    }

    private fun checkOwner(userID: String, client: SupabaseClient) {
        if (client.auth.currentUserOrNull()?.id != userID) throw PaymentPreferenceException.NotAuthenticated()
    }

    override suspend fun fetch(): List<PaymentMethod> {
        val (client, userID) = client()
        val rows = client.from("payment_methods").select {
            filter { eq("user_id", userID) }
            order("created_at", Order.DESCENDING)
        }.decodeList<PaymentMethod>()
        checkOwner(userID, client)
        return rows
    }

    override suspend fun save(method: PaymentMethod): PaymentMethod {
        val (client, userID) = client()
        val valid = PaymentMethodDraft.from(method).value()
        // Explicit nulls clear the fields belonging to the other kind on edits.
        client.from("payment_methods").upsert(writeJson.encodeToJsonElement(MethodWrite.serializer(), MethodWrite.of(userID, valid)))
        val saved = client.from("payment_methods").select {
            filter {
                eq("id", valid.id)
                eq("user_id", userID)
            }
        }.decodeList<PaymentMethod>().singleOrNull() ?: throw PaymentPreferenceException.Unavailable()
        checkOwner(userID, client)
        return saved
    }

    override suspend fun delete(id: String) {
        val (client, userID) = client()
        client.from("payment_methods").delete {
            filter {
                eq("id", id)
                eq("user_id", userID)
            }
        }
        checkOwner(userID, client)
    }

    private companion object {
        val writeJson = Json { explicitNulls = true; encodeDefaults = true }
    }
}

/** An explicit payload allowlist; full card numbers, CVVs and UPI PINs cannot be encoded. */
@Serializable
private data class MethodWrite(
    val id: String,
    @SerialName("user_id") val userID: String,
    val kind: PaymentMethod.Kind,
    @SerialName("upi_id") val upiID: String?,
    @SerialName("cardholder_name") val cardholderName: String?,
    @SerialName("card_brand") val cardBrand: String?,
    @SerialName("card_last_four") val cardLastFour: String?,
    @SerialName("expiry_month") val expiryMonth: Int?,
    @SerialName("expiry_year") val expiryYear: Int?,
) {
    companion object {
        fun of(userID: String, m: PaymentMethod) = MethodWrite(
            m.id, userID, m.kind, m.upiID, m.cardholderName, m.cardBrand, m.cardLastFour, m.expiryMonth, m.expiryYear,
        )
    }
}
