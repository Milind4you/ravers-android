package com.ravers.app.features.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShopListTest {
    private val shop = HomeViewModel().apply { load() }
    private val listed = shop.newDrops + shop.catalog

    @Test fun `each new drop is the catalog's own listing`() {
        assertTrue(shop.newDrops.isNotEmpty())
        shop.newDrops.forEach { assertTrue("${it.name} (${it.id}) is only on the shelf", it in shop.catalog) }
    }

    @Test fun `one photo never sells as two products`() {
        listed.groupBy { it.imageName }.forEach { (photo, products) ->
            assertEquals("$photo is sold as ${products.map { "${it.name} ₹${it.price}" }}", 1, products.distinct().size)
        }
    }

    @Test fun `a discount is never rounded up`() {
        assertEquals(12, percentOff(price = 3499, was = 4000)) // 12.5
        assertEquals(18, percentOff(price = 4499, was = 5499)) // 18.2
        assertEquals(50, percentOff(price = 500, was = 1000))
        assertEquals("under 1% is no discount to show", 0, percentOff(price = 999, was = 1000))
    }

    @Test fun `clothes always ask for a size`() {
        val clothes = setOf("T-SHIRTS", "HOODIES", "JACKETS", "BOTTOMS")
        listed.filter { it.category in clothes }.forEach { assertFalse("${it.name} (${it.id}) has no sizes", it.sizes.isNullOrEmpty()) }
    }
}
