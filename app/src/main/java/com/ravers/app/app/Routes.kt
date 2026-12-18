package com.ravers.app.app

import androidx.compose.runtime.Composable
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.model.RideKind
import com.ravers.app.features.community.FriendGroupView
import com.ravers.app.features.community.GroupChatView
import com.ravers.app.features.community.RidesView
import com.ravers.app.features.community.JoinGroupView
import com.ravers.app.features.home.ProductDetailView
import com.ravers.app.features.match.ChatView
import com.ravers.app.features.match.EventChatView
import com.ravers.app.features.match.MatchesInboxView
import com.ravers.app.features.organizer.OrganizerPartyView
import com.ravers.app.features.organizer.OrganizerView
import com.ravers.app.features.organizer.PartyEditorView
import com.ravers.app.features.party.EventDetailView
import com.ravers.app.features.profile.AccountSettingsView
import com.ravers.app.features.profile.EditProfileView
import com.ravers.app.features.profile.HelpSupportView
import com.ravers.app.features.profile.HostRaveView
import com.ravers.app.features.profile.DjApplyView
import com.ravers.app.features.till.TillEntry
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.vault.VaultView
import com.ravers.app.features.wallet.AdminReceiveView
import com.ravers.app.features.wallet.WalletPayEntry

/** Every pushed destination (the iOS `navigationDestination`s). */
sealed interface Route {
    data class ProductDetail(val product: Product, val related: List<Product>) : Route
    data class Vault(val initialTab: VaultTab = VaultTab.Passes) : Route
    data class EventDetail(val event: Event) : Route
    data class EventChat(val event: Event) : Route
    data class Chat(val raver: RaverProfile) : Route
    data object MatchesInbox : Route
    data object EditProfile : Route
    data object HostRave : Route
    data object DjApply : Route
    data object HelpSupport : Route
    data object AccountSettings : Route
    /** Staff till (wallet flag + staff role only). */
    data object Till : Route
    /** Pay with Rave Tokens (wallet flag only). */
    data object WalletPay : Route
    /** Organizer: party list or an admin's only party (admins / super admins, wallet flag only). */
    data object Organizer : Route
    /** One party's takings and team (from the Organizer list). */
    data class OrganizerParty(val eid: Int) : Route
    /** Take payment at party [eid]: the Receive Tokens scan + amount flow with the party fixed. */
    data class OrganizerTake(val eid: Int) : Route
    /** Check guests in at party [eid]: scan pass QRs (organizers of that party only). */
    data class OrganizerCheckIn(val eid: Int) : Route
    /** Ticket sales at party [eid]: totals, sales by day, by pass type and the latest orders. */
    data class OrganizerSales(val eid: Int) : Route
    /** The party editor (super admins only): party [id], or a new party when null. */
    data class PartyEditor(val id: String?) : Route

    /** All rides (carpools and trips) for party [partyId]; [kind] is the mode the offer form starts on. */
    data class CommunityRides(val partyId: String, val kind: RideKind) : Route
    /** A ride's chat: group [groupId], titled [title]. */
    data class GroupChat(val groupId: String, val title: String) : Route
    /** A friends group's page. */
    data class FriendGroup(val groupId: String) : Route
    /** Join a friends group by invite [code] (null opens the empty join form). */
    data class JoinGroup(val code: String?) : Route

    companion object {
        /** `Route.Vault` with the default tab, for `nav.push(Route.Vault)`. */
        val Vault = Vault()
    }
}

@Composable
fun RouteContent(route: Route) {
    when (route) {
        is Route.ProductDetail -> ProductDetailView(route.product, route.related)
        is Route.Vault -> VaultView(initialTab = route.initialTab, pushed = true)
        is Route.EventDetail -> EventDetailView(route.event)
        is Route.EventChat -> EventChatView(route.event)
        is Route.Chat -> ChatView(route.raver)
        Route.MatchesInbox -> MatchesInboxView()
        Route.EditProfile -> EditProfileView()
        Route.HostRave -> HostRaveView()
        Route.DjApply -> DjApplyView()
        Route.HelpSupport -> HelpSupportView()
        Route.AccountSettings -> AccountSettingsView()
        Route.Till -> TillEntry()
        is Route.WalletPay -> WalletPayEntry()
        Route.Organizer -> OrganizerView()
        is Route.OrganizerParty -> OrganizerPartyView(route.eid)
        is Route.OrganizerTake -> AdminReceiveView(route.eid)
        is Route.OrganizerCheckIn -> com.ravers.app.features.organizer.CheckInView(route.eid)
        is Route.OrganizerSales -> com.ravers.app.features.organizer.SalesView(route.eid)
        is Route.PartyEditor -> PartyEditorView(route.id)
        is Route.CommunityRides -> RidesView(route.partyId, route.kind)
        is Route.GroupChat -> GroupChatView(route.groupId, route.title)
        is Route.FriendGroup -> FriendGroupView(route.groupId)
        is Route.JoinGroup -> JoinGroupView(route.code)
    }
}
