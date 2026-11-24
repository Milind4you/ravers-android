package com.ravers.app.features.profile

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.BuildConfig
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalPayments
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalSession
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.checkout.PaymentPreferenceEditor
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.services.ProfileServiceException
import io.github.jan.supabase.exceptions.HttpRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val SUPPORT_EMAIL = "support@theravers.app"
/** Hosted privacy policy (Play Console needs the same URL). Host docs/legal/privacy-policy.html here. */
const val PRIVACY_URL = "https://theravers.app/privacy"
/** Hosted account-deletion page (Play Console "Delete account URL"). Host docs/legal/delete-account.html here. */
const val DELETE_ACCOUNT_URL = "https://theravers.app/delete-account"

/**
 * Opens the user's email app addressed to support. Subject and body go in the
 * mailto URI and as extras, since mail apps honour one or the other.
 * Returns false when no email app is installed.
 */
private fun emailSupport(context: Context, subject: String, body: String = ""): Boolean {
    val uri = Uri.parse("mailto:$SUPPORT_EMAIL?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}")
    val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
        putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
        putExtra(Intent.EXTRA_SUBJECT, subject)
        if (body.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, body)
    }
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}

private const val NO_EMAIL_APP = "No email app is set up on this phone. Write to $SUPPORT_EMAIL from any email account."

@Composable
private fun SubpageScaffold(title: String, content: @Composable ColumnScope.() -> Unit) {
    val nav = LocalNavigator.current
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = title)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RvSpace.gutter)
                    .padding(top = RvSpace.s, bottom = RvSpace.xxl)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
                content = content,
            )
        }
    }
}

