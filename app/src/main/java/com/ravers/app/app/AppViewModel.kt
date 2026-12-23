package com.ravers.app.app

import com.ravers.app.features.onboarding.Walkthrough
import com.ravers.app.features.auth.AgeGateStore
import kotlinx.serialization.builtins.serializer
import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ravers.app.BuildConfig
import com.ravers.app.core.config.FeatureFlags
import com.ravers.app.core.wallet.WalletFlags
import com.ravers.app.core.storage.LocalPrefs
import com.ravers.app.core.wallet.SharedPrefsWalletKv
import com.ravers.app.features.auth.AuthViewModel
import com.ravers.app.features.checkout.GatewayConfigStore
import com.ravers.app.features.checkout.PaymentMethodStore
import com.ravers.app.features.checkout.PendingPayments
import com.ravers.app.services.GatewayPayments
import com.ravers.app.services.WalletService
import com.ravers.app.features.community.CommunityStore
import com.ravers.app.features.match.MatchStore
import com.ravers.app.services.CommunityService
import com.ravers.app.features.party.BookmarkStore
import com.ravers.app.features.profile.ProfileViewModel
import com.ravers.app.features.organizer.OrganizerStore
import com.ravers.app.features.organizer.PartyAdminListStore
import com.ravers.app.features.organizer.PartyEditorStores
import com.ravers.app.services.PartyEditing
import com.ravers.app.services.PartyEditorService
import com.ravers.app.features.till.TillStore
import com.ravers.app.features.planner.PlannerStore
import com.ravers.app.features.planner.appPlannerBrain
import com.ravers.app.features.vault.VaultStore
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wallet.WalletStore
import com.ravers.app.features.wallet.removePayShortcut
import com.ravers.app.features.community.offline.OfflineGroupRepository
import com.ravers.app.features.community.offline.OfflineChatControl
import com.ravers.app.features.community.offline.OfflineMeshService
import com.ravers.app.features.community.offline.OfflineNotifier
import com.ravers.app.features.wishlist.WishlistStore
import com.ravers.app.features.partner.nearby.NearbyBluetooth
import com.ravers.app.features.partner.nearby.NearbyDeviceKey
import com.ravers.app.features.partner.nearby.NearbyPartnerService
import com.ravers.app.features.partner.nearby.NearbyVault
import com.ravers.app.services.FilePurchaseHistoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Activity-scoped owner of everything that must survive rotation and other
 * configuration changes: auth state, the signed-in session's stores, the
 * selected tab and every tab's navigation stack.
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val auth = AuthViewModel(viewModelScope, beforeSignOut = {
        OfflineChatControl.get(app).setKeepOn(false)
        OfflineMeshService.stop(app)
        OfflineNotifier.clearAll(app)
        OfflineGroupRepository.get(app).signOut()
    })

    /** The signed-in user's stores. Rebuilt when the user changes, torn down on sign-out. */
    var session: AppSession? by mutableStateOf(null)
        private set

    /**
     * A pay request from the app-icon shortcut (A6) that arrived before a session existed. Handed
     * to the next session, which RootView consumes once the wallet is visible.
     */
    private var pendingPay = false

    /** Called by MainActivity for the shortcut's open-Pay extra. */
    fun requestPay() {
        val current = session
        if (current != null && current.guest == null) current.pendingPay = true else pendingPay = true
        current?.guest?.ask()
    }

    /** A friends-group invite code from a `raverse://group/<code>` link that arrived before a session existed. */
    private var pendingGroupCode: String? = null

    /** Called by MainActivity for a `raverse://group/<code>` link. RootView opens the join screen. */
    fun requestJoinGroup(code: String) {
        val current = session
        if (current != null && current.guest == null) current.pendingGroupCode = code else pendingGroupCode = code
        current?.guest?.ask()
    }

    /** The group from a tapped "new offline message" notification that arrived before a session existed. */
    private var pendingOpenGroup: String? = null

    /** Called by MainActivity for a tapped notification. RootView opens the chat. */
    fun requestOpenGroup(groupId: String) {
        val current = session
        if (current != null && current.guest == null) current.pendingOpenGroup = groupId else pendingOpenGroup = groupId
    }

    /**
     * The session for [userID], or for [GUEST_ID] while signed out. Signing in takes over what the guest was
     * looking at and had saved. Signing out starts a fresh guest session.
     */
    fun sessionFor(userID: String): AppSession {
        val previous = session
        if (previous?.userID == userID) return previous
        previous?.close()
        return AppSession(userID, getApplication(), CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[kotlinx.coroutines.Job])))
            .also {
                val guest = it.guest
                if (guest != null) {
                    // A shortcut or invite link needs an account: ask now, and keep it for the session after.
                    if (pendingPay || pendingGroupCode != null) guest.ask()
                    // The pay shortcut belongs to the signed-in user's wallet.
                    if (previous != null) runCatching { removePayShortcut(getApplication()) }
                } else {
                    it.pendingPay = pendingPay
                    pendingPay = false
                    it.pendingGroupCode = pendingGroupCode
                    pendingGroupCode = null
                    it.pendingOpenGroup = pendingOpenGroup
                    pendingOpenGroup = null
                    if (previous?.guest != null) it.takeOver(previous)
                }
                session = it
            }
    }

    override fun onCleared() {
        session?.close()
    }
}

