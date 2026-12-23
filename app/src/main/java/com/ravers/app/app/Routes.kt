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
import com.ravers.app.features.profile.DjApplyView
import com.ravers.app.features.till.TillEntry
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.vault.VaultView
import com.ravers.app.features.wallet.AdminReceiveView
import com.ravers.app.features.wallet.WalletPayEntry

/** Every pushed destination (the iOS `navigationDestination`s). */
sealed interface Route {
    /** [imageKey] names the picture that was tapped, which opens into the page's own. */
    data class ProductDetail(
        val product: Product,
        val related: List<Product>,
        val imageKey: String = "product-image-${product.id}",
    ) : Route
    data class Vault(val initialTab: VaultTab = VaultTab.Passes) : Route
    data class EventDetail(val event: Event) : Route
    data class EventChat(val event: Event) : Route
    data class Chat(val raver: RaverProfile) : Route
    data object MatchesInbox : Route
    data object EditProfile : Route
    /** Host a Party: send a party for review, and your own requests. */
    data object HostRave : Route
    /** Super admins: the parties people want to host, to approve or turn down. */
    data object HostRequests : Route
    /** Super admins: what every organizer's parties took. */
    data object HostEarnings : Route
    /** Super admins: everyone who asked to host. */
    data object HostOrganizers : Route
    data class HostOrganizer(val userId: String) : Route
    /** One party of an organizer: by its request, or by the party when the request is gone. */
    data class HostPartyReport(val userId: String, val requestId: String?, val partyId: String?) : Route
    data object DjApply : Route
    data object HelpSupport : Route
    /** Everyone: tell the team something, and see its replies. */
    data object Feedback : Route
    /** Super admins: what people told the team. */
    data object FeedbackInbox : Route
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
    /** Payments something went wrong with (super admins only). */
    data object OrganizerAlerts : Route
    /** The party editor (super admins only): party [id], or a new party when null. */
    data class PartyEditor(val id: String?) : Route

    /** All rides (carpools and trips) for party [partyId]; [kind] is the mode the offer form starts on. */
    data class CommunityRides(val partyId: String, val kind: RideKind) : Route
    /** Spare tickets people listed for party [partyId]. */
    data class CommunityTickets(val partyId: String) : Route
    /** Lost and found posts around party [partyId]'s city. */
    data class CommunityLostFound(val partyId: String) : Route
    /** Open crews for party [partyId]: join one or start one. */
    data class Crews(val partyId: String) : Route
    /** A ride, ticket or crew chat: group [groupId], titled [title]. [kind] is the server's word for it. */
    data class GroupChat(val groupId: String, val title: String, val kind: String = "") : Route
    /** A friends group's page. */
    data class FriendGroup(val groupId: String) : Route
    /** Join a friends group by invite [code] (null opens the empty join form). */
    data class JoinGroup(val code: String?) : Route

    /** My friends groups, making one and joining one. Twin of iOS SquadsHomeView. */
    data object OfflineGroups : Route
    /** Offline chat: the switch, battery help, limits and my phones. */
    data object OfflineChat : Route

    companion object {
        /** `Route.Vault` with the default tab, for `nav.push(Route.Vault)`. */
        val Vault = Vault()
    }
}

@Composable
fun RouteContent(route: Route) {
    when (route) {
        is Route.ProductDetail -> ProductDetailView(route.product, route.related, route.imageKey)
        is Route.Vault -> VaultView(initialTab = route.initialTab, pushed = true)
        is Route.EventDetail -> EventDetailView(route.event)
        is Route.EventChat -> EventChatView(route.event)
        is Route.Chat -> ChatView(route.raver)
        Route.MatchesInbox -> MatchesInboxView()
        Route.EditProfile -> EditProfileView()
        Route.HostRave -> com.ravers.app.features.organizer.HostPartyView()
        Route.HostRequests -> com.ravers.app.features.organizer.HostRequestsView()
        Route.HostEarnings -> com.ravers.app.features.organizer.HostEarningsView()
        Route.HostOrganizers -> com.ravers.app.features.organizer.HostOrganizersView()
        is Route.HostOrganizer -> com.ravers.app.features.organizer.HostOrganizerView(route.userId)
        is Route.HostPartyReport -> com.ravers.app.features.organizer.HostPartyReportView(route.userId, route.requestId, route.partyId)
        Route.DjApply -> DjApplyView()
        Route.HelpSupport -> HelpSupportView()
        Route.Feedback -> com.ravers.app.features.feedback.SendFeedbackView()
        Route.FeedbackInbox -> com.ravers.app.features.feedback.FeedbackInboxView()
        Route.AccountSettings -> AccountSettingsView()
        Route.Till -> TillEntry()
        is Route.WalletPay -> WalletPayEntry()
        Route.Organizer -> OrganizerView()
        is Route.OrganizerParty -> OrganizerPartyView(route.eid)
        is Route.OrganizerTake -> AdminReceiveView(route.eid)
        is Route.OrganizerCheckIn -> com.ravers.app.features.organizer.CheckInView(route.eid)
        is Route.OrganizerSales -> com.ravers.app.features.organizer.SalesView(route.eid)
        Route.OrganizerAlerts -> com.ravers.app.features.organizer.PaymentAlertsView()
        is Route.PartyEditor -> PartyEditorView(route.id)
        is Route.CommunityRides -> RidesView(route.partyId, route.kind)
        is Route.CommunityTickets -> com.ravers.app.features.community.ExtraTicketsView(route.partyId)
        is Route.CommunityLostFound -> com.ravers.app.features.community.LostFoundView(route.partyId)
        is Route.Crews -> com.ravers.app.features.planner.CrewsView(route.partyId)
        is Route.GroupChat -> GroupChatView(route.groupId, route.title, route.kind)
        is Route.FriendGroup -> FriendGroupView(route.groupId)
        is Route.JoinGroup -> JoinGroupView(route.code)
        Route.OfflineGroups -> com.ravers.app.features.community.offline.OfflineGroupsView()
        Route.OfflineChat -> com.ravers.app.features.community.offline.OfflineChatView()
    }
}