@Composable
fun AccountSettingsView() {
    val payments = LocalPayments.current
    val model = LocalProfile.current
    val auth = LocalAuth.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val session = LocalSession.current
    var showEditor by remember { mutableStateOf(false) }
    var editingMethod by remember { mutableStateOf<PaymentMethod?>(null) }
    var removingMethod by remember { mutableStateOf<PaymentMethod?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deletionUnavailable by remember { mutableStateOf(false) }
    var alertTitle by remember { mutableStateOf("") }
    var alertMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { payments.load() }

    fun deleteAccount() {
        if (deleting) return
        deleting = true
        // Session-scoped: rotating mid-deletion must not cancel it between steps.
        session.scope.launch {
            try {
                model.deleteAccount()
                session.clearLocalData(context)
                haptics.confirm()
                // The service already signed out locally; this also resets the sign-in screen.
                auth.signOut()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProfileServiceException.AccountDeletionUnavailable) {
                confirmDelete = false
                deletionUnavailable = true
            } catch (e: Exception) {
                haptics.reject()
                confirmDelete = false
                alertTitle = "Couldn't delete account"
                val reason = if (e is HttpRequestException) "Couldn't reach RAVERS.IN." else model.message(e)
                alertMessage = "$reason Your account has not been deleted. Try again, or email $SUPPORT_EMAIL."
            } finally {
                deleting = false
            }
        }
    }

    SubpageScaffold("Accounts & Settings") {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            SectionHeader("Payment methods", action = "Add", onAction = {
                if (!payments.isBusy) {
                    editingMethod = null
                    showEditor = true
                }
            })
            payments.errorMessage?.let {
                RvBanner(it, actionTitle = "RETRY", onAction = { scope.launch { payments.load() } })
            }
            when {
                payments.methods.isEmpty() && payments.isLoading -> Skeleton(Modifier.fillMaxWidth().height(64.dp))
                payments.methods.isEmpty() -> MenuCard {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = RvSpace.xl, horizontal = RvSpace.l),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
                    ) {
                        Icon(RvIcons.of("creditcard"), null, tint = Rv.TextDim, modifier = Modifier.size(28.dp))
                        Text("No payment methods yet", style = RvType.titleS, color = Rv.Text)
                        Text(
                            "Save a UPI ID or a masked card preference for faster checkout.",
                            style = RvType.bodyS, color = Rv.TextMuted, textAlign = TextAlign.Center,
                        )
                    }
                }
                else -> MenuCard {
                    payments.methods.forEachIndexed { index, method ->
                        PaymentRow(
                            method,
                            enabled = !payments.isBusy,
                            onEdit = {
                                editingMethod = method
                                showEditor = true
                            },
                            onRemove = { removingMethod = method },
                        )
                        if (index < payments.methods.lastIndex) MenuDivider()
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            SectionHeader("Account")
            MenuCard {
                MenuRow(null, "Personal details", "Name, handle, email, phone and photos", icon = Icons.Outlined.Badge) {
                    nav.push(Route.EditProfile)
                }
                MenuDivider()
                MenuRow(null, "Download my data", "Email us to request a copy of your data", icon = Icons.Outlined.Download) {
                    val email = model.accountEmail ?: "(not available)"
                    val sent = emailSupport(
                        context,
                        subject = "Data export request",
                        body = "Hi RAVERS.IN team,\n\nPlease send me a copy of the personal data linked to my account.\n\nAccount email: $email\n",
                    )
                    if (!sent) {
                        alertTitle = "No email app"
                        alertMessage = NO_EMAIL_APP
                    }
                }
                MenuDivider()
                MenuRow("trash", "Delete account", "Permanently remove your account and data", tint = Rv.Red) {
                    confirmDelete = true
                }
            }
        }
    }

    if (showEditor) PaymentPreferenceEditor(editingMethod) { showEditor = false }

    removingMethod?.let { method ->
        RvConfirmDialog(
            title = "Remove payment method?",
            message = "${method.label} (${method.detail}) will no longer be offered at checkout. You can add it again any time.",
            confirmTitle = "REMOVE",
            onConfirm = {
                scope.launch {
                    payments.delete(method)
                    removingMethod = null
                }
            },
            onDismiss = { if (!payments.isSaving) removingMethod = null },
            loading = payments.isSaving,
        )
    }
    if (confirmDelete) {
        RvConfirmDialog(
            title = "Delete your account?",
            message = "This permanently deletes your profile, photos, passes, orders, saved payment preferences, matches and messages. " +
                "Passes for upcoming parties will stop working. This can't be undone.",
            confirmTitle = "DELETE FOREVER",
            onConfirm = { deleteAccount() },
            onDismiss = { if (!deleting) confirmDelete = false },
            dismissTitle = "Keep my account",
            loading = deleting,
        )
    }
    if (deletionUnavailable) {
        RvConfirmDialog(
            title = "Not available yet",
            message = "Account deletion isn't available yet. Email $SUPPORT_EMAIL and we'll delete it within 30 days.",
            confirmTitle = "EMAIL SUPPORT",
            destructive = false,
            dismissTitle = "Close",
            onConfirm = {
                deletionUnavailable = false
                val sent = emailSupport(
                    context,
                    subject = "Account deletion request",
                    body = "Hi RAVERS.IN team,\n\nPlease delete my account and all data linked to it.\n\nAccount email: ${model.accountEmail ?: "(not available)"}\n",
                )
                if (!sent) {
                    alertTitle = "No email app"
                    alertMessage = NO_EMAIL_APP
                }
            },
            onDismiss = { deletionUnavailable = false },
        )
    }
    RvAlert(alertTitle, alertMessage) { alertMessage = null }
}

@Composable
private fun PaymentRow(method: PaymentMethod, enabled: Boolean, onEdit: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = RvSpace.l, end = RvSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
            Icon(
                RvIcons.of(if (method.kind == PaymentMethod.Kind.UPI) "indianrupeesign.circle" else "creditcard"),
                null, tint = Rv.Red, modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(method.label, style = RvType.titleS, color = Rv.Text)
            Text(method.detail, style = RvType.monoS, color = Rv.TextMuted)
        }
        CircleIconButton(
            "pencil", size = 40.dp, tint = Rv.Text, enabled = enabled,
            contentDescription = "Edit ${method.label}",
            modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.4f },
            onClick = onEdit,
        )
        CircleIconButton(
            "trash", size = 40.dp, tint = Rv.TextMuted, enabled = enabled,
            contentDescription = "Remove ${method.label}",
            modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.4f },
            onClick = onRemove,
        )
    }
}

private val faqs = listOf(
    "Where is my ticket?" to
        "Every pass you hold lives in Vault, under Passes. Open a pass there to show its QR code at the door. No printout needed. " +
        "Upcoming passes also appear on your Profile.",
    "Can I get a refund?" to
        "Refunds depend on the party's organiser and are handled case by case. Email $SUPPORT_EMAIL with your pass code and we'll help.",
    "How do I change my phone number or email?" to
        "Go to Profile, tap Edit profile, update your contact details and save.",
    "A payment failed. What now?" to
        "No money leaves your account on a failed charge. Try again with another method, or email us with the time of the payment.",
)

