package com.ravers.app.features.party

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.ravers.app.core.model.Pass
import com.ravers.app.core.theme.Rv
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * A room plan in metres. x runs across the room (0 = centre of the stage), z runs away from the
 * stage front (0 = stage lip, negative = on stage), y is up. The map and the 3D view share it.
 */
@Serializable
data class VenuePlan(
    @SerialName("min_x") val minX: Float,
    @SerialName("max_x") val maxX: Float,
    @SerialName("min_z") val minZ: Float,
    @SerialName("max_z") val maxZ: Float,
    val stage: Area,
    val zones: List<VenueZone>,
    val landmarks: List<Landmark> = emptyList(),
    /**
     * Ticket id → zone id. Tickets that aren't listed fall back to [defaultZone]. Not part of the stored
     * plan: it is derived from each pass's `zone_id` (see `PartyRow.venuePlan()`).
     */
    @Transient val passZones: Map<String, String> = emptyMap(),
    @SerialName("default_zone") val defaultZone: String? = null,
) {
    val width: Float get() = maxX - minX
    val depth: Float get() = maxZ - minZ

    fun zone(id: String?): VenueZone? = zones.firstOrNull { it.id == id }

    /** The zone a ticket tier stands in (a ticket's tier snapshot keeps its id). */
    fun zoneFor(pass: Pass): VenueZone = zone(passZones[pass.id]) ?: zone(defaultZone) ?: zones.first()
}

@Serializable
data class Area(val x0: Float, val z0: Float, val x1: Float, val z1: Float) {
    val cx: Float get() = (x0 + x1) / 2f
    val cz: Float get() = (z0 + z1) / 2f
}

@Serializable
data class Landmark(val label: String, val x: Float, val z: Float)

/** A standing area sold as its own ticket. All facts are fixed properties of the room, never live data. */
@Serializable
data class VenueZone(
    val id: String,
    val name: String,
    @Serializable(with = HexColorSerializer::class) val color: Color,
    val area: Area,
    /** Floor height above the main floor, for raised decks. */
    val elevation: Float = 0f,
    @Serializable(with = com.ravers.app.core.model.WholeIntSerializer::class) val capacity: Int,
    val view: String = "",
    val entry: String = "",
    val includes: List<String> = emptyList(),
    /** People per square metre when full, for the 3D crowd. */
    @SerialName("crowd_density") val crowdDensity: Float = 1.5f,
) {
    /** "1–8 M" from the stage lip, with the deck's rise. */
    val distanceLabel: String
        get() {
            val near = kotlin.math.round(area.z0).toInt().coerceAtLeast(0)
            val far = kotlin.math.round(area.z1).toInt()
            return "$near–$far M"
        }

    /**
     * The preview camera: at the back of the zone, raised above head height so the crowd reads as a
     * field rather than a single row of heads (true eye level hides everything past the first row).
     */
    val eye: Triple<Float, Float, Float> get() = Triple(area.cx, elevation + 4.6f, area.z1 - 1f)
}

/** Zone colours travel as "#RRGGBB". */
object HexColorSerializer : KSerializer<Color> {
    override val descriptor = PrimitiveSerialDescriptor("HexColor", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Color) {
        encoder.encodeString("#%06X".format(value.toArgb() and 0xFFFFFF))
    }

    override fun deserialize(decoder: Decoder): Color {
        val raw = decoder.decodeString()
        if (!Regex("#[0-9A-Fa-f]{6}").matches(raw)) throw SerializationException("Bad colour: $raw")
        return Color(0xFF000000L or raw.substring(1).toLong(16))
    }
}

object VenueZoneColors {
    val Pit = Rv.Red
    val Floor = Color(0xFF5CE1E6)
    val Deck = Color(0xFFFFC34D)
}

/**
 * One warehouse-style room shared by the curated catalog: stage, front pit, main floor, raised VIP deck.
 * Also the plan for a server party that has none.
 */
internal val WarehouseRoom = VenuePlan(
    minX = -20f, maxX = 20f, minZ = -7f, maxZ = 32f,
    stage = Area(-9f, -6f, 9f, 0f),
    zones = listOf(
        VenueZone(
            "pit", "FRONT PIT", VenueZoneColors.Pit, Area(-9f, 1f, 9f, 8f),
            capacity = 150, view = "Front centre", entry = "Gate A",
            includes = listOf("Barrier access", "Re-entry wristband"), crowdDensity = 2.4f,
        ),
        VenueZone(
            "floor", "MAIN FLOOR", VenueZoneColors.Floor, Area(-16f, 10f, 16f, 22f),
            capacity = 600, view = "Centre floor", entry = "Gate A",
            includes = listOf("Main floor", "All bars"),
        ),
        VenueZone(
            "deck", "VIP DECK", VenueZoneColors.Deck, Area(-8f, 24.5f, 8f, 30.5f), elevation = 2.4f,
            capacity = 60, view = "Above crowd", entry = "Gate B",
            includes = listOf("Private bar", "Seating", "Own toilets"), crowdDensity = 0.6f,
        ),
    ),
    landmarks = listOf(
        Landmark("BAR", -17.5f, 16f),
        Landmark("WATER", 17.5f, 9f),
        Landmark("MEDIC", 17.5f, 27f),
        Landmark("EXIT", -15f, 30.5f),
    ),
    passZones = mapOf("p1" to "floor", "p2" to "floor", "general" to "floor", "pit" to "pit", "deck" to "deck"),
    defaultZone = "floor",
)

private val CatalogPlans: Map<String, VenuePlan> = mapOf(
    "evt-void-frequency" to WarehouseRoom,
    "evt-bassment-004" to WarehouseRoom,
    "evt-bassment-005" to WarehouseRoom,
)

/** The room plan for a curated event, or null (hosted raves and unknown events have no map). */
fun venuePlanFor(eventId: String): VenuePlan? = CatalogPlans[eventId]