/**
 * The five tabs, in bottom-nav order: Party · Partner · Shop · Vault · Profile.
 * [Home] is the store tab, labelled "Shop" (the constant name is kept for existing code).
 */
/** Where the app opens, and where a sign-in lands. */
internal val START_TAB get() = AppTab.Home

/** Right after a sign-in: Shop, unless a page was open (a booking in progress), which stays where it is. */
internal fun landingTab(signedOutTab: AppTab, pageOpen: Boolean): AppTab = if (pageOpen) signedOutTab else START_TAB

enum class AppTab(val label: String, val symbol: String, val selectedSymbol: String) {
    // Bar order, left to right. Shop (Home) is the launch tab ([START_TAB]).
    Partner("Partner", "rv.partner", "rv.partner.fill"),
    Party("Party", "rv.party", "rv.party.fill"),
    Home("Shop", "rv.shop", "rv.shop.fill"),
    Vault("Vault", "rv.vault", "rv.vault.fill"),
    Profile("Profile", "rv.profile", "rv.profile.fill"),
}

private const val WALLET_FLAGS_KEY = "wallet.flags.v1"
private const val ADULT_KEY = "age.adult.v1"
private const val TOUR_KEY = "tour.seen.v1"
private const val NEARBY_KEY = "nearby.visible.v1"

/** Per-user file for pending gateway order ids and the last known gateway mode. */
private fun paymentsFileName(userID: String) = "ravers_payments_${userID.lowercase()}"

