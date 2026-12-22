package com.ravers.app.features.community

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBannerAboveList
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvIconTile
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.ListingLimits
import com.ravers.app.services.MarketService
import com.ravers.app.services.TicketListing
import com.ravers.app.services.listingProblem
import kotlinx.coroutines.launch

private const val GATE_SELL = "Add your name and photo to list a ticket."

/** What buyers and sellers read before they deal. RAVERS doesn't hold the money for these. */
internal const val TICKETS_SAFETY =
    "Sellers list spare tickets here and buyers message them to agree the handover. RAVERS doesn't take " +
        "payment for these tickets, so check the ticket before you pay and never pay a stranger in advance."

/** "2 tickets · ₹1,200 each" (or "1 ticket · Free"). */
internal fun listingLine(quantity: Int, priceEach: Int): String =
    "${Fmt.count(quantity, "ticket")} · ${if (priceEach == 0) "Free" else "${Fmt.rupees(priceEach)} each"}"

/**
 * Extra Tickets for one party: spare tickets people listed, newest first. Buyers tap "Message seller"
 * to open a two-person chat; sellers can mark their listing sold or remove it. Same data as iOS.
 */
@Composable
fun ExtraTicketsView(partyId: String) {
    val nav = LocalNavigator.current
    val profileVm = LocalProfile.current
    val auth = LocalAuth.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()

    val feed by PartyRepository.events.collectAsState()
    val party = remember(feed, partyId) { feed.firstOrNull { it.id == partyId } }

    var listings by remember { mutableStateOf<List<TicketListing>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    var selling by remember { mutableStateOf(false) }
    var gate by remember { mutableStateOf(false) }

    val ready = auth.userID != null && profileReady(profileVm.profile?.displayName, profileVm.profile?.primaryPhotoPath)
    LaunchedEffect(ready) { if (ready) gate = false }

    LaunchedEffect(partyId, tick) {
        when (val r = MarketService.listings(partyId)) {
            is CommunityResult.Ok -> { listings = r.value; error = null }
            is CommunityResult.Failed -> error = r.message
        }
    }

    fun act(id: String, block: suspend () -> CommunityResult<*>, done: (CommunityResult<*>) -> Unit = {}) {
        if (busy != null) return
        busy = id
        scope.launch {
            val r = block()
            busy = null
            if (r is CommunityResult.Failed) toaster?.show(r.message, RvToastKind.Error) else done(r)
        }
    }

    val gutter = Modifier.padding(horizontal = RvSpace.gutter)
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Extra Tickets")
        error?.let { RvBannerAboveList(it, onAction = { tick++ }) }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 560.dp).fillMaxSize(),
                contentPadding = PaddingValues(top = RvSpace.xs, bottom = RvSpace.xxl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                item(key = "intro", contentType = "intro") {
                    Row(gutter, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        Text(
                            "Spare tickets for ${party?.name?.let(Fmt::displayName) ?: "this party"}.",
                            style = RvType.labelRegular,
                            color = Rv.TextMuted,
                            modifier = Modifier.weight(1f),
                        )
                        RvButton(
                            "Sell a ticket",
                            onClick = { if (!ready) gate = true else selling = true },
                            size = RvButtonSize.Small,
                            fillWidth = false,
                            leadingSymbol = "plus",
                        )
                    }
                }
                if (gate) {
                    item(key = "gate", contentType = "banner") {
                        RvBanner(GATE_SELL, gutter, symbol = "person", actionTitle = "Open profile", onAction = { nav.push(Route.EditProfile) })
                    }
                }
                item(key = "safety", contentType = "text") {
                    Text(TICKETS_SAFETY, style = RvType.caption, color = Rv.TextDim, modifier = gutter)
                }
                val list = listings
                when {
                    list == null && error == null -> item(key = "skeleton", contentType = "skeleton") {
                        Column(gutter, verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
                            repeat(3) { Skeleton(Modifier.fillMaxWidth().height(120.dp), RvRadius.shapeCard) }
                        }
                    }
                    list != null && list.isEmpty() -> item(key = "empty", contentType = "text") {
                        Text("No spare tickets yet. Got one you can't use? List it here.", style = RvType.labelRegular, color = Rv.TextMuted, modifier = gutter)
                    }
                }
                items(list.orEmpty(), key = { it.id }, contentType = { "listing" }) { listing ->
                    ListingCard(
                        listing = listing,
                        busy = busy == listing.id,
                        anyBusy = busy != null,
                        modifier = Modifier.animateItem().then(gutter),
                        onMessage = {
                            act(listing.id, { MarketService.contactSeller(listing.id) }) { r ->
                                val id = (r as CommunityResult.Ok<*>).value as String
                                nav.push(Route.GroupChat(id, "${listing.tierName} · ${listing.seller.name}", "ticket"))
                            }
                        },
                        onStatus = { status ->
                            act(listing.id, { MarketService.setListing(listing.id, status) }) {
                                toaster?.show(if (status == "sold") "Marked as sold." else if (status == "active") "Listed again." else "Listing removed.")
                                tick++
                            }
                        },
                    )
                }
            }
        }
    }

    if (selling) {
        SellTicketSheet(
            passNames = party?.passes?.map { it.name }.orEmpty(),
            onDismiss = { selling = false },
            onSubmit = { tier, qty, price, note, done ->
                scope.launch {
                    val r = MarketService.listTicket(partyId, tier, qty, price, note)
                    done((r as? CommunityResult.Failed)?.message)
                    if (r is CommunityResult.Ok) {
                        selling = false
                        toaster?.show("Your ticket is listed.")
                        tick++
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListingCard(
    listing: TicketListing,
    busy: Boolean,
    anyBusy: Boolean,
    modifier: Modifier,
    onMessage: () -> Unit,
    onStatus: (String) -> Unit,
) {
    RvCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvIconTile(Icons.Filled.ConfirmationNumber, tint = Rv.Red)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text(listing.tierName, style = RvType.bodyStrong, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listingLine(listing.quantity, listing.priceEach), style = RvType.labelStrong, color = Rv.Text)
            }
            when (listing.status) {
                "sold" -> RvTag("Sold")
                "withdrawn" -> RvTag("Removed")
            }
        }
        Row(
            Modifier.padding(top = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PersonAvatar(listing.seller.name, listing.seller.avatarPath, size = 24.dp)
            Text(if (listing.isMine) "You" else listing.seller.name, style = RvType.caption, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (listing.note.isNotBlank()) {
            Text(listing.note, style = RvType.labelRegular, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.s), maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        FlowRow(
            Modifier.padding(top = RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            if (!listing.isMine) {
                RvButton("Message seller", onMessage, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false, loading = busy, enabled = !anyBusy)
            } else if (listing.status == "active") {
                RvButton("Mark sold", { onStatus("sold") }, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false, loading = busy, enabled = !anyBusy)
                RvButton("Remove", { onStatus("withdrawn") }, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false, enabled = !anyBusy)
            } else {
                RvButton("List again", { onStatus("active") }, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false, loading = busy, enabled = !anyBusy)
            }
        }
    }
}

/**
 * The sell form: pass type (the party's passes, or typed), how many, price each and a note. Checks
 * the same limits as the server before it sends; [onSubmit]'s `done` gets the server's error, if any.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SellTicketSheet(
    passNames: List<String>,
    onDismiss: () -> Unit,
    onSubmit: (tier: String, quantity: Int, priceEach: Int, note: String, done: (String?) -> Unit) -> Unit,
) {
    var tier by remember { mutableStateOf(passNames.singleOrNull().orEmpty()) }
    var quantity by remember { mutableStateOf("1") }
    var price by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Pair<String, String>?>(null) }
    var serverError by remember { mutableStateOf<String?>(null) }

    RvBottomSheet(onDismiss = { if (!busy) onDismiss() }, title = "Sell a ticket") {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(bottom = RvSpace.l),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            if (passNames.isNotEmpty()) {
                Text("Pass type", style = RvType.labelStrong, color = Rv.Text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    passNames.forEach { name ->
                        SelectChip(name, tier == name, role = Role.RadioButton) { tier = name }
                    }
                }
            } else {
                RvTextField(
                    value = tier,
                    onValueChange = { tier = it.take(ListingLimits.TIER_MAX + 5) },
                    label = "Pass type",
                    placeholder = "General entry",
                    error = problem?.takeIf { it.first == "tier" }?.second,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
            }
            if (passNames.isNotEmpty()) problem?.takeIf { it.first == "tier" }?.let { RvInlineError(it.second) }
            RvTextField(
                value = quantity,
                onValueChange = { quantity = it.filter(Char::isDigit).take(2) },
                label = "How many",
                helper = "Up to ${ListingLimits.QUANTITY_MAX}",
                error = problem?.takeIf { it.first == "quantity" }?.second,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            RvTextField(
                value = price,
                onValueChange = { price = it.filter(Char::isDigit).take(6) },
                label = "Price per ticket",
                placeholder = "0",
                helper = "In rupees. 0 if you're giving it away.",
                error = problem?.takeIf { it.first == "price" }?.second,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            RvTextField(
                value = note,
                onValueChange = { note = it.take(ListingLimits.NOTE_MAX) },
                label = "Note (optional)",
                placeholder = "How you'll hand it over",
                singleLine = false,
                minLines = 2,
                maxLines = 4,
                enabled = !busy,
            )
            Text(
                "Don't post a ticket's QR code or booking ID here. Share it only after you've agreed with the buyer.",
                style = RvType.caption,
                color = Rv.TextDim,
            )
            serverError?.let { RvInlineError(it) }
            RvButton(
                "List ticket",
                onClick = {
                    val q = quantity.toIntOrNull()
                    val p = price.toIntOrNull()
                    problem = listingProblem(tier, q, p)
                    if (problem != null || q == null || p == null) return@RvButton
                    serverError = null
                    busy = true
                    onSubmit(tier.trim(), q, p, note) { err ->
                        busy = false
                        serverError = err
                    }
                },
                loading = busy,
            )
        }
    }
}
