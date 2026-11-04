package com.ravers.app.features.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.Product

data class CategoryOption(val id: String, val title: String, val icon: String)

class HomeViewModel {
    companion object {
        const val ALL = "ALL"
    }

    var heroProduct by mutableStateOf<Product?>(null)
    var newDrops by mutableStateOf<List<Product>>(emptyList())
    var catalog by mutableStateOf<List<Product>>(emptyList())

    // `icon` names the SF Symbol the iOS build uses; see RvIcons for the mapping.
    val categories = listOf(
        CategoryOption(ALL, "ALL", "square.grid.2x2.fill"),
        CategoryOption("HEADWEAR", "HEADWEAR", "hat.cap.fill"),
        CategoryOption("T-SHIRTS", "T-SHIRTS", "tshirt.fill"),
        CategoryOption("HOODIES", "HOODIES", "hanger"),
        CategoryOption("JACKETS", "JACKETS", "coat.fill"),
        CategoryOption("BOTTOMS", "BOTTOMS", "shoe.fill"),
        CategoryOption("ACCESSORIES", "ACCESSORIES", "eyeglasses"),
    )

    /** The catalog narrowed to [category] ("ALL" keeps everything). */
    fun filtered(category: String): List<Product> =
        if (category == ALL) catalog else catalog.filter { it.category == category }

    fun load() {
        if (heroProduct != null && newDrops.isNotEmpty() && catalog.isNotEmpty()) return
        heroProduct = Product(
            id = "ravers-tee", name = "RAVERS TEE", category = "T-SHIRTS", price = 2499, compareAtPrice = 2999,
            isPartnerKey = false, imageName = "t-shirt",
            description = "Heavyweight cotton, machined seams, gone by sunrise. The flagship drop.",
            sizes = listOf("S", "M", "L", "XL"),
            specs = listOf("240 GSM combed cotton", "Machined flatlock seams", "Screen-printed wordmark", "Pre-shrunk boxy fit"),
        )
        newDrops = listOf(
            Product("drop-a", "RAVERS Zip Hoodie", "HOODIES", 4499, 5499, true, "hoody"),
            Product("drop-b", "Bomber Jacket", "JACKETS", 5499, null, true, "jacket"),
            Product("drop-c", "Signal Chain", "ACCESSORIES", 7199, null, true, "chain"),
        )
        val sizes = listOf("S", "M", "L", "XL")
        catalog = listOf(
            Product("catalog-a", "Signal Cap", "HEADWEAR", 1999, null, true, "cap",
                "Curved-brim cap with a stitched signal mark. One size, hard fit.",
                specs = listOf("Structured 6-panel", "Embroidered wordmark", "Adjustable strap back")),
            Product("catalog-b", "RAVERSIN Tee", "T-SHIRTS", 2499, null, false, "t-shirt",
                "Everyday heavyweight tee cut for the floor.", sizes,
                listOf("240 GSM combed cotton", "Ribbed crew neck", "Left-chest wordmark")),
            Product("catalog-c", "BASSLINE TECH HOODIE", "HOODIES", 3499, 4000, true, "hoody",
                "Matte technical shell with crimson zip pulls. Built for basements that run cold until the floor fills.", sizes,
                listOf("820 GSM brushed fleece", "Crimson zip hardware", "Hidden chest pocket", "Left-chest wordmark")),
            Product("catalog-d", "Bomber Jacket", "JACKETS", 5499, null, true, "jacket",
                "Insulated bomber with a matte crimson lining.", sizes,
                listOf("Water-repellent shell", "Quilted crimson lining", "Ribbed storm cuffs", "Zip stash pocket")),
            Product("catalog-e", "Cargo Pants", "BOTTOMS", 3599, null, false, "jeans",
                "Tapered technical cargos with a raver-ready silhouette.", sizes,
                listOf("Ripstop cotton blend", "Bellowed side pockets", "Adjustable ankle cuffs")),
            Product("catalog-f", "Signal Chain", "ACCESSORIES", 7199, null, true, "chain",
                "Steel signal chain finished in gunmetal.",
                specs = listOf("316L stainless steel", "Gunmetal finish", "Lobster-claw clasp")),
        )
    }
}
