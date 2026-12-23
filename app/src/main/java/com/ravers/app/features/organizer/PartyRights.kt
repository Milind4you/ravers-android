package com.ravers.app.features.organizer

import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.WalletRole

/*
 * What the caller may do at one party (202612230038). The server decides and checks again on every change; the app
 * only hides what it would refuse. A server without these answers means no for admins and yes for super admins.
 */

/** Edit and publish the party and see its ticket sales: super admins, the organizer, and members they let edit. */
fun canEditParty(role: WalletRole, party: PartyTotals): Boolean =
    role == WalletRole.SuperAdmin || (role == WalletRole.Admin && party.canEdit)

/** Add and remove team members and choose who can edit: super admins and the organizer. */
fun canManageTeam(role: WalletRole, party: PartyTotals): Boolean =
    role == WalletRole.SuperAdmin || (role == WalletRole.Admin && party.canManage)

/** What a team row shows about editing. */
enum class EditControl { None, Tag, Switch }

/** The organizer always edits, and somebody who has left the team never does: neither row has anything to show. */
fun editControl(admin: AdminTotal, manage: Boolean): EditControl = when {
    !admin.isPartyAdmin || admin.isOrganizer -> EditControl.None
    manage -> EditControl.Switch
    admin.canEdit -> EditControl.Tag
    else -> EditControl.None
}