class AppSession(val userID: String, context: Context, val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val prefs = LocalPrefs(context, userID)

    /** Set while nobody is signed in: what needs an account goes through it and asks for a sign-in. */
    val guest: GuestGate? = if (userID == GUEST_ID) GuestGate() else null

    /** True when signed out, and then the sign-in screen opens. Call it before anything that needs an account. */
    fun needsSignIn(): Boolean {
        guest?.ask() ?: return false
        return true
    }
    val localPrefs: LocalPrefs get() = prefs

    val vault = VaultStore(userID, cache = FilePurchaseHistoryCache(context))
    val wishlist = WishlistStore(prefs)
    val bookmarks = BookmarkStore(prefs)
    val matches = MatchStore(userID, scope, defaults = context.getSharedPreferences("raverse", Context.MODE_PRIVATE))
    /** Nearby Partner, ready once [openNearby] has read what was kept. Never for a guest. */
    var nearby by mutableStateOf<NearbyPartnerService?>(null)
        private set

    val nearbyFiles by lazy { NearbyVault(appContext, userID) }

    suspend fun openNearby() {
        if (guest != null || nearby != null) return
        val files = nearbyFiles
        val saved = withContext(Dispatchers.IO) { files.load() }
        if (nearby != null) return
        nearby = NearbyPartnerService(
            userID, { NearbyDeviceKey(userID) }, NearbyBluetooth(appContext), files, scope,
            rememberVisible = { prefs.putJson(NEARBY_KEY, Boolean.serializer(), it) },
        ).also {
            it.open(saved)
            matches.attach(it)
            it.showMe(prefs.json(NEARBY_KEY, Boolean.serializer()) == true)
        }
    }
    val community = CommunityStore(CommunityService(), scope)
    val payments = PaymentMethodStore(userID)
    /** The AI party planner's chat. */
    val planner = PlannerStore(appPlannerBrain(), scope)
    val profile = ProfileViewModel(scope)
    /** The app tour: starts by itself after the first sign-in, and again from Profile. */
    val tour = Walkthrough(seen = prefs.json(TOUR_KEY, Boolean.serializer()) == true) { prefs.putJson(TOUR_KEY, Boolean.serializer(), true) }
    /** 18+ gate: a confirmed adult is remembered here so the app opens offline. */
    val ageGate = AgeGateStore(
        cached = prefs.json(ADULT_KEY, Boolean.serializer()) == true,
        remember = { adult -> prefs.putJson(ADULT_KEY, Boolean.serializer(), if (adult) true else null) },
    )

    // Wallet (behind BuildConfig.WALLET_ENABLED + the server flag). Lazy: nothing is created,
    // read from disk or fetched unless a flag-gated screen asks for it.
    val flags by lazy {
        FeatureFlags(
            initial = prefs.json(WALLET_FLAGS_KEY, WalletFlags.serializer()),
            persist = { prefs.putJson(WALLET_FLAGS_KEY, WalletFlags.serializer(), it) },
        )
    }
    private val walletLazy = lazy { WalletStore.create(appContext, userID) }
    val wallet: WalletStore by walletLazy
    val till by lazy { TillStore.create(appContext, userID) }

    // Card / UPI payments (Cashfree). Not behind the wallet flag: store orders and passes are for everyone.
    private val paymentsKv by lazy { SharedPrefsWalletKv(appContext.getSharedPreferences(paymentsFileName(userID), Context.MODE_PRIVATE)) }
    val gatewayPayments: GatewayPayments by lazy { WalletService() }
    /** Gateway orders opened on this device whose outcome the server hasn't settled yet. */
    val pendingPayments by lazy { PendingPayments(paymentsKv) }
    /** The server's gateway mode (dummy keeps today's simulated checkout). */
    val gatewayConfig by lazy { GatewayConfigStore(gatewayPayments, paymentsKv) }

    /**
     * Confirms every remembered gateway order (app start, resume, Vault / Wallet open). A newly paid one
     * refreshes Vault and, when it is loaded, the wallet balance.
     */
    suspend fun confirmPendingPayments() {
        if (pendingPayments.ids.isEmpty()) return
        val summary = pendingPayments.confirmAll(gatewayPayments)
        if (summary.paid > 0 || summary.failed > 0) {
            vault.load()
            if (walletLazy.isInitialized()) wallet.load(refreshRole = false)
        }
    }
    private val organizerLazy = lazy { OrganizerStore.create(userID) }
    /** Organizer screens (admins / super admins); created only when an Organizer screen opens. */
    val organizer: OrganizerStore by organizerLazy
    private val hostPartyService by lazy { com.ravers.app.services.HostPartyService(userID) }
    /** Host a Party: the form and my requests. Kept here so turning the phone never loses what was typed. */
    val hostParty by lazy { com.ravers.app.features.organizer.HostPartyStore(hostPartyService) }
    /** Super admins: party requests, organizers and their earnings. */
    val hostAdmin by lazy { com.ravers.app.features.organizer.HostAdminStore(hostPartyService) }
    private val feedbackService by lazy { com.ravers.app.features.feedback.FeedbackService(userID) }
    /** Send feedback. Kept here so turning the phone never loses what was typed. */
    val feedback by lazy { com.ravers.app.features.feedback.FeedbackStore(feedbackService) }
    /** Super admins: what people told the team. */
    val feedbackInbox by lazy { com.ravers.app.features.feedback.FeedbackInboxStore(feedbackService) }
    /** The party editor's server calls (super admins; the server refuses everyone else). */
    val partyEditing: PartyEditing by lazy { PartyEditorService(userID) }
    private val partyListLazy = lazy { PartyAdminListStore(partyEditing) }
    /** Every party, drafts included, for the super admin's Organizer list and editor. */
    val partyList: PartyAdminListStore by partyListLazy
    /** Open party editors' stores, kept across rotation and the photo picker; dropped once their route is popped. */
    val partyEditors = PartyEditorStores()

    /** The editor keys of every Route.PartyEditor still on a tab's stack. */
    fun openPartyEditorKeys(): Set<String> =
        navigators.values.flatMap { it.stack }.filterIsInstance<Route.PartyEditor>().map { PartyEditorStores.keyFor(it.id) }.toSet()

    private var openTab by mutableStateOf(START_TAB)
    /** The app opens on Shop. Signed out, picking a tab that needs an account asks for a sign-in instead. */
    var selectedTab: AppTab
        get() = openTab
        set(tab) {
            if (guest != null && !guestCanOpen(tab)) guest.ask() else openTab = tab
        }
    /** A Vault segment another screen asked to open; VaultView consumes and clears it. */
    var requestedVaultTab by mutableStateOf<VaultTab?>(null)
    /** Open Pay requested by the app-icon shortcut; RootView pushes Route.WalletPay and clears it. */
    var pendingPay by mutableStateOf(false)
    /** A group invite code from a deep link; RootView pushes Route.JoinGroup and clears it. */
    var pendingGroupCode by mutableStateOf<String?>(null)
    /** A group whose notification was tapped; RootView opens its chat and clears it. */
    var pendingOpenGroup by mutableStateOf<String?>(null)
    val navigators: Map<AppTab, Navigator> = AppTab.entries.associateWith {
        Navigator { route ->
            val open = guest == null || guestCanOpen(route)
            if (!open) guest?.ask { it.navigators.getValue(it.selectedTab).push(route) }
            open
        }
    }

    /** Right after a sign-in: the tab, open pages and saves from [signedOut], then what they were trying to open. */
    fun takeOver(signedOut: AppSession) {
        val from = signedOut.selectedTab
        selectedTab = landingTab(from, pageOpen = signedOut.navigators.getValue(from).stack.isNotEmpty())
        signedOut.navigators.forEach { (tab, nav) -> nav.stack.forEach(navigators.getValue(tab)::push) }
        signedOut.bookmarks.ids.filterNot(bookmarks::isSaved).forEach(bookmarks::toggle)
        signedOut.wishlist.products.filterNot(wishlist::contains).reversed().forEach(wishlist::toggle)
        signedOut.prefs.clearUser()
        signedOut.guest?.resumeOn(this)
    }

    fun showVault(tab: VaultTab) {
        if (guest != null) {
            guest.ask { it.showVault(tab) }
            return
        }
        requestedVaultTab = tab
        navigators.getValue(AppTab.Vault).popToRoot()
        selectedTab = AppTab.Vault
    }

    /** Removes every trace of this user from the device (after account deletion). */
    fun clearLocalData(context: Context) {
        prefs.clearUser()
        FilePurchaseHistoryCache(context).delete(userID)
        context.getSharedPreferences("raverse", Context.MODE_PRIVATE).edit()
            .remove("raverse.demo-social.${userID.lowercase()}")
            .remove("raverse.blocked.${userID.lowercase()}")
            .apply()
        context.deleteSharedPreferences(paymentsFileName(userID))
        // Wallet per-user state (registration, counter, cached balances). The ledger stays on the server.
        if (BuildConfig.WALLET_ENABLED) context.deleteSharedPreferences(SharedPrefsWalletKv.fileName(userID))
    }

    fun close() {
        // Sign-out (or the app going away) forgets the server role; never creates the store just for that.
        if (walletLazy.isInitialized()) wallet.signedOut()
        if (organizerLazy.isInitialized()) organizer.signedOut()
        if (partyListLazy.isInitialized()) partyList.signedOut()
        partyEditors.clear()
        nearby?.close()
        scope.cancel()
    }
}
