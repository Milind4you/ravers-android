package com.ravers.app.features.party

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.community.partyEnd
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.net.URLEncoder

/** What a maps app searches for: the party's address, then its city unless the address names it. Null without an address. */
internal fun mapsQuery(event: Event): String? {
    val address = event.address?.trim().orEmpty()
    val city = event.city.trim()
    return when {
        address.isEmpty() -> null
        city.isEmpty() || address.contains(city, ignoreCase = true) -> address
        else -> "$address, $city"
    }
}

/** True while the organiser can still add a missing address. A finished party and the raver's own hosted rave have none to wait for. */
internal fun addressAwaited(event: Event, now: Instant): Boolean =
    mapsQuery(event) == null && !event.isHostedRave && now <= partyEnd(event)

private fun encoded(query: String) = URLEncoder.encode(query, "UTF-8").replace("+", "%20")

/** The link that opens [query] in the phone's maps app. */
internal fun mapsLink(query: String): String = "geo:0,0?q=${encoded(query)}"

/** Opens [query] in the maps app, or in Google Maps on the web when the phone has no maps app. */
private fun UriHandler.openMaps(query: String) {
    runCatching { openUri(mapsLink(query)) }
        .onFailure { runCatching { openUri("https://www.google.com/maps/search/?api=1&query=${encoded(query)}") } }
}

/**
 * Where the party is, on its page and on the pass: the venue, the street address and "Open in Maps". Until the
 * organiser adds an address it says so.
 */
@Composable
internal fun PartyPlace(event: Event, modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    val query = mapsQuery(event)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        Icon(RvIcons.Venue, null, tint = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xxs).size(20.dp))
        Column(Modifier.weight(1f)) {
            Column(
                Modifier.semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(RvSpace.xxs),
            ) {
                Text(event.venue, style = RvType.bodyStrong, color = Rv.Text)
                // A venue that is only the city's name ("Mumbai") is not repeated under itself.
                (query ?: event.city).takeIf { it.isNotBlank() && !it.equals(event.venue, ignoreCase = true) }
                    ?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
                if (addressAwaited(event, Clock.System.now())) Text("Address not added yet", style = RvType.label, color = Rv.TextDim)
            }
            // The text's own side padding is taken back, so the label lines up with the address above it.
            if (query != null) TextAction("Open in Maps", { uri.openMaps(query) }, Modifier.offset(x = -RvSpace.xs))
        }
    }
}
