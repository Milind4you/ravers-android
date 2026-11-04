package com.ravers.app.features.wishlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.Product
import com.ravers.app.core.storage.LocalPrefs
import kotlinx.serialization.builtins.ListSerializer

/**
 * Shared wishlist state. Created once per signed-in session so the Home header,
 * the product detail heart, and the Wishlist screen all read the same saved items.
 * Saved on-device, so hearts survive a restart.
 */
class WishlistStore(private val prefs: LocalPrefs? = null) {
    /** Products the raver has hearted, newest first. */
    var products by mutableStateOf(prefs?.json(KEY, ListSerializer(Product.serializer())) ?: emptyList())
        private set

    val count: Int get() = products.size

    fun contains(product: Product) = products.any { it.id == product.id }

    /** Adds the product if it's new, removes it if it's already saved. */
    fun toggle(product: Product) {
        if (contains(product)) remove(product) else update(listOf(product) + products)
    }

    fun remove(product: Product) = update(products.filterNot { it.id == product.id })

    private fun update(next: List<Product>) {
        products = next
        prefs?.putJson(KEY, ListSerializer(Product.serializer()), next)
    }

    private companion object { const val KEY = "wishlist" }
}
