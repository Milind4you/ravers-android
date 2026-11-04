package com.ravers.app.features.party

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.EventCard
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.features.PartyViewModel

@Composable
fun PartyView() {
    val profileModel = LocalProfile.current
    val nav = LocalNavigator.current
    val model = remember { PartyViewModel() }
    var savedIDs by rememberSaveable { mutableStateOf(setOf<String>()) }
    LaunchedEffect(Unit) { model.load() }

    // A host's own rave is published at the top of the feed when sharing is enabled.
    val publishedEvents: List<Event> = run {
        val profile = profileModel.profile
        if (profile == null || !profile.isHostingRave || profile.hostedRaveName.isBlank() || profile.hostedRaveVenue.isBlank()) {
            return@run model.filteredEvents
        }
        val hostEvent = Event(
            id = "hosted-rave-${profile.id}",
            name = profile.hostedRaveName.uppercase(),
            venue = profile.hostedRaveVenue,
            city = profile.city,
            distanceKm = null,
            date = profile.hostedRaveDate,
            genres = profile.genres.ifEmpty { listOf("House") },
            fromPrice = 0,
            imageName = "party-1",
            passes = emptyList(),
            about = profile.hostedRaveDetails.ifEmpty { "Hosted by ${profile.displayName}." },
            aboutTitle = "HOSTED RAVE",
        )
        if (model.selectedGenre != "All" && model.selectedGenre !in hostEvent.genres) model.filteredEvents
        else listOf(hostEvent) + model.filteredEvents
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 440.dp)
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PARTY", style = RvFont.system(34, FontWeight.ExtraBold), color = Rv.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(RvIcons.of("mappin.and.ellipse"), null, tint = Rv.Red, modifier = Modifier.size(14.dp))
                    Text(model.locationLabel, style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted)
                }
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                model.genres.forEach { genre ->
                    val selected = model.selectedGenre == genre
                    val bg by animateColorAsState(if (selected) Rv.Red else Color.White.copy(alpha = 0.08f), label = "chip")
                    Text(
                        genre,
                        style = RvFont.system(13, FontWeight.SemiBold),
                        color = if (selected) Color.Black else Rv.Text,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(bg)
                            .border(1.dp, Color.Red.copy(alpha = if (selected) 0f else 0.12f), CircleShape)
                            .plainClick { model.selectedGenre = genre }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                publishedEvents.forEach { event ->
                    EventCard(
                        event,
                        Modifier.plainClick { nav.push(Route.EventDetail(event)) },
                        isSaved = event.id in savedIDs,
                        onSave = { savedIDs = if (event.id in savedIDs) savedIDs - event.id else savedIDs + event.id },
                    )
                }
            }
        }
    }
}