private val termsText = """
By creating an account and using RAVERS.IN you agree to these terms.
1. Passes & Entry. A pass grants entry to a single event for a single person, subject to the venue's age and conduct rules. Management reserves the right to refuse entry. Passes are non-transferable once scanned.
2. Payments. All charges are processed by our payment partners. Prices include applicable taxes unless stated. You are responsible for keeping your payment details accurate.
3. Conduct. We run a zero-tolerance policy on harassment and unsafe behaviour. Breaching venue or community rules may result in removal without refund and suspension of your account.
4. Content & Privacy. Photos and video may be captured at events for promotion. Your personal data is handled per our Privacy Policy.
5. Changes. Events may be rescheduled or cancelled. In the event of a cancellation you will be offered a credit or refund to the original payment method.
6. Liability. RAVERS.IN is not liable for personal belongings, or for injury arising from misuse of a venue or its facilities.
These terms may be updated from time to time. Continued use of the app means you accept the current version.
""".trimIndent()

private val privacyText = """
RAVERS.IN is for adults aged 18 and over. We collect what we need to run the app: your email (to sign in), your name, phone number and delivery address (for orders and payment receipts), your date of birth (to confirm you're 18+; matches only see your age), and the profile, photos, music taste and messages you choose to share in Partner and event chats.
Payments are processed by Cashfree Payments. Your card and UPI details go to Cashfree and are never stored on our servers. We never sell your data.
If you report someone, we keep the report so our team can review it. You can delete your account at any time from Accounts & Settings, or request deletion or a copy of your data at $PRIVACY_URL or by emailing $SUPPORT_EMAIL.
Full policy: $PRIVACY_URL
""".trimIndent()

@Composable
fun HelpSupportView() {
    val context = LocalContext.current
    val appNav = LocalAppNavigator.current
    var openSection by rememberSaveable { mutableStateOf<String?>(null) }
    var alertMessage by remember { mutableStateOf<String?>(null) }
    fun toggle(title: String) {
        openSection = if (openSection == title) null else title
    }

    SubpageScaffold("Help & Support") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Eyebrow("SUPPORT", color = Rv.Red)
            Text("WE'VE GOT YOU.", style = RvType.displayM, color = Rv.Text)
            Text(
                "Trouble with a pass, an order or your account? Email the crew or check the common questions below.",
                style = RvType.body, color = Rv.TextMuted,
            )
        }
        MenuCard {
            MenuRow("envelope.fill", "Email us", SUPPORT_EMAIL, iconTint = Rv.Red) {
                if (!emailSupport(context, subject = "RAVERS.IN support")) alertMessage = NO_EMAIL_APP
            }
            MenuDivider()
            MenuRow("ticket.fill", "Find your passes", "Vault › Passes, with the QR for the door", iconTint = Rv.Red) {
                appNav.showVault(VaultTab.Passes)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            SectionHeader("Common questions")
            MenuCard {
                faqs.forEachIndexed { index, (q, a) ->
                    Expandable(q, a, openSection == q) { toggle(q) }
                    if (index < faqs.lastIndex) MenuDivider(inset = false)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            SectionHeader("Legal")
            MenuCard {
                Expandable("Terms & Conditions", termsText, openSection == "Terms & Conditions") { toggle("Terms & Conditions") }
                MenuDivider(inset = false)
                Expandable("Privacy Policy", privacyText, openSection == "Privacy Policy") { toggle("Privacy Policy") }
            }
            Text(
                "RAVERS.IN · v${BuildConfig.VERSION_NAME} · MADE FOR THE NIGHT",
                style = RvType.monoS,
                color = Rv.TextDim,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = RvSpace.s),
            )
        }
    }
    RvAlert("No email app", alertMessage) { alertMessage = null }
}

@Composable
private fun Expandable(title: String, body: String, isOpen: Boolean, onToggle: () -> Unit) {
    val rotation by animateFloatAsState(if (isOpen) 180f else 0f, RvMotion.tween(), label = "chevron")
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics { stateDescription = if (isOpen) "Expanded" else "Collapsed" }
                .pressable(pressedScale = 1f, onClickLabel = if (isOpen) "Collapse" else "Expand", onClick = onToggle)
                .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = RvType.titleS, color = Rv.Text, modifier = Modifier.weight(1f))
            Icon(RvIcons.of("chevron.down"), null, tint = Rv.TextDim, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation })
        }
        AnimatedVisibility(
            isOpen,
            enter = expandVertically(RvMotion.tween()) + fadeIn(RvMotion.tween()),
            exit = shrinkVertically(RvMotion.tween()) + fadeOut(RvMotion.tween(RvMotion.FAST)),
        ) {
            Text(
                body, style = RvType.bodyS, color = Rv.TextMuted,
                modifier = Modifier.fillMaxWidth().padding(horizontal = RvSpace.l).padding(bottom = RvSpace.l),
            )
        }
    }
}
